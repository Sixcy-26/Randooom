# Changelog Randooom

## v2.2.5 (Perbaikan Dekripsi Pesan Setelah Restart)

- **Dekripsi pesan lokal (bug utama):**
  - Memperbaiki mismatch `encrypt()` vs `decryptAuto()` untuk payload `enc:v3:gcm:`: decrypt sekarang mencoba fallback AAD kompatibilitas (`v3|compat`) saat AAD default kosong, sehingga pesan yang disimpan lokal bisa dibuka lagi setelah aplikasi ditutup/dibuka ulang.
- **Persistensi/parse pesan:**
  - `PeerMessage.parseJson/fromMap` kini memakai `decryptFn` bila tersedia (jalur terima DM/group v3) dan punya fallback aman ke secret lokal/legacy untuk kompatibilitas data lama.
  - `PeerMessage.toJson/toMap` menyamakan turunan secret per pesan (DM/group/global) agar simpan/muat ulang konsisten.
  - Jika dekripsi gagal, ciphertext asli dipertahankan (tidak ditimpa placeholder) saat data diserialisasi ulang, sehingga data tidak rusak permanen.
- **Tes:**
  - Menambah unit test persistensi pesan (DM/global round-trip simpan→restart→muat ulang, kompatibilitas payload lama DEFAULT_SECRET, dan kasus decrypt gagal tanpa menimpa ciphertext asli).

## v2.2.4 (Perbaikan Panggilan, Profil, dan Notifikasi Backup)

- **Panggilan (P0):**
  - Validasi/preflight konfigurasi URL backend sebelum request panggilan/LiveKit. Jika `BACKEND_BASE_URL`/`BACKEND_WS_URL` kosong atau tidak valid, aplikasi tidak lagi memanggil OkHttp dengan URL rusak (`/v1/...` tanpa skema).
  - Pesan error panggilan di UI diganti ke Bahasa Indonesia yang ramah pengguna (detail teknis tetap di Logcat), termasuk kasus layanan backend belum siap.
  - `CallActionReceiver` melewati aksi call saat URL backend belum valid agar tidak memicu error URL mentah.
  - Ditambahkan `local.properties.example` sebagai contoh konfigurasi lokal (tanpa secret).
- **Profil & tampilan nama/username:**
  - Resolver nama/username/foto profil dipusatkan untuk alur Chat Global/Random Chat (termasuk fallback akun sendiri) sehingga nama sendiri tidak tampil sebagai potongan hex pubkey.
  - Tab Teman & Chat / daftar anggota: baris `@username` disembunyikan jika kosong (tidak lagi menampilkan `@` sendirian), dan fallback nama/avatar lebih aman.
- **Notifikasi backup:**
  - Small icon notifikasi `Randooom Backup` disamakan dengan ikon Randooom (`app_logo`).
  - Notifikasi reconnect backup sekarang membuka Pengaturan aplikasi saat diketuk.
  - Notifikasi otomatis kebutuhan re-auth/password backup diberi pembatasan agar tidak spam (notifikasi manual tetap tampil).
- **UI & stabilitas:**
  - Label `Randooom` pada bottom navigation dibuat lebih kontras di dock navy.
  - Padding bawah daftar Teman & Chat ditambah agar item terakhir tidak tertutup bottom navigation.
  - ProGuard/R8: aturan keep untuk `WorkDatabase`/Room ditambahkan untuk mencegah crash startup release (`WorkDatabase_Impl`).

## v2.2.3 (Audit Backend/Worker, Hardening Keamanan, dan Perbaikan Stabilitas)

- **Keamanan (Worker/Auth):**
  - Verifikasi NIP-98 untuk WebSocket presence/room dilakukan sekali di edge (`handlePresenceWs`, `handleRoomWs`) pada URL publik asli. Header internal `x-verified-pubkey`/`x-verified-role` diisi oleh Worker dan header dari klien dibuang sebelum diteruskan ke Durable Object, untuk mencegah mismatch URL internal (`NIP98_URL_MISMATCH`) dan mencegah pemalsuan identitas internal.
  - `verifyNip98` mendukung decoding token Base64URL (`-`, `_`, padding `=`) selain Base64 standar.
  - Fallback query string `?auth=` dihapus; autentikasi NIP-98 wajib lewat header `Authorization: Nostr <token>`.
  - `UserPresenceDO`: watcher tidak bisa mengklaim `owner_pubkey` saat DO belum punya owner; koneksi non-owner pada DO yang belum terinisialisasi ditolak (`404`).
- **Perbaikan Worker/DO:**
  - `UserPresenceDO` dan `RandomRoomDO` tidak lagi memverifikasi ulang NIP-98 ke URL internal `https://do/ws`; keduanya memercayai header internal hasil verifikasi Worker.
  - `webSocketClose` di `UserPresenceDO` dan `RandomRoomDO` mengecualikan socket yang sedang ditutup saat menghitung socket aktif, agar status offline/left lebih akurat.
  - `RandomRoomDO.scheduleIdleCleanup(excludeWs?)` mengecualikan socket yang sedang ditutup saat menentukan apakah room masih punya koneksi aktif.
  - `worker/src/index.ts`: `JSON.parse(raw)` dibungkus `try/catch` pada handler HTTP yang membaca body (auth FCM, matchmaking join, call initiate/action, livekit token) sehingga body JSON rusak mengembalikan HTTP `400`, bukan `500`.
  - `worker/src/index.ts`: `decodeURIComponent` untuk route room WS dan call action dibungkus `try/catch` agar input encoding rusak mengembalikan HTTP `400`.
  - `MatchmakerDO` dan `CallSessionDO`: parsing body JSON (`readJson`) dibungkus `try/catch` agar input rusak mengembalikan HTTP `400`.
  - Import `verifyNip98` yang tidak terpakai dihapus dari `UserPresenceDO.ts` dan `RandomRoomDO.ts`.
- **Perbaikan Android:**
  - `CallForegroundService`: guard `Build.VERSION.SDK_INT >= Build.VERSION_CODES.R` sebelum memakai konstanta tipe foreground service mikrofon/kamera, dengan fallback aman untuk Android di bawah API 30.
  - `app/build.gradle.kts`: aturan lint `CredManMissingDal` dinonaktifkan dengan alasan jelas (app memakai Credential Manager untuk simpan kredensial lokal, bukan alur password sign-in dengan Digital Asset Links).
- **Repo & build:**
  - `.gitignore` diperkuat untuk file lokal/rahasia/artefak build/log/IDE (termasuk `.env*`, `.dev.vars*`, `google-services.json`, `*service-account*.json`, `*firebase-adminsdk*.json`, `*credentials*.json`, `*.pem/*.p12/*.key/*.jks/*.keystore`, `keystore.properties`, folder build/node_modules/.wrangler/.idea/.kotlin, dan log crash).
  - File artefak/log/IDE yang sempat ter-track dihapus dari index Git (file lokal konfigurasi penting tidak dihapus dari disk).
  - Verifikasi yang dilakukan di sesi ini: `npx tsc --noEmit` (worker) lulus, `npm run dry-run` / `wrangler deploy --dry-run` lulus, `:app:compileDebugKotlin --rerun-tasks` lulus, `:app:assembleDebug` lulus. `:app:lintDebug` masih gagal karena error `PropertyEscape` di `gradle.properties` baris `org.gradle.java.home` (baris lokal yang saat ini ada di working tree).
- **Catatan sebelum rilis:**
  - Pengujian end-to-end 2 perangkat fisik (HP A & HP B), termasuk panggilan lintas jaringan seluler/CGNAT dan skenario FCM saat app ditutup paksa, masih perlu verifikasi manual.
  - Nilai `BACKEND_BASE_URL`, `BACKEND_WS_URL`, dan `LIVEKIT_URL` di `local.properties` perlu diisi di mesin build lokal sebelum fitur backend/call diuji.
  - Status versi di `app/build.gradle.kts` saat ini: `versionCode 21`, `versionName "2.2.3"` (pastikan ini memang versi rilis yang diinginkan sebelum build rilis).

## v2.2.2 (Notifikasi, Isolasi Akun, Media, & Logout Presence)

- Notifikasi: Global Chat kembali masuk tray. Notifikasi chat disatukan jadi 1 layer menumpuk (InboxStyle) per akun, dengan supresi hanya untuk room yang sedang aktif (Global/Pribadi/Grup) dan anti-spam replay/cooldown. Stack notifikasi dibersihkan saat room dibuka/logout.
- Media (JSON + file lokal `filesDir`, tanpa server upload): status kirim media jadi `UPLOADING/SENDING_EVENT/SENT/FAILED_UPLOAD/FAILED_SEND` dengan tap retry. File outgoing disalin ke storage lokal akun; retry pakai file lokal yang sudah siap (tanpa encode ulang) dan status `Terkirim` hanya setelah minimal 1 relay mengembalikan OK. Event wire tidak menyertakan path lokal (`localMediaPath/uploadedUrl`).
- Isolasi akun: data privat chat/grup/metadata/notif dipisah per pubkey (`acct_<pubkey>_*` + namespace file lokal akun), migrasi legacy hanya untuk akun aktif lama, dan reset in-memory saat ganti/login/logout agar data akun lain tidak bocor.
- UI chat: `adjustResize` + penanganan IME agar header chat (Global/Pribadi/Grup) tetap terlihat saat keyboard muncul.
- Presence/logout: saat logout/ganti akun, app menandatangani event presence OFFLINE (termasuk state WebRTC offline) dengan key akun lama, publish + tunggu ACK/flush singkat, lalu stop heartbeat/listener/call/DC, close relay dengan clear subs/pending queue, clear session in-memory, dan pakai `sessionEpoch` guard untuk mencegah heartbeat/callback lama menghidupkan status online lagi.
- WebRTC presence: `WebRtcPresenceManager` di-wire (start/foreground/desired peers/sinyal `presence_dc_*` masuk-keluar, snapshot state) dengan guard self-echo/blocked/target/stale timestamp; `onStateChanged` hanya publish saat state berubah dan diblok saat logout.
- Typing: abaikan event typing replay lama (>10 detik), TTL auto-reset, dan clear saat pesan/offline/reset.
- Update versi aplikasi ke `2.2.2` (`versionCode 20`).

## v2.2.1 (Perbaikan Grup, Media Video, dan WebRTC Presence)

- Perbaiki chat grup end-to-end: normalisasi `ChatGroup.fromJson` (ID lowercase/dedupe/filter kicked), buffer+flush pesan grup saat metadata belum ada, harden handler `group_sync`/kind 40, dan tambah log trace `[GROUP_TRACE]`.
- Perbaiki media foto/video: simpan permanen di `filesDir/media/images|videos|thumbs` (JSON index status, atomic write), generate thumbnail+durasi video, bubble video dengan preview/play/durasi, pemutar in-app + fallback `FileProvider` â€œBuka di luarâ€, dan fix `file_paths.xml` untuk akses file media lokal.
- Perbaiki WebRTC presence (tanpa memalsukan UI): longgarkan gate network (jangan blokir hanya karena belum VALIDATED), reset backoff/circuit breaker saat foreground/network/chat-open, start manager saat signal masuk, ICE restart + renegosiasi offer ter-guard, publish presence saat relay reconnect, serta log diagnostik `[WebRtcDiag]`/`[RELAY_ACK]`/`[PUBLISH]`/`[UI_MAP]`.
- Update versi aplikasi ke `2.2.1` (`versionCode 19`).

## v2.2.0 (WebRTC Always-On Presence, Perbaikan Grup & Reaksi)

- Tambah indikator status **WebRTC** (3 warna: abu-abu/biru/hijau) tepat di bawah indikator Nostr di avatar/list/header/detail profil; status Nostr dan WebRTC dipisah (tidak saling meniru).
- WebRTC presence always-on (data-only, tanpa mic/kamera): probe kesiapan ICE nyata (STUN), persistent presence DataChannel selektif (max peer terbatas, backoff/circuit breaker), signaling `presence_dc_*` terpisah dari call signaling (tidak memicu dering), dan heartbeat/TTL.
- Satukan konfigurasi ICE/STUN/TURN lewat provider bersama (call manager + presence manager); probe tetap STUN-only, fallback TURN hanya untuk DC saat tersedia; tanpa log kredensial sensitif.
- Perbaikan panggilan WebRTC 1-on-1: `callId`/state lifecycle lebih ketat, antrian ICE sebelum remote SDP, penanganan glare/timeout/reconnect/cleanup, kontrol mute/speaker/kamera/switch camera, dan logging diagnostik.
- Perbaikan chat grup: dedupe/merge pesan lebih stabil (ID event/lokal), scroll tidak lompat paksa, guard anggota/kicked, aksi admin kick member, dan tambah teman dari dalam grup.
- Perbaikan nama/username: parsing metadata profil Nostr (`kind 0`) lebih kompatibel (`display_name/displayName/name/username/nip05`), tidak menimpa nama valid dengan fallback, dan request profil untuk pubkey yang belum punya metadata.
- Perbaikan reaksi chat privat/grup: picker emoji UTF-8 asli dan resolver terpusat (`+`, `-`, shortcode, unicode escape/entity) agar tidak tampil sebagai kode.
- Perbaikan header chat privat: status â€œSedang mengetikâ€¦â€ kini punya TTL/validasi stale/offline (tidak muncul saat kedua status offline), aksi Call/Video/Blokir/Hapus dipindah ke menu `â‹®`, dan tombol Ping dipindah ke samping ikon Kamera dengan cooldown.
- Update versi aplikasi ke `2.2.0` (`versionCode 18`).

## v2.1.8 (Tambah Teman Langsung & Anti Duplikat Chat)

- Ubah alur pertemanan: tambah teman langsung menjadi teman (tanpa permintaan/accept), dengan sinkronisasi otomatis ke kedua sisi (`friend_add`, kompatibel dengan event lama).
- Perbaiki chat berulang/duplikat di chat privat dan grup: dedupe atomik berdasarkan ID pesan saat menerima/menyimpan, sehingga event Nostr yang datang ganda tidak masuk dua kali.
- Tambah filter `targetId` pada pesan privat/grup bernama agar pesan yang bukan untuk user ini tidak ikut diproses.
- Dedupe riwayat chat saat load (privat/global/grup) untuk membersihkan duplikat lama yang sudah tersimpan.
- Update versi aplikasi ke `2.1.8` (`versionCode 16`).

## v2.1.7 (Perbaikan Permintaan Pertemanan & Info Aplikasi)

- Perbaiki permintaan pertemanan yang tidak muncul: pesan Nostr bertarget (friend request/accept/reject/DM) sekarang menyertakan tag `p` penerima sehingga tertangkap subscription `#p` penerima.
- Hardening handler/simpan permintaan pertemanan: normalisasi ID (trim/lowercase/distinct) dan validasi state sebelum mutasi/simpan/notifikasi.
- Hapus tampilan Identitas Nostr (NPUB/Pubkey Hex) dari halaman Profil.
- Tambah bagian "Tentang" di Pengaturan > Aplikasi (deskripsi singkat aplikasi, Dev. Sixcy, dan Special Thanks).
- Build release APK ditandatangani dengan debug keystore.
- Update versi aplikasi ke `2.1.7` (`versionCode 15`).

## v2.1.6 (Perbaikan Notifikasi Global & Stabilitas Presence)

- Ganti semua tag kanal Nostr ke `randooom-v4` (users/teman/grup/global/chat pribadi/chat grup) agar kanal baru bersih.
- Samakan tag global chat debug dan release ke `randooom-v4`.
- Perbaiki bug user tampil double/online ganda untuk akun yang sama (normalisasi ID + dedupe).
- Chat global: matikan tray notifikasi dan suara; khusus ping `CUY!!` hanya getar.
- APK release ditandatangani dengan debug keystore (signed) untuk memudahkan instalasi.
- Update versi aplikasi ke `2.1.6` (`versionCode 14`).

## v2.1.5 (Stabilitas Relay & Penghapusan Event Nostr)

- Pemisahan kanal chat global baru (debug/release terpisah) agar riwayat global lama tidak tercampur.
- Perbaikan duplikasi pesan masuk (parser pesan) dan peningkatan stabilitas relay/tag Nostr.
- Perbaikan alur penghapusan event Nostr (NIP-09) dengan konfirmasi/status yang lebih jelas.
- Update versi aplikasi ke `2.1.5` (`versionCode 13`).

## v2.1.4 (Nostr Migration & Security Hardening)

### Auth / Cadangan Akun & Onboarding
â€¢ Migrasi identitas lokal ke Nostr (kunci lokal npub/nsec, tanpa Firebase Auth/Firestore/Analytics/Crashlytics).
â€¢ Backup akun terenkripsi password (ncryptsec, NIP-49 via quartz) dengan default ringan untuk HP spek rendah (logN aman), plus fallback baca backup legacy randooom-ncryptsec:v1:.
â€¢ Restore cadangan memverifikasi pubkey hasil dekripsi cocok dengan file cadangan sebelum impor kunci.
â€¢ Simpan/pulihkan cadangan via:
  â—¦ Google Password Manager (Credential Manager).
  â—¦ File SAF (Google Drive/penyimpanan) dengan baca/tulis di background, batas ukuran, dan validasi format.
â€¢ UI auth baru: 1-Tap Quick Start ("Mulai Chat Langsung"), pendaftaran sederhana 2 input, Masuk Akun Lama (buka file/tempel kode), pratinjau akun, pesan error ramah.
â€¢ Layar pembersihan akun lama (`LegacyResetScreen`) dengan tombol hapus data aplikasi untuk migrasi bersih.

### Media & Penyimpanan
â€¢ Auto-save foto dan video yang dikirim atau diterima ke penyimpanan perangkat (`Pictures/Randooom` & `Movies/Randooom` / cache internal) agar dapat dibuka dan diputar setiap saat di dalam aplikasi secara offline.

### Privasi, Chat & Grup
â€¢ Implementasi NIP-09 Event Deletion (kind: 5): penghapusan riwayat chat privat, grup, atau global otomatis mengirimkan permintaan hapus ke server relay Nostr.
â€¢ Perbaikan keanggotaan grup: grup hanya muncul di aplikasi jika pengguna benar-benar terdaftar sebagai anggota (`memberIds`).
â€¢ Filter chat global akun baru: menyembunyikan pesan chat global yang dikirim sebelum waktu pembuatan akun (`account_created_at`).
â€¢ Pembersihan UI chat: mengganti `@username` dengan **Nama** pengirim di seluruh chat dan header, serta menghilangkan username & Peer ID dari halaman Profil.

### Pengaturan & Keamanan
â€¢ Tambah menu Cadangan Akun di Pengaturan > Akun: buat & simpan file cadangan terenkripsi.
â€¢ Tambah pengaturan **"Buat / Ubah Password Akun"** bagi pengguna yang masuk via Quick Start tanpa password.
â€¢ Zona Berbahaya di Pengaturan > Akun: tombol **"Hapus & Bersihkan Semua Data Nostr"** (Reset Total) untuk membersihkan kunci, preferensi, dan riwayat secara total.

### Keamanan & Stabilitas Sistem
â€¢ Kunci privat lokal disimpan terenkripsi Android Keystore (randooom_nostr_keys.xml), migrasi aman dari format lama; clearKeys() saat logout.
â€¢ Indikator online 3 warna: Hijau (Nostr + WebRTC), Biru (Online Nostr), Abu-abu (Offline); teks tetap "Online" / "Offline".
â€¢ Anti-OOM/anti-freeze: scrypt/dekripsi di background, mutex single-flight, guard isCreatingBackup/isRestoringBackup, pre-check RAM/logN.
â€¢ Pembersihan data sensitif: tidak simpan password/secret di rememberSaveable, hapus payload backup sensitif lama dari prefs, tanpa log secret/stacktrace sensitif.
â€¢ PeerMessage dual-read decrypt (kompatibel wire v2.1.4), fast-path Base64 untuk payload besar; BOM UTF-8 dibersihkan.

