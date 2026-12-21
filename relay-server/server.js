import { createLibp2p } from 'libp2p'
import { webSockets } from '@libp2p/websockets'
import * as filters from '@libp2p/websockets/filters'
import { noise } from '@chainsafe/libp2p-noise'
import { yamux } from '@chainsafe/libp2p-yamux'
import { identify } from '@libp2p/identify'
import { circuitRelayServer } from '@libp2p/circuit-relay-v2'

const port = Number(process.env.PORT || 15002)
const host = process.env.HOST || '0.0.0.0'
const announceDomain = process.env.ANNOUNCE_DOMAIN // e.g. relay.example.com

const listen = [
  `/ip4/${host}/tcp/${port}/ws`
]

const announce = announceDomain
  ? [
      `/dns4/${announceDomain}/tcp/443/wss`,
      `/dns4/${announceDomain}/tcp/${port}/ws`
    ]
  : []

const node = await createLibp2p({
  addresses: {
    listen,
    announce
  },
  transports: [
    webSockets({ filter: filters.all })
  ],
  connectionEncrypters: [noise()],
  streamMuxers: [yamux()],
  services: {
    identify: identify(),
    relay: circuitRelayServer({
      reservations: {
        maxReservations: 200,
        reservationTtl: 2 * 60 * 1000
      }
    })
  }
})

await node.start()

console.log('Randooom libp2p relay started')
console.log('PeerId:', node.peerId.toString())
console.log('Listen addrs:')
for (const ma of node.getMultiaddrs()) {
  console.log(' -', ma.toString())
}

console.log('\nBootstrap/circuit-relay address examples (use one that is reachable by clients):')
for (const ma of node.getMultiaddrs()) {
  console.log(` - ${ma.toString()}/p2p/${node.peerId.toString()}`)
}

const shutdown = async () => {
  console.log('Shutting down relay...')
  await node.stop()
  process.exit(0)
}
process.on('SIGINT', shutdown)
process.on('SIGTERM', shutdown)
