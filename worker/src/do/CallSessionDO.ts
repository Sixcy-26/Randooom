import { verifyNip98 } from "../auth/nip98";
import { err, json, readJson, normalizePubkey, isHexPubkey, nowMs, safeString } from "../types";
import type { Env } from "../types";

type CallState = "RINGING" | "ACCEPTED" | "ACTIVE" | "REJECTED" | "CANCELLED" | "MISSED" | "BUSY" | "ENDED";

interface CallRecord {
  callId: string;
  roomName: string; // livekit room
  kind: "direct" | "group";
  mode: "voice" | "video";
  callerPubkey: string;
  calleePubkeys: string[]; // for direct: [callee]
  acceptedBy: string[];
  rejectedBy: string[];
  state: CallState;
  createdAt: number;
  updatedAt: number;
  expiresAt: number;
  reason?: string;
}

const TERMINAL: CallState[] = ["REJECTED", "CANCELLED", "MISSED", "BUSY", "ENDED"];

export class CallSessionDO {
  private state: DurableObjectState;
  private env: Env;
  constructor(state: DurableObjectState, env: Env) { this.state = state; this.env = env; }

  private async load(): Promise<CallRecord | null> {
    return (await this.state.storage.get<CallRecord>("call")) || null;
  }
  private async save(call: CallRecord) { await this.state.storage.put("call", call); }

  private participants(call: CallRecord): string[] {
    return Array.from(new Set([call.callerPubkey, ...call.calleePubkeys].map(normalizePubkey).filter(isHexPubkey)));
  }

  private broadcast(obj: any) {
    const msg = JSON.stringify(obj);
    for (const ws of this.state.getWebSockets()) {
      try { ws.send(msg); } catch { try { ws.close(1011, "send failed"); } catch {} }
    }
  }

  private async notifyPresenceCallState(call: CallRecord, extra?: any) {
    const event = { call, ...(extra || {}) };
    await Promise.all(this.participants(call).map(async (pk) => {
      try {
        const stub = this.env.USER_PRESENCE_DO.get(this.env.USER_PRESENCE_DO.idFromName(pk));
        await stub.fetch('https://do/internal/push-call-event', { method: 'POST', body: JSON.stringify({ event }) });
      } catch (e) { console.warn('[call] notifyPresence failed', pk.slice(0,8), String(e)); }
    }));
  }

  async fetch(request: Request): Promise<Response> {
    const url = new URL(request.url);
    const path = url.pathname;

    if (request.method === "POST" && path === "/internal/initiate") return this.handleInitiate(request);
    if (request.method === "POST" && path === "/internal/action") return this.handleAction(request);
    if (request.method === "GET" && path === "/internal/state") return json({ ok: true, call: await this.load() });
    if (path === "/ws") return this.handleWs(request, url);

    return err("Not found", 404);
  }

  private async handleInitiate(request: Request): Promise<Response> {
    let body: any;
    try { body = await readJson<any>(request); } catch { return err("Invalid JSON body", 400); }
    const callerPubkey = normalizePubkey(body.callerPubkey);
    const calleePubkeys = Array.isArray(body.calleePubkeys) ? body.calleePubkeys.map(normalizePubkey).filter(isHexPubkey) : [];
    const mode = body.mode === "video" ? "video" : "voice";
    const kind = body.kind === "group" ? "group" : "direct";
    const callId = safeString(body.callId || crypto.randomUUID(), 128);
    if (!isHexPubkey(callerPubkey) || calleePubkeys.length === 0) return err("Invalid caller/callee", 400);
    if (kind === "direct" && calleePubkeys.length !== 1) return err("Direct call requires exactly 1 callee", 400);

    const existing = await this.load();
    if (existing && !TERMINAL.includes(existing.state)) {
      return err("Call already active", 409, { call: existing });
    }

    const createdAt = nowMs();
    const call: CallRecord = {
      callId,
      roomName: safeString(body.roomName || `call-${callId}`, 200),
      kind,
      mode,
      callerPubkey,
      calleePubkeys,
      acceptedBy: [callerPubkey], // caller implicitly accepted
      rejectedBy: [],
      state: "RINGING",
      createdAt,
      updatedAt: createdAt,
      expiresAt: createdAt + 35_000,
    };
    await this.save(call);
    await this.state.storage.setAlarm(call.expiresAt);

    this.broadcast({ type: "call_state", call });
      await this.notifyPresenceCallState(call);

    // Send FCM to callees
    await this.notifyCallees(call, "INCOMING_CALL");

    return json({ ok: true, call });
  }

  private async handleAction(request: Request): Promise<Response> {
    let body: any;
    try { body = await readJson<any>(request); } catch { return err("Invalid JSON body", 400); }
    const action = safeString(body.action, 32).toUpperCase();
    const actor = normalizePubkey(body.actorPubkey);
    const call = await this.load();
    if (!call) return err("Call not found", 404);
    if (!isHexPubkey(actor) || !this.participants(call).includes(actor)) return err("Forbidden", 403);

    if (TERMINAL.includes(call.state)) {
      return json({ ok: true, call, idempotent: true });
    }

    const now = nowMs();
    if (action === "ACCEPT") {
      if (!call.calleePubkeys.includes(actor) && actor !== call.callerPubkey) return err("Only callee can accept", 403);
      if (!call.acceptedBy.includes(actor)) call.acceptedBy.push(actor);
      if (call.state === "RINGING") {
        call.state = "ACCEPTED";
        call.updatedAt = now;
        await this.save(call);
        await this.state.storage.deleteAlarm(); // leaving RINGING: cancel 35s timeout
        this.broadcast({ type: "call_state", call });
      await this.notifyPresenceCallState(call);
      }
      return json({ ok: true, call, idempotent: call.state !== "ACCEPTED" });
    }

    if (action === "REJECT") {
      if (!call.calleePubkeys.includes(actor)) return err("Only callee can reject", 403);
      if (!call.rejectedBy.includes(actor)) call.rejectedBy.push(actor);
      call.state = "REJECTED";
      call.reason = "rejected";
      call.updatedAt = now;
      await this.save(call);
      await this.state.storage.deleteAlarm();
      this.broadcast({ type: "call_state", call });
      await this.notifyPresenceCallState(call);
      await this.notifyCallees(call, "CALL_CANCELLED"); // stop ringers on other callee devices if any
      await this.notifyCaller(call, "CALL_ENDED");
      return json({ ok: true, call });
    }

    if (action === "CANCEL") {
      if (actor !== call.callerPubkey) return err("Only caller can cancel", 403);
      call.state = "CANCELLED";
      call.reason = "cancelled";
      call.updatedAt = now;
      await this.save(call);
      await this.state.storage.deleteAlarm();
      this.broadcast({ type: "call_state", call });
      await this.notifyPresenceCallState(call);
      await this.notifyCallees(call, "CALL_CANCELLED");
      return json({ ok: true, call });
    }

    if (action === "BUSY") {
      call.state = "BUSY";
      call.reason = "busy";
      call.updatedAt = now;
      await this.save(call);
      await this.state.storage.deleteAlarm();
      this.broadcast({ type: "call_state", call });
      await this.notifyPresenceCallState(call);
      await this.notifyCaller(call, "CALL_ENDED");
      return json({ ok: true, call });
    }

    if (action === "ACTIVE") {
      // Client signals media connected
      if (!this.participants(call).includes(actor)) return err("Forbidden", 403);
      if (call.state === "ACCEPTED" || call.state === "RINGING") {
        call.state = "ACTIVE";
        call.updatedAt = now;
        await this.save(call);
        await this.state.storage.deleteAlarm();
        this.broadcast({ type: "call_state", call });
      await this.notifyPresenceCallState(call);
      }
      return json({ ok: true, call, idempotent: call.state === "ACTIVE" });
    }

    if (action === "UPGRADE_VIDEO") {
      if (!this.participants(call).includes(actor)) return err("Forbidden", 403);
      if (call.state !== "ACCEPTED" && call.state !== "ACTIVE") return err("Call not active", 409, { state: call.state });
      call.mode = "video";
      call.updatedAt = now;
      await this.save(call);
      this.broadcast({ type: "call_state", call, event: "UPGRADE_VIDEO", by: actor });
      await this.notifyPresenceCallState(call, { event: "UPGRADE_VIDEO", by: actor });
      return json({ ok: true, call });
    }

    if (action === "END" || action === "HANGUP") {
      if (TERMINAL.includes(call.state)) return json({ ok: true, call, idempotent: true });
      call.state = "ENDED";
      call.reason = "ended";
      call.updatedAt = now;
      await this.save(call);
      await this.state.storage.deleteAlarm();
      this.broadcast({ type: "call_state", call });
      await this.notifyPresenceCallState(call);
      await this.notifyCallees(call, "CALL_ENDED");
      await this.notifyCaller(call, "CALL_ENDED");
      return json({ ok: true, call });
    }

    return err("Unknown action", 400);
  }

  private async handleWs(request: Request, url: URL): Promise<Response> {
    if (request.headers.get("Upgrade") !== "websocket") return err("Expected websocket", 426);
    const authed = await verifyNip98(request, this.env, "");
    if (authed instanceof Response) return authed;
    const pubkey = authed.pubkey;
    const call = await this.load();
    if (!call) return err("Call not found", 404);
    if (!this.participants(call).includes(pubkey)) return err("Forbidden", 403);

    const pair = new WebSocketPair();
    const client = pair[0];
    const server = pair[1];
    this.state.acceptWebSocket(server, [`pk:${pubkey}`]);
    try { server.send(JSON.stringify({ type: "call_state", call })); } catch {}
    return new Response(null, { status: 101, webSocket: client });
  }

  async webSocketMessage(ws: WebSocket, message: string | ArrayBuffer): Promise<void> {
    if (typeof message !== "string") return;
    let msg: any; try { msg = JSON.parse(message); } catch { return; }
    if (msg?.type === "ping") { try { ws.send(JSON.stringify({ type: "pong", ts: nowMs() })); } catch {} }
  }
  async webSocketClose(ws: WebSocket, code: number, reason: string): Promise<void> { try { ws.close(code, reason); } catch {} }
  async webSocketError(ws: WebSocket): Promise<void> { try { ws.close(1011, "error"); } catch {} }

  async alarm(): Promise<void> {
    const call = await this.load();
    if (!call) return;
    if (call.state === "RINGING") {
      call.state = "MISSED";
      call.reason = "timeout";
      call.updatedAt = nowMs();
      await this.save(call);
      this.broadcast({ type: "call_state", call });
      await this.notifyPresenceCallState(call);
      await this.notifyCallees(call, "CALL_CANCELLED");
      await this.notifyCaller(call, "CALL_ENDED");
    }
  }

  private async notifyCallees(call: CallRecord, type: "INCOMING_CALL" | "CALL_CANCELLED" | "CALL_ENDED") {
    for (const pk of call.calleePubkeys) {
      await this.sendFcmToPubkey(pk, this.callPayload(call, type));
    }
  }
  private async notifyCaller(call: CallRecord, type: "INCOMING_CALL" | "CALL_CANCELLED" | "CALL_ENDED") {
    await this.sendFcmToPubkey(call.callerPubkey, this.callPayload(call, type));
  }

  private callPayload(call: CallRecord, type: string): Record<string, string> {
    return {
      type,
      callId: call.callId,
      roomName: call.roomName,
      kind: call.kind,
      mode: call.mode,
      callerPubkey: call.callerPubkey,
      calleePubkeys: call.calleePubkeys.join(","),
      state: call.state,
      createdAt: String(call.createdAt),
      expiresAt: String(call.expiresAt),
      ts: String(nowMs()),
    };
  }

  private async sendFcmToPubkey(pubkey: string, data: Record<string, string>) {
    try {
      const stub = this.env.USER_PRESENCE_DO.get(this.env.USER_PRESENCE_DO.idFromName(pubkey));
      const res = await stub.fetch("https://do/internal/fcm-tokens");
      if (!res.ok) return;
      const body = await res.json() as any;
      const tokens = (body.tokens || []).map((t: any) => String(t.token || "")).filter(Boolean);
      if (tokens.length === 0) return;
      const { sendFcmToTokens } = await import("../auth/fcm");
      const ttlSeconds = data.type === "INCOMING_CALL" ? 35 : 60;
      await sendFcmToTokens(this.env, tokens, data, { ttlSeconds, collapseKey: `call_${data.callId || ""}` });
    } catch (e) {
      console.warn("[call] fcm notify failed", String(e));
    }
  }
}
