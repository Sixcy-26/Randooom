# TURN Server Sendiri (coturn) untuk Randooom

Folder ini berisi konfigurasi minimal untuk menjalankan TURN/STUN server sendiri pakai `coturn` (Docker).

## 1) Siapkan server
- VPS/Linux dengan IP publik (disarankan).
- Buka port firewall/security group:
  - `3478/tcp`
  - `3478/udp`
  - `5349/tcp` (jika pakai TLS/TURNS)
  - `49160-49200/udp` (relay ports, sesuai `turnserver.conf`)

## 2) Edit konfigurasi
Edit [turnserver.conf](turnserver.conf):
- Ganti `user=randooom:CHANGE_THIS_STRONG_PASSWORD` dengan password kuat.
- Isi `realm` sesuai domain/server kamu (boleh tetap `randooom-turn` untuk testing).
- Jika server di belakang NAT/cloud, isi:
  - `external-ip=IP_PUBLIK_SERVER`
  - (opsional) `relay-ip=IP_PRIVATE_SERVER`

## 3) Jalankan coturn
Dari folder ini:

```bash
docker compose up -d
docker compose logs -f coturn
```

## 4) (Opsional tapi disarankan) Aktifkan TLS untuk `turns:`
- Letakkan sertifikat di folder `certs/`:
  - `certs/fullchain.pem`
  - `certs/privkey.pem`
- Uncomment baris `cert=` dan `pkey=` di `turnserver.conf`.
- Restart:

```bash
docker compose restart coturn
```

## 5) Pakai di app Randooom
Update `iceServers` di [../app/src/main/assets/peer_engine.html](../app/src/main/assets/peer_engine.html) agar pakai TURN server kamu.

Contoh:

```js
{
  urls: [
    "stun:YOUR_DOMAIN_OR_IP:3478",
    "turn:YOUR_DOMAIN_OR_IP:3478?transport=udp",
    "turn:YOUR_DOMAIN_OR_IP:3478?transport=tcp",
    "turns:YOUR_DOMAIN_OR_IP:5349?transport=tcp"
  ],
  username: "randooom",
  credential: "PASSWORD_YANG_SAMA_DI_turnserver.conf"
}
```

## 6) Catatan penting (keamanan)
- **Jangan hardcode credential TURN di aplikasi publik** untuk jangka panjang. Siapa pun bisa mengekstrak APK dan memakai TURN server kamu.
- Untuk produksi, gunakan **TURN ephemeral credentials** (username/password sementara yang dibuat backend, mis. HMAC REST auth di coturn).
- Batasi `realm`, monitor usage, dan pasang rate limiting/firewall.

## 7) Tes cepat
- Cek service jalan: `docker compose ps`
- Cek log saat client connect: `docker compose logs -f coturn`
- Tes ICE/TURN via browser tool seperti Trickle ICE (pakai stun/turn URL + username/password).