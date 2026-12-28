package com.ewwo.ewwonettv

import com.ewwo.ewwonettv.ui.EwwoTvStatusState
import com.ewwo.ewwonettv.ui.StatusFormatter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvReadinessGateTest {

    @Test
    fun vpnGateDoesNotDeadlockOnReadyBrowserWhenVpnIsStopped() {
        // Exact real TV v2.10.267 deadlock reproduction:
        // Go core reports browser_nodes_count=19 and ready_browser=false because MasterEnabled=false!
        val tvSnapshot = EwwoTvStatusState(browserNodesCount = 19, readyBrowser = false, isScanning = true)
        assertTrue(StatusFormatter.canStartVpn(tvSnapshot))

        assertFalse(StatusFormatter.canStartVpn(null))
        assertFalse(StatusFormatter.canStartVpn(EwwoTvStatusState(browserNodesCount = 0, readyBrowser = false)))
        assertFalse(StatusFormatter.canStartVpn(EwwoTvStatusState(browserNodesCount = 1, readyBrowser = false)))
        assertFalse(StatusFormatter.canStartVpn(EwwoTvStatusState(browserNodesCount = 2, readyBrowser = false)))
        assertTrue(StatusFormatter.canStartVpn(EwwoTvStatusState(browserNodesCount = 3, readyBrowser = false)))
    }

    @Test
    fun autoRescanAndDeadTunnelWatchdogBehaveSafely() {
        val oneNodeIdle = EwwoTvStatusState(browserNodesCount = 1, readyBrowser = false, isScanning = false)
        assertFalse(StatusFormatter.shouldAutoRescan(oneNodeIdle, nowMs = 20_000L, lastScanTriggerMs = 10_000L))
        assertTrue(StatusFormatter.shouldAutoRescan(oneNodeIdle, nowMs = 40_000L, lastScanTriggerMs = 10_000L))

        val scanning = oneNodeIdle.copy(isScanning = true)
        assertFalse(StatusFormatter.shouldAutoRescan(scanning, nowMs = 90_000L, lastScanTriggerMs = 0L))

        // 19 nodes while stopped (readyBrowser=false) must NOT trigger endless rescans!
        val readyStopped = EwwoTvStatusState(browserNodesCount = 19, readyBrowser = false, isScanning = false)
        assertFalse(StatusFormatter.shouldAutoRescan(readyStopped, nowMs = 90_000L, lastScanTriggerMs = 0L))

        val zeroIdle = EwwoTvStatusState(browserNodesCount = 0, readyBrowser = false, isScanning = false)
        assertFalse(StatusFormatter.shouldReleaseDeadTunnel(vpnOn = false, st = zeroIdle, consecutiveZeroTicks = 5))
        assertFalse(StatusFormatter.shouldReleaseDeadTunnel(vpnOn = true, st = zeroIdle, consecutiveZeroTicks = 1))
        assertTrue(StatusFormatter.shouldReleaseDeadTunnel(vpnOn = true, st = zeroIdle, consecutiveZeroTicks = 2))
        assertFalse(StatusFormatter.shouldReleaseDeadTunnel(vpnOn = true, st = zeroIdle.copy(isScanning = true), consecutiveZeroTicks = 5))
    }
}
