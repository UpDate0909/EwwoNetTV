package com.ewwo.ewwonettv.core

import android.content.Context
import mobilecore.Mobilecore
import mobilecore.SocketProtector
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object CoreBridge {
    private val lifecycleExec = Executors.newSingleThreadExecutor()

    @Volatile
    private var initialized = false

    fun ensureInitialized(context: Context) {
        if (initialized) return
        val appCtx = context.applicationContext
        lifecycleExec.submit<Unit> {
            if (initialized) return@submit
            AssetBootstrap.syncIfNeeded(appCtx)
            Mobilecore.initCore(appCtx.filesDir.absolutePath)
            initialized = true
        }.get()
    }

    fun ensureInitializedAsync(context: Context, onReady: ((Throwable?) -> Unit)? = null) {
        val appCtx = context.applicationContext
        lifecycleExec.execute {
            try {
                if (!initialized) {
                    AssetBootstrap.syncIfNeeded(appCtx)
                    Mobilecore.initCore(appCtx.filesDir.absolutePath)
                    initialized = true
                }
                onReady?.invoke(null)
            } catch (t: Throwable) {
                onReady?.invoke(t)
            }
        }
    }

    fun startVpnWithFd(context: Context, tunFd: Int, mtu: Int, protector: SocketProtector) {
        val appCtx = context.applicationContext
        lifecycleExec.submit<Unit> {
            if (!initialized) {
                AssetBootstrap.syncIfNeeded(appCtx)
                Mobilecore.initCore(appCtx.filesDir.absolutePath)
                initialized = true
            }
            Mobilecore.startVPNWithFD(tunFd, mtu, protector)
        }.get()
    }

    fun stopVpn() {
        lifecycleExec.submit<Unit> {
            if (initialized) Mobilecore.stopVPN()
        }.get()
    }

    /**
     * Synchronously stops the VPN TUN FD with a hard timeout so VpnService.onDestroy / ACTION_STOP
     * closes tun0 before the OS tears down the process on Ethernet/TV firmware.
     */
    fun stopVpnBlocking(timeoutMs: Long = 2500L): Boolean {
        if (!initialized) return true
        return runCatching {
            lifecycleExec.submit<Unit> {
                if (initialized) Mobilecore.stopVPN()
            }.get(timeoutMs.coerceAtLeast(500L), TimeUnit.MILLISECONDS)
            true
        }.getOrDefault(false)
    }

    fun stopVpnAsync(onDone: (() -> Unit)? = null) {
        lifecycleExec.execute {
            try {
                if (initialized) Mobilecore.stopVPN()
            } catch (_: Throwable) {
            } finally {
                onDone?.invoke()
            }
        }
    }

    fun isVpnRunning(): Boolean = runCatching { initialized && Mobilecore.isVPNRunning() }.getOrDefault(false)

    fun getStatusJson(): String? = if (!initialized) null else runCatching { Mobilecore.getStatusJSON() }.getOrNull()

    fun getLogsJson(): String? = if (!initialized) null else runCatching { Mobilecore.getLogsJSON() }.getOrNull()

    fun getProxyAddr(): String = if (!initialized) "" else runCatching { Mobilecore.proxyAddr().orEmpty() }.getOrDefault("")

    fun triggerScan(): String = Mobilecore.triggerScan()

    fun toggleSetting(feature: String): String = Mobilecore.toggleSetting(feature)
}
