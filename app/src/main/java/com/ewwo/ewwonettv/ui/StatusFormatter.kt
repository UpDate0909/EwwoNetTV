package com.ewwo.ewwonettv.ui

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
    val bytesUp: String = "0 B",
    val bytesDown: String = "0 B",
    val youtubeMediaRoute: String = "desync",
    val youtube4kCapable: Boolean = false,
    val youtubeSpeedMbps: Double = 0.0
)

enum class PowerButtonMode { IDLE, PREPARING, ACTIVE }

object StatusFormatter {
    // Internal safety threshold (kept strictly under the hood, never exposed as X/3 in UI).
    const val MIN_VERIFIED_NODES_FOR_VPN = 3
    const val AUTO_RESCAN_COOLDOWN_MS = 25_000L
    const val DEAD_TUNNEL_ZERO_TICKS_LIMIT = 2
    const val PREPARE_TIMEOUT_MS = 90_000L

    /**
     * Checks whether the verified pool has enough real E2E-verified working nodes to start VPN.
     * NOTE: Do NOT require `readyBrowser`, because Go core computes
     * `readyBrowser = cfg.MasterEnabled && ...`, which is always false while VPN is stopped.
     */
    fun canStartVpn(st: EwwoTvStatusState?): Boolean {
        if (st == null) return false
        return st.browserNodesCount >= MIN_VERIFIED_NODES_FOR_VPN
    }

    fun shouldAutoRescan(
        st: EwwoTvStatusState?,
        nowMs: Long,
        lastScanTriggerMs: Long,
        cooldownMs: Long = AUTO_RESCAN_COOLDOWN_MS
    ): Boolean {
        if (st != null && st.isScanning) return false
        if (st != null && st.browserNodesCount >= MIN_VERIFIED_NODES_FOR_VPN) return false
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

    fun isPrepareTimedOut(
        preparing: Boolean,
        vpnOn: Boolean,
        preparingStartedAtMs: Long,
        nowMs: Long,
        timeoutMs: Long = PREPARE_TIMEOUT_MS
    ): Boolean {
        if (!preparing || vpnOn || preparingStartedAtMs <= 0L) return false
        return (nowMs - preparingStartedAtMs) >= timeoutMs
    }

    fun resolvePowerButtonMode(vpnOn: Boolean, preparing: Boolean): PowerButtonMode = when {
        vpnOn -> PowerButtonMode.ACTIVE
        preparing -> PowerButtonMode.PREPARING
        else -> PowerButtonMode.IDLE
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
            bytesUp = obj.optString("bytes_up", "0 B").ifBlank { "0 B" },
            bytesDown = obj.optString("bytes_down", "0 B").ifBlank { "0 B" },
            youtubeMediaRoute = obj.optString("youtube_media_route", "desync"),
            youtube4kCapable = obj.optBoolean("youtube_4k_capable", false),
            youtubeSpeedMbps = obj.optDouble("youtube_speed_mbps", 0.0)
        )
    }

    fun parseScanStarted(rawJson: String?): Boolean {
        if (rawJson.isNullOrBlank()) return false
        return runCatching { JSONObject(rawJson).optBoolean("started", false) }.getOrDefault(false)
    }

    fun formatActiveNodeTitle(st: EwwoTvStatusState, vpnOn: Boolean, preparing: Boolean): String {
        if (preparing && !vpnOn) return "Идёт настройка..."
        if (!vpnOn) return "Готов к запуску"
        if (st.activeHost.isBlank()) return "Подключение..."
        val country = st.activeCountryName.ifBlank { "Зарубежный узел" }
        val prefix = if (st.activeFlag.isNotBlank()) "${st.activeFlag} " else ""
        val proto = if (st.activeProto.isNotBlank()) " · ${st.activeProto}" else ""
        return "$prefix$country$proto"
    }

    fun formatWarmupMessage(st: EwwoTvStatusState, vpnOn: Boolean, preparing: Boolean): String {
        return when {
            vpnOn -> "Ускорение работает"
            preparing && st.isScanning -> "Идёт подбор рабочих маршрутов..."
            preparing && st.browserNodesCount == 0 -> "Рабочие маршруты пока не найдены — проверка сети ТВ..."
            preparing && st.browserNodesCount < MIN_VERIFIED_NODES_FOR_VPN -> "Проверка резервных маршрутов перед запуском..."
            preparing -> "Подключение..."
            st.isScanning -> "Подготовка в фоновом режиме..."
            st.warmupDone && st.browserNodesCount == 0 -> "Нет доступных маршрутов. Проверьте интернет ТВ."
            else -> "Нажмите «Запустить», чтобы включить ускорение."
        }
    }

    fun formatActiveMetrics(st: EwwoTvStatusState): String {
        val speedStr = String.format(Locale.US, "%.1f", st.activeSpeedMbps.coerceAtLeast(0.0))
        return "Пинг: ${st.activePingMs.coerceAtLeast(0)} мс · Скорость: $speedStr Мбит/с"
    }
}
