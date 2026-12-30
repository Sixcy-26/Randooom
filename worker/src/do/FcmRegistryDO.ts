import { err, json, readJson, normalizePubkey, isHexPubkey, nowMs, safeString } from "../types";

export class FcmRegistryDO {
  private state: DurableObjectState;
  private initialized = false;

  constructor(state: DurableObjectState) {
    this.state = state;
  }

  private sql(q: string, ...params: any[]) {
    return this.state.storage.sql.exec(q, ...params);
  }

  private ensureSchema() {
    if (this.initialized) return;
    this.sql(`CREATE TABLE IF NOT EXISTS fcm_token_owner (
      token_hash TEXT PRIMARY KEY,
      token TEXT NOT NULL,
      pubkey TEXT NOT NULL,
      updated_at INTEGER NOT NULL
    )`);
    this.sql(`CREATE INDEX IF NOT EXISTS idx_fcm_owner_pubkey ON fcm_token_owner(pubkey)`);
    this.sql(`CREATE TABLE IF NOT EXISTS firebase_binding (
      firebase_uid TEXT PRIMARY KEY,
      pubkey TEXT NOT NULL,
      display_name TEXT,
      email TEXT,
      updated_at INTEGER NOT NULL
    )`);
    this.sql(`CREATE INDEX IF NOT EXISTS idx_firebase_binding_pubkey ON firebase_binding(pubkey)`);
    this.sql(`CREATE TABLE IF NOT EXISTS ai_daily_quota (
      firebase_uid TEXT NOT NULL,
      day_utc TEXT NOT NULL,
      count INTEGER NOT NULL DEFAULT 0,
      updated_at INTEGER NOT NULL,
      PRIMARY KEY (firebase_uid, day_utc)
    )`);
    this.initialized = true;
  }

  private async hashToken(token: string): Promise<string> {
    const data = new TextEncoder().encode(token);
    const digest = await crypto.subtle.digest("SHA-256", data);
    return Array.from(new Uint8Array(digest)).map(b => b.toString(16).padStart(2, "0")).join("");
  }

  async fetch(request: Request): Promise<Response> {
    this.ensureSchema();
    const url = new URL(request.url);
    if (request.method === "POST" && url.pathname === "/lookup") return this.lookup(request);
    if (request.method === "POST" && url.pathname === "/bind") return this.bind(request);
    if (request.method === "POST" && url.pathname === "/unbind") return this.unbind(request);
    if (request.method === "POST" && url.pathname === "/firebase-bind") return this.bindFirebase(request);
    if (request.method === "POST" && url.pathname === "/firebase-lookup") return this.lookupFirebase(request);
    if (request.method === "POST" && url.pathname === "/ai-quota/consume") return this.consumeAiQuota(request);
    if (request.method === "POST" && url.pathname === "/ai-quota/refund") return this.refundAiQuota(request);
    return err("Not found", 404);
  }

  private todayUtc(): string {
    return new Date().toISOString().slice(0, 10);
  }

  private pruneOldAiQuota(currentDay: string) {
    // Keep roughly last 2 days for audit safety; remove older rows.
    const cutoffDate = new Date(Date.now() - 3 * 24 * 60 * 60 * 1000).toISOString().slice(0, 10);
    if (cutoffDate < currentDay) {
      this.sql(`DELETE FROM ai_daily_quota WHERE day_utc < ?`, cutoffDate);
    }
  }

  private async consumeAiQuota(request: Request): Promise<Response> {
    const body = await readJson<any>(request);
    const uid = safeString(body.uid, 256).trim();
    const bucket = safeString(body.bucket || "", 32).trim().toLowerCase();
    const limitRaw = Number(body.limit);
    const limit = Number.isFinite(limitRaw) && limitRaw > 0 ? Math.floor(limitRaw) : (bucket === "image" ? 5 : 15);
    if (!uid) return err("uid required", 400);

    const quotaKey = bucket ? `${uid}:${bucket}` : uid;
    const day = this.todayUtc();
    this.pruneOldAiQuota(day);

    const rows = [...this.sql(`SELECT count FROM ai_daily_quota WHERE firebase_uid = ? AND day_utc = ?`, quotaKey, day)];
    const current = rows.length ? Number((rows[0] as any).count || 0) : 0;
    if (current >= limit) {
      const msg = bucket === "image"
        ? `Batas buat gambar AI harian kamu sudah tercapai (${limit}/${limit}). Coba lagi besok.`
        : `Batas tanya @randooomAI harian kamu sudah tercapai (${limit}/${limit}). Coba lagi besok.`;
      return json({
        ok: false,
        limited: true,
        used: current,
        limit,
        remaining: 0,
        error: msg,
      }, { status: 429 });
    }

    const next = current + 1;
    this.sql(
      `INSERT INTO ai_daily_quota(firebase_uid, day_utc, count, updated_at) VALUES(?,?,?,?)
       ON CONFLICT(firebase_uid, day_utc) DO UPDATE SET count=excluded.count, updated_at=excluded.updated_at`,
      quotaKey, day, next, nowMs()
    );
    return json({ ok: true, used: next, limit, remaining: Math.max(0, limit - next), day });
  }

  private async refundAiQuota(request: Request): Promise<Response> {
    const body = await readJson<any>(request);
    const uid = safeString(body.uid, 256).trim();
    const bucket = safeString(body.bucket || "", 32).trim().toLowerCase();
    const day = safeString(body.day || this.todayUtc(), 16).trim();
    if (!uid) return err("uid required", 400);
    const quotaKey = bucket ? `${uid}:${bucket}` : uid;
    const rows = [...this.sql(`SELECT count FROM ai_daily_quota WHERE firebase_uid = ? AND day_utc = ?`, quotaKey, day)];
    const current = rows.length ? Number((rows[0] as any).count || 0) : 0;
    if (current > 0) {
      const next = current - 1;
      this.sql(`UPDATE ai_daily_quota SET count = ?, updated_at = ? WHERE firebase_uid = ? AND day_utc = ?`, next, nowMs(), quotaKey, day);
    }
    return json({ ok: true });
  }

  private async lookup(request: Request): Promise<Response> {
    const body = await readJson<any>(request);
    const token = safeString(body.fcmToken, 2048).trim();
    if (!token) return err("fcmToken required", 400);
    const tokenHash = await this.hashToken(token);
    const rows = [...this.sql(`SELECT pubkey, updated_at FROM fcm_token_owner WHERE token_hash = ?`, tokenHash)];
    if (!rows.length) return json({ ok: true, pubkey: null });
    return json({ ok: true, pubkey: String((rows[0] as any).pubkey), updatedAt: Number((rows[0] as any).updated_at) });
  }

  private async bind(request: Request): Promise<Response> {
    const body = await readJson<any>(request);
    const token = safeString(body.fcmToken, 2048).trim();
    const pubkey = normalizePubkey(body.pubkey);
    if (!token) return err("fcmToken required", 400);
    if (!isHexPubkey(pubkey)) return err("Invalid pubkey", 400);
    const tokenHash = await this.hashToken(token);
    const rows = [...this.sql(`SELECT pubkey FROM fcm_token_owner WHERE token_hash = ?`, tokenHash)];
    const previousPubkey = rows.length ? normalizePubkey((rows[0] as any).pubkey) : null;
    this.sql(`INSERT INTO fcm_token_owner(token_hash, token, pubkey, updated_at) VALUES(?,?,?,?)
      ON CONFLICT(token_hash) DO UPDATE SET token=excluded.token, pubkey=excluded.pubkey, updated_at=excluded.updated_at`,
      tokenHash, token, pubkey, nowMs());
    return json({ ok: true, previousPubkey, changed: previousPubkey !== null && previousPubkey !== pubkey });
  }

  private async unbind(request: Request): Promise<Response> {
    const body = await readJson<any>(request);
    const token = safeString(body.fcmToken, 2048).trim();
    const pubkey = normalizePubkey(body.pubkey);
    if (!token) return err("fcmToken required", 400);
    if (!isHexPubkey(pubkey)) return err("Invalid pubkey", 400);
    const tokenHash = await this.hashToken(token);
    const rows = [...this.sql(`SELECT pubkey FROM fcm_token_owner WHERE token_hash = ?`, tokenHash)];
    if (!rows.length) return json({ ok: true, deleted: false, reason: "not_found" });
    const owner = normalizePubkey((rows[0] as any).pubkey);
    if (owner !== pubkey) return json({ ok: true, deleted: false, reason: "owner_mismatch", ownerPubkey: owner });
    this.sql(`DELETE FROM fcm_token_owner WHERE token_hash = ?`, tokenHash);
    return json({ ok: true, deleted: true });
  }

  private async bindFirebase(request: Request): Promise<Response> {
    const body = await readJson<any>(request);
    const uid = safeString(body.uid, 256).trim();
    const pubkey = normalizePubkey(body.pubkey);
    const displayName = safeString(body.displayName || "", 200).trim();
    const email = safeString(body.email || "", 320).trim();
    if (!uid) return err("uid required", 400);
    if (!isHexPubkey(pubkey)) return err("Invalid pubkey", 400);

    const existing = [...this.sql(`SELECT pubkey FROM firebase_binding WHERE firebase_uid = ?`, uid)];
    if (existing.length) {
      const owner = normalizePubkey((existing[0] as any).pubkey);
      if (owner && owner !== pubkey) {
        return err("Binding already exists for this account", 409, { code: "BINDING_CONFLICT" });
      }
    }
    // Proof-of-possession is verified by caller (index.ts) before calling this.
    this.sql(`INSERT INTO firebase_binding(firebase_uid, pubkey, display_name, email, updated_at) VALUES(?,?,?,?,?)
      ON CONFLICT(firebase_uid) DO UPDATE SET pubkey=excluded.pubkey, display_name=excluded.display_name, email=excluded.email, updated_at=excluded.updated_at`, uid, pubkey, displayName, email, nowMs());
    return json({ ok: true, uid, pubkey });
  }

  private async lookupFirebase(request: Request): Promise<Response> {
    const body = await readJson<any>(request);
    const uid = safeString(body.uid, 256).trim();
    if (!uid) return err("uid required", 400);
    const rows = [...this.sql(`SELECT pubkey, display_name, email, updated_at FROM firebase_binding WHERE firebase_uid = ?`, uid)];
    if (!rows.length) return json({ ok: true, pubkey: null });
    const row = rows[0] as any;
    return json({ ok: true, pubkey: normalizePubkey(row.pubkey), displayName: row.display_name || "", email: row.email || "", updatedAt: Number(row.updated_at || 0) });
  }
}
