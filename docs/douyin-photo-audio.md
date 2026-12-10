# 抖音图文音频保存

适配分析样本为抖音 41.4.0（410401）。「保存图文音频」默认启用，可在应用内 MyInjector 设置中关闭，安装和运行时异常接入对应功能的 Hook 错误汇报。

## 菜单入口

在图文页面中央长按菜单的「保存到相册」下方依次插入「保存音频」「查看音乐详情：音乐名」「查看音频账号：账号昵称」。仅对图片／多图作品且 `Aweme.music.playUrl.urlList` 中存在 HTTP(S) 地址时显示。音乐 ID 或账号标识缺失时隐藏对应跳转入口。视频和直播不增加入口，菜单原本没有保存行时也不主动增加一组菜单。

`LppDownloadModule` 和 `LPPSaveVideoModule` 创建保存行后，给原视图注册挂载监听，在原生菜单完成挂载后将配乐相关行插到同一纵向布局的下一项。新增行通过原生 `LongPressPanelCommonItemView` 工厂创建，沿用当前菜单样式；保存到相册的原视图、模块及 presenter 保持原样，避免改变原生类型判断。原行移除时一并移除新增行，不留下孤立入口。

工厂从原生模块创建方法的调用关系定位，关闭菜单的方法通过 `LongPressPanelAbsModule` 内更新 `LiveData` 的调用定位，不固定混淆方法名。41.4.0 分别对应 `X.11xj.LIZIZ(Context, LongPressPanelParams)` 和 `LongPressPanelAbsModule.LJIIZILJ()`。菜单分组布局 `r/xcu.xml` 是纵向 `LPPRoundedLinearLayout`。

## 音乐与账号页面

点击查看入口后先关闭长按菜单，再用抖音 `SmartRouter.buildRoute(Context, String)` 打开原生页面，不调用分享接口或生成短链接。音乐详情使用 `Music.mid` 构造 `aweme://music/detail/音乐ID`；账号主页使用 `aweme://user/profile/`，将 `Music.ownerId` 和 `Music.secUid` 分别作为 `id`、`sec_user_id` 参数。这些路由与参数已在 41.4.0 的 `X.0gRZ.LIZ`、`X.0xxF.LJ`、`X.0xmn.LIZIZ` 中核对，音乐详情数据中的 ID 来自 `Music.mid`（`X.0xx7.LIZLLL`）。

音乐按钮显示 `musicName`，缺失时显示「未命名音乐」。账号按钮显示 `ownerNickName`，缺失时显示账号 ID，仅有 `secUid` 时显示「未知昵称」。不使用 `authorName` 代替账号昵称，因为配乐的歌手署名不一定对应所属账号。新增入口与保存音频共用「保存图文音频」开关及 Hook 错误汇报。

## 音频资源与保存

从当前作品的 `Music.playUrl` 读取配乐播放源地址，同时记录作品 ID、配乐名称和作者。使用的是接口提供的音频源文件，不调用分享接口，不根据视频地址猜测音频链接，不从图文生成的视频中提取音轨。

点击后关闭长按菜单，在后台线程下载，通过 Toast 提示开始和结果，不创建模态进度框。按作品 ID 阻止同一作品的重复进行中任务。网络请求失败可以使用同一模型提供的备用地址；已经开始写文件后的错误不换源重试，防止掩盖存储错误。

读取文件头区分 MP3、M4A、AAC、Ogg、FLAC、WAV，设置对应扩展名和 MIME 类型后，直接复制源字节，不解码、裁剪、转码或重新压缩。因此保存的是配乐源文件，长度可能与图文选用的片段或循环播放时长不同，也不会混合其他独立原声。

通过 `MediaStore.Audio` 写入 `Music/Douyin`，文件名包含配乐名、作品 ID 和随机后缀，媒体信息记录配乐名和作者。Android 10 及以上使用 `IS_PENDING`，复制完成后公开文件；下载长度不完整或写入失败时删除未完成记录。Android 9 及以下使用公开音乐目录，缺少存储权限时提示授权后重试。

音频属于音乐媒体，不写入图片／视频相册目录。Android 的 `MediaStore.MediaColumns.RELATIVE_PATH` 源码也明确要求音频写入匹配的顶级媒体目录，当前主机源码见 `/home/wuyixi/Android/Sdk/sources/android-37.0/android/provider/MediaStore.java:2515`。

按用户约定只编译 APK，不执行自动测试或设备安装、交互测试。
