package dev.pulse.monitor

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import rikka.shizuku.Shizuku

class ShizukuTelemetry(
    context: Context,
    private val statusChanged: (status: String, ready: Boolean) -> Unit,
) {
    private val appContext = context.applicationContext
    private var service: IHardwareService? = null
    private var bindRequested = false

    private val serviceArgs = Shizuku.UserServiceArgs(
        ComponentName(appContext, HardwareService::class.java)
    )
        .daemon(false)
        .processNameSuffix("hardware")
        .debuggable(BuildConfig.DEBUG)
        .tag("pulse_hardware_v1")
        .version(BuildConfig.VERSION_CODE)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = if (binder != null && binder.pingBinder()) {
                IHardwareService.Stub.asInterface(binder)
            } else {
                null
            }
            bindRequested = false
            reportStatus()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            bindRequested = false
            statusChanged("ADB 服务已断开", false)
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        reportStatus()
        if (hasPermission()) bindService()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        service = null
        bindRequested = false
        statusChanged("Shizuku 已停止", false)
    }

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQUEST_CODE) {
            if (grantResult == PackageManager.PERMISSION_GRANTED) bindService()
            else statusChanged("Shizuku 授权被拒绝", false)
        }
    }

    init {
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionListener)
        reportStatus()
    }

    fun requestEnhancement() {
        if (!Shizuku.pingBinder()) {
            statusChanged("请先安装并启动 Shizuku", false)
            return
        }
        if (hasPermission()) bindService()
        else {
            statusChanged("正在请求 Shizuku 授权", false)
            Shizuku.requestPermission(REQUEST_CODE)
        }
    }

    fun sample(): PrivilegedTelemetry {
        val current = service ?: return PrivilegedTelemetry.EMPTY
        if (!current.asBinder().pingBinder()) {
            service = null
            statusChanged("ADB 服务已断开", false)
            return PrivilegedTelemetry.EMPTY
        }
        return runCatching { PrivilegedTelemetry.parse(current.sampleHardware()) }
            .getOrElse {
                service = null
                statusChanged("ADB 读取失败，请重新连接", false)
                PrivilegedTelemetry.EMPTY
            }
    }

    fun close() {
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        service = null
        if (Shizuku.pingBinder()) {
            runCatching { Shizuku.unbindUserService(serviceArgs, serviceConnection, true) }
        }
    }

    private fun hasPermission(): Boolean {
        return Shizuku.pingBinder() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }

    private fun bindService() {
        if (service != null || bindRequested || !hasPermission()) {
            reportStatus()
            return
        }
        bindRequested = true
        statusChanged("正在连接 ADB 服务", false)
        runCatching { Shizuku.bindUserService(serviceArgs, serviceConnection) }
            .onFailure {
                bindRequested = false
                statusChanged("ADB 服务连接失败", false)
            }
    }

    private fun reportStatus() {
        when {
            !Shizuku.pingBinder() -> statusChanged("Shizuku 未运行", false)
            !hasPermission() -> statusChanged("等待 Shizuku 授权", false)
            service != null -> {
                val label = when (runCatching { Shizuku.getUid() }.getOrNull()) {
                    0 -> "Root 增强已连接"
                    2000 -> "ADB 增强已连接"
                    else -> "增强模式已连接"
                }
                statusChanged(label, true)
            }
            else -> statusChanged("已授权，等待连接", false)
        }
    }

    private companion object {
        const val REQUEST_CODE = 4102
    }
}
