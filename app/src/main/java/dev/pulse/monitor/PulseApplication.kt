package dev.pulse.monitor

import android.app.Application

class PulseApplication : Application() {
    lateinit var telemetry: TelemetryController
        private set

    override fun onCreate() {
        super.onCreate()
        telemetry = TelemetryController(this)
    }
}
