# Randooom libp2p Bootstrap + Circuit Relay

Server ini menyediakan **bootstrap node** sekaligus **circuit-relay v2** untuk engine P2P (libp2p + WebRTC) di app Randooom.

## Jalankan lokal / VPS (Node)

```bash
cd relay-server
npm install
npm start
```

Default listen: `ws://0.0.0.0:15002`

## Jalankan publik dengan Docker Compose + Caddy (WSS/TLS)

1. Set domain (A record ke IP VPS), lalu:
```bash
cd relay-server
set ANNOUNCE_DOMAIN=relay.domainmu.com   # PowerShell (Linux: export ANNOUNCE_DOMAIN=...)
docker compose up -d --build
```
2. Caddy otomatis membuat TLS (port 80/443 harus terbuka).
3. Relay akan listen WS di `15002` dan diproxy via `wss://relay.domainmu.com`.

## Environment variables

- `PORT` (default `15002`)
- `HOST` (default `0.0.0.0`)
- `ANNOUNCE_DOMAIN` (contoh `relay.domainmu.com`) untuk mengumumkan alamat domain/WSS.

## Alamat yang dipakai di app

Saat server jalan, console akan menampilkan multiaddr, contoh:

```txt
/dns4/relay.domainmu.com/tcp/443/wss/p2p/<PEER_ID>
```

Masukkan alamat itu ke config app:
- `SharedPreferences` key `libp2p_bootstrap_csv` (CSV multiaddr), atau
- default di app (`window.RANDOOM_LIBP2P_BOOTSTRAP` / default MainActivity).

## Catatan

- Client WebView/browser umumnya butuh **WSS (TLS)**.
- Buka firewall port 80/443/15002 sesuai kebutuhan.
- Ini bootstrap + circuit-relay v2. Kestabilitas WebRTC antar NAT tetap tergantung topologi jaringan.
