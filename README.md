<div align="center">

<!-- Ganti dengan path file logo / banner yang kamu unggah ke repo -->
<!-- <img src="assets/app_header.png" alt="Randooom Banner" width="100%" /> -->

# Randooom

**Random Group Chat Berbasis Peer-to-Peer (P2P) untuk Android**

![Platform](https://img.shields.io/badge/Platform-Android-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Language](https://img.shields.io/badge/Language-Kotlin-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![UI](https://img.shields.io/badge/UI-Jetpack%20Compose%20%7C%20Material%203-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white)
![Backend](https://img.shields.io/badge/Backend-Firebase-FFCA28?style=for-the-badge&logo=firebase&logoColor=black)

</div>

## Tentang Randooom

**Randooom** adalah aplikasi *random group chat* untuk perangkat Android yang menghubungkan pengguna secara spontan ke dalam obrolan global maupun ruang grup acak. Menggabungkan mesin komunikasi *peer-to-peer* (P2P) terintegrasi dengan antarmuka **Jetpack Compose (Material 3)**, Randooom dirancang untuk pengalaman mengobrol yang cepat, modern, responsif, dan dilengkapi lapisan keamanan berlapis.

Identitas visual Randooom mengusung gaya modern dengan ikon gelembung percakapan berwarna ungu, coral, dan biru yang tampil menonjol—baik pada tema terang maupun tema gelap (*Dark Mode*).

## Fitur Utama

* **Random Group Chat & Global Chat:** Masuk ke ruang obrolan global atau bergabung dengan grup acak secara instan untuk berdiskusi dan berkenalan dengan pengguna lain.
* **Mesin Peer-to-Peer (P2P) Terintegrasi:** Dilengkapi modul `peer_engine.html` tertanam untuk mendukung komunikasi P2P dan menjaga privasi percakapan dengan enkripsi P2P.
* **Autentikasi Modern & Fleksibel:** Mendukung **Google Sign-In**, **Android Credential Manager** (termasuk dukungan *passkey*), dan autentikasi berbasis kata sandi melalui **Firebase Authentication**.
* **Keamanan Biometrik Perangkat:** Integrasi **AndroidX Biometric** untuk verifikasi sidik jari maupun kunci layar perangkat (PIN, pola, atau sandi) guna melindungi akses pengguna.
* **Perlindungan Anti-Bot & Integritas Aplikasi:** Menggunakan **Google Play Integrity API** dan **reCAPTCHA** untuk meminimalkan penyalahgunaan akun maupun bot di dalam ruang obrolan.
* **Profil & Preferensi Lokal Cepat:** Pengelolaan profil pengguna serta penyimpanan pengaturan lokal yang efisien menggunakan **Jetpack DataStore Preferences**.
* **Berbagi Gambar & Media:** Mendukung penyimpanan cloud melalui **Firebase Storage** serta mekanisme berbagi berkas gambar aman menggunakan **FileProvider**.
* **Material 3, Material You & Dark Mode:** Antarmuka adaptif berbasis **Material 3** lengkap dengan dukungan **Dynamic Color** (Android 12+) dan aset visual header khusus mode malam.
* **Analitik & Pemantauan Stabilitas:** Terintegrasi dengan **Firebase Analytics** dan **Firebase Crashlytics** untuk membantu pelacakan performa dan perbaikan bug secara cepat.

## Arsitektur & Tech Stack

Randooom dibangun sebagai aplikasi Android modern menggunakan pendekatan *hybrid* antara UI native **Jetpack Compose** dan mesin komunikasi P2P berbasis HTML asset.

| Lapisan | Teknologi / Komponen | Fungsi Utama |
| :--- | :--- | :--- |
| **Bahasa & Konkurensi** | Kotlin, Kotlin Coroutines | Pengembangan native & pemrosesan asinkron |
| **UI & Navigasi** | Jetpack Compose, Material 3, Navigation Compose, Material You | Antarmuka deklaratif, animasi, dan navigasi antarlayar |
| **Mesin P2P** | Embedded HTML Engine (`assets/peer_engine.html`) | Menjalankan logika inti komunikasi *peer-to-peer* |
| **Backend & Real-Time Data** | Firebase Auth, Cloud Firestore (gRPC & Protocol Buffers), Firebase Storage | Autentikasi, sinkronisasi data, dan penyimpanan media |
| **Keamanan & Verifikasi** | AndroidX Biometric, Credential Manager (FIDO/Passkey), Play Integrity, reCAPTCHA | Perlindungan akses, kredensial modern, dan pencegahan bot |
| **Penyimpanan Lokal** | AndroidX DataStore Preferences | Menyimpan konfigurasi & preferensi ringan di perangkat |
| **Monitoring** | Firebase Analytics, Firebase Crashlytics | Pelaporan crash dan pemantauan penggunaan aplikasi |
| **Sistem & Berbagi** | FileProvider, Backup & Data Extraction Rules | Berbagi gambar aman dan pengelolaan pencadangan data Android |

## Layar Utama

* **Login & Autentikasi:** Akses cepat menggunakan akun Google, *passkey*, atau metode kredensial yang didukung.
* **Global Chat & Group Chat:** Ruang interaksi utama untuk obrolan global maupun grup acak secara langsung.
* **Profil Pengguna:** Pengaturan identitas akun dan preferensi aplikasi dalam tampilan gelap maupun terang.

<!-- Uncomment dan sesuaikan path gambar setelah kamu mengunggah tangkapan layar ke repo
## Tangkapan Layar

| Login | Global Chat | Profil |
| :---: | :---: | :---: |
| <img src="screenshots/login.png" width="220" /> | <img src="screenshots/chat.png" width="220" /> | <img src="screenshots/profile.png" width="220" /> |
-->

## Cara Instalasi (APK)

1. Buka tab **Releases** pada repositori ini.
2. Unduh berkas `.apk` versi terbaru.
3. Buka berkas APK di perangkat Android kamu (aktifkan opsi *Instal dari sumber tidak dikenal* jika diminta).
4. Selesaikan proses instalasi, buka **Randooom**, lalu masuk untuk mulai mengobrol.

## Catatan Privasi & Keamanan

* Akses akun dilindungi oleh kombinasi **Firebase Authentication**, dukungan biometrik perangkat, serta proteksi **Play Integrity** dan **reCAPTCHA**.
* Aplikasi memanfaatkan aturan pencadangan (`backup_rules.xml` & `data_extraction_rules.xml`) untuk mengatur data yang boleh dicadangkan sistem Android.
* Jangan pernah membagikan kata sandi, token sesi, atau data pribadi sensitif di dalam ruang obrolan publik maupun grup acak.

## Rencana Pengembangan

* Peningkatan stabilitas dan optimasi koneksi *peer-to-peer* di berbagai kondisi jaringan.
* Penyempurnaan moderasi ruang obrolan global dan grup acak.
* Penambahan variasi kustomisasi profil dan pengalaman tema.

## Pengembang

Dikembangkan oleh **Muhammad Andhika Widyatna (Sixcy)**.

---

Jika kamu menemukan bug atau punya saran fitur, silakan buka **Issue** baru di repositori ini.
