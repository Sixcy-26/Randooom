import { schnorr } from "@noble/curves/secp256k1";
import { sha256 } from "@noble/hashes/sha256";
import { bytesToHex } from "@noble/hashes/utils";
import { getBearer, isHexPubkey, json, normalizePubkey, nowSec } from "../types";
import type { Env } from "../types";

export interface Nip98AuthResult {
  pubkey: string;
  event: any;
}

function utf8(s: string): Uint8Array {
  return new TextEncoder().encode(s);
}

function base64UrlToBase64(input: string): string {
  const b64 = input.replace(/-/g, "+").replace(/_/g, "/");
  const pad = b64.length % 4 === 0 ? "" : "=".repeat(4 - (b64.length % 4));
  return b64 + pad;
}

function decodeBase64Token(token: string): string {
  try {
    return atob(token);
  } catch {
    return atob(base64UrlToBase64(token));
  }
}

function hexToBytes(hex: string): Uint8Array {
  const clean = hex.trim().toLowerCase();
  if (!/^[0-9a-f]+$/.test(clean) || clean.length % 2 !== 0) throw new Error("bad hex");
  const out = new Uint8Array(clean.length / 2);
  for (let i = 0; i < out.length; i++) out[i] = parseInt(clean.slice(i * 2, i * 2 + 2), 16);
  return out;
}

async function sha256Hex(data: Uint8Array | string): Promise<string> {
  const bytes = typeof data === "string" ? utf8(data) : data;
  const digest = await crypto.subtle.digest("SHA-256", bytes as BufferSource);
  return bytesToHex(new Uint8Array(digest));
}

function stableEventCommitment(event: any): string {
  // NIP-01 serialization: [0,pubkey,created_at,kind,tags,content]
  return JSON.stringify([0, event.pubkey, event.created_at, event.kind, event.tags, event.content]);
}

function getTag(tags: any, name: string): string | null {
  if (!Array.isArray(tags)) return null;
  for (const t of tags) {
    if (Array.isArray(t) && t[0] === name && typeof t[1] === "string") return t[1];
  }
  return null;
}

function normalizeScheme(proto: string): string {
  const p = proto.replace(":", "").toLowerCase();
  if (p === "wss") return "https";
  if (p === "ws") return "http";
  return p;
}

function urlsMatch(expected: string, actual: string): boolean {
  try {
    const e = new URL(expected);
    const a = new URL(actual);
    // Compare origin + pathname (+ search) to be strict but tolerant of trailing slash differences.
    const ePath = e.pathname.replace(/\/+$/, "") || "/";
    const aPath = a.pathname.replace(/\/+$/, "") || "/";
    const eProto = normalizeScheme(e.protocol);
    const aProto = normalizeScheme(a.protocol);
    const eHost = e.host.toLowerCase();
    const aHost = a.host.toLowerCase();
    return eProto === aProto && eHost === aHost && ePath === aPath && e.search === a.search;
  } catch {
    return expected === actual;
  }
}

function nip98Err(code: string, message: string, status = 401, extra: Record<string, unknown> = {}): Response {
  // Never include signature/payload/body in error responses.
  return json({ ok: false, error: message, code, ...extra }, { status });
}

export async function verifyNip98(req: Request, env: Env, rawBody?: string): Promise<Nip98AuthResult | Response> {
  const token = getBearer(req);
  if (!token) return nip98Err("NIP98_MISSING_AUTH", "Missing NIP-98 Authorization header", 401);

  let event: any;
  try {
    const decoded = decodeBase64Token(token);
    event = JSON.parse(decoded);
  } catch {
    return nip98Err("NIP98_BAD_ENCODING", "Invalid NIP-98 token encoding", 401);
  }

  if (!event || typeof event !== "object") return nip98Err("NIP98_INVALID_EVENT", "Invalid NIP-98 event", 401);
  if (event.kind !== 27235) return nip98Err("NIP98_BAD_KIND", "NIP-98 kind must be 27235", 401);

  const pubkey = normalizePubkey(event.pubkey);
  if (!isHexPubkey(pubkey)) return nip98Err("NIP98_BAD_PUBKEY", "Invalid pubkey", 401);

  const createdAt = Number(event.created_at);
  if (!Number.isFinite(createdAt)) return nip98Err("NIP98_BAD_CREATED_AT", "Invalid created_at", 401);
  const skew = Math.abs(nowSec() - createdAt);
  if (skew > 60) return nip98Err("NIP98_SKEW", "NIP-98 timestamp skew too large", 401, { skewSec: skew });

  const urlTag = getTag(event.tags, "u");
  const methodTag = (getTag(event.tags, "method") || "").toUpperCase();
  const reqUrl = new URL(req.url);
  // expected URL is the full request URL
  const expectedUrl = reqUrl.toString();
  if (!urlTag || !urlsMatch(urlTag, expectedUrl)) return nip98Err("NIP98_URL_MISMATCH", "NIP-98 url tag mismatch", 401);
  if (!methodTag || methodTag !== req.method.toUpperCase()) return nip98Err("NIP98_METHOD_MISMATCH", "NIP-98 method tag mismatch", 401);

  // Optional payload hash check when body is present
  const payloadTag = getTag(event.tags, "payload");
  const bodyText = rawBody ?? (["GET", "HEAD"].includes(req.method.toUpperCase()) ? "" : await req.clone().text().catch(() => ""));
  if (bodyText.length > 0 || payloadTag) {
    const actualPayloadHash = await sha256Hex(bodyText);
    if (!payloadTag) return nip98Err("NIP98_PAYLOAD_TAG_REQUIRED", "NIP-98 payload tag required for requests with body", 401);
    if (payloadTag.toLowerCase() !== actualPayloadHash.toLowerCase()) {
      return nip98Err("NIP98_PAYLOAD_MISMATCH", "NIP-98 payload hash mismatch", 401);
    }
  }

  // Verify id
  const commitment = stableEventCommitment(event);
  const computedId = await sha256Hex(commitment);
  if (String(event.id || "").toLowerCase() !== computedId.toLowerCase()) return nip98Err("NIP98_ID_MISMATCH", "NIP-98 event id mismatch", 401);

  // Verify schnorr signature
  let sigOk = false;
  try {
    sigOk = schnorr.verify(event.sig, hexToBytes(computedId), hexToBytes(pubkey));
  } catch {
    sigOk = false;
  }
  if (!sigOk) return nip98Err("NIP98_BAD_SIGNATURE", "Invalid NIP-98 signature", 401);

  // Optional allowlist
  const allow = (env.NIP98_ALLOWED_PUBKEYS || "").split(",").map(s => normalizePubkey(s)).filter(Boolean);
  if (allow.length > 0 && !allow.includes(pubkey)) return nip98Err("NIP98_PUBKEY_NOT_ALLOWED", "Pubkey not allowed", 403);

  return { pubkey, event };
}
