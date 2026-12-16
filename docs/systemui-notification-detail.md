# 通知详情卡片

模块「系统组件 → 系统界面」中的「显示通知详情（小米）」沿用
`systemui/showNotificationDetail` 配置。长按通知后，在原模态窗口的父布局中添加详情 View，
不创建额外系统窗口。通知展开功能独立安装，不再依赖详情 UI 的初始化。

## 内容与样式

- 保留原字段：`channelId`、渠道名称 `channel`、显示包名 `pkg`、必要时的真实包名
  `realPkg` 和发送包名 `opPkg`、通知 `id`、`initialPid`、发布时间 `time`。
- 每行左侧显示对应的渠道、应用、包、编号、进程或时间图标，右侧提供复制按钮。
  标题为字段名，字段值显示一行并在过长时省略；复制保留完整值。
  字段名、字段值和行内图标统一使用「通知详情」标题的颜色，清除原行图标的浅色 tint。
- 时间值固定为两行：毫秒时间戳和本地时间 `yyyy-MM-dd HH:mm:ss.SSS`，不加括号。
- 复用 WLAN 详情的 `qs_detail_item_selectable` 行布局和文字样式，卡片背景交给
  `ModalDialogViewBinder`，沿用系统通知对话框的玻璃、模糊及混色参数。
  圆角使用 `notification_item_bg_radius`，独立设置轮廓，避免玻璃效果清除背景后失去圆角。
- 底部并排放置「复制全部」和「通知渠道」，创建系统的 `MiuiNotificationMenuItem`，
  交给 `NotificationMenuViewBinder` 按 `ModalMenu` 类型绑定材质，与原通知圆形按钮一致。
  「复制全部」包含所有字段名与完整值；「通知渠道」退出长按界面并打开该通知的渠道设置。

复制和滚动保持详情卡片打开。字段列表在可用高度内滚动，底部两个操作按钮保持可见。
仅卡片内容和按钮图标接收触摸，外层布局与按钮周围空白不拦截，点击空白仍由原生界面处理退出。
通知渠道使用 StatusBarNotification 的原始 `pkg` 和 UID，保留小米改写显示包名时的处理。

玻璃材质下，按系统通知对话框的做法，通过 `NotificationContextRepository.Companion.createDarkContext`
创建卡片和按钮，保证深浅色模式使用相同的文字、图标及玻璃样式。材质绑定器随 View 附着启动监听，
分离时自动停止；非玻璃材质也交给同一套系统逻辑处理。

## 定位与生命周期

`NotificationDetailHook` 在 `ModalWindowView.addRow` 后排队创建卡片。
每次绘制前，读取模态通知当前的位置、缩放及实际高度，并把原菜单的下边界计入占用范围。
避开状态栏、导航栏和刘海后，比较通知上方和原菜单下方的空白，选择空间更大的一侧，
保留 12dp 间距。卡片宽度跟随通知并限制在屏幕内，高度限制为所选侧的可用高度。

通知高度或动画位置变化时同步重新定位；关闭模态窗口、移除通知、关闭功能或卸载 Hook 时，
移除卡片及绘制监听。原生模态对话框出现时暂时隐藏卡片，避免遮挡确认操作。

深浅色切换时，原生 `ModalWindowView.onConfigurationChanged` 会移除并重建通知。
清理详情卡片时先隐藏并注销监听，再通过主线程队列移除 View；不要在配置分发期间
同步修改父布局的子 View 列表，否则 `ViewGroup.dispatchConfigurationChanged` 会因遍历到
空子项而崩溃。重建通知后的卡片仍使用更新后的原生资源。
可参照 [AOSP ViewGroup.java 第 1663–1669 行](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android16-release/core/java/android/view/ViewGroup.java#1663)
中的固定子项数量遍历；设备日志对应 `ViewGroup.java:1689`。

当前适配 SystemUI `17.03.260226.r`。原布局及方法来自设备 APK，SHA-256：
`6c6c11213ebce9513ab83ea268308007086e265abc4d1a45282b5f97daafa019`。

## 验证

单元测试覆盖上下空间选择、原菜单避让、超长列表限高、窄屏与安全边距，
以及真实包名、发送包名、时间两行显示和完整字段复制。
Release 构建和 5 项相关测试通过；安装并重启 SystemUI 后确认详情与通知展开 Hook 均加载成功。
用户已在设备上验收卡片交互与样式，包括玻璃材质、列表颜色和按钮周围空白点击退出。
延后移除卡片后，用户切换深浅色模式未再复现原来的崩溃。
