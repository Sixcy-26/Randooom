<div align="center">

# Randooom

**Aplikasi Chat Android (Global, Grup, Privat) dengan Nostr + WebRTC**

![Platform](https://img.shields.io/badge/Platform-Android-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Language](https://img.shields.io/badge/Language-Kotlin-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![UI](https://img.shields.io/badge/UI-Jetpack%20Compose%20%7C%20Material%203-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white)
![Transport](https://img.shields.io/badge/Transport-Nostr%20%2B%20WebRTC-8A2BE2?style=for-the-badge)

</div>

## Tentang Randooom

**Randooom** adalah aplikasi chat Android berbasis **Kotlin + Jetpack Compose (Material 3)**.
Identitas, presence, signaling chat, dan pertukaran pesan menggunakan **Nostr relay (native WebSocket)**. Panggilan suara/video menggunakan **WebRTC native**.

> Firebase telah sepenuhnya dihapus dari proyek ini.

## Fitur Utama

- **Identitas Nostr lokal:** Profil dibuat dari kunci Nostr lokal di perangkat (tanpa email/password/Google).
- **Global Chat:** Obrolan global untuk semua pengguna yang terhubung ke relay Nostr.
- **Group Chat:** Buat grup, undang anggota, kirim pesan/reaction/media/ping.
- **Private Chat:** Chat privat antar pengguna lewat Nostr.
- **Panggilan (Call):** Panggilan suara/video via WebRTC native dengan signaling Nostr (self-managed Android Telecom).
- **Profil Pengguna & Media:** Ubah nama, status, dan foto profil. Foto & video otomatis tersimpan di perangkat agar bisa dibuka/diputar kapan saja secara offline.
- **Keamanan Biometrik (App Lock):** Opsi kunci aplikasi dengan biometrik/pin perangkat.
- **Notifikasi & Keep-Alive:** Notifikasi pesan/panggilan dengan foreground service agar jaringan tetap aktif.
- **Backup & Restore Akun & Chat:** Simpan/pulihkan file cadangan terenkripsi (NIP-49 & SAF Google Drive).

## Changelog v2.1.5

- Pemisahan kanal chat global baru (debug/release terpisah) agar riwayat global lama tidak tercampur.
- Perbaikan duplikasi pesan masuk (parser pesan) dan peningkatan stabilitas relay/tag Nostr.
- Perbaikan alur penghapusan event Nostr (NIP-09) dengan konfirmasi/status yang lebih jelas.

## Changelog v2.1.4 (Nostr Migration & Security Hardening)

### Auth / Cadangan Akun & Onboarding
- Migrasi identitas lokal ke Nostr (kunci lokal npub/nsec, tanpa Firebase Auth/Firestore/Analytics/Crashlytics).
- Backup akun terenkripsi password (`ncryptsec`, NIP-49 via quartz) dengan default ringan untuk HP spek rendah (logN aman), plus fallback baca backup legacy `randooom-ncryptsec:v1:`.
- Restore cadangan memverifikasi pubkey hasil dekripsi cocok dengan file cadangan sebelum impor kunci.
- Simpan/pulihkan cadangan via Google Password Manager & File SAF (Google Drive).
- UI auth baru: 1-Tap Quick Start ("Mulai Chat Langsung"), pendaftaran 2 input, Masuk Akun Lama, pesan error ramah.
- Layar pembersihan akun lama (`LegacyResetScreen`) dengan tombol hapus data aplikasi untuk migrasi bersih.

### Media & Penyimpanan
- Auto-save foto dan video ke penyimpanan perangkat (`Pictures/Randooom` & `Movies/Randooom` / cache internal) agar dapat dibuka dan diputar setiap saat di dalam aplikasi secara offline.

### Privasi, Chat & Grup
- Implementasi NIP-09 Event Deletion (`kind: 5`): penghapusan riwayat chat privat, grup, atau global otomatis mengirimkan permintaan hapus ke server relay Nostr.
- Perbaikan keanggotaan grup: grup hanya muncul di aplikasi jika pengguna benar-benar terdaftar sebagai anggota (`memberIds`).
- Filter chat global akun baru: menyembunyikan pesan chat global yang dikirim sebelum waktu pembuatan akun (`account_created_at`).
- Pembersihan UI chat: mengganti `@username` dengan **Nama** pengirim di seluruh chat dan header, serta menghilangkan username & Peer ID dari halaman Profil.

### Pengaturan & Keamanan
- Tambah menu Cadangan Akun di Pengaturan > Akun: buat & simpan file cadangan terenkripsi.
- Tambah pengaturan **"Buat / Ubah Password Akun"** bagi pengguna yang masuk via Quick Start tanpa password.
- Zona Berbahaya di Pengaturan > Akun: tombol **"Hapus & Bersihkan Semua Data Nostr"** (Reset Total) untuk membersihkan kunci, preferensi, dan riwayat secara total.
- Indikator online 3 warna: Hijau (Nostr + WebRTC), Biru (Online Nostr), Abu-abu (Offline); teks tetap "Online" / "Offline".

### Keamanan & Stabilitas Sistem
- Kunci privat lokal disimpan terenkripsi Android Keystore (`randooom_nostr_keys.xml`), migrasi aman dari format lama; `clearKeys()` saat logout.
- Anti-OOM/anti-freeze: scrypt/dekripsi di background, mutex single-flight, guard `isCreatingBackup`/`isRestoringBackup`, pre-check RAM/logN.
- Pembersihan data sensitif: tidak simpan password/secret di `rememberSaveable`, hapus payload backup sensitif lama dari prefs, tanpa log secret/stacktrace sensitif.
- `PeerMessage` dual-read decrypt (kompatibel wire v2.1.4), fast-path Base64 untuk payload besar; BOM UTF-8 dibersihkan.

## Tech Stack

| Lapisan | Teknologi / Komponen | Keterangan |
| :--- | :--- | :--- |
| **Bahasa** | Kotlin | Bahasa utama aplikasi Android |
| **UI** | Jetpack Compose, Material 3, Navigation Compose | UI deklaratif dan navigasi layar |
| **Async** | Kotlin Coroutines, Flow | Proses async dan state UI |
| **Identity/Chat** | Nostr (WebSocket relay) + quartz-android | Identitas lokal, presence, pesan/signaling |
| **Panggilan** | WebRTC (Stream WebRTC Android) | Panggilan suara/video native |
| **Notifikasi** | Notification Channels + Foreground Service | Notifikasi chat dan update |
| **Keamanan Lokal** | AndroidX Biometric | Kunci aplikasi biometrik |
| **Update** | GitHub Releases API (`AppUpdateChecker`) | Cek versi terbaru dan unduh APK |

## Cara Instalasi (APK)

1. Buka tab **Releases** pada repositori ini.
2. Unduh file `.apk` versi terbaru.
3. Install APK di perangkat Android (izinkan *Install unknown apps* jika diminta).
4. Buka aplikasi **Randooom**, buat profil Nostr, lalu mulai chat.

## Catatan Izin Android

- `INTERNET`, `ACCESS_NETWORK_STATE` (koneksi Nostr/chat/update)
- `POST_NOTIFICATIONS` (notifikasi chat/update, Android 13+)
- `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` (service keep-alive)
- `CAMERA`, `RECORD_AUDIO`, `MODIFY_AUDIO_SETTINGS` (fitur call/media)
- `VIBRATE` (efek getar notifikasi)

## Catatan Privasi & Keamanan

- **Kunci Nostr lokal:** Kunci identitas disimpan lokal di perangkat.
- **Enkripsi payload pesan:** Isi pesan dienkripsi pada level payload (AES) sebelum dikirim, lalu didekripsi di penerima.
- Jangan membagikan kunci privat, atau data pribadi sensitif di ruang chat publik.

## Pengembang

Dikembangkan oleh **Muhammad Andhika Widyatna (Sixcy)**.

