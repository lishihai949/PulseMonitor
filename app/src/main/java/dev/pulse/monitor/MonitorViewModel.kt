package dev.pulse.monitor

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.StateFlow

class MonitorViewModel(application: Application) : AndroidViewModel(application) {
    private val telemetry = (application as PulseApplication).telemetry
    val state: StateFlow<MonitorUiState> = telemetry.state

    fun start() = telemetry.setAppActive(true)
    fun stop() = telemetry.setAppActive(false)
    fun toggleSampling() = telemetry.toggleSampling()
    fun requestAdbEnhancement() = telemetry.requestAdbEnhancement()
    fun refreshPermissions() = telemetry.refreshPermissions()
    fun setInterval(seconds: Int) = telemetry.setInterval(seconds)
    fun setOverlayEnabled(kind: OverlayKind, enabled: Boolean) = telemetry.setOverlayEnabled(kind, enabled)
    fun setDesignCapacity(value: Int?) = telemetry.setDesignCapacity(value)
    fun resetBatteryEstimate() = telemetry.resetBatteryEstimate()

    companion object {
        val INTERVALS = TelemetryController.INTERVALS
    }
}
