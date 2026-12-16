# 总是展开通知

模块「系统组件 → 系统界面」中的「总是展开通知」沿用 `alwaysExpandNotification` 开关，
通过 `systemui` 组 remote preferences 读取配置。

`SystemUIHandler.hookExpandNotification` 在通知列表的行查询展开状态时，
对支持展开内容的通知返回展开。通知内容、高度和操作按钮继续使用系统布局。
只处理根 View 属于 `NotificationShadeWindowView` 的行。

## 新版适配

当前设备 SystemUI `17.03.260226.r` 的 `ExpandableNotificationRow` 已将
`isExpanded()` 改名为 `isExpanded$1()`。旧代码仅按 `isExpanded` 安装 Hook，
没有匹配方法时也不报错，因此功能完全失效。

现在按方法名前缀及布尔返回值、参数签名查找原名和 R8 加后缀的入口，
安装前要求至少命中一个方法。支持展开的判断同样解析原名或 R8 后缀，
初始化日志会记录实际挂接的方法名。

当前样本中 `ExpandableNotificationRow.getIntrinsicHeightAosp`、
`NotificationContentView.calculateVisibleType` 和 `getVisualTypeForHeight`
都调用 `isExpanded$1`。小米的 `ExpandableNotificationRowInjector.getIntrinsicHeight`
继续调用 AOSP 高度计算，因此恢复这个判断即可同时恢复展开内容和对应高度。

样本 APK SHA-256：
`6c6c11213ebce9513ab83ea268308007086e265abc4d1a45282b5f97daafa019`。

Release 构建通过。安装并重启 SystemUI 后，设备日志确认实际挂接 `isExpanded$1`；
通知列表中的展开内容和按钮效果已由用户测试通过。
