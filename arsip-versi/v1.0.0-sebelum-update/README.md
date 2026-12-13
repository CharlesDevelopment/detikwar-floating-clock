# Arsip Versi v1.0.0 (Sebelum Update)

Folder ini menyimpan arsip dokumentasi untuk rilis awal **DetikWar v1.0.0** (sebelum pembaruan 6 fitur).

## Status Berkas Binary
Binary `app-debug.apk` versi `v1.0.0` (`5.824.847` byte dari kompilasi awal pada 2026-12-11) tertimpa oleh kompilasi Gradle `v1.1.0` di `app/build/outputs/apk/debug/app-debug.apk` sebelum permintaan pemindahan dan pengarsipan diberikan. Tidak ada salinan `.apk` lama yang tersisa di disk.

## Ringkasan Kondisi Sebelum Update
- Lebar minimum overlay `232dp` dengan 3 preset ukuran (`Kecil`, `Sedang`, `Besar`), belum mendukung penarikan sudut (drag-resize) atau lebar kustom per `dp`.
- Belum memiliki efek kedap-kedip merah menjelang detik target.
- Rentang opasitas terbatas di `92% - 100%`.
- Sinkronisasi NTP memakai 5 sampel UDP dengan pemilihan 1 sampel RTT minimum dan interval resync 45 detik (tanpa agregasi median cluster dan dispersi).
- Titik marker progress bar bersifat tetap (`2.5`, `2.0`, `1.5`, `1.0`, `0.5`).
- Kunci posisi (`isPositionLocked`) hanya mengabaikan listener geser tanpa memasang `FLAG_NOT_TOUCHABLE` pada `WindowManager`, sehingga ketukan di atas area overlay belum tembus penuh dan belum memiliki Quick Settings Tile maupun tombol toggle di notifikasi.
