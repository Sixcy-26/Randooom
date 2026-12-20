# Coturn (Docker) untuk Randooom

Setup TURN/STUN server sendiri memakai Docker.

## 1. Persiapan
- Server/VPS Linux dengan IP publik.
- Buka port firewall/security group:
  - `3478/tcp`
  - `3478/udp`
  - `5349/tcp` (untuk `turns:` TLS, opsional tapi disarankan)
  - `49400-49440/udp` (relay ports, harus sama dengan `turnserver.conf`)

## 2. Konfigurasi
Edit `turnserver.conf`:
- Ganti `user=randooom:CHANGE_THIS_STRONG_PASSWORD` dengan password kuat.
- Set `realm` (contoh domain kamu).
- Jika server di belakang NAT/cloud, isi:
  - `external-ip=IP_PUBLIC_SERVER`
  - `relay-ip=IP_PRIVATE_SERVER` (opsional, tergantung environment)

## 3. Jalankan

```bash
cd turn-server
docker compose up -d
docker compose logs -f coturn
```

## 4. (Opsional) Aktifkan TLS (`turns`)
1. Taruh sertifikat di folder `certs/`:
   - `certs/fullchain.pem`
   - `certs/privkey.pem`
2. Uncomment `cert=` dan `pkey=` di `turnserver.conf`.
3. Restart:

```bash
docker compose restart coturn
```

## 5. Pakai di Randooom
Update `iceServers` di `app/src/main/assets/peer_engine.html`:

```js
iceServers: [
  { urls: "stun:YOUR_DOMAIN_OR_IP:3478" },
  {
    urls: [
      "turn:YOUR_DOMAIN_OR_IP:3478?transport=udp",
      "turn:YOUR_DOMAIN_OR_IP:3478?transport=tcp",
      "turns:YOUR_DOMAIN_OR_IP:5349?transport=tcp"
    ],
    username: "randooom",
    credential: "CHANGE_THIS_STRONG_PASSWORD"
  }
]
```

## Catatan
- Untuk produksi, hindari credential TURN statis di APK publik. Gunakan TURN ephemeral credential (coturn REST/HMAC) via backend.
- Jika deploy di Linux dan ingin performa/kemudahan NAT, bisa pertimbangkan `network_mode: host` (sesuaikan firewall).

