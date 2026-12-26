import { err, json, readJson, normalizePubkey, isHexPubkey, nowMs, safeString } from "../types";
import type { Env } from "../types";

interface MemberRow { pubkey: string; role: string; banned: number; joined_at: number; }

export class RandomRoomDO {
  private state: DurableObjectState;
  private env: Env;
  private initialized = false;

  constructor(state: DurableObjectState, env: Env) {
    this.state = state;
    this.env = env;
  }

  private sql(sql: string, ...params: any[]) {
    return this.state.storage.sql.exec(sql, ...params);
  }

  private async ensureSchema() {
    if (this.initialized) return;
    this.sql(`CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT)`);
    this.sql(`CREATE TABLE IF NOT EXISTS members (
      pubkey TEXT PRIMARY KEY,
      role TEXT NOT NULL DEFAULT 'member',
      banned INTEGER NOT NULL DEFAULT 0,
      joined_at INTEGER NOT NULL
    )`);
    this.sql(`CREATE TABLE IF NOT EXISTS messages (
      seq INTEGER PRIMARY KEY AUTOINCREMENT,
      client_msg_id TEXT NOT NULL UNIQUE,
      sender_pubkey TEXT NOT NULL,
      body TEXT NOT NULL DEFAULT '',
      reply_to TEXT,
      media_url TEXT,
      reactions_json TEXT NOT NULL DEFAULT '{}',
      created_at INTEGER NOT NULL,
      deleted_at INTEGER
    )`);
    this.sql(`CREATE INDEX IF NOT EXISTS idx_messages_created ON messages(created_at)`);
    this.initialized = true;
  }

  private getMeta(key: string): string | null {
    const rows = [...this.sql(`SELECT value FROM meta WHERE key = ?`, key)];
    return rows.length ? String((rows[0] as any).value) : null;
  }
  private setMeta(key: string, value: string) {
    this.sql(`INSERT INTO meta(key,value) VALUES(?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value`, key, value);
  }

  private roomId(): string { return this.getMeta("room_id") || ""; }

  private isMember(pubkey: string): boolean {
    const rows = [...this.sql(`SELECT banned FROM members WHERE pubkey = ?`, pubkey)];
    if (!rows.length) return false;
    return Number((rows[0] as any).banned) === 0;
  }
  private isBanned(pubkey: string): boolean {
    const rows = [...this.sql(`SELECT banned FROM members WHERE pubkey = ?`, pubkey)];
    return rows.length > 0 && Number((rows[0] as any).banned) === 1;
  }
  private isAdmin(pubkey: string): boolean {
    const rows = [...this.sql(`SELECT role, banned FROM members WHERE pubkey = ?`, pubkey)];
    if (!rows.length) return false;
    const r = rows[0] as any;
    return Number(r.banned) === 0 && String(r.role) === "admin";
  }

  private memberList(): any[] {
    return [...this.sql(`SELECT pubkey, role, banned, joined_at FROM members ORDER BY joined_at ASC`)].map((r: any) => ({
      pubkey: String(r.pubkey), role: String(r.role), banned: Number(r.banned) === 1, joinedAt: Number(r.joined_at)
    }));
  }

  private broadcast(obj: any, exceptPubkey?: string) {
    const msg = JSON.stringify(obj);
    for (const ws of this.state.getWebSockets()) {
      const tags = this.state.getTags(ws);
      const pk = tags.find(t => t.startsWith("pk:"))?.slice(3) || "";
      if (exceptPubkey && pk === exceptPubkey) continue;
      try { ws.send(msg); } catch { try { ws.close(1011, "send failed"); } catch {} }
    }
  }

  private connectedPubkeys(): Set<string> {
    const out = new Set<string>();
    for (const ws of this.state.getWebSockets()) {
      const pk = this.state.getTags(ws).find(t => t.startsWith("pk:"))?.slice(3);
      if (pk) out.add(pk);
    }
    return out;
  }

  async fetch(request: Request): Promise<Response> {
    await this.ensureSchema();
    const url = new URL(request.url);
    const path = url.pathname;

    if (request.method === "POST" && path === "/internal/init") return this.handleInit(request);
    if (request.method === "GET" && path === "/ws") return this.handleWs(request, url);
    if (request.method === "GET" && path === "/internal/state") {
      return json({ ok: true, roomId: this.roomId(), members: this.memberList() });
    }
    return err("Not found", 404);
  }

  private async handleInit(request: Request): Promise<Response> {
    const body = await readJson<any>(request);
    const roomId = safeString(body.roomId, 128);
    const members = Array.isArray(body.members) ? body.members.map(normalizePubkey).filter(isHexPubkey) : [];
    if (!roomId || members.length === 0) return err("Invalid init payload", 400);
    this.setMeta("room_id", roomId);
    this.setMeta("created_at", String(Number(body.createdAt || nowMs())));
    for (let i = 0; i < members.length; i++) {
      const pk = members[i];
      this.sql(`INSERT OR IGNORE INTO members(pubkey, role, banned, joined_at) VALUES(?,?,0,?)`, pk, i === 0 ? "admin" : "member", nowMs());
    }
    return json({ ok: true, roomId });
  }

  private async handleWs(request: Request, url: URL): Promise<Response> {
    if (request.headers.get("Upgrade") !== "websocket") return err("Expected websocket", 426);
    // Auth is verified once by the Worker on the public URL.
    // DO trusts only the internal header set by the Worker (never client-supplied).
    const pubkey = normalizePubkey(request.headers.get("x-verified-pubkey") || "");
    if (!isHexPubkey(pubkey)) return err("Unauthorized", 401);

    // Allow join if member exists and not banned; if room has no members yet reject.
    const roomId = this.roomId();
    if (!roomId) return err("Room not initialized", 404);
    if (this.isBanned(pubkey)) return err("Banned from room", 403);
    if (!this.isMember(pubkey)) {
      // Allow auto-join if not banned and room is open (random group) - but keep simple: must be member.
      // For matchmaking-created rooms, members are pre-inserted. For manual join, allow add as member.
      this.sql(`INSERT OR IGNORE INTO members(pubkey, role, banned, joined_at) VALUES(?, 'member', 0, ?)`, pubkey, nowMs());
    }

    const pair = new WebSocketPair();
    const client = pair[0];
    const server = pair[1];
    this.state.acceptWebSocket(server, [`pk:${pubkey}`, "member"]);

    // Send snapshot
    try {
      server.send(JSON.stringify({ type: "room_snapshot", roomId, members: this.memberList() }));
    } catch {}

    this.broadcast({ type: "member_presence", roomId, pubkey, state: "joined", ts: nowMs() }, pubkey);
    return new Response(null, { status: 101, webSocket: client });
  }

  async webSocketMessage(ws: WebSocket, message: string | ArrayBuffer): Promise<void> {
    if (typeof message !== "string") return;
    await this.ensureSchema();
    let msg: any;
    try { msg = JSON.parse(message); } catch { return; }
    const pubkey = this.state.getTags(ws).find(t => t.startsWith("pk:"))?.slice(3) || "";
    if (!pubkey || this.isBanned(pubkey) || !this.isMember(pubkey)) {
      try { ws.send(JSON.stringify({ type: "error", error: "not_member_or_banned" })); } catch {}
      try { ws.close(4403, "forbidden"); } catch {}
      return;
    }
    const roomId = this.roomId();

    switch (msg?.type) {
      case "ping":
        try { ws.send(JSON.stringify({ type: "pong", ts: nowMs() })); } catch {}
        return;
      case "sync": {
        const sinceSeq = Math.max(0, Number(msg.sinceSeq || 0));
        const rows = [...this.sql(`SELECT seq, client_msg_id, sender_pubkey, body, reply_to, media_url, reactions_json, created_at, deleted_at
          FROM messages WHERE seq > ? ORDER BY seq ASC LIMIT 200`, sinceSeq)];
        const messages = rows.map((r: any) => this.rowToMsg(r));
        try { ws.send(JSON.stringify({ type: "sync_result", roomId, sinceSeq, messages })); } catch {}
        return;
      }
      case "message": {
        const clientMsgId = safeString(msg.clientMsgId || msg.id || crypto.randomUUID(), 128);
        const body = safeString(msg.body || "", 8000);
        const replyTo = msg.replyTo ? safeString(msg.replyTo, 128) : null;
        const mediaUrl = msg.mediaUrl ? safeString(msg.mediaUrl, 2000) : null;
        const createdAt = Number(msg.createdAt || nowMs());
        if (!body && !mediaUrl) return;
        try {
          this.sql(`INSERT INTO messages(client_msg_id, sender_pubkey, body, reply_to, media_url, reactions_json, created_at, deleted_at)
            VALUES(?,?,?,?,?, '{}', ?, NULL)`, clientMsgId, pubkey, body, replyTo, mediaUrl, createdAt);
        } catch (e: any) {
          // UNIQUE conflict => dedup; fetch existing and ack
          const existing = [...this.sql(`SELECT seq, client_msg_id, sender_pubkey, body, reply_to, media_url, reactions_json, created_at, deleted_at FROM messages WHERE client_msg_id = ?`, clientMsgId)];
          if (existing.length) {
            const m = this.rowToMsg(existing[0] as any);
            try { ws.send(JSON.stringify({ type: "message_ack", roomId, clientMsgId, seq: m.seq, deduped: true })); } catch {}
          }
          return;
        }
        const row = [...this.sql(`SELECT seq, client_msg_id, sender_pubkey, body, reply_to, media_url, reactions_json, created_at, deleted_at FROM messages WHERE client_msg_id = ?`, clientMsgId)][0] as any;
        const m = this.rowToMsg(row);
        this.broadcast({ type: "message", roomId, message: m });
        try { ws.send(JSON.stringify({ type: "message_ack", roomId, clientMsgId, seq: m.seq, deduped: false })); } catch {}

        // Retention: keep newest 1000 messages per room (free-tier SQLite safety).
        this.pruneOldMessages(1000);
        await this.scheduleIdleCleanup();

        // FCM wake for members not connected to this room WS
        await this.notifyOfflineMembers(pubkey, body || (mediaUrl ? "[media]" : "[message]"), roomId);
        return;
      }
      case "delete": {
        const seq = Number(msg.seq || 0);
        const clientMsgId = safeString(msg.clientMsgId || "", 128);
        let row: any = null;
        if (seq > 0) row = [...this.sql(`SELECT seq, sender_pubkey, deleted_at FROM messages WHERE seq = ?`, seq)][0];
        else if (clientMsgId) row = [...this.sql(`SELECT seq, sender_pubkey, deleted_at FROM messages WHERE client_msg_id = ?`, clientMsgId)][0];
        if (!row) return;
        const isOwner = String(row.sender_pubkey) === pubkey;
        if (!isOwner && !this.isAdmin(pubkey)) {
          try { ws.send(JSON.stringify({ type: "error", error: "delete_not_allowed" })); } catch {}
          return;
        }
        this.sql(`UPDATE messages SET deleted_at = ?, body = '', media_url = NULL WHERE seq = ?`, nowMs(), Number(row.seq));
        this.broadcast({ type: "message_deleted", roomId, seq: Number(row.seq), by: pubkey, permanent: true });
        return;
      }
      case "reaction": {
        const seq = Number(msg.seq || 0);
        const emoji = safeString(msg.emoji || "", 32);
        if (seq <= 0 || !emoji) return;
        const rows = [...this.sql(`SELECT reactions_json FROM messages WHERE seq = ? AND deleted_at IS NULL`, seq)];
        if (!rows.length) return;
        let reactions: Record<string, string> = {};
        try { reactions = JSON.parse(String((rows[0] as any).reactions_json || "{}")); } catch { reactions = {}; }
        if (reactions[pubkey] === emoji) delete reactions[pubkey]; else reactions[pubkey] = emoji;
        const jsonStr = JSON.stringify(reactions);
        this.sql(`UPDATE messages SET reactions_json = ? WHERE seq = ?`, jsonStr, seq);
        this.broadcast({ type: "reaction", roomId, seq, pubkey, emoji, reactions });
        return;
      }
      case "typing": {
        this.broadcast({ type: "typing", roomId, pubkey, isTyping: !!msg.isTyping, ts: nowMs() }, pubkey);
        return;
      }
      case "kick": {
        const target = normalizePubkey(msg.targetPubkey);
        if (!this.isAdmin(pubkey) || !isHexPubkey(target)) return;
        this.sql(`UPDATE members SET banned = 1 WHERE pubkey = ?`, target);
        this.broadcast({ type: "member_kicked", roomId, targetPubkey: target, by: pubkey, permanent: true });
        // close target sockets
        for (const s of this.state.getWebSockets()) {
          const pk = this.state.getTags(s).find(t => t.startsWith("pk:"))?.slice(3) || "";
          if (pk === target) { try { s.send(JSON.stringify({ type: "kicked", roomId, permanent: true })); } catch {} try { s.close(4403, "kicked"); } catch {} }
        }
        return;
      }
      case "ban": {
        const target = normalizePubkey(msg.targetPubkey);
        if (!this.isAdmin(pubkey) || !isHexPubkey(target)) return;
        this.sql(`INSERT INTO members(pubkey, role, banned, joined_at) VALUES(?, 'member', 1, ?)
          ON CONFLICT(pubkey) DO UPDATE SET banned=1`, target, nowMs());
        this.broadcast({ type: "member_banned", roomId, targetPubkey: target, by: pubkey, permanent: true });
        for (const s of this.state.getWebSockets()) {
          const pk = this.state.getTags(s).find(t => t.startsWith("pk:"))?.slice(3) || "";
          if (pk === target) { try { s.send(JSON.stringify({ type: "banned", roomId, permanent: true })); } catch {} try { s.close(4403, "banned"); } catch {} }
        }
        return;
      }
      default:
        return;
    }
  }

  async webSocketClose(ws: WebSocket, code: number, reason: string, wasClean: boolean): Promise<void> {
    const pubkey = this.state.getTags(ws).find(t => t.startsWith("pk:"))?.slice(3) || "";
    try { ws.close(code, reason); } catch {}
    if (pubkey) {
      // only announce leave-presence if no other sockets for this pubkey remain
      const stillConnected = this.state.getWebSockets().some((s) => {
        if (s === ws) return false;
        const pk = this.state.getTags(s).find(t => t.startsWith("pk:"))?.slice(3) || "";
        return pk === pubkey;
      });
      if (!stillConnected) {
        this.broadcast({ type: "member_presence", roomId: this.roomId(), pubkey, state: "left", ts: nowMs() });
      }
    }
    await this.scheduleIdleCleanup(ws);
  }

  async webSocketError(ws: WebSocket): Promise<void> { try { ws.close(1011, "error"); } catch {} }

  private rowToMsg(r: any) {
    let reactions: any = {};
    try { reactions = JSON.parse(String(r.reactions_json || "{}")); } catch { reactions = {}; }
    return {
      seq: Number(r.seq),
      clientMsgId: String(r.client_msg_id),
      senderPubkey: String(r.sender_pubkey),
      body: r.deleted_at ? "" : String(r.body || ""),
      replyTo: r.reply_to ? String(r.reply_to) : null,
      mediaUrl: r.deleted_at ? null : (r.media_url ? String(r.media_url) : null),
      reactions,
      createdAt: Number(r.created_at),
      deletedAt: r.deleted_at ? Number(r.deleted_at) : null,
    };
  }

  private async notifyOfflineMembers(senderPubkey: string, preview: string, roomId: string) {
    const connected = this.connectedPubkeys();
    const members = this.memberList().filter(m => !m.banned && m.pubkey !== senderPubkey && !connected.has(m.pubkey));
    if (members.length === 0) return;
    const { sendFcmToTokens } = await import("../auth/fcm");
    for (const m of members) {
      try {
        const stub = this.env.USER_PRESENCE_DO.get(this.env.USER_PRESENCE_DO.idFromName(m.pubkey));
        const res = await stub.fetch("https://do/internal/fcm-tokens");
        if (!res.ok) continue;
        const data = await res.json() as any;
        const tokens = (data.tokens || []).map((t: any) => String(t.token || "")).filter(Boolean);
        if (tokens.length === 0) continue;
        await sendFcmToTokens(this.env, tokens, {
          type: "CHAT_WAKE",
          roomId,
          senderPubkey,
          preview: safeString(preview, 120),
          ts: String(nowMs()),
        }, { ttlSeconds: 3600, collapseKey: `chat_${roomId}` });
      } catch (e) {
        console.warn("[room] notifyOfflineMembers failed", String(e));
      }
    }
  }

  private pruneOldMessages(maxMessages: number) {
    // Keep newest N rows by seq (simple and cheap for small rooms).
    this.sql(`DELETE FROM messages WHERE seq IN (
      SELECT seq FROM messages ORDER BY seq DESC LIMIT -1 OFFSET ?
    )`, maxMessages);
  }

  private async scheduleIdleCleanup(excludeWs?: WebSocket) {
    const hasSockets = this.state.getWebSockets().some((s) => s !== excludeWs);
    if (hasSockets) {
      await this.state.storage.deleteAlarm();
      return;
    }
    // If no sockets remain, schedule cleanup after 24h of inactivity.
    const existing = await this.state.storage.getAlarm();
    const target = Date.now() + 24 * 60 * 60 * 1000;
    if (!existing || existing > target) {
      await this.state.storage.setAlarm(target);
    }
  }

  async alarm(): Promise<void> {
    await this.ensureSchema();
    const hasSockets = this.state.getWebSockets().length > 0;
    if (hasSockets) return;
    // Room has been idle with no connections; clear message history to cap free-tier storage.
    // Members/bans are retained so bans remain effective.
    this.sql(`DELETE FROM messages`);
  }
}
