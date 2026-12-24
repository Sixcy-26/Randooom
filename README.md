<div align="center">

# Randooom

**Aplikasi Chat Android (Nostr + Cloudflare Workers + LiveKit)**

![Platform](https://img.shields.io/badge/Platform-Android-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Language](https://img.shields.io/badge/Language-Kotlin-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![UI](https://img.shields.io/badge/UI-Jetpack%20Compose%20%7C%20Material%203-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white)
![Backend](https://img.shields.io/badge/Backend-Cloudflare%20Workers-F38020?style=for-the-badge&logo=cloudflare&logoColor=white)

</div>

## Tentang Randooom

**Randooom** adalah aplikasi chat Android berbasis **Kotlin + Jetpack Compose (Material 3)**.
Identitas dan pesan chat menggunakan **Nostr**. Untuk fitur random chat, presence, signaling panggilan, dan token LiveKit, aplikasi memakai backend **Cloudflare Workers + Durable Objects**. Panggilan suara/video memakai **LiveKit**.

> Firebase lama tidak dipakai sebagai backend chat utama. Integrasi Firebase yang ada saat ini dipakai untuk kebutuhan FCM (push data/wake-up) jika konfigurasi `google-services.json` tersedia.

## Fitur Utama

- **Identitas Nostr lokal:** Profil dibuat dari kunci Nostr lokal di perangkat (tanpa email/password/Google).
- **Global Chat:** Obrolan global lewat relay Nostr.
- **Group Chat:** Grup chat dengan undangan/anggota, pesan, reaksi, media, dan ping.
- **Private Chat:** Chat privat antar pengguna lewat Nostr.
- **Random Chat:** Pencarian pasangan/grup acak lewat backend matchmaking + room WebSocket.
- **Panggilan suara/video:** Panggilan 1-on-1 dan dukungan panggilan lewat LiveKit (token diterbitkan backend).
- **Push wake-up FCM:** Notifikasi/wake-up data untuk pesan/call (bergantung konfigurasi FCM).
- **Profil & media:** Ubah nama, status, dan foto profil. Media chat disimpan lokal di perangkat.
- **Cadangan & pemulihan:** Cadangan akun/chat terenkripsi (termasuk dukungan Google Drive/SAF sesuai fitur yang tersedia di aplikasi).
- **Keamanan lokal:** Opsi kunci aplikasi dengan biometrik/PIN perangkat.

## Arsitektur (Ringkas)

| Lapisan | Teknologi / Komponen | Keterangan |
| :--- | :--- | :--- |
| **Aplikasi Android** | Kotlin, Jetpack Compose, Material 3, Navigation Compose | UI dan alur aplikasi (`minSdk 26`, `targetSdk 37`, `compileSdk 37` sesuai `app/build.gradle.kts`) |
| **Chat & identitas** | Nostr (`quartz-android`), OkHttp WebSocket | Identitas lokal, event chat, presence/signaling Nostr |
| **Backend** | Cloudflare Workers + Durable Objects (`worker/`) | Auth NIP-98, presence, matchmaking, random room, call session, registry FCM, penerbitan token LiveKit |
| **Panggilan** | LiveKit Android SDK | Panggilan suara/video |
| **Notifikasi** | Firebase Cloud Messaging (data message) + Notification/FGS Android | Wake-up/pemberitahuan panggilan dan chat (jika FCM dikonfigurasi) |
| **Penyimpanan lokal** | SharedPreferences/DataStore file lokal + file media internal | Data akun/chat/media lokal per akun |
| **Backup** | SAF + Google Drive (terenkripsi) | Cadangan/pemulihan data aplikasi |

## Struktur Backend (`worker/`)

- Endpoint utama (lihat `worker/src/index.ts`): `/v1/auth/fcm`, `/v1/ws/presence`, `/v1/ws/room/:roomId`, `/v1/matchmaking/join`, `/v1/calls/initiate`, `/v1/calls/:id/action`, `/v1/livekit/token`, `/health`.
- Durable Objects (lihat `worker/wrangler.toml`): `UserPresenceDO`, `MatchmakerDO`, `RandomRoomDO`, `CallSessionDO`, `FcmRegistryDO`.
- Auth: NIP-98 melalui header `Authorization: Nostr <token>`.

## Konfigurasi & Build Lokal

### 1) Android (`local.properties`)

Buat/isi key berikut di `local.properties` (tanpa tanda kutip, tanpa `/` di akhir):

```properties
BACKEND_BASE_URL=https://<worker-anda>.workers.dev
BACKEND_WS_URL=wss://<worker-anda>.workers.dev
LIVEKIT_URL=wss://<project>.livekit.cloud
```

### 2) Firebase / FCM (opsional untuk push)

- Letakkan `app/google-services.json` di lokal (file ini diabaikan Git).
- Jika file tidak ada, plugin `google-services` tidak diterapkan otomatis (sesuai `app/build.gradle.kts`).

### 3) Secret Cloudflare Worker

Set secret lewat Wrangler (nama saja, jangan simpan nilainya di repo):

- `FCM_SERVICE_ACCOUNT_JSON`
- `LIVEKIT_API_KEY`
- `LIVEKIT_API_SECRET`
- `LIVEKIT_URL`
- `NIP98_ALLOWED_PUBKEYS` (opsional)

### 4) Perintah build/cek

Android:

```bash
./gradlew :app:compileDebugKotlin
./gradlew :app:assembleDebug
```

Worker (`worker/`):

```bash
npm run check
npm run dry-run
```

Catatan: perintah deploy Worker (`npm run deploy` / `wrangler deploy`) hanya dijalankan saat memang siap deploy.

## Keamanan & Privasi

- Kunci Nostr disimpan lokal di perangkat.
- Request backend memakai autentikasi NIP-98 (header `Authorization`).
- Jangan simpan secret/token/kunci di repo.
- Cadangan akun/chat dibuat dalam bentuk terenkripsi (lihat implementasi `app/src/main/java/com/sixcy/randooom/backup/`).
- Jangan bagikan kunci privat atau data sensitif di chat publik.

## Catatan Pengujian

- Perubahan terbaru sudah lolos kompilasi worker (`tsc --noEmit`) dan build Android debug pada sesi pengembangan.
- Uji end-to-end 2 perangkat fisik, panggilan lintas jaringan seluler/CGNAT, dan skenario FCM saat app ditutup paksa masih perlu verifikasi manual.

## Pengembang

Dikembangkan oleh **Muhammad Andhika Widyatna (Sixcy)**.

## Special Thanks

Allah SWT, Huq Sakamara (Cenly), Tasya, Selamet, AlyBeyy, Dan Teman-Teman yang tidak bisa ku sebutkan semua
