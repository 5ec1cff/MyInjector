# 手机管家电池详细信息

在 LSPosed 中启用手机管家 `com.miui.securitycenter` 作用域，安装新模块后重启手机管家。
进入「省电与电池 → 电池保护／充电保护」，页面底部增加「电池详细信息」分组。
沿用手机管家现有的作用域管理方式，无需新增功能开关。

显示健康度、设计容量、实际满充容量、最大容量比例、循环次数、生产日期、首次使用日期、
温度、电压、电流、电池技术、充电状态、电池状态和预计充满时间。读取失败的项目显示「未知」。

## 实现方式

入口为 `MIUISecurityCenterHandler` 中的 `SecurityCenterBatteryInfo` 子 Hook。
在 `com.miui.powercenter.nightcharge.ChargeProtectFragment.onCreatePreferences(Bundle, String)`
执行后，使用宿主的 `miuix.preference.PreferenceCategory` 和 `TextPreference` 添加独立分组。
保留系统已有条目，也不拦截整个应用的 `removePreference`。

页面恢复时注册 `ACTION_BATTERY_CHANGED` 接收器，用电池广播刷新信息；暂停和销毁视图时注销，
销毁视图时清除对应的页面状态。从返回栈恢复时若只重建视图，会在恢复页面时重新绑定状态，
并复用同名条目，避免重复添加。
不依赖上游写死的 `ChargeProtectFragment$d` 类名和 `a()`、`b()` 方法，也不改变充电保护策略。

数据来源如下，候选数值通过有效性检查后才会使用：

| 信息 | 读取顺序 |
| --- | --- |
| 设计容量、实际满充容量 | DexKit 定位的宿主静态方法 → sysfs |
| 健康度 | `IMiCharge.getBatterySoh()` → BatteryManager 属性 10 → sysfs `soh` → 满充容量／设计容量 |
| 最大容量比例 | 满充容量／设计容量，四舍五入且最高显示 100% |
| 循环次数 | `IMiCharge.getBatteryCycleCount()` → 电池广播中的循环计数 → sysfs |
| 生产日期、首次使用日期 | 宿主静态方法 → BatteryManager 属性 7、8 → sysfs |
| 电压、温度、电池技术 | 电池广播 → sysfs |
| 电流 | `BATTERY_PROPERTY_CURRENT_NOW` → sysfs `current_now` |
| 充电状态、电池状态 | 电池广播的 `EXTRA_STATUS`、`EXTRA_HEALTH` |
| 预计充满时间 | `BatteryManager.computeChargeTimeRemaining()`，Android 9 起尝试读取 |

DexKit 分别用 `getBatteryChargeFull`、`charge_full_design`、`manufacturing_date`、
`first_usage_date` 定位无参数的公开静态方法，结果保存在 MyInjector 的反混淆缓存中。
接口独立查找，某个接口缺失不会阻止其他信息读取。
sysfs 查询 `battery`、`bms`、`mtk-gauge` 三个电源目录。
循环次数查询 `cycle_count`、`battery_cycle` 和 `cycles`，广播接受
`android.os.extra.CYCLE_COUNT` 和厂商的 `cycle_count`。

容量按 µAh 读取，除以 1000 显示 mAh。电流按 µA 读取，即使绝对值低于 10000 也除以 1000，
保留最多一位小数；电压广播使用 mV，sysfs `voltage_now` 从 µV 换算为 mV。
日期接口的 `yyyyMMdd` 会经过严格日历检查，框架日期属性则按 Unix 秒数转换为本地日期。

## 上游来源与修正

改编自 HyperCeiler 提交
[`208136a99828f634c93294ccddf18762579eb070`](https://github.com/ReChronoRain/HyperCeiler/tree/208136a99828f634c93294ccddf18762579eb070)：

- [`BatteryHealth.kt` 第 119 行起](https://github.com/ReChronoRain/HyperCeiler/blob/208136a99828f634c93294ccddf18762579eb070/library/libhook/src/main/java/com/sevtinge/hyperceiler/libhook/rules/securitycenter/battery/BatteryHealth.kt#L119)：健康度接口、sysfs 和容量比例。
- [`MoreBatteryInfoNew.kt` 第 98 行起](https://github.com/ReChronoRain/HyperCeiler/blob/208136a99828f634c93294ccddf18762579eb070/library/libhook/src/main/java/com/sevtinge/hyperceiler/libhook/rules/securitycenter/battery/MoreBatteryInfoNew.kt#L98)：容量定位；第 877 行起为容量读取和换算。
- 上游第 1154 行把 `getIntProperty(10)` 当作循环次数。根据
  [AOSP Android 16 `BatteryManager.java` 第 489 行](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android16-release/core/java/android/os/BatteryManager.java#489)，
  属性 10 是 `BATTERY_PROPERTY_STATE_OF_HEALTH`。移植后只将该属性用于健康度。
- 上游容量方法返回 `-1` 或 `0` 时不会继续尝试 sysfs；移植后先检查有效性再选择后续来源。
- 不沿用缺失数据时显示 `Li-poly`、`Discharging`、`Normal`、`0 mA`、`0 min` 的默认值，
  也不把 sysfs 的 `capacity_level` 当作电池健康状态。

上游版权声明与 AGPL-3.0-or-later 许可信息见代码头及 `THIRD_PARTY_NOTICES.md`，
许可证原文保存于 `licenses/LICENSE.HyperCeiler`。

## 验证与限制

已构建 Debug APK，并通过 6 项数据读取测试和 1 项真实 APK 兼容性测试，均未跳过：

- 安全中心 `12.8.1-260816.0.1`（versionCode `40001281`）。
- 从连接设备只读提取的安全中心 `13.8.0-261020.0.1`（versionCode `40001380`）。
- 两份样本均唯一定位到四个容量／日期接口，并确认页面入口、分组构造函数和 `setText(String)` 存在。
- 数据测试覆盖健康度与循环次数分离、合法零循环、无效容量继续读取 sysfs、
  设备健康度与容量比例不同、联发科节点、缺失数据和无效日期。

可选 APK 测试按上述版本顺序提供 `SECURITY_CENTER_APKS`，用路径分隔符连接，
同时用 `DEXKIT_HOST_LIBRARY` 指定主机版 DexKit JNI：

```sh
./gradlew :app:testDebugUnitTest --tests 'io.github.a13e300.myinjector.battery.*' :app:assembleDebug
```

用户已在安全中心 13.8.0 的真机上安装并确认新增信息可见。
只读探针确认该设备的 `getBatterySoh()` 和 `fg1_soh` 均为 94，系统 UI 健康度为 98，
满充容量为 7292 mAh、设计容量为 7500 mAh、循环次数为 176。
系统页面读取 `Settings.Secure` 中的 `pc_sec_user0_ui_soh`，由宿主根据历史 SOH 和循环次数
平滑更新，因此可以与模块读取的接口 SOH 不同；当前模块条目的「电池健康度」指接口 SOH。
广播刷新、返回栈恢复、旋转屏幕和接收器清理尚未完成专项实机验证。

「实际满充容量」是系统／电量计报告的当前满充容量估计值，不是本模块执行充放电实测得到的结果。
健康度接口值可以与满充容量比例不同，因此分别展示；不对双电芯容量进行猜测或自动倍乘。
Hook 不改变应用 UID 或 SELinux 权限，sysfs 不可读、厂商接口缺失或驱动未提供数据时保持未知。
