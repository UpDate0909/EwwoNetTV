package com.ewwo.ewwonettv.ui

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class EwwoTvStatusState(
    val version: String = "",
    val tunRunning: Boolean = false,
    val youtubeDesync: Boolean = true,
    val activeCountryName: String = "",
    val activeFlag: String = "",
    val activeProto: String = "",
    val activeHost: String = "",
    val activePingMs: Int = 0,
    val activeSpeedMbps: Double = 0.0,
    val isScanning: Boolean = false,
    val warmupDone: Boolean = false,
    val warmupProgress: Int = 0,
    val warmupStatus: String = "",
    val browserNodesCount: Int = 0,
    val aiNodesCount: Int = 0,
    val readyBrowser: Boolean = false,
    val readyAI: Boolean = false,
    val readinessReason: String = "",
    val udpNodesVerified: Int = 0,
    val cfCleanNodes: Int = 0,
    val dohAliveCount: Int = 0,
    val smartDnsAliveCount: Int = 0,
    val bytesUp: String = "0 B",
    val bytesDown: String = "0 B",
    val youtubeMediaRoute: String = "desync",
    val youtube4kCapable: Boolean = false,
    val youtubeSpeedMbps: Double = 0.0
)

enum class PillTone { NEUTRAL, HEALTHY, TRANSIENT, DEGRADED }

object StatusFormatter {
    const val MIN_VERIFIED_NODES_FOR_VPN = 3
    const val AUTO_RESCAN_COOLDOWN_MS = 25_000L
    const val DEAD_TUNNEL_ZERO_TICKS_LIMIT = 2

    fun canStartVpn(st: EwwoTvStatusState?): Boolean {
        if (st == null) return false
        return st.browserNodesCount >= MIN_VERIFIED_NODES_FOR_VPN && st.readyBrowser
    }

    fun shouldAutoRescan(
        st: EwwoTvStatusState?,
        nowMs: Long,
        lastScanTriggerMs: Long,
        cooldownMs: Long = AUTO_RESCAN_COOLDOWN_MS
    ): Boolean {
        if (st != null && st.isScanning) return false
        if (st != null && st.browserNodesCount >= MIN_VERIFIED_NODES_FOR_VPN && st.readyBrowser) return false
        return (nowMs - lastScanTriggerMs) >= cooldownMs
    }

    fun shouldReleaseDeadTunnel(
        vpnOn: Boolean,
        st: EwwoTvStatusState?,
        consecutiveZeroTicks: Int
    ): Boolean {
        if (!vpnOn || st == null) return false
        if (st.isScanning) return false
        return st.browserNodesCount == 0 && consecutiveZeroTicks >= DEAD_TUNNEL_ZERO_TICKS_LIMIT
    }

    fun formatWaitNodesText(st: EwwoTvStatusState?): String {
        val have = (st?.browserNodesCount ?: 0).coerceAtLeast(0)
        return "Поиск рабочих узлов: $have/$MIN_VERIFIED_NODES_FOR_VPN"
    }

    fun parseStatus(rawJson: String): EwwoTvStatusState {
        val obj = JSONObject(rawJson)
        return EwwoTvStatusState(
            version = obj.optString("version", ""),
            tunRunning = obj.optBoolean("tun_running", false),
            youtubeDesync = obj.optBoolean("youtube_desync", true),
            activeCountryName = obj.optString("active_country_name", ""),
            activeFlag = obj.optString("active_flag", ""),
            activeProto = obj.optString("active_proto", "").uppercase(Locale.ROOT),
            activeHost = obj.optString("active_host", ""),
            activePingMs = obj.optInt("active_ping", 0),
            activeSpeedMbps = obj.optDouble("active_speed", 0.0),
            isScanning = obj.optBoolean("is_scanning", false),
            warmupDone = obj.optBoolean("warmup_done", false),
            warmupProgress = obj.optInt("warmup_progress", 0),
            warmupStatus = obj.optString("warmup_status", ""),
            browserNodesCount = obj.optInt("browser_nodes_count", 0),
            aiNodesCount = obj.optInt("ai_nodes_count", 0),
            readyBrowser = obj.optBoolean("ready_browser", false),
            readyAI = obj.optBoolean("ready_ai", false),
            readinessReason = obj.optString("readiness_reason", ""),
            udpNodesVerified = obj.optInt("udp_nodes_verified", 0),
            cfCleanNodes = obj.optInt("cf_clean_nodes", 0),
            dohAliveCount = obj.optInt("doh_alive_count", 0),
            smartDnsAliveCount = obj.optInt("smartdns_alive_count", obj.optInt("alive_smart_dns_count", 0)),
            bytesUp = obj.optString("bytes_up", "0 B").ifBlank { "0 B" },
            bytesDown = obj.optString("bytes_down", "0 B").ifBlank { "0 B" },
            youtubeMediaRoute = obj.optString("youtube_media_route", "desync"),
            youtube4kCapable = obj.optBoolean("youtube_4k_capable", false),
            youtubeSpeedMbps = obj.optDouble("youtube_speed_mbps", 0.0)
        )
    }

    fun parseLogs(rawJson: String, maxLines: Int = 60): String {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return "Журнал пуст."
        val arr = when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            trimmed.startsWith("{") -> JSONObject(trimmed).optJSONArray("logs")
            else -> null
        } ?: return trimmed
        if (arr.length() == 0) return "Журнал пуст."
        val start = (arr.length() - maxLines).coerceAtLeast(0)
        val sb = StringBuilder()
        for (i in start until arr.length()) {
            sb.append(arr.optString(i)).append('\n')
        }
        return sb.toString().trimEnd()
    }

    fun formatActiveNodeTitle(st: EwwoTvStatusState): String {
        if (st.activeHost.isBlank()) {
            return if (st.isScanning) "Поиск зарубежного узла..." else "Нет активного узла"
        }
        val country = st.activeCountryName.ifBlank { "Зарубежный узел" }
        val prefix = if (st.activeFlag.isNotBlank()) "${st.activeFlag} " else ""
        val proto = if (st.activeProto.isNotBlank()) " · ${st.activeProto}" else ""
        return "$prefix$country$proto"
    }

    fun formatActiveMetrics(st: EwwoTvStatusState): String {
        val speedStr = String.format(Locale.US, "%.1f", st.activeSpeedMbps.coerceAtLeast(0.0))
        return "Пинг: ${st.activePingMs.coerceAtLeast(0)} мс · Скорость: $speedStr Мбит/с"
    }

    fun formatPoolMetrics(st: EwwoTvStatusState): String {
        return "UDP: ${st.udpNodesVerified} · CF чистых: ${st.cfCleanNodes} · DoH: ${st.dohAliveCount} · SmartDNS: ${st.smartDnsAliveCount}"
    }

    fun formatYouTubePill(st: EwwoTvStatusState): String {
        return when {
            st.youtube4kCapable -> "YouTube: 4K"
            st.youtubeMediaRoute == "overseas_fast" -> "YouTube: Туннель"
            st.youtubeDesync -> "YouTube: Десинк"
            else -> "YouTube: Прямой"
        }
    }

    fun classifyReadinessTone(st: EwwoTvStatusState, ready: Boolean, vpnActive: Boolean): PillTone {
        if (!vpnActive) return PillTone.NEUTRAL
        if (ready && st.browserNodesCount >= MIN_VERIFIED_NODES_FOR_VPN) return PillTone.HEALTHY
        if (st.isScanning || !st.warmupDone || st.browserNodesCount in 1 until MIN_VERIFIED_NODES_FOR_VPN) {
            return PillTone.TRANSIENT
        }
        val lower = st.readinessReason.lowercase(Locale.ROOT)
        if (lower.contains("прогрев") || lower.contains("поиск") || lower.contains("ожидан")) {
            return PillTone.TRANSIENT
        }
        return PillTone.DEGRADED
    }
}
