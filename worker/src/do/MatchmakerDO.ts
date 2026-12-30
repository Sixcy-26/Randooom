import { err, json, readJson, normalizePubkey, isHexPubkey, nowMs, safeString } from "../types";
import type { Env } from "../types";

interface QueueEntry { pubkey: string; joinedAt: number; }

export class MatchmakerDO {
  private state: DurableObjectState;
  private env: Env;
  constructor(state: DurableObjectState, env: Env) { this.state = state; this.env = env; }

  async fetch(request: Request): Promise<Response> {
    const url = new URL(request.url);
    if (request.method === "POST" && url.pathname === "/join") return this.join(request);
    if (request.method === "POST" && url.pathname === "/leave") return this.leave(request);
    if (request.method === "GET" && url.pathname === "/status") return this.status();
    return err("Not found", 404);
  }

  private async loadQueue(): Promise<QueueEntry[]> {
    return (await this.state.storage.get<QueueEntry[]>("queue")) || [];
  }
  private async saveQueue(q: QueueEntry[]) { await this.state.storage.put("queue", q); }

  private async join(request: Request): Promise<Response> {
    let body: any;
    try { body = await readJson<any>(request); } catch { return err("Invalid JSON body", 400); }
    const pubkey = normalizePubkey(body.pubkey);
    if (!isHexPubkey(pubkey)) return err("Invalid pubkey", 400);
    const minSize = Math.max(2, Math.min(10, Number(body.minSize || 2)));
    const maxWaitMs = Math.max(1000, Math.min(60000, Number(body.maxWaitMs || 15000)));

    let q = await this.loadQueue();
    const now = nowMs();
    // drop stale entries (>2 min)
    q = q.filter(e => now - e.joinedAt < 120_000 && isHexPubkey(e.pubkey));
    if (!q.some(e => e.pubkey === pubkey)) q.push({ pubkey, joinedAt: now });

    if (q.length >= minSize) {
      const members = q.splice(0, minSize);
      await this.saveQueue(q);
      const roomId = crypto.randomUUID();
      // Initialize room in RandomRoomDO
      const roomStub = this.env.RANDOM_ROOM_DO.get(this.env.RANDOM_ROOM_DO.idFromName(roomId));
      await roomStub.fetch("https://do/internal/init", {
        method: "POST",
        body: JSON.stringify({ roomId, members: members.map(m => m.pubkey), createdAt: now }),
      });
      return json({ ok: true, status: "matched", roomId, members: members.map(m => m.pubkey) });
    }

    await this.saveQueue(q);
    return json({ ok: true, status: "waiting", queueSize: q.length, minSize, maxWaitMs });
  }

  private async leave(request: Request): Promise<Response> {
    let body: any;
    try { body = await readJson<any>(request); } catch { return err("Invalid JSON body", 400); }
    const pubkey = normalizePubkey(body.pubkey);
    let q = await this.loadQueue();
    q = q.filter(e => e.pubkey !== pubkey);
    await this.saveQueue(q);
    return json({ ok: true });
  }

  private async status(): Promise<Response> {
    const q = await this.loadQueue();
    return json({ ok: true, queueSize: q.length });
  }
}
