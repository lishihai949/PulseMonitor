package dev.pulse.monitor.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pulse.monitor.BatterySnapshot
import dev.pulse.monitor.CoreSnapshot
import dev.pulse.monitor.MonitorSnapshot
import dev.pulse.monitor.MonitorUiState
import dev.pulse.monitor.MonitorViewModel
import dev.pulse.monitor.OverlayKind
import dev.pulse.monitor.Reading
import dev.pulse.monitor.formatBytes
import dev.pulse.monitor.formatDuration
import dev.pulse.monitor.formatFrequency
import dev.pulse.monitor.formatMegahertz
import dev.pulse.monitor.formatRate
import dev.pulse.monitor.oneDecimal
import kotlin.math.abs

@Composable
fun MonitorApp(viewModel: MonitorViewModel) {
    val state by viewModel.state.collectAsState()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when {
                selectedTab == 4 -> SettingsScreen(state, viewModel)
                state.snapshot == null -> LoadingScreen()
                else -> MonitorScreen(selectedTab, state, viewModel)
            }
            FloatingDock(
                selectedTab = selectedTab,
                onTabSelected = { selectedTab = it },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
            )
        }
    }
}

@Composable
private fun LoadingScreen() {
    Column(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(14.dp))
        Text("正在读取设备数据", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
    }
}

@Composable
private fun MonitorScreen(selectedTab: Int, state: MonitorUiState, viewModel: MonitorViewModel) {
    val snapshot = state.snapshot ?: return
    val title = listOf("处理器", "内存", "电池", "设备")[selectedTab.coerceIn(0, 3)]
    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 10.dp,
            bottom = 112.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { PageHeader(title, snapshot, state, viewModel) }
        when (selectedTab) {
            0 -> {
                item { CpuCard(snapshot, state.cpuHistory) }
                item { GpuCard(snapshot) }
                item {
                    Text(
                        text = "频率按 policy/cpu 节点读取；每核负载优先使用 App 计数，ADB 增强会补充读取 /proc/stat。硬件节点是否开放由系统与厂商决定。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
            1 -> item { MemoryCard(snapshot, state.memoryHistory) }
            2 -> item { BatteryCard(snapshot.battery, state.batteryHistory) }
            3 -> item { DeviceCard(snapshot) }
        }
    }
}

@Composable
private fun PageHeader(
    title: String,
    snapshot: MonitorSnapshot,
    state: MonitorUiState,
    viewModel: MonitorViewModel,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 34.sp, fontWeight = FontWeight.Bold)
            Text(
                text = if (title == "处理器") "${snapshot.device.soc} · ${state.adbStatus}"
                    else "${snapshot.device.model} · ${snapshot.device.soc}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
                maxLines = 2,
            )
        }
        TextButton(onClick = viewModel::toggleSampling) {
            Text(if (state.isRunning) "暂停" else "继续")
        }
    }
    Text(
        text = if (state.isRunning) "实时监测 · 每 ${state.intervalSeconds} 秒刷新" else "监测已暂停",
        color = if (state.isRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 12.sp,
        modifier = Modifier.padding(top = 5.dp),
    )
}

@Composable
private fun CpuCard(snapshot: MonitorSnapshot, history: List<Float>) {
    val cpu = snapshot.cpu
    val overall = cpu.overallUsage.valueOrNull()
    IOSCard {
        CardHeader("实时负载", "${cpu.coreCount} 核 · ${snapshot.device.soc}")
        MetricRow(
            label = "整机 CPU",
            value = overall?.let { "${it.oneDecimal()}%" } ?: cpu.overallUsage.reasonOr("--"),
            valueColor = loadColor(overall),
            prominent = true,
        )
        UsageBar((overall ?: 0f) / 100f, loadColor(overall), Modifier.padding(bottom = 8.dp))
        MetricRow(
            label = "本 App CPU",
            value = cpu.appUsage.valueOrNull()?.let { "${it.oneDecimal()}%" } ?: cpu.appUsage.reasonOr("--"),
            detail = "单核满载为 100%，多线程可超过 100%",
        )
        Sparkline(history, IOSBlue, "最近 ${history.size} 次整机 CPU 采样趋势")
        Text(
            text = "最近 ${history.size} 次采样 · 上限 100%",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 10.sp,
            modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
        Text(
            text = "每核负载与频率",
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
        )
        CoreGrid(cpu.cores)
        if (cpu.cores.any { it.frequencyKhz !is Reading.Value }) {
            Text(
                text = "“未开放”表示系统拒绝读取频率节点；部分设备需要 Root 或厂商开放权限。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                lineHeight = 15.sp,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun CoreGrid(cores: List<CoreSnapshot>) {
    val groups = cores.groupBy { it.maxFrequencyKhz }.entries
        .sortedBy { it.key ?: Long.MAX_VALUE }
        .map { it.value }
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        groups.forEach { group ->
            if (groups.size > 1) {
                val maximum = group.firstOrNull()?.maxFrequencyKhz
                Text(
                    text = maximum?.let { "最高频率 ${formatFrequency(it)}" } ?: "其他核心",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                )
            }
            val columns = if (group.size <= 2) 2 else 3
            group.chunked(columns).forEach { rowCores ->
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    rowCores.forEach { core -> CoreTile(core, Modifier.weight(1f)) }
                    repeat(columns - rowCores.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun CoreTile(core: CoreSnapshot, modifier: Modifier = Modifier) {
    val usage = core.usage.valueOrNull()
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f),
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = "核 ${core.id}", fontSize = 10.sp, modifier = Modifier.weight(1f))
                Text(
                    text = usage?.let { "${it.oneDecimal()}%" } ?: core.usage.reasonOr("--"),
                    color = loadColor(usage),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.End,
                    maxLines = 2,
                )
            }
            Text(
                text = core.frequencyKhz.valueOrNull()?.let(::formatFrequency) ?: core.frequencyKhz.reasonOr("--"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                maxLines = 2,
                modifier = Modifier.padding(top = 3.dp, bottom = 5.dp),
            )
            UsageBar((usage ?: 0f) / 100f, loadColor(usage), Modifier.height(3.dp))
        }
    }
}

@Composable
private fun GpuCard(snapshot: MonitorSnapshot) {
    val gpu = snapshot.gpu
    val usage = gpu.usage.valueOrNull()
    IOSCard {
        CardHeader("GPU", gpu.driver ?: "通用驱动探测")
        MetricRow(
            label = "GPU 利用率",
            value = usage?.let { "${it.oneDecimal()}%" } ?: gpu.usage.reasonOr("--"),
            valueColor = loadColor(usage),
            prominent = true,
        )
        UsageBar((usage ?: 0f) / 100f, loadColor(usage))
        MetricRow(
            label = "GPU 频率",
            value = gpu.frequencyMHz.valueOrNull()?.let(::formatMegahertz) ?: gpu.frequencyMHz.reasonOr("--"),
        )
        if (usage == null) {
            Text(
                text = "Android 没有统一 GPU 占用接口。当前尝试 KGSL、Mali 与 devfreq 节点，读取失败时不生成估算值。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                lineHeight = 15.sp,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun MemoryCard(snapshot: MonitorSnapshot, history: List<Float>) {
    val memory = snapshot.memory
    IOSCard {
        CardHeader("物理内存", "${memory.usedPercent.oneDecimal()}% 已用")
        MetricRow(
            label = "已用 / 总量",
            value = "${formatBytes(memory.usedBytes)} / ${formatBytes(memory.totalBytes)}",
            valueColor = IOSOrange,
            prominent = true,
        )
        UsageBar(memory.usedPercent / 100f, IOSOrange)
        MetricRow("可用内存", formatBytes(memory.availableBytes))
        MetricRow(
            label = "本 App PSS",
            value = memory.appPssBytes.valueOrNull()?.let(::formatBytes) ?: memory.appPssBytes.reasonOr("--"),
            detail = "按比例分摊共享内存后的占用",
        )
        Sparkline(history, IOSOrange, "最近 ${history.size} 次内存占用趋势")
    }
}

@Composable
private fun BatteryCard(battery: BatterySnapshot, history: List<Float>) {
    val level = battery.level.valueOrNull()
    IOSCard {
        CardHeader("电量与供电", battery.status)
        MetricRow(
            label = "剩余电量",
            value = level?.let { "$it%" } ?: battery.level.reasonOr("--"),
            valueColor = IOSGreen,
            prominent = true,
        )
        UsageBar((level ?: 0) / 100f, IOSGreen)
        Sparkline(history, IOSGreen, "最近 ${history.size} 次电量趋势")
        MetricRow("系统健康状态", battery.systemHealth)
        MetricRow(
            "电池温度",
            battery.temperatureC.valueOrNull()?.let { "${it.oneDecimal()} °C" } ?: battery.temperatureC.reasonOr("--"),
        )
        MetricRow(
            "电压",
            battery.voltageV.valueOrNull()?.let { "${it.oneDecimal()} V" } ?: battery.voltageV.reasonOr("--"),
        )
        MetricRow(
            "瞬时电流",
            battery.currentMa.valueOrNull()?.let { "${it.oneDecimal()} mA" } ?: battery.currentMa.reasonOr("--"),
            detail = "保留厂商驱动返回的正负号",
        )
        MetricRow(
            "瞬时功率估算",
            battery.estimatedPowerW.valueOrNull()?.let { "${abs(it).oneDecimal()} W" }
                ?: battery.estimatedPowerW.reasonOr("--"),
        )
        MetricRow(
            "剩余电荷计数",
            battery.chargeCounterMah.valueOrNull()?.let { "$it mAh" } ?: battery.chargeCounterMah.reasonOr("--"),
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.surfaceVariant)
        MetricRow(
            label = "容量健康度估算",
            value = battery.estimatedHealthPercent?.let { "${it.oneDecimal()}%" } ?: "待估算",
            valueColor = healthColor(battery.estimatedHealthPercent),
            prominent = true,
            detail = battery.estimateNote,
        )
        MetricRow(
            "满充容量估算",
            battery.estimatedFullCapacityMah?.let { "${it.oneDecimal()} mAh" } ?: "样本不足",
        )
        MetricRow(
            "设计容量",
            battery.designCapacityMah?.let { "$it mAh" } ?: "未提供",
            detail = battery.designCapacitySource,
        )
        Text(
            text = "系统健康状态与容量健康度不是同一概念；估算值不能替代售后检测。",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 10.sp,
            lineHeight = 15.sp,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun DeviceCard(snapshot: MonitorSnapshot) {
    val storage = snapshot.storage
    IOSCard {
        CardHeader("存储", "${storage.usedPercent.oneDecimal()}% 已用")
        MetricRow("内部存储已用", formatBytes(storage.totalBytes - storage.freeBytes))
        UsageBar(storage.usedPercent / 100f, IOSBlue)
        MetricRow("内部存储可用", formatBytes(storage.freeBytes))
        MetricRow("存储总量", formatBytes(storage.totalBytes))
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.surfaceVariant)
        MetricRow(
            "全设备下载速度",
            snapshot.network.downloadBytesPerSecond.valueOrNull()?.let(::formatRate)
                ?: snapshot.network.downloadBytesPerSecond.reasonOr("--"),
        )
        MetricRow(
            "全设备上传速度",
            snapshot.network.uploadBytesPerSecond.valueOrNull()?.let(::formatRate)
                ?: snapshot.network.uploadBytesPerSecond.reasonOr("--"),
            detail = "由系统累计网络计数器计算，并非只统计本 App",
        )
        MetricRow("热状态", snapshot.device.thermalStatus)
        MetricRow("本次开机时长", formatDuration(snapshot.device.uptimeMillis))
        MetricRow("系统版本", snapshot.device.androidVersion)
    }
}

@Composable
private fun SettingsScreen(state: MonitorUiState, viewModel: MonitorViewModel) {
    val context = LocalContext.current
    val overlayAllowed = Settings.canDrawOverlays(context)
    val battery = state.snapshot?.battery
    var capacityInput by rememberSaveable { mutableStateOf("") }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(battery?.designCapacityMah, battery?.designCapacitySource) {
        capacityInput = battery?.designCapacityMah?.toString().orEmpty()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 16.dp,
            bottom = 112.dp,
        ),
    ) {
        item {
            Text("设置", fontSize = 34.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 20.dp))
            SectionTitle("采样")
        }
        item {
            IOSCard {
                Text("刷新间隔", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(12.dp))
                SegmentedControl(
                    options = listOf("1 秒", "2 秒", "5 秒"),
                    selectedIndex = MonitorViewModel.INTERVALS.indexOf(state.intervalSeconds).coerceAtLeast(0),
                    onSelected = { viewModel.setInterval(MonitorViewModel.INTERVALS[it]) },
                )
                Text(
                    text = "更长的间隔可降低监测耗电。无悬浮窗时退到后台停止采样；有悬浮窗时由常驻服务继续。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
        item { SectionTitle("全指标悬浮窗", Modifier.padding(top = 20.dp)) }
        item {
            IOSCard {
                Text("Scene 风格监测浮窗", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "四类浮窗独立开关、独立拖动；点按切换简要/详细，详细模式包含 App 内对应类别的全部指标。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 5.dp, bottom = 8.dp),
                )
                if (!overlayAllowed) {
                    Button(
                        onClick = {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}"),
                                )
                            )
                        },
                        shape = RoundedCornerShape(10.dp),
                    ) { Text("允许系统悬浮窗权限") }
                }
                OverlayKind.entries.forEach { kind ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text("${kind.title}浮窗", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text(
                                kind.description,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                            )
                        }
                        Switch(
                            checked = kind in state.overlayKinds,
                            onCheckedChange = { viewModel.setOverlayEnabled(kind, it) },
                            enabled = overlayAllowed,
                        )
                    }
                }
                Text(
                    text = if (overlayAllowed) state.overlayStatus else "授权后返回本页即可开启。后台刷新会显示常驻服务通知，并增加一定耗电。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.padding(top = 7.dp),
                )
            }
        }
        item { SectionTitle("ADB 增强", Modifier.padding(top = 20.dp)) }
        item {
            IOSCard {
                MetricRow("增强状态", state.adbStatus, valueColor = if (state.adbReady) IOSGreen else MaterialTheme.colorScheme.onSurface)
                Text(
                    text = "通过 Shizuku 的 ADB/Root 身份读取受限 GPU、每核频率及 /proc/stat 每核计数。只读，不修改系统设置。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                Button(
                    onClick = viewModel::requestAdbEnhancement,
                    enabled = !state.adbReady,
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(if (state.adbReady) "已连接" else "连接并授权")
                }
                Text(
                    text = "步骤：安装并启动 Shizuku → 返回本页授权。非 Root 设备重启后需重新启动 Shizuku；Android 11+ 也可使用无线调试。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
        item { SectionTitle("电池容量", Modifier.padding(top = 20.dp)) }
        item {
            IOSCard {
                OutlinedTextField(
                    value = capacityInput,
                    onValueChange = { input -> capacityInput = input.filter(Char::isDigit).take(5) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("原机设计容量（mAh）") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Text(
                    text = "可填写电池标称容量，不要填写典型容量之外的随意数值。留空则尝试使用系统电源配置。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = {
                            viewModel.setDesignCapacity(capacityInput.toIntOrNull())
                            focusManager.clearFocus()
                        },
                        enabled = capacityInput.toIntOrNull() in 500..30000,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("保存容量")
                    }
                    TextButton(onClick = {
                        viewModel.setDesignCapacity(null)
                        focusManager.clearFocus()
                    }) {
                        Text("恢复系统值")
                    }
                }
                TextButton(onClick = viewModel::resetBatteryEstimate) {
                    Text("清除估算样本", color = IOSRed)
                }
            }
        }
        item { SectionTitle("关于", Modifier.padding(top = 20.dp)) }
        item {
            IOSCard {
                MetricRow("应用", "脉搏 PulseMonitor")
                MetricRow("版本", "1.1.0")
                MetricRow("最低系统", "Android 8.0")
                MetricRow("网络权限", "未申请")
                MetricRow("数据", "仅在本机处理")
                Text(
                    text = "CPU 频率与 GPU 数据依赖厂商节点。普通模式无需 Root；ADB 增强可提高可读性，但仍受设备 SELinux 与驱动实现限制。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun loadColor(value: Float?): Color = when {
    value == null -> MaterialTheme.colorScheme.primary
    value >= 85f -> IOSRed
    value >= 60f -> IOSOrange
    else -> MaterialTheme.colorScheme.primary
}

@Composable
private fun healthColor(value: Float?): Color = when {
    value == null -> MaterialTheme.colorScheme.onSurfaceVariant
    value < 70f -> IOSRed
    value < 85f -> IOSOrange
    else -> IOSGreen
}

private fun <T> Reading<T>.valueOrNull(): T? = (this as? Reading.Value<T>)?.value

private fun Reading<*>.reasonOr(fallback: String): String {
    return (this as? Reading.Unavailable)?.reason ?: fallback
}
