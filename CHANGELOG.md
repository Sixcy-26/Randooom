# Changelog Randooom

## v2.1.5 (Stabilitas Relay & Penghapusan Event Nostr)

- Pemisahan kanal chat global baru (debug/release terpisah) agar riwayat global lama tidak tercampur.
- Perbaikan duplikasi pesan masuk (parser pesan) dan peningkatan stabilitas relay/tag Nostr.
- Perbaikan alur penghapusan event Nostr (NIP-09) dengan konfirmasi/status yang lebih jelas.
- Update versi aplikasi ke `2.1.5` (`versionCode 13`).

## v2.1.4 (Nostr Migration & Security Hardening)

### Auth / Cadangan Akun & Onboarding
• Migrasi identitas lokal ke Nostr (kunci lokal npub/nsec, tanpa Firebase Auth/Firestore/Analytics/Crashlytics).
• Backup akun terenkripsi password (ncryptsec, NIP-49 via quartz) dengan default ringan untuk HP spek rendah (logN aman), plus fallback baca backup legacy randooom-ncryptsec:v1:.
• Restore cadangan memverifikasi pubkey hasil dekripsi cocok dengan file cadangan sebelum impor kunci.
• Simpan/pulihkan cadangan via:
  ◦ Google Password Manager (Credential Manager).
  ◦ File SAF (Google Drive/penyimpanan) dengan baca/tulis di background, batas ukuran, dan validasi format.
• UI auth baru: 1-Tap Quick Start ("Mulai Chat Langsung"), pendaftaran sederhana 2 input, Masuk Akun Lama (buka file/tempel kode), pratinjau akun, pesan error ramah.
• Layar pembersihan akun lama (`LegacyResetScreen`) dengan tombol hapus data aplikasi untuk migrasi bersih.

### Media & Penyimpanan
• Auto-save foto dan video yang dikirim atau diterima ke penyimpanan perangkat (`Pictures/Randooom` & `Movies/Randooom` / cache internal) agar dapat dibuka dan diputar setiap saat di dalam aplikasi secara offline.

### Privasi, Chat & Grup
• Implementasi NIP-09 Event Deletion (kind: 5): penghapusan riwayat chat privat, grup, atau global otomatis mengirimkan permintaan hapus ke server relay Nostr.
• Perbaikan keanggotaan grup: grup hanya muncul di aplikasi jika pengguna benar-benar terdaftar sebagai anggota (`memberIds`).
• Filter chat global akun baru: menyembunyikan pesan chat global yang dikirim sebelum waktu pembuatan akun (`account_created_at`).
• Pembersihan UI chat: mengganti `@username` dengan **Nama** pengirim di seluruh chat dan header, serta menghilangkan username & Peer ID dari halaman Profil.

### Pengaturan & Keamanan
• Tambah menu Cadangan Akun di Pengaturan > Akun: buat & simpan file cadangan terenkripsi.
• Tambah pengaturan **"Buat / Ubah Password Akun"** bagi pengguna yang masuk via Quick Start tanpa password.
• Zona Berbahaya di Pengaturan > Akun: tombol **"Hapus & Bersihkan Semua Data Nostr"** (Reset Total) untuk membersihkan kunci, preferensi, dan riwayat secara total.

### Keamanan & Stabilitas Sistem
• Kunci privat lokal disimpan terenkripsi Android Keystore (randooom_nostr_keys.xml), migrasi aman dari format lama; clearKeys() saat logout.
• Indikator online 3 warna: Hijau (Nostr + WebRTC), Biru (Online Nostr), Abu-abu (Offline); teks tetap "Online" / "Offline".
• Anti-OOM/anti-freeze: scrypt/dekripsi di background, mutex single-flight, guard isCreatingBackup/isRestoringBackup, pre-check RAM/logN.
• Pembersihan data sensitif: tidak simpan password/secret di rememberSaveable, hapus payload backup sensitif lama dari prefs, tanpa log secret/stacktrace sensitif.
• PeerMessage dual-read decrypt (kompatibel wire v2.1.4), fast-path Base64 untuk payload besar; BOM UTF-8 dibersihkan.
