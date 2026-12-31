# Changelog Randooom

## v2.4.2 (Micro-presence, Perbaikan Voice Note, dan Build Release)

- Bump versi rilis ke `2.4.2` (versionCode 38).
- **Micro-presence "Lagi Ngapain?" (TTL 2 jam):** preset aktivitas lokal per akun, otomatis kedaluwarsa, ditampilkan di Profil dan kartu Akun Saya, serta disinkronkan lewat presence Nostr dengan validasi/clamp expiry/clock skew (kompatibel dengan klien lama).
- **Indikator online/offline:** teks Online/Offline di top bar utama dan header chat pribadi dihapus; status kehadiran memakai dot. Header Chat Global tetap menampilkan jumlah online.
- **Voice note pribadi:** perbaikan jalur terima `audio/file` agar voice note sampai ke penerima, status kirim/gagal + coba lagi, dan guard ukuran voice note.
- **UI/tema:** tema warna diperbarui (termasuk pengganti opsi ungu), wallpaper chat kustom per akun dengan crop, bar ketik chat privat/global lebih rapi mengikuti tema, nama pengirim masuk jadi pill kecil, label tab Teman diubah ke "Kontak".
- **Kebersihan & build:** perbaikan mojibake UTF-8 pada chat, hapus resource `app_header` yang tidak terpakai, aktifkan R8/shrink resource + `resourceConfigurations` (`en`,`in`), build release ditandatangani dengan debug keystore project yang sama (untuk distribusi uji internal, bukan Play Store).

## v2.4.1 (Keamanan Chat, Pesan Sementara, dan Voice Message)

- Bump versi rilis ke `2.4.1` (versionCode 37).
- **Keamanan Random Chat:** tambah aksi `Laporkan & blokir` serta pembatasan spam.
- **Pencarian pesan:** tambah pencarian pada chat pribadi berdasarkan isi, pengirim, dan balasan.
- **Pesan sementara:** tambah expiry message 24 jam pada format lokal, wire, dan backup.
- **Random matching:** tambah parameter preferensi bahasa dan topik saat matchmaking.
- **Voice message:** tambah perekaman M4A/AAC, permission mikrofon, pengiriman audio, dan kontrol play/stop.
- **Friend request:** sinkronisasi request, accept/reject, cache teman, dan koneksi peer diperbarui.
- **Presence online/offline:** membuka chat atau tersambung ke peer tidak lagi memalsukan status menjadi Online; status hanya mengikuti presence aktif dan heartbeat yang valid.
- **Daftar teman & profil:** user baru/placeholder memiliki status Offline secara default dan status Offline tetap dipertahankan saat profil belum menerima presence terbaru.
- **Uji perangkat:** APK debug berhasil dibangun dan dipasang pada Xiaomi Redmi Note 8 untuk verifikasi status presence.

## v2.4.0 (Fitur AI Randooom & Asisten Publik @randooomAI)

- Bump versi rilis ke `2.4.0` (versionCode 36).
- **Asisten Chat AI (`Randooom AI`):**
  - Tambah layar obrolan multi-turn **Randooom AI** yang bisa diakses dari tombol ikon ✨ di header utama (`MainScreen`), lengkap dengan prompt pembuka cepat, indikator mengetik, salin jawaban, dan hapus riwayat sesi.
  - Tambah mode **Buat Gambar** (`POST /v1/ai/image` via Cloudflare Worker dengan kuota harian terpisah **5 gambar/hari per pengguna**), pilihan rasio (`1:1`, `4:3`, `3:4`, `16:9`, `9:16`), preview inline + zoom fullscreen, dan simpan ke Galeri (`Pictures/Randooom`).
  - Header **Randooom AI** tampil bersih tanpa label teknis nama model agar lebih ramah pengguna.
- **Asisten AI Publik `@randooomAI` di Feed (via Cloudflare Worker):**
  - Endpoint baru `POST /v1/ai/reply` dan `GET /v1/ai/bot-info` di Worker `randooom-backend` dengan autentikasi Firebase ID Token, secret API key & `AI_BOT_NSEC` di Wrangler, dan kuota harian **15 permintaan/hari per pengguna** via Durable Object SQLite (`FcmRegistryDO`).
  - Penandatanganan event Nostr `kind 1` ber-tag `["client","randooom-ai"]` beserta broadcast relay dan fallback broadcast dari sisi klien.
  - Dukungan **membaca postingan foto** (`inlineData` untuk JPEG/PNG/WebP maks `140.000` karakter data URL) saat pengguna me-mention `@randooomAI` di komentar postingan foto.
  - Pinning anti-spoofing `FeedProtocol.AI_BOT_PUBKEY` yang disinkronkan dengan `/v1/ai/bot-info`, lencana **`AI`** warna navy/ice-blue di komentar Feed, serta indikator `"@randooomAI sedang menulis balasan..."`.
- **Mention `@nama` & Tanya `@randooomAI` di Chat:**
  - Tambah dukungan tag teman `@nama` dan panggil `@randooomAI` di **Chat Global**, **Chat Grup**, dan **Chat Pribadi** (saran otomatis saat mengetik `@`, sorotan mention, badge **`AI`**, serta indikator `"@randooomAI sedang menjawab..."`).
  - Balasan `@randooomAI` di ruang chat disimpan secara lokal tanpa mengirim isi chat privat/grup ke relay Nostr publik.
- **Ringkasan Chat, Saran Balasan Cepat, & Bantu Tulis Feed:**
  - Tambah **Ringkas Chat (AI)** dan **Saran Balasan (AI)** di Chat Privat, Chat Grup, dan Chat Global (`SmartReplyRow` + `ChatSummaryDialog`).
  - Perbaikan filter tipe pesan pada pemformat transkrip AI agar menerima pesan `group`, `private`, dan `chat` (sebelumnya hanya `text` sehingga memunculkan pesan "Belum ada pesan teks yang bisa diringkas.").
  - Tambah `FeedAiAssistBar` di composer Feed dengan mode **Buatkan**, **Poles**, **Santai**, dan **Singkat** (dibatasi maks 500 karakter).
- **UI/Inset Feed:**
  - Tambah padding bawah pada kolom input balasan di `FeedDetailSheet` agar counter `0/500` tidak terpotong di atas keyboard.

## v2.3.9 (Perbaikan Inset Chat, Media Picker, dan Navigasi)

- Bump versi rilis ke `2.3.9` (versionCode 35).
- **Chat UI/inset:**
  - Perbaikan bar input chat privat yang tenggelam saat keyboard muncul (edge-to-edge + `imePadding`/`consumeWindowInsets`).
  - Audit inset `GroupChatScreen`: root grup mengikuti padding Scaffold `MainScreen` (tanpa double `statusBarsPadding`), daftar pesan tetap `weight(1f)`, dan input/Ping (`CUY!!`) tetap aman saat keyboard terbuka/tertutup.
- **Navigasi sistem:** bar navigasi HP disembunyikan saat aplikasi dibuka (immersive mode, navigation bar only; status bar tetap).
- **Media (ACTION_OPEN_DOCUMENT / URI permission):**
  - `ChatMediaPreparer` menyalin media picker `content://` ke subfolder internal `context.filesDir/chat_media` (stream `.use {}`, aman untuk `SecurityException`/`IOException`), menghindari duplikasi file yang sudah berada di `filesDir`, dan tidak menyimpan URI picker mentah.
  - `MediaStorageHelper` menangani `SecurityException` saat baca `content://`/`file://` dengan pesan aman (tanpa crash).
  - `resolveMediaSource()` (Private/Group chat) tidak membuang semua `content://`; URI `content://` hanya di-skip/fallback ke `uploadedUrl`/sumber lain jika tidak bisa dibaca atau izinnya hilang.

## v2.3.8 (Feed Anti-Spam, Notifikasi Feed, Perbaikan Login)

- Bump versi rilis ke `2.3.8` (versionCode 34).
- **Feed:**
  - Foto feed bisa dibuka full view + zoom (viewer dialog) dan kompresi foto feed diperkecil agar lebih aman untuk limit relay.
  - Tambah sub-tab **Postingan Saya** di tab **Profil** untuk melihat semua postingan milik akun sendiri.
  - Anti-spam komentar: parser feed mewajibkan tag `["client","randooom2"]` untuk post/balasan Randooom, menolak mention/relasi e-tag ambigu, dan menghitung `replyCount` dari balasan valid terdedupe (bukan spam/duplikat/balasan terhapus/akun diblokir).
- **Notifikasi feed:** tray notification terpisah untuk like/komentar baru pada postingan sendiri (event realtime, anti-spam replay singkat).
- **Auth/login:** perbaikan hang "Menyiapkan akunmu..." saat login/daftar (timeout + fallback cek cadangan Firestore) agar tidak mutar terus; bind sesi saat register tidak dipanggil ganda.
- **Chat UI:** ikon status centang terkirim/dibaca diganti icon Material (bukan teks).

## v2.3.7 (Feed MVP, Perbaikan Notifikasi/Call/Media)

- Bump versi rilis ke `2.3.7` (versionCode 33).
- **Feed (MVP, Nostr publik):**
  - Tambah sub-tab **Feed Publik** di tab **Users** dan **Feed Teman** di tab **Teman** (tanpa tab bottom nav baru).
  - Postingan teks (maks 500 karakter), balasan 1 level, suka/batal suka, hapus postingan/balasan sendiri, lapor + blokir pengguna, daftar buka blokir di Setelan.
  - Cache lokal feed per akun Firebase (tanpa migrasi Room), subscription relay lifecycle-aware (aktif saat sub-tab feed tampil).
  - Hardening: verifikasi `event.id` + tanda tangan Schnorr (Quartz) untuk event feed kind 1/5/7, filter `#t=randooom2-feed` pada query/subscription teman, rekonstruksi like mempertimbangkan delete kind 5 atas like, reset state feed saat logout/UID kosong.
- **Notifikasi layanan:** sakelar "Tampilkan penanda aplikasi aktif" (channel service terpisah `randooom_service_status`) agar bisa disembunyikan dari pengaturan sistem tanpa mematikan chat/panggilan/FGS.
- **Panggilan:** perbaikan routing audio call/video call (LiveKit audio handler) dan pemisahan channel notifikasi layanan panggilan.
- **Chat:** tombol hapus chat global dikembalikan; ikon Ping global diganti petir; tab Riwayat Panggilan ditambah di layar Teman.
- **Media:** perbaikan buka/simpan foto & pemutaran video saat sumber media berupa path lokal/URL/content URI (bukan hanya data base64).
- **Profil/UI:** sembunyikan tampilan username di profil & setelan, serta sembunyikan npub saat buka profil dari Global Chat.

## v2.3.6 (Patch Audit: Key Grup, Tahan Kehilangan Ciphertext)

- Bump versi rilis ke `2.3.6` (versionCode 32).
- **Signing:** debug release keystore dibuat (`keystore/debug-release.keystore`, alias `androiddebugkey`) dan dipakai oleh signing config `debug` untuk build debug maupun release.
- **Key grup:** `group_key` dan `group_key_request` kini ditolak jika pengirim sudah dikeluarkan (kicked) dari grup.
- **Permintaan key grup:** dibatasi (cooldown 60 detik per grup) dan dihapus saat key grup tersedia.
- **Redekripsi ulang:** `redecryptGroupMessagesIfPossible` kini juga mendekripsi isi balasan (`replyToContent`) saat grup key baru tersedia.
- **Penyimpanan lokal:** ciphertext asli (`rawEncryptedContent` / `rawEncryptedReplyContent`) disimpan di JSON lokal (tidak ke wire) dan dibaca ulang saat memuat pesan; placeholder `[Pesan terenkripsi tidak dapat didekripsi]` tidak lagi menimpa ciphertext asli di penyimpanan lokal.

## v2.3.5 (Build Ulang Rilis)

- Bump versi rilis ke `2.3.5` (versionCode 31).
- Build APK release ditandatangani dengan debug keystore (konfigurasi project) untuk distribusi internal.
- Berisi perbaikan dari sesi 2.3.4 yang masih aktif di source (logika grup/reaction/call di ViewModel, resolver emoji, persiapan media aman di PrivateChatScreen, helper media, feedback hapus grup di MainActivity) serta sinkronisasi source stabil.

## v2.3.4 (Perbaikan Grup, Reaksi Emoji, dan Media Kamera)

- **Chat grup:**
  - Perbaikan pesan grup yang tidak masuk/terlihat saat metadata grup belum tersinkron (`group_sync` terlewat): pesan yang ditujukan ke user tetap diproses, grup placeholder dibuat otomatis, dan membership lokal di-heal bila daftar anggota stale.
  - Pengiriman pesan/reaksi grup lebih tangguh (fanout per anggota, feedback error saat grup tidak ditemukan).
  - Panggilan grup diperbaiki agar bisa dimulai/bergabung (inisiasi backend + join LiveKit, state call terhubung, kontrol call overlay aktif; leave/end membersihkan state grup call).
- **Hapus grup:**
  - Tambah dialog konfirmasi sebelum hapus grup.
  - Hasil hapus grup kini menampilkan feedback sukses/gagal (tidak silent); navigasi balik hanya saat hapus berhasil.
- **Media kamera (anti-OOM/crash):**
  - Foto kamera/galeri diproses di background: decode dengan downsampling (maks 1600px), koreksi orientasi EXIF, kompres JPEG sebelum kirim.
  - Video tidak lagi dibaca utuh ke memori/base64 di UI private chat; validasi ukuran video dengan pesan error ramah dan penanganan URI/file sementara yang lebih aman.
  - Indikator "Menyiapkan media..." saat kompresi/persiapan media.
- **Reaksi emoji:**
  - Perbaikan `ReactionEmojiResolver` dan picker reaksi grup yang rusak (mojibake) menjadi emoji Unicode asli.
  - Reaksi bisa toggle (tap emoji yang sama untuk batal), tampilan jumlah per-emoji konsisten di chat 1-on-1 dan grup.

## v2.3.3 (Cadangan PIN Cloud & Perbaikan Login Ulang)

- **Cadangan akun (PIN):**
  - Cadangan kunci akun dipindahkan ke Cloud Firestore dengan enkripsi berbasis PIN (tanpa Google Drive).
  - Saat login ulang di perangkat baru/lama, aplikasi memeriksa cadangan akun dan meminta PIN saat diperlukan agar identitas akun tetap sama.
- **Keamanan & kompatibilitas:**
  - Perbaikan kompatibilitas derivasi PIN untuk perangkat Android lama (`minSdk 24`).
  - Pemulihan kunci lokal dibuat lebih aman saat data lokal rusak/tidak bisa dibuka (fallback ke pemulihan cadangan PIN).
- **Pembersihan alur lama:**
  - Penjadwalan/izin Google Drive backup lama dinonaktifkan.

## v2.3.2 (Perbaikan Koneksi Google Drive & Tampilan Nama)

- **Cadangan Google Drive:**
  - Perbaikan penanganan error saat menghubungkan Google Drive (pesan lebih jelas untuk kasus izin dibatalkan, konfigurasi tidak cocok, atau masalah jaringan).
- **Tampilan pengguna:**
  - Layar Pengguna menampilkan nama akun (bukan username teknis).
  - Teks random chat grup diperbarui.

## v2.3.1 (Perbaikan Nama Profil & Emoji Reaksi)

- **Nama profil/teman:**
  - Profil pengguna sekarang dipublish otomatis saat sesi aktif (metadata Nostr), sehingga nama akun bisa tampil ke pengguna lain pada namespace `randooom2`.
  - Perbaikan simpan nama di Pengaturan: nama disinkronkan ke profil lokal, profil Firebase, dan binding backend (best-effort).
  - Fallback nama yang kosong tidak lagi menampilkan `npub`; diganti label ramah (`Pengguna-xxxxxx`).
  - Layar Pengguna/Daftar Teman: tampilan username teknis diganti dengan nama akun.
- **Reaksi chat:**
  - Perbaikan emoji reaksi yang rusak/mojibake agar tampil sebagai emoji normal.

## v2.3.0 (Randooom 2.0: Firebase Auth, Namespace Nostr Baru, Cadangan Google Drive)

- **Identitas aplikasi baru (side-by-side):**
  - Nama aplikasi menjadi **Randooom 2.0** dengan `applicationId` baru `com.sixcy.randooom2` (bisa terpasang berdampingan dengan versi lama).
  - Release tetap ditandatangani dengan debug keystore (konfigurasi build saat ini) untuk distribusi internal.
- **Login & sesi (Firebase):**
  - Login/daftar pakai **Email/Password** dan **Google** (Firebase Auth). Tanpa login tamu/anonymous dan tanpa input kunci Nostr di UI.
  - Identitas chat Nostr (`npub`/`nsec`) tetap internal untuk E2EE; kunci lokal dipisah per akun Firebase (namespace UID) agar tidak tercampur.
  - Backend/worker mendukung verifikasi Firebase ID Token + endpoint binding Firebase UID ↔ identitas chat (dengan proof kepemilikan kunci), fallback NIP-98 lama dipertahankan sementara.
- **Isolasi relay Nostr (Randooom 2.0):**
  - Semua event publish/subscribe pakai namespace tag baru `randooom2` (global/DM/grup/reaksi/typing/presence/profil/teman/media/sinyal panggilan), sehingga tidak bercampur dengan traffic versi lama.
- **Cadangan chat Google Drive (`appDataFolder`):**
  - UI Cadangan Chat di Pengaturan: hubungkan Google Drive, cadangkan sekarang, otomatis, ubah kata sandi cadangan, sambung ulang, putuskan, hapus cadangan (konfirmasi).
  - Backup dienkripsi sisi klien (AES-256-GCM, kata sandi cadangan tidak disimpan plaintext; proteksi lokal pakai Android Keystore). Restore memvalidasi/dekripsi sebelum impor; alur login baru menampilkan pilihan pulihkan/mulai dari awal saat kunci lokal belum ada.
  - Worker backup punya guard akun Firebase/UID dan status gagal/sambung ulang/kuota ditangani aman.
- **Pembersihan & keamanan:**
  - UI backup lokal Nostr/file picker lama dihapus dari Pengaturan (penyimpanan kunci internal E2EE tetap ada).
  - Perbaikan stabilitas: guard akun worker, pemetaan error Drive (401/403 kuota/404/429/5xx), dan pencegahan pemulihan menimpa state saat validasi gagal.

## v2.2.6 (Perbaikan Nama Profil, DM, dan Kunci Grup)

- **Chat pribadi (DM):**
  - Memperbaiki pesan DM masuk yang tampil sebagai "[Pesan terenkripsi tidak dapat didekripsi]": saat menerima pesan, aplikasi kini memakai fungsi decrypt yang sesuai (termasuk jalur DM v3) dan fallback kompatibilitas data lama, tanpa menimpa ciphertext asli saat decrypt gagal.
- **Nama/username teman & user:**
  - Memperbaiki fetch profil Nostr (kind 0) yang sempat tidak diulang saat relay belum tersambung, sehingga nama/username yang sebelumnya hanya tampil sebagai npub bisa dimuat ulang setelah koneksi relay siap.
- **Kunci grup (anti split-brain):**
  - Menambah distribusi kunci grup lewat DM terenkripsi (`group_key`) saat sinkronisasi grup, plus permintaan ulang kunci (`group_key_request`) bila pesan grup gagal didekripsi karena kunci lokal belum ada.
  - Setelah kunci grup diterima, pesan grup yang gagal didekripsi dicoba didekripsi ulang di memori (ciphertext asli tetap dipertahankan jika masih gagal).
- **Tes:**
  - Menambah unit test asimetri DM/grup dua akun (Alice/Bob) untuk arah kirim/terima, self-echo, mixed-case hex, dan kasus kunci grup belum ada tanpa menimpa ciphertext.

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

