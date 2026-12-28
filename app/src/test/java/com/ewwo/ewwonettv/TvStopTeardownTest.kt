package com.ewwo.ewwonettv

import com.ewwo.ewwonettv.service.EwwoVpnService
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TvStopTeardownTest {

    @Test
    fun ipv6TrapEnabledOnlyWhenGlobalIpv6Exists() {
        assertFalse(EwwoVpnService.shouldEnableIpv6Trap(hasGlobalIpv6 = false))
        assertTrue(EwwoVpnService.shouldEnableIpv6Trap(hasGlobalIpv6 = true))
    }

    @Test
    fun vpnServiceUsesCleanSynchronousStopAndNoStartSticky() {
        val svcCode = File("src/main/java/com/ewwo/ewwonettv/service/EwwoVpnService.kt")
            .readLines()
            .filterNot { it.trimStart().startsWith("//") }
            .joinToString("\n")
        assertFalse(svcCode.contains("START_STICKY"))
        assertTrue(svcCode.contains("START_NOT_STICKY"))
        assertTrue(svcCode.contains("CoreBridge.stopVpnBlocking("))
        assertTrue(svcCode.contains("shouldEnableIpv6Trap("))
        assertFalse(svcCode.contains("CoreBridge.stopVpnAsync()"))
        assertTrue(svcCode.contains("\"ag.tv.a24h\""))
        assertFalse(svcCode.contains("\"org.smarttube.stable\""))
        assertFalse(svcCode.contains("\"com.google.android.youtube.tv\""))

        val bridge = File("src/main/java/com/ewwo/ewwonettv/core/CoreBridge.kt").readText()
        assertTrue(bridge.contains("fun stopVpnBlocking("))
        assertTrue(bridge.contains("TimeUnit.MILLISECONDS"))
    }
}
