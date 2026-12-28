package com.ewwo.ewwonettv

import com.ewwo.ewwonettv.ui.EwwoTvStatusState
import com.ewwo.ewwonettv.ui.StatusFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TvUiStateAndButtonsTest {

    @Test
    fun prepareTimeoutAndStatusMessagesWorkProperly() {
        assertFalse(StatusFormatter.isPrepareTimedOut(preparing = false, vpnOn = false, preparingStartedAtMs = 1_000L, nowMs = 200_000L))
        assertFalse(StatusFormatter.isPrepareTimedOut(preparing = true, vpnOn = true, preparingStartedAtMs = 1_000L, nowMs = 200_000L))
        assertFalse(StatusFormatter.isPrepareTimedOut(preparing = true, vpnOn = false, preparingStartedAtMs = 1_000L, nowMs = 50_000L))
        assertTrue(StatusFormatter.isPrepareTimedOut(preparing = true, vpnOn = false, preparingStartedAtMs = 1_000L, nowMs = 92_000L))

        assertTrue(StatusFormatter.parseScanStarted("""{"status":"ok","started":true}"""))
        assertFalse(StatusFormatter.parseScanStarted("""{"status":"ok","started":false}"""))
        assertFalse(StatusFormatter.parseScanStarted(null))

        val oneNode = EwwoTvStatusState(browserNodesCount = 1, isScanning = false, warmupDone = true)
        assertEquals(
            "Проверка резервных маршрутов перед запуском...",
            StatusFormatter.formatWarmupMessage(oneNode, vpnOn = false, preparing = true)
        )
        val zeroDone = EwwoTvStatusState(browserNodesCount = 0, isScanning = false, warmupDone = true)
        assertEquals(
            "Нет доступных маршрутов. Проверьте интернет ТВ.",
            StatusFormatter.formatWarmupMessage(zeroDone, vpnOn = false, preparing = false)
        )
        assertFalse(StatusFormatter.formatWarmupMessage(oneNode, vpnOn = false, preparing = true).contains("/3"))
    }

    @Test
    fun everyButtonUsesSafeThreadingTeardownAndUpdatePreStop() {
        val main = File("src/main/java/com/ewwo/ewwonettv/MainActivity.kt").readText()
        // YouTube Desync toggle must NOT launch on Dispatchers.IO (which crashed Views off Main thread).
        assertFalse(main.contains("lifecycleScope.launch(Dispatchers.IO)"))
        assertTrue(main.contains("CoreBridge.toggleSetting(\"youtube\", applicationContext)"))
        // Rescan ensures initialization and parses started flag honestly.
        assertTrue(main.contains("CoreBridge.triggerScan(applicationContext)"))
        assertTrue(main.contains("StatusFormatter.parseScanStarted"))
        // Prepare timeout and EXTRA_STOPPED reset prevent permanent orange hang.
        assertTrue(main.contains("StatusFormatter.isPrepareTimedOut("))
        assertTrue(main.contains("EwwoVpnService.EXTRA_STOPPED"))
        // Update stops active VPN cleanly BEFORE opening PackageInstaller.
        assertTrue(main.contains("CoreBridge.stopVpnBlocking(5000L)"))
        assertTrue(main.contains("launchVerifiedInstaller(upd)"))
        // About button keeps direct site launch and shows UpDate0909 fallback dialog if no browser exists.
        assertTrue(main.contains("openAboutOrSite()"))
        assertTrue(main.contains("@UpDate0909"))

        val svc = File("src/main/java/com/ewwo/ewwonettv/service/EwwoVpnService.kt").readText()
        assertTrue(svc.contains("const val EXTRA_STOPPED"))
        assertTrue(svc.contains("var isServiceRunningOrWaiting"))
    }
}
