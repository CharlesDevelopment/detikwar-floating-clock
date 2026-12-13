# Arsip Versi v1.3.0 (Update Kontrol Overlay: Hide, Lock & Floating Unlock)

## Berkas Binary
- **File APK:** `DetikWar-v1.3.0-debug.apk`
- **Ukuran:** `6.888.008` byte
- **SHA-256:** `44EC2AF4E6B5A5E63E7F1B865D574E7CA55C4A72A3C2A43DF0CCBEA550A8C86E`

## Ringkasan Pembaruan dari v1.2.0
1. **Mode Normal:** Tombol **Hide** (ikon mata dicoret), tombol **Lock** (ikon gembok tertutup), tombol **Close X**, dan handle resize tampil rapi di overlay dengan kontras >= 3:1 dan feedback tekan (`bg_overlay_icon_btn.xml`).
2. **Mode Lock & Click-Through:** Jam utama memakai `FLAG_NOT_TOUCHABLE` agar 100% tembus sentuhan, sementara satu tombol **Unlock** (gembok terbuka, `UnlockOverlayButton`) berjalan di floating window tersendiri yang tetap menerima klik di sudut kanan atas overlay.
3. **Sinkronisasi Penuh:** Status Hide/Show dan Lock/Unlock tersinkron otomatis antara overlay, notifikasi persisten, Quick Settings Tile, dan layar utama aplikasi.
