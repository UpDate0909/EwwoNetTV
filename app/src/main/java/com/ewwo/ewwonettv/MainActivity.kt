package com.ewwo.ewwonettv

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import android.os.Bundle
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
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
import com.ewwo.ewwonettv.ui.PillTone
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
    private var waitingForMinNodes = false
    private var autoStartTriggered = false

    private val vpnPrepareLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            startVpnServiceNow()
        } else {
            waitingForMinNodes = false
            toast("Разрешение VPN не выдано")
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
            if (!err.isNullOrBlank()) toast(err)
            lifecycleScope.launch { refreshStatusSuspended() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.tvVersionBadge.text = "v${BuildConfig.VERSION_NAME}"
        setupActions()
        binding.btnPower.requestFocus()

        // Immediately surface any already-downloaded SHA-256-verified TV update.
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

    private fun setupActions() {
        binding.btnPower.setOnClickListener { onPowerClicked() }
        binding.btnRescan.setOnClickListener {
            lastAutoScanMs = System.currentTimeMillis()
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching { CoreBridge.triggerScan() }
                    .onSuccess { withContext(Dispatchers.Main) { toast("Поиск новых узлов запущен") } }
                    .onFailure { withContext(Dispatchers.Main) { toast("Не удалось запустить поиск: ${it.message}") } }
            }
        }
        binding.btnToggleYtDesync.setOnClickListener {
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching { CoreBridge.toggleSetting("youtube_desync") }
                    .onSuccess { refreshStatusSuspended() }
                    .onFailure { withContext(Dispatchers.Main) { toast("Ошибка переключения: ${it.message}") } }
            }
        }
        binding.btnLogs.setOnClickListener { showLogsDialog() }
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
        binding.btnAbout.setOnClickListener { showAboutDialog() }
    }

    private fun onPowerClicked() {
        if (CoreBridge.isVpnRunning()) {
            waitingForMinNodes = false
            autoStartTriggered = true
            getSharedPreferences(PackageBootReceiver.PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(PackageBootReceiver.KEY_USER_MANUALLY_STOPPED, true)
                .apply()
            EwwoVpnService.stop(this)
            toast("Отключение защиты...")
            return
        }
        if (waitingForMinNodes) {
            waitingForMinNodes = false
            getSharedPreferences(PackageBootReceiver.PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(PackageBootReceiver.KEY_USER_MANUALLY_STOPPED, true)
                .apply()
            toast("Ожидание узлов отменено — интернет ТВ свободен")
            renderPowerButton(false, lastStatusState)
            return
        }
        getSharedPreferences(PackageBootReceiver.PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putBoolean(PackageBootReceiver.KEY_USER_MANUALLY_STOPPED, false)
            .apply()
        if (StatusFormatter.canStartVpn(lastStatusState)) {
            requestVpnConsentAndStart()
        } else {
            waitingForMinNodes = true
            lastAutoScanMs = System.currentTimeMillis()
            lifecycleScope.launch(Dispatchers.IO) { runCatching { CoreBridge.triggerScan() } }
            toast("Сначала найдём минимум 3 рабочих узла — защита включится сама")
            renderPowerButton(false, lastStatusState)
        }
    }

    private fun requestVpnConsentAndStart() {
        if (!StatusFormatter.canStartVpn(lastStatusState)) {
            waitingForMinNodes = true
            return
        }
        waitingForMinNodes = false
        val prepareIntent = runCatching { VpnService.prepare(this) }.getOrNull()
        if (prepareIntent != null) {
            try {
                vpnPrepareLauncher.launch(prepareIntent)
            } catch (_: ActivityNotFoundException) {
                toast("Прошивка ТВ не открыла системное окно VPN-разрешения")
            }
        } else {
            startVpnServiceNow()
        }
    }

    private fun startVpnServiceNow() {
        EwwoVpnService.start(this)
        toast("Запуск защиты EwwoNet TV...")
    }

    private suspend fun refreshStatusSuspended() {
        val (statusJson, vpnOn) = withContext(Dispatchers.IO) {
            CoreBridge.getStatusJson() to CoreBridge.isVpnRunning()
        }
        val st = if (statusJson.isNullOrBlank()) null else runCatching { StatusFormatter.parseStatus(statusJson) }.getOrNull()
        lastStatusState = st

        val now = System.currentTimeMillis()
        // Keep hunting automatically whenever verified pool has fewer than 3 working nodes (with safe cooldown).
        if (StatusFormatter.shouldAutoRescan(st, now, lastAutoScanMs)) {
            lastAutoScanMs = now
            withContext(Dispatchers.IO) { runCatching { CoreBridge.triggerScan() } }
        }

        val prefs = getSharedPreferences(PackageBootReceiver.PREFS_NAME, MODE_PRIVATE)
        val manuallyStopped = prefs.getBoolean(PackageBootReceiver.KEY_USER_MANUALLY_STOPPED, false)
        // Strict 3-node gate: auto-start or finish queued start ONLY once >= 3 verified working nodes exist.
        if (!vpnOn && !manuallyStopped && StatusFormatter.canStartVpn(st)) {
            if (waitingForMinNodes || !autoStartTriggered) {
                autoStartTriggered = true
                requestVpnConsentAndStart()
            }
        }

        renderPowerButton(vpnOn, st)
        if (st != null) renderStatus(st, vpnOn)
    }

    private fun renderPowerButton(vpnOn: Boolean, st: EwwoTvStatusState?) {
        val have = (st?.browserNodesCount ?: 0).coerceAtLeast(0)
        when {
            vpnOn -> {
                binding.btnPower.text = getString(R.string.btn_disconnect)
                binding.btnPower.setBackgroundResource(R.drawable.bg_tv_btn_power_on)
                binding.btnPower.setTextColor(getColor(R.color.ewwo_text_primary))
                binding.tvStateBadge.text = "Защита активна ($have)"
                binding.tvStateBadge.setTextColor(getColor(R.color.ewwo_primary))
            }
            waitingForMinNodes -> {
                binding.btnPower.text = "Поиск узлов: $have/3 • Отмена"
                binding.btnPower.setBackgroundResource(R.drawable.bg_tv_btn_secondary)
                binding.btnPower.setTextColor(getColor(R.color.ewwo_amber))
                binding.tvStateBadge.text = StatusFormatter.formatWaitNodesText(st)
                binding.tvStateBadge.setTextColor(getColor(R.color.ewwo_amber))
            }
            !StatusFormatter.canStartVpn(st) -> {
                binding.btnPower.text = "Найти 3 узла и включить ($have/3)"
                binding.btnPower.setBackgroundResource(R.drawable.bg_tv_btn_power_off)
                binding.btnPower.setTextColor(getColor(R.color.ewwo_bg))
                binding.tvStateBadge.text = StatusFormatter.formatWaitNodesText(st)
                binding.tvStateBadge.setTextColor(getColor(R.color.ewwo_amber))
            }
            else -> {
                binding.btnPower.text = getString(R.string.btn_connect)
                binding.btnPower.setBackgroundResource(R.drawable.bg_tv_btn_power_off)
                binding.btnPower.setTextColor(getColor(R.color.ewwo_bg))
                binding.tvStateBadge.text = "Готово ($have узлов)"
                binding.tvStateBadge.setTextColor(getColor(R.color.ewwo_primary))
            }
        }
    }

    private fun renderStatus(st: EwwoTvStatusState, vpnOn: Boolean) {
        binding.btnToggleYtDesync.text = if (st.youtubeDesync) "YouTube Desync: ВКЛ" else "YouTube Desync: ВЫКЛ"
        binding.pillBrowser.text = "Узлы: ${st.browserNodesCount}/${StatusFormatter.MIN_VERIFIED_NODES_FOR_VPN}"
        binding.pillAI.text = "ИИ: ${st.aiNodesCount}"
        binding.pillYouTube.text = StatusFormatter.formatYouTubePill(st)

        applyPillTone(binding.pillBrowser, StatusFormatter.classifyReadinessTone(st, st.readyBrowser, vpnOn || st.browserNodesCount > 0))
        applyPillTone(binding.pillAI, StatusFormatter.classifyReadinessTone(st, st.readyAI, vpnOn))
        applyPillTone(binding.pillYouTube, if (!vpnOn) PillTone.NEUTRAL else if (st.youtubeDesync) PillTone.HEALTHY else PillTone.TRANSIENT)

        binding.tvActiveNode.text = if (!StatusFormatter.canStartVpn(st) && !vpnOn) {
            "${StatusFormatter.formatWaitNodesText(st)} — интернет ТВ свободен"
        } else {
            StatusFormatter.formatActiveNodeTitle(st)
        }
        binding.tvActiveMetrics.text = StatusFormatter.formatActiveMetrics(st)
        binding.tvWarmupStatus.text = st.warmupStatus.ifBlank {
            if (!StatusFormatter.canStartVpn(st)) {
                "Туннель включится только после проверки минимум 3 рабочих узлов."
            } else if (vpnOn) {
                "Защита работает в штатном режиме"
            } else {
                "Нажмите OK на кнопке включения"
            }
        }
        binding.progressWarmup.progress = st.warmupProgress.coerceIn(0, 100)
        binding.tvPoolMetrics.text = StatusFormatter.formatPoolMetrics(st)
        binding.tvTrafficMetrics.text = "Трафик: ↑ ${st.bytesUp}  ·  ↓ ${st.bytesDown}"
    }

    private fun checkForUpdate(silent: Boolean) {
        if (updateCheckBusy) return
        updateCheckBusy = true
        lastUpdateCheckMs = System.currentTimeMillis()
        if (!silent) toast("Проверка обновлений EwwoNet TV...")
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { TvUpdateController.checkAndDownloadIfNewer(this@MainActivity) }
            }
            updateCheckBusy = false
            result.onSuccess { upd ->
                if (upd != null) {
                    showUpdateBanner(upd)
                    if (!silent) toast("Загружено обновление v${upd.version}")
                } else if (!silent) {
                    toast("У вас актуальная версия v${BuildConfig.VERSION_NAME}")
                }
            }.onFailure { err ->
                if (!silent) toast("Ошибка обновления: ${err.message}")
            }
        }
    }

    private fun showUpdateBanner(upd: PendingTvUpdate) {
        pendingUpdate = upd
        binding.btnCheckUpdate.text = "Обновить v${upd.version}"
        if (dismissedUpdateVersion == upd.version) return
        binding.tvUpdateMessage.text = "Скачано и проверено (SHA-256) обновление EwwoNet TV v${upd.version}"
        binding.cardTvUpdate.visibility = View.VISIBLE
    }

    private fun installPendingUpdate(upd: PendingTvUpdate) {
        TvUpdateController.launchVerifiedApkInstall(
            activity = this,
            pending = upd,
            permissionLauncher = installPermissionLauncher,
            onPendingPermission = { pendingInstallAfterPermission = true },
            onError = { msg -> toast(msg) }
        )
    }

    private fun applyPillTone(tv: TextView, tone: PillTone) {
        val colorRes = when (tone) {
            PillTone.HEALTHY -> R.color.ewwo_primary
            PillTone.TRANSIENT -> R.color.ewwo_amber
            PillTone.DEGRADED -> R.color.ewwo_red
            PillTone.NEUTRAL -> R.color.ewwo_text_secondary
        }
        tv.setTextColor(getColor(colorRes))
    }

    private fun showLogsDialog() {
        lifecycleScope.launch {
            val raw = withContext(Dispatchers.IO) { CoreBridge.getLogsJson().orEmpty() }
            val text = StatusFormatter.parseLogs(raw)
            val tv = TextView(this@MainActivity).apply {
                this.text = text
                textSize = 13f
                setTextColor(getColor(R.color.ewwo_text_primary))
                setPadding(36, 24, 36, 24)
            }
            val scroll = ScrollView(this@MainActivity).apply { addView(tv) }
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Журнал EwwoNet TV")
                .setView(scroll)
                .setPositiveButton("Закрыть", null)
                .show()
        }
    }

    private fun showAboutDialog() {
        val msg = """
            EwwoNet TV v${BuildConfig.VERSION_NAME} (код ${BuildConfig.VERSION_CODE})
            Издатель и разработчик: UpDate0909
            Telegram: https://t.me/UpDate0909 (@UpDate0909)
            Официальный сайт: https://ewwonet.ewwo.workers.dev/
            Поддержать: https://ewwonet.ewwo.workers.dev/donate/

            Безопасный старт: VPN-туннель не включается, пока не будут найдены и проверены минимум 3 рабочих узла (интернет ТВ остаётся свободным при поиске).
            Автообновление: проверяет релизы androidTv с проверкой размера, PK-заголовка и SHA-256.
        """.trimIndent()
        AlertDialog.Builder(this)
            .setTitle("О программе EwwoNet TV")
            .setMessage(msg)
            .setPositiveButton("Закрыть", null)
            .show()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val UPDATE_CHECK_INTERVAL_MS = 30 * 60 * 1000L
    }
}
