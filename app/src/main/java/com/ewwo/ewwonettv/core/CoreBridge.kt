package com.ewwo.ewwonettv.core

import android.content.Context
import android.util.Log
import mobilecore.Mobilecore
import mobilecore.SocketProtector
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object CoreBridge {
    private const val TAG = "EwwoNetTvCore"
    private val lifecycleExec = Executors.newSingleThreadExecutor()

    @Volatile
    private var initialized = false

    class VpnStartPreHandoffException(cause: Throwable) : RuntimeException(cause.message, cause)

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
                try {
                    AssetBootstrap.syncIfNeeded(appCtx)
                    Mobilecore.initCore(appCtx.filesDir.absolutePath)
                    initialized = true
                } catch (t: Throwable) {
                    throw VpnStartPreHandoffException(t)
                }
            }
            // From this call onward Go owns and closes tunFd on every success/error path.
            Mobilecore.startVPNWithFD(tunFd, mtu, protector)
        }.get()
    }

    fun stopVpn() {
        stopVpnBlocking(5000L)
    }

    /**
     * Synchronously stops the VPN TUN FD on a dedicated daemon thread (never queued behind
     * lifecycleExec or gated on initialized) so ACTION_STOP / onDestroy always close tun0 immediately.
     */
    fun stopVpnBlocking(timeoutMs: Long = 5000L): Boolean {
        val latch = CountDownLatch(1)
        var stopError: Throwable? = null
        val stopThread = Thread({
            try {
                Mobilecore.stopVPN()
            } catch (t: Throwable) {
                stopError = t
            } finally {
                latch.countDown()
            }
        }, "ewwonet-stop-vpn").apply { isDaemon = true }
        stopThread.start()

        val finished = runCatching {
            latch.await(timeoutMs.coerceAtLeast(500L), TimeUnit.MILLISECONDS)
        }.getOrDefault(false)
        if (!finished) {
            Log.e(TAG, "Mobilecore.stopVPN() timed out after ${timeoutMs}ms")
            return false
        }
        val err = stopError
        if (err != null) {
            Log.e(TAG, "Mobilecore.stopVPN() failed", err)
            return false
        }
        return true
    }

    fun stopVpnAsync(onDone: (() -> Unit)? = null) {
        Thread({
            try {
                stopVpnBlocking(5000L)
            } finally {
                onDone?.invoke()
            }
        }, "ewwonet-stop-vpn-async").apply {
            isDaemon = true
            start()
        }
    }

    fun isVpnRunning(): Boolean = runCatching { initialized && Mobilecore.isVPNRunning() }.getOrDefault(false)

    fun getStatusJson(): String? = if (!initialized) null else runCatching { Mobilecore.getStatusJSON() }.getOrNull()

    fun getLogsJson(): String? = if (!initialized) null else runCatching { Mobilecore.getLogsJSON() }.getOrNull()

    fun getProxyAddr(): String = if (!initialized) "" else runCatching { Mobilecore.proxyAddr().orEmpty() }.getOrDefault("")

    fun triggerScan(context: Context? = null): String {
        if (!initialized && context != null) ensureInitialized(context)
        return Mobilecore.triggerScan()
    }

    fun toggleSetting(feature: String, context: Context? = null): String {
        if (!initialized && context != null) ensureInitialized(context)
        return Mobilecore.toggleSetting(feature)
    }
}
