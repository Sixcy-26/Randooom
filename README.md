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

## Special Thanks

Allah SWT, Huq Sakamara (Cenly), Tasya, Selamet, AlyBeyy, Dan Teman-Teman yang tidak bisa ku sebutkan semua 

