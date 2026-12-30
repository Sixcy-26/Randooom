# Randooom Web (MVP)

Client web sederhana untuk Randooom 2.0 yang dibuat agar **bisa nyambung** dengan aplikasi Android yang ada.

## Apa yang sudah disiapkan

- **Auth Firebase** (Email/Password + Google) pakai config project yang sama.
- **Identitas Nostr** (generate/import `nsec`, simpan lokal di browser).
- **Koneksi ke relay Nostr** yang sama dengan event `kind 1`.
- **Global chat interop** (tag `randooom2` + `randooom2-global`, wire format `PeerMessage` JSON).
- **DM v3 (best-effort)**: port dari skema Android (`ECDH secp256k1` + `HKDF-SHA256` + `AES-256-GCM`, prefix `enc:v3:gcm:`).
- **Publish metadata/presence dasar** (kind 0 / 30315) dengan tag Randooom 2.0.

## Belum ada / perlu pengembangan lanjut

- Restore/import **Cadangan Chat Google Drive v2** (agar otomatis pakai kunci akun yang sama).
- Kompatibilitas DM/grup penuh (termasuk group key, media terenkripsi, reaksi/delete, dsb).
- Panggilan LiveKit (UI web + signaling via worker).
- Push notification web (FCM/Web Push).
- Hardening keamanan penyimpanan kunci di browser (saat ini MVP: localStorage).

## Setup

1. Masuk ke folder web:
   ```bash
   cd web
   npm install
   ```
2. Salin env:
   ```bash
   copy .env.example .env
   ```
   Isi nilai Firebase (project yang sama dengan Android `com.sixcy.randooom2`), URL worker, dan relay.
3. Jalankan:
   ```bash
   npm run dev
   ```
4. Buka URL yang ditampilkan Vite (default `http://localhost:5173`).

## Cara nyambung dengan akun Android

Agar chat/identitas benar-benar sama dengan Android:

1. Login Firebase dengan akun yang sama.
2. Gunakan **kunci Nostr yang sama** (nsec) dari akun tersebut.
   - MVP ini menyediakan import nsec manual.
   - Untuk produksi, tambahkan alur restore dari backup Drive v2 (`BackupEncryptionV2`).

> Catatan keamanan: jangan bagikan nsec. Siapa pun yang punya nsec bisa mengendalikan identitas chat tersebut.

## Catatan kompatibilitas

- Protokol namespace/tag disamakan dengan `app/src/main/java/com/sixcy/randooom/nostr/RandooomProtocol.kt`.
- Format pesan global mengikuti wire JSON `PeerMessage`.
- DM v3 di web adalah port best-effort; wajib diuji end-to-end dengan Android sebelum dipakai produksi.
