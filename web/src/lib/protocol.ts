// Must match Android RandooomProtocol.kt (randooom2 namespace)
export const APP_ID = 'randooom-2.0'
export const APP_TAG = 'randooom2'
export const CLIENT_TAG_VALUE = 'randooom-2.0'

export const TAG_GLOBAL = 'randooom2-global'
export const TAG_DM = 'randooom2-dm'
export const TAG_GROUP = 'randooom2-group'
export const TAG_GROUP_KEY = 'randooom2-group-key'
export const TAG_PRESENCE = 'randooom2-presence'
export const TAG_TYPING = 'randooom2-typing'
export const TAG_REACTION = 'randooom2-reaction'
export const TAG_DELETE = 'randooom2-delete'
export const TAG_PROFILE = 'randooom2-profile'
export const TAG_FRIEND = 'randooom2-friend'
export const TAG_MEDIA = 'randooom2-media'
export const TAG_CALL = 'randooom2-call'

export const D_PRESENCE = 'r2:presence'
export const GLOBAL_CHAT_TAG = 'randooom2-global' // BuildConfig.GLOBAL_CHAT_TAG

export function isHexPubkey64(v: string): boolean {
  return /^[0-9a-f]{64}$/i.test(v.trim())
}

export function normalizePubkey(v: string): string {
  return v.trim().toLowerCase()
}
