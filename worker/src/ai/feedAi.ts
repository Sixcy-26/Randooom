import { schnorr } from "@noble/curves/secp256k1";
import { bytesToHex } from "@noble/hashes/utils";
import { isHexPubkey, normalizePubkey, nowSec, safeString } from "../types";
import type { Env } from "../types";

export const AI_BOT_HANDLE = "@randooomAI";
export const AI_CLIENT_TAG = "randooom-ai";
export const DEFAULT_GEMINI_MODEL = "gemini-3.1-flash-lite";
export const DEFAULT_AI_DAILY_LIMIT = 15;
export const DEFAULT_AI_MAX_INPUT_CHARS = 500;
export const MAX_POST_CONTEXT_CHARS = 800;
export const MAX_AI_REPLY_CHARS = 500;
export const MAX_POST_IMAGE_DATA_URL_LENGTH = 140_000;

export interface ParsedImageData {
  mimeType: "image/jpeg" | "image/png" | "image/webp";
  base64Data: string;
}

export const DEFAULT_NOSTR_RELAYS = [
  "wss://relay.damus.io",
  "wss://nos.lol",
  "wss://relay.primal.net",
  "wss://relay.snort.social",
  "wss://purplepag.es",
];

const SYSTEM_INSTRUCTION =
  "Kamu adalah @randooomAI, asisten AI resmi di dalam aplikasi Randooom 2.0. " +
  "Jawab pertanyaan pengguna dengan ramah, jelas, singkat, dan natural dalam bahasa Indonesia. " +
  "Maksimal 2-3 paragraf pendek (ideal di bawah 450 karakter) agar enak dibaca di kolom komentar Feed.";

export interface NostrEvent {
  id: string;
  pubkey: string;
  created_at: number;
  kind: number;
  tags: string[][];
  content: string;
  sig: string;
}

export interface BotKeypair {
  privkey: Uint8Array;
  pubkeyHex: string;
}

export interface RelayBroadcastResult {
  accepted: string[];
  failed: string[];
}

const BECH32_CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l";
const BECH32_GEN = [0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3];

function bech32Polymod(values: number[]): number {
  let chk = 1;
  for (const v of values) {
    const b = chk >> 25;
    chk = ((chk & 0x1ffffff) << 5) ^ v;
    for (let i = 0; i < 5; i++) {
      if ((b >> i) & 1) chk ^= BECH32_GEN[i];
    }
  }
  return chk;
}

function bech32HrpExpand(hrp: string): number[] {
  const out: number[] = [];
  for (let i = 0; i < hrp.length; i++) out.push(hrp.charCodeAt(i) >> 5);
  out.push(0);
  for (let i = 0; i < hrp.length; i++) out.push(hrp.charCodeAt(i) & 31);
  return out;
}

function convertBits(data: number[], fromBits: number, toBits: number, pad: boolean): Uint8Array | null {
  let acc = 0;
  let bits = 0;
  const ret: number[] = [];
  const maxv = (1 << toBits) - 1;
  for (const value of data) {
    if (value < 0 || (value >> fromBits) !== 0) return null;
    acc = (acc << fromBits) | value;
    bits += fromBits;
    while (bits >= toBits) {
      bits -= toBits;
      ret.push((acc >> bits) & maxv);
    }
  }
  if (pad) {
    if (bits > 0) ret.push((acc << (toBits - bits)) & maxv);
  } else if (bits >= fromBits || ((acc << (toBits - bits)) & maxv)) {
    return null;
  }
  return new Uint8Array(ret);
}

function decodeNsecBech32(nsec: string): Uint8Array | null {
  const clean = nsec.trim().toLowerCase();
  const pos = clean.lastIndexOf("1");
  if (pos < 1 || pos + 7 > clean.length) return null;
  const hrp = clean.slice(0, pos);
  if (hrp !== "nsec") return null;
  const data: number[] = [];
  for (let i = pos + 1; i < clean.length; i++) {
    const idx = BECH32_CHARSET.indexOf(clean[i]);
    if (idx === -1) return null;
    data.push(idx);
  }
  if (bech32Polymod([...bech32HrpExpand(hrp), ...data]) !== 1) return null;
  const payload = convertBits(data.slice(0, -6), 5, 8, false);
  if (!payload || payload.length !== 32) return null;
  return payload;
}

function hexToBytes(hex: string): Uint8Array {
  const clean = hex.trim().toLowerCase();
  const out = new Uint8Array(clean.length / 2);
  for (let i = 0; i < out.length; i++) {
    out[i] = parseInt(clean.slice(i * 2, i * 2 + 2), 16);
  }
  return out;
}

export function loadBotKeypair(env: Env): BotKeypair | null {
  const raw = (env.AI_BOT_NSEC || "").trim();
  if (!raw) return null;

  let privkey: Uint8Array | null = null;
  if (raw.toLowerCase().startsWith("nsec1")) {
    privkey = decodeNsecBech32(raw);
  } else if (/^[0-9a-f]{64}$/i.test(raw)) {
    privkey = hexToBytes(raw);
  }
  if (!privkey || privkey.length !== 32) return null;

  try {
    const pubkeyHex = bytesToHex(schnorr.getPublicKey(privkey)).toLowerCase();
    if (!isHexPubkey(pubkeyHex)) return null;
    return { privkey, pubkeyHex };
  } catch {
    return null;
  }
}

export function getAiConfig(env: Env) {
  const model = (env.GEMINI_MODEL || DEFAULT_GEMINI_MODEL).trim() || DEFAULT_GEMINI_MODEL;
  const limitRaw = Number(env.AI_DAILY_LIMIT_PER_USER ?? DEFAULT_AI_DAILY_LIMIT);
  const dailyLimit = Number.isFinite(limitRaw) && limitRaw > 0 ? Math.floor(limitRaw) : DEFAULT_AI_DAILY_LIMIT;
  const maxInputRaw = Number(env.AI_MAX_INPUT_CHARS ?? DEFAULT_AI_MAX_INPUT_CHARS);
  const maxInputChars = Number.isFinite(maxInputRaw) && maxInputRaw > 0 ? Math.floor(maxInputRaw) : DEFAULT_AI_MAX_INPUT_CHARS;
  return { model, dailyLimit, maxInputChars };
}

export function isMediaOrBase64Payload(text: string): boolean {
  const trimmed = text.trim().toLowerCase();
  if (trimmed.startsWith("data:image/") || trimmed.startsWith("data:video/") || trimmed.startsWith("data:audio/")) {
    return true;
  }
  // Reject huge unbroken base64-like blobs (> 240 chars without spaces)
  if (/^[a-z0-9+/=]{240,}$/i.test(trimmed)) {
    return true;
  }
  return false;
}

export function stripAiMention(commentContent: string): string {
  return commentContent.replace(/@randooomai\b/gi, "").replace(/\s+/g, " ").trim();
}

export function clampReplyForFeed(raw: string): string {
  const clean = raw.replace(/\r\n/g, "\n").trim();
  if (clean.length <= MAX_AI_REPLY_CHARS) return clean;
  return clean.slice(0, MAX_AI_REPLY_CHARS - 1).trimEnd() + "…";
}

export function parsePostImageDataUrl(raw: string): ParsedImageData | null {
  const trimmed = raw.trim();
  if (!trimmed || trimmed.length > MAX_POST_IMAGE_DATA_URL_LENGTH) return null;
  const m = trimmed.match(/^data:(image\/(?:jpeg|jpg|png|webp));base64,([A-Za-z0-9+/=\s]+)$/i);
  if (!m) return null;
  const rawMime = m[1].toLowerCase();
  const mimeType: ParsedImageData["mimeType"] =
    rawMime === "image/jpg" ? "image/jpeg" : (rawMime as ParsedImageData["mimeType"]);
  const base64Data = m[2].replace(/\s+/g, "");
  if (!base64Data || base64Data.length < 32) return null;
  return { mimeType, base64Data };
}

export async function callGeminiForFeedReply(
  env: Env,
  postContent: string,
  commentContent: string,
  maxInputChars: number,
  postImage: ParsedImageData | null = null
): Promise<{ ok: true; text: string } | { ok: false; status: number; message: string }> {
  const apiKey = (env.GEMINI_API_KEY || "").trim();
  if (!apiKey) {
    return { ok: false, status: 503, message: "Layanan @randooomAI belum dikonfigurasi." };
  }

  const { model } = getAiConfig(env);
  const cleanPost = safeString(postContent, MAX_POST_CONTEXT_CHARS).trim();
  const cleanComment = safeString(commentContent, maxInputChars).trim();
  const userQuestion = stripAiMention(cleanComment) || cleanComment;

  const promptParts: string[] = [];
  if (postImage) {
    promptParts.push("Pengguna mengomentari postingan foto yang terlampir.");
  } else if (cleanPost && !isMediaOrBase64Payload(cleanPost)) {
    promptParts.push(`Konteks postingan utama:\n"${cleanPost}"`);
  }
  promptParts.push(`Komentar/pertanyaan pengguna:\n"${userQuestion}"`);
  promptParts.push(
    "Balas langsung ke pengguna dalam bahasa Indonesia yang ramah, akurat, dan ringkas (maks 450 karakter, tanpa tanda kutip pembuka/penutup)."
  );

  const userContentParts: Array<Record<string, unknown>> = [];
  if (postImage) {
    userContentParts.push({
      inlineData: {
        mimeType: postImage.mimeType,
        data: postImage.base64Data,
      },
    });
  }
  userContentParts.push({ text: promptParts.join("\n\n") });

  const url = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent`;
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), postImage ? 20_000 : 15_000);

  try {
    const res = await fetch(url, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "x-goog-api-key": apiKey,
      },
      body: JSON.stringify({
        systemInstruction: {
          parts: [{ text: SYSTEM_INSTRUCTION }],
        },
        contents: [
          {
            role: "user",
            parts: userContentParts,
          },
        ],
        generationConfig: {
          temperature: 0.7,
          maxOutputTokens: postImage ? 400 : 320,
        },
      }),
      signal: controller.signal,
    });

    if (!res.ok) {
      if (res.status === 429) {
        return { ok: false, status: 429, message: "@randooomAI sedang ramai. Coba lagi sebentar ya." };
      }
      if (res.status === 401 || res.status === 403) {
        return { ok: false, status: 502, message: "Konfigurasi layanan AI tidak valid. Hubungi admin." };
      }
      return { ok: false, status: 502, message: "Layanan @randooomAI sedang mengalami gangguan. Coba lagi nanti." };
    }

    const data = (await res.json().catch(() => null)) as any;
    const blockReason = String(data?.promptFeedback?.blockReason || "");
    if (blockReason.toUpperCase() === "SAFETY") {
      return { ok: false, status: 400, message: "Maaf, @randooomAI tidak bisa menjawab pertanyaan tersebut." };
    }

    const parts = data?.candidates?.[0]?.content?.parts;
    const rawText = Array.isArray(parts)
      ? parts.map((p: any) => (typeof p?.text === "string" ? p.text : "")).filter(Boolean).join("\n").trim()
      : "";

    if (!rawText) {
      return { ok: false, status: 502, message: "@randooomAI belum bisa memberikan jawaban saat ini. Coba lagi nanti." };
    }

    return { ok: true, text: clampReplyForFeed(rawText) };
  } catch (e: any) {
    if (e?.name === "AbortError") {
      return { ok: false, status: 504, message: "@randooomAI butuh waktu terlalu lama merespons. Coba lagi ya." };
    }
    return { ok: false, status: 502, message: "Gagal menghubungi layanan @randooomAI. Coba lagi nanti." };
  } finally {
    clearTimeout(timer);
  }
}

export async function signFeedAiReplyEvent(
  keypair: BotKeypair,
  params: {
    rootEventId: string;
    replyToEventId: string;
    authorPubkey: string;
    content: string;
  }
): Promise<NostrEvent> {
  const createdAt = nowSec();
  const kind = 1;
  const tags: string[][] = [
    ["e", params.rootEventId, "", "root"],
    ["e", params.replyToEventId, "", "reply"],
    ["p", params.authorPubkey],
    ["client", AI_CLIENT_TAG],
  ];
  const commitment = JSON.stringify([0, keypair.pubkeyHex, createdAt, kind, tags, params.content]);
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(commitment));
  const id = bytesToHex(new Uint8Array(digest)).toLowerCase();
  const sig = bytesToHex(schnorr.sign(id, keypair.privkey)).toLowerCase();

  return {
    id,
    pubkey: keypair.pubkeyHex,
    created_at: createdAt,
    kind,
    tags,
    content: params.content,
    sig,
  };
}

export function normalizeRelayList(rawRelays: unknown): string[] {
  const list = Array.isArray(rawRelays) ? rawRelays : [];
  const valid = list
    .map(r => String(r ?? "").trim())
    .filter(r => r.startsWith("wss://") && r.length <= 200);
  const unique = Array.from(new Set(valid)).slice(0, 8);
  return unique.length > 0 ? unique : DEFAULT_NOSTR_RELAYS;
}

async function publishToSingleRelay(relayUrl: string, event: NostrEvent, timeoutMs = 4000): Promise<boolean> {
  const httpUrl = relayUrl.replace(/^wss:\/\//i, "https://").replace(/^ws:\/\//i, "http://");
  let ws: WebSocket | null = null;
  let timer: ReturnType<typeof setTimeout> | null = null;
  try {
    const resp = await fetch(httpUrl, {
      headers: { Upgrade: "websocket" },
    });
    const socket = (resp as any).webSocket as WebSocket | undefined;
    if (!socket) return false;
    ws = socket;
    ws.accept();

    return await new Promise<boolean>((resolve) => {
      let settled = false;
      const done = (ok: boolean) => {
        if (settled) return;
        settled = true;
        if (timer) clearTimeout(timer);
        try { ws?.close(1000, "done"); } catch { /* ignore */ }
        resolve(ok);
      };

      timer = setTimeout(() => done(false), timeoutMs);

      socket.addEventListener("message", (msgEv: MessageEvent) => {
        try {
          const arr = JSON.parse(String(msgEv.data));
          if (Array.isArray(arr) && arr[0] === "OK" && String(arr[1] || "").toLowerCase() === event.id) {
            done(Boolean(arr[2]));
          }
        } catch {
          // ignore non-JSON or unrelated frames
        }
      });
      socket.addEventListener("error", () => done(false));
      socket.addEventListener("close", () => done(false));

      try {
        socket.send(JSON.stringify(["EVENT", event]));
      } catch {
        done(false);
      }
    });
  } catch {
    if (timer) clearTimeout(timer);
    try { ws?.close(1000, "error"); } catch { /* ignore */ }
    return false;
  }
}

export async function broadcastNostrEvent(event: NostrEvent, relays: string[]): Promise<RelayBroadcastResult> {
  const targets = normalizeRelayList(relays);
  const outcomes = await Promise.all(
    targets.map(async (relay) => ({ relay, ok: await publishToSingleRelay(relay, event) }))
  );
  const accepted: string[] = [];
  const failed: string[] = [];
  for (const r of outcomes) {
    if (r.ok) accepted.push(r.relay);
    else failed.push(r.relay);
  }
  return { accepted, failed };
}

export const DEFAULT_GEMINI_IMAGE_MODEL = "gemini-2.5-flash-image";
export const DEFAULT_AI_IMAGE_DAILY_LIMIT = 5;
export const MAX_IMAGE_PROMPT_CHARS = 500;
const ALLOWED_IMAGE_ASPECT_RATIOS = new Set(["1:1", "3:4", "4:3", "9:16", "16:9"]);

export function getAiImageConfig(env: Env) {
  const imageModel = (env.GEMINI_IMAGE_MODEL || DEFAULT_GEMINI_IMAGE_MODEL).trim() || DEFAULT_GEMINI_IMAGE_MODEL;
  const limitRaw = Number(env.AI_IMAGE_DAILY_LIMIT_PER_USER ?? DEFAULT_AI_IMAGE_DAILY_LIMIT);
  const imageDailyLimit = Number.isFinite(limitRaw) && limitRaw > 0 ? Math.floor(limitRaw) : DEFAULT_AI_IMAGE_DAILY_LIMIT;
  return { imageModel, imageDailyLimit };
}

export function normalizeAspectRatio(raw: unknown): string {
  const value = String(raw ?? "").trim();
  return ALLOWED_IMAGE_ASPECT_RATIOS.has(value) ? value : "1:1";
}

export async function callGeminiForImageGeneration(
  env: Env,
  prompt: string,
  rawAspectRatio: unknown = "1:1"
): Promise<
  | { ok: true; mimeType: string; imageBase64: string; caption: string; aspectRatio: string }
  | { ok: false; status: number; message: string }
> {
  const apiKey = (env.GEMINI_API_KEY || "").trim();
  if (!apiKey) {
    return { ok: false, status: 503, message: "Layanan pembuat gambar AI belum dikonfigurasi." };
  }

  const cleanPrompt = safeString(prompt.trim(), MAX_IMAGE_PROMPT_CHARS);
  if (!cleanPrompt) {
    return { ok: false, status: 400, message: "Deskripsi gambar tidak boleh kosong." };
  }

  const { imageModel } = getAiImageConfig(env);
  const aspectRatio = normalizeAspectRatio(rawAspectRatio);
  const url = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(imageModel)}:generateContent`;
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 30_000);

  try {
    const res = await fetch(url, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "x-goog-api-key": apiKey,
      },
      body: JSON.stringify({
        contents: [
          {
            role: "user",
            parts: [{ text: cleanPrompt }],
          },
        ],
        generationConfig: {
          responseModalities: ["IMAGE", "TEXT"],
          imageConfig: {
            aspectRatio,
          },
        },
      }),
      signal: controller.signal,
    });

    if (!res.ok) {
      if (res.status === 429) {
        return { ok: false, status: 429, message: "Layanan gambar AI sedang ramai. Coba lagi sebentar ya." };
      }
      if (res.status === 401 || res.status === 403) {
        return { ok: false, status: 502, message: "Konfigurasi layanan gambar AI tidak valid. Hubungi admin." };
      }
      if (res.status === 404) {
        return { ok: false, status: 502, message: "Model pembuat gambar AI tidak tersedia saat ini." };
      }
      return { ok: false, status: 502, message: "Gagal membuat gambar AI. Coba ubah deskripsi atau coba lagi nanti." };
    }

    const data = (await res.json().catch(() => null)) as any;
    const blockReason = String(data?.promptFeedback?.blockReason || "");
    if (blockReason.toUpperCase() === "SAFETY") {
      return { ok: false, status: 400, message: "Maaf, deskripsi gambar diblokir oleh filter keamanan AI." };
    }

    const parts = data?.candidates?.[0]?.content?.parts;
    if (!Array.isArray(parts)) {
      return { ok: false, status: 502, message: "AI belum menghasilkan gambar untuk deskripsi ini. Coba deskripsi lain." };
    }

    let mimeType = "";
    let imageBase64 = "";
    const textPieces: string[] = [];

    for (const part of parts) {
      const inline = part?.inlineData || part?.inline_data;
      if (!imageBase64 && inline && typeof inline.data === "string" && inline.data.trim().length > 0) {
        mimeType = String(inline.mimeType || inline.mime_type || "image/png").trim().toLowerCase();
        imageBase64 = inline.data.replace(/\s+/g, "");
      } else if (typeof part?.text === "string" && part.text.trim().length > 0) {
        textPieces.push(part.text.trim());
      }
    }

    if (!imageBase64) {
      const finishReason = String(data?.candidates?.[0]?.finishReason || "").toUpperCase();
      if (finishReason === "SAFETY" || finishReason === "IMAGE_SAFETY") {
        return { ok: false, status: 400, message: "Maaf, gambar tidak dapat dibuat karena kebijakan keamanan AI." };
      }
      return { ok: false, status: 502, message: "AI hanya membalas teks tanpa gambar. Coba buat deskripsi yang lebih jelas." };
    }

    const caption = textPieces.join("\n").trim().slice(0, 400);
    return {
      ok: true,
      mimeType: mimeType.startsWith("image/") ? mimeType : "image/png",
      imageBase64,
      caption,
      aspectRatio,
    };
  } catch (e: any) {
    if (e?.name === "AbortError") {
      return { ok: false, status: 504, message: "Pembuatan gambar terlalu lama. Coba lagi sebentar ya." };
    }
    return { ok: false, status: 502, message: "Gagal menghubungi layanan gambar AI. Coba lagi nanti." };
  } finally {
    clearTimeout(timer);
  }
}

export function normalizeHexId(v: unknown): string {
  return normalizePubkey(v);
}
