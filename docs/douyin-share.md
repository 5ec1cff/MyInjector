# 抖音视频与图文增强分享

适配分析样本为抖音 41.2.0（410201）。在主进程的 `DouyinHandler` 中加载，默认启用，可在应用内 [MyInjector 设置](douyin-settings.md) 关闭。

## 行为

视频分享菜单点击“复制链接”后，剪贴板纯文本按以下顺序组成：

```text
@作者昵称 的作品
完整视频文案
https://www.douyin.com/share/video/视频ID
```

图文的标题行：有标题时为 `@作者昵称：标题`，否则为 `@作者昵称 的图文作品`；原始链接使用 `https://www.douyin.com/share/note/作品ID`。

链接路径包含 `/share`，匹配抖音原生 `AppLinkHandler` 的接收规则，便于从其他应用直接打开对应作品。纯文本末尾和 HTML 标题中的链接使用同一地址。

作者和文案来自本地 `Aweme.author.nickname`、`Aweme.desc`，链接直接由 `Aweme.aid` 生成，不使用 `ShareInfo.shareUrl` 或分享文案，不请求分享 API，不生成或解析短链接，因此不会携带分享追踪参数。文案保留全部内容和换行，不截断，也不增加长按操作。

通过 `ClipData.newHtmlText` 一次写入纯文本和 HTML。HTML 标题使用 `<b><a href="作品原始链接">标题行</a></b>`，保留粗体并链接到该作品。文案放入引用块并保留换行，HTML 末尾不再单独附加原始链接；纯文本仍保留末尾链接。标题和文案均做 HTML 转义。

## 实现

通过 DexKit 定位同时包含 `LinkSharePlatformAction`、`source_url_empty` 的 `execute(Context, SharePackage)`，在整个链接生成流程开始前拦截。41.2.0 对应 `X.1SYk.execute`，旧菜单的 `X.1TLA.execute`、复制渠道 `X.1BaQ.LIZ`，以及新菜单 `CopyLinkFunction` 都进入这一执行入口。`LinkChannelPresenter` 在该方法返回后处理面板收尾。

分享对象保存的 `Aweme` 字段通过 `VideoShareLinkParams` 对它的读取关系定位，41.2.0 对应 `X.1SYv.a`。处理持有该模型的可播放视频，以及 `isImage()`、`isMultiImage()` 标记的图文作品，直播保留原流程。对于已识别的作品，复制失败时提示错误，不回退到分享 API。

图文标题与正文通过原生图文页面的文本方法读取。以 `TitleTextPresenter` 和 `TitleDescTextPresenter` 的调用关系定位，41.2.0 对应 `X.0gb3.LJ(Aweme)` 和 `X.0gb3.LIZ(Aweme)`。标题是 `desc` 中 `textExtra.type == 7` 标记的范围，不使用 `Aweme.title`、`itemTitle` 或 `previewTitle` 猜测标题。正文按原生规则从标题或 `type == 8` 分隔符之后读取，避免标题重复；没有标题时保留完整 `desc`。

分析时检查了复制入口曝光回调 `VideoShareLinkParams.LJI`，样本中仅记录曝光事件，不请求分享链接。模块拦截复制执行，不拦截整个应用的其他网络请求。

## 构建与验证

按用户要求仅编译 APK，不执行自动测试或设备交互测试。验收时可检查视频、有标题和无标题图文、长文案、多行文案及包含 HTML 特殊字符的文案；纯文本粘贴应包含标题行、全部正文和原始链接，富文本粘贴应保留换行和加粗的标题链接，末尾没有重复链接。
