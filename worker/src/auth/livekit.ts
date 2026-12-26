import { SignJWT } from "jose";
import type { Env } from "../types";

export interface LiveKitGrantInput {
  identity: string; // pubkey hex
  roomName: string;
  ttlSec?: number;
  canPublish?: boolean;
  canSubscribe?: boolean;
  canPublishData?: boolean;
  roomJoin?: boolean;
  name?: string;
  metadata?: string;
}

export async function createLiveKitToken(env: Env, input: LiveKitGrantInput): Promise<{ token: string; url: string; expiresAt: number }> {
  if (!env.LIVEKIT_API_KEY || !env.LIVEKIT_API_SECRET) {
    throw new Error("LIVEKIT_API_KEY/LIVEKIT_API_SECRET is not configured (wrangler secret)");
  }
  if (!env.LIVEKIT_URL) throw new Error("LIVEKIT_URL is not configured");
  const now = Math.floor(Date.now() / 1000);
  const ttl = Math.max(60, Math.min(600, Math.floor(input.ttlSec ?? 600))); // 5-10 min default 10 min max
  const exp = now + ttl;
  const video: Record<string, unknown> = {
    roomJoin: input.roomJoin ?? true,
    room: input.roomName,
    canPublish: input.canPublish ?? true,
    canSubscribe: input.canSubscribe ?? true,
    canPublishData: input.canPublishData ?? true,
  };
  const secret = new TextEncoder().encode(env.LIVEKIT_API_SECRET);
  const jwt = await new SignJWT({ video, name: input.name || input.identity, metadata: input.metadata || "" })
    .setProtectedHeader({ alg: "HS256", typ: "JWT" })
    .setIssuer(env.LIVEKIT_API_KEY)
    .setSubject(input.identity)
    .setNotBefore(now - 10)
    .setIssuedAt(now)
    .setExpirationTime(exp)
    .setJti(crypto.randomUUID())
    .sign(secret);

  return { token: jwt, url: env.LIVEKIT_URL, expiresAt: exp };
}
