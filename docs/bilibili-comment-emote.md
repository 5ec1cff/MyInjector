# 显示评论表情包 ID

在「MyInjector 设置 → 分享与评论」中增加「显示评论表情包 ID」，JSON 键为
`showCommentEmotePackageId`，默认开启。修改后对下次打开的表情预览弹窗生效，无需重启。
安装和运行错误归入该开关的 Hook 错误汇报。

点击评论中的表情后，在原弹窗文字后增加一个空格及英文括号中的包 ID，例如
`[测试表情] (12345)`。优先保留宿主显示的跳转标题，没有跳转标题时使用表情文本。
没有有效包 ID（值为 0 或负数）或没有文本时保持原样。文字允许换行，避免较长名称或 ID 被单行省略。

评论 API 的 `packageId` 已保存在 `kntr.common.comment.richtext` 的表情模型中。
通过 DexKit 定位 `EmotePreviewContent`，并按模型 `toString()` 的读取顺序定位
`packageId`、`text`、`jumpTitle` 字段，不在生产代码中写死混淆字段名，也不依赖 Compose 源码行号。
本功能覆盖该评论组件的表情预览，不处理动态正文及输入框表情选择面板。

只在当前评论表情弹窗绘制期间改写对应的 `BasicText` 参数，不修改表情模型、评论正文、
正常复制内容和点击跳转地址，不增加网络请求。嵌套、禁用或读取失败时不会使用外层弹窗的包 ID，
离开绘制作用域后清理线程状态。

`BiliCommentEmoteTest` 检查显示格式、换行参数、无效 ID、开关、嵌套、失败清理及线程隔离。
`BiliCommentEmoteApkTest` 可用 `BILI_925_APK` 与 `BILI_NEW_SHARE_APK` 分别检查真实
9.25.0 和 9.19.0 的弹窗入口、包 ID 和文本字段及原生文字绘制路径。

相关测试 54 项通过，6 项因缺少其他外部样本跳过，Debug、Release 构建成功。
用户已安装验证，反馈功能可用。
