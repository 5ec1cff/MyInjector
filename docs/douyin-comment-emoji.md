# 抖音评论图片与表情

在抖音 `com.ss.android.ugc.aweme` 的主进程加载 `DouyinHandler`。功能默认启用，可在应用内 [MyInjector 设置](douyin-settings.md) 独立控制评论表情预览和普通评论原图保存。分析和适配样本为 41.2.0（410201）和 41.7.0（410701）。

## 实现方式

- 半屏表情详情：通过 DexKit 定位 `EmojiServiceImpl` 中含 `short_video_comment_emoji` 的方法，只有参数场景为 `COMMENT` 时改用图片预览。
- 旧表情 Activity：拦截 `SmartRoute.open`，只处理 `//gif_emoji` 且包含 `commentMobParameters` 的评论入口。这也覆盖旧组件和旧列表。
- 复制 `Emoji.animate_url` 的 URL 模型，缺少尺寸时从表情模型补全。没有动态资源时使用 `static_url`，不修改评论数据。在当前 Activity 上以全屏弹窗承载抖音原生 `RemoteImageView`，图片完整居中显示，点击图片或返回关闭。
- 沿 `ImageDetailActivity.onCreate(Bundle)` 的调用关系定位原生图片加载器及动画开关，单独缓存到 `douyin_emoji_preview`。41.7.0 对应 `X.1XwB.LIZIZ(X.1Xvl)` 和请求参数的 `LJII` 字段，GIF、动态 WebP 和动态 HEIF 仍使用同一原生管线与原始动态地址。预览底部保留“保存图片”按钮。
- 保存地址与预览地址分开保留。对所选的动态或静态 URL 模型，优先使用 `downUrlList`，其次使用 HTTP(S) 形式的 `uri`；两者都没有时使用 `urlList`。只在首选资源路径相同的 CDN 地址之间重试，不降级到其他格式或尺寸，也不混用动态资源和静态封面。
- 直接通过 HTTP 下载源文件，不经过预览处理管线。识别 GIF、WebP、PNG、JPEG 和 HEIF 文件头，所有格式均复制原始字节，使用对应后缀和 MIME 类型写入 `Pictures/Douyin`。不解码、缩放、重新编码或添加水印。
- 41.2.0 的评论动图可以使用动态 HEIF，`animate_url` 列表还带有 JPEG 备用版本。旧代码不认识 HEIF，错误地继续尝试备用地址，导致预览会动、保存却是 JPEG。现在直接保存 `.heic` 文件，保留全部帧、透明度和原始画质。相册能否播放动画取决于其动态 HEIF 支持。取得文件后如果格式识别或写入失败，立即报错，不再保存备用静态图。
- 最高质量以模型提供的源文件为上限。`Emoji` 没有独立的未压缩上传原图字段；如果服务端仅提供带压缩模板的 URL，模块不能恢复上传前的原图，也不修改带签名 URL 的压缩参数来猜测其他资源。
- 普通评论图片保存：通过 `CommentImageStruct` 中 `download_url` 字段的读取关系定位取下载地址的方法，将返回值改为 `origin_url`。原生保存继续读取该模型的 `urlList`，沿用抖音的下载、权限和相册写入流程，不修改评论模型，不添加水印。缺少 `origin_url` 时不回退到带水印的 `download_url`。

Android 10 及以上通过 MediaStore 的待完成记录写入。Android 8、9 使用目标应用的存储权限；首次授权后再次点击保存。保存由用户点击触发，网络和写入在后台线程执行。

## 保留视频播放

原先通过 `startActivity` 打开 `ImageDetailActivity`，视频所在 Activity 会进入暂停、停止状态。41.7.0 的 `BaseListFragmentPanel.onPause()` 会经 `BasePanelProxyOrigin` 暂停视频，`onStop()` 还会按播放器状态执行后续清理；只跳过其中一次暂停并不能完整保留播放。

改用属于当前 Activity 的全屏 Dialog，保留原生图片控件、加载器和动图开关，避免进入新的 Activity。没有全局拦截播放器暂停，也没有先暂停再强制恢复；打开前已经暂停的视频保持暂停。锁屏、退出应用、音频焦点和后台播放开关仍由原有流程处理，宿主销毁时关闭弹窗并注销生命周期监听。该行为随「用图片方式打开评论表情」开关启用，安装和运行异常接入同一功能的 Hook 错误汇报。

## 验证

`EmojiImageFormatTest` 检查动态文件格式、静态文件格式，以及错误响应和不完整文件头。真实 APK 定位测试需要设置 `DOUYIN_APK` 和 `DEXKIT_HOST_LIBRARY`，分别指向 41.2.0 APK 和主机可用的 DexKit JNI 库。

设备验收应检查：评论表情全屏预览时视频继续播放，打开前已暂停时不自动播放；GIF 持续播放，点击“保存图片”后相册文件保留动画、后缀与 MIME 类型正确，普通评论图片保存无水印原图，以及聊天表情入口不受影响。按用户约定只编译 APK，不执行自动测试、安装或设备交互测试。
