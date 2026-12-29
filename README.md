# 脉搏 PulseMonitor

一款 iOS 风格的 Android 实时性能监测应用。原生 Kotlin + Jetpack Compose，无广告、无账号、无联网权限，数据只在本机处理。

## 下载

前往 [Releases](https://github.com/lishihai949/PulseMonitor/releases)：

- `PulseMonitor-v1.0.0-debug.apk`：已使用 Android 调试证书签名，可直接安装测试。
- `PulseMonitor-v1.0.0-unsigned.apk`：未签名 Release 包，供使用个人证书重新签名。

最低支持 **Android 8.0（API 26）**。调试签名仅用于测试，正式分发请改用私有发布证书。

## 功能

| 分类 | 指标 |
| --- | --- |
| CPU | 整机占用、每核占用、每核实时频率、本 App 占用、核心离线与采样趋势 |
| GPU | 利用率、当前频率；支持 KGSL、Mali 与 devfreq 节点探测 |
| 内存 | 已用/可用/总量、占用趋势、本 App PSS |
| 电池 | 电量、充放电状态、系统健康状态、温度、电压、电流、瞬时功率、容量与健康度估算 |
| 设备 | 内部存储、全设备上下行速度、热状态、开机时长、SoC 与系统版本 |
| 设置 | 1/2/5 秒采样间隔、设计容量录入、估算样本重置、ADB 增强 |

核心数量按设备自动识别，不固定为 6 核。界面跟随系统深浅色，应用退到后台后停止采样。

## ADB 增强（可选）

普通模式可直接安装使用。若 GPU 或每核频率显示“未开放”，可使用 Shizuku 让本应用以 ADB shell 或 Root 身份读取相同的只读硬件节点：

1. 安装 [Shizuku](https://shizuku.rikka.app/)，按其官方指引导启动服务。
2. 打开「脉搏 → 设置 → ADB 增强 → 连接并授权」。
3. 状态显示“ADB 增强已连接”后，返回监测页。

非 Root 设备重启后通常需要重新启动 Shizuku；Android 11+ 可使用无线调试。ADB 权限仍受系统版本、SELinux 和厂商驱动限制，**不能保证所有设备都能读取 GPU 或频率**。连接失败时自动回退到普通模式。

## 数据口径与限制

- 读取失败的指标显示原因，不使用随机数或占用率伪造频率。
- GPU 没有统一公开的 Android 应用接口，能否读取取决于设备驱动节点及权限。
- GPU 频率仅读取已明确采用 Hz 单位的 KGSL/devfreq 节点，不猜测单位不明的厂商节点。
- 电池“系统健康状态”不是容量健康度。
- 容量估算需要同一充放电方向上至少 2% 的电量变化及有效电荷计数；多组结果取中位数。健康度 = 估算满充容量 ÷ 设计容量，仅供个人参考，不能替代售后检测。
- 瞬时功率由瞬时电流和电压计算，不等于一段时间内的平均功耗。
- 网络速度来自全设备累计计数器，并非只统计本应用。
- 本应用不执行 Root 修改、不更改 SELinux、不写入系统节点。

## 自行构建

要求：JDK 17、Android SDK 35、Gradle 8.9。

```bash
gradle :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease
```

输出目录：`app/build/outputs/apk/`。

## 技术

- Kotlin 2.0、Jetpack Compose、Material 3 自定义 iOS 风格组件
- Android 公开系统 API + Linux `/proc`、`/sys` 只读节点
- Shizuku UserService + AIDL（可选增强）
- SharedPreferences 保存采样设置与电池估算样本

## 许可

[MIT](LICENSE)。Shizuku API 由其原项目单独授权，本仓库不分发 Shizuku 应用。
