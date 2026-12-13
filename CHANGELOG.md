# Changelog DetikWar (Floating Clock Flash Sale)

Catatan riwayat perubahan fitur aplikasi Android **DetikWar**.

## [v1.4.0] - 2026-12-13 (Auto-Update APK In-App via GitHub Releases API)

Arsip APK:
- `arsip-versi/v1.4.0-auto-update/DetikWar-v1.4.0-debug.apk`
- `arsip-versi/v1.4.0-auto-update/DetikWar-v1.4.0-release.apk`

### Perubahan Utama
1. **Cek Pembaruan via GitHub Releases API (`update/` package)**
   - Menambahkan `UpdateConfig.kt` berisi konstanta terpusat `GITHUB_OWNER` dan `GITHUB_REPO` untuk memanggil `https://api.github.com/repos/{GITHUB_OWNER}/{GITHUB_REPO}/releases/latest`.
   - Menambahkan `SemVerComparator.kt` untuk membandingkan versi semantik (menghapus awalan `v`/`V`, membandingkan segmen numerik dan label pra-rilis) serta `GitHubReleaseClient.kt` untuk parsing `tag_name`, `body`, dan asset `.apk`.
   - Menjalankan pengecekan latar belakang otomatis maksimal 1 kali per sesi aplikasi saat dibuka, serta menambahkan kartu **Pembaruan Aplikasi** berisi versi terpasang dan tombol manual **Cek Pembaruan** di `MainActivity`.
2. **Unduhan APK Real-Time, Izin Instalasi & Pembersihan Cache**
   - Menambahkan dialog `dialog_app_update.xml` dengan daftar perubahan scrollable, progress bar persentase & ukuran unduhan real-time, serta tombol **Unduh & Pasang**, **Nanti**, **Batal**, dan **Coba Lagi** (`minHeight="48dp"`, kontras tombol primer `#FFFFFF` di `#C62828` `5.62:1` dan sekunder `#FFFFFF` di `#333A46` `11.45:1`).
   - Menambahkan `ApkDownloader.kt`, `file_paths.xml`, serta deklarasi `REQUEST_INSTALL_PACKAGES` dan `FileProvider` di `AndroidManifest.xml` untuk memasang APK langsung dari `cacheDir/updates/`, lengkap dengan alur izin `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` dan pembersihan otomatis file APK lama di cache saat startup setelah pembaruan selesai.
3. **Konsistensi Keystore Signing & Panduan Rilis**
   - Membuat keystore tetap `signing/detikwar-signing.jks` dan konfigurasi `signing/keystore.properties` di `app/build.gradle.kts` (`versionCode = 4`, `versionName = "1.4.0"`) untuk build `debug` dan `release` agar pembaruan APK dikenali sebagai tanda tangan yang sama.
   - Menambahkan panduan konfigurasi repo dan kenaikan versi rilis di `RELEASE_GUIDE.md`.

### Verifikasi Build v1.4.0
- Unit Test (`testDebugUnitTest`): 15/15 lulus (`AppUpdaterTest`: 5, `ClockTimelineMathTest`: 6, `NtpPacketCodecTest`: 4).
- APK Debug (`assembleDebug`): `6.048.177` byte (SHA-256: `313D08A2F21339879ADEB6C8587124C1359FFD5F44245243311FB777DEEAEDD4`).
- APK Release (`assembleRelease`): `4.856.725` byte (SHA-256: `75C2BCAF1D758583C178A079E6F9B17B6CE08D10185A742C99FEF7BE73EB0377`).
- Verifikasi Sertifikat (`apksigner verify --print-certs`): SHA-256 sertifikat identik antara Debug dan Release (`e9559a23510c2e5ca4de5849870c8d363ee7dbec2f5e53a51935f50506e5c241`).
- Android Lint (`lintDebug` & `lintVitalRelease`): 0 error, seluruh pemeriksaan aksesibilitas bersih.

---

## [v1.3.0] - 2026-12-13 (Update Kontrol Overlay: Tombol Hide, Lock & Floating Unlock)

Arsip APK: `arsip-versi/v1.3.0-kontrol-overlay/DetikWar-v1.3.0-debug.apk`

### Perubahan Utama
1. **Kontrol Lengkap Overlay saat Mode Normal**
   - Menambahkan tombol **Hide** (`ic_eye_off.xml`, label aksesibilitas `"Sembunyikan overlay"`) dan tombol **Lock** (`ic_lock_closed.xml`, `"Kunci dan aktifkan click-through"`) langsung di baris atas overlay bersama tombol **Close X** dan handle resize.
   - Seluruh tombol ikon memiliki umpan balik tekan/fokus yang kontras (`bg_overlay_icon_btn.xml`) dengan rasio kontras ikon `#E2E8F0` `11.20:1` (`6.44:1` pada latar terburuk 75% di atas putih).
2. **Mode Lock & Click-Through dengan Floating Window Unlock Terpisah**
   - Saat terkunci, tombol **Hide**, **Lock**, **Close X**, serta handle resize disembunyikan, dan jendela jam utama memakai `WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE` sehingga seluruh sentuhan pada jam, milidetik, dan progress bar menembus ke aplikasi di belakangnya.
   - Tombol **Unlock** berikon gembok terbuka (`ic_lock_open.xml`, `#FBBF24` pada `#1F232A` `9.44:1`, label `"Buka kunci overlay"`) dipasang sebagai floating window kecil tersendiri (`UnlockOverlayButton`) tanpa `FLAG_NOT_TOUCHABLE` di sudut kanan atas overlay sehingga tetap dapat disentuh untuk membuka kunci seketika.
3. **Sinkronisasi Penuh Across UI**
   - Status Lock/Unlock dan Hide/Show tersinkron real-time antara tombol overlay, tombol notifikasi, Android Quick Settings Tile (`ClickThroughTileService`), dan `MainActivity`.

### Verifikasi Build v1.3.0
- Unit Test (`testDebugUnitTest`): 10/10 lulus (`ClockTimelineMathTest`: 6, `NtpPacketCodecTest`: 4).
- APK Debug (`assembleDebug`): `6.888.008` byte (SHA-256: `44EC2AF4E6B5A5E63E7F1B865D574E7CA55C4A72A3C2A43DF0CCBEA550A8C86E`).
- Android Lint (`lintDebug`): 0 error, seluruh temuan aksesibilitas (`ClickableViewAccessibility`, `ContentDescription`, `LabelFor`, `Autofill`) bersih.

---

## [v1.2.0] - 2026-12-12 (Revisi UI/UX: Highlight Reminder, Resize 2D, Close X, Hide/Show)

Arsip APK: `arsip-versi/v1.2.0-revisi-ui-ux/DetikWar-v1.2.0-debug.apk`

### Perubahan Utama
1. **Highlight Reminder Halus & Modern**
   - Mengganti kedip 5Hz kaku menjadi pendaran breathing glow multi-cincin (`OverlayClockView.onDraw`) dipadukan dengan pergeseran tint latar hangat (`#14171D` menuju `#20161A`) via `HighlightReminderMath`.
   - Fase berlanjut mulus (tanpa lompatan visual) dari ritme tenang `1,15 Hz` saat awal jendela target menjadi `2,55 Hz` yang tegas pada 1,5 detik terakhir, dengan opsi toggle On/Off tetap tersedia.
2. **Resize Langsung 2D Proporsional di Overlay**
   - Mendukung penarikan handle sudut kanan bawah ke arah horizontal, vertikal, maupun diagonal serta gestur **pinch-to-zoom** (`ScaleGestureDetector`) saat tidak terkunci (`148dp` hingga `340dp`).
   - Seluruh dimensi (lebar, tinggi, sudut kartu, ukuran font jam/milidetik/ping/label dalam `dip`, tinggi progress bar, tombol `X`, dan grip) berskala proporsional 2D secara serentak dan tersimpan otomatis.
3. **Tombol Close (X) & Pembaruan UI Notifikasi**
   - Menambahkan tombol `X` ringkas (`CloseButtonView` + `TouchDelegate`) di sudut kanan atas overlay (tampil otomatis saat tidak terkunci).
   - Memperbarui notifikasi persisten dengan `BigTextStyle` informatif serta 3 tombol aksi langsung: **Hide / Show** (sembunyikan sementara tanpa memutus sinkronisasi NTP), **Lock / Unlock** (Click-Through), dan **Close** (hentikan layanan overlay).

### Verifikasi Build v1.2.0
- Unit Test (`testDebugUnitTest`): 10/10 lulus (`ClockTimelineMathTest`: 6, `NtpPacketCodecTest`: 4).
- APK Debug (`assembleDebug`): `5.864.953` byte (SHA-256: `41A10CD73348BE2FFB0445729E90326DEEDD16DCA835C1D34086B94892F5D9ED`).
- Android Lint (`lintDebug`): 0 error.

---

## [v1.1.0] - 2026-12-12 (Sesudah Update 6 Fitur)

Arsip APK: `arsip-versi/v1.1.0-sesudah-update/DetikWar-v1.1.0-debug.apk`

### Perubahan Utama
1. **Ukuran Overlay Fleksibel (Resizable & Kompak)**
   - Lebar bawaan overlay diringkas menjadi `212dp` (rentang `160dp` hingga `320dp`), tidak lagi memanjang penuh.
   - Menambahkan pegangan tarik sudut kanan bawah (`ResizeGripView`, area sentuh `28dp`) dan slider lebar pada layar pengaturan.
   - Seluruh tipografi (`HH:MM:SS.d`, ping, label target) serta `CountdownTimelineView` menyesuaikan skala secara proporsional.
2. **Efek Kedap-Kedip Merah dengan Toggle On/Off**
   - Menambahkan efek kedap-kedip 5Hz pada border luar dan halo tepi (`OverlayClockView.updateCriticalBlinkEffect`) saat sisa waktu memasuki `<= 1,5` detik sebelum target.
   - Angka jam dan milidetik tetap tajam di atas latar gelap.
   - Dapat dinyalakan atau dimatikan melalui `switchBlinkAlert`.
3. **Opasitas Overlay `75% - 100%`**
   - Batas minimal transparansi diturunkan ke `75%` (rentang `75% - 100%`, default `90%`) dengan palet kontras terkalibrasi (`#14171D`, `#FFFFFF`, `#FF7A76`, `#E2E8F0`, `#CBD5E1`, `#A5B1C2`).
4. **Peningkatan Akurasi Sinkronisasi NTP**
   - Mengambil 1 probe pemanasan plus 7 probe beruntun (`NtpSyncClient`), menyaring outlier RTT tinggi (`rttMs <= minRtt * 2.5 + 15.0`), dan mengambil median offset dari hingga 3 sampel RTT terendah melalui `NtpSampleAggregator`.
   - Menghitung dispersi (`±ms`), menjangkarkan waktu ke monotonic `SystemClock.elapsedRealtimeNanos()`, serta menjalankan auto-resync tiap 30 detik dan tombol resync manual.
5. **Kustomisasi Marker Progress Bar**
   - Menambahkan `ClockTimelineMath.parseCustomMarkers` untuk membaca daftar detik dipisahkan koma (misalnya `0.4`, `2.5, 2.0, 1.5, 1.0, 0.4`, atau `2, 1, 0.3`).
   - Marker diurutkan otomatis dari detik terbesar (kiri) ke terkecil (kanan menuju `0.0`) dan jendela timeline (`>= 3.0` detik) menyesuaikan otomatis bila ada marker lebih panjang.
6. **Mode Click-Through (Tembus Sentuhan)**
   - Mengaktifkan `WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE` agar seluruh ketukan langsung menembus ke aplikasi di belakang overlay.
   - Menambahkan tombol toggle di notifikasi foreground (`Matikan Click-Through` / `Aktifkan Click-Through`), Android Quick Settings Tile (`ClickThroughTileService`), serta switch di aplikasi utama.
   - Seluruh preferensi tersimpan persisten di `SharedPreferences` (`SettingsRepository`).

### Verifikasi Build v1.1.0
- Unit Test (`testDebugUnitTest`): 9/9 lulus (`ClockTimelineMathTest`: 5, `NtpPacketCodecTest`: 4).
- APK Debug (`assembleDebug`): `6.845.424` byte.
- Android Lint (`lintDebug`): 0 error.

---

## [v1.0.0] - 2026-12-11 (Rilis Awal, Sebelum Update)

Arsip catatan: `arsip-versi/v1.0.0-sebelum-update/README.md`

### Fitur Awal
- Jendela overlay Always-on-Top frameless sudut membulat `14dp` berlatar `#1F232A`, dapat digeser ke seluruh layar.
- Format jam `HH:MM:SS.d` (putih besar dengan 1 digit milidetik berwarna merah `#FF5C58`), loop 60fps via `Choreographer`.
- Indikator ping NTP di sudut kiri atas, sinkronisasi 5 sampel UDP dengan pemilihan RTT minimum dan jangkar `elapsedRealtimeNanos()`.
- Garis progres horizontal 3 detik menuju `:00` atau target waktu khusus dengan 5 titik tetap (`2.5`, `2.0`, `1.5`, `1.0`, `0.5`).
- Pengaturan opasitas `92% - 100%`, 3 pilihan ukuran (`Kecil`, `Sedang`, `Besar`), kompensasi refleks, serta kunci posisi drag (`isPositionLocked` tanpa `FLAG_NOT_TOUCHABLE`).

### Catatan Arsip Binary v1.0.0
- Binary `.apk` build awal (`5.824.847` byte) sebelumnya berada di jalur output Gradle yang sama dan tertimpa ketika proyek dikompilasi ulang ke `v1.1.0` sebelum folder proyek dipindahkan.
