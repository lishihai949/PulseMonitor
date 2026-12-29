package dev.pulse.monitor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import dev.pulse.monitor.ui.MonitorApp
import dev.pulse.monitor.ui.PulseTheme

class MainActivity : ComponentActivity() {
    private val monitorViewModel: MonitorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PulseTheme {
                MonitorApp(monitorViewModel)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        monitorViewModel.start()
    }

    override fun onResume() {
        super.onResume()
        monitorViewModel.refreshPermissions()
    }

    override fun onStop() {
        monitorViewModel.stop()
        super.onStop()
    }
}
