# 视频编号显示

模块 App → 哔哩哔哩「应用内设置」→ 视频工具 →「视频编号显示」，或从哔哩哔哩内的模块设置入口进入。
原「显示 AV 号」开关改为三个独立选项：

| 选项 | 行为 | JSON `videoIdMode` |
| --- | --- | --- |
| 显示 AV/BV 号 | 同时显示两个编号，分别可复制 | `avBv` |
| 显示 AV 号 | 使用 `AV{aid}`，保留原有功能的默认行为 | `av` |
| 显示 BV 号（不修改） | 保留宿主原有显示与复制行为 | `bv` |

修改后对新页面或后续标题渲染生效，无需重启，不主动刷新已经打开的页面。
旧 JSON 的 `showAv=true` 迁移为 `av`，`false` 迁移为 `bv`；
没有旧配置时仍默认 `av`。有效的新模式优先，之后保存只写 `videoIdMode`，不再写旧布尔开关。
配置存储、错误详情和热重载卸载沿用 BiliHandler 的设置实现。

最初的 AV 显示功能参考 BiliRoaming 的
[EnvHook](https://github.com/yujincheng08/BiliRoaming/blob/7c792dc8fea321ff6a308ce3424668f81019df58/app/src/main/java/me/iacn/biliroaming/hook/EnvHook.kt#L81)。
当前按宿主实际标题组件分别处理新旧界面，不修改简介中的视频链接识别。

## Theseus2

用 `AV`、`bv.pattern_rule_bv_only` 和 Compose 渲染签名定位标题渲染方法，
通过其 helper 读取当前 aid/BV，只处理与当前视频 BV 一致的元信息项。

AV 模式替换该项文案，长按复制沿用宿主。
双编号模式保留原 BV 项，用它的构造参数复制一个 AV 项，保留原复制标记和样式。
在当前标题首次构建元信息列表时，把 AV 项插在 BV 项前，之后不重复插入。
两项使用宿主分别生成的长按复制区域，折叠、展开和换行仍由宿主处理。
没有有效 aid 或 BV 时保留原文，不额外请求网络，也不执行 BV→AV 转换。

`CollectionsKt.build(List)` 的 Hook 只在当前标题渲染范围内处理刚刚创建的编号项。
范围用线程内栈记录，其他列表、嵌套渲染、读取失败和不同视频任务不会串用 ID。
清除标题调用方的已编译代码，避免 `build` 被内联后跳过列表处理。
BV 模式不读取 helper，也不修改元信息项和列表。

## Theseus

`com.bilibili.droid.BVCompat` 和 `kntr.base.utils.compat.BVCompat` 的静态
`String (String, String)` 方法接收调用方已格式化的 AV、BV 文案。
AV 模式继续选择第一个参数，兼容旧版标题和原有调用方。
双编号模式只在 `UgcIntroductionComponent` 更新编号的范围内返回 `AV… / BV…`，
其他选择器调用保留宿主结果，避免组合编号破坏分享链接。

旧版可能把编号从独立文本控件折叠进简介，原有回调会复制整个编号文本。
双编号模式记录当前标题回调对应的两段原始文案；复制这个组合编号时，
用原生弹窗列出 AV、BV 两个选项，选择后只把所选编号交给宿主原有复制方法。
编号在独立控件或简介中均可分别复制，其他简介文字不受影响。
关闭复制弹窗或销毁页面时清理生命周期回调。
对编号更新方法及复制调用方执行反优化，避免编译器内联绕过处理。

## 验证范围

`BiliHookConfigTest` 检查三种模式独立保存、旧开关迁移、新模式优先和其他配置不变。
`BiliAvIdTest` 检查 AV 文案、独立 AV/BV 项、原列表不变、只插入一次、BV 模式不读取数据、
嵌套渲染、读取失败和线程隔离。
`BiliApkCompatibilityTest` 用可选真实 APK 检查 9.19.0、9.25.0 的新旧标题及复制回调定位。
不随仓库分发 APK、临时脚本或反编译文件。

Debug、Release 构建及 JVM 测试通过，用户已安装测试并确认三种显示模式和分别复制可用。
