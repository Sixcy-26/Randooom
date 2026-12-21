<div align="center">

<!-- Ganti dengan path file logo / banner yang kamu unggah ke repo -->
<!-- <img src="assets/app_header.png" alt="Randooom Banner" width="100%" /> -->

# Randooom

**Aplikasi Chat Android (Global, Grup, Privat) dengan P2P + Firebase**

![Platform](https://img.shields.io/badge/Platform-Android-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Language](https://img.shields.io/badge/Language-Kotlin-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![UI](https://img.shields.io/badge/UI-Jetpack%20Compose%20%7C%20Material%203-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white)
![Backend](https://img.shields.io/badge/Backend-Firebase-FFCA28?style=for-the-badge&logo=firebase&logoColor=black)

</div>

## Tentang Randooom

**Randooom** adalah aplikasi chat Android berbasis **Kotlin + Jetpack Compose (Material 3)**. Transport chat/signaling menggunakan **Nostr (WebSocket relay) native** dan **WebRTC native** (GetStream) untuk panggilan, dengan **Firebase** untuk autentikasi, profil/presence, dan metadata grup.

## Fitur Utama

- **Global Chat (Randooom):** Obrolan global untuk semua pengguna.
- **Group Chat:** Buat grup, undang anggota, dan kirim pesan/reaction/media/ping di grup.
- **Private Chat:** Chat privat antar pengguna (transport Nostr).
- **Panggilan (Call):** Panggilan suara/video via WebRTC native dengan signaling Nostr (self-managed Android Telecom).
- **Nostr + WebRTC Native:** Koneksi relay Nostr native + WebRTC native (tanpa WebView P2P engine).
- **Autentikasi:** Login/register email & password (Firebase Auth) dan Google Sign-In (Credential Manager + Google ID).
- **Profil Pengguna:** Ubah nama, status, dan foto profil (crop/kompres).
- **Keamanan Biometrik (App Lock):** Opsi kunci aplikasi dengan biometrik/pin perangkat.
- **Video Player In-App:** Video yang dikirim di chat bisa diputar langsung di dalam aplikasi.
- **Notifikasi:** Notifikasi pesan/panggilan dengan pengaturan per kategori (chat pribadi, grup, global, CUY!!, telepon, video call: silent/getar/nada dering). Saat sedang membuka chat kategori tertentu, notifikasi tray kategori itu disembunyikan.
- **Keep-Alive:** Foreground service agar notifikasi/jaringan tetap aktif, termasuk restart setelah task di-swipe dan auto-start setelah boot (tergantung izin battery optimization device).
- **Backup & Restore Chat:** Simpan dan pulihkan riwayat chat ke/dari file JSON.
- **Update Wajib:** Cek update saat app dibuka; jika ada versi baru user diarahkan update (download & install APK dari screen update). Cek versi di Pengaturan juga bisa langsung download & install update lewat aplikasi.

## Pembaruan v2.1.3

- **Video player in-app:** video yang dikirim di chat pribadi/grup bisa diputar langsung di aplikasi.
- **Tab Permintaan Teman:** tab Permintaan selalu tampil di halaman Teman.
- **Indikator online Nostr:** status online user hanya tampil saat benar-benar terkoneksi lewat Nostr.
- **Fix crash kamera:** perbaiki crash saat ambil foto/video dari kamera untuk dikirim (path FileProvider + penanganan launch kamera lebih aman).
- **Notifikasi saat buka chat:** notifikasi tray disembunyikan untuk kategori chat yang sedang dibuka (global/pribadi/grup), kategori lain tetap muncul.
- **Update in-app dari Pengaturan:** cek Versi aplikasi bisa langsung download & install APK update lewat aplikasi.

## Pembaruan v2.1.2

- **Notifikasi per kategori:** ganti pengaturan per-chat menjadi kategori **Chat pribadi, Chat grup, Chat global, CUY!!, Telepon, Video call** (silent/getar/ganti nada).
- **Nada panggilan terpisah:** telepon suara dan video call punya pengaturan nada dering sendiri.
- **Notifikasi background/tray:** perbaiki deteksi foreground/background agar notifikasi chat private/grup tetap muncul saat app di luar aplikasi; notifikasi tray menampilkan isi chat masuk.

## Pembaruan v2.1.1

- **Fix pengiriman pesan Nostr:** perbaiki kasus “online tapi tidak bisa kirim pesan” (status online sekarang mengikuti koneksi relay Nostr yang benar-benar aktif, auto-reconnect + queue publish saat relay putus).
- **Call/Video call:** perbaiki alur permission mic/kamera/telepon saat mulai/terima call, perbaiki ICE candidate yang datang sebelum remote description siap, dan perbaiki end-call agar koneksi Telecom/WebRTC benar-benar berhenti.
- **Izin aplikasi:** tambah permintaan izin mic, kamera, dan telepon saat startup + tombol minta izin manual di Pengaturan.
- **Group call (MVP):** tambah call suara/video untuk chat grup buatan user (bukan global) dengan signaling Nostr + mesh WebRTC, banner peserta call, dan indikator “ngomong” (event signaling).
- **Info grup:** tap header grup untuk lihat daftar anggota, keluar grup (semua member), tambah anggota & hapus grup (admin).
- **Blokir teman:** blokir/unblock teman; teman yang diblokir hilang dari daftar teman dan tidak bisa kirim chat ke user; daftar blokir + buka blokir tersedia di Pengaturan (bebas dari error *nested scroll*).
- **Notifikasi & Status Online:** perbaikan keterangan chat pribadi "sedang mengetik...", perbaikan indikator online user yang sekarang terikat langsung dengan koneksi relay Nostr + WebRTC aktif (jika offline, status otomatis Offline).
- **Optimasi Ukuran APK:** pembersihan asset HTML/JS legacy yang tidak terpakai (`assets/nostr_engine.html`, `assets/peer_engine.html`), pembersihan *dead-code*, serta pengaktifan R8 Minification & Resource Shrinking untuk build release.

## Pembaruan v2.1.0

- **Migrasi transport chat ke Nostr native** (WebSocket relay) + **signaling/call WebRTC native** (GetStream).
- **Firebase chat dimatikan** (Firebase tetap dipakai untuk auth/profil/presence/metadata grup).
- **Layar cek update wajib** saat app dibuka: jika ada versi baru, user harus update dulu. Download APK dan install langsung dari screen update (fallback ke halaman release jika asset APK belum ada).
- **Android Telecom** (self-managed call) untuk panggilan.
- **Keep-alive lebih kuat**: foreground service + restart saat task di-swipe + auto-start setelah boot + shortcut ke pengaturan optimasi baterai.
- **Settings dirapikan** (sub-screen per kategori) + pengaturan notifikasi **per chat** (silent/getar/nada).
- **UI/Status**: indikator header jadi Online/Offline (Nostr+WebRTC) + jumlah user online; status teman “Online P2P” saat terkoneksi.
- **Perbaikan**: badge chat pribadi tidak hilang setelah chat dibuka.
- **Optimasi RAM/CPU**: cleanup resource WebRTC saat call selesai, capture video lebih ringan (640x480@24), dan throttle/reduce beban koneksi Nostr.
## Pembaruan v2.0.7

- **Pilihan Tema Aplikasi:** Tambah pengaturan tema di menu Pengaturan (Mods Solid default, Aurora Cyberpunk, Midnight Solid) dengan preferensi tema yang tersimpan dan langsung diterapkan.
- **Bersihkan Riwayat Chat:** Tambah tombol bersihkan chat di chat privat/grup/global serta opsi "Bersihkan Semua Riwayat Chat" di Pengaturan untuk menghapus riwayat privat, grup, dan global.
- **Konsistensi UI Tema:** Warna header/footer/dialog/input kini mengikuti tema aktif (menggantikan beberapa warna hardcoded) agar tampilan lebih konsisten.
- **Pembersihan Pesan Firebase Setelah Diproses:** Pesan yang diterima dari Firebase (termasuk reaction/receipt/typing/self-echo) dibersihkan setelah diproses untuk mengurangi penumpukan dan pemrosesan ulang.
- **Bump Versi Aplikasi:** Versi aplikasi diperbarui ke `2.0.7` (`versionCode 8`).

## Pembaruan v2.0.6a

- **Status Online di Background**: Pengguna tetap berstatus *online* saat keluar dari aplikasi (beralih ke background/home screen) dan hanya offline saat benar-benar melakukan *logout*.
- **Perbaikan Getar Sistem**: Menambahkan izin `VIBRATE` ke `AndroidManifest.xml` sehingga efek getar notifikasi dan getar ritmik "CUY!!" berfungsi dengan sempurna.
- **Pop-up Error Panggilan (`CallErrorDialog`)**: Menambahkan dialog pop-up peringatan interaktif yang jelas saat panggilan suara atau video call gagal dilakukan.

## Pembaruan v2.0.6

- **Keandalan Panggilan (Call Reliability):** Timeout 30 detik untuk panggilan keluar, validasi panggilan masuk agar tidak stuck, dan fallback otomatis ke panggilan suara jika izin kamera ditolak.
- **Suara Notifikasi Foreground:** Suara notifikasi pesan tetap berbunyi saat aplikasi sedang dibuka di *foreground*.
- **Pengaturan Getar & Silent Komprehensif:** Toggle aktif/nonaktif getar, pemilihan nada dering, dan opsi silent untuk semua kategori notifikasi (Pribadi, Grup, Randooom, Panggilan Masuk).
- **Getar Ritmik "CUY!!"**: Efek getaran khusus yang berritme (BBM Ping style) saat menerima pesan *Ping* ("CUY!!").
- **Perbaikan UI Pop-up Media**: Latar belakang dialog kirim foto/video diubah menjadi solid non-transparan dengan kontras teks dan tombol yang tajam dan mudah dibaca.

## Pembaruan v2.0.5

- Prioritas konektivitas chat: P2P utama, fallback otomatis ke Firebase saat P2P offline (termasuk grup/privat/receipt).
- Indikator status terpisah di UI: `Firebase` online/offline dan `P2P` online/offline.
- Chat privat mendukung kirim foto/video (kamera/galeri).
- Perbaikan status koneksi Firebase agar tidak salah tampil offline saat data berasal dari cache.

## Pembaruan v2.0.4

- Koneksi P2P lebih stabil (optimasi WebRTC/PeerJS, heartbeat, dan auto-reconnect).
- Chat lebih lancar dengan mode hybrid P2P + Firebase fallback/sync.
- PeerJS dimuat dari asset lokal aplikasi untuk startup engine yang lebih andal.
- Perbaikan overlay teks nama/status pada panggilan suara/video yang menumpuk.

## Tech Stack

| Lapisan | Teknologi / Komponen | Keterangan |
| :--- | :--- | :--- |
| **Bahasa** | Kotlin | Bahasa utama aplikasi Android |
| **UI** | Jetpack Compose, Material 3, Navigation Compose | UI deklaratif dan navigasi layar |
| **Async** | Kotlin Coroutines, Flow | Proses async dan state UI |
| **Auth** | Firebase Authentication, Credential Manager, Google Sign-In | Login email/password dan Google |
| **Data** | Cloud Firestore | Data user, grup, dan metadata aplikasi |
| **P2P Engine** | WebView + `assets/peer_engine.html` (PeerJS bridge) | Koneksi P2P, pesan privat, call |
| **Notifikasi** | Notification Channels + Foreground Service | Notifikasi chat dan update |
| **Keamanan Lokal** | AndroidX Biometric | Kunci aplikasi biometrik |
| **Monitoring** | Firebase Analytics, Firebase Crashlytics | Analitik dan crash reporting |
| **Update** | GitHub Releases API (`AppUpdateChecker`) | Cek versi terbaru dan unduh APK |

## Struktur Fitur (Ringkas)

- **Auth / Onboarding:** Login, register, Google Sign-In, setup username Google.
- **Main Screen:** Daftar chat/global, grup, member/friend, aksi profil/logout.
- **Private Chat:** Pesan privat, typing status, read status, reaction, ping, call.
- **Group Chat:** Pesan grup, reaction, ping, media/attachment.
- **Settings:** Profil, backup/restore chat, notifikasi, biometrik lock, cek update.

## Cara Instalasi (APK)

1. Buka tab **Releases** pada repositori ini.
2. Unduh file `.apk` versi terbaru.
3. Install APK di perangkat Android (izinkan *Install unknown apps* jika diminta).
4. Buka aplikasi **Randooom**, login, lalu mulai chat.

## Catatan Izin Android

Aplikasi menggunakan izin berikut (sesuai fitur):

- `INTERNET`, `ACCESS_NETWORK_STATE` (koneksi/chat/update)
- `POST_NOTIFICATIONS` (notifikasi chat/update, Android 13+)
- `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` (service keep-alive)
- `CAMERA`, `RECORD_AUDIO`, `MODIFY_AUDIO_SETTINGS` (fitur call/media)
- `VIBRATE` (efek getar notifikasi dan ping "CUY!!")

## Catatan Privasi & Keamanan

- **Enkripsi End-to-End (E2E) konten pesan:** Isi pesan chat dienkripsi pada level payload pesan (AES) sebelum dikirim/disimpan sebagai payload, kemudian didekripsi saat ditampilkan di penerima. Ini membantu melindungi isi pesan dari pembacaan langsung pada payload.
- Autentikasi menggunakan Firebase Authentication.
- Data aplikasi disimpan di Firebase Firestore (sesuai implementasi aplikasi).
- Kunci biometrik bersifat opsional dan dapat diaktifkan dari Pengaturan.
- Jangan membagikan kata sandi, token, atau data pribadi sensitif di ruang chat publik.

## Pengembang

Dikembangkan oleh **Muhammad Andhika Widyatna (Sixcy)**.

---

Jika kamu menemukan bug atau punya saran fitur, silakan buka **Issue** di repositori ini.

