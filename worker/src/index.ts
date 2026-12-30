import { verifyNip98 } from "./auth/nip98";
import { verifyFirebaseIdToken } from "./auth/firebase";
import { createLiveKitToken } from "./auth/livekit";
import { err, json, withCors, readJson, normalizePubkey, isHexPubkey, safeString } from "./types";
import type { Env } from "./types";
import { UserPresenceDO } from "./do/UserPresenceDO";
import { MatchmakerDO } from "./do/MatchmakerDO";
import { RandomRoomDO } from "./do/RandomRoomDO";
import { CallSessionDO } from "./do/CallSessionDO";
import { FcmRegistryDO } from "./do/FcmRegistryDO";
import { PRIVACY_POLICY_HTML } from "./privacyPolicyHtml";
import {
  AI_BOT_HANDLE,
  MAX_IMAGE_PROMPT_CHARS,
  MAX_POST_CONTEXT_CHARS,
  broadcastNostrEvent,
  callGeminiForFeedReply,
  callGeminiForImageGeneration,
  getAiConfig,
  getAiImageConfig,
  isMediaOrBase64Payload,
  loadBotKeypair,
  normalizeHexId,
  normalizeRelayList,
  parsePostImageDataUrl,
  signFeedAiReplyEvent,
} from "./ai/feedAi";

export { UserPresenceDO, MatchmakerDO, RandomRoomDO, CallSessionDO, FcmRegistryDO };

function presenceStub(env: Env, pubkey: string) {
  return env.USER_PRESENCE_DO.get(env.USER_PRESENCE_DO.idFromName(pubkey));
}
function fcmRegistryStub(env: Env) {
  return env.FCM_REGISTRY_DO.get(env.FCM_REGISTRY_DO.idFromName("global"));
}
function matchmakerStub(env: Env) {
  return env.MATCHMAKER_DO.get(env.MATCHMAKER_DO.idFromName("global"));
}
function roomStub(env: Env, roomId: string) {
  return env.RANDOM_ROOM_DO.get(env.RANDOM_ROOM_DO.idFromName(roomId));
}
function callStub(env: Env, callId: string) {
  return env.CALL_SESSION_DO.get(env.CALL_SESSION_DO.idFromName(callId));
}

async function verifyAuthPubkey(request: Request, env: Env, rawBody: string): Promise<{ pubkey: string; uid?: string } | Response> {
  const auth = request.headers.get("authorization") || "";
  if (auth.toLowerCase().startsWith("bearer ")) {
    const fb = await verifyFirebaseIdToken(request, env);
    if (fb instanceof Response) return fb;
    // Resolve pubkey from binding
    const reg = fcmRegistryStub(env);
    const lookup = await reg.fetch("https://do/firebase-lookup", { method: "POST", body: JSON.stringify({ uid: fb.uid }) });
    const data = await lookup.json().catch(() => ({} as any)) as any;
    const pubkey = normalizePubkey(data?.pubkey || "");
    if (!isHexPubkey(pubkey)) return err("Akun belum terhubung. Silakan masuk ulang.", 401, { code: "FIREBASE_BINDING_NOT_FOUND" });
    return { pubkey, uid: fb.uid };
  }
  const nip = await verifyNip98(new Request(request.url, { method: request.method, headers: request.headers, body: rawBody }), env, rawBody);
  if (nip instanceof Response) return nip;
  return { pubkey: nip.pubkey };
}

async function handleFirebaseBind(request: Request, env: Env): Promise<Response> {
  const raw = await request.text();
  const fb = await verifyFirebaseIdToken(request, env);
  if (fb instanceof Response) return fb;
  let body: any = {};
  if (raw) { try { body = JSON.parse(raw); } catch { return err("Invalid JSON body", 400); } }
  // Proof-of-possession: client sends nostrProof (NIP-98 token) signed by the Nostr key.
  const proofToken = safeString(body.nostrProof || "", 20000).trim();
  if (!proofToken) return err("nostrProof required", 400);
  const proofReq = new Request(request.url, { method: "POST", headers: new Headers({ "authorization": `Nostr ${proofToken}` }), body: raw });
  const proof = await verifyNip98(proofReq, env, "");
  if (proof instanceof Response) return proof;
  const pubkey = proof.pubkey;
  const npub = safeString(body.npub || "", 200).trim();
  const displayName = safeString(body.displayName || fb.name || "", 200).trim();
  const email = safeString(body.email || fb.email || "", 320).trim();
  const reg = fcmRegistryStub(env);
  return reg.fetch("https://do/firebase-bind", {
    method: "POST",
    body: JSON.stringify({ uid: fb.uid, pubkey, npub, displayName, email }),
  });
}

async function handleAuthFcm(request: Request, env: Env): Promise<Response> {
  const raw = await request.text();
  const authed = await verifyAuthPubkey(new Request(request.url, { method: request.method, headers: request.headers, body: raw }), env, raw);
  if (authed instanceof Response) return authed;
  let body: any = {};
  if (raw) { try { body = JSON.parse(raw); } catch { return err("Invalid JSON body", 400); } }
  const pubkey = authed.pubkey;
  const fcmToken = safeString(body.fcmToken, 2048).trim();
  const platform = safeString(body.platform || "android", 32);
  if (!fcmToken) return err("fcmToken required", 400);

  // Global token->pubkey dedupe: move token ownership across accounts (handles offline switch/reinstall).
  const reg = fcmRegistryStub(env);
  const bindRes = await reg.fetch("https://do/bind", { method: "POST", body: JSON.stringify({ pubkey, fcmToken }) });
  const bindData = await bindRes.json().catch(() => ({} as any)) as any;
  const previousPubkey = normalizePubkey(bindData?.previousPubkey || "");
  if (previousPubkey && isHexPubkey(previousPubkey) && previousPubkey !== pubkey) {
    await presenceStub(env, previousPubkey).fetch("https://do/internal/auth/fcm/delete", {
      method: "POST", body: JSON.stringify({ pubkey: previousPubkey, fcmToken }),
    });
  }

  // If client indicates old pubkey (best-effort cleanup), delete token from old DO too.
  const oldPubkey = normalizePubkey(body.oldPubkey || "");
  if (oldPubkey && isHexPubkey(oldPubkey) && oldPubkey !== pubkey && oldPubkey !== previousPubkey) {
    await presenceStub(env, oldPubkey).fetch("https://do/internal/auth/fcm/delete", {
      method: "POST", body: JSON.stringify({ pubkey: oldPubkey, fcmToken }),
    });
  }

  const stub = presenceStub(env, pubkey);
  const res = await stub.fetch("https://do/internal/auth/fcm", {
    method: "POST",
    body: JSON.stringify({ pubkey, fcmToken, platform }),
  });
  return res;
}

async function handleDeleteFcm(request: Request, env: Env): Promise<Response> {
  const raw = await request.text();
  const authed = await verifyAuthPubkey(new Request(request.url, { method: request.method, headers: request.headers, body: raw }), env, raw);
  if (authed instanceof Response) return authed;
  let body: any = {};
  if (raw) { try { body = JSON.parse(raw); } catch { return err("Invalid JSON body", 400); } }
  const pubkey = authed.pubkey;
  const fcmToken = safeString(body.fcmToken, 2048).trim();
  if (!fcmToken) return err("fcmToken required", 400);

  // Only delete if global registry still maps token to this pubkey.
  const reg = fcmRegistryStub(env);
  const unbindRes = await reg.fetch("https://do/unbind", { method: "POST", body: JSON.stringify({ pubkey, fcmToken }) });
  const unbindData = await unbindRes.json().catch(() => ({} as any)) as any;
  if (!unbindData?.deleted) {
    return json({ ok: true, deleted: false, reason: unbindData?.reason || "not_owner" });
  }

  const stub = presenceStub(env, pubkey);
  return stub.fetch("https://do/internal/auth/fcm/delete", {
    method: "POST",
    body: JSON.stringify({ pubkey, fcmToken }),
  });
}

async function handlePresenceWs(request: Request, env: Env): Promise<Response> {
  // Verify once against the public URL. DO trusts the internal verified header.
  const url = new URL(request.url);
  const target = normalizePubkey(url.searchParams.get("pubkey") || "");
  const authed = await verifyAuthPubkey(request, env, "");
  if (authed instanceof Response) return authed;
  const owner = target && isHexPubkey(target) ? target : authed.pubkey;
  const role = owner === authed.pubkey ? "owner" : "watcher";

  const headers = new Headers(request.headers);
  headers.delete("x-verified-pubkey"); // never trust client-supplied value
  headers.delete("x-verified-role");
  headers.set("x-verified-pubkey", authed.pubkey);
  headers.set("x-verified-role", role);

  const stub = presenceStub(env, owner);
  return stub.fetch(new Request(new URL("/ws" + url.search, "https://do").toString(), {
    method: request.method,
    headers,
  }));
}

async function handleRoomWs(request: Request, env: Env, roomId: string): Promise<Response> {
  // Verify once against the public URL. DO trusts the internal verified header.
  const url = new URL(request.url);
  const authed = await verifyAuthPubkey(request, env, "");
  if (authed instanceof Response) return authed;

  const headers = new Headers(request.headers);
  headers.delete("x-verified-pubkey"); // never trust client-supplied value
  headers.set("x-verified-pubkey", authed.pubkey);

  const stub = roomStub(env, roomId);
  return stub.fetch(new Request(new URL("/ws" + url.search, "https://do").toString(), {
    method: request.method,
    headers,
  }));
}

async function handleMatchmakingJoin(request: Request, env: Env): Promise<Response> {
  const raw = await request.text();
  const authed = await verifyAuthPubkey(new Request(request.url, { method: request.method, headers: request.headers, body: raw }), env, raw);
  if (authed instanceof Response) return authed;
  let body: any = {};
  if (raw) { try { body = JSON.parse(raw); } catch { return err("Invalid JSON body", 400); } }
  body.pubkey = authed.pubkey;
  return matchmakerStub(env).fetch("https://do/join", { method: "POST", body: JSON.stringify(body) });
}

async function handleCallInitiate(request: Request, env: Env): Promise<Response> {
  const raw = await request.text();
  const authed = await verifyAuthPubkey(new Request(request.url, { method: request.method, headers: request.headers, body: raw }), env, raw);
  if (authed instanceof Response) return authed;
  let body: any = {};
  if (raw) { try { body = JSON.parse(raw); } catch { return err("Invalid JSON body", 400); } }
  const callId = safeString(body.callId || crypto.randomUUID(), 128);
  const calleePubkeys = Array.isArray(body.calleePubkeys) ? body.calleePubkeys.map(normalizePubkey).filter(isHexPubkey) : [];
  const kind = body.kind === "group" ? "group" : "direct";
  const mode = body.mode === "video" ? "video" : "voice";
  if (kind === "direct" && calleePubkeys.length !== 1) return err("Direct call requires exactly 1 callee", 400);
  if (calleePubkeys.length === 0) return err("calleePubkeys required", 400);

  const stub = callStub(env, callId);
  const initRes = await stub.fetch("https://do/internal/initiate", {
    method: "POST",
    body: JSON.stringify({
      callId,
      callerPubkey: authed.pubkey,
      calleePubkeys,
      kind,
      mode,
      roomName: safeString(body.roomName || `randooom-call-${callId}`, 200),
    }),
  });
  return initRes;
}

async function handleCallAction(request: Request, env: Env, callId: string): Promise<Response> {
  const raw = await request.text();
  const authed = await verifyAuthPubkey(new Request(request.url, { method: request.method, headers: request.headers, body: raw }), env, raw);
  if (authed instanceof Response) return authed;
  let body: any = {};
  if (raw) { try { body = JSON.parse(raw); } catch { return err("Invalid JSON body", 400); } }
  const action = safeString(body.action, 32);
  const stub = callStub(env, callId);
  return stub.fetch("https://do/internal/action", {
    method: "POST",
    body: JSON.stringify({ action, actorPubkey: authed.pubkey }),
  });
}

async function handleLiveKitToken(request: Request, env: Env): Promise<Response> {
  const raw = await request.text();
  const authed = await verifyAuthPubkey(new Request(request.url, { method: request.method, headers: request.headers, body: raw }), env, raw);
  if (authed instanceof Response) return authed;
  let body: any = {};
  if (raw) { try { body = JSON.parse(raw); } catch { return err("Invalid JSON body", 400); } }
  const scope = safeString(body.scope || "call", 32); // "call" | "room"
  const pubkey = authed.pubkey;

  if (scope === "call") {
    const callId = safeString(body.callId, 128);
    if (!callId) return err("callId required", 400);
    const stub = callStub(env, callId);
    const stateRes = await stub.fetch("https://do/internal/state");
    if (!stateRes.ok) return err("Call not found", 404);
    const stateData = await stateRes.json() as any;
    const call = stateData.call;
    if (!call) return err("Call not found", 404);
    const participants = [call.callerPubkey, ...(call.calleePubkeys || [])].map(normalizePubkey);
    if (!participants.includes(pubkey)) return err("Forbidden", 403);
    if (!["ACCEPTED", "ACTIVE"].includes(String(call.state))) {
      return err("Call not in joinable state", 409, { state: call.state });
    }
    const token = await createLiveKitToken(env, {
      identity: pubkey,
      roomName: String(call.roomName || `randooom-call-${callId}`),
      ttlSec: 600,
      canPublish: true,
      canSubscribe: true,
      canPublishData: true,
    });
    return json({ ok: true, ...token, roomName: call.roomName, callId });
  }

  if (scope === "room") {
    const roomId = safeString(body.roomId, 128);
    if (!roomId) return err("roomId required", 400);
    const stub = roomStub(env, roomId);
    const stateRes = await stub.fetch("https://do/internal/state");
    if (!stateRes.ok) return err("Room not found", 404);
    const stateData = await stateRes.json() as any;
    const members = (stateData.members || []) as any[];
    const me = members.find((m: any) => normalizePubkey(m.pubkey) === pubkey);
    if (!me) return err("Not a room member", 403);
    if (me.banned) return err("Banned from room", 403);
    const token = await createLiveKitToken(env, {
      identity: pubkey,
      roomName: `randooom-room-${roomId}`,
      ttlSec: 600,
      canPublish: true,
      canSubscribe: true,
      canPublishData: true,
    });
    return json({ ok: true, ...token, roomName: `randooom-room-${roomId}`, roomId });
  }

  return err("Invalid scope", 400);
}

async function handleAiBotInfo(env: Env): Promise<Response> {
  const keypair = loadBotKeypair(env);
  const { model, dailyLimit, maxInputChars } = getAiConfig(env);
  const { imageModel, imageDailyLimit } = getAiImageConfig(env);
  return json({
    ok: true,
    handle: AI_BOT_HANDLE,
    pubkey: keypair?.pubkeyHex || "",
    model,
    imageModel,
    dailyLimit,
    imageDailyLimit,
    maxInputChars,
    configured: Boolean(keypair && (env.GEMINI_API_KEY || "").trim()),
    imageConfigured: Boolean((env.GEMINI_API_KEY || "").trim()),
  });
}

async function handleAiReply(request: Request, env: Env): Promise<Response> {
  const auth = request.headers.get("authorization") || "";
  if (!auth.toLowerCase().startsWith("bearer ")) {
    return err("Firebase ID Token wajib disertakan.", 401, { code: "FIREBASE_TOKEN_REQUIRED" });
  }
  const fb = await verifyFirebaseIdToken(request, env);
  if (fb instanceof Response) return fb;

  const raw = await request.text();
  let body: any = {};
  if (raw) {
    try { body = JSON.parse(raw); } catch { return err("Format JSON tidak valid.", 400); }
  }

  const { dailyLimit, maxInputChars } = getAiConfig(env);
  const rootEventId = normalizeHexId(body.rootEventId);
  const replyToEventId = normalizeHexId(body.replyToEventId);
  const authorPubkey = normalizeHexId(body.authorPubkey);
  const rawPostContent = String(body.postContent ?? "");
  const rawCommentContent = String(body.commentContent ?? "");
  const rawPostImageDataUrl = String(body.postImageDataUrl ?? "");

  if (!isHexPubkey(rootEventId)) return err("rootEventId tidak valid.", 400);
  if (!isHexPubkey(replyToEventId)) return err("replyToEventId tidak valid.", 400);
  if (!isHexPubkey(authorPubkey)) return err("authorPubkey tidak valid.", 400);

  if (isMediaOrBase64Payload(rawCommentContent)) {
    return err("@randooomAI hanya mendukung pertanyaan teks.", 400, { code: "TEXT_ONLY" });
  }
  const commentContent = safeString(rawCommentContent.trim(), maxInputChars);
  if (!commentContent) {
    return err("Pertanyaan untuk @randooomAI tidak boleh kosong.", 400);
  }
  const postImage =
    parsePostImageDataUrl(rawPostImageDataUrl) ||
    parsePostImageDataUrl(rawPostContent);
  const postContent = postImage || isMediaOrBase64Payload(rawPostContent)
    ? ""
    : safeString(rawPostContent.trim(), MAX_POST_CONTEXT_CHARS);

  const keypair = loadBotKeypair(env);
  if (!keypair || !(env.GEMINI_API_KEY || "").trim()) {
    return err("Layanan @randooomAI belum dikonfigurasi.", 503, { code: "AI_NOT_CONFIGURED" });
  }

  // Prevent infinite self-reply loops
  if (authorPubkey === keypair.pubkeyHex) {
    return json({ ok: true, skipped: true, reason: "self_mention", pubkey: keypair.pubkeyHex });
  }

  // Atomic daily rate limit per Firebase uid via Durable Object SQLite
  const reg = fcmRegistryStub(env);
  const quotaRes = await reg.fetch("https://do/ai-quota/consume", {
    method: "POST",
    body: JSON.stringify({ uid: fb.uid, limit: dailyLimit }),
  });
  const quotaData = await quotaRes.json().catch(() => ({} as any)) as any;
  if (quotaRes.status === 429 || !quotaData?.ok) {
    return err(
      quotaData?.error || `Batas tanya @randooomAI harian kamu sudah tercapai (${dailyLimit}/${dailyLimit}). Coba lagi besok.`,
      429,
      { code: "AI_DAILY_LIMIT", remainingQuota: 0, limit: dailyLimit }
    );
  }
  const remainingQuota = Number(quotaData.remaining ?? 0);
  const quotaDay = String(quotaData.day || "");

  const gemini = await callGeminiForFeedReply(env, postContent, commentContent, maxInputChars, postImage);
  if (!gemini.ok) {
    // Refund quota when upstream fails so user isn't penalized
    await reg.fetch("https://do/ai-quota/refund", {
      method: "POST",
      body: JSON.stringify({ uid: fb.uid, day: quotaDay }),
    }).catch(() => {});
    return err(gemini.message, gemini.status, { code: "AI_UPSTREAM_ERROR" });
  }

  const event = await signFeedAiReplyEvent(keypair, {
    rootEventId,
    replyToEventId,
    authorPubkey,
    content: gemini.text,
  });

  const relays = normalizeRelayList(body.relays);
  const broadcast = await broadcastNostrEvent(event, relays);

  return json({
    ok: true,
    eventId: event.id,
    pubkey: keypair.pubkeyHex,
    content: event.content,
    remainingQuota,
    event,
    broadcast,
  });
}

async function handleAiImage(request: Request, env: Env): Promise<Response> {
  const auth = request.headers.get("authorization") || "";
  if (!auth.toLowerCase().startsWith("bearer ")) {
    return err("Firebase ID Token wajib disertakan.", 401, { code: "FIREBASE_TOKEN_REQUIRED" });
  }
  const fb = await verifyFirebaseIdToken(request, env);
  if (fb instanceof Response) return fb;

  const raw = await request.text();
  let body: any = {};
  if (raw) {
    try { body = JSON.parse(raw); } catch { return err("Format JSON tidak valid.", 400); }
  }

  const prompt = safeString(String(body.prompt ?? "").trim(), MAX_IMAGE_PROMPT_CHARS);
  if (!prompt) {
    return err("Deskripsi gambar tidak boleh kosong.", 400);
  }
  if (isMediaOrBase64Payload(prompt)) {
    return err("Masukkan deskripsi teks untuk membuat gambar.", 400, { code: "TEXT_ONLY" });
  }

  if (!(env.GEMINI_API_KEY || "").trim()) {
    return err("Layanan pembuat gambar AI belum dikonfigurasi.", 503, { code: "AI_NOT_CONFIGURED" });
  }

  const { imageDailyLimit } = getAiImageConfig(env);
  const reg = fcmRegistryStub(env);
  const quotaRes = await reg.fetch("https://do/ai-quota/consume", {
    method: "POST",
    body: JSON.stringify({ uid: fb.uid, bucket: "image", limit: imageDailyLimit }),
  });
  const quotaData = await quotaRes.json().catch(() => ({} as any)) as any;
  if (quotaRes.status === 429 || !quotaData?.ok) {
    return err(
      quotaData?.error || `Batas buat gambar AI harian kamu sudah tercapai (${imageDailyLimit}/${imageDailyLimit}). Coba lagi besok.`,
      429,
      { code: "AI_IMAGE_DAILY_LIMIT", remainingQuota: 0, limit: imageDailyLimit }
    );
  }

  const remainingQuota = Number(quotaData.remaining ?? 0);
  const quotaDay = String(quotaData.day || "");

  const generated = await callGeminiForImageGeneration(env, prompt, body.aspectRatio);
  if (!generated.ok) {
    await reg.fetch("https://do/ai-quota/refund", {
      method: "POST",
      body: JSON.stringify({ uid: fb.uid, bucket: "image", day: quotaDay }),
    }).catch(() => {});
    return err(generated.message, generated.status, { code: "AI_IMAGE_UPSTREAM_ERROR" });
  }

  return json({
    ok: true,
    mimeType: generated.mimeType,
    imageBase64: generated.imageBase64,
    caption: generated.caption,
    aspectRatio: generated.aspectRatio,
    remainingQuota,
    dailyLimit: imageDailyLimit,
  });
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);
    const path = url.pathname;
    const method = request.method.toUpperCase();

    if (method === "OPTIONS") {
      return withCors(env, new Response(null, { status: 204 }));
    }

    try {
      let res: Response;
      if (method === "GET" && path === "/health") {
        res = json({ ok: true, service: "randooom-backend", ts: Date.now() });
      } else if (method === "GET" && path === "/v1/ai/bot-info") {
        res = await handleAiBotInfo(env);
      } else if (method === "POST" && path === "/v1/ai/reply") {
        res = await handleAiReply(request, env);
      } else if (method === "POST" && path === "/v1/ai/image") {
        res = await handleAiImage(request, env);
      } else if (method === "POST" && path === "/v1/auth/fcm") {
        res = await handleAuthFcm(request, env);
      } else if (method === "POST" && path === "/v1/auth/firebase-bind") {
        res = await handleFirebaseBind(request, env);
      } else if (method === "DELETE" && path === "/v1/auth/fcm") {
        res = await handleDeleteFcm(request, env);
      } else if (method === "GET" && path === "/v1/ws/presence") {
        return await handlePresenceWs(request, env); // WS upgrade response (no CORS wrapping)
      } else if (method === "GET" && path.startsWith("/v1/ws/room/")) {
        let roomId = "";
        try { roomId = decodeURIComponent(path.slice("/v1/ws/room/".length)).trim(); } catch { return withCors(env, err("Invalid roomId encoding", 400)); }
        if (!roomId) return withCors(env, err("roomId required", 400));
        return await handleRoomWs(request, env, roomId);
      } else if (method === "POST" && path === "/v1/matchmaking/join") {
        res = await handleMatchmakingJoin(request, env);
      } else if (method === "POST" && path === "/v1/calls/initiate") {
        res = await handleCallInitiate(request, env);
      } else if (method === "POST" && path.startsWith("/v1/calls/") && path.endsWith("/action")) {
        let callId = "";
        try { callId = decodeURIComponent(path.slice("/v1/calls/".length, -"/action".length)).trim(); } catch { return withCors(env, err("Invalid callId encoding", 400)); }
        if (!callId) res = err("callId required", 400);
        else res = await handleCallAction(request, env, callId);
      } else if (method === "POST" && path === "/v1/livekit/token") {
        res = await handleLiveKitToken(request, env);
      } else if (method === "GET" && (path === "/privacy-policy" || path === "/privacy")) {
        res = new Response(PRIVACY_POLICY_HTML, {
          status: 200,
          headers: {
            "content-type": "text/html; charset=utf-8",
            "cache-control": "public, max-age=300",
          },
        });
      } else {
        res = err("Not found", 404);
      }
      return withCors(env, res);
    } catch (e: any) {
      console.error("[worker] error", e?.stack || e);
      return withCors(env, err("Internal error", 500, { detail: String(e?.message || e) }));
    }
  },
};
