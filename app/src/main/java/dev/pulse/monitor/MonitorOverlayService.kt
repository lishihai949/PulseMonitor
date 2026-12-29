package dev.pulse.monitor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

class MonitorOverlayService : Service() {
    private lateinit var windowManager: WindowManager
    private lateinit var telemetry: TelemetryController
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val windows = mutableMapOf<OverlayKind, OverlayWindow>()
    private var latestState: MonitorUiState? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        telemetry = (application as PulseApplication).telemetry
        createNotificationChannel()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                createNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, createNotification())
        }
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        syncWindows()
        scope.launch {
            telemetry.state.collectLatest { state ->
                latestState = state
                syncWindows()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestState = telemetry.state.value
        syncWindows()
        return START_STICKY
    }

    override fun onDestroy() {
        windows.values.forEach { window -> runCatching { windowManager.removeView(window.root) } }
        windows.clear()
        telemetry.setOverlayActive(false)
        scope.cancel()
        super.onDestroy()
    }

    private fun syncWindows() {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        val enabled = OverlayKind.enabled(this)
        windows.keys.filter { it !in enabled }.forEach { kind ->
            windows.remove(kind)?.let { window -> runCatching { windowManager.removeView(window.root) } }
        }
        enabled.forEach { kind ->
            if (kind !in windows) addWindow(kind)
        }
        val state = latestState
        windows.forEach { (kind, window) ->
            val expanded = OverlayKind.isExpanded(this, kind)
            window.title.text = if (state?.isRunning == false) "${kind.title} · 已暂停" else kind.title
            window.body.text = OverlayText.content(kind, state?.snapshot, expanded)
            window.hint.text = if (expanded) "点按收起 · 拖动移动" else "点按展开全部指标 · 拖动移动"
        }
        telemetry.setOverlayActive(enabled.isNotEmpty())
        if (enabled.isEmpty()) stopSelf()
    }

    private fun addWindow(kind: OverlayKind) {
        val density = resources.displayMetrics.density
        val preferences = getSharedPreferences(PREFS, MODE_PRIVATE)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = preferences.getInt("x_${kind.key}", (12 * density).roundToInt())
            y = preferences.getInt("y_${kind.key}", ((72 + kind.ordinal * 92) * density).roundToInt())
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumWidth = (176 * density).roundToInt()
            setPadding(
                (13 * density).roundToInt(),
                (10 * density).roundToInt(),
                (13 * density).roundToInt(),
                (9 * density).roundToInt(),
            )
            background = GradientDrawable().apply {
                cornerRadius = 22 * density
                setColor(Color.argb(232, 25, 25, 29))
                setStroke((0.7f * density).roundToInt().coerceAtLeast(1), Color.argb(70, 255, 255, 255))
            }
            elevation = 10 * density
        }
        val title = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
        }
        val body = TextView(this).apply {
            setTextColor(Color.argb(235, 255, 255, 255))
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setLineSpacing(2 * density, 1f)
            maxWidth = (resources.displayMetrics.widthPixels * 0.88f).roundToInt()
            setPadding(0, (5 * density).roundToInt(), 0, 0)
        }
        val hint = TextView(this).apply {
            setTextColor(Color.argb(145, 255, 255, 255))
            textSize = 8.5f
            setPadding(0, (5 * density).roundToInt(), 0, 0)
        }
        root.addView(title)
        root.addView(body)
        root.addView(hint)
        val window = OverlayWindow(kind, root, title, body, hint, params)
        root.isClickable = true
        root.setOnClickListener {
            OverlayKind.toggleExpanded(this, kind)
            syncWindows()
        }
        root.setOnTouchListener(DragListener(window))
        runCatching {
            windowManager.addView(root, params)
            windows[kind] = window
        }.onFailure {
            OverlayKind.setEnabled(this, kind, false)
            telemetry.refreshPermissions()
        }
    }

    private inner class DragListener(private val window: OverlayWindow) : View.OnTouchListener {
        private val touchSlop = ViewConfiguration.get(this@MonitorOverlayService).scaledTouchSlop
        private var startRawX = 0f
        private var startRawY = 0f
        private var startX = 0
        private var startY = 0
        private var moved = false

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startRawX = event.rawX
                    startRawY = event.rawY
                    startX = window.params.x
                    startY = window.params.y
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startRawX
                    val dy = event.rawY - startRawY
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) moved = true
                    if (moved) {
                        window.params.x = (startX + dx).roundToInt().coerceIn(
                            0,
                            (resources.displayMetrics.widthPixels - view.width).coerceAtLeast(0),
                        )
                        window.params.y = (startY + dy).roundToInt().coerceIn(
                            0,
                            (resources.displayMetrics.heightPixels - view.height).coerceAtLeast(0),
                        )
                        runCatching { windowManager.updateViewLayout(view, window.params) }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putInt("x_${window.kind.key}", window.params.x)
                            .putInt("y_${window.kind.key}", window.params.y)
                            .apply()
                    } else {
                        view.performClick()
                    }
                }
            }
            return true
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "悬浮窗性能监测",
            NotificationManager.IMPORTANCE_LOW,
        ).apply { description = "显示用户主动开启的性能监测悬浮窗" }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun createNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_pulse)
            .setContentTitle("脉搏悬浮窗正在运行")
            .setContentText("点按返回应用；可在设置中单独关闭各类浮窗")
            .setContentIntent(openApp)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
    }

    private data class OverlayWindow(
        val kind: OverlayKind,
        val root: View,
        val title: TextView,
        val body: TextView,
        val hint: TextView,
        val params: WindowManager.LayoutParams,
    )

    companion object {
        private const val PREFS = "overlay_windows"
        private const val CHANNEL_ID = "monitor_overlay"
        private const val NOTIFICATION_ID = 4103
    }
}
