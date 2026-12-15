# 小窗透明

在模块「系统组件 → 系统界面」开启「小窗透明」，作用域为 `com.android.systemui`。
首次安装后重启系统界面；之后开关可通过 `systemui` 组 remote preferences 热更新。

普通小窗的三点菜单下方增加一张居中的圆角卡片，滑条实时调节 10%–100% 不透明度，
右侧显示百分比。卡片复用 WMShell 原菜单的模糊／背景处理，滑条使用原选中状态的蓝色，
同时保留原按钮、菜单动画和窗口模式切换回调。

数值只保存在 SystemUI 内存中，按 taskId 和窗口 token 关联本次窗口，不按应用保存。
关闭窗口、转全屏或分屏、关闭模块功能时丢弃数值。贴边模式暂时停用透明度叠加，
保留贴边图标的原有透明度，恢复普通或迷你小窗时继续使用此前数值。

## 实现

- `FreeformOpacityHook` 拦截 `MiuiDecorationDot.addWindow`，把原菜单和滑条卡片放进
  同一个 ViewHost，扩大图层裁切和触摸区域。卡片各自裁圆角，避免父图层把第二行裁掉。
- 在当前小窗的任务 leash 上叠加透明度。SystemUI 内的
  `SurfaceControl.Transaction.setAlpha` 保留原 alpha，再乘窗口设置，因此系统淡入、淡出仍有效。
- WMShell 会复制 SurfaceControl 对象，按 `getLayerId()` 匹配同一图层，而非比较 Java 对象。
- 跟踪 `MiuiFreeformModeTaskInfo.setMode` 和模式通知，进入贴边时恢复原 alpha；
  跟踪任务变化、任务移除和转全屏／分屏入口，清理本次窗口的设置。
- Shell 过渡的结束事务可能在贴边状态下已写入 alpha=1。在 `Transitions.onFinish`
  合并、提交结束事务后，对参与这次过渡且仍存在的小窗重新应用数值，覆盖被合并的还原过渡。
  不能只在模式变化时恢复，否则会被稍后提交的结束事务改回不透明。
- 关闭功能或卸载 Hook 时收起已注入菜单、恢复原 alpha，并清除内存状态。

当前适配样本：Android 17 / `OS4.0.8.0.XPBCNXM` 的
`/system_ext/framework/Miui-WindowManager-Shell.jar`，SHA-256 为
`ef6142eb242117ce9476654f2fbb76f6e7604204979d8de92d008a89b1619979`。
资源来自 `com.android.wm.shell`，按钮蓝色读取 `caption_selected_color` 的不透明 RGB。
原实现的分析材料位于 `Documents/Codex/scratch/MyInjectorPriv/freeform-caption-menu/`。

## 验证

单元测试覆盖取值范围、叠加原淡出动画、普通／迷你小窗、两种贴边模式、
离开小窗后重置、窗口间独立，以及模块开关的配置和设置入口。
Release 构建及上述 8 项相关测试通过，安装后已从设备日志确认 Hook 加载成功。
已由用户在当前设备测试通过，包括贴边还原后自动恢复此前设置的透明度。
