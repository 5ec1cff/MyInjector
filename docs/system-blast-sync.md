# 隐藏窗口的 BLAST 同步修复

系统框架中的 `fixSync` 开关用于避免隐藏的非 Activity 窗口使深色模式切换等待两秒，
覆盖无障碍叠加层、普通悬浮窗及其子窗口。
Android 15 和 Android 17 均可复现，Android 17 没有移除原有 hook 所用的同步检查。
更新模块后，如果 system_server 仍运行旧模块且配置没有送达，需要先执行系统框架热更新。

## 原因

同一个无障碍服务在同一显示器上的叠加层默认共用一个 `WindowToken`，类型为
`TYPE_ACCESSIBILITY_OVERLAY`（2032）。如果其中一个窗口可见，另一个仍保留在 WMS 中但
View 已设为 `GONE` 或 `INVISIBLE`，切换深色模式会触发以下流程：

1. 显示区域的配置发生变化，系统因可见窗口将整个 token 加入同步组。
2. 同步准备递归到 token 的所有子窗口，将隐藏窗口也设为 `WAITING_FOR_DRAW`。
3. `isVisibleRequested()` 没有检查这个窗口自身的 `mViewVisibility`，隐藏叠加层仍可能返回 `true`。
4. 隐藏窗口已无 Surface，`updateResizingWindowIfNeeded()` 提前返回，无法通过重绘完成同步。
5. 同步组一直等待，直到配置变更转场的 2000 ms 超时后才提交事务。

因此，单独一个可见叠加层不一定触发问题；本次最小复现需要同一 token 下同时存在可见、隐藏窗口。
这个问题不局限于无障碍窗口。普通 `TYPE_APPLICATION_OVERLAY`（2038）悬浮窗下面保留
隐藏的 `TYPE_APPLICATION_PANEL`（1000）子窗口时，也会因共用 token 触发相同超时。
无障碍服务默认复用 token，因此更容易出现这种组合；普通悬浮窗使用独立 token 时，
隐藏的顶层窗口一般不会被另一个可见窗口带入同步。
日志中的 `Unfinished container: WindowToken{... type=2032 ...}` 指向整个 token，
不能据此判断究竟是哪一个子窗口没有完成绘制。

`AccessibilityManagerService: wait for adding window timeout` 是另一个 500 ms 的异步事件等待：
应用已发出窗口状态事件，但无障碍窗口列表中还没有相应窗口。它不能代替 BLAST 日志定位阻塞者，
`dumpsys accessibility` 中的窗口 ID 和标题也不是 BLAST 等待窗口的直接证据。
本次最小复现出现了 BLAST 超时，没有出现这个无障碍事件告警。

## 实现方式与边界

在 `WindowState.isSyncFinished` 执行前，仅对
`mActivityRecord == null && mViewVisibility != View.VISIBLE` 返回 `true`。
采用原始实现的判断条件：检查窗口是否属于 Activity，以及客户端是否已隐藏整个窗口，
不按窗口类型枚举。因此无障碍叠加层、普通悬浮窗及其子窗口均可覆盖。
此前按 `getBaseType() == TYPE_ACCESSIBILITY_OVERLAY` 收窄范围，只修复了无障碍场景，
遗漏了已复现的 2038 悬浮窗子窗口问题；直接检查自身 `mAttrs.type` 还会遗漏子窗口。

Activity 主窗口和 starting window 的显示由生命周期驱动，不能仅因客户端暂时不可见就跳过等待。
Activity 附属的隐藏 Dialog 等窗口，系统已在 `WindowState.prepareSync()` 中单独处理。
本功能保留这些原生流程，不跳过任何关联了 `ActivityRecord` 的窗口。
Activity 内部的某个内容 View 设为 `GONE` 也不等于整个窗口不可见：DecorView 仍可绘制一帧。

保留这几个行为：

- `GONE` 和 `INVISIBLE` 都跳过等待；两者均已复现超时。
- 可见叠加层沿用系统同步流程，仍需等待绘制。
- 不写入 `mSyncState`，不调用 `finishDrawing()` 或提前清理同步组。窗口若在同步结束前重新可见，
  后续检查仍可等待它绘制，事务合并与清理由系统完成。
- 不使用“没有 Surface”作为单独的跳过条件，避免放过刚加入、即将显示的窗口。
- 不修改 `isVisibleRequested()`，避免改变焦点、配置分发等其他流程。
- 不修改同步超时，也不跳过整个 token，以免遗漏其中可见窗口的绘制。

`hookAllBefore` 按方法名覆盖重载，不依赖参数个数；Android 15 和 Android 17 的相应方法
都接收 `BLASTSyncEngine.SyncGroup`。本次没有发现需要反优化调用方的证据，未增加反优化。

## 验证

使用独立启动的官方 Google APIs x86_64 模拟器，最小无障碍服务创建两个叠加层，
再执行 `cmd uimode night yes/no`。耗时取 WMS `Finish Transition` 日志中的 `sent`，
即从创建转场到将其发送给 Shell 的时间，不是 shell 命令返回时间，也不包括转场动画结束时间。

| 环境与条件 | 转场发送等待 | BLAST 超时 |
| --- | --- | --- |
| Android 15，可见叠加层 + 隐藏叠加层 | 约 2003 ms | 有 |
| Android 17，可见叠加层 + 隐藏叠加层 | 约 2003 ms | 有 |
| Android 17，两窗口均可见 | 约 82 ms | 无 |
| Android 17，旧 hook 条件，隐藏叠加层为 GONE / INVISIBLE | 71–86 ms | 无 |
| Android 17，仅按无障碍 base type 判断，隐藏叠加层为 GONE / INVISIBLE | 43–95 ms | 无 |
| Android 17，可见叠加层 + 隐藏的 TYPE_APPLICATION_PANEL 子窗口，按 base type 判断 | 41–82 ms | 无 |
| Android 17，可见叠加层绘制刻意延迟 700 ms，启用修复 | 约 700 ms | 无，仍等待绘制 |
| Android 17，同步期间将隐藏叠加层重新显示，绘制延迟 700 ms | 约 700 ms | 无，重新等待该窗口 |
| Android 17，撤销 hook 条件后再切换 | 约 2004 ms | 恢复 |

子窗口实验中，自身 `type=1000`、`baseType=2032`；只按自身 `mAttrs.type` 筛选时仍等待约
2003 ms，改用 `getBaseType()` 后才解除等待。隐藏窗口被跳过时仍处于 `WAITING_FOR_DRAW`，
没有被 hook 改写成已绘制状态。在同步期间重新显示它，检查结果依次为：隐藏时返回 `true`、
显示但尚未绘制时返回 `false`、完成绘制后返回 `true`。

补测普通悬浮窗与 Activity，未启用修复时：

| 场景 | 转场发送等待 | BLAST 超时 |
| --- | --- | --- |
| 两个普通悬浮窗使用独立 token，一个可见、一个 GONE | 118 ms | 无 |
| 普通悬浮窗可见，子窗口 GONE 且无 Surface | 2002 ms | 有，token 类型为 2038 |
| 将上述子窗口重新显示 | 91 ms | 无 |
| Activity 正常显示 | 35 ms | 无 |
| Activity 内容 View 设为 GONE，DecorView 仍可见 | 44 ms | 无 |
| Activity 保留隐藏 Dialog | 50 ms | 无 |

恢复非 Activity 判断后，在独立模拟器中注入相同条件进行对照：

| 场景 | 关闭修复 | 开启修复 |
| --- | --- | --- |
| 可见普通悬浮窗 + GONE 子窗口 | 2004 ms，超时 | 52 ms，无超时 |
| 可见无障碍叠加层 + GONE 窗口 | 2004 ms，超时 | 54 ms，无超时 |
| 可见无障碍叠加层 + INVISIBLE 窗口 | 已复现约 2000 ms 超时 | 57 ms，无超时 |
| 同步中重新显示普通悬浮窗子窗口，绘制延迟 700 ms | — | 715 ms，重新等待绘制 |
| Activity 绘制延迟 700 ms | — | 699 ms，仍等待 Activity |

采样中关联了 Activity 的窗口没有被 hook 跳过；隐藏的非 Activity 窗口被跳过时，
`mSyncState` 保持原值。普通悬浮窗子窗口重新显示后，检查恢复为等待绘制。

模拟器构建：

- Android 15：`AE3A.240806.043 / 12960925`。
- Android 17：`CE2A.260420.019 / 15611780`；从镜像提取的 `services.jar` 也核对了同步检查方法。

## fooView 实机窗口分析

在 Xiaomi popsicle 的 Android 17 / SDK 37、`OS4.0.8.0.XPBCNXM` 上，
通过 adb 只读检查 `dumpsys window windows`、`dumpsys accessibility` 和 logcat。
检查时的无障碍叠加层均来自 fooView 1.7.0（`com.fooview.android.fooview`），
无障碍服务为 `com.fooview.android.fooview.fvprocess.FooAccessibilityServiceAdv`，
窗口所属进程为 `com.fooview.android.fooview:fv`。

fooView 保留了 5 个 `TYPE_ACCESSIBILITY_OVERLAY` 窗口，共用
`WindowToken{8f2d1b8 type=2032 android.os.Binder@fb5762a}`：

| WMS 窗口标识 | View 可见性 | Surface | 保存的 frame（物理像素） |
| --- | --- | --- | --- |
| `3263af3` | `GONE`（0x8） | 无 | `[1140,1040][1200,1248]` |
| `aa35f67` | `GONE`（0x8） | 无 | `[-86,1036][131,1253]` |
| `67cc974` | `VISIBLE`（0x0） | 有 | `[-45,1036][0,1081]` |
| `15ff5f1` | `VISIBLE`（0x0） | 有 | `[1070,1036][1287,1253]` |
| `132d45f` | `VISIBLE`（0x0） | 有 | `[0,1040][60,1248]` |

前两个窗口正好符合前述问题条件：View 已隐藏且没有 Surface，却仍与可见窗口共用 token。
可见窗口使整个 token 参与配置变更同步时，它们就是 `fixSync` 应跳过等待的对象。
这说明 fooView 保留隐藏叠加层的方式可以触发该 WMS 同步问题。

## 源码依据

以下行号固定在 AOSP `android-17.0.0_r1`，避免使用不能代表 Android 17 的旧 `main` 分支：

- [AbstractAccessibilityServiceConnection.java:1684](https://android.googlesource.com/platform/frameworks/base/+/android-17.0.0_r1/services/accessibility/java/com/android/server/accessibility/AbstractAccessibilityServiceConnection.java#1684)：每个显示器的服务叠加层 token。
- [AccessibilityService.java:3439](https://android.googlesource.com/platform/frameworks/base/+/android-17.0.0_r1/core/java/android/accessibilityservice/AccessibilityService.java#3439)：为叠加层 Context 设置默认 token。
- [TransitionController.java:1118](https://android.googlesource.com/platform/frameworks/base/+/android-17.0.0_r1/services/core/java/com/android/server/wm/TransitionController.java#1118)：可见非 Activity 窗口按 token 加入同步。
- [WindowContainer.java:3454](https://android.googlesource.com/platform/frameworks/base/+/android-17.0.0_r1/services/core/java/com/android/server/wm/WindowContainer.java#3454)：递归准备所有子窗口。
- [WindowManagerService.java:1775](https://android.googlesource.com/platform/frameworks/base/+/android-17.0.0_r1/services/core/java/com/android/server/wm/WindowManagerService.java#1775)：子窗口沿用父 token，普通顶层窗口的 token 分配。
- [WindowState.java:5967](https://android.googlesource.com/platform/frameworks/base/+/android-17.0.0_r1/services/core/java/com/android/server/wm/WindowState.java#5967)：窗口进入等待绘制状态。
- [WindowState.java:5978](https://android.googlesource.com/platform/frameworks/base/+/android-17.0.0_r1/services/core/java/com/android/server/wm/WindowState.java#5978)：隐藏的 Activity 附属窗口跳过等待，主窗口和 starting window 保留等待。
- [WindowState.java:1829](https://android.googlesource.com/platform/frameworks/base/+/android-17.0.0_r1/services/core/java/com/android/server/wm/WindowState.java#1829)、[1881](https://android.googlesource.com/platform/frameworks/base/+/android-17.0.0_r1/services/core/java/com/android/server/wm/WindowState.java#1881)：请求可见性的计算不检查自身 View 可见性。
- [WindowState.java:1480](https://android.googlesource.com/platform/frameworks/base/+/android-17.0.0_r1/services/core/java/com/android/server/wm/WindowState.java#1480)：没有 Surface 时跳过重绘通知路径。
- [WindowState.java:6017](https://android.googlesource.com/platform/frameworks/base/+/android-17.0.0_r1/services/core/java/com/android/server/wm/WindowState.java#6017)、[WindowContainer.java:3515](https://android.googlesource.com/platform/frameworks/base/+/android-17.0.0_r1/services/core/java/com/android/server/wm/WindowContainer.java#3515)：同步完成判断。
- [TransitionController.java:124](https://android.googlesource.com/platform/frameworks/base/+/android-17.0.0_r1/services/core/java/com/android/server/wm/TransitionController.java#124)、[446](https://android.googlesource.com/platform/frameworks/base/+/android-17.0.0_r1/services/core/java/com/android/server/wm/TransitionController.java#446)：配置变更转场的 2000 ms 超时。
- [AccessibilityManagerService.java:281](https://android.googlesource.com/platform/frameworks/base/+/android-17.0.0_r1/services/accessibility/java/com/android/server/accessibility/AccessibilityManagerService.java#281)、[7319](https://android.googlesource.com/platform/frameworks/base/+/android-17.0.0_r1/services/accessibility/java/com/android/server/accessibility/AccessibilityManagerService.java#7319)：500 ms 窗口状态事件等待。
