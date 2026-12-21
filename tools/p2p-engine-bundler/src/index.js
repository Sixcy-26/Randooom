window.__libp2pBooted = true; // module loaded
import { createLibp2p } from 'libp2p';
import { webSockets } from '@libp2p/websockets';
import * as filters from '@libp2p/websockets/filters';
import { webTransport } from '@libp2p/webtransport';
import { webRTC } from '@libp2p/webrtc';
import { circuitRelayTransport } from '@libp2p/circuit-relay-v2';
import { noise } from '@chainsafe/libp2p-noise';
import { yamux } from '@chainsafe/libp2p-yamux';
import { identify } from '@libp2p/identify';
import { bootstrap } from '@libp2p/bootstrap';
import { gossipsub } from '@chainsafe/libp2p-gossipsub';
import { pubsubPeerDiscovery } from '@libp2p/pubsub-peer-discovery';
import { multiaddr } from '@multiformats/multiaddr';

const PROTOCOL = '/randooom/chat/2.0.0';
const TOPIC = 'randooom-presence-v2';
const peersById = new Map(); // username -> peerId string
const idByPeer = new Map();   // peerId string -> username
const knownNames = new Map(); // username -> displayName
const pendingMessages = new Map(); // username -> []
const seen = new Set();
let node = null;
let myUsername = '';
let myName = '';
let localStream = null;
let currentCallPeer = '';
let currentCallConn = null;
let pendingIncomingCall = null;
let currentCallVideo = true;

function log(...a){ console.log('[randooom-libp2p]', ...a); document.getElementById('status').textContent = a.join(' '); }
function emitError(type, message){ try { window.AndroidBridge && window.AndroidBridge.onPeerError(type, String(message||type)); } catch(e){} }
function markSeen(id){ if(!id) return false; if(seen.has(id)) return true; seen.add(id); return false; }
function safeJsonParse(s){ try { return JSON.parse(s); } catch(e){ return null; } }

function peerIdForUsername(username) {
  // deterministic logical ID mapping by username (we announce mapping over pubsub)
  return username.trim().toLowerCase();
}

async function ensureNode(username, name) {
  myUsername = (username||'').trim().toLowerCase();
  myName = name || myUsername;
  if (node) {
    if (node.status !== 'started') await node.start();
    announcePresence();
    return;
  }
  log('starting libp2p node...');
  node = await createLibp2p({
    addresses: {
      listen: [
        '/webrtc',
        '/p2p-circuit'
      ]
    },
    transports: [
      webTransport(),
      webSockets({ filter: filters.all }),
      webRTC(),
      circuitRelayTransport({
        reservationConcurrency: 1
      })
    ],
    connectionEncrypters: [noise()],
    streamMuxers: [yamux()],
    peerDiscovery: [
      bootstrap({
        list: (window.RANDOOM_LIBP2P_BOOTSTRAP && Array.isArray(window.RANDOOM_LIBP2P_BOOTSTRAP) && window.RANDOOM_LIBP2P_BOOTSTRAP.length)
          ? window.RANDOOM_LIBP2P_BOOTSTRAP
          : [
          '/dnsaddr/bootstrap.libp2p.io/p2p/QmNnooDu7bfjPFoTZYxMNLWUQJyrVwtbZg5gBMjTezGAJN',
          '/dnsaddr/bootstrap.libp2p.io/p2p/QmQCU2EcMqAqQPR2i9bChDtGNJchTbq5TbXJJ16u19uLTa',
          '/dnsaddr/bootstrap.libp2p.io/p2p/QmbLHAnMoJPWSCR5Zhtx6BHJX9KiKNN6tpvbUcqanj75Nb',
          '/dnsaddr/bootstrap.libp2p.io/p2p/QmcZf59bWwK5XFi76CZX8cbJ4BhTzzA3gU1ZjYZcYW3dwt'
        ]
      }),
      pubsubPeerDiscovery({ interval: 5000, topics: [TOPIC], listenOnly: false })
    ],
    services: {
      identify: identify(),
      pubsub: gossipsub({ emitSelf: false, allowPublishToZeroTopicPeers: true })
    }
  });

  node.addEventListener('peer:connect', (evt) => {
    const pid = evt.detail.toString();
    const uname = idByPeer.get(pid);
    if (uname) {
      try { window.AndroidBridge && window.AndroidBridge.onConnectionStatusChanged(uname, true); } catch(e){}
      flushPending(uname);
    }
  });
  node.addEventListener('peer:disconnect', (evt) => {
    const pid = evt.detail.toString();
    const uname = idByPeer.get(pid);
    if (uname) {
      try { window.AndroidBridge && window.AndroidBridge.onConnectionStatusChanged(uname, false); } catch(e){}
    }
  });

  await node.handle(PROTOCOL, async ({ stream, connection }) => {
    try {
      const data = await readStream(stream);
      const text = new TextDecoder().decode(data);
      handleIncoming(text, connection.remotePeer.toString());
    } catch (e) {
      console.error('handler error', e);
    }
  });

  node.services.pubsub.subscribe(TOPIC);
  node.services.pubsub.addEventListener('message', (evt) => {
    if (evt.detail.topic !== TOPIC) return;
    const msg = safeJsonParse(new TextDecoder().decode(evt.detail.data));
    if (!msg || msg.type !== 'presence' || !msg.username) return;
    const uname = String(msg.username).trim().toLowerCase();
    const pid = String(msg.peerId || '').trim();
    if (!uname || !pid || uname === myUsername) return;
    peersById.set(uname, pid);
    idByPeer.set(pid, uname);
    if (msg.name) knownNames.set(uname, msg.name);
    dialPeer(uname).catch(()=>{});
  });

  node.addEventListener('peer:discovery', async (evt) => {
    try {
      const peer = evt.detail;
      if (!peer || !peer.id) return;
      if (node.getConnections(peer.id).length > 0) return;
      await node.dial(peer.id).catch(()=>{});
    } catch(e) {}
  });

  await node.start();
  log('libp2p started', node.peerId.toString());
  try { window.AndroidBridge && window.AndroidBridge.onPeerOpened(myUsername, myName); } catch(e){}
  announcePresence();
  setInterval(announcePresence, 10000);
  setInterval(async () => {
    try { announcePresence(); } catch(e){}
    // re-dial known mapped peers
    for (const uname of peersById.keys()) { dialPeer(uname).catch(()=>{}); }
  }, 15000);
}

function announcePresence() {
  if (!node || !myUsername) return;
  const payload = JSON.stringify({ type:'presence', username: myUsername, name: myName, peerId: node.peerId.toString(), ts: Date.now() });
  try { node.services.pubsub.publish(TOPIC, new TextEncoder().encode(payload)); } catch(e) { /* may fail before peers */ }
}

async function readStream(stream) {
  const chunks = [];
  for await (const chunk of stream.source) {
    chunks.push(chunk.subarray ? chunk.subarray() : chunk);
  }
  // concat
  let total = 0; for (const c of chunks) total += c.length;
  const out = new Uint8Array(total); let off=0; for (const c of chunks){ out.set(c, off); off+=c.length; }
  return out;
}

async function dialPeer(username) {
  if (!node) return null;
  const uname = username.trim().toLowerCase();
  const pid = peersById.get(uname);
  if (!pid) return null;
  try {
    const conn = await node.dial(multiaddr('/p2p/' + pid));
    return conn;
  } catch (e) {
    // try via peerId object string dialing fallback
    try { return await node.dial(pid); } catch(e2) { return null; }
  }
}

async function sendToPeer(username, jsonStr) {
  if (!node) return false;
  const uname = username.trim().toLowerCase();
  const pid = peersById.get(uname);
  if (!pid) {
    queuePending(uname, jsonStr);
    emitError('peer-unavailable', 'Peer belum ditemukan di jaringan libp2p: ' + uname);
    return false;
  }
  try {
    const stream = await node.dialProtocol(pid, PROTOCOL);
    await stream.sink((async function*(){ yield new TextEncoder().encode(jsonStr); })());
    try { stream.close && await stream.close(); } catch(e){}
    return true;
  } catch (e) {
    console.error('sendToPeer error', uname, e);
    queuePending(uname, jsonStr);
    return false;
  }
}

function queuePending(username, jsonStr){ const arr = pendingMessages.get(username) || []; arr.push(jsonStr); pendingMessages.set(username, arr); }
async function flushPending(username){ const arr = pendingMessages.get(username) || []; if (!arr.length) return; pendingMessages.set(username, []); for (const m of arr) { const ok = await sendToPeer(username, m); if (!ok) break; } }

function handleIncoming(text, remotePeerId) {
  const msg = safeJsonParse(text);
  if (!msg) return;
  if (msg.type === 'handshake') {
    const uname = String(msg.senderId||'').trim().toLowerCase();
    if (uname) { peersById.set(uname, remotePeerId); idByPeer.set(remotePeerId, uname); if(msg.senderName) knownNames.set(uname, msg.senderName); try{window.AndroidBridge&&window.AndroidBridge.onConnectionStatusChanged(uname,true);}catch(e){} flushPending(uname); }
    return;
  }
  if (markSeen(msg.id)) return;
  // call signaling over data stream (basic)
  if (msg.type === 'call_offer' || msg.type === 'call_answer' || msg.type === 'call_ice' || msg.type === 'call_reject' || msg.type === 'call_end') {
    handleCallSignal(msg);
    return;
  }
  try { window.AndroidBridge && window.AndroidBridge.onMessageReceived(JSON.stringify(msg)); } catch(e){ console.error(e); }
}

// --- Public API used by Android (PeerViewModel.executeJs) ---
window.initPeer = async function(id, name) {
  try { await ensureNode(id, name); }
  catch(e){ console.error('initPeer error', e); emitError('init-error', e && e.message ? e.message : String(e)); }
};
window.connectToPeer = async function(peerId) {
  const uname = String(peerId||'').trim().toLowerCase();
  if (!uname || uname === myUsername) return;
  announcePresence();
  await dialPeer(uname);
  const hs = JSON.stringify({ type:'handshake', senderId: myUsername, senderName: myName, timestamp: Date.now() });
  await sendToPeer(uname, hs);
};
window.sendPrivateMessage = async function(targetPeerId, msgJsonStr) {
  const uname = String(targetPeerId||'').trim().toLowerCase();
  if (!uname) return;
  const payload = typeof msgJsonStr === 'string' ? msgJsonStr : JSON.stringify(msgJsonStr);
  await sendToPeer(uname, payload);
};
window.sendGroupMessage = async function(msgJsonStr) {
  // full P2P: broadcast by sending to known peers (best effort)
  const payload = typeof msgJsonStr === 'string' ? msgJsonStr : JSON.stringify(msgJsonStr);
  for (const uname of peersById.keys()) {
    if (uname !== myUsername) sendToPeer(uname, payload);
  }
};
window.sendGroupToMembers = async function(memberIdsJsonStr, msgJsonStr) {
  let members = [];
  try { members = JSON.parse(memberIdsJsonStr); } catch(e) { members = []; }
  const payload = typeof msgJsonStr === 'string' ? msgJsonStr : JSON.stringify(msgJsonStr);
  for (const m of members) {
    const uname = String(m||'').trim().toLowerCase();
    if (uname && uname !== myUsername) sendToPeer(uname, payload);
  }
};
window.destroyPeer = async function() {
  try { if (node) { await node.stop(); } } catch(e){}
  node = null; peersById.clear(); idByPeer.clear(); pendingMessages.clear();
};

// --- Minimal call signaling over libp2p stream (WebRTC media) ---
let pc = null;
function setupPc(target) {
  pc = new RTCPeerConnection({ iceServers: [{urls:'stun:stun.l.google.com:19302'},{urls:'stun:stun1.l.google.com:19302'}] });
  pc.onicecandidate = (e) => { if (e.candidate) sendToPeer(target, JSON.stringify({ type:'call_ice', senderId: myUsername, senderName: myName, targetId: target, content: JSON.stringify(e.candidate), timestamp: Date.now() })); };
  pc.ontrack = (e) => {
    const rv = document.getElementById('remoteVideo');
    rv.srcObject = e.streams[0];
    rv.play().catch(()=>{});
  };
  pc.onconnectionstatechange = () => {
    if (pc && (pc.connectionState === 'failed' || pc.connectionState === 'disconnected' || pc.connectionState === 'closed')) {
      endCallInternal(true);
    }
  };
  return pc;
}
async function getLocalMedia(video) {
  localStream = await navigator.mediaDevices.getUserMedia({ audio: true, video: video ? { facingMode:'user' } : false });
  const lv = document.getElementById('localVideo');
  lv.srcObject = localStream; lv.muted = true; lv.play().catch(()=>{});
  document.getElementById('call-ui').style.display = 'block';
  document.getElementById('audio-only').style.display = video ? 'none' : 'flex';
  document.getElementById('localVideo').style.display = video ? 'block' : 'none';
  document.getElementById('audio-name').textContent = currentCallPeer;
  return localStream;
}
window.startCall = async function(targetPeerId, video) {
  try {
    currentCallPeer = String(targetPeerId||'').trim().toLowerCase();
    currentCallVideo = !!video;
    setupPc(currentCallPeer);
    const stream = await getLocalMedia(currentCallVideo);
    stream.getTracks().forEach(t => pc.addTrack(t, stream));
    const offer = await pc.createOffer();
    await pc.setLocalDescription(offer);
    await sendToPeer(currentCallPeer, JSON.stringify({ type:'call_offer', senderId: myUsername, senderName: myName, targetId: currentCallPeer, content: JSON.stringify({ sdp: offer, video: currentCallVideo }), timestamp: Date.now() }));
  } catch(e) { console.error('startCall error', e); emitError('call-start-error', e.message||String(e)); endCallInternal(false); }
};
async function handleCallSignal(msg) {
  const from = String(msg.senderId||'').trim().toLowerCase();
  if (msg.type === 'call_offer') {
    if (pc) { sendToPeer(from, JSON.stringify({ type:'call_reject', senderId: myUsername, targetId: from, content:'busy', timestamp: Date.now() })); return; }
    pendingIncomingCall = msg;
    currentCallPeer = from;
    const payload = safeJsonParse(msg.content) || {};
    currentCallVideo = !!payload.video;
    try { window.AndroidBridge && window.AndroidBridge.onIncomingCall(from, currentCallVideo); } catch(e){}
    return;
  }
  if (msg.type === 'call_answer') {
    if (!pc) return;
    const payload = safeJsonParse(msg.content) || {};
    await pc.setRemoteDescription(payload.sdp);
    try { window.AndroidBridge && window.AndroidBridge.onCallStarted(); } catch(e){}
    return;
  }
  if (msg.type === 'call_ice') {
    if (!pc) return;
    try { await pc.addIceCandidate(JSON.parse(msg.content)); } catch(e){}
    return;
  }
  if (msg.type === 'call_reject' || msg.type === 'call_end') {
    endCallInternal(false);
    return;
  }
}
window.acceptCall = async function(video) {
  try {
    const msg = pendingIncomingCall; pendingIncomingCall = null;
    if (!msg) return;
    const from = String(msg.senderId||'').trim().toLowerCase();
    const payload = safeJsonParse(msg.content) || {};
    currentCallVideo = !!payload.video;
    setupPc(from);
    const stream = await getLocalMedia(currentCallVideo);
    stream.getTracks().forEach(t => pc.addTrack(t, stream));
    await pc.setRemoteDescription(payload.sdp);
    const answer = await pc.createAnswer();
    await pc.setLocalDescription(answer);
    await sendToPeer(from, JSON.stringify({ type:'call_answer', senderId: myUsername, senderName: myName, targetId: from, content: JSON.stringify({ sdp: answer }), timestamp: Date.now() }));
    try { window.AndroidBridge && window.AndroidBridge.onCallStarted(); } catch(e){}
  } catch(e) { console.error('acceptCall error', e); emitError('call-accept-error', e.message||String(e)); endCallInternal(true); }
};
window.rejectCall = async function() {
  const msg = pendingIncomingCall; pendingIncomingCall = null;
  if (msg) {
    const from = String(msg.senderId||'').trim().toLowerCase();
    sendToPeer(from, JSON.stringify({ type:'call_reject', senderId: myUsername, targetId: from, content:'rejected', timestamp: Date.now() }));
  }
  endCallInternal(false);
};
window.endCall = async function() {
  if (currentCallPeer) {
    sendToPeer(currentCallPeer, JSON.stringify({ type:'call_end', senderId: myUsername, targetId: currentCallPeer, content:'', timestamp: Date.now() }));
  }
  endCallInternal(false);
};
function endCallInternal(notify) {
  try { if (pc) pc.close(); } catch(e){}
  pc = null;
  if (localStream) { try { localStream.getTracks().forEach(t=>t.stop()); } catch(e){} localStream = null; }
  pendingIncomingCall = null;
  currentCallPeer = '';
  document.getElementById('call-ui').style.display = 'none';
  const rv = document.getElementById('remoteVideo'); rv.srcObject = null;
  const lv = document.getElementById('localVideo'); lv.srcObject = null;
  if (notify) { try { window.AndroidBridge && window.AndroidBridge.onCallEnded(); } catch(e){} }
}

window.__libp2pBooted = true;
log('libp2p engine loaded (experimental)');


