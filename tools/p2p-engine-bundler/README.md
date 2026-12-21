# P2P Engine Bundler

Bundler untuk menghasilkan `peer_engine_libp2p.bundle.js` (lokal, tanpa CDN) dari source libp2p.

## Build

```bash
cd tools/p2p-engine-bundler
npm install
npm run build
```

Output: `app/src/main/assets/peer_engine_libp2p.bundle.js`

Setelah build, `peer_engine_libp2p.html` akan otomatis memakai bundle lokal.
Jika bundle belum ada, HTML fallback ke `peer_engine_libp2p.js` (versi source, masih import CDN).

## Catatan
- Update source engine di `tools/p2p-engine-bundler/src/index.js` (lalu build ulang).
- Untuk rilis produksi, gunakan `npm run build:min`.
