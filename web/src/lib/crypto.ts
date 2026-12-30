import { secp256k1 } from '@noble/curves/secp256k1'
import { hkdf } from '@noble/hashes/hkdf'
import { sha256 } from '@noble/hashes/sha256'
import { bytesToHex, hexToBytes, utf8ToBytes, bytesToUtf8 } from '@noble/hashes/utils'

export const V3_GCM_PREFIX = 'enc:v3:gcm:'
export const V2_GCM_PREFIX = 'enc:v2:gcm:'
export const DECRYPT_FAIL_PLACEHOLDER = '[Pesan terenkripsi tidak dapat didekripsi]'

function b64encode(bytes: Uint8Array): string {
  let bin = ''
  for (const b of bytes) bin += String.fromCharCode(b)
  return btoa(bin)
}
function b64decode(s: string): Uint8Array {
  const bin = atob(s)
  const out = new Uint8Array(bin.length)
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i)
  return out
}

function aadForDm(_senderPubkey: string, _recipientPubkey: string): Uint8Array {
  // Must match Android: "randooom-dm-v3||"
  return utf8ToBytes('randooom-dm-v3||')
}

export function dmKey32(localPrivKeyHex: string, localPubkeyHex: string, peerPubkeyHex: string): Uint8Array {
  const priv = hexToBytes(localPrivKeyHex.trim().toLowerCase())
  const peerX = hexToBytes(peerPubkeyHex.trim().toLowerCase())
  if (priv.length !== 32) throw new Error('Invalid local private key')
  if (peerX.length !== 32) throw new Error('Invalid peer public key')
  // Match Android: compressed = 0x02 + x, sharedPoint = pubKeyTweakMul(compressed, priv), shared = SHA256(sharedPoint)
  const compressed = new Uint8Array(33)
  compressed[0] = 0x02
  compressed.set(peerX, 1)
  const point = secp256k1.ProjectivePoint.fromHex(bytesToHex(compressed))
  const sharedPoint = point.multiply(BigInt('0x' + bytesToHex(priv)))
  const sharedPointBytes = sharedPoint.toRawBytes(true) // compressed (33 bytes), same as secp256k1 Java pubKeyTweakMul result
  const shared = sha256(sharedPointBytes)

  const sorted = [localPubkeyHex.trim().toLowerCase(), peerPubkeyHex.trim().toLowerCase()].sort()
  const info = utf8ToBytes(`randooom-dm-v3|${sorted[0]}|${sorted[1]}`)
  const salt = utf8ToBytes('randooom-dm-salt-v3')
  return hkdf(sha256, shared, salt, info, 32)
}

async function importAesGcmKey(key32: Uint8Array): Promise<CryptoKey> {
  // Ensure we pass an ArrayBuffer-backed view (TS/lib.dom BufferSource typing)
  const raw = new Uint8Array(key32)
  return crypto.subtle.importKey('raw', raw, { name: 'AES-GCM' }, false, ['encrypt', 'decrypt'])
}

export async function encryptV3Gcm(plainText: string, key32: Uint8Array, aad: Uint8Array = new Uint8Array()): Promise<string> {
  if (key32.length !== 32) throw new Error('Invalid key length')
  if (!plainText) return plainText
  const iv = crypto.getRandomValues(new Uint8Array(12))
  const key = await importAesGcmKey(key32)
  const params: AesGcmParams = { name: 'AES-GCM', iv, tagLength: 128 }
  if (aad.length) params.additionalData = new Uint8Array(aad)
  const ct = new Uint8Array(await crypto.subtle.encrypt(params, key, utf8ToBytes(plainText)))
  return `${V3_GCM_PREFIX}${b64encode(iv)}:${b64encode(ct)}`
}

export async function decryptV3Gcm(cipherText: string, key32: Uint8Array, aad: Uint8Array = new Uint8Array()): Promise<string> {
  if (key32.length !== 32) throw new Error('Invalid key length')
  const body = cipherText.slice(V3_GCM_PREFIX.length)
  const parts = body.split(':')
  if (parts.length !== 2) throw new Error('Invalid v3 payload')
  const iv = b64decode(parts[0])
  const ct = b64decode(parts[1])
  if (iv.length !== 12 || ct.length === 0) throw new Error('Invalid v3 payload')
  const key = await importAesGcmKey(key32)
  const params: AesGcmParams = { name: 'AES-GCM', iv, tagLength: 128 }
  if (aad.length) params.additionalData = new Uint8Array(aad)
  const plain = new Uint8Array(await crypto.subtle.decrypt(params, key, ct))
  return bytesToUtf8(plain)
}

export async function encryptDm(plainText: string, localPrivHex: string, localPubHex: string, peerPubHex: string): Promise<string> {
  const key = dmKey32(localPrivHex, localPubHex, peerPubHex)
  try {
    return await encryptV3Gcm(plainText, key, aadForDm(localPubHex, peerPubHex))
  } finally {
    key.fill(0)
  }
}

export async function decryptDm(cipherText: string, localPrivHex: string, localPubHex: string, peerPubHex: string, senderPubHex: string, recipientPubHex: string): Promise<string> {
  const key = dmKey32(localPrivHex, localPubHex, peerPubHex)
  try {
    return await decryptV3Gcm(cipherText, key, aadForDm(senderPubHex, recipientPubHex))
  } finally {
    key.fill(0)
  }
}

export function isEncryptedPayload(value: string): boolean {
  return value.startsWith(V3_GCM_PREFIX) || value.startsWith(V2_GCM_PREFIX)
}
