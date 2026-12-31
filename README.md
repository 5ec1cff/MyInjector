# MyInjector

自用 Xposed 模块

最低支持 Android 11（API 30）。模块资源通过 fd 加载，更新后的旧进程仍可使用配套资源，详见[资源加载说明](docs/module-resources.md)。

模块首页可按已安装应用请求开启或关闭作用域；系统组件在二级页面管理。
包含应用内设置的应用提供独立入口，详见[作用域管理](docs/scope-management.md)。

# 功能介绍

下面列出各个 app 的包名及其可用功能  
所有功能在选择了相应作用域后自动启用

## 可用功能

### 系统服务 / 系统框架

```
android
```

可以在模块列表找到本模块进入设置以配置系统服务的相关 hook ，部分功能的配置即时生效。

支持热更新（免重启更新），模块在系统加载后，安装了新模块后可以在设置页面手动更新，新功能可即时生效，无需重启系统。

- 强制 NEW_TASK 规则：给某些 Activity 自动加上 NEW_TASK 或者 NEW_DOCUMENT
  flag，支持通过启动来源的包名/组件名和被启动的包名/组件名编写规则来匹配
  - 一行一个规则，形如 `<source>:<target>[:options]` ，source/target可以是包名或组件名(用/分隔)
    ，可以用*表示除了自己之外的所有包。options用逗号分割，支持的选项包含ir(
    ignoreResult，允许startActivityForResult也使用NEW_TASK，这会导致返回值失效)和 `nd` (
    newDocument，默认使用新窗口打开，效果取决于目标 activity 的类型)
  - 例 1： `com.tencent.mm/com.tencent.mm.plugin.appbrand.ui.AppBrandUI*:com.android.contacts:ir`
    表示微信小程序打开电话时设置 new task ，忽略结果
  - 例 2： `tv.danmaku.bili/tv.danmaku.bili.ui.intent.IntentHandlerActivity:tv.danmaku.bili:nd`
    哔哩哔哩内部
    intent 分发器打开自身都使用 new task + new document
- 剪切板白名单（允许某些 app 后台监听剪切板）
- 修复无障碍叠加层、普通悬浮窗保留隐藏窗口时导致深色模式切换等待两秒的问题，见[实现说明](docs/system-blast-sync.md)
- 允许关闭 miui wakepath 功能（即跨 app 打开启动可能弹出的询问）
- 允许移除某些 miui 锁定的 intent
- <a id="noswipetokill"></a>（小米）划卡不杀最近任务中上锁应用或电量管控无限制应用
- 绕过 MIUI 低版本对 pm compile 命令的限制，允许通过命令主动触发 AOT 编译
- MIUI 多开修复：允许 shell 和小米推送按指定用户打开应用；关闭时恢复公共 action 列表，并保留系统原有白名单。安装更新后需对系统框架执行热更新或重启设备
- 修复 HyperOS 下快捷方式 App （如 Anywhere）拉起其他 App 后阻止该 App 拉起自身 Activity 的问题
- 修复 HyperOS4 下的省电策略属于智能省电的应用无法被 GMS FCM 拉起的问题
- 其他功能详见设置

### 百度输入法

```
com.baidu.input
```

- 移除首屏广告，并且在路由到真实页面后后自动结束首屏（防止打开其他页面之后返回后回到首页）
- 阻止输入时显示导入联系人按钮
- 在「编辑」面板的圆形光标控制下方增加「撤销」「重做」，位于行首、行尾按钮之间；需要目标编辑器支持系统撤销历史，见[实现说明](docs/baidu-edit-undo.md)

### Kiwi Broswer / Chrome

```
com.kiwibrowser.browser
com.android.chrome
```

- 禁用网页的下拉刷新
- 移除窗口遮挡检测（以便悬浮窗存在时可以**拒绝**或授予网页权限）

### Termux

```
com.termux
```

- 修复在 MIUI 上使用小窗时界面抽搐的问题
- 阻止终端界面中密码自动填充自动显示
- 退出终端 Activity 后移除最近任务

### Telegram

```
org.telegram.messenger
org.telegram.messenger.web
org.telegram.messenger.beta
org.telegram.plus
com.exteragram.messenger
com.radolyn.ayugram
uz.unnarsx.cherrygram
xyz.nextalone.nagram
nu.gpu.nagram
com.xtaolabs.pagergram
fork.risin42.nagramx
```

注：作者仅适配官方 `org.telegram.messenger` ，因此其他的第三方端，或 web, beta 等都不保证可用

左侧抽屉（侧拉栏）中包含模块的设置入口（大部分功能即时生效，无需重启 app）

- 用户列表中的双向联系人的右侧会显示一个↑↓图标
- 禁用发送框旁语音按钮 / 相机按钮的功能
- 点按包含非 URL 标准字符的链接时显示提示框，可以使用过滤后的结果
- 私聊删除确认框默认勾选为对方删除
- 添加联系人默认不勾选分享手机号
- 在输入框中输入 @ 后出现的选择 at 对象的列表中，长按元素即可对具有用户名的用户使用无用户名的 at 方式
- 进入联系人页面不再显示联系人权限弹窗
- 假装拥有请求安装权限（适用于你有别的安装器但是不想给请求安装权限的场景）
- 无需安装 Google 地图即可使用定位功能（为啥非要安？）
- 修复打开外部链接时可能会触发两次打开（后一次使用 chrome custom tab）的问题
- 为类名为空的无障碍节点补上 `android.view.View`，避免回复引用等节点使 fooView 取词失败，见[说明](docs/telegram-accessibility-class-name.md)
- 支持导入表情名字到 tg emoji 的映射（长按输入框的 emoji 按钮以导入），当输入框粘贴文本（必须通过长按菜单的粘贴）的时候替换为
  tg 表情（可用于映射 b 站等平台的表情文本），具体说明参见[文档](tg-custom-emoji-mapping.md)
- 查看贴纸包 / emoji 包作者（如果能访问则打开 profile ，否则复制用户 id）
- 打开贴纸包 / 自定义 emoji 包时总是联网刷新内容，媒体文件继续复用缓存，见[说明](docs/telegram-sticker-refresh.md)
- 点击 hashtag 的时候总是默认使用「此聊天」而不是「公开帖子」
- 发送位置和设置位置（企业版功能）时支持自定义经纬度（长按地图右下角的定位按钮）
- 用户资料界面自动滚动到当前头像（而不是第一个头像）
- 默认发送高清晰度图像（需要 11.12.0 (5997) 或更高版本），并移除图片预览左下角的高清标志
- 隐藏主页抽屉的电话号码，点按文本切换显示状态；隐藏资料页面的电话号码，点按右侧按钮切换显示状态
- 移除下拉归档（对 exteraGram 特殊适配了不移除侧栏的归档元素）
- 总是显示下载管理器
- 移除主页浮动按钮
- 禁用资料头像模糊
- 在消息的时间位置显示消息 ID 和管理员头衔
- 阻止频道底部上滑切换
- 使用系统 emoji
- 反反复制，允许在禁止复制的群聊复制和保存内容，并仍然阻止转发（因为不可能成功）
- 最后上线时间精确到秒
- 频道显示准确关注人数
- 资料页显示用户、群组、频道或话题 ID，点击复制（移植自 [TMoe](https://github.com/cinit/TMoe)，重新打开资料页生效）
- 资料页根据头像显示数据中心 DC，点击复制；可独立开关（移植自 [TMoe](https://github.com/cinit/TMoe)，重新打开资料页生效）
- 消息菜单查看发送者在当前聊天的历史消息，长按菜单项复制发送者 ID（移植自 [TMoe](https://github.com/cinit/TMoe)）
- 消息菜单复读消息或整组相册；禁止转发或话题内重发所选消息的文字、贴纸，与查看历史独立开关（移植自 [TMoe](https://github.com/cinit/TMoe)）
- 关联讨论群的资料页菜单增加打开频道选项（移植自 [TMoe](https://github.com/cinit/TMoe)，重新打开资料页生效）
- 群资料页显示信息查询入口，非管理员可查看服务端允许获取的管理员、成员和群权限信息（移植自 [TMoe](https://github.com/cinit/TMoe)，重新打开资料页生效）

### 知乎

```
com.zhihu.android
```

仅在 10.2.0 测试过可用

- 阻止首页自动刷新
- 阻止复制链接被替换为带跟踪信息的链接

### 权限管理服务（小米）

```
com.lbe.security.miui
```

- 阻止自动移除长期未展示可见窗口的 App 的自启动权限

### 手机管家（小米）

```
com.miui.securitycenter
```

- 在 App 管理界面显示一个「保持自启动」按钮，启用可防止该 App 被权限管理服务自动移除自启动权限
- 阻止各种危险设置的倒计时确认
- 在充电保护页增加电池详细信息：健康度、设计容量、实际满充容量、循环次数、日期、电流、电压和温度等，见[实现说明](docs/security-center-battery-info.md)

### SystemUI

```
com.android.systemui
```

可以在模块列表找到本模块进入设置以配置 System UI 的相关 hook ，部分功能的配置即时生效。

- （仅限小米）长按通知时在屏幕顶端显示该通知的详细信息，如通知渠道、id、pid、时间等，点按可以进入对应通知渠道的设置页面
- （仅限小米）阻止小米手机上通过磁贴外的方式开关勿扰模式开关后显示 Toast 或者灵动额头
- 总是展开通知
- 夜间模式将具有纯白背景的 Splash 变为黑色

### 小米桌面

```
com.miui.home
```

- 最近任务卡片划动时悬停 700ms
  后再划动即可杀死进程（「清理任务」字样替换为「停止进程」，不会阻止系统的划卡杀，需要配合其他划卡杀白名单模块使用，如 [NoSwipeToKill](https://github.com/dantmnf/NoSwipeToKill)
  ，当然现在已经[集成进来了](#noswipetokill)，在系统服务设置中开启即可）
- 禁用 app 预启动
- 最近任务长按 app 的菜单中长按设置可打开原生设置（群友请求的功能）
- 侧边工具箱滑动选择：侧滑停顿后未松手即展开，滑到应用松手打开小窗；支持边缘收起后再次划出、悬停菜单和列表自动滚动。需要桌面与手机管家作用域，当前为 Rust/Flutter 桌面原型。

Rust/Flutter 桌面通过 LSPosed 的 HYOS native 注入支持，初始适配版本为
`RELEASE-8.01.02.7751-260904-10100945-R`。需同时启用系统框架与桌面作用域；
700ms 的提示使用 Toast。升级后打开一次模块设置，同步现有开关到系统框架。
配置由 system_server 通过广播下发，native 观察 Flutter 手势并把强停请求交给系统框架执行。
版本限制、构建与验证方式见 [HYOS 桌面说明](docs/miuihome-hyos.md)。

### 抖音

```
com.ss.android.ugc.aweme
```

- 设置页「通用」分类首项为「MyInjector 设置」，可独立开关下列功能，默认全部启用。修改后对新页面和后续操作生效，已开始的下载继续完成；支持查看、复制和分享本次启动的 Hook 错误。见[设置说明](docs/douyin-settings.md)。
- 评论表情使用普通单图预览，支持播放和保存动图。优先下载模型提供的下载资源，HEIF、GIF、WebP、PNG、JPEG 均直接保存源文件，不转码或缩放。适配抖音 41.2.0，见[实现说明](docs/douyin-comment-emoji.md)。
- 普通评论图片保存使用 `origin_url` 中的无水印原图，沿用抖音原生保存流程。
- 视频／图文页面长按菜单中的置灰保存项可强制启用，并在原名称后追加「（强制）」。只在该入口放行当前作品的下载权限，继续使用原生保存流程。见[实现说明](docs/douyin-force-save.md)。
- 视频下载使用无水印播放源，跳过本地水印和片尾合成；图文图片优先使用 `watermarkFreeDownloadUrlList`，其次使用 `urlList`，备用下载地址也使用同一无水印列表。见[下载说明](docs/douyin-original-download.md)。
- 开启无水印保存时，视频的长按／分享保存按钮显示播放源大小；大小缺失时保留原名称，不联网探测。可通过「显示视频大小」开关控制，保留「（强制）」标记。
- 图文长按菜单在「保存到相册」下方显示「保存音频」，直接下载配乐源文件到 `Music/Douyin`，不转码，后台保存并提示结果。提供默认开启的独立开关。见[图文音频说明](docs/douyin-photo-audio.md)。
- 视频和图文分享菜单“复制链接”直接复制作者标题行、完整文案和无追踪参数的原始链接。视频标题行为「@作者昵称 的作品」，图文有标题时为「@作者昵称：标题」，否则为「@作者昵称 的图文作品」。本地生成链接，不调用分享 API 或生成短链接，同时写入纯文本和 HTML；HTML 标题加粗并链接到作品，末尾不重复链接，不需要长按。见[增强分享说明](docs/douyin-share.md)。

### FV 悬浮球

```
com.fooview.android.fooview
```

- 帮助绕过 Hidden API 限制，可能解决无法使用小窗启动的问题
- (1.6.0/160) 阻止无障碍服务发现「正在其他应用上层显示」通知时提示授予通知栏权限
- 在 `:fv` 进程中，将无障碍节点类名的空返回值补为 `android.view.View`，避免 Telegram 回复引用等节点使取词失败

## 设置（小米）

```
com.android.settings
```

- 阻止通知管理的按钮变灰（这允许禁用一些本来不可禁用的通知/渠道）
- 允许在设置的所有 Activity 和弹窗上显示叠加层，方便使用屏幕内容提取窗口（[实现说明](docs/settings-overlays.md)）
- WLAN 详情页优先显示 IPv4 地址，保留 IPv6 多行显示；增加当前连接的频段和频率，连接信息变化时自动刷新（[实现与限制](docs/settings-wifi-details.md)）

## LanDrop (2.8.1)

```
app.landrop.landrop_flutter
```

- 修复分享文本文件时会以文本形式发送路径而非发送原文件的 bug

## IntentResolver

```
com.android.intentresolver
```

- 去除打开的 activity 的 EXCLUDE_FROM_RECENTS flag 。

## DocumentsUI

```
com.google.android.documentsui
```

- 如果使用 ACTION_OPEN_DOCUMENT 选择文件，强制显示 Picker Activity （类似 ACTION_GET_CONTENT 的行为）。
- 打开时自动显示抽屉，且根目录列表滚动到 App （我知道你想用其他 Picker Activity ，对吧？）

## Sudoku

```
com.easybrain.sudoku.android
```

- 移除广告（仍有概率看到广告，待解决）
- 阻止隐藏系统导航栏

## 小红书

```
com.xingin.xhs
```

- 在「我」页面的侧边栏打开模块设置
- 保存原图：实况照片使用原播放视频和无水印封面，批量保存与图片查看器均沿用宿主的实况合成；合成前将非 JPEG 封面转换为 JPEG，并使用独立副本保护图片缓存
- 用打开图像方式打开表情
- 重写分享中的复制链接功能，可以用 html 形式复制分享内容，长按可复制完整内容
- 增强分享同时支持评论菜单的「复制链接」：点击复制本地生成的长链接，只保留 `xsec_token`、`anchorCommentId` 和 `type` 参数；长按复制评论全文和链接，剪贴板同时包含纯文本和 HTML，HTML 链接显示「@昵称 的评论：」，不请求短链接接口
- 绕过禁止保存图片
- 视频播放页显示悬浮按钮，点击可获取视频链接
- 禁用双击爱心：禁止双击笔记图片（含全屏看图）、正文或视频触发点赞，保留手动点击爱心。兼容 9.60.1 新增的直接手势点赞回调和旧版协程回调。默认开启，可在小红书模块设置中关闭
- 冷启动保留首页缓存：推荐页有缓存笔记时不自动刷新，无缓存时正常加载，保留手动刷新和加载更多。默认开启，可在小红书模块设置中关闭
- 首页按钮先回顶：推荐页未到顶部时，点击底栏「首页」只回顶；已在顶部时才刷新。根据回顶前的列表位置判断，沿用原有回顶逻辑。默认开启，可在小红书模块设置中关闭
- 屏蔽首页广告：根据笔记的广告标记、广告卡片类型和封面广告文案过滤首页推荐内容，在卡片转换前移除，同时过滤磁盘缓存和页面重建的内存缓存。兼容 9.61.0 合并到静态方法中的列表处理逻辑，根据方法参数定位笔记列表和 presenter。功能描述显示当前进程启动以来过滤的广告条数，进程结束后清零。默认开启，可在小红书模块设置中关闭

## 哔哩哔哩

```
tv.danmaku.bili
```

- 将复制链接的 b23.tv 改为原链接
- 固定使用新版分享框架，支持保留视频标题和图文内容
- 复制直达评论的原始链接，并让视频评论链接在视频页面内定位
- 视频菜单查看字幕、查看封面
- 视频和图文详情及首页、关注信息流、底部推荐、视频搜索菜单「在新任务打开」，首页和关注支持图文，竖屏视频使用普通详情页，见[实现说明](docs/bilibili-video-task.md)
- 独立任务视频切入 App 内其他任务后继续后台播放，仍需开启宿主后台播放
- 视频详情显示 AV 号，兼容新旧视频页
- 替换竖版视频为普通详情页，并关闭自动进入 Story，见[实现说明](docs/bilibili-story-video.md)
- 净化搜索页面，移除热搜、推荐和默认推荐词，保留历史及输入联想，见[实现说明](docs/bilibili-purify-search.md)
- 移除视频下方广告
- 移除开屏广告
- 移除视频暂停时的广告倒计时提示及后续广告
- 移除视频开头的「云视听小电视」推广角标
- 移除视频播放时的免流套餐推广提示

上述功能默认开启，可从哔哩哔哩「我的」页面的「MyInjector 设置」，
或模块 App 的哔哩哔哩「应用内设置」分别关闭。
普通功能开关对新页面和后续操作生效，无需重启；不主动刷新已打开的页面和菜单。
「界面版本」分组可分别强制新旧框架或不强制，并显示本次观测到的版本，修改后重启哔哩哔哩生效，
见[实现说明](docs/bilibili-interface-versions.md)。
「MyInjector 设置」位于原生「设置」之前，兼容新旧「我的」页面。
使用 JSON 保存配置，并支持查看、复制和分享 Hook 错误，
见[设置说明](docs/bilibili-settings.md)。

## 过期功能

长期未维护，可能不可用

### Twitter

```
com.twitter.android
```

- 修复 bitwarden 在 twitter 的搜索页面中错误地显示自动填充的问题

### MeiZuCustomizerCenter

```
com.meizu.customizecenter
```

- 将本应用在 /sdcard 下创建的目录重定向到 /sdcard/Documents （不建议使用）（群友请求的功能）

## Spotify

```
com.spotify.music
```

- 去除加号（群友请求的功能）

# Credits

[哔哩漫游](https://github.com/yujincheng08/BiliRoaming)  
[DexKit](https://github.com/LuckyPray/DexKit)  
