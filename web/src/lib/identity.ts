import { bytesToHex, hexToBytes } from '@noble/hashes/utils'
import { generateSecretKey, getPublicKey, nip19 } from 'nostr-tools'
import { normalizePubkey } from './protocol'

const STORAGE_PREFIX = 'randooom2_nostr_keys_'

function keyForUid(uid: string): string {
  const safe = (uid || 'default').replace(/[^A-Za-z0-9_-]/g, '_')
  return `${STORAGE_PREFIX}${safe}`
}

export type LocalIdentity = {
  uid: string
  privHex: string
  pubHex: string
  npub: string
  nsec: string
}

export function hasLocalKey(uid: string): boolean {
  return !!localStorage.getItem(keyForUid(uid))
}

export function loadLocalIdentity(uid: string): LocalIdentity | null {
  const raw = localStorage.getItem(keyForUid(uid))
  if (!raw) return null
  try {
    const parsed = JSON.parse(raw) as { privHex?: string }
    const privHex = (parsed.privHex || '').trim().toLowerCase()
    if (!/^[0-9a-f]{64}$/.test(privHex)) return null
    return identityFromPrivHex(uid, privHex)
  } catch {
    return null
  }
}

export function identityFromPrivHex(uid: string, privHex: string): LocalIdentity {
  const clean = privHex.trim().toLowerCase()
  if (!/^[0-9a-f]{64}$/.test(clean) || /^0+$/.test(clean)) {
    throw new Error('Kunci privat tidak valid.')
  }
  const privBytes = hexToBytes(clean)
  const pubHex = normalizePubkey(getPublicKey(privBytes))
  const npub = nip19.npubEncode(pubHex)
  const nsec = nip19.nsecEncode(privBytes)
  return { uid, privHex: clean, pubHex, npub, nsec }
}

export function generateIdentity(uid: string): LocalIdentity {
  const sk = generateSecretKey()
  const privHex = bytesToHex(sk)
  const ident = identityFromPrivHex(uid, privHex)
  saveIdentity(ident)
  return ident
}

export function saveIdentity(ident: LocalIdentity): void {
  localStorage.setItem(keyForUid(ident.uid), JSON.stringify({ privHex: ident.privHex }))
}

export function importNsecOrHex(uid: string, input: string): LocalIdentity {
  const raw = input.trim()
  let privHex = ''
  if (raw.startsWith('nsec1')) {
    const decoded = nip19.decode(raw)
    if (decoded.type !== 'nsec') throw new Error('Format nsec tidak valid.')
    const bytes = decoded.data as Uint8Array
    privHex = bytesToHex(bytes)
  } else {
    privHex = raw.toLowerCase()
  }
  const ident = identityFromPrivHex(uid, privHex)
  saveIdentity(ident)
  return ident
}

export function clearLocalIdentity(uid: string): void {
  localStorage.removeItem(keyForUid(uid))
}
