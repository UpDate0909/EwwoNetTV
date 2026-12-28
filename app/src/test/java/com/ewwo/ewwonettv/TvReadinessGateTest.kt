package com.ewwo.ewwonettv

import com.ewwo.ewwonettv.ui.EwwoTvStatusState
import com.ewwo.ewwonettv.ui.PillTone
import com.ewwo.ewwonettv.ui.StatusFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvReadinessGateTest {

    @Test
    fun vpnGateStrictlyRequiresThreeVerifiedWorkingNodes() {
        assertFalse(StatusFormatter.canStartVpn(null))
        assertFalse(StatusFormatter.canStartVpn(EwwoTvStatusState(browserNodesCount = 0, readyBrowser = false)))
        assertFalse(StatusFormatter.canStartVpn(EwwoTvStatusState(browserNodesCount = 1, readyBrowser = true)))
        assertFalse(StatusFormatter.canStartVpn(EwwoTvStatusState(browserNodesCount = 2, readyBrowser = true)))
        assertFalse(StatusFormatter.canStartVpn(EwwoTvStatusState(browserNodesCount = 5, readyBrowser = false)))
        assertTrue(StatusFormatter.canStartVpn(EwwoTvStatusState(browserNodesCount = 3, readyBrowser = true)))
        assertTrue(StatusFormatter.canStartVpn(EwwoTvStatusState(browserNodesCount = 10, readyBrowser = true)))
    }

    @Test
    fun autoRescanAndDeadTunnelWatchdogBehaveSafely() {
        val oneNodeIdle = EwwoTvStatusState(browserNodesCount = 1, readyBrowser = true, isScanning = false)
        assertFalse(StatusFormatter.shouldAutoRescan(oneNodeIdle, nowMs = 20_000L, lastScanTriggerMs = 10_000L))
        assertTrue(StatusFormatter.shouldAutoRescan(oneNodeIdle, nowMs = 40_000L, lastScanTriggerMs = 10_000L))

        val scanning = oneNodeIdle.copy(isScanning = true)
        assertFalse(StatusFormatter.shouldAutoRescan(scanning, nowMs = 90_000L, lastScanTriggerMs = 0L))

        val healthy = EwwoTvStatusState(browserNodesCount = 3, readyBrowser = true, isScanning = false)
        assertFalse(StatusFormatter.shouldAutoRescan(healthy, nowMs = 90_000L, lastScanTriggerMs = 0L))
        assertEquals(PillTone.HEALTHY, StatusFormatter.classifyReadinessTone(healthy, true, true))
        assertEquals(PillTone.TRANSIENT, StatusFormatter.classifyReadinessTone(oneNodeIdle, true, true))

        val zeroIdle = EwwoTvStatusState(browserNodesCount = 0, readyBrowser = false, isScanning = false)
        assertFalse(StatusFormatter.shouldReleaseDeadTunnel(vpnOn = false, st = zeroIdle, consecutiveZeroTicks = 5))
        assertFalse(StatusFormatter.shouldReleaseDeadTunnel(vpnOn = true, st = zeroIdle, consecutiveZeroTicks = 1))
        assertTrue(StatusFormatter.shouldReleaseDeadTunnel(vpnOn = true, st = zeroIdle, consecutiveZeroTicks = 2))
        assertFalse(StatusFormatter.shouldReleaseDeadTunnel(vpnOn = true, st = zeroIdle.copy(isScanning = true), consecutiveZeroTicks = 5))
    }
}
