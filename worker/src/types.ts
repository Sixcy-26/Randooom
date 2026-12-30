export interface Env {
  USER_PRESENCE_DO: DurableObjectNamespace;
  MATCHMAKER_DO: DurableObjectNamespace;
  RANDOM_ROOM_DO: DurableObjectNamespace;
  CALL_SESSION_DO: DurableObjectNamespace;
  FCM_REGISTRY_DO: DurableObjectNamespace;
  LIVEKIT_API_KEY: string;
  LIVEKIT_API_SECRET: string;
  LIVEKIT_URL: string;
  FCM_SERVICE_ACCOUNT_JSON: string;
  NIP98_ALLOWED_PUBKEYS?: string;
  ALLOWED_ORIGIN?: string;
  FIREBASE_PROJECT_ID?: string;
  GEMINI_API_KEY?: string;
  AI_BOT_NSEC?: string;
  GEMINI_MODEL?: string;
  GEMINI_IMAGE_MODEL?: string;
  AI_DAILY_LIMIT_PER_USER?: string;
  AI_IMAGE_DAILY_LIMIT_PER_USER?: string;
  AI_MAX_INPUT_CHARS?: string;
}

export type Json = Record<string, unknown>;

export function json(data: unknown, init: ResponseInit = {}): Response {
  const headers = new Headers(init.headers);
  if (!headers.has("content-type")) headers.set("content-type", "application/json; charset=utf-8");
  return new Response(JSON.stringify(data), { ...init, headers });
}

export function err(message: string, status = 400, extra: Json = {}): Response {
  return json({ ok: false, error: message, ...extra }, { status });
}

export function nowSec(): number { return Math.floor(Date.now() / 1000); }
export function nowMs(): number { return Date.now(); }

export function normalizePubkey(v: unknown): string {
  return String(v ?? "").trim().toLowerCase();
}

export function isHexPubkey(v: string): boolean {
  return /^[0-9a-f]{64}$/.test(v);
}

export function safeString(v: unknown, max = 4000): string {
  const s = String(v ?? "");
  return s.length > max ? s.slice(0, max) : s;
}

export async function readJson<T = Json>(req: Request): Promise<T> {
  const text = await req.text();
  if (!text) return {} as T;
  return JSON.parse(text) as T;
}

export function corsHeaders(env: Env): HeadersInit {
  return {
    "access-control-allow-origin": env.ALLOWED_ORIGIN || "*",
    "access-control-allow-methods": "GET,POST,DELETE,OPTIONS",
    "access-control-allow-headers": "authorization,content-type",
  };
}

export function withCors(env: Env, res: Response): Response {
  const h = new Headers(res.headers);
  const cors = corsHeaders(env);
  for (const [k, v] of Object.entries(cors)) h.set(k, v);
  return new Response(res.body, { status: res.status, statusText: res.statusText, headers: h });
}

export function getBearer(req: Request): string | null {
  const h = req.headers.get("authorization") || "";
  const m = h.match(/^Nostr\s+(.+)$/i) || h.match(/^Bearer\s+(.+)$/i);
  return m ? m[1].trim() : null;
}
