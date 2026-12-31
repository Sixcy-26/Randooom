<div align="center">

# Randooom 2.0

**Open-source Android chat app (Kotlin + Jetpack Compose) with Firebase Auth, Nostr E2EE messaging, LiveKit calls, and Cloudflare Workers backend.**

**Aplikasi chat & panggilan Android open-source (Firebase Auth + Nostr E2EE + Cloudflare Workers + LiveKit)**

![Version](https://img.shields.io/badge/Version-2.4.2-0A7E8C?style=for-the-badge)
![Platform](https://img.shields.io/badge/Platform-Android-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Language](https://img.shields.io/badge/Language-Kotlin-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![UI](https://img.shields.io/badge/UI-Jetpack%20Compose%20%7C%20Material%203-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white)
![Auth](https://img.shields.io/badge/Auth-Firebase-FFCA28?style=for-the-badge&logo=firebase&logoColor=black)
![Chat](https://img.shields.io/badge/Chat-Nostr%20E2EE-6E56CF?style=for-the-badge)
![Backend](https://img.shields.io/badge/Backend-Cloudflare%20Workers-F38020?style=for-the-badge&logo=cloudflare&logoColor=white)

</div>

## Tentang Randooom 2.0

**Randooom 2.0** adalah **aplikasi chat Android open-source** berbasis **Kotlin + Jetpack Compose (Material 3)** untuk chat global/random, DM pribadi, grup, komunitas, dan panggilan suara/video.

Randooom 2.0 memisahkan **autentikasi akun** dari **kriptografi chat**:
- **Login & sesi akun** memakai **Firebase Auth** (Email/Password dan Google Sign-In via Android Credential Manager).
- **Pesan, identitas chat, dan enkripsi end-to-end (E2EE)** tetap memakai **Nostr** (`npub`/`nsec` internal).
- **Panggilan suara/video** memakai **LiveKit Cloud SFU**.
- **Backend** memakai **Cloudflare Workers + Durable Objects**.
- **Cadangan kunci/chat** memakai **Google Drive `appDataFolder`** (terenkripsi sisi klien).

> Catatan: Firebase digunakan untuk Auth/FCM (dan konfigurasi proyek). Pesan chat tidak disimpan sebagai backend chat utama di Firebase; routing/persistensi chat tetap berbasis Nostr.

**Keywords:** Android chat app, Kotlin chat app, Jetpack Compose, Firebase Authentication, Nostr, end-to-end encryption (E2EE), LiveKit voice/video call, Cloudflare Workers, messaging app.

## Apa yang Baru di Randooom 2.0

- **Identitas aplikasi baru:** nama **Randooom 2.0**, `applicationId` **`com.sixcy.randooom2`** (`versionName 2.4.2`, `versionCode 38`, `minSdk 26`, `targetSdk/compileSdk 37`). `namespace` Kotlin tetap `com.sixcy.randooom` untuk kompatibilitas kode, sehingga aplikasi bisa dipasang berdampingan dengan Randooom lama tanpa bentrok provider/action.
- **Auth dipisah dari kriptografi chat:** login/daftar memakai **Firebase Auth** (Email/Password & Google). Tidak ada login tamu/anonymous, tidak ada SMS, dan tidak ada input kunci Nostr di UI. Identitas Nostr dibuat/dikelola secara internal per akun Firebase.
- **Isolasi total namespace relay Nostr:** semua event publish/subscribe memakai namespace **`randooom2`** (bukan tag lama), sehingga traffic global/DM/grup/presence versi lama tidak bercampur.
- **Cadangan lokal manual diganti:** backup `nsec` lokal/manual dan alur SAF lama diganti dengan **Cadangan Chat otomatis ke Google Drive `appDataFolder`** yang terenkripsi sisi klien, dengan pemulihan saat login/perangkat baru. (Cadangan PIN Cloud via Firestore juga tersedia di rilis lanjutan.)
- **Backend binding Firebase + Nostr:** `randooom-backend` memverifikasi **Firebase ID Token** dan menyediakan `POST /v1/auth/firebase-bind` (proof-of-possession Nostr) dengan fallback **NIP-98** sementara untuk kompatibilitas transisi.

## Pembaruan Terbaru (v2.3.1 - v2.4.2)

Ringkasan dari [CHANGELOG.md](CHANGELOG.md):

- **v2.4.2:** micro-presence **"Lagi Ngapain?"** (TTL 2 jam, sinkron presence Nostr, validasi expiry/clock skew), perbaikan pengiriman/terima voice note privat, penyegaran tema/wallpaper chat per akun, indikator online disederhanakan (dot), pembersihan resource `app_header`/mojibake UTF-8, serta build release (R8/shrink) ditandatangani debug keystore project untuk uji internal.
- **v2.4.1:** keamanan random chat (lapor & blokir + anti-spam), pencarian pesan chat pribadi, pesan sementara 24 jam, preferensi bahasa/topik random matching, voice message (M4A/AAC, play/stop), sinkronisasi friend request, dan perbaikan presence online/offline.
- **v2.4.0:** **Randooom AI** (chat multi-turn, mode buat gambar via Worker, kuota harian), **@randooomAI** publik di Feed, mention `@nama` + `@randooomAI` di chat, ringkasan chat/saran balasan cepat, bantu tulis Feed, serta perbaikan inset UI feed.
- **v2.3.9:** perbaikan inset/keyboard bar input chat, navigasi sistem immersive (navigation bar), dan penanganan media picker `content://`/URI permission yang lebih aman.
- **v2.3.8:** Feed anti-spam, notifikasi like/komentar feed, perbaikan login "Menyiapkan akunmu...", dan ikon status terkirim/dibaca.
- **v2.3.7:** MVP Feed publik/teman (Nostr kind 1/5/7, cache lokal, anti-spoof signature/id check), riwayat panggilan, perbaikan audio/video call, media lokal/URL/content URI, dan sakelar penanda aplikasi aktif.
- **v2.3.6:** hardening key grup (blokir key dari anggota kicked), rate-limit request key grup, re-decrypt balasan grup, dan penyimpanan ciphertext asli untuk retry decrypt.
- **v2.3.5:** build ulang rilis + sinkronisasi perbaikan stabil grup/reaction/call/media.
- **v2.3.4:** perbaikan sinkronisasi grup, reaksi emoji/toggle, hapus grup dengan konfirmasi, dan persiapan media kamera anti-OOM.
- **v2.3.3:** cadangan PIN cloud (Firestore, enkripsi berbasis PIN) dan perbaikan login ulang/pemulihan kunci.
- **v2.3.2:** perbaikan koneksi Google Drive dan tampilan nama user.
- **v2.3.1:** perbaikan nama profil/sinkronisasi metadata Nostr, fallback nama ramah, dan emoji reaksi.

## Arsitektur Singkat

| Lapisan | Teknologi | Keterangan |
|---|---|---|
| Login & sesi | Firebase Auth | Email/Password + Google Sign-In (Credential Manager). |
| Otorisasi API backend | Firebase ID Token (`Bearer`) | Fallback NIP-98 sementara untuk kompatibilitas transisi. |
| Chat & E2EE | Nostr (`npub`/`nsec` internal) | Identitas chat internal per Firebase UID; NIP-44/NIP-59/NIP-09 dipakai sesuai alur chat yang ada. |
| Feed publik/teman | Nostr event publik (kind 1/5/7) | Feed MVP dengan cache lokal, validasi signature/event, dan anti-spam. |
| AI assistant | Cloudflare Worker + Gemini API | Chat AI, ringkasan/saran balasan, bantu tulis feed, dan balasan `@randooomAI`. |
| Panggilan suara/video | LiveKit Cloud (SFU) | Token panggilan diterbitkan backend. |
| Notifikasi push | Firebase Cloud Messaging (FCM) | Registrasi token ke backend/presence DO. |
| Backend | Cloudflare Workers + Durable Objects | Auth, presence, matchmaking, room, call, FCM registry, LiveKit token, AI endpoint. |
| Cadangan kunci/chat | Google Drive REST API v3 (`appDataFolder`) + Firestore (PIN) | Backup terenkripsi sisi klien; pemulihan saat login/perangkat baru. |
| Penyimpanan lokal | SharedPreferences / file internal | Data lokal dipisah per akun (UID/pubkey) sesuai implementasi. |

## Fitur Utama

### Akun & Autentikasi
- Daftar/Masuk dengan Email & Kata Sandi.
- Masuk dengan Google.
- Lupa kata sandi (reset email Firebase).
- Logout membersihkan sesi Firebase dan state lokal in-memory; identitas Nostr internal tetap dikelola aman di perangkat.

### Chat & Komunitas (Nostr `randooom2`)
- Chat global (room `r2:global`).
- DM pribadi.
- Grup (termasuk metadata/kunci grup, alur `group_key` / `group_key_request`).
- Reaksi emoji, hapus pesan (NIP-09), indikator mengetik, presence/heartbeat.
- Profil, teman, dan media (foto/video/voice message).
- Pencarian pesan di chat pribadi.
- Pesan sementara (expiry 24 jam).
- Mention `@nama` dan panggilan `@randooomAI` di chat.
- Random chat dengan preferensi bahasa/topik, aksi lapor & blokir, dan anti-spam.

### Feed (MVP, Nostr publik)
- Feed publik & feed teman.
- Post teks (maks 500 karakter), balasan 1 level, suka/batal suka, hapus post/balasan sendiri.
- Lapor + blokir pengguna, daftar buka blokir.
- Notifikasi like/komentar feed.
- Hardening anti-spam/anti-spoof (verifikasi event id/signature, filter tag, dedupe).

### AI (Randooom AI)
- Layar chat AI multi-turn (prompt cepat, salin jawaban, hapus riwayat).
- Mode buat gambar via backend Worker (kuota harian).
- Balasan `@randooomAI` di Feed/chat (melalui Worker, dengan autentikasi Firebase ID token).
- Ringkasan chat & saran balasan cepat.
- Bantu tulis Feed (Buatkan/Poles/Santai/Singkat).

### Panggilan & Notifikasi
- Panggilan suara/video 1-on-1 (LiveKit) lewat backend Worker.
- Riwayat panggilan.
- Push/wake-up FCM.
- Perpindahan kepemilikan token FCM ditangani saat akun berganti (lihat worker).
- Sakelar penanda aplikasi aktif (channel service terpisah).

### Cadangan Chat
- **Google Drive `appDataFolder`:** tersedia untuk pengguna Google maupun Email/Password (bisa hubungkan Google Drive terpisah).
- **Cadangan PIN Cloud (Firestore):** cadangan kunci akun terenkripsi berbasis PIN untuk pemulihan login/perangkat baru.
- Cek cadangan sebelum membuat kunci lokal baru pada login/perangkat baru (pilih pulihkan atau mulai dari awal).
- Backup otomatis via `WorkManager` (per akun UID) + tombol cadangkan sekarang.
- State UI: belum terhubung, aktif, perlu sambung ulang, penyimpanan penuh, sedang proses.
- Aksi: ubah kata sandi cadangan, putuskan sambungan, hapus cadangan (konfirmasi).
- Enkripsi sisi klien (AES-256-GCM, format v2) dengan kata sandi cadangan; proteksi lokal kata sandi cadangan memakai Android Keystore.

## Isolasi Protokol Relay Nostr (`randooom2`)

Sumber konstanta: `app/src/main/java/com/sixcy/randooom/nostr/RandooomProtocol.kt`.

- Tag aplikasi utama: `["t","randooom2"]`
- Tag client: `["client","randooom-2.0"]`
- Identifier presence: `d = "r2:presence"`
- Filter/subscribe hanya menerima namespace `randooom2` (event lama tidak diterima).

<details>
<summary>Tabel tag lama → baru (Randooom 2.0)</summary>

| Tipe Event | Tag Lama (legacy) | Tag Baru (Randooom 2.0) |
|---|---|---|
| App/client tag | `["t","randooom-v4"]` | `["t","randooom2"]` + `["client","randooom-2.0"]` |
| Global chat | tag global lama | `randooom2-global` (`GLOBAL_CHAT_TAG` build config) |
| DM / private | tag lama | `randooom2-dm` |
| Grup / metadata grup | tag lama | `randooom2-group` |
| Kunci grup | tag lama | `randooom2-group-key` |
| Presence / heartbeat | `d=randooom-presence` + tag lama | `d=r2:presence` + `randooom2-presence` |
| Typing | tag lama | `randooom2-typing` |
| Reaksi | tag lama | `randooom2-reaction` |
| Hapus pesan (NIP-09) | tag lama | `randooom2-delete` |
| Profil | tag lama | `randooom2-profile` |
| Teman | tag lama | `randooom2-friend` |
| Media | tag lama | `randooom2-media` |
| Sinyal panggilan | tag lama | `randooom2-call` |
| Room global (wire) | `global` (legacy) | `r2:global` |

</details>

## Prasyarat & Setup Lokal

### Prasyarat
- Android Studio + Android SDK (project memakai `compileSdk 37`, `targetSdk 37`, `minSdk 26`).
- JDK yang kompatibel dengan Android Gradle build (disarankan JBR dari Android Studio).
- Node.js + npm (untuk `worker/`).
- Akun Firebase (project) + Google Cloud Console.
- Akun LiveKit Cloud (untuk panggilan).

### 1) Firebase (wajib untuk Auth/FCM)

1. Daftarkan Android app dengan package **`com.sixcy.randooom2`** di Firebase Console.
2. Aktifkan **Email/Password** dan **Google** di Firebase Authentication.
3. Unduh `google-services.json` dan letakkan di `app/google-services.json` (jangan commit secret/konfigurasi sensitif).
4. Tambahkan SHA-1 dan SHA-256 keystore yang dipakai ke Firebase (dan Google Cloud OAuth Android client yang sesuai).

Lihat SHA lokal:

```powershell
.\gradlew.bat signingReport
```

> Jangan menuliskan fingerprint SHA pribadi ke README publik.

### 2) Google Drive `appDataFolder` (Google Cloud Console)

Untuk fitur Cadangan Chat Google Drive:
- Aktifkan **Google Drive API**.
- Tambahkan scope `https://www.googleapis.com/auth/drive.appdata` pada konfigurasi OAuth/Data Access.
- Jika OAuth consent masih mode testing, tambahkan akun penguji (Test users).
- Pastikan OAuth Android client sesuai package `com.sixcy.randooom2` + SHA-1.
- Batasi API key Android ke package/SHA yang sesuai.

### 3) Build & test Android (Windows PowerShell)

```powershell
.\gradlew.bat :app:compileDebugKotlin
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:assembleDebug
```

### 4) Build release (debug-signed, sesuai konfigurasi saat ini)

```powershell
.\gradlew.bat :app:assembleRelease
```

> `release` saat ini memakai debug signing config (`signingConfig = signingConfigs.getByName("debug")`) untuk distribusi internal. Untuk rilis produksi, gunakan release keystore yang aman dan daftarkan SHA-nya ke Firebase/Google Cloud.

## Test yang Ada (unit test)

Sumber: `app/src/test/java/com/sixcy/randooom/`.

- `backup/BackupEncryptionV2Test.kt` (encrypt/decrypt, password salah, payload korup, schema tidak dikenal)
- `backup/BackupNamingTest.kt` (hash UID, nama file backup, work name per UID)
- `backup/DriveBackupLogicTest.kt` (mapping HTTP Drive + guard UID worker)
- `nostr/RandooomProtocolTest.kt` (namespace/tag `randooom2`, penolakan tag legacy)
- `peer/EncryptionHelperTest.kt`, `peer/PeerMessagePersistenceTest.kt`, `peer/DmGroupAsymmetryTest.kt`
- `feed/FeedProtocolTest.kt`, `feed/FeedStoreTest.kt`
- `ai/GeminiClientTest.kt`
- `ui/MentionUtilsTest.kt`
- `PeerMessageTest.kt`, `ExampleUnitTest.kt`

## Backend Cloudflare Workers (`worker/`)

### Konfigurasi

`worker/wrangler.toml`:
- `FIREBASE_PROJECT_ID` (non-secret, env var; gunakan nilai project Firebase Anda)
- Durable Objects: `UserPresenceDO`, `MatchmakerDO`, `RandomRoomDO`, `CallSessionDO`, `FcmRegistryDO`

Secret (set via Wrangler, jangan commit nilainya):
- `LIVEKIT_API_KEY`
- `LIVEKIT_API_SECRET`
- `LIVEKIT_URL`
- `FCM_SERVICE_ACCOUNT_JSON`
- `NIP98_ALLOWED_PUBKEYS` (opsional)
- Secret AI/Worker untuk fitur `@randooomAI` & AI image/reply (mis. API key Gemini/AI dan `AI_BOT_NSEC`) sesuai kebutuhan deployment.

### Endpoint utama (lihat `worker/src/index.ts`)

- `GET /health`
- `POST /v1/auth/fcm` (register FCM token)
- `DELETE /v1/auth/fcm` (hapus FCM token)
- `POST /v1/auth/firebase-bind` (Firebase ID token + Nostr proof-of-possession)
- `GET /v1/ws/presence?pubkey=<pubkey>` (WebSocket presence)
- `GET /v1/ws/room/:roomId` (WebSocket random room)
- `POST /v1/matchmaking/join`
- `POST /v1/calls/initiate`
- `POST /v1/calls/:id/action`
- `POST /v1/livekit/token`
- `POST /v1/ai/reply` (balasan AI, auth Firebase ID token)
- `POST /v1/ai/image` (buat gambar AI, auth Firebase ID token)
- `GET /v1/ai/bot-info` (info bot AI publik)

Auth:
- `verifyAuthPubkey` menerima **Firebase Bearer token** terlebih dahulu, lalu fallback **NIP-98** (`Authorization: Nostr <token>`).
- Endpoint `/v1/auth/firebase-bind` mewajibkan Firebase ID token valid dan `nostrProof` (NIP-98) yang ditandatangani kunci Nostr.

### Perintah worker (PowerShell)

```powershell
cd worker
npm install
npx tsc --noEmit
npx wrangler deploy --dry-run
# deploy saat siap:
npx wrangler deploy
```

## Struktur Proyek (ringkas)

```text
.
├── app/
│   ├── build.gradle.kts
│   ├── google-services.json            # lokal (jangan commit)
│   └── src/
│       ├── main/java/com/sixcy/randooom/
│       │   ├── MainActivity.kt
│       │   ├── ai/                     # Randooom AI (Gemini/Worker client, model, UI state)
│       │   ├── auth/FirebaseAuthManager.kt
│       │   ├── backend/RandooomBackend.kt
│       │   ├── backup/
│       │   │   ├── BackupEncryptionV2.kt
│       │   │   ├── BackupRestoreManager.kt
│       │   │   ├── BackupSnapshotBuilder.kt
│       │   │   ├── DriveBackupLogic.kt
│       │   │   ├── DriveBackupWorker.kt
│       │   │   └── GoogleDriveClient.kt
│       │   ├── feed/                   # Feed publik/teman (Nostr kind 1/5/7)
│       │   ├── nostr/
│       │   │   ├── NostrSignerManager.kt
│       │   │   └── RandooomProtocol.kt
│       │   ├── peer/
│       │   │   ├── EncryptionHelper.kt
│       │   │   ├── PeerMessage.kt
│       │   │   └── PeerViewModel.kt
│       │   └── ui/
│       │       ├── AiAssistantScreen.kt
│       │       ├── AuthScreen.kt
│       │       ├── RegisterScreen.kt
│       │       └── SettingsScreen.kt
│       └── test/java/com/sixcy/randooom/
│           ├── ai/...
│           ├── backup/...
│           ├── feed/...
│           ├── nostr/RandooomProtocolTest.kt
│           ├── peer/...
│           └── ui/...
├── worker/
│   ├── wrangler.toml
│   └── src/
│       ├── index.ts
│       ├── types.ts
│       ├── ai/feedAi.ts
│       ├── auth/firebase.ts
│       └── do/FcmRegistryDO.ts
├── web/                                # Web client (Vite/TS) terkait Randooom
├── CHANGELOG.md
└── README.md
```

## Keamanan & Privasi

- **E2EE chat:** enkripsi/dekripsi pesan dilakukan di sisi klien (Nostr). Kunci privat Nostr (`nsec`) tidak dikirim ke backend.
- **Pemisahan identitas:** Firebase UID dipakai untuk sesi/otorisasi backend; identitas Nostr dipakai untuk chat/kripto.
- **Cadangan terenkripsi:** payload cadangan dienkripsi sisi klien (AES-256-GCM + PBKDF2 + salt/IV acak, format `v2`). Kata sandi cadangan tidak disimpan plaintext; proteksi lokal memakai Android Keystore.
- **Nama file backup:** `randooom2_backup_<16-char-sha256-uid>.json` (per UID) untuk menghindari tabrakan antar akun.
- **Peringatan penting:** kata sandi cadangan tidak bisa direset. Jika lupa kata sandi atau data aplikasi tersembunyi di Google Drive dihapus, cadangan chat terenkripsi tidak dapat dipulihkan.
- **Rahasia repo:** jangan commit `google-services.json`, service account, token, atau secret. Batasi API key Android sesuai package + SHA.

## Catatan Rilis & Checklist Sebelum Produksi

- Pastikan `google-services.json` untuk package `com.sixcy.randooom2` sudah terpasang.
- Deploy `worker/` agar endpoint Firebase binding aktif di produksi.
- Daftarkan SHA-1/SHA-256 **release keystore** (jika berbeda dari debug) ke Firebase Console dan Google Cloud OAuth Android client.
- Fallback NIP-98 masih dipertahankan sementara (transisi).
- Uji manual 2 perangkat: daftar/login Email & Google, DM/grup/global, panggilan LiveKit, FCM, backup/restore Google Drive, logout/ganti akun.

## Pengembang

Dikembangkan oleh **Muhammad Andhika Widyatna (Sixcy)**.

## Special Thanks

Allah SWT, Huq Sakamara (Cenly), Tasya, Selamet, AlyBeyy, dan teman-teman yang tidak bisa disebutkan semua.
