package com.ewwo.ewwonettv.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.ewwo.ewwonettv.MainActivity
import com.ewwo.ewwonettv.R
import com.ewwo.ewwonettv.core.CoreBridge
import com.ewwo.ewwonettv.ui.StatusFormatter
import mobilecore.SocketProtector
import java.net.Inet6Address
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class EwwoVpnService : VpnService() {
    private val worker = Executors.newSingleThreadExecutor()
    private val stopWorker = Executors.newSingleThreadExecutor()
    private val scheduler = Executors.newSingleThreadScheduledExecutor()
    private val pfdLock = Any()

    @Volatile
    private var activePfd: ParcelFileDescriptor? = null

    @Volatile
    private var workerThread: Thread? = null

    @Volatile
    private var transitionBusy = false

    @Volatile
    private var cancelRequested = false

    @Volatile
    private var scanWakeLock: PowerManager.WakeLock? = null

    @Volatile
    private var watchdogTask: ScheduledFuture<*>? = null

    @Volatile
    private var lastAutoScanMs = 0L

    @Volatile
    private var consecutiveZeroTicks = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return when (intent?.action) {
            ACTION_STOP -> {
                cancelRequested = true
                isServiceRunningOrWaiting = false
                stopWatchdog()
                closePendingPfd()
                workerThread?.interrupt()
                // Run stop on a dedicated executor so ACTION_STOP is never queued behind waitForNodesAndStart().
                stopWorker.execute { stopVpnAndSelfInternal(onlyIfCanceled = true) }
                START_NOT_STICKY
            }
            ACTION_WAIT_AND_START -> {
                cancelRequested = false
                lastStopError = null
                isServiceRunningOrWaiting = true
                promoteForeground("Идёт настройка EwwoNet TV...")
                worker.execute { waitForNodesAndStart() }
                // Do not use START_STICKY: prevents TV firmware from respawning a zombie VPN after manual stop.
                START_NOT_STICKY
            }
            ACTION_START, null -> {
                cancelRequested = false
                lastStopError = null
                isServiceRunningOrWaiting = true
                promoteForeground("Идёт настройка EwwoNet TV...")
                worker.execute { waitForNodesAndStart() }
                START_NOT_STICKY
            }
            else -> START_NOT_STICKY
        }
    }

    private fun promoteForeground(text: String) {
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openPending = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), pendingFlags)
        val stopPending = PendingIntent.getService(
            this,
            2,
            Intent(this, EwwoVpnService::class.java).apply { action = ACTION_STOP },
            pendingFlags
        )
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_vpn)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(0, getString(R.string.btn_disconnect), stopPending)
            .build()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notif, fgsType)
        }.onFailure { err ->
            Log.e("EwwoNetTvVpn", "startForeground failed: ${err.message}")
        }
    }

    /**
     * Hard safety gate: NEVER calls VpnService.Builder.establish() until >= 3 real
     * E2E-verified working nodes exist, keeping the TV's native internet untouched
     * while continuously scanning for fresh proxies.
     */
    private fun waitForNodesAndStart() {
        if (cancelRequested) {
            stopVpnAndSelfInternal(onlyIfCanceled = true)
            return
        }
        if (transitionBusy) {
            broadcastState(null, stopped = false)
            return
        }
        transitionBusy = true
        isServiceRunningOrWaiting = true
        workerThread = Thread.currentThread()
        try {
            if (CoreBridge.isVpnRunning()) {
                promoteForeground("Защита EwwoNet TV активна")
                startWatchdog()
                broadcastState(null, stopped = false)
                return
            }
            CoreBridge.ensureInitialized(this)
            val deadlineMs = System.currentTimeMillis() + WAIT_FOR_NODES_TIMEOUT_MS
            while (!cancelRequested && System.currentTimeMillis() < deadlineMs) {
                val st = readCurrentStatus()
                if (StatusFormatter.canStartVpn(st)) {
                    startVpnSessionLocked()
                    return
                }
                val now = System.currentTimeMillis()
                if (StatusFormatter.shouldAutoRescan(st, now, lastAutoScanMs)) {
                    lastAutoScanMs = now
                    runCatching { CoreBridge.triggerScan(this) }
                }
                promoteForeground("Идёт настройка EwwoNet TV...")
                try {
                    Thread.sleep(2000L)
                } catch (_: InterruptedException) {
                    break
                }
            }
            if (!cancelRequested) {
                broadcastState("Не удалось подключиться — проверьте интернет на ТВ и попробуйте снова", stopped = true)
            }
            stopVpnAndSelfInternal()
        } catch (t: Throwable) {
            broadcastState("Сбой подготовки VPN: ${t.message ?: "неизвестно"}", stopped = true)
            stopVpnAndSelfInternal()
        } finally {
            workerThread = null
            transitionBusy = false
        }
    }

    private fun startVpnSessionLocked() {
        if (cancelRequested) {
            stopVpnAndSelfInternal()
            return
        }
        val checkSt = readCurrentStatus()
        if (!StatusFormatter.canStartVpn(checkSt)) {
            broadcastState("Подключение пока не готово — идёт подбор маршрутов")
            stopVpnAndSelfInternal()
            return
        }

        val builder = Builder()
            .setSession("EwwoNetTV")
            .setMtu(DEFAULT_MTU)
            .addAddress("198.18.0.2", 24)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("198.18.0.1")

        // Only attach an IPv6 catch-all route when the active TV link actually has global IPv6.
        // On IPv4-only Ethernet (e.g. Sber Salut TV), removing a synthetic ::/0 TUN route can stall link recovery.
        if (shouldEnableIpv6Trap(hasActiveGlobalIpv6())) {
            runCatching {
                builder.addAddress("fdfe:ed10:9090::2", 64)
                builder.addRoute("::", 0)
            }
        }
        runCatching { builder.addDisallowedApplication(packageName) }
        for (ruPkg in RUSSIAN_TV_DIRECT_PACKAGES) {
            runCatching { builder.addDisallowedApplication(ruPkg) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }

        val pfd = builder.establish()
        if (pfd == null) {
            broadcastState("Не выдано разрешение VPN или туннель занят")
            stopVpnAndSelfInternal()
            return
        }
        val detachedFd = synchronized(pfdLock) {
            if (cancelRequested) {
                runCatching { pfd.close() }
                stopWorker.execute { stopVpnAndSelfInternal(onlyIfCanceled = true) }
                return
            }
            activePfd = pfd
            val fd = pfd.detachFd()
            activePfd = null
            fd
        }
        val protectFails = AtomicInteger(0)
        val protector = SocketProtector { fd ->
            val ok = protect(fd)
            if (!ok) {
                val fails = protectFails.incrementAndGet()
                if (fails == 1 || fails % 25 == 0) {
                    broadcastState("Прошивка ТВ отклонила protect(fd) ($fails)")
                }
            }
            ok
        }
        acquireBoundedWarmupWakeLock()
        try {
            CoreBridge.startVpnWithFd(this, detachedFd, DEFAULT_MTU, protector)
        } catch (t: Throwable) {
            releaseWarmupWakeLock()
            val cause = if (t is java.util.concurrent.ExecutionException && t.cause != null) t.cause!! else t
            if (cause is CoreBridge.VpnStartPreHandoffException) {
                runCatching { ParcelFileDescriptor.adoptFd(detachedFd).close() }
            }
            broadcastState("Ошибка запуска ядра VPN: ${cause.message ?: "неизвестно"}")
            stopVpnAndSelfInternal()
            return
        }
        if (cancelRequested) {
            stopVpnAndSelfInternal(onlyIfCanceled = true)
            return
        }
        consecutiveZeroTicks = 0
        promoteForeground("Ускорение EwwoNet TV активно")
        startWatchdog()
        broadcastState(null)
    }

    private fun startWatchdog() {
        stopWatchdog()
        watchdogTask = scheduler.scheduleAtFixedRate({
            if (cancelRequested) return@scheduleAtFixedRate
            val vpnOn = CoreBridge.isVpnRunning()
            if (!vpnOn) return@scheduleAtFixedRate
            val st = readCurrentStatus()
            val now = System.currentTimeMillis()
            if (StatusFormatter.shouldAutoRescan(st, now, lastAutoScanMs)) {
                lastAutoScanMs = now
                runCatching { CoreBridge.triggerScan() }
            }
            if (st != null && !st.isScanning && st.browserNodesCount == 0) {
                consecutiveZeroTicks++
            } else {
                consecutiveZeroTicks = 0
            }
            if (StatusFormatter.shouldReleaseDeadTunnel(vpnOn, st, consecutiveZeroTicks)) {
                broadcastState("Рабочие узлы пропали — туннель отключён для сохранения интернета ТВ")
                cancelRequested = true
                stopWatchdog()
                closePendingPfd()
                stopWorker.execute { stopVpnAndSelfInternal(onlyIfCanceled = true) }
            }
        }, WATCHDOG_INTERVAL_SEC, WATCHDOG_INTERVAL_SEC, TimeUnit.SECONDS)
    }

    private fun stopWatchdog() {
        runCatching { watchdogTask?.cancel(false) }
        watchdogTask = null
    }

    private fun readCurrentStatus() = runCatching {
        val raw = CoreBridge.getStatusJson()
        if (raw.isNullOrBlank()) null else StatusFormatter.parseStatus(raw)
    }.getOrNull()

    private fun hasActiveGlobalIpv6(): Boolean = runCatching {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val activeNet = cm.activeNetwork ?: return false
        val linkProps = cm.getLinkProperties(activeNet) ?: return false
        linkProps.linkAddresses.any { la ->
            val addr = la.address
            addr is Inet6Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress && !addr.isSiteLocalAddress
        }
    }.getOrDefault(false)

    private fun closePendingPfd() {
        synchronized(pfdLock) {
            activePfd?.let { runCatching { it.close() } }
            activePfd = null
        }
    }

    private fun stopVpnAndSelfInternal(onlyIfCanceled: Boolean = false) {
        stopWatchdog()
        releaseWarmupWakeLock()
        closePendingPfd()
        val stopped = runCatching { CoreBridge.stopVpnBlocking(STOP_TIMEOUT_MS) }.getOrDefault(false)
        if (!stopped) {
            Log.e("EwwoNetTvVpn", "stopVpnBlocking failed or timed out after ${STOP_TIMEOUT_MS}ms")
        }
        if (onlyIfCanceled && !cancelRequested) {
            broadcastState(null, stopped = false)
            return
        }
        isServiceRunningOrWaiting = false
        val errMsg = if (stopped) null else "Не удалось быстро закрыть туннель — повторите отключение"
        if (errMsg != null) lastStopError = errMsg
        broadcastState(errMsg, stopped = true)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() {
        super.onRevoke()
        cancelRequested = true
        isServiceRunningOrWaiting = false
        stopWatchdog()
        closePendingPfd()
        workerThread?.interrupt()
        runCatching { CoreBridge.stopVpnBlocking(REVOKE_STOP_TIMEOUT_MS) }
        runCatching { stopWorker.execute { stopVpnAndSelfInternal(onlyIfCanceled = true) } }
    }

    override fun onDestroy() {
        cancelRequested = true
        isServiceRunningOrWaiting = false
        stopWatchdog()
        releaseWarmupWakeLock()
        closePendingPfd()
        workerThread?.interrupt()
        // Always invoke idempotent synchronous stopVPN unconditionally (never gate on isVpnRunning(),
        // because Go flips vpnActive=false before tunMgr.Stop() finishes draining Netstack).
        runCatching { CoreBridge.stopVpnBlocking(STOP_TIMEOUT_MS) }
        scheduler.shutdownNow()
        worker.shutdownNow()
        stopWorker.shutdown()
        broadcastState(null, stopped = true)
        super.onDestroy()
    }

    private fun acquireBoundedWarmupWakeLock() {
        if (scanWakeLock?.isHeld == true) return
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            scanWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "EwwoNetTV:VpnWarmup").apply {
                setReferenceCounted(false)
                acquire(5 * 60 * 1000L)
            }
        }
    }

    private fun releaseWarmupWakeLock() {
        runCatching { scanWakeLock?.let { if (it.isHeld) it.release() } }
        scanWakeLock = null
    }

    private fun broadcastState(error: String?, stopped: Boolean = false) {
        if (!error.isNullOrBlank()) {
            lastStopError = error
        }
        sendBroadcast(
            Intent(ACTION_VPN_STATE).apply {
                setPackage(packageName)
                putExtra(EXTRA_STOPPED, stopped)
                if (!error.isNullOrBlank()) putExtra(EXTRA_ERROR, error)
            }
        )
    }

    companion object {
        const val CHANNEL_ID = "ewwonet_tv_vpn"
        const val NOTIFICATION_ID = 2001
        const val DEFAULT_MTU = 1400
        private const val WATCHDOG_INTERVAL_SEC = 15L
        private const val WAIT_FOR_NODES_TIMEOUT_MS = 90_000L
        private const val STOP_TIMEOUT_MS = 5000L
        private const val REVOKE_STOP_TIMEOUT_MS = 2000L

        @Volatile
        var isServiceRunningOrWaiting: Boolean = false

        @Volatile
        var lastStopError: String? = null
        val RUSSIAN_TV_DIRECT_PACKAGES = listOf(
            "ag.tv.a24h", // 24ТВ (24h.tv)
            "ru.ivi.client", // Иви
            "tv.okko.androidtv", // Okko TV
            "ru.more.play", // Okko / More
            "ru.rt.video.app.tv", // Wink TV
            "ru.rutube.app", // Rutube
            "ru.kinopoisk", // Кинопоиск
            "ru.kinopoisk.tv", // Кинопоиск TV
            "gpm.tnt_premier", // PREMIER
            "ru.mts.mtstv", // KION
            "com.vk.tv", // VK Видео TV
            "ru.cn.tv", // Peers.TV
            "ru.vgtrk.smotrim.tv" // Смотрим TV
        )
        const val ACTION_START = "com.ewwo.ewwonettv.action.START_VPN"
        const val ACTION_WAIT_AND_START = "com.ewwo.ewwonettv.action.WAIT_AND_START_VPN"
        const val ACTION_STOP = "com.ewwo.ewwonettv.action.STOP_VPN"
        const val ACTION_VPN_STATE = "com.ewwo.ewwonettv.action.VPN_STATE"
        const val EXTRA_ERROR = "extra_error"
        const val EXTRA_STOPPED = "extra_stopped"

        fun shouldEnableIpv6Trap(hasGlobalIpv6: Boolean): Boolean = hasGlobalIpv6

        fun start(context: Context) {
            isServiceRunningOrWaiting = true
            lastStopError = null
            val intent = Intent(context, EwwoVpnService::class.java).apply { action = ACTION_WAIT_AND_START }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.startService(Intent(context, EwwoVpnService::class.java).apply { action = ACTION_STOP })
        }
    }
}
