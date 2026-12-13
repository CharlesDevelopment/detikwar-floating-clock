package com.detikwar.floatingclock.update

/**
 * Konfigurasi sumber rilis APK melalui GitHub Releases API.
 *
 * Panduan rilis versi baru:
 * 1. Ubah [GITHUB_OWNER] dan [GITHUB_REPO] ke pemilik dan nama repositori GitHub Anda.
 * 2. Naikkan `versionCode` dan `versionName` di `app/build.gradle.kts` (misal 5 dan "1.5.0").
 * 3. Build APK dengan keystore tetap proyek (`signing/detikwar-signing.jks`).
 * 4. Buat GitHub Release baru dengan tag semantik (misal `v1.5.0`) dan unggah file `.apk` ke Assets.
 */
object UpdateConfig {
    const val GITHUB_OWNER = "CharlesDevelopment"
    const val GITHUB_REPO = "detikwar-floating-clock"

    fun isConfigured(
        owner: String = GITHUB_OWNER,
        repo: String = GITHUB_REPO
    ): Boolean {
        return owner.isNotBlank() &&
            owner != "YOUR_GITHUB_OWNER" &&
            repo.isNotBlank()
    }

    fun latestReleaseApiUrl(
        owner: String = GITHUB_OWNER,
        repo: String = GITHUB_REPO
    ): String {
        return "https://api.github.com/repos/${owner.trim()}/${repo.trim()}/releases/latest"
    }
}
