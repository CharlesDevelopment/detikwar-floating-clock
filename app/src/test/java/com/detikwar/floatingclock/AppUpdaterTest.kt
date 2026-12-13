package com.detikwar.floatingclock

import com.detikwar.floatingclock.update.GitHubReleaseClient
import com.detikwar.floatingclock.update.ReleaseCheckResult
import com.detikwar.floatingclock.update.ReleaseJsonParseResult
import com.detikwar.floatingclock.update.SemVerComparator
import com.detikwar.floatingclock.update.UpdateConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun semVerComparesNumericPartsAndStripsLeadingV() {
        assertTrue(SemVerComparator.isNewerVersion("v1.2.0", "1.1.0"))
        assertTrue(SemVerComparator.isNewerVersion("v1.10.0", "1.2.0"))
        assertTrue(SemVerComparator.isNewerVersion("V2.0.0", "v1.9.9"))
        assertTrue(SemVerComparator.isNewerVersion("1.4.0", "1.4.0-beta.1"))

        assertFalse(SemVerComparator.isNewerVersion("v1.4.0", "1.4.0"))
        assertFalse(SemVerComparator.isNewerVersion("v1.4", "1.4.0"))
        assertFalse(SemVerComparator.isNewerVersion("v1.3.9", "1.4.0"))
        assertFalse(SemVerComparator.isNewerVersion("invalid-tag", "1.4.0"))
    }

    @Test
    fun buildsExpectedGitHubApiUrl() {
        assertEquals(
            "https://api.github.com/repos/octocat/detikwar-floating-clock/releases/latest",
            UpdateConfig.latestReleaseApiUrl("octocat", "detikwar-floating-clock")
        )
        assertFalse(UpdateConfig.isConfigured("YOUR_GITHUB_OWNER", "detikwar-floating-clock"))
        assertTrue(UpdateConfig.isConfigured("octocat", "detikwar-floating-clock"))
        assertTrue(UpdateConfig.isConfigured())
        assertEquals("CharlesDevelopment", UpdateConfig.GITHUB_OWNER)
    }

    @Test
    fun prefersReleaseApkOverDebugApkWhenBothPresent() {
        val json = """
            {
              "tag_name": "v1.5.0",
              "body": "Release notes",
              "assets": [
                {
                  "name": "DetikWar-v1.5.0-debug.apk",
                  "size": 6000000,
                  "browser_download_url": "https://github.com/CharlesDevelopment/detikwar-floating-clock/releases/download/v1.5.0/DetikWar-v1.5.0-debug.apk"
                },
                {
                  "name": "DetikWar-v1.5.0-release.apk",
                  "size": 4850000,
                  "browser_download_url": "https://github.com/CharlesDevelopment/detikwar-floating-clock/releases/download/v1.5.0/DetikWar-v1.5.0-release.apk"
                }
              ]
            }
        """.trimIndent()

        val parsed = GitHubReleaseClient.parseReleaseJson(json) as ReleaseJsonParseResult.Success
        assertEquals("DetikWar-v1.5.0-release.apk", parsed.release.apkFileName)
    }

    @Test
    fun parsesGitHubReleaseJsonAndDetectsNewerVersion() {
        val json = """
            {
              "tag_name": "v1.5.0",
              "name": "DetikWar v1.5.0",
              "body": "- Perbaikan sinkronisasi NTP\n- Tombol lock overlay",
              "assets": [
                {
                  "name": "checksums.txt",
                  "size": 128,
                  "browser_download_url": "https://github.com/user/repo/releases/download/v1.5.0/checksums.txt"
                },
                {
                  "name": "DetikWar-v1.5.0.apk",
                  "size": 6888008,
                  "browser_download_url": "https://github.com/user/repo/releases/download/v1.5.0/DetikWar-v1.5.0.apk"
                }
              ]
            }
        """.trimIndent()

        val parsed = GitHubReleaseClient.parseReleaseJson(json) as ReleaseJsonParseResult.Success
        assertEquals("v1.5.0", parsed.release.tagName)
        assertEquals("DetikWar v1.5.0", parsed.release.releaseTitle)
        assertEquals("DetikWar-v1.5.0.apk", parsed.release.apkFileName)
        assertEquals(6888008L, parsed.release.apkSizeBytes)
        assertTrue(parsed.release.apkDownloadUrl.endsWith(".apk"))

        val newerEval = GitHubReleaseClient.evaluateReleaseJson(json, "1.4.0")
        assertTrue(newerEval is ReleaseCheckResult.Available)

        val sameEval = GitHubReleaseClient.evaluateReleaseJson(json, "1.5.0")
        assertTrue(sameEval is ReleaseCheckResult.UpToDate)
    }

    @Test
    fun rejectsReleaseWithoutApkAsset() {
        val json = """
            {
              "tag_name": "v1.5.0",
              "body": "Source only",
              "assets": [
                {
                  "name": "source.zip",
                  "size": 1000,
                  "browser_download_url": "https://github.com/user/repo/releases/download/v1.5.0/source.zip"
                }
              ]
            }
        """.trimIndent()

        val eval = GitHubReleaseClient.evaluateReleaseJson(json, "1.4.0")
        assertTrue(eval is ReleaseCheckResult.Error)
    }
}
