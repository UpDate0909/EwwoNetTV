package com.ewwo.ewwonettv

import com.ewwo.ewwonettv.core.AssetBootstrap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files

class AssetBootstrapTest {

    @Test
    fun upgradePreservesExistingRuntimePoolsAndSeedsMissingFiles() {
        val dir = Files.createTempDirectory("ewwo_tv_seed_test").toFile()
        try {
            File(dir, ".seed_version").writeText("2.10.268")
            val existingPool = File(dir, "verified_overseas_pool.json").apply {
                writeText("""[{"id":"de1","host":"198.51.100.1","country_code":"DE"}]""")
            }
            val existingDns = File(dir, "working_dns_pool.json").apply {
                writeText("""["https://dns.example/dns-query"]""")
            }
            val existingSources = File(dir, "working_sources.json").apply {
                writeText("""["https://sources.example/sub.txt"]""")
            }
            val emptyCorrupt = File(dir, "knowledge_base.json").apply {
                writeText("")
            }

            val assets = mapOf(
                "verified_overseas_pool.json" to "[]",
                "working_dns_pool.json" to "[\"seed\"]",
                "working_sources.json" to "[\"seed\"]",
                "knowledge_base.json" to """{"seeded":true}""",
                "direct_apps.json" to """["com.example.tv"]"""
            )

            val written = AssetBootstrap.syncDataFiles(
                dataDir = dir,
                currentVer = "2.10.269",
                assetFiles = assets.keys.toList(),
                openAsset = { name -> ByteArrayInputStream(assets.getValue(name).toByteArray(Charsets.UTF_8)) }
            )

            assertEquals(2, written)
            assertTrue(existingPool.readText().contains("198.51.100.1"))
            assertTrue(existingDns.readText().contains("dns.example"))
            assertTrue(existingSources.readText().contains("sources.example"))
            assertEquals("""{"seeded":true}""", emptyCorrupt.readText())
            assertEquals("""["com.example.tv"]""", File(dir, "direct_apps.json").readText())
            assertEquals("2.10.269", File(dir, ".seed_version").readText().trim())
        } finally {
            dir.deleteRecursively()
        }
    }
}
