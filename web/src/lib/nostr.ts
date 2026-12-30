import { finalizeEvent, getPublicKey, type EventTemplate, type VerifiedEvent } from 'nostr-tools'
import { SimplePool } from 'nostr-tools/pool'
import { APP_TAG, CLIENT_TAG_VALUE, GLOBAL_CHAT_TAG, TAG_GLOBAL, TAG_DM, TAG_PROFILE, TAG_PRESENCE, D_PRESENCE, normalizePubkey } from './protocol'
import { bytesToHex, hexToBytes } from '@noble/hashes/utils'

export type RandooomWireMessage = {
  id: string
  type: string
  senderId: string
  senderName: string
  senderUsername: string
  targetId?: string
  groupId?: string
  content: string
  timestamp: number
  msgStatus?: number
  isTyping?: boolean
  replyToId?: string
  replyToName?: string
  replyToContent?: string
  reactions?: Record<string, string>
  nostrEventId?: string
  mentions?: string[]
}

export function getRelays(): string[] {
  const raw = (import.meta.env.VITE_NOSTR_RELAYS as string | undefined) || ''
  const list = raw.split(',').map(s => s.trim()).filter(Boolean)
  return list.length ? list : ['wss://relay.damus.io', 'wss://nos.lol', 'wss://relay.nostr.band']
}

export function makePool() {
  return new SimplePool()
}

export function pubFromPriv(privHex: string): string {
  return normalizePubkey(getPublicKey(hexToBytes(privHex)))
}

export function signAppMessage(params: {
  privHex: string
  contentJson: string
  createdAtSec?: number
  appTag?: string
  targetPubKey?: string | null
  mentionPubkeys?: string[]
  extraTags?: string[][]
}): VerifiedEvent {
  const created_at = params.createdAtSec ?? Math.floor(Date.now() / 1000)
  const tags: string[][] = [
    ['t', APP_TAG],
    ['client', CLIENT_TAG_VALUE],
  ]
  const appTag = (params.appTag || '').trim()
  if (appTag && appTag !== APP_TAG) tags.push(['t', appTag])
  for (const t of (params.extraTags || [])) {
    if (Array.isArray(t) && t.length) tags.push(t)
  }
  const cleanTarget = normalizePubkey(params.targetPubKey || '')
  if (/^[0-9a-f]{64}$/.test(cleanTarget)) tags.push(['p', cleanTarget])
  for (const m of (params.mentionPubkeys || [])) {
    const mm = normalizePubkey(m)
    if (/^[0-9a-f]{64}$/.test(mm) && mm !== cleanTarget) tags.push(['p', mm])
  }
  const template: EventTemplate = {
    kind: 1,
    created_at,
    tags,
    content: params.contentJson,
  }
  return finalizeEvent(template, hexToBytes(params.privHex))
}

export function signPresenceEvent(privHex: string, presenceState: 'online' | 'offline', statusMessage = ''): VerifiedEvent {
  const template: EventTemplate = {
    kind: 30315,
    created_at: Math.floor(Date.now() / 1000),
    tags: [
      ['d', D_PRESENCE],
      ['t', APP_TAG],
      ['t', TAG_PRESENCE],
      ['client', CLIENT_TAG_VALUE],
    ],
    content: JSON.stringify({ presence: presenceState, statusMessage, timestamp: Date.now() }),
  }
  return finalizeEvent(template, hexToBytes(privHex))
}

export function signMetadataEvent(privHex: string, name: string, displayName: string, about = '', picture = ''): VerifiedEvent {
  const template: EventTemplate = {
    kind: 0,
    created_at: Math.floor(Date.now() / 1000),
    tags: [
      ['t', APP_TAG],
      ['t', TAG_PROFILE],
      ['client', CLIENT_TAG_VALUE],
    ],
    content: JSON.stringify({
      name,
      display_name: displayName,
      displayName,
      username: name,
      about,
      picture,
      nip05: `${name}@randooom2`,
    }),
  }
  return finalizeEvent(template, hexToBytes(privHex))
}

export function buildGlobalWireMessage(params: {
  id?: string
  senderId: string
  senderName: string
  senderUsername: string
  content: string
  replyToId?: string
  replyToName?: string
  replyToContent?: string
}): RandooomWireMessage {
  return {
    id: params.id || crypto.randomUUID(),
    type: 'group',
    senderId: normalizePubkey(params.senderId),
    senderName: params.senderName,
    senderUsername: params.senderUsername,
    groupId: 'r2:global',
    content: params.content,
    timestamp: Date.now(),
    msgStatus: 0,
    isTyping: false,
    ...(params.replyToId ? { replyToId: params.replyToId } : {}),
    ...(params.replyToName ? { replyToName: params.replyToName } : {}),
    ...(params.replyToContent ? { replyToContent: params.replyToContent } : {}),
  }
}

export function buildDmWireMessage(params: {
  id?: string
  senderId: string
  senderName: string
  senderUsername: string
  targetId: string
  content: string
}): RandooomWireMessage {
  return {
    id: params.id || crypto.randomUUID(),
    type: 'private',
    senderId: normalizePubkey(params.senderId),
    senderName: params.senderName,
    senderUsername: params.senderUsername,
    targetId: normalizePubkey(params.targetId),
    content: params.content,
    timestamp: Date.now(),
    msgStatus: 0,
    isTyping: false,
  }
}

export function parseWireMessage(content: string): RandooomWireMessage | null {
  try {
    const obj = JSON.parse(content)
    if (!obj || typeof obj !== 'object') return null
    if (typeof obj.type !== 'string' || typeof obj.senderId !== 'string') return null
    return {
      id: String(obj.id || ''),
      type: String(obj.type || ''),
      senderId: normalizePubkey(String(obj.senderId || '')),
      senderName: String(obj.senderName || ''),
      senderUsername: String(obj.senderUsername || ''),
      targetId: obj.targetId ? normalizePubkey(String(obj.targetId)) : undefined,
      groupId: obj.groupId ? String(obj.groupId) : undefined,
      content: String(obj.content ?? ''),
      timestamp: Number(obj.timestamp || 0),
      msgStatus: Number(obj.msgStatus || 0),
      isTyping: Boolean(obj.isTyping),
      replyToId: obj.replyToId ? String(obj.replyToId) : undefined,
      replyToName: obj.replyToName ? String(obj.replyToName) : undefined,
      replyToContent: obj.replyToContent ? String(obj.replyToContent) : undefined,
      nostrEventId: obj.nostrEventId ? String(obj.nostrEventId) : undefined,
      mentions: Array.isArray(obj.mentions) ? obj.mentions.map(String) : undefined,
    }
  } catch {
    return null
  }
}

export function publishEvent(pool: SimplePool, relays: string[], event: VerifiedEvent): Promise<void> {
  return Promise.any(pool.publish(relays, event)).then(() => undefined)
}

export function subscribeAppEvents(pool: SimplePool, relays: string[], handlers: {
  onMessage: (msg: RandooomWireMessage, event: VerifiedEvent) => void
}) {
  // App events are kind 1 with tag t=randooom2
  const sub = pool.subscribeMany(relays, [
    { kinds: [1], '#t': [APP_TAG], limit: 200 },
  ], {
    onevent(event) {
      const msg = parseWireMessage(event.content)
      if (!msg) return
      if (!msg.nostrEventId) msg.nostrEventId = event.id
      // ignore presence/typing noise in message list (they are also kind 1 in this app)
      if (msg.type === 'typing' || msg.type === 'presence') return
      handlers.onMessage(msg, event as VerifiedEvent)
    },
  })
  return sub
}

export function isGlobalMessage(msg: RandooomWireMessage): boolean {
  if (msg.groupId === 'r2:global' || msg.groupId === 'global') return true
  // some global messages may carry targetless group payload; treat as global when no target and group is global-ish
  return false
}
