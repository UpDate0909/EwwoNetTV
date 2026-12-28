package com.ewwo.ewwonettv

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import android.os.Bundle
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var autoStartAttempted = false

    private val vpnPrepareLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            startVpnServiceNow()
        } else {
            toast("Разрешение VPN не выдано")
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

        CoreBridge.ensureInitializedAsync(this) { err ->
            if (err != null) {
                runOnUiThread { toast("Ошибка ядра: ${err.message}") }
            } else {
                lifecycleScope.launch { refreshStatusSuspended() }
                runOnUiThread { maybeAutoEnableVpnOnLaunch() }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    refreshStatusSuspended()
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
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching { CoreBridge.triggerScan() }
                    .onSuccess { withContext(Dispatchers.Main) { toast("Обновление пула узлов запущено") } }
                    .onFailure { withContext(Dispatchers.Main) { toast("Не удалось запустить поиск: ${it.message}") } }
            }
        }
        binding.btnToggleYtDesync.setOnClickListener {
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching { CoreBridge.toggleSetting("youtube_desync") }
                    .onSuccess {
                        refreshStatusSuspended()
                    }
                    .onFailure { withContext(Dispatchers.Main) { toast("Ошибка переключения: ${it.message}") } }
            }
        }
        binding.btnLogs.setOnClickListener { showLogsDialog() }
        binding.btnAbout.setOnClickListener { showAboutDialog() }
    }

    private fun maybeAutoEnableVpnOnLaunch() {
        if (autoStartAttempted || isFinishing || isDestroyed) return
        autoStartAttempted = true
        if (CoreBridge.isVpnRunning()) return
        val prefs = getSharedPreferences(PackageBootReceiver.PREFS_NAME, MODE_PRIVATE)
        if (prefs.getBoolean(PackageBootReceiver.KEY_USER_MANUALLY_STOPPED, false)) return
        requestVpnConsentAndStart()
    }

    private fun onPowerClicked() {
        if (CoreBridge.isVpnRunning()) {
            getSharedPreferences(PackageBootReceiver.PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(PackageBootReceiver.KEY_USER_MANUALLY_STOPPED, true)
                .apply()
            EwwoVpnService.stop(this)
            toast("Отключение защиты...")
            return
        }
        getSharedPreferences(PackageBootReceiver.PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putBoolean(PackageBootReceiver.KEY_USER_MANUALLY_STOPPED, false)
            .apply()
        requestVpnConsentAndStart()
    }

    private fun requestVpnConsentAndStart() {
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
        renderPowerButton(vpnOn)
        if (statusJson.isNullOrBlank()) return
        val st = runCatching { StatusFormatter.parseStatus(statusJson) }.getOrNull() ?: return
        renderStatus(st, vpnOn)
    }

    private fun renderPowerButton(vpnOn: Boolean) {
        if (vpnOn) {
            binding.btnPower.text = getString(R.string.btn_disconnect)
            binding.btnPower.setBackgroundResource(R.drawable.bg_tv_btn_power_on)
            binding.btnPower.setTextColor(getColor(R.color.ewwo_text_primary))
            binding.tvStateBadge.text = "Защита активна"
            binding.tvStateBadge.setTextColor(getColor(R.color.ewwo_primary))
        } else {
            binding.btnPower.text = getString(R.string.btn_connect)
            binding.btnPower.setBackgroundResource(R.drawable.bg_tv_btn_power_off)
            binding.btnPower.setTextColor(getColor(R.color.ewwo_bg))
            binding.tvStateBadge.text = "Отключён"
            binding.tvStateBadge.setTextColor(getColor(R.color.ewwo_text_secondary))
        }
    }

    private fun renderStatus(st: EwwoTvStatusState, vpnOn: Boolean) {
        binding.btnToggleYtDesync.text = if (st.youtubeDesync) "YouTube Desync: ВКЛ" else "YouTube Desync: ВЫКЛ"
        binding.pillBrowser.text = "Браузер: ${st.browserNodesCount}"
        binding.pillAI.text = "ИИ: ${st.aiNodesCount}"
        binding.pillYouTube.text = StatusFormatter.formatYouTubePill(st)

        applyPillTone(binding.pillBrowser, StatusFormatter.classifyReadinessTone(st, st.readyBrowser, vpnOn))
        applyPillTone(binding.pillAI, StatusFormatter.classifyReadinessTone(st, st.readyAI, vpnOn))
        applyPillTone(binding.pillYouTube, if (!vpnOn) PillTone.NEUTRAL else if (st.youtubeDesync) PillTone.HEALTHY else PillTone.TRANSIENT)

        binding.tvActiveNode.text = StatusFormatter.formatActiveNodeTitle(st)
        binding.tvActiveMetrics.text = StatusFormatter.formatActiveMetrics(st)
        binding.tvWarmupStatus.text = st.warmupStatus.ifBlank { if (vpnOn) "Защита работает в штатном режиме" else "Нажмите OK на кнопке включения" }
        binding.progressWarmup.progress = st.warmupProgress.coerceIn(0, 100)
        binding.tvPoolMetrics.text = StatusFormatter.formatPoolMetrics(st)
        binding.tvTrafficMetrics.text = "Трафик: ↑ ${st.bytesUp}  ·  ↓ ${st.bytesDown}"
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

            Политика стран: чёрный список (RU, BY, CN, IR, KP) и мягкий приоритет стран без белых списков.
            На YouTube действует автоматическое удержание Desync до реального cooldown.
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
}
