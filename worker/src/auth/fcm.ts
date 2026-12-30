import { SignJWT, importPKCS8 } from "jose";
import type { Env } from "../types";

interface ServiceAccount {
  project_id: string;
  client_email: string;
  private_key: string;
  token_uri?: string;
}

interface CachedToken {
  accessToken: string;
  expiresAtMs: number;
}

let cached: CachedToken | null = null;
let cachedKey: string | null = null;

function parseSa(env: Env): ServiceAccount {
  const raw = env.FCM_SERVICE_ACCOUNT_JSON;
  if (!raw) throw new Error("FCM_SERVICE_ACCOUNT_JSON is not set");
  let sa: ServiceAccount;
  try {
    sa = JSON.parse(raw) as ServiceAccount;
  } catch {
    throw new Error("FCM_SERVICE_ACCOUNT_JSON is not valid JSON");
  }
  if (!sa.project_id || !sa.client_email || !sa.private_key) {
    throw new Error("FCM_SERVICE_ACCOUNT_JSON missing required fields (project_id/client_email/private_key)");
  }
  // Cloudflare secrets often store escaped newlines.
  sa.private_key = sa.private_key.replace(/\\n/g, "\n");
  if (!sa.private_key.includes("BEGIN PRIVATE KEY")) {
    throw new Error("FCM_SERVICE_ACCOUNT_JSON private_key must be a PEM private key");
  }
  return sa;
}

async function getAccessToken(env: Env): Promise<{ token: string; projectId: string }> {
  const sa = parseSa(env);
  const now = Date.now();
  const cacheKey = `${sa.client_email}|${sa.project_id}`;
  if (cached && cachedKey === cacheKey && cached.expiresAtMs - 60_000 > now) {
    return { token: cached.accessToken, projectId: sa.project_id };
  }

  const tokenUri = sa.token_uri || "https://oauth2.googleapis.com/token";
  const iat = Math.floor(now / 1000);
  const exp = iat + 3600;
  const pk = await importPKCS8(sa.private_key, "RS256");
  const assertion = await new SignJWT({ scope: "https://www.googleapis.com/auth/firebase.messaging" })
    .setProtectedHeader({ alg: "RS256", typ: "JWT" })
    .setIssuer(sa.client_email)
    .setSubject(sa.client_email)
    .setAudience(tokenUri)
    .setIssuedAt(iat)
    .setExpirationTime(exp)
    .sign(pk);

  const form = new URLSearchParams();
  form.set("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer");
  form.set("assertion", assertion);

  const res = await fetch(tokenUri, {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: form.toString(),
  });
  if (!res.ok) {
    const text = await res.text();
    throw new Error(`FCM OAuth token error ${res.status}: ${text.slice(0, 500)}`);
  }
  const data = await res.json() as any;
  const accessToken = String(data.access_token || "");
  const expiresInSec = Number(data.expires_in || 3600);
  if (!accessToken) throw new Error("FCM OAuth response missing access_token");
  cached = { accessToken, expiresAtMs: now + expiresInSec * 1000 };
  cachedKey = cacheKey;
  return { token: accessToken, projectId: sa.project_id };
}

export type FcmPayloadType = "INCOMING_CALL" | "CALL_CANCELLED" | "CALL_ENDED" | "CHAT_WAKE";

export interface FcmDataMessage {
  token: string;
  data: Record<string, string>;
  ttlSeconds?: number;
  collapseKey?: string;
}

export async function sendFcmDataMessage(env: Env, msg: FcmDataMessage): Promise<{ ok: boolean; status: number; body?: string }> {
  if (!msg.token) return { ok: false, status: 400, body: "missing token" };
  const { token, projectId } = await getAccessToken(env);
  const ttl = Math.max(0, Math.min(2419200, Math.floor(msg.ttlSeconds ?? 60)));
  const body: any = {
    message: {
      token: msg.token,
      data: msg.data,
      android: {
        priority: "HIGH",
        ttl: `${ttl}s`,
      },
    },
  };
  if (msg.collapseKey) {
    body.message.android.collapse_key = msg.collapseKey;
  }

  const url = `https://fcm.googleapis.com/v1/projects/${encodeURIComponent(projectId)}/messages:send`;
  const res = await fetch(url, {
    method: "POST",
    headers: {
      "authorization": `Bearer ${token}`,
      "content-type": "application/json",
    },
    body: JSON.stringify(body),
  });
  const text = await res.text().catch(() => "");
  return { ok: res.ok, status: res.status, body: text.slice(0, 1000) };
}

export async function sendFcmToTokens(env: Env, tokens: string[], data: Record<string, string>, opts?: { ttlSeconds?: number; collapseKey?: string }): Promise<void> {
  const uniq = Array.from(new Set(tokens.map(t => t.trim()).filter(Boolean)));
  await Promise.all(uniq.map(async (t) => {
    try {
      const r = await sendFcmDataMessage(env, { token: t, data, ttlSeconds: opts?.ttlSeconds, collapseKey: opts?.collapseKey });
      if (!r.ok) console.warn("[fcm] send failed", r.status, r.body);
    } catch (e: any) {
      console.warn("[fcm] send error", String(e?.message || e));
    }
  }));
}
