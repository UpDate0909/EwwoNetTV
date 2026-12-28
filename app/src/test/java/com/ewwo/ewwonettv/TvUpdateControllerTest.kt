package com.ewwo.ewwonettv

import com.ewwo.ewwonettv.update.PendingTvUpdate
import com.ewwo.ewwonettv.update.TvUpdateController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TvUpdateControllerTest {

    @Test
    fun versionCompareAndAllowlistGuardAgainstPhoneApkAndUntrustedHosts() {
        assertTrue(TvUpdateController.compareVersions("2.10.268", "2.10.267") > 0)
        assertTrue(TvUpdateController.compareVersions("v2.10.267", "2.10.267") == 0)
        assertTrue(TvUpdateController.compareVersions("2.10.266", "2.10.267") < 0)

        assertTrue(TvUpdateController.isAllowedTvDownloadUrl("/downloads/EwwoNetTV_v2.10.268.apk"))
        assertTrue(TvUpdateController.isAllowedTvDownloadUrl("https://ewwonet.ewwo.workers.dev/downloads/EwwoNetTV_v2.10.268.apk"))
        assertTrue(TvUpdateController.isAllowedTvDownloadUrl("https://github.com/UpDate0909/EwwoNetTV/releases/download/v2.10.268/EwwoNetTV_v2.10.268.apk"))

        // Reject phone APK, http://, traversal, and untrusted hosts.
        assertFalse(TvUpdateController.isAllowedTvDownloadUrl("/downloads/EwwoNet_v2.10.268.apk"))
        assertFalse(TvUpdateController.isAllowedTvDownloadUrl("https://github.com/UpDate0909/EwwoNetAndroid/releases/download/v2.10.268/EwwoNet_v2.10.268.apk"))
        assertFalse(TvUpdateController.isAllowedTvDownloadUrl("http://ewwonet.ewwo.workers.dev/downloads/EwwoNetTV_v2.10.268.apk"))
        assertFalse(TvUpdateController.isAllowedTvDownloadUrl("https://evil.example/EwwoNetTV_v2.10.268.apk"))
        assertFalse(TvUpdateController.isAllowedTvDownloadUrl("/downloads/EwwoNetTV_../v2.10.268.apk"))
    }

    @Test
    fun parseLatestReadsOnlyAndroidTvAndIgnoresPhoneAndroid() {
        val phoneOnlyJson = """{"ok":true,"android":{"available":true,"version":"2.10.999","url":"/downloads/EwwoNet_v2.10.999.apk"}}"""
        assertNull(TvUpdateController.parseLatestTvRelease(phoneOnlyJson))

        val tvJson = """
            {
              "ok": true,
              "android": {"available": true, "version": "2.10.999", "url": "/downloads/EwwoNet_v2.10.999.apk"},
              "androidTv": {
                "available": true,
                "version": "2.10.268",
                "url": "/downloads/EwwoNetTV_v2.10.268.apk",
                "fileName": "EwwoNetTV_v2.10.268.apk",
                "sha256": "abc123",
                "sizeBytes": 18855937
              }
            }
        """.trimIndent()
        val rel = TvUpdateController.parseLatestTvRelease(tvJson)
        assertNotNull(rel)
        assertEquals("2.10.268", rel?.version)
        assertEquals("https://ewwonet.ewwo.workers.dev/downloads/EwwoNetTV_v2.10.268.apk", rel?.url)

        val ghJson = """
            {
              "tag_name": "v2.10.273",
              "body": "SHA-256: `0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef`",
              "assets": [
                {
                  "name": "EwwoNetTV_v2.10.273.apk",
                  "size": 18871754,
                  "browser_download_url": "https://github.com/UpDate0909/EwwoNetTV/releases/download/v2.10.273/EwwoNetTV_v2.10.273.apk"
                }
              ]
            }
        """.trimIndent()
        val ghRel = TvUpdateController.parseGitHubLatestTvRelease(ghJson)
        assertNotNull(ghRel)
        assertEquals("2.10.273", ghRel?.version)
        assertEquals("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", ghRel?.sha256)
    }

    @Test
    fun verifyApkAndPendingPersistenceWorkEndToEnd() {
        val dir = Files.createTempDirectory("ewwo_tv_upd_test").toFile()
        try {
            val apk = File(dir, "EwwoNetTV_v2.10.268.apk")
            val payload = ByteArray(2048) { 0x41 }
            payload[0] = 0x50; payload[1] = 0x4B; payload[2] = 0x03; payload[3] = 0x04
            apk.writeBytes(payload)
            val sha = TvUpdateController.computeSha256(apk)

            assertTrue(TvUpdateController.verifyApkFile(apk, payload.size.toLong(), sha))
            assertFalse(TvUpdateController.verifyApkFile(apk, payload.size.toLong() + 1, sha))
            assertFalse(TvUpdateController.verifyApkFile(apk, payload.size.toLong(), "0000"))

            val pending = PendingTvUpdate("2.10.268", apk.name, apk.absolutePath, sha, payload.size.toLong(), "test")
            TvUpdateController.savePendingUpdate(dir, pending)
            assertEquals("2.10.268", TvUpdateController.loadPendingUpdate(dir, "2.10.267")?.version)
            // Already up to date -> clears stale pending metadata
            assertNull(TvUpdateController.loadPendingUpdate(dir, "2.10.268"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
