package dev.pulse.monitor

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

class MonitorViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = MonitorRepository(application)
    private val settings = application.getSharedPreferences("settings", Application.MODE_PRIVATE)
    private val _state = MutableStateFlow(
        MonitorUiState(intervalSeconds = settings.getInt(KEY_INTERVAL, 1).takeIf { it in INTERVALS } ?: 1)
    )
    val state: StateFlow<MonitorUiState> = _state.asStateFlow()
    private val shizuku = ShizukuTelemetry(application) { status, ready ->
        _state.update { it.copy(adbStatus = status, adbReady = ready) }
    }

    private var samplingJob: Job? = null
    private var userPaused = false

    fun start() {
        if (userPaused || samplingJob?.isActive == true) return
        _state.update { it.copy(isRunning = true) }
        samplingJob = viewModelScope.launch {
            while (isActive) {
                val snapshot = withContext(Dispatchers.IO) {
                    repository.sample(shizuku.sample())
                }
                _state.update { current ->
                    current.copy(
                        snapshot = snapshot,
                        cpuHistory = snapshot.cpu.overallUsage.valueOrNull()
                            ?.let { current.cpuHistory.appendLimited(it) }
                            ?: current.cpuHistory,
                        memoryHistory = current.memoryHistory.appendLimited(snapshot.memory.usedPercent),
                        batteryHistory = snapshot.battery.level.valueOrNull()
                            ?.let { current.batteryHistory.appendLimited(it.toFloat()) }
                            ?: current.batteryHistory,
                    )
                }
                delay(_state.value.intervalSeconds * 1000L)
            }
        }
    }

    fun stop() {
        samplingJob?.cancel()
        samplingJob = null
        _state.update { it.copy(isRunning = false) }
    }

    fun toggleSampling() {
        if (_state.value.isRunning) {
            userPaused = true
            stop()
        } else {
            userPaused = false
            start()
        }
    }

    fun requestAdbEnhancement() {
        shizuku.requestEnhancement()
    }

    fun setInterval(seconds: Int) {
        if (seconds !in INTERVALS) return
        settings.edit().putInt(KEY_INTERVAL, seconds).apply()
        _state.update { it.copy(intervalSeconds = seconds) }
        if (_state.value.isRunning) {
            samplingJob?.cancel()
            samplingJob = null
            start()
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

    override fun onCleared() {
        samplingJob?.cancel()
        shizuku.close()
        super.onCleared()
    }

    private fun <T> Reading<T>.valueOrNull(): T? = (this as? Reading.Value<T>)?.value

    private fun List<Float>.appendLimited(value: Float): List<Float> {
        return (this + value).takeLast(HISTORY_SIZE)
    }

    companion object {
        val INTERVALS = listOf(1, 2, 5)
        private const val KEY_INTERVAL = "interval_seconds"
        private const val HISTORY_SIZE = 60
    }
}
