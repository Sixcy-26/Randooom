<div align="center">

# Randooom 2.0

**Aplikasi chat & panggilan Android (Firebase Auth + Nostr E2EE + Cloudflare Workers + LiveKit)**

![Version](https://img.shields.io/badge/Version-2.3.0-0A7E8C?style=for-the-badge)
![Platform](https://img.shields.io/badge/Platform-Android-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Language](https://img.shields.io/badge/Language-Kotlin-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![UI](https://img.shields.io/badge/UI-Jetpack%20Compose%20%7C%20Material%203-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white)
![Auth](https://img.shields.io/badge/Auth-Firebase-FFCA28?style=for-the-badge&logo=firebase&logoColor=black)
![Chat](https://img.shields.io/badge/Chat-Nostr%20E2EE-6E56CF?style=for-the-badge)
![Backend](https://img.shields.io/badge/Backend-Cloudflare%20Workers-F38020?style=for-the-badge&logo=cloudflare&logoColor=white)

</div>

## Tentang Randooom 2.0

**Randooom 2.0** adalah aplikasi Android berbasis **Kotlin + Jetpack Compose (Material 3)** untuk chat, komunitas, dan panggilan suara/video.

Randooom 2.0 memisahkan **autentikasi akun** dari **kriptografi chat**:
- **Login & sesi akun** memakai **Firebase Auth** (Email/Password dan Google Sign-In via Android Credential Manager).
- **Pesan, identitas chat, dan enkripsi end-to-end** tetap memakai **Nostr** (`npub`/`nsec` internal).
- **Panggilan suara/video** memakai **LiveKit Cloud SFU**.
- **Backend** memakai **Cloudflare Workers + Durable Objects**.
- **Cadangan kunci/chat** memakai **Google Drive `appDataFolder`** (terenkripsi sisi klien).

> Catatan: Firebase digunakan untuk Auth/FCM (dan konfigurasi proyek). Pesan chat tidak disimpan sebagai backend chat utama di Firebase; routing/persistensi chat tetap berbasis Nostr.

## Apa yang Baru di Randooom 2.0

- **Identitas aplikasi baru:** nama **Randooom 2.0**, `applicationId` **`com.sixcy.randooom2`** (`versionName 2.3.0`, `versionCode 26`, `minSdk 26`, `targetSdk/compileSdk 37`). `namespace` Kotlin tetap `com.sixcy.randooom` untuk kompatibilitas kode, sehingga aplikasi bisa dipasang berdampingan dengan Randooom lama tanpa bentrok provider/action.
- **Auth dipisah dari kriptografi chat:** login/daftar memakai **Firebase Auth** (Email/Password & Google). Tidak ada login tamu/anonymous, tidak ada SMS, dan tidak ada input kunci Nostr di UI. Identitas Nostr dibuat/dikelola secara internal per akun Firebase.
- **Isolasi total namespace relay Nostr:** semua event publish/subscribe memakai namespace **`randooom2`** (bukan tag lama), sehingga traffic global/DM/grup/presence versi lama tidak bercampur.
- **Cadangan lokal manual diganti:** backup `nsec` lokal/manual dan alur SAF lama diganti dengan **Cadangan Chat otomatis ke Google Drive `appDataFolder`** yang terenkripsi sisi klien, dengan pemulihan saat login/perangkat baru.
- **Backend binding Firebase + Nostr:** `randooom-backend` memverifikasi **Firebase ID Token** dan menyediakan `POST /v1/auth/firebase-bind` (proof-of-possession Nostr) dengan fallback **NIP-98** sementara untuk kompatibilitas transisi.

## Arsitektur Singkat

| Lapisan | Teknologi | Keterangan |
|---|---|---|
| Login & sesi | Firebase Auth | Email/Password + Google Sign-In (Credential Manager). |
| Otorisasi API backend | Firebase ID Token (`Bearer`) | Fallback NIP-98 sementara untuk kompatibilitas transisi. |
| Chat & E2EE | Nostr (`npub`/`nsec` internal) | Identitas chat internal per Firebase UID; NIP-44/NIP-59/NIP-09 dipakai sesuai alur chat yang ada. |
| Panggilan suara/video | LiveKit Cloud (SFU) | Token panggilan diterbitkan backend. |
| Notifikasi push | Firebase Cloud Messaging (FCM) | Registrasi token ke backend/presence DO. |
| Backend | Cloudflare Workers + Durable Objects | Auth, presence, matchmaking, room, call, FCM registry, LiveKit token. |
| Cadangan kunci/chat | Google Drive REST API v3 (`appDataFolder`) | Otorisasi via Play Services `AuthorizationClient`; payload terenkripsi sisi klien. |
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
- Profil, teman, dan media.

### Panggilan & Notifikasi
- Panggilan suara/video 1-on-1 (LiveKit) lewat backend Worker.
- Push/wake-up FCM.
- Perpindahan kepemilikan token FCM ditangani saat akun berganti (lihat worker).

### Cadangan Chat (Google Drive)
- Tersedia untuk pengguna **Google** maupun **Email/Password** (Email/Password dapat menghubungkan Google Drive terpisah).
- Cek cadangan sebelum membuat kunci lokal baru pada login/perangkat baru (pilih pulihkan atau mulai dari awal).
- Backup otomatis via `WorkManager` (per akun UID) + tombol cadangkan sekarang.
- State UI: belum terhubung, aktif, perlu sambung ulang, penyimpanan penuh, sedang proses.
- Aksi: ubah kata sandi cadangan, putuskan sambungan, hapus cadangan di Drive (konfirmasi).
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

### 1) Konfigurasi Android (`local.properties`)

Buat/isi `local.properties` di root project (file ini sudah di-ignore Git). Jangan commit nilai aslinya.

```properties
BACKEND_BASE_URL=https://<worker-anda>.workers.dev
BACKEND_WS_URL=wss://<worker-anda>.workers.dev
LIVEKIT_URL=wss://<project>.livekit.cloud
```

### 2) Firebase (wajib untuk Auth/FCM)

1. Daftarkan Android app dengan package **`com.sixcy.randooom2`** di Firebase Console.
2. Aktifkan **Email/Password** dan **Google** di Firebase Authentication.
3. Unduh `google-services.json` dan letakkan di `app/google-services.json` (jangan commit secret/konfigurasi sensitif).
4. Tambahkan SHA-1 dan SHA-256 keystore yang dipakai ke Firebase (dan Google Cloud OAuth Android client yang sesuai).

Lihat SHA lokal:

```powershell
.\gradlew.bat signingReport
```

> Jangan menuliskan fingerprint SHA pribadi ke README publik.

### 3) Google Drive `appDataFolder` (Google Cloud Console)

Untuk fitur Cadangan Chat Google Drive:
- Aktifkan **Google Drive API**.
- Tambahkan scope `https://www.googleapis.com/auth/drive.appdata` pada konfigurasi OAuth/Data Access.
- Jika OAuth consent masih mode testing, tambahkan akun penguji (Test users).
- Pastikan OAuth Android client sesuai package `com.sixcy.randooom2` + SHA-1.
- Batasi API key Android ke package/SHA yang sesuai.

### 4) Build & test Android (Windows PowerShell)

```powershell
.\gradlew.bat :app:compileDebugKotlin
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:assembleDebug
```

### 5) Build release (debug-signed, sesuai konfigurasi saat ini)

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
│       │   ├── auth/FirebaseAuthManager.kt
│       │   ├── backend/RandooomBackend.kt
│       │   ├── backup/
│       │   │   ├── BackupEncryptionV2.kt
│       │   │   ├── BackupRestoreManager.kt
│       │   │   ├── BackupSnapshotBuilder.kt
│       │   │   ├── DriveBackupLogic.kt
│       │   │   ├── DriveBackupWorker.kt
│       │   │   └── GoogleDriveClient.kt
│       │   ├── nostr/
│       │   │   ├── NostrSignerManager.kt
│       │   │   └── RandooomProtocol.kt
│       │   ├── peer/
│       │   │   ├── EncryptionHelper.kt
│       │   │   ├── PeerMessage.kt
│       │   │   └── PeerViewModel.kt
│       │   └── ui/
│       │       ├── AuthScreen.kt
│       │       ├── RegisterScreen.kt
│       │       └── SettingsScreen.kt
│       └── test/java/com/sixcy/randooom/
│           ├── backup/...
│           ├── nostr/RandooomProtocolTest.kt
│           └── peer/...
├── worker/
│   ├── wrangler.toml
│   └── src/
│       ├── index.ts
│       ├── types.ts
│       ├── auth/firebase.ts
│       └── do/FcmRegistryDO.ts
├── CHANGELOG.md
└── README.md
```

## Keamanan & Privasi

- **E2EE chat:** enkripsi/dekripsi pesan dilakukan di sisi klien (Nostr). Kunci privat Nostr (`nsec`) tidak dikirim ke backend.
- **Pemisahan identitas:** Firebase UID dipakai untuk sesi/otorisasi backend; identitas Nostr dipakai untuk chat/kripto.
- **Cadangan terenkripsi:** payload cadangan dienkripsi sisi klien (AES-256-GCM + PBKDF2 + salt/IV acak, format `v2`). Kata sandi cadangan tidak disimpan plaintext; proteksi lokal memakai Android Keystore.
- **Nama file backup:** `randooom2_backup_<16-char-sha256-uid>.json` (per UID) untuk menghindari tabrakan antar akun.
- **Peringatan penting:** kata sandi cadangan tidak bisa direset. Jika lupa kata sandi atau data aplikasi tersembunyi di Google Drive dihapus, cadangan chat terenkripsi tidak dapat dipulihkan.
- **Rahasia repo:** jangan commit `local.properties`, `google-services.json`, service account, token, atau secret. Batasi API key Android sesuai package + SHA.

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
