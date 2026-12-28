package com.ewwo.ewwonettv

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.net.VpnService
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ewwo.ewwonettv.core.CoreBridge
import com.ewwo.ewwonettv.databinding.ActivityMainBinding
import com.ewwo.ewwonettv.service.EwwoVpnService
import com.ewwo.ewwonettv.ui.EwwoTvStatusState
import com.ewwo.ewwonettv.ui.PowerButtonMode
import com.ewwo.ewwonettv.ui.StatusFormatter
import com.ewwo.ewwonettv.update.PendingTvUpdate
import com.ewwo.ewwonettv.update.TvUpdateController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var lastStatusState: EwwoTvStatusState? = null
    private var lastAutoScanMs = 0L
    private var lastUpdateCheckMs = 0L
    private var updateCheckBusy = false
    private var pendingUpdate: PendingTvUpdate? = null
    private var dismissedUpdateVersion = ""
    private var pendingInstallAfterPermission = false
    private var isPreparing = false
    private var preparingStartedAtMs = 0L
    private var serviceStartSent = false
    private var serviceStartSentAtMs = 0L
    private var lastVpnOn = false

    private val vpnPrepareLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            startVpnServiceNow()
        } else {
            resetPreparingState()
            renderPowerButton(false)
            toast("Разрешение на подключение не выдано")
        }
    }

    private val installPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        if (!pendingInstallAfterPermission) return@registerForActivityResult
        pendingInstallAfterPermission = false
        val upd = pendingUpdate ?: return@registerForActivityResult
        if (!TvUpdateController.needsUnknownSourcesPermission(this)) {
            installPendingUpdate(upd)
        } else {
            toast("Разрешение на установку обновлений не выдано")
        }
    }

    private val vpnStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val err = intent?.getStringExtra(EwwoVpnService.EXTRA_ERROR)
            val stopped = intent?.getBooleanExtra(EwwoVpnService.EXTRA_STOPPED, false) == true
            if (stopped || !err.isNullOrBlank()) {
                resetPreparingState()
                if (!err.isNullOrBlank()) {
                    toast(err)
                }
            }
            lifecycleScope.launch { refreshStatusSuspended() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.tvVersionBadge.text = "v${BuildConfig.VERSION_NAME}"
        setupActions()
        renderPowerButton(false)
        binding.btnPower.requestFocus()

        val cached = TvUpdateController.loadPendingUpdate(File(filesDir, "updates"), BuildConfig.VERSION_NAME)
        if (cached != null) showUpdateBanner(cached)

        CoreBridge.ensureInitializedAsync(this) { err ->
            if (err != null) {
                runOnUiThread { toast("Ошибка ядра: ${err.message}") }
            } else {
                lifecycleScope.launch {
                    refreshStatusSuspended()
                    checkForUpdate(silent = true)
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    refreshStatusSuspended()
                    val now = System.currentTimeMillis()
                    if (now - lastUpdateCheckMs >= UPDATE_CHECK_INTERVAL_MS) {
                        checkForUpdate(silent = true)
                    }
                    delay(1000L)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            vpnStateReceiver,
            IntentFilter(EwwoVpnService.ACTION_VPN_STATE),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStop() {
        super.onStop()
        runCatching { unregisterReceiver(vpnStateReceiver) }
    }

    private fun resetPreparingState() {
        isPreparing = false
        preparingStartedAtMs = 0L
        serviceStartSent = false
        serviceStartSentAtMs = 0L
    }

    private fun setupActions() {
        binding.btnPower.setOnClickListener { onPowerClicked() }
        binding.btnRescan.setOnClickListener {
            lastAutoScanMs = System.currentTimeMillis()
            lifecycleScope.launch {
                runCatching {
                    withContext(Dispatchers.IO) { CoreBridge.triggerScan(applicationContext) }
                }.onSuccess { raw ->
                    val msg = if (StatusFormatter.parseScanStarted(raw)) {
                        "Обновление узлов запущено"
                    } else {
                        "Поиск узлов уже выполняется"
                    }
                    toast(msg)
                    refreshStatusSuspended()
                }.onFailure { err ->
                    toast("Не удалось запустить поиск: ${err.message}")
                }
            }
        }
        binding.btnToggleYtDesync.setOnClickListener {
            // Keep UI refresh strictly on Dispatchers.Main (never touch Views from Dispatchers.IO).
            lifecycleScope.launch {
                runCatching {
                    withContext(Dispatchers.IO) { CoreBridge.toggleSetting("youtube", applicationContext) }
                }.onSuccess {
                    refreshStatusSuspended()
                }.onFailure { err ->
                    toast("Ошибка переключения: ${err.message}")
                }
            }
        }
        binding.btnCheckUpdate.setOnClickListener {
            val upd = pendingUpdate
            if (upd != null) {
                installPendingUpdate(upd)
            } else {
                checkForUpdate(silent = false)
            }
        }
        binding.btnInstallUpdate.setOnClickListener {
            pendingUpdate?.let { installPendingUpdate(it) }
        }
        binding.btnDismissUpdate.setOnClickListener {
            pendingUpdate?.version?.let { dismissedUpdateVersion = it }
            binding.cardTvUpdate.visibility = View.GONE
        }
        binding.btnAbout.setOnClickListener { openAboutOrSite() }
    }

    private fun onPowerClicked() {
        val shouldStop = CoreBridge.isVpnRunning() || lastVpnOn || lastStatusState?.tunRunning == true
        if (shouldStop) {
            resetPreparingState()
            lastVpnOn = false
            getSharedPreferences(PackageBootReceiver.PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(PackageBootReceiver.KEY_USER_MANUALLY_STOPPED, true)
                .apply()
            EwwoVpnService.stop(this)
            toast("Отключение ускорения...")
            renderPowerButton(false)
            return
        }
        if (isPreparing) {
            resetPreparingState()
            getSharedPreferences(PackageBootReceiver.PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(PackageBootReceiver.KEY_USER_MANUALLY_STOPPED, true)
                .apply()
            EwwoVpnService.stop(this)
            toast("Настройка отменена")
            renderPowerButton(false)
            return
        }
        getSharedPreferences(PackageBootReceiver.PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putBoolean(PackageBootReceiver.KEY_USER_MANUALLY_STOPPED, false)
            .apply()
        isPreparing = true
        preparingStartedAtMs = System.currentTimeMillis()
        serviceStartSent = false
        serviceStartSentAtMs = 0L
        renderPowerButton(false)
        if (StatusFormatter.canStartVpn(lastStatusState)) {
            requestVpnConsentAndStart()
        } else {
            lastAutoScanMs = System.currentTimeMillis()
            lifecycleScope.launch {
                runCatching {
                    withContext(Dispatchers.IO) { CoreBridge.triggerScan(applicationContext) }
                }.onFailure { err ->
                    resetPreparingState()
                    renderPowerButton(false)
                    toast("Ошибка инициализации: ${err.message}")
                }
            }
        }
    }

    private fun requestVpnConsentAndStart() {
        if (serviceStartSent) return
        val prepareIntent = runCatching { VpnService.prepare(this) }.getOrNull()
        if (prepareIntent != null) {
            try {
                serviceStartSent = true
                serviceStartSentAtMs = System.currentTimeMillis()
                vpnPrepareLauncher.launch(prepareIntent)
            } catch (_: ActivityNotFoundException) {
                resetPreparingState()
                renderPowerButton(false)
                toast("Прошивка ТВ не открыла системное окно VPN-разрешения")
            }
        } else {
            startVpnServiceNow()
        }
    }

    private fun startVpnServiceNow() {
        serviceStartSent = true
        serviceStartSentAtMs = System.currentTimeMillis()
        runCatching {
            EwwoVpnService.start(this)
        }.onFailure { err ->
            resetPreparingState()
            renderPowerButton(false)
            AlertDialog.Builder(this)
                .setTitle("Не удалось запустить службу")
                .setMessage(err.message ?: "Прошивка ТВ отклонила запуск службы ускорения.")
                .setPositiveButton("Закрыть", null)
                .show()
        }
    }

    private suspend fun refreshStatusSuspended() {
        val (statusJson, vpnOn) = withContext(Dispatchers.IO) {
            CoreBridge.getStatusJson() to CoreBridge.isVpnRunning()
        }
        val st = if (statusJson.isNullOrBlank()) null else runCatching { StatusFormatter.parseStatus(statusJson) }.getOrNull()
        val now = System.currentTimeMillis()

        withContext(Dispatchers.Main.immediate) {
            lastStatusState = st

            if (vpnOn) {
                resetPreparingState()
                if (!lastVpnOn) {
                    lastUpdateCheckMs = 0L
                    checkForUpdate(silent = true)
                }
            }
            lastVpnOn = vpnOn

            // Self-heal if EwwoVpnService finished/stopped while Activity was paused or missed broadcast.
            if (isPreparing && !vpnOn && serviceStartSent && !EwwoVpnService.isServiceRunningOrWaiting && (now - serviceStartSentAtMs) > SERVICE_GRACE_MS) {
                val err = EwwoVpnService.lastStopError
                resetPreparingState()
                if (!err.isNullOrBlank()) {
                    toast(err)
                }
            }

            // Hard prepare timeout so the orange button can never hang forever (e.g. 10+ minutes).
            if (StatusFormatter.isPrepareTimedOut(isPreparing, vpnOn, preparingStartedAtMs, now)) {
                resetPreparingState()
                EwwoVpnService.stop(this@MainActivity)
                renderPowerButton(false)
                if (st != null) renderStatus(st, false)
                showPrepareTimeoutDialog(st)
                return@withContext
            }

            if (StatusFormatter.shouldAutoRescan(st, now, lastAutoScanMs)) {
                lastAutoScanMs = now
                withContext(Dispatchers.IO) { runCatching { CoreBridge.triggerScan(applicationContext) } }
            }

            if (isPreparing && !vpnOn && !serviceStartSent && StatusFormatter.canStartVpn(st)) {
                requestVpnConsentAndStart()
            }

            renderPowerButton(vpnOn)
            if (st != null) renderStatus(st, vpnOn)
        }
    }

    private fun showPrepareTimeoutDialog(st: EwwoTvStatusState?) {
        val reason = if (st == null || st.browserNodesCount == 0) {
            "Рабочие маршруты не найдены. Если интернет на ТВ пропал после обновления старой версии, перезагрузите телевизор (или переподключите кабель Ethernet), затем нажмите «Запустить»."
        } else {
            "Не удалось набрать достаточное число стабильных маршрутов для безопасного запуска. Проверьте подключение ТВ и нажмите «Запустить» снова."
        }
        AlertDialog.Builder(this)
            .setTitle("Подключение не завершено")
            .setMessage(reason)
            .setPositiveButton("Закрыть", null)
            .show()
    }

    private fun renderPowerButton(vpnOn: Boolean) {
        when (StatusFormatter.resolvePowerButtonMode(vpnOn, isPreparing)) {
            PowerButtonMode.IDLE -> {
                binding.btnPower.text = getString(R.string.btn_connect)
                binding.btnPower.setBackgroundResource(R.drawable.bg_tv_btn_idle)
                binding.btnPower.setTextColor(0xFF06121F.toInt())
                binding.tvStateBadge.text = "Отключён"
                binding.tvStateBadge.setTextColor(getColor(R.color.ewwo_text_secondary))
            }
            PowerButtonMode.PREPARING -> {
                binding.btnPower.text = getString(R.string.btn_configuring)
                binding.btnPower.setBackgroundResource(R.drawable.bg_tv_btn_orange)
                binding.btnPower.setTextColor(0xFF1A1002.toInt())
                binding.tvStateBadge.text = "Настройка..."
                binding.tvStateBadge.setTextColor(getColor(R.color.ewwo_amber))
            }
            PowerButtonMode.ACTIVE -> {
                binding.btnPower.text = getString(R.string.btn_disconnect)
                binding.btnPower.setBackgroundResource(R.drawable.bg_tv_btn_green)
                binding.btnPower.setTextColor(0xFF041D15.toInt())
                binding.tvStateBadge.text = "Активно"
                binding.tvStateBadge.setTextColor(getColor(R.color.ewwo_primary))
            }
        }
    }

    private fun renderStatus(st: EwwoTvStatusState, vpnOn: Boolean) {
        binding.btnToggleYtDesync.text = if (st.youtubeDesync) "YouTube Desync: ВКЛ" else "YouTube Desync: ВЫКЛ"
        binding.tvActiveNode.text = StatusFormatter.formatActiveNodeTitle(st, vpnOn, isPreparing)
        binding.tvActiveMetrics.text = StatusFormatter.formatActiveMetrics(st)
        binding.tvWarmupStatus.text = StatusFormatter.formatWarmupMessage(st, vpnOn, isPreparing)
        binding.progressWarmup.progress = when {
            vpnOn -> 100
            isPreparing -> st.warmupProgress.coerceIn(15, 95)
            else -> st.warmupProgress.coerceIn(0, 100)
        }
        binding.tvTrafficMetrics.text = "Трафик: ↑ ${st.bytesUp}  ·  ↓ ${st.bytesDown}"
    }

    private fun checkForUpdate(silent: Boolean) {
        if (updateCheckBusy) return
        updateCheckBusy = true
        lastUpdateCheckMs = System.currentTimeMillis()
        if (!silent) toast("Проверка обновлений EwwoNet TV...")
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { TvUpdateController.checkAndDownloadIfNewer(this@MainActivity) { CoreBridge.getProxyAddr() } }
            }
            updateCheckBusy = false
            result.onSuccess { upd ->
                if (upd != null) {
                    showUpdateBanner(upd)
                    if (!silent) {
                        installPendingUpdate(upd)
                    }
                } else if (!silent) {
                    toast("У вас актуальная версия v${BuildConfig.VERSION_NAME}")
                }
            }.onFailure { err ->
                if (silent) {
                    // Retry silently in 2 minutes instead of waiting 30 minutes when ISP/cold-start failed.
                    lastUpdateCheckMs = System.currentTimeMillis() - UPDATE_CHECK_INTERVAL_MS + RETRY_AFTER_FAIL_MS
                } else {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Ошибка обновления")
                        .setMessage(err.message ?: "Не удалось проверить или скачать обновление.")
                        .setPositiveButton("Закрыть", null)
                        .show()
                }
            }
        }
    }

    private fun showUpdateBanner(upd: PendingTvUpdate) {
        pendingUpdate = upd
        binding.btnCheckUpdate.text = "Обновить v${upd.version}"
        if (dismissedUpdateVersion == upd.version) return
        binding.tvUpdateMessage.text = "Готово обновление EwwoNet TV v${upd.version}"
        binding.cardTvUpdate.visibility = View.VISIBLE
    }

    private fun installPendingUpdate(upd: PendingTvUpdate) {
        val needsPerm = TvUpdateController.needsUnknownSourcesPermission(this)
        val vpnWasActive = CoreBridge.isVpnRunning() || lastVpnOn || EwwoVpnService.isServiceRunningOrWaiting || lastStatusState?.tunRunning == true
        if (!needsPerm && vpnWasActive) {
            // Cleanly close tun0 BEFORE Android PackageInstaller kills the app process during upgrade.
            toast("Отключение ускорения перед установкой обновления...")
            resetPreparingState()
            lastVpnOn = false
            renderPowerButton(false)
            lifecycleScope.launch {
                EwwoVpnService.stop(this@MainActivity)
                withContext(Dispatchers.IO) {
                    CoreBridge.stopVpnBlocking(5000L)
                    Thread.sleep(450L)
                }
                launchVerifiedInstaller(upd)
            }
            return
        }
        launchVerifiedInstaller(upd)
    }

    private fun launchVerifiedInstaller(upd: PendingTvUpdate) {
        TvUpdateController.launchVerifiedApkInstall(
            activity = this,
            pending = upd,
            permissionLauncher = installPermissionLauncher,
            onPendingPermission = { pendingInstallAfterPermission = true },
            onError = { msg ->
                AlertDialog.Builder(this)
                    .setTitle("Ошибка установки")
                    .setMessage(msg)
                    .setPositiveButton("Закрыть", null)
                    .show()
            }
        )
    }

    private fun openAboutOrSite() {
        val url = getString(R.string.site_url)
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        }.onFailure {
            AlertDialog.Builder(this)
                .setTitle("О программе — EwwoNet TV v${BuildConfig.VERSION_NAME}")
                .setMessage(
                    "Разработчик / издатель: ${getString(R.string.publisher_name)}\n" +
                        "Telegram: @UpDate0909 (${getString(R.string.telegram_url)})\n" +
                        "Официальный сайт: $url\n" +
                        "Поддержать проект: ${getString(R.string.donate_url)}"
                )
                .setPositiveButton("Закрыть", null)
                .show()
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val UPDATE_CHECK_INTERVAL_MS = 30 * 60 * 1000L
        private const val RETRY_AFTER_FAIL_MS = 2 * 60 * 1000L
        private const val SERVICE_GRACE_MS = 5_000L
    }
}
