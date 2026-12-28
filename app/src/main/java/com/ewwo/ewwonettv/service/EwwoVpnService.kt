package com.ewwo.ewwonettv.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.ewwo.ewwonettv.MainActivity
import com.ewwo.ewwonettv.R
import com.ewwo.ewwonettv.core.CoreBridge
import mobilecore.SocketProtector
import java.util.concurrent.Executors

class EwwoVpnService : VpnService() {
    private val worker = Executors.newSingleThreadExecutor()

    @Volatile
    private var transitionBusy = false

    @Volatile
    private var cancelRequested = false

    @Volatile
    private var scanWakeLock: PowerManager.WakeLock? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return when (intent?.action) {
            ACTION_STOP -> {
                cancelRequested = true
                worker.execute { stopVpnAndSelfInternal() }
                START_NOT_STICKY
            }
            ACTION_START, null -> {
                cancelRequested = false
                promoteForeground("Подключение защиты EwwoNet TV...")
                worker.execute { startVpnSession() }
                START_STICKY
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
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notif, fgsType)
    }

    private fun startVpnSession() {
        if (transitionBusy) return
        if (cancelRequested) {
            stopVpnAndSelfInternal()
            return
        }
        transitionBusy = true
        try {
            if (CoreBridge.isVpnRunning()) {
                promoteForeground("Защита EwwoNet TV активна")
                broadcastState(null)
                return
            }
            CoreBridge.ensureInitialized(this)
            if (cancelRequested) {
                stopVpnAndSelfInternal()
                return
            }
            val builder = Builder()
                .setSession("EwwoNetTV")
                .setMtu(DEFAULT_MTU)
                .addAddress("198.18.0.2", 24)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("198.18.0.1")
                .addAddress("fdfe:ed10:9090::2", 64)
                .addRoute("::", 0)

            runCatching { builder.addDisallowedApplication(packageName) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
            }

            val pfd = builder.establish()
            if (pfd == null) {
                broadcastState("Не выдано разрешение VPN или туннель занят")
                stopVpnAndSelfInternal()
                return
            }
            if (cancelRequested) {
                runCatching { pfd.close() }
                stopVpnAndSelfInternal()
                return
            }
            val detachedFd = pfd.detachFd()
            val protector = SocketProtector { fd -> protect(fd) }
            acquireBoundedWarmupWakeLock()
            try {
                CoreBridge.startVpnWithFd(this, detachedFd, DEFAULT_MTU, protector)
            } catch (t: Throwable) {
                releaseWarmupWakeLock()
                runCatching { ParcelFileDescriptor.adoptFd(detachedFd).close() }
                broadcastState("Ошибка запуска ядра VPN: ${t.message ?: "неизвестно"}")
                stopVpnAndSelfInternal()
                return
            }
            if (cancelRequested) {
                stopVpnAndSelfInternal()
                return
            }
            promoteForeground("Защита EwwoNet TV активна")
            broadcastState(null)
        } catch (t: Throwable) {
            broadcastState("Сбой VPN: ${t.message ?: "неизвестно"}")
            stopVpnAndSelfInternal()
        } finally {
            transitionBusy = false
        }
    }

    private fun stopVpnAndSelfInternal() {
        releaseWarmupWakeLock()
        runCatching { CoreBridge.stopVpn() }
        broadcastState(null)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() {
        super.onRevoke()
        cancelRequested = true
        worker.execute { stopVpnAndSelfInternal() }
    }

    override fun onDestroy() {
        cancelRequested = true
        releaseWarmupWakeLock()
        runCatching {
            if (CoreBridge.isVpnRunning()) CoreBridge.stopVpnAsync()
        }
        worker.shutdown()
        broadcastState(null)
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
        runCatching {
            scanWakeLock?.let { if (it.isHeld) it.release() }
        }
        scanWakeLock = null
    }

    private fun broadcastState(error: String?) {
        sendBroadcast(
            Intent(ACTION_VPN_STATE).apply {
                setPackage(packageName)
                if (!error.isNullOrBlank()) putExtra(EXTRA_ERROR, error)
            }
        )
    }

    companion object {
        const val CHANNEL_ID = "ewwonet_tv_vpn"
        const val NOTIFICATION_ID = 2001
        const val DEFAULT_MTU = 1400
        const val ACTION_START = "com.ewwo.ewwonettv.action.START_VPN"
        const val ACTION_STOP = "com.ewwo.ewwonettv.action.STOP_VPN"
        const val ACTION_VPN_STATE = "com.ewwo.ewwonettv.action.VPN_STATE"
        const val EXTRA_ERROR = "extra_error"

        fun start(context: Context) {
            val intent = Intent(context, EwwoVpnService::class.java).apply { action = ACTION_START }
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
