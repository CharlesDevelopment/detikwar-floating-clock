# Panduan Rilis & Update APK (DetikWar)

## 1. Mengatur Repositori GitHub Releases
Ubah konstanta pada file:
`app/src/main/java/com/detikwar/floatingclock/update/UpdateConfig.kt`

```kotlin
object UpdateConfig {
    const val GITHUB_OWNER = "CharlesDevelopment"
    const val GITHUB_REPO = "detikwar-floating-clock"
}
```

Aplikasi akan memanggil endpoint:
`https://api.github.com/repos/{GITHUB_OWNER}/{GITHUB_REPO}/releases/latest`

## 2. Menaikkan Versi Sebelum Build Rilis Baru
Edit `app/build.gradle.kts` di bagian `defaultConfig`:

```kotlin
versionCode = 5 // Naikkan bilangan bulat setiap rilis baru
versionName = "1.5.0" // Format SemVer tanpa awalan 'v'
```

Saat membuat Release di GitHub:
- Gunakan `tag_name` semantik yang cocok, misalnya `v1.5.0` atau `1.5.0`.
- Tulis ringkasan changelog di deskripsi release (`body`).
- Lampirkan file `.apk` hasil build ke bagian **Assets** pada release tersebut.

## 3. Konsistensi Signing Keystore & GitHub Actions Secrets
Konfigurasi `app/build.gradle.kts` membaca `signing/keystore.properties` (lokal) atau environment variable CI untuk menandatangani build `debug` maupun `release` dengan sertifikat yang sama (`signing/detikwar-signing.jks`).

- **Jangan ganti atau hapus `signing/detikwar-signing.jks`** setelah APK dibagikan ke perangkat, karena perubahan tanda tangan membuat Android menolak update dengan pesan *"Aplikasi tidak terpasang"*.
- **GitHub Secrets untuk Workflow Release (`.github/workflows/release-apk.yml`):**
  1. Konversi keystore lokal ke Base64 di PowerShell:
     `[Convert]::ToBase64String([IO.File]::ReadAllBytes("signing\detikwar-signing.jks")) | Set-Clipboard`
  2. Tambahkan 4 Repository Secrets di GitHub (**Settings > Secrets and variables > Actions**):
     - `ANDROID_KEYSTORE_BASE64`: isi Base64 dari `detikwar-signing.jks`
     - `ANDROID_STORE_PASSWORD`: password store dari `signing/keystore.properties`
     - `ANDROID_KEY_ALIAS`: alias key dari `signing/keystore.properties` (`detikwar`)
     - `ANDROID_KEY_PASSWORD`: password key dari `signing/keystore.properties`
- **Cara merilis via GitHub Actions:** Naikkan `versionCode`/`versionName`, commit ke `main`, lalu buat dan push tag:
  `git tag v1.5.0 && git push origin main --tags`
  Workflow otomatis akan menjalankan tes, build `DetikWar-v1.5.0-release.apk` bersertifikat konsisten, dan menerbitkannya ke halaman **GitHub Releases**.
