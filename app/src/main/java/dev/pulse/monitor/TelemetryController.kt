package dev.pulse.monitor

import android.app.Application
import android.content.Intent
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

class TelemetryController(private val application: Application) {
    private val repository = MonitorRepository(application)
    private val settings = application.getSharedPreferences("settings", Application.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(
        MonitorUiState(
            intervalSeconds = settings.getInt(KEY_INTERVAL, 1).takeIf { it in INTERVALS } ?: 1,
            overlayKinds = OverlayKind.enabled(application),
        )
    )
    val state: StateFlow<MonitorUiState> = _state.asStateFlow()
    private val shizuku = ShizukuTelemetry(application) { status, ready ->
        _state.update { it.copy(adbStatus = status, adbReady = ready) }
    }

    private var samplingJob: Job? = null
    private var appActive = false
    private var overlayActive = false
    private var userPaused = false

    @Synchronized
    fun setAppActive(active: Boolean) {
        appActive = active
        syncSampling()
    }

    @Synchronized
    fun setOverlayActive(active: Boolean) {
        overlayActive = active
        syncSampling()
    }

    @Synchronized
    fun toggleSampling() {
        userPaused = !userPaused
        syncSampling()
    }

    fun requestAdbEnhancement() = shizuku.requestEnhancement()

    fun refreshPermissions() {
        _state.update {
            it.copy(
                permissionVersion = it.permissionVersion + 1,
                overlayKinds = OverlayKind.enabled(application),
            )
        }
    }

    @Synchronized
    fun setInterval(seconds: Int) {
        if (seconds !in INTERVALS) return
        settings.edit().putInt(KEY_INTERVAL, seconds).apply()
        _state.update { it.copy(intervalSeconds = seconds) }
        samplingJob?.cancel()
        samplingJob = null
        syncSampling()
    }

    fun setOverlayEnabled(kind: OverlayKind, enabled: Boolean) {
        if (enabled && !Settings.canDrawOverlays(application)) {
            _state.update { it.copy(overlayStatus = "请先允许系统悬浮窗权限") }
            return
        }
        OverlayKind.setEnabled(application, kind, enabled)
        val enabledKinds = OverlayKind.enabled(application)
        _state.update {
            it.copy(
                overlayKinds = enabledKinds,
                overlayStatus = if (enabledKinds.isEmpty()) "悬浮窗已全部关闭" else "已开启 ${enabledKinds.size} 个悬浮窗",
            )
        }
        runCatching {
            if (enabledKinds.isEmpty()) {
                application.stopService(Intent(application, MonitorOverlayService::class.java))
            } else {
                ContextCompat.startForegroundService(
                    application,
                    Intent(application, MonitorOverlayService::class.java),
                )
            }
        }.onFailure { error ->
            _state.update { it.copy(overlayStatus = "悬浮窗启动失败：${error.javaClass.simpleName}") }
        }
    }

    fun setDesignCapacity(value: Int?) {
        repository.batteryHealthEstimator.setDesignCapacity(value?.takeIf { it in 500..30000 })
        refreshBatteryEstimate()
    }

    fun resetBatteryEstimate() {
        repository.batteryHealthEstimator.reset()
        refreshBatteryEstimate()
    }

    private fun refreshBatteryEstimate() {
        val current = _state.value.snapshot ?: return
        val estimate = repository.batteryHealthEstimator.currentEstimate()
        val battery = current.battery.copy(
            designCapacityMah = repository.batteryHealthEstimator.designCapacity(),
            designCapacitySource = repository.batteryHealthEstimator.designCapacitySource(),
            estimatedFullCapacityMah = estimate.fullCapacityMah,
            estimatedHealthPercent = estimate.healthPercent,
            estimateSamples = estimate.samples,
            estimateNote = estimate.note,
        )
        _state.update { it.copy(snapshot = current.copy(battery = battery)) }
    }

    @Synchronized
    private fun syncSampling() {
        val shouldRun = (appActive || overlayActive) && !userPaused
        if (!shouldRun) {
            samplingJob?.cancel()
            samplingJob = null
            _state.update { it.copy(isRunning = false) }
            return
        }
        if (samplingJob?.isActive == true) return
        _state.update { it.copy(isRunning = true) }
        samplingJob = scope.launch {
            while (isActive) {
                val snapshot = withContext(Dispatchers.IO) {
                    repository.sample(shizuku.sample())
                }
                _state.update { current ->
                    current.copy(
                        snapshot = snapshot,
                        cpuHistory = snapshot.cpu.overallUsage.valueOrNull()
                            ?.let { current.cpuHistory.appendLimited(it) } ?: current.cpuHistory,
                        memoryHistory = current.memoryHistory.appendLimited(snapshot.memory.usedPercent),
                        batteryHistory = snapshot.battery.level.valueOrNull()
                            ?.let { current.batteryHistory.appendLimited(it.toFloat()) } ?: current.batteryHistory,
                    )
                }
                delay(_state.value.intervalSeconds * 1000L)
            }
        }
    }

    private fun <T> Reading<T>.valueOrNull(): T? = (this as? Reading.Value<T>)?.value

    private fun List<Float>.appendLimited(value: Float): List<Float> = (this + value).takeLast(HISTORY_SIZE)

    companion object {
        val INTERVALS = listOf(1, 2, 5)
        private const val KEY_INTERVAL = "interval_seconds"
        private const val HISTORY_SIZE = 60
    }
}
