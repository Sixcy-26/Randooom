import { useEffect, useMemo, useRef, useState } from 'react'
import {
  onAuthStateChanged,
  signInWithEmailAndPassword,
  createUserWithEmailAndPassword,
  signInWithPopup,
  signOut,
  type User,
} from 'firebase/auth'
import { auth, googleProvider, firebaseConfigReady } from './lib/firebase'
import { APP_TAG, CLIENT_TAG_VALUE, GLOBAL_CHAT_TAG, TAG_GLOBAL, TAG_DM, normalizePubkey } from './lib/protocol'
import {
  loadLocalIdentity,
  generateIdentity,
  importNsecOrHex,
  clearLocalIdentity,
  type LocalIdentity,
} from './lib/identity'
import {
  getRelays,
  makePool,
  signAppMessage,
  signMetadataEvent,
  signPresenceEvent,
  buildGlobalWireMessage,
  buildDmWireMessage,
  parseWireMessage,
  publishEvent,
  subscribeAppEvents,
  isGlobalMessage,
  type RandooomWireMessage,
} from './lib/nostr'
import { decryptDm, encryptDm, isEncryptedPayload, DECRYPT_FAIL_PLACEHOLDER } from './lib/crypto'

type ChatItem = RandooomWireMessage & { sourceEventId?: string; decrypted?: boolean }

function shortId(v: string) {
  const s = (v || '').trim()
  if (s.length <= 16) return s
  return `${s.slice(0, 8)}…${s.slice(-6)}`
}

function fmtTime(ts: number) {
  if (!ts) return ''
  try { return new Date(ts).toLocaleString() } catch { return '' }
}

export default function App() {
  const [fbUser, setFbUser] = useState<User | null>(null)
  const [authReady, setAuthReady] = useState(!firebaseConfigReady())
  const [mode, setMode] = useState<'global' | 'dm'>('global')
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [status, setStatus] = useState('')
  const [identity, setIdentity] = useState<LocalIdentity | null>(null)
  const [nsecInput, setNsecInput] = useState('')
  const [displayName, setDisplayName] = useState('Web User')
  const [username, setUsername] = useState('webuser')

  const [globalMessages, setGlobalMessages] = useState<ChatItem[]>([])
  const [dmMessages, setDmMessages] = useState<ChatItem[]>([])
  const [globalInput, setGlobalInput] = useState('')
  const [dmPeer, setDmPeer] = useState('')
  const [dmInput, setDmInput] = useState('')
  const [relayStatus, setRelayStatus] = useState('belum konek')

  const poolRef = useRef(makePool())
  const subRef = useRef<{ close: (reason?: string) => void } | null>(null)
  const seenIdsRef = useRef<Set<string>>(new Set())

  const activeUid = fbUser?.uid || 'local'
  const relays = useMemo(() => getRelays(), [])
  const myPub = identity?.pubHex || ''

  useEffect(() => {
    if (!firebaseConfigReady()) {
      setAuthReady(true)
      return
    }
    return onAuthStateChanged(auth, (u) => {
      setFbUser(u)
      setAuthReady(true)
      if (u) {
        const local = loadLocalIdentity(u.uid)
        setIdentity(local)
      } else {
        setIdentity(null)
      }
    })
  }, [])

  useEffect(() => {
    if (!identity) return
    // subscribe to relay events
    subRef.current?.close('re-subscribe')
    seenIdsRef.current.clear()
    setRelayStatus(`menghubungkan ke ${relays.length} relay...`)
    const sub = subscribeAppEvents(poolRef.current, relays, {
      onMessage: async (msg, ev) => {
        const key = msg.nostrEventId || ev.id || msg.id
        if (!key || seenIdsRef.current.has(key)) return
        seenIdsRef.current.add(key)

        const item: ChatItem = { ...msg, sourceEventId: ev.id }

        // Global
        if (isGlobalMessage(msg)) {
          // decrypt not needed for global; content may be plaintext
          setGlobalMessages((prev) => upsertMsg(prev, item))
          return
        }

        // DM (targeted to me or from me)
        const target = normalizePubkey(msg.targetId || '')
        const sender = normalizePubkey(msg.senderId || '')
        const mine = normalizePubkey(myPub)
        const isDm = (msg.type === 'private' || target) && (target === mine || sender === mine)
        if (isDm) {
          let content = msg.content
          let decrypted = false
          if (isEncryptedPayload(content) && identity) {
            try {
              const peer = sender === mine ? target : sender
              content = await decryptDm(content, identity.privHex, mine, peer, sender, target)
              decrypted = true
            } catch {
              content = DECRYPT_FAIL_PLACEHOLDER
            }
          } else if (!isEncryptedPayload(content)) {
            decrypted = true
          }
          setDmMessages((prev) => upsertMsg(prev, { ...item, content, decrypted }))
        }
      },
    })
    subRef.current = sub
    setRelayStatus(`terhubung (subscribe) ke ${relays.length} relay`)
    return () => {
      sub.close('cleanup')
      subRef.current = null
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity?.pubHex])

  function upsertMsg(list: ChatItem[], item: ChatItem): ChatItem[] {
    const id = item.nostrEventId || item.id
    if (!id) return [...list, item].sort((a, b) => a.timestamp - b.timestamp)
    const idx = list.findIndex((m) => (m.nostrEventId || m.id) === id)
    if (idx >= 0) {
      const copy = list.slice()
      copy[idx] = { ...copy[idx], ...item }
      return copy.sort((a, b) => a.timestamp - b.timestamp)
    }
    return [...list, item].sort((a, b) => a.timestamp - b.timestamp).slice(-500)
  }

  async function handleEmailAuth(kind: 'login' | 'register') {
    try {
      setStatus('Memproses auth...')
      if (kind === 'login') await signInWithEmailAndPassword(auth, email, password)
      else await createUserWithEmailAndPassword(auth, email, password)
      setStatus('Auth berhasil.')
    } catch (e: any) {
      setStatus(`Auth gagal: ${e?.message || e}`)
    }
  }

  async function handleGoogle() {
    try {
      setStatus('Login Google...')
      await signInWithPopup(auth, googleProvider)
      setStatus('Login Google berhasil.')
    } catch (e: any) {
      setStatus(`Login Google gagal: ${e?.message || e}`)
    }
  }

  async function handleLogout() {
    try {
      if (identity) {
        // publish offline presence (best effort)
        try {
          const ev = signPresenceEvent(identity.privHex, 'offline', 'Offline')
          await publishEvent(poolRef.current, relays, ev)
        } catch {}
      }
      if (firebaseConfigReady()) await signOut(auth)
      setIdentity(null)
      setGlobalMessages([])
      setDmMessages([])
      setStatus('Logout.')
    } catch (e: any) {
      setStatus(`Logout gagal: ${e?.message || e}`)
    }
  }

  function handleGenerateKey() {
    try {
      const ident = generateIdentity(activeUid)
      setIdentity(ident)
      setStatus('Kunci baru dibuat lokal (untuk nyambung dengan akun Android yang sama, lebih aman pakai import nsec / restore backup).')
    } catch (e: any) {
      setStatus(`Gagal buat kunci: ${e?.message || e}`)
    }
  }

  function handleImportKey() {
    try {
      const ident = importNsecOrHex(activeUid, nsecInput)
      setIdentity(ident)
      setNsecInput('')
      setStatus('Kunci berhasil diimport.')
    } catch (e: any) {
      setStatus(`Import gagal: ${e?.message || e}`)
    }
  }

  function handleClearKey() {
    clearLocalIdentity(activeUid)
    setIdentity(null)
    setStatus('Kunci lokal dihapus dari browser ini.')
  }

  async function publishPresence(state: 'online' | 'offline') {
    if (!identity) return
    const ev = signPresenceEvent(identity.privHex, state, state === 'online' ? 'Online (web)' : 'Offline')
    await publishEvent(poolRef.current, relays, ev)
  }

  async function publishProfile() {
    if (!identity) return
    const ev = signMetadataEvent(identity.privHex, username.trim() || 'webuser', displayName.trim() || 'Web User', 'Randooom Web', '')
    await publishEvent(poolRef.current, relays, ev)
    setStatus('Profil dipublish ke relay.')
  }

  async function sendGlobal() {
    if (!identity) return setStatus('Set kunci Nostr dulu.')
    const text = globalInput.trim()
    if (!text) return
    const msg = buildGlobalWireMessage({
      senderId: identity.pubHex,
      senderName: displayName.trim() || 'Web User',
      senderUsername: username.trim() || 'webuser',
      content: text,
    })
    const event = signAppMessage({
      privHex: identity.privHex,
      contentJson: JSON.stringify(msg),
      createdAtSec: Math.floor(msg.timestamp / 1000),
      appTag: GLOBAL_CHAT_TAG,
      targetPubKey: null,
      mentionPubkeys: [],
      extraTags: [['t', TAG_GLOBAL]],
    })
    msg.nostrEventId = event.id
    setGlobalMessages((prev) => upsertMsg(prev, { ...msg, sourceEventId: event.id, decrypted: true }))
    setGlobalInput('')
    try {
      await publishEvent(poolRef.current, relays, event)
      setStatus('Pesan global terkirim.')
    } catch (e: any) {
      setStatus(`Gagal publish: ${e?.message || e}`)
    }
  }

  async function sendDm() {
    if (!identity) return setStatus('Set kunci Nostr dulu.')
    const peer = normalizePubkey(dmPeer)
    if (!/^[0-9a-f]{64}$/.test(peer)) return setStatus('Target pubkey hex (64 char) tidak valid.')
    const text = dmInput.trim()
    if (!text) return
    try {
      const cipher = await encryptDm(text, identity.privHex, identity.pubHex, peer)
      const msg = buildDmWireMessage({
        senderId: identity.pubHex,
        senderName: displayName.trim() || 'Web User',
        senderUsername: username.trim() || 'webuser',
        targetId: peer,
        content: cipher,
      })
      const event = signAppMessage({
        privHex: identity.privHex,
        contentJson: JSON.stringify(msg),
        createdAtSec: Math.floor(msg.timestamp / 1000),
        appTag: APP_TAG,
        targetPubKey: peer,
        mentionPubkeys: [],
        extraTags: [['t', TAG_DM]],
      })
      msg.nostrEventId = event.id
      // store decrypted locally
      setDmMessages((prev) => upsertMsg(prev, { ...msg, content: text, sourceEventId: event.id, decrypted: true }))
      setDmInput('')
      await publishEvent(poolRef.current, relays, event)
      setStatus('DM terkirim (terenkripsi v3, best-effort kompatibel).')
    } catch (e: any) {
      setStatus(`Gagal kirim DM: ${e?.message || e}`)
    }
  }

  const dmPeers = useMemo(() => {
    const mine = normalizePubkey(myPub)
    const set = new Set<string>()
    for (const m of dmMessages) {
      const s = normalizePubkey(m.senderId)
      const t = normalizePubkey(m.targetId || '')
      if (s && s !== mine) set.add(s)
      if (t && t !== mine) set.add(t)
    }
    return Array.from(set)
  }, [dmMessages, myPub])

  const filteredDm = useMemo(() => {
    const peer = normalizePubkey(dmPeer)
    if (!peer) return dmMessages
    const mine = normalizePubkey(myPub)
    return dmMessages.filter(m => {
      const s = normalizePubkey(m.senderId)
      const t = normalizePubkey(m.targetId || '')
      return (s === peer && t === mine) || (s === mine && t === peer)
    })
  }, [dmMessages, dmPeer, myPub])

  return (
    <div className="app">
      <header className="header">
        <div>
          <h1>Randooom Web (MVP)</h1>
          <p className="muted">Client web yang nyambung ke protokol Nostr <code>{APP_TAG}</code> / worker yang sama.</p>
        </div>
        <div className="pill-row">
          <span className="pill">relay: {relayStatus}</span>
          {identity && <span className="pill ok">npub siap</span>}
        </div>
      </header>

      {status && <div className="status">{status}</div>}

      <div className="grid">
        <section className="card">
          <h2>1. Auth Firebase (opsional tapi disarankan)</h2>
          {!firebaseConfigReady() ? (
            <p className="warn">Config Firebase belum diisi (<code>web/.env</code>). Kamu tetap bisa pakai mode lokal dengan import/generate kunci Nostr.</p>
          ) : fbUser ? (
            <div>
              <p>Login sebagai: <b>{fbUser.email || fbUser.uid}</b></p>
              <button onClick={handleLogout}>Logout</button>
            </div>
          ) : (
            <div className="stack">
              <input placeholder="Email" value={email} onChange={e => setEmail(e.target.value)} />
              <input placeholder="Password" type="password" value={password} onChange={e => setPassword(e.target.value)} />
              <div className="row">
                <button onClick={() => handleEmailAuth('login')}>Login</button>
                <button onClick={() => handleEmailAuth('register')} className="secondary">Daftar</button>
                <button onClick={handleGoogle} className="secondary">Google</button>
              </div>
            </div>
          )}
        </section>

        <section className="card">
          <h2>2. Identitas Nostr (wajib untuk nyambung)</h2>
          {identity ? (
            <div className="stack">
              <div><span className="label">UID</span> <code>{identity.uid}</code></div>
              <div><span className="label">npub</span> <code className="wrap">{identity.npub}</code></div>
              <div><span className="label">pubkey hex</span> <code className="wrap">{identity.pubHex}</code></div>
              <p className="muted small">Untuk interop penuh dengan Android: gunakan kunci yang sama (import nsec / restore backup). Generate kunci baru = identitas chat baru.</p>
              <div className="row">
                <button onClick={() => publishProfile()} className="secondary">Publish Profil</button>
                <button onClick={() => publishPresence('online')} className="secondary">Presence Online</button>
                <button onClick={handleClearKey} className="danger">Hapus kunci lokal</button>
              </div>
            </div>
          ) : (
            <div className="stack">
              <p className="muted">Belum ada kunci lokal untuk UID <code>{activeUid}</code>.</p>
              <div className="row">
                <button onClick={handleGenerateKey}>Generate kunci baru</button>
              </div>
              <textarea placeholder="Import nsec1... atau hex privkey" value={nsecInput} onChange={e => setNsecInput(e.target.value)} rows={3} />
              <div className="row">
                <button onClick={handleImportKey} className="secondary">Import nsec/hex</button>
              </div>
              <p className="warn small">Penting: nsec adalah kunci rahasia. Simpan aman. Versi MVP ini menyimpan lokal di browser (localStorage) untuk kemudahan pengembangan.</p>
            </div>
          )}
        </section>
      </div>

      <section className="card">
        <h2>Profil tampilan</h2>
        <div className="row">
          <input placeholder="Display name" value={displayName} onChange={e => setDisplayName(e.target.value)} />
          <input placeholder="Username" value={username} onChange={e => setUsername(e.target.value)} />
        </div>
      </section>

      <section className="card">
        <div className="row between">
          <h2>Chat</h2>
          <div className="row">
            <button className={mode === 'global' ? '' : 'secondary'} onClick={() => setMode('global')}>Global</button>
            <button className={mode === 'dm' ? '' : 'secondary'} onClick={() => setMode('dm')}>DM</button>
          </div>
        </div>

        {mode === 'global' ? (
          <div className="stack">
            <p className="muted small">Global chat memakai tag <code>{GLOBAL_CHAT_TAG}</code> (kompatibel dengan Android). Pesan global di app ini tidak memakai enkripsi E2EE khusus (sama seperti perilaku global saat ini).</p>
            <div className="messages">
              {globalMessages.length === 0 && <p className="muted">Belum ada pesan. Pastikan relay sama dengan app Android.</p>}
              {globalMessages.map((m) => (
                <div key={(m.nostrEventId || m.id) + m.timestamp} className={`msg ${normalizePubkey(m.senderId) === myPub ? 'mine' : ''}`}>
                  <div className="msg-meta">
                    <b>{m.senderName || m.senderUsername || shortId(m.senderId)}</b>
                    <span className="muted small">{fmtTime(m.timestamp)}</span>
                  </div>
                  <div className="msg-body">{m.content}</div>
                </div>
              ))}
            </div>
            <div className="row">
              <input placeholder="Tulis pesan global..." value={globalInput} onChange={e => setGlobalInput(e.target.value)} onKeyDown={e => { if (e.key === 'Enter') sendGlobal() }} />
              <button onClick={sendGlobal} disabled={!identity}>Kirim</button>
            </div>
          </div>
        ) : (
          <div className="stack">
            <p className="muted small">DM memakai enkripsi v3 (ECDH secp256k1 + HKDF-SHA256 + AES-256-GCM) yang di-port dari Android. Ini <b>best-effort</b> dan perlu uji kompatibilitas dengan app Android.</p>
            <div className="row">
              <input placeholder="Peer pubkey hex (64 char)" value={dmPeer} onChange={e => setDmPeer(e.target.value)} />
            </div>
            {dmPeers.length > 0 && (
              <div className="row wrap">
                <span className="muted small">Peer terdeteksi:</span>
                {dmPeers.map(p => (
                  <button key={p} className="chip" onClick={() => setDmPeer(p)}>{shortId(p)}</button>
                ))}
              </div>
            )}
            <div className="messages">
              {filteredDm.length === 0 && <p className="muted">Belum ada DM.</p>}
              {filteredDm.map((m) => (
                <div key={(m.nostrEventId || m.id) + m.timestamp} className={`msg ${normalizePubkey(m.senderId) === myPub ? 'mine' : ''}`}>
                  <div className="msg-meta">
                    <b>{normalizePubkey(m.senderId) === myPub ? 'Saya' : shortId(m.senderId)}</b>
                    <span className="muted small">{fmtTime(m.timestamp)}</span>
                  </div>
                  <div className="msg-body">{m.content}</div>
                </div>
              ))}
            </div>
            <div className="row">
              <input placeholder="Tulis DM..." value={dmInput} onChange={e => setDmInput(e.target.value)} onKeyDown={e => { if (e.key === 'Enter') sendDm() }} />
              <button onClick={sendDm} disabled={!identity}>Kirim DM</button>
            </div>
          </div>
        )}
      </section>

      <footer className="muted small footer">
        <p>Catatan: ini MVP. Yang sudah diusahakan kompatibel: namespace/tag <code>randooom2</code>, event kind 1, wire format PeerMessage, global chat, metadata/presence dasar, DM v3 (best-effort). Belum: restore backup Drive v2, grup E2EE penuh, panggilan LiveKit UI, push web, sinkron kontak lengkap.</p>
      </footer>
    </div>
  )
}
