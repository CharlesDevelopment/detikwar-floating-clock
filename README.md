# DetikWar (Floating Clock Flash Sale)

Aplikasi jam mengambang (*Always-on-Top Floating Overlay*) Android dengan sinkronisasi waktu NTP presisi tinggi, indikator latensi, animasi progres hitung mundur detik 00 / target flash sale, mode Click-Through, serta pembaruan APK otomatis melalui GitHub Releases.

## Fitur Utama
- **Sinkronisasi NTP Presisi Tinggi:** Pengambilan sampel NTP bertahap dengan penyaringan *round-trip latency* (RTT) terendah/median dan kompensasi *monotonic clock* lokal (`SystemClock.elapsedRealtime()`) beserta indikator ping (`ms`).
- **Jendela Overlay Fleksibel & Responsif 60fps:** Jam `HH:MM:SS.d` berangka putih kontras dengan milidetik merah, dapat digeser bebas, diatur ulang ukurannya secara 2D langsung dari sudut kanan bawah atau gestur *pinch-to-zoom*, serta pengaturan opasitas 75%-100%.
- **Timeline Progres & Highlight Reminder:** Garis progres hitung mundur dengan *marker* kustom (misalnya `2.5, 2.0, 1.5, 1.0, 0.5` atau `0.4`) dan animasi *pulsing border/tint glow* yang bisa dinyalakan atau dimatikan.
- **Kontrol Overlay & Click-Through Terpisah:** Tombol **Hide**, **Lock**, **Close (X)**, dan handle resize saat mode normal; saat **Lock & Click-Through** aktif, overlay jam utama memakai `FLAG_NOT_TOUCHABLE` agar tembus sentuhan sementara satu tombol **Unlock** terpisah tetap bisa diklik, tersinkron dengan notifikasi persisten dan Android Quick Settings Tile.
- **Auto-Update APK In-App (`v1.4.0`):** Pengecekan versi otomatis 1 kali per sesi maupun manual lewat GitHub Releases API (`CharlesDevelopment/detikwar-floating-clock`), pembanding SemVer, unduhan berprogres real-time, instalasi via `FileProvider`, dan pembersihan APK cache lama setelah pembaruan terpasang.

## Struktur Proyek
- `app/` : Kode sumber Kotlin, layout XML, resource, dan unit test (`ClockTimelineMathTest`, `NtpPacketCodecTest`, `AppUpdaterTest`).
- `arsip-versi/` : Catatan arsip riwayat perubahan per versi (`CHANGELOG.md` dan `README.md` masing-masing versi; file APK diunggah di halaman **Releases**).
- `RELEASE_GUIDE.md` : Panduan konfigurasi GitHub Releases, GitHub Secrets keystore, dan kenaikan `versionCode`/`versionName`.

## Build Lokal
Prasyarat: JDK 17+ dan Android SDK (`compileSdk 36`, `minSdk 26`).

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug
```

Untuk build APK yang konsisten antar pembaruan in-app, siapkan file keystore pada `signing/detikwar-signing.jks` dan `signing/keystore.properties` (lihat [RELEASE_GUIDE.md](RELEASE_GUIDE.md)).
