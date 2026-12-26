import { getBearer, json, normalizePubkey } from "../types";
import type { Env } from "../types";

export interface FirebaseAuthResult {
  uid: string;
  email?: string;
  name?: string;
  provider?: string;
  token: Record<string, unknown>;
}

interface Jwk { kid?: string; kty: string; n?: string; e?: string; alg?: string; use?: string; [k: string]: unknown }
interface Jwks { keys: Jwk[] }

let jwksCache: { fetchedAt: number; keys: Jwks } | null = null;
const JWKS_URL = "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com";
const CACHE_MS = 60 * 60 * 1000;

function b64urlToBytes(input: string): Uint8Array {
  const b64 = input.replace(/-/g, "+").replace(/_/g, "/");
  const pad = b64.length % 4 === 0 ? "" : "=".repeat(4 - (b64.length % 4));
  const bin = atob(b64 + pad);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

function decodeJsonPart(part: string): any {
  const bytes = b64urlToBytes(part);
  return JSON.parse(new TextDecoder().decode(bytes));
}

async function getJwks(): Promise<Jwks> {
  const now = Date.now();
  if (jwksCache && (now - jwksCache.fetchedAt) < CACHE_MS) return jwksCache.keys;
  const res = await fetch(JWKS_URL, { cf: { cacheTtl: 3600, cacheEverything: true } as any });
  if (!res.ok) throw new Error(`JWKS fetch failed: ${res.status}`);
  const keys = (await res.json()) as Jwks;
  jwksCache = { fetchedAt: now, keys };
  return keys;
}

async function importRsaKey(jwk: Jwk): Promise<CryptoKey> {
  return crypto.subtle.importKey(
    "jwk",
    jwk as JsonWebKey,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["verify"]
  );
}

function err(code: string, message: string, status = 401, extra: Record<string, unknown> = {}): Response {
  return json({ ok: false, error: message, code, ...extra }, { status });
}

export async function verifyFirebaseIdToken(req: Request, env: Env): Promise<FirebaseAuthResult | Response> {
  const token = getBearer(req);
  if (!token) return err("FIREBASE_MISSING_AUTH", "Missing Firebase Authorization header", 401);

  const parts = token.split(".");
  if (parts.length !== 3) return err("FIREBASE_BAD_TOKEN", "Invalid token format", 401);

  let header: any;
  let payload: any;
  try {
    header = decodeJsonPart(parts[0]);
    payload = decodeJsonPart(parts[1]);
  } catch {
    return err("FIREBASE_BAD_TOKEN", "Invalid token encoding", 401);
  }

  if (header?.alg !== "RS256" || typeof header?.kid !== "string") {
    return err("FIREBASE_BAD_HEADER", "Invalid token header", 401);
  }

  const projectId = (env.FIREBASE_PROJECT_ID || "randooom-41660").trim();
  const iss = `https://securetoken.google.com/${projectId}`;
  const now = Math.floor(Date.now() / 1000);
  const aud = String(payload?.aud || "");
  const sub = String(payload?.sub || "").trim();
  const exp = Number(payload?.exp || 0);
  const iat = Number(payload?.iat || 0);
  const authTime = Number(payload?.auth_time || 0);

  if (String(payload?.iss || "") !== iss) return err("FIREBASE_BAD_ISS", "Invalid token issuer", 401);
  if (aud !== projectId) return err("FIREBASE_BAD_AUD", "Invalid token audience", 401);
  if (!sub) return err("FIREBASE_BAD_SUB", "Invalid token subject", 401);
  if (!Number.isFinite(exp) || exp <= now - 30) return err("FIREBASE_EXPIRED", "Token expired", 401);
  if (!Number.isFinite(iat) || iat > now + 300) return err("FIREBASE_BAD_IAT", "Invalid token iat", 401);
  if (!Number.isFinite(authTime) || authTime > now + 300) return err("FIREBASE_BAD_AUTH_TIME", "Invalid token auth_time", 401);

  let jwks: Jwks;
  try {
    jwks = await getJwks();
  } catch (e: any) {
    return err("FIREBASE_JWKS_UNAVAILABLE", "Cannot verify token right now", 503);
  }
  const jwk = jwks.keys.find(k => k.kid === header.kid);
  if (!jwk) {
    // force refresh once
    jwksCache = null;
    const refreshed = await getJwks().catch(() => null);
    const jwk2 = refreshed?.keys.find(k => k.kid === header.kid);
    if (!jwk2) return err("FIREBASE_UNKNOWN_KID", "Token key not recognized", 401);
    return verifyWithKey(jwk2, parts, payload, req);
  }
  return verifyWithKey(jwk, parts, payload, req);
}

async function verifyWithKey(jwk: Jwk, parts: string[], payload: any, req: Request): Promise<FirebaseAuthResult | Response> {
  try {
    const key = await importRsaKey(jwk);
    const data = new TextEncoder().encode(`${parts[0]}.${parts[1]}`);
    const sig = b64urlToBytes(parts[2]);
    const ok = await crypto.subtle.verify("RSASSA-PKCS1-v1_5", key, sig as BufferSource, data as BufferSource);
    if (!ok) return err("FIREBASE_BAD_SIGNATURE", "Invalid token signature", 401);
  } catch {
    return err("FIREBASE_BAD_SIGNATURE", "Invalid token signature", 401);
  }
  const firebase = (payload.firebase && typeof payload.firebase === "object") ? payload.firebase : {};
  return {
    uid: String(payload.sub).trim(),
    email: typeof payload.email === "string" ? payload.email : undefined,
    name: typeof payload.name === "string" ? payload.name : undefined,
    provider: typeof (firebase as any).sign_in_provider === "string" ? (firebase as any).sign_in_provider : undefined,
    token: payload as Record<string, unknown>,
  };
}

export async function verifyFirebaseOrNip98(req: Request, env: Env, rawBody?: string): Promise<{ uid?: string; pubkey?: string; kind: "firebase" | "nip98" } | Response> {
  const auth = req.headers.get("authorization") || "";
  if (auth.toLowerCase().startsWith("bearer ")) {
    const fb = await verifyFirebaseIdToken(req, env);
    if (fb instanceof Response) return fb;
    return { uid: fb.uid, kind: "firebase" };
  }
  // fallback NIP-98 (legacy)
  const { verifyNip98 } = await import("./nip98");
  const nip = await verifyNip98(req, env, rawBody);
  if (nip instanceof Response) return nip;
  return { pubkey: normalizePubkey(nip.pubkey), kind: "nip98" };
}
