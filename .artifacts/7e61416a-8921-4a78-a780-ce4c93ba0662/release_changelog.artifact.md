# Randooom v2.1.1 Release Notes & Changelog

## Versi: `2.1.1` (Version Code: 10)

### 🚀 Peningkatan & Perbaikan Terbaru (v2.1.1)
1. **Perbaikan Indikator Typing**: Keterangan "sedang mengetik..." di chat pribadi kini diperbarui secara real-time dan akurat.
2. **Fix Bug Crash Pengaturan Teman Diblokir**: Memperbaiki masalah aplikasi tertutup sendiri (*force close/crash*) saat membuka sub-menu **Teman Diblokir** di halaman Setelan (dengan menghapus konflik *nested scroll*).
3. **Akurasi Status Online**: Indikator online user kini dikaitkan langsung dengan status koneksi relay Nostr + WebRTC (`nostrRelayCount`). Jika perangkat offline/tidak terhubung ke relay, status otomatis menampilkan **Offline**.
4. **Optimasi & Reduksi Ukuran APK**:
   - Menghapus asset HTML/JS legacy yang tidak lagi digunakan (`assets/nostr_engine.html`, `assets/peer_engine.html`).
   - Membersihkan fungsi dead-code pada ViewModel.
   - Mengaktifkan optimasi R8 Minification (`isMinifyEnabled = true`) dan Resource Shrinking (`isShrinkResources = true`) untuk build release agar ukuran file APK semakin ramping.

---
*Dikembangkan oleh Muhammad Andhika Widyatna (Sixcy).*
