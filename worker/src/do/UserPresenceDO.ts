import { err, json, normalizePubkey, isHexPubkey, nowMs, safeString, readJson } from "../types";
import type { Env } from "../types";

type PresenceState = "online_foreground" | "online_background" | "offline";

interface PresenceRecord {
  pubkey: string;
  state: PresenceState;
  lastSeen: number;
  updatedAt: number;
}

interface FcmTokenRecord {
  token: string;
  updatedAt: number;
  platform: string;
}

export class UserPresenceDO {
  private state: DurableObjectState;
  private env: Env;
  private ownerPubkey: string = "";

  constructor(state: DurableObjectState, env: Env) {
    this.state = state;
    this.env = env;
  }

  private async loadOwner(): Promise<string> {
    if (this.ownerPubkey) return this.ownerPubkey;
    this.ownerPubkey = normalizePubkey((await this.state.storage.get<string>("owner_pubkey")) || "");
    return this.ownerPubkey;
  }

  private async setOwner(pubkey: string) {
    if (!this.ownerPubkey) {
      this.ownerPubkey = pubkey;
      await this.state.storage.put("owner_pubkey", pubkey);
    }
  }

  private async getPresence(): Promise<PresenceRecord> {
    const owner = await this.loadOwner();
    return (await this.state.storage.get<PresenceRecord>("presence")) || {
      pubkey: owner,
      state: "offline",
      lastSeen: 0,
      updatedAt: 0,
    };
  }

  private async setPresence(state: PresenceState): Promise<PresenceRecord> {
    const owner = await this.loadOwner();
    const prev = await this.getPresence();
    const next: PresenceRecord = {
      pubkey: owner,
      state,
      lastSeen: state === "offline" ? nowMs() : (prev.lastSeen || nowMs()),
      updatedAt: nowMs(),
    };
    if (state !== "offline") next.lastSeen = nowMs();
    await this.state.storage.put("presence", next);
    return next;
  }

  private async getFcmTokens(): Promise<FcmTokenRecord[]> {
    return (await this.state.storage.get<FcmTokenRecord[]>("fcm_tokens")) || [];
  }

  private async saveFcmTokens(tokens: FcmTokenRecord[]) {
    await this.state.storage.put("fcm_tokens", tokens.slice(0, 10));
  }

  private async ownerSockets(): Promise<WebSocket[]> {
    // Hibernation API: retrieve sockets; we tag owner sockets with "owner"
    return this.state.getWebSockets("owner");
  }

  private async watcherSockets(): Promise<WebSocket[]> {
    return this.state.getWebSockets("watcher");
  }

  private async broadcastPresence(p: PresenceRecord) {
    const msg = JSON.stringify({ type: "presence", pubkey: p.pubkey, state: p.state, lastSeen: p.lastSeen, updatedAt: p.updatedAt });
    const sockets = [...this.state.getWebSockets("owner"), ...this.state.getWebSockets("watcher")];
    for (const ws of sockets) {
      try { ws.send(msg); } catch { try { ws.close(1011, "send failed"); } catch {} }
    }
  }

  async fetch(request: Request): Promise<Response> {
    const url = new URL(request.url);
    const path = url.pathname;

    if (request.method === "POST" && path === "/internal/auth/fcm") {
      return this.handleRegisterFcm(request);
    }
    if (request.method === "POST" && path === "/internal/auth/fcm/delete") {
      return this.handleDeleteFcm(request);
    }
    if (request.method === "GET" && path === "/internal/presence") {
      return json({ ok: true, presence: await this.getPresence() });
    }
    if (request.method === "GET" && path === "/internal/fcm-tokens") {
      return json({ ok: true, tokens: await this.getFcmTokens() });
    }
    if (request.method === "POST" && path === "/internal/send-fcm") {
      return this.handleSendFcm(request);
    }
    if (request.method === "POST" && path === "/internal/push-call-event") {
      return this.handlePushCallEvent(request);
    }
    if (path === "/ws") {
      if (request.headers.get("Upgrade") !== "websocket") return err("Expected websocket", 426);
      return this.handleWs(request, url);
    }

    return err("Not found", 404);
  }

  private async handleRegisterFcm(request: Request): Promise<Response> {
    const body = await readJson<any>(request);
    const pubkey = normalizePubkey(body.pubkey);
    const token = safeString(body.fcmToken, 2048).trim();
    const platform = safeString(body.platform || "android", 32);
    if (!isHexPubkey(pubkey) || !token) return err("Invalid pubkey/token", 400);
    await this.setOwner(pubkey);
    const tokens = await this.getFcmTokens();
    const filtered = tokens.filter(t => t.token !== token);
    filtered.unshift({ token, updatedAt: nowMs(), platform });
    await this.saveFcmTokens(filtered);
    return json({ ok: true });
  }

  private async handleDeleteFcm(request: Request): Promise<Response> {
    const body = await readJson<any>(request);
    const pubkey = normalizePubkey(body.pubkey);
    const token = safeString(body.fcmToken, 2048).trim();
    if (!isHexPubkey(pubkey)) return err("Invalid pubkey", 400);
    await this.setOwner(pubkey);
    const tokens = await this.getFcmTokens();
    const next = token ? tokens.filter(t => t.token !== token) : [];
    await this.saveFcmTokens(next);
    return json({ ok: true, removed: tokens.length - next.length });
  }

  private async handleSendFcm(request: Request): Promise<Response> {
    const body = await readJson<any>(request);
    const data = (body.data || {}) as Record<string, string>;
    const ttlSeconds = Number(body.ttlSeconds ?? 60);
    const collapseKey = body.collapseKey ? String(body.collapseKey) : undefined;
    const tokens = await this.getFcmTokens();
    if (tokens.length === 0) return json({ ok: true, sent: 0 });
    // Lazy import via fetch to local helper is not possible; call FCM directly here.
    const { sendFcmToTokens } = await import("../auth/fcm");
    await sendFcmToTokens(this.env, tokens.map(t => t.token), data, { ttlSeconds, collapseKey });
    return json({ ok: true, sent: tokens.length });
  }

  private async handlePushCallEvent(request: Request): Promise<Response> {
    const body = await readJson<any>(request);
    const event = body?.event;
    if (!event || typeof event !== "object") return err("Invalid event", 400);
    const msg = JSON.stringify({ type: "call_state", ...event });
    const sockets = this.state.getWebSockets("owner");
    for (const ws of sockets) {
      try { ws.send(msg); } catch { /* ignore */ }
    }
    return json({ ok: true, delivered: sockets.length });
  }

  private async handleWs(request: Request, url: URL): Promise<Response> {
    // Auth is verified once by the Worker on the public URL.
    // DO trusts only the internal header set by the Worker (never client-supplied).
    const pubkey = normalizePubkey(request.headers.get("x-verified-pubkey") || "");
    if (!isHexPubkey(pubkey)) return err("Unauthorized", 401);

    const hintedRole = request.headers.get("x-verified-role") === "owner" ? "owner" : "watcher";
    const owner = await this.loadOwner();

    // If DO has no owner yet, only an owner-role connection can claim it.
    if (!owner && hintedRole === "owner") {
      await this.setOwner(pubkey);
    }

    const finalOwner = await this.loadOwner();
    const finalRole: "owner" | "watcher" = finalOwner === pubkey && hintedRole === "owner" ? "owner" : "watcher";

    // Watchers must not claim ownership; reject if this DO is unclaimed and caller is not owner.
    if (!finalOwner && finalRole !== "owner") {
      return err("Presence owner not initialized", 404);
    }

    const pair = new WebSocketPair();
    const client = pair[0];
    const server = pair[1];
    this.state.acceptWebSocket(server, [finalRole, pubkey]);

    if (finalRole === "owner") {
      // mark online_foreground by default on connect; client can update to background.
      const p = await this.setPresence("online_foreground");
      await this.broadcastPresence(p);
    } else {
      // Send current presence snapshot to watcher immediately.
      const p = await this.getPresence();
      try { server.send(JSON.stringify({ type: "presence_snapshot", pubkey: p.pubkey, state: p.state, lastSeen: p.lastSeen, updatedAt: p.updatedAt })); } catch {}
    }

    return new Response(null, { status: 101, webSocket: client });
  }

  async webSocketMessage(ws: WebSocket, message: string | ArrayBuffer): Promise<void> {
    if (typeof message !== "string") return;
    let msg: any;
    try { msg = JSON.parse(message); } catch { return; }
    const tags = this.state.getTags(ws);
    const role = tags.includes("owner") ? "owner" : "watcher";

    if (msg?.type === "ping") {
      try { ws.send(JSON.stringify({ type: "pong", ts: nowMs() })); } catch {}
      return;
    }

    if (role === "owner" && msg?.type === "presence_update") {
      const state = String(msg.state || "").trim();
      const normalized: PresenceState = state === "online_background" ? "online_background" : (state === "offline" ? "offline" : "online_foreground");
      const p = await this.setPresence(normalized);
      await this.broadcastPresence(p);
      return;
    }

    if (role === "owner" && msg?.type === "typing") {
      // Broadcast typing to watchers only (no persistence)
      const payload = JSON.stringify({
        type: "typing",
        pubkey: await this.loadOwner(),
        to: safeString(msg.to, 128),
        roomId: safeString(msg.roomId, 128),
        kind: safeString(msg.kind || "private", 32),
        isTyping: !!msg.isTyping,
        ts: nowMs(),
      });
      for (const w of this.state.getWebSockets("watcher")) {
        try { w.send(payload); } catch {}
      }
      return;
    }
  }

  async webSocketClose(ws: WebSocket, code: number, reason: string, wasClean: boolean): Promise<void> {
    try { ws.close(code, reason); } catch {}
    const tags = this.state.getTags(ws);
    if (!tags.includes("owner")) return;
    // If no other owner sockets remain, mark offline and broadcast.
    const owners = this.state.getWebSockets("owner").filter(s => s !== ws);
    if (owners.length === 0) {
      const p = await this.setPresence("offline");
      await this.broadcastPresence(p);
    }
  }

  async webSocketError(ws: WebSocket, error: unknown): Promise<void> {
    try { ws.close(1011, "error"); } catch {}
  }
}
