# Arsip Versi v1.4.0 (Auto-Update APK In-App via GitHub Releases API)

## Berkas Binary
- **File APK Debug:** `DetikWar-v1.4.0-debug.apk`
  - **Ukuran:** `6.048.177` byte
  - **SHA-256:** `313D08A2F21339879ADEB6C8587124C1359FFD5F44245243311FB777DEEAEDD4`
- **File APK Release:** `DetikWar-v1.4.0-release.apk`
  - **Ukuran:** `4.856.725` byte
  - **SHA-256:** `75C2BCAF1D758583C178A079E6F9B17B6CE08D10185A742C99FEF7BE73EB0377`
- **Signing Certificate (Identik Debug & Release):**
  - **DN:** `CN=DetikWar, OU=Android, O=DetikWar, L=Jakarta, ST=DKI Jakarta, C=ID`
  - **SHA-256 Digest:** `e9559a23510c2e5ca4de5849870c8d363ee7dbec2f5e53a51935f50506e5c241`

## Ringkasan Pembaruan dari v1.3.0
1. **Cek Versi Otomatis & Manual via GitHub Releases API:**
   - Konstanta `GITHUB_OWNER` dan `GITHUB_REPO` terpusat di `UpdateConfig.kt` untuk memanggil endpoint `/releases/latest`.
   - Pembandingan versi semantik akurat melalui `SemVerComparator` (menghapus awalan `v`/`V`, membandingkan segmen numerik seperti `1.10.0` vs `1.2.0`, dan menangani tag pra-rilis).
   - Cek otomatis berjalan maksimal 1 kali per sesi aplikasi saat dibuka, ditambah tombol manual **Cek Pembaruan** dan info versi terpasang di kartu **Pembaruan Aplikasi** pada Pengaturan.
2. **Unduhan In-App, Installer FileProvider & Pembersihan Cache:**
   - Dialog pembaruan (`dialog_app_update.xml`) menampilkan versi saat ini, versi terbaru, changelog scrollable, progres unduhan persentase beserta ukuran terunduh real-time, serta tombol **Unduh & Pasang**, **Nanti**, **Batal**, dan **Coba Lagi**.
   - Unduhan disimpan di `cacheDir/updates/` lalu dipasang melalui `FileProvider` (`Intent.ACTION_VIEW` dengan `application/vnd.android.package-archive` dan `FLAG_GRANT_READ_URI_PERMISSION`).
   - Deklarasi `REQUEST_INSTALL_PACKAGES` disertai alur otomatis menuju `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` bila izin pemasangan sumber tak dikenal belum aktif, serta penghapusan otomatis file APK lama di cache ketika aplikasi dibuka kembali sesudah update terpasang.
3. **Konsistensi Keystore Signing:**
   - Baik build `debug` maupun `release` ditandatangani dengan keystore tetap `signing/detikwar-signing.jks` agar update in-app tidak gagal karena perbedaan tanda tangan digital.
