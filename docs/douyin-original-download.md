# 抖音视频与图文无水印下载

分析样本为抖音 41.2.0（410201）和 41.4.0（410401）。`DouyinOriginalDownload` 在主进程加载，默认启用，可在应用内 [MyInjector 设置](douyin-settings.md) 关闭。沿用原生下载、重试和相册写入流程，也适用于长按菜单强制保存。

## 原生地址的区别

图文使用 `ImageUrlStruct`，与普通评论图片的 `CommentImageStruct.origin_url` 是不同模型。

- `downloadUrlList`：普通下载分支使用的地址，可能已包含水印。
- `watermarkFreeDownloadUrlList`：明确提供的无水印下载地址。
- `urlList`：图片源地址。原生无水印分支在无水印下载列表为空时使用它。

静态图任务 `X.1SvB` 在构造时选择下载列表，`X.1SvG.LIZ(AbsTask, X.1SvZ)` 还会从 `downloadUrlList` 读取备用地址。只替换首个链接，重试仍可能下载到带水印版本。静态图保存最终直接复制下载文件。

视频模型没有同义的 `originUrl` 字段，原生保存主要区分以下地址：

- `play_addr`：播放源。
- `download_addr`：下载源，`has_watermark` 为真时原生会选择它。
- `download_suffix_logo_addr`：带片尾标识的下载源，由 `has_download_suffix_logo_addr` 控制。
- `misc_download_addrs`：JSON 格式的其他下载地址，某些分支会优先采用。

视频不只有服务端水印：`X.1Sir.LIZ(boolean)` 选择地址和合成标记，下载后的 `X.1Sis.LIZ()` 读取三个标记，决定直接保存还是调用 `IWaterMarkService` 合成水印及片尾。因此仅替换 URL 不足以覆盖本地水印。

## 实现方式

图文在原生下载调度器 `X.1Sv6.LIZIZ(Context, List, X.1Sh5, X.1Sgt, Aweme)` 接收图片列表时，为每张有无水印源的图片创建副本。优先取 `watermarkFreeDownloadUrlList`，为空则取 `urlList`；副本中的 `downloadUrlList` 和 `watermarkFreeDownloadUrlList` 都改用该列表。这样主地址、备用地址和新旧下载实现使用同一资源，保留原生选择图片和动态内容类型的判断。

视频在异步状态检查完成后、准备下载的 `X.1Sir.LIZ(boolean)` 中读取原生播放源，并创建视频模型副本。副本把下载地址指向播放源，清除带水印、片尾地址选择标记及其他下载地址。仅在本次准备调用期间，让当前作品的 `getVideo()` 返回这个副本；原生随后持有选择好的播放源，异步下载与重试仍使用它，页面上的作品模型保持原值。

为对应下载器记录已使用原始资源。在下载后的处理入口清除原生三个合成标记，继续走原生直接保存分支。没有自行转码、缩放或重新压缩。这里使用的是接口已提供的无水印资源，无法还原上传前的文件，也不能移除作者已经写进画面里的水印。

混淆定位使用下载器构造日志、视频合成错误日志及字段读写关系，不固定 `X.1Sir` 等混淆类名。视频字段按 `SerializedName` 查找，图片字段保留原名称。未提供无水印资源时保留原生行为，不生成或猜测 CDN 地址。

41.4.0 把图文调度器的构造过程内联到了外部 `X.1Oze.run()`，其中仍有 `SerialScheduler_<init>_mHandler` 日志，但日志所在类已不是调度器。定位改用取消任务方法中的 `the running multi pic task is canceled, cur duration is `，再按参数签名查找同类的图文下载方法；在 41.2.0 和 41.4.0 中分别对应 `X.1Sv6.LIZIZ(...)` 和 `X.1Ozm.LIZIZ(...)`。

## 保存成功后延迟提示失败

`X.1Sir.LIZ(boolean)` 在启动视频下载后设置两个延时消息：消息 1 在 30 秒后更新进度对话框，消息 2 在 60 秒后检查下载进度。`ATHandlerS635S0100000_35.handleMessage(Message)` 的下载器分支处理消息 2 时，只要进度字段 `LJJIJLIJ` 仍为 0，就调用失败收尾 `X.1Sip.LJIIJJI()`，没有检查文件是否已经保存成功。

原生成功收尾 `X.1Sip.LJIILIIL(Boolean)` 只清除消息 1。快速下载或缓存命中时可能没有进度回调，导致消息 2 残留，保存成功后仍出现“下载失败，请稍后重试”。

对使用无水印资源的下载器，在原生成功收尾返回后记录完成状态，并通过原生 `QmiHandler.removeMessages2` 清除消息 1 和 2。下载准备方法返回时也检查完成状态，处理成功回调早于设置延时消息的顺序。只有进入原生成功分支后才清理这些消息，实际下载失败和下载进行中的超时处理保持原逻辑。

## 保存按钮显示视频大小

`DouyinVideoSize` 读取视频 `play_addr` 中 `UrlModel.size` 的字节数，通过系统 `Formatter.formatShortFileSize` 格式化。无水印保存正是使用这个播放源，因此不读取带水印 `download_addr` 的大小，不请求 CDN 或分享 API。

视频的长按菜单由 `LppDownloadModule` 和 `LPPSaveVideoModule` 分别处理他人及自己的作品，创建视图后在原标题后追加大小，保留强制保存标记。分享菜单覆盖 `DownloadAction.setLabel(TextView)` 和 `labelText()` 两种标题接口，在原名称下一行显示大小。`DownloadAction` 通过 `execute(Context, SharePackage)` 中的固定日志定位，不固定混淆类名。

功能有独立的「显示视频大小」开关，默认启用，安装和运行时异常接入 Hook 错误汇报。为确保大小对应当前保存源，只有无水印保存开启且未记录该功能的 Hook 错误时显示；图片、直播、缺少播放地址或大小非正数时保持原名称。关闭无水印保存后，原生可能选择其他下载源，此时不显示播放源大小。显示值来自模型，可作文件大小参考，最终以实际保存文件为准。

按用户要求只编译 APK，不执行自动测试、安装或设备交互测试。
