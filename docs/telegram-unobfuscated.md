# Telegram 未混淆第三方版本适配

本次检查的是 `~/tg-apks` 中的两个 arm64 APK，均为 13.0.3 / versionCode 71835：

| 应用 | 包名 | SHA-256 |
| --- | --- | --- |
| AyuGram | com.radolyn.ayugram | 2e7b0620f5d2258c1559603dcb613736aed97cf03448332b2a812c9c9cd696bd |
| exteraGram | com.exteragram.messenger | 5a4877ecfc054941602c6fa06330415435cac7af3693a563e0a2b246c4dc7dbc |

包名、作用域和模块首页已有支持，本次修改成员解析与调用兼容性。使用 dexsql MCP 检查 Manifest、成员签名、调用关系和关键 smali，再用本地 DexKit JVM 对生产查询执行静态回归。

## 实现

- BaseFragment 优先按完整类名查找；未混淆版有三个类声明 fragmentView，原唯一匹配会中断整个 Handler。
- 未混淆方法优先按类名、方法名和完整参数列表定位，找不到时保留原有混淆特征查询。修正设置工厂未内联、asShadow / setInfo 重载、RecyclerView 桥接方法、合成字段访问器等差异。
- 资料页模糊、打开链接和媒体查看器使用集中定义并逐项验证的未混淆成员映射；适配新 actions 文字颜色参数时复用字段及 shader 路径，保留原文字色。
- 消息 ID 使用 SpannableStringBuilder 拼接，兼容新版具体字段类型并保留原有文本 span。隐藏手机号只挂接解析出的 setInfo 重载，避免包装方法重复执行回调。
- 复读适配七参数 forwardMessages，保留原权限判断；在线时间兼容两个 formatDateOnline 重载。Telegram 适配缓存版本由 2 升至 3，升级后重新解析。

## 复现与验证

`check_telegram_apks.py` 从当前生产代码提取查询函数与复读权限判断，在临时 source set 中使用已有 DexKit JVM 工程执行，不改动该工程的源文件。不依赖目标 APK 启动、登录或启用 Xposed。

```sh
python3 scripts/check_telegram_apks.py --dexkit ~/DexKit \
  ~/tg-apks/AyuGram-arm64-v8a-20261028.apk \
  ~/tg-apks/exteraGram-arm64-v8a-20261028.apk \
  ~/nagram-1249.apk
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:assembleRelease
```

三个 APK 均通过 39 组检查：30 组解析、7 组保留 API 检查，以及反射签名和复读权限场景检查。旧版 NaGram 12.10.3（1249）的混淆路径通过回归。复读检查包含 21 个权限场景及菜单打开后权限变化。debug、release 构建和已有单元测试通过。

验证边界：静态检查确认成员存在、签名及已覆盖的调用关系；没有在真实 Xposed 宿主中验证账号界面、绘制效果、消息发送或热更新。安装模块后需重启目标应用，再检查设置中的错误记录及实际功能。

## Telegram 13.1.1（72371）头像模糊适配

从当前 ADB 设备提取官方 `org.telegram.messenger` 的 base APK 和 arm64、xxhdpi split，保存于 `~/tg-apks/telegram-13.1.1-72371/`。base APK 的 SHA-256 为 `f4b44311c7f7451836084b4bcdd8379857e3f2ca1b64b7e063e8568f6002128f`。

使用与报错 map ID 一致的 308 版 release mapping 还原堆栈，并在提取的 APK 上复现失败。dexsql 检查发现：TopView 更新颜色时，按钮视图和音乐视图都含有 RadialGradient；原先根据这一字段及 View 父类唯一匹配 actionsView，会得到两个候选。

现在通过模糊视图 `setActionsView` 的参数类型约束 actionsView，保留旧版本没有此 setter 时的原特征匹配。实际选中 `ProfileActivity.Z`（按钮视图），而非 `ProfileActivity.b0`（音乐视图）。Telegram 适配缓存版本升至 4。

静态回归补充验证：资料页与模糊视图所持按钮字段类型一致、setter 写入正确字段、按钮与音乐类型不同；未混淆版本的合成 getter 也纳入检查。下面四个 APK 均通过 39 组检查，新版显示两个渐变候选，之前的三个版本各为一个候选：

```sh
python3 scripts/check_telegram_apks.py \
  ~/tg-apks/telegram-13.1.1-72371/base.apk \
  ~/tg-apks/AyuGram-arm64-v8a-20261028.apk \
  ~/tg-apks/exteraGram-arm64-v8a-20261028.apk \
  ~/nagram-1249.apk
```

debug、release 构建及已有单元测试通过。本次设备操作仅提取 APK，实际绘制与头像展开效果需安装修复版并重启 Telegram 后验证。

## 展开头像时音乐卡片的浅色背景

关闭个人资料页配色后，音乐卡片使用浅色背景；头像展开到 0.8 时原生逻辑改为白字。禁用头像模糊后，这层浅色背景仍然存在，因此出现白底白字。这是既有绘制行为，与 13.1.1 的字段识别问题独立。

在音乐视图原生 `onDraw` 外包裹背景修正：展开进度达到 0.8 且背景亮度较高时，临时用 `0x66000000`（40% 不透明度的黑色）绘制背景，保留原生文字、图标、布局和显示动画。绘制结束通过 finally 恢复背景颜色、alpha 和 Shader，避免收起、主题切换、关闭功能或热更新后留下修改。深色卡片不改色。

成员定位复用现有 DexKit 数据流扫描，从 `Paint.getAlpha` 和 `setParentExpanded` 写入定位真正的背景画笔与展开进度，排除图标、描边和渐变专用画笔。适配缓存版本升至 5。四个 APK（官方 13.1.1、AyuGram、exteraGram、NaGram）均通过 39 组静态检查，新增检查确认该画笔实际用于圆角背景绘制。

Android 15 模拟器的 debug 测试使用生产绘制函数和真实 Paint／Canvas，验证展开边界与背景像素、展开后收起、深色背景、主题变化、Shader 恢复、异常和嵌套绘制恢复。入口仅存在于 debug：

```sh
adb -s emulator-5554 shell am start -W \
  -n io.github.a13e300.myinjector/.ui.ProfileMusicPaintTestActivity
adb -s emulator-5554 logcat -d -s ProfileMusicPaintTest:I '*:S'
```

debug、release 构建和已有单元测试通过；实际宿主账号的头像与音乐卡片效果仍需安装修复版后验证。

## Telegram 13.2.2（73031）打开链接对话框适配

使用设备提取的 Play 版 APK 复现 `OpenLinkDialog` 初始化失败。dexsql 确认：
`AlertsCreator` 的实现 `org.telegram.ui.Components.x4.l0` 调用的是
`ne.f.s(Context, Uri, boolean, boolean, boolean, ne.e, String, boolean, boolean, boolean, boolean)`，
原规则只接受十参数方法，因此在 `OpenLinkDialog.kt` 原第 121 行找不到结果。

官方 [Browser.java 第 296–297、361–365 行](https://github.com/DrKLO/Telegram/blob/21f7d109da6ab3506c9e9577f98c6a38771ab335/TMessagesProj/src/main/java/org/telegram/messenger/browser/Browser.java#L361-L365)
表明新增参数为 `keepWebAuthTokens`，短重载最终传入 `false`。
APK 中保留的五参数重载 `ne.f.r` 也传入相同默认值。

定位时现在匹配完整参数类型，接受原十参数版本或末尾增加一个 boolean 的十一参数版本。
仍优先使用五参数重载；该重载不存在时，完整版本的新增参数传 `false`。
其余对话框字段、按钮和链接修复行为不变。失败的定位没有成功缓存，无需清理已有缓存。

官方 13.2.2、官方 13.1.1（72371）和 NaGram 12.10.3（1249）的
`--feature OpenLinkDialog` 静态检查通过，三者均选中五参数重载。
样本复用 `~/Documents/Codex/scratch/MyInjectorPriv/telegram-13.2.2-history/`，
源码和验证日志保存在相邻的 `telegram-13.2.2-open-link/` 目录。
尚未在真实 Xposed 宿主中验证链接点击。AyuGram 旧版本不再纳入后续适配和回归范围。

## Telegram 13.3.1（73461）设置入口适配

从当前 ADB 设备提取 Play 版 base APK 和 arm64、xxhdpi split，保存在
`~/Documents/Codex/scratch/MyInjectorPriv/telegram-13.3.1-settings/`。
base APK 的 SHA-256 为 `d8e1bcbb8899c80a6308d9dbb449cecccae26076a40b357902054fc605ed11ea`。

修改前运行 `scripts/check_telegram_apks.py --feature Settings` 可复现
`UItemAsShadow: query did not return a unique result: 2`。
dexsql 确认设置页 `v41.f0` 同时调用 `k51.C(CharSequence)` 和 `k51.u(CharSequence)`，
两者都符合原有的静态方法、参数和调用者约束。前者以类型 7 创建普通分隔行，后者以类型 0 创建标题行。

官方 [UniversalAdapter.java 第 71–80 行](https://github.com/DrKLO/Telegram/blob/21f7d109da6ab3506c9e9577f98c6a38771ab335/TMessagesProj/src/main/java/org/telegram/ui/Components/UniversalAdapter.java#L71-L80)
定义 `VIEW_TYPE_SHADOW = 7`、`VIEW_TYPE_HEADER = 0`，
[UItem.java 第 351–355 行](https://github.com/DrKLO/Telegram/blob/21f7d109da6ab3506c9e9577f98c6a38771ab335/TMessagesProj/src/main/java/org/telegram/ui/Components/UItem.java#L351-L355)
的 `asShadow` 使用前者。
现在在原查询中增加数值 7 的约束，唯一选中 `k51.C`；未混淆版本继续按 `asShadow` 名称解析。
失败项不会缓存，无需调整缓存版本。

官方 13.3.1、13.2.2、13.1.1（72371）、NaGram 12.10.3（1249）和 exteraGram 13.0.3
均通过 `--feature Settings` 静态检查，debug、release 构建通过。
本地 DexKit 检查使用 JDK 21，并设置
`GRADLE_OPTS=-Dorg.gradle.project.kotlin.compiler.execution.strategy=in-process`，
避免复用由 JDK 25 启动、旧 Kotlin 编译器无法识别的编译守护进程。
尚未在真实 Xposed 宿主中验证设置入口的显示和点击。

## 阻止上拉切换群聊话题

原“阻止切换频道”扩展为“阻止上拉切换频道或话题”，沿用 `prohibitChannelSwitching` 设置键。
说明改为“阻止在消息列表底部上拉时切换到其他频道或群聊话题”。

话题切换使用同一个 `ChatPullingDownDrawable`，但官方 13.3.1 已将下一话题查询和 getter 内联。
仅隐藏预览绘制不能阻止跳转：[ChatActivity 第 5162–5164 行](https://github.com/DrKLO/Telegram/blob/21f7d109da6ab3506c9e9577f98c6a38771ab335/TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java#L5162-L5164)
在松手时检查 `emptyStub`，而 [第 11655–11670 行](https://github.com/DrKLO/Telegram/blob/21f7d109da6ab3506c9e9577f98c6a38771ab335/TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java#L11655-L11670)
读取下一话题并打开会话。

新增对 `updateTopic` 的拦截，启用开关时清空 `nextTopic`、设置 `emptyStub = true`，并跳过原方法。
这对应原生 [updateTopic 无结果分支，第 233–235 行](https://github.com/DrKLO/Telegram/blob/21f7d109da6ab3506c9e9577f98c6a38771ab335/TMessagesProj/src/main/java/org/telegram/ui/ChatPullingDownDrawable.java#L233-L235)
的状态。关闭开关后继续执行原生更新方法，频道拦截继续使用原有逻辑。
通过 `TL_forumTopic.icon_emoji_id` 定位更新方法，通过话题字段类型定位 `nextTopic`，
再从更新方法对布尔字段的 0/1 写入定位 `emptyStub`，不依赖混淆名称。

官方 13.3.1、13.2.2、13.1.1（72371）、NaGram 12.10.3（1249）和 exteraGram 13.0.3
均通过 `--feature ProhibitChannelSwitching` 静态回归。检查还确认定位出的 `emptyStub`
直接参与 `onTouchEvent` 的条件判断，避免选中只控制预览显示的其他布尔字段。
debug、release 构建通过。
源码与日志保存在 `~/Documents/Codex/scratch/MyInjectorPriv/telegram-topic-switch/`。
用户实测反馈话题上拉拦截有效。

## Telegram 13.4.4（74071）显示消息 ID 适配

从当前 ADB 设备提取官方 Play 版 base APK 和 arm64、xxhdpi split，保存在
`~/Documents/Codex/scratch/MyInjectorPriv/telegram-13.4.4-show-msg-id/`。
三个 APK 的 ZIP 校验通过，base APK 的 SHA-256 为
`b34c7e7d6f399454bab514f5dcc8100b5826289d52bba9f61baaf981f1fc9389`。

新版混淆了包名，`AndroidUtilities` 变成根包下的 `hl`。
原规则要求包含 `%d GB` 的类必须位于 `org.telegram.messenger`，因此 `ShowMsgId.locateTimeWidth`
解析 `dp(float)` 时找不到类。修改前在提取的 APK 上复现了同一错误。

dexsql 确认 `%d GB` 同时出现在 `hl.j0(long, boolean, boolean)` 和另一处界面代码中。
现在通过字符串、完整参数类型、返回值和 static 修饰符定位文件大小格式化方法，再取其声明类，
不再依赖包名。签名对应官方 [AndroidUtilities.java 第 4006–4033 行](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/messenger/AndroidUtilities.java#L4006-L4033)。
新版 `dp(float)` 为 `hl.M(float)`，仍读取 density、乘入参数并调用 `Math.ceil`。
显示消息 ID 的时间测量方法定位为 `b92.Z2(zz6)`，现有文本和宽度处理不需要改动。
失败项没有成功缓存，无需调整缓存版本。

静态检查补齐 `ShowMsgId.onHook` 单独解析的 API：`messageOwner`、`getFromChatId` 和 `getDialogId`。
官方 13.4.4、13.3.1、13.2.2、13.1.1（72371）、NaGram 12.10.3（1249）和 exteraGram 13.0.3
均通过 `--feature ShowMsgId` 检查，debug、release 构建通过。
已执行 `:app:installDebug`，将 `402-1417910` 安装到当前设备；用户实测显示消息 ID 已恢复。

## Telegram 13.4.4（74071）默认隐藏电话号码适配

沿用上节提取的 APK，静态检查复现 `ProfileActivityListAdapterOnBindViewHolder` 定位失败。
新版 `bn8.t(c39, int)` 直接读取 `ProfileActivity.U2`（numberRow）和 `H3`（phoneRow），
原来的合成 getter 已被内联，不能再查找和调用这些方法。

现在沿用现有 DEX 寄存器扫描，通过 `NumberUnknown`、`PhoneMobile` 资源定位所在分支的
行号比较，缓存比较中读取的字段，运行时直接读字段值。扫描器同时支持旧版合成 getter，
因此不再保留固定指令窗口的识别方式。两处逻辑对应官方
[ProfileActivity.java 第 13720 行](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/ProfileActivity.java#L13720)
和[第 13818 行](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/ProfileActivity.java#L13818)。
图标颜色仍通过 `msg_input_gift` 后的 `getThemedColor` 参数定位。

初始化还会解析 `LocaleController.getString`，新版类名为根包下的 `v66`。
保留 `YesterdayAtFormatted` 字符串锚点，移除该类定位中的旧包名限制。
静态检查增加此功能运行时解析的 API，包括本地化方法和 `UserConfig.getClientUserId`。

官方 13.4.4、13.3.1、13.2.2、13.1.1（72371）、NaGram 12.10.3（1249）和 exteraGram 13.0.3
均通过 `HidePhoneNumber` 与 `ShowMsgId` 静态检查，debug、release 构建通过。
已执行 `:app:installDebug` 安装到当前设备，用户已确认修复有效。
分析源码与日志保存在 `~/Documents/Codex/scratch/MyInjectorPriv/telegram-13.4.4-hide-phone/`。

## Telegram 13.4.4（74071）发送者历史消息适配

从当前设备提取日志，静态检查复现初始化失败。
`AnchoredSearchDeobf.kt:53` 找不到搜索列表的 `findViewByPosition(int)`。
新版将 LinearLayoutManager 的实现合并进父类 LayoutManager，分别混淆为 `g06` 和 `n29`。
现在先查原声明类，缺失时查父类，并要求方法读取 View 的位置，排除同签名的 `getChildAt`。
对应官方 [LinearLayoutManager.java 第 407 行](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/androidx/recyclerview/widget/LinearLayoutManager.java#L407)。

官方 13.4.4、13.3.1、13.2.2、13.1.1（72371）及 NaGram 12.10.3（1249）的历史消息、
搜索列表/状态/控件和共用消息菜单检查通过，debug、release 构建通过。
exteraGram 13.0.3 的两处搜索列表/状态失败在修改前也可复现，单独保留基线日志。
设备日志、源码和检查结果保存在 `~/Documents/Codex/scratch/MyInjectorPriv/telegram-13.4.4-message-menu/`。

## Telegram 13.4.4（74071）复读消息适配

设备日志显示复读初始化卡在发送参数类定位。
`SendMessageChatArguments`、`ChatObject`、`UserObject` 和相册分组的定位仍依赖旧包名。
移除这些位置的包名条件，同时用发送方法参数、User 参数方法、按索引取消息的方法区分类似类，
防止选中结构相似的 protobuf 类或聊天字段。新版发送参数类为 `uz9`，相册分组为 `uz6`。

复读点击路径也改为使用实际解析出的成员：

- 发送权限方法按完整参数类型定位，再按运行时签名排列实参。`canSendAnyMedia` 使用官方
  [ChatObject.java 第 123 行](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/messenger/ChatObject.java#L123)
  的七种媒体权限组合，支持该方法被内联的版本。
- 消息 ID、贴纸/动画表情判断、媒体与文档读取均使用解析后的方法，骰子判断沿用原方法对媒体类型的检查。
- 文字工厂新版为 `h2a.a(long, String)`，按实际签名传入文字和会话 ID。
  从完整工厂的参数写入定位通知、链接预览、回复和实体字段；按类型定位聊天参数与建议参数，
  再从发送方法调用 `applyMonoForumPeerId` 时传入的字段定位 `monoForumPeer`。
  实现依据官方 [SendMessagesHelper.java 第 12398 行](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/messenger/SendMessagesHelper.java#L12398)
  及[第 12458 行](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/messenger/SendMessagesHelper.java#L12458)。

静态检查补充复读运行时 API，现有 21 个权限场景和权限变化检查通过，测试也覆盖权限方法的参数调换。
官方 13.4.4、13.3.1、13.2.2、13.1.1（72371）及 NaGram 12.10.3（1249）均通过本次九项回归：
历史消息、搜索列表/状态/控件、复读、复读权限、共用消息菜单、显示消息 ID、隐藏电话号码。
exteraGram 13.0.3 的两处搜索列表/状态失败在修改前也可复现，单独保留基线日志；其复读检查通过。
debug、release 构建通过，已执行 `:app:installDebug` 安装到当前设备，实际菜单操作待重启宿主验证。
设备日志和分析文件保存在
`~/Documents/Codex/scratch/MyInjectorPriv/telegram-13.4.4-message-menu/`。

## Telegram 13.4.4（74071）hashtag 默认搜索本频道适配

设备日志显示 `DefaultSearchTab` 在 `ChatActivityDefaultSearchPage` 查询时报 `NoResultException`，
修改前的静态检查复现同一错误。新版 R8 将 `defaultSearchPage` 从 int 压缩为 byte，
实际字段为 `rr1.G1:B`；旧版如 13.3.1 仍为 int。

字段定位改为接受 int 或 byte，仍要求它由 hashtag 搜索入口写入。
运行时按实际类型调用 `Field.setInt` 或 `Field.setByte` 写入本频道页索引 0，
保留原有标签切换拦截。源码对应官方
[ChatActivity.java 第 36890 行](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java#L36890)
及[第 36922 行](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java#L36922)。

静态检查增加两项关联验证：默认页字段同时传入 `scrollToTab` 的两个参数；
选中标签字段与 `getCurrentPosition` 读取的字段相同。
官方 13.4.4、13.3.1、13.2.2、13.1.1（72371）、NaGram 12.10.3（1249）及 exteraGram 13.0.3
均通过 `DefaultSearchTab` 静态回归，debug、release 构建通过。
已执行 `:app:installDebug` 安装到当前设备，实际 hashtag 搜索效果待重启宿主验证。
日志、源码和检查结果保存在 `~/Documents/Codex/scratch/MyInjectorPriv/telegram-13.4.4-hashtag/`。

## Telegram 13.4.4（74071）使用系统 emoji 适配

设备日志显示 `UseSystemEmoji` 在 `findSystemEmoji` 解析 Emoji 类时失败，静态检查复现同一错误。
新版 Emoji、EmojiData 分别混淆为根包下的 `vq3`、`ps3`，原查询仍要求旧 messenger 包名。
两处类定位移除包名限制；`emojis2` 同时出现在表情面板 `ux3` 中，额外要求 Emoji 的父类为 Object，
排除继承 FrameLayout 的面板。该键对应官方
[Emoji.java 第 951 行](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/messenger/Emoji.java#L951)
及[第 996 行](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/messenger/Emoji.java#L996)。

新版 SimpleEmojiDrawable 为 `uq3`，仍包含 info、invert、Paint 和 Rect 四个字段，
现有绘制方法、字号和 emoji 数据索引查询均能继续使用。
exteraGram 的该类额外包含 TextPaint，原排除字段类型的规则会误把它作为 info 候选；
现在优先使用保留的 `info` 字段名，混淆版本沿用原类型查询。
当前设备 `/system/fonts/NotoColorEmoji.ttf` 存在且可读。

官方 13.4.4、13.3.1、13.2.2、13.1.1（72371）、NaGram 12.10.3（1249）及 exteraGram 13.0.3
均通过 `UseSystemEmoji` 静态检查，debug、release 构建通过。
已执行 `:app:installDebug` 安装到当前设备，实际系统 emoji 绘制效果待重启宿主验证。
源码、日志及检查结果保存在 `~/Documents/Codex/scratch/MyInjectorPriv/telegram-13.4.4-system-emoji/`。

## Telegram 13.4.4（74071）群信息查询适配

在当前 APK 上复现 `findInfoContainer` 的 `NoSuchElementException`，与错误栈一致。
失败位置是成员列表“完成”按钮的定位：旧规则只接受 `createDoneButton(String)`，
新版 R8 内联简化重载后，实际调用 `pea.C(int, String, rea, qea)`，
其中额外参数为按钮 ID、样式和形状。对应官方
[SimpleActionBar.java 第 1243 行](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/ActionBar/SimpleActionBar.java#L1243)
及[第 1248 行](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/ActionBar/SimpleActionBar.java#L1248)。

现在通过 SimpleActionBar 接收者、“保存”本地化资源和 View 按钮返回类型识别调用，
不再限制参数列表；再从该方法中读取的唯一同类型字段定位按钮。
新版结果为 `pea.n:sea`，所属对象仍由 BaseFragment 的 `simpleActionBar` 字段取得。
调用位置见官方 [ChatUsersActivity.java 第 735 行](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/ChatUsersActivity.java#L735)。

静态检查补齐初始化时单独解析的 `ChatObject.isChannel` 和本地化 API。
官方 13.4.4、13.3.1、13.2.2、13.1.1（72371）、NaGram 12.10.3（1249）及 exteraGram 13.0.3
均通过 `AddInfoContainer` 和 `AddSubItemChannel` 检查，debug、release 构建通过。
已执行 `:app:installDebug` 安装到当前设备，实际群信息入口及成员列表效果待重启宿主验证。
错误栈、源码和检查结果保存在 `~/Documents/Codex/scratch/MyInjectorPriv/telegram-13.4.4-group-info/`。

## Telegram 13.4.4（74071）剩余功能适配

设备日志剩余 6 项初始化失败，全量静态检查另发现默认发送高清图像失败。
日志和检查结果统一保存在 `~/Documents/Codex/scratch/MyInjectorPriv/telegram-13.4.4-remaining/`。

### 修复无障碍节点类名

移除提供器类名必须位于 `org.telegram` 的条件，改为要求其持有所属 View。
新版选中聊天消息和通话按钮的提供器 `i82`、`j4`，排除只保存 Object 的 AndroidX 通用包装器。
官方 13.4.4、13.3.1、13.2.2、13.1.1、NaGram 12.10.3 和 exteraGram 13.0.3 静态检查通过。

### 头像列表默认当前头像

ImageLocation 已改为根包下的 `dj5`。保留 `[richmedia] strippedKey=` 字符串锚点，移除旧包名限制。
头像图片位置、切页、照片 ID 与当前照片匹配的原有逻辑不需要改动，六个 APK 静态回归通过。
该类也供头像模糊适配使用，其后续独立失败继续单独检查。

### 贴纸加载保护

FileLoadOperation 的 volatile 状态被 R8 压缩为 byte，旧规则只接受 int，导致连同加载操作字段一起定位失败。
现在两处均接受 int 或 byte，仍要求 volatile；运行时 `Field.getInt` 可读取并拓宽 byte，监视和取消逻辑不变。
官方六个 APK 静态回归通过，源字段见本次保存的 `FileLoadOperation.java:219`。

### 默认发送高清图像

PhotoEntry 已混淆为 `oj6`，原包名限制失效。字符串 `MotionPhotoXmpParser` 也被两个媒体解析器使用，
现在再要求父类包含 Boolean 编辑状态字段以定位图片条目，保留既有高清设置和隐藏角标逻辑。
静态检查补充构造/重置及视频判断所需的运行时 API，六个 APK 均通过。

### 链接修复对话框

AlertDialog 中性按钮文字字段被 R8 从 CharSequence 收窄为 String，原类型查询失效。
现在允许这两种字段类型；写入的 fix 标题仍是 String，无需改动按钮回调或正文标记逻辑。
六个 APK 静态回归通过。

### 保存限时媒体

新版 PhotoViewer 的图片切换方法从 `(int, boolean, boolean, boolean)` 调换为 `(boolean, boolean, boolean, int)`。
保留 noforwards 字段及 AttachDocument 资源锚点，改为核对参数类型集合；拦截回调不读取参数，无需修改保存逻辑。
六个 APK 的成员定位及模糊预览、文件路径运行时 API 检查通过。

### 关闭资料页头像模糊

共用 ImageLocation 查询修复后，继续定位出 `playProfileAnimation` 被 R8 压缩为 byte（`ProfileActivity.J1:B`）。
候选状态字段改为接受 int 或 byte，运行时通过 Number 转为 Int，避免把 Byte 强转 Int 导致绘制回调失败。
六个 APK 的模糊相关成员、按钮和音乐背景画笔检查通过。

本轮最终对官方 13.4.4 执行全量静态检查：44 项通过、0 项失败，包含之前修复的功能和运行时 API 检查。
debug、release 构建通过。本轮七项失败功能均已逐项修复，具体交互效果统一在设备验收。
已安装整合 debug 版并冷启动 Telegram，设备日志确认完成反混淆缓存写入，当前启用功能无 Hook 初始化失败。
默认发送高清图像在设备上未开启，其适配已通过静态检查。

## 恢复旧版底栏布局

新增独立开关 `restoreOldBottomBar`，默认关闭，重启 Telegram 生效。
启用后底栏固定为聊天、联系人、设置、个人资料；当当前账号原本可用新闻时，
将聊天列表三点菜单中原有联系人条目替换为新闻，使用频道图标并打开同账号的原生 NewsActivity。
新闻不可用时保留该菜单的联系人条目。

仅在 MainTabsActivity 构造与 `checkOptionalTabs` 更新期间，让 `newsFeedAllowed` 返回 false，
避免影响新闻页面和频道中的新闻操作。`callsTabShown` 返回 false，确保第三项始终为设置，
并避免菜单再添加重复的设置入口。通过本地化资源定位菜单条目，只替换原条目的图标、文字和点击回调，
位置及其他菜单项沿用 Telegram 原生逻辑。
源码依据为官方 [MainTabsActivity.java:170](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/MainTabsActivity.java#L170)、
[MainTabsActivity.java:1083](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/MainTabsActivity.java#L1083)
和 [DialogsActivity.java:13662](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/DialogsActivity.java#L13662)。

13.4.4 的 MainTabsActivity、NewsActivity 分别定位为 `he6`、`ph7`，
新闻与通话判断为 `e87.E3()`、`e87.w()`，菜单条目方法为 `wp5.b(int, CharSequence, Runnable, boolean)`。
设置字段使用 protobuf 编号 45，保留已回退功能 galleryGetContent 的编号 44，避免误读旧配置。

官方 13.4.4 全量静态检查 45 项通过，debug、release 构建通过。
已安装 debug 并开启本功能，其他设置保持原值。分析和检查文件位于
`~/Documents/Codex/scratch/MyInjectorPriv/telegram-13.4.4-old-bottom-bar/`。
开启后冷启动，设备日志确认本功能初始化成功，无 Hook 错误。
用户已在设备上验收，确认功能可用。

通过 APK 中 NewsTitle 和主底栏资源判断该功能是否适用，不依赖账号当前能否使用新闻。
缺少这些资源的旧版显示“当前版本无需该功能”，开关置灰并显示为关闭，实际不安装 Hook。
即使设置文件中保留开启状态也不会生效；保留配置以便以后升级后使用。
13.3.1、13.2.2、13.1.1、NaGram 12.10.3、exteraGram 13.0.3 均跳过定位且不报错，13.4.4 仍正常定位。

## 锁定 emoji 面板

在“Emoji 和 Sticker”分组增加 `lockEmojiPanel` 开关，默认关闭，配置编号为 46。
开启后，聊天表情面板左下角显示开锁按钮，点击后变为闭锁图标。
锁定时可以点击、长按输入框并移动光标，继续在不同位置插入 emoji。
面板关闭、从窗口移除或主动切回键盘时解锁，每次打开均不锁定；锁定状态只存在于当前面板实例。

源码基于 Telegram 13.4.4：
[ChatActivityEnterView.java:8010](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/Components/ChatActivityEnterView.java#L8010)
在输入框按下时检查 `isPopupShowing`，收起面板并打开键盘。
锁定期间，只在该输入框触摸方法执行时让这个检查返回 false，使触摸进入正常文本选择逻辑。
同时保存并关闭 `showSoftInputOnFocus`，解锁时恢复原值。
emoji 插入沿用原生委托按当前光标位置插入的逻辑，见
[ChatActivityEnterView.java:16654](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/Components/ChatActivityEnterView.java#L16654)。

按钮复用原生默认隐藏的左下角搜索控件，其位置、主题更新和玻璃背景沿用 Telegram，
图标使用模块内的 24dp 开锁／闭锁矢量图，按压动画复制右下角退格按钮。
对应源码为 [EmojiView.java:2628](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/Components/EmojiView.java#L2628)、
[EmojiView.java:2769](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/Components/EmojiView.java#L2769)
及 [EmojiView.java:10260](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/Components/EmojiView.java#L10260)。
反混淆检查搜索控件初始为隐藏，并从输入框继承关系定位触摸方法，兼容 R8 收窄字段类型的版本。

官方 13.4.4、13.3.1、13.2.2、13.1.1、NaGram 12.10.3、exteraGram 13.0.3 的静态定位均通过。
13.4.4 全量静态检查 46 项通过，debug、release 构建通过，已执行 `installDebug`。
设备上已开启本功能并冷启动 Telegram，初始化日志无 Hook 错误，其他设置保持原值。
分析和检查文件位于 `~/Documents/Codex/scratch/MyInjectorPriv/emoji-panel-lock/`。
用户已在设备上验收，确认功能有效。

## 自定义 emoji 映射与剪贴板 HTML

读取剪贴板时优先处理已有 HTML。使用 jsoup 的文本节点和源码位置，
将节点内命中的映射文字替换为 Telegram 的 `animated-emoji` 标签。
HTML 实体解码后参与匹配，外围标签、属性和注释保留原文，避免丢失粗体、链接等格式。
已有 `animated-emoji`、`head`、`script` 和 `style` 内的文字不参与替换，也不跨标签拼接关键字。
没有匹配时直接保留原剪贴板内容，纯文本输入和 `!!use:` 选包沿用原有规则。
生成的剪贴板纯文本备选内容使用实际文字和 emoji，修复旧逻辑将 HTML 标记同时放入纯文本的问题。

Telegram 13.4.4 的 HTML 粘贴入口为
[ChatActivityEnterView.java:15408](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/Components/ChatActivityEnterView.java#L15408)，
它将 `ClipData.Item.htmlText` 交给 `RichHtml.parse` 生成文本样式和自定义 emoji。
本次处理仍通过现有的剪贴板 Hook 接入，无需增加反混淆规则。

新增 7 项单元测试，覆盖嵌套格式、属性保留、实体解码、跳过已有 emoji、无匹配、纯文本、选包及未闭合 HTML 标签。
测试全部通过，debug、release 构建通过，已执行 `installDebug`，用户已在设备上验收通过。
检查文件位于 `~/Documents/Codex/scratch/MyInjectorPriv/emoji-mapping-html/`。

## 引用内不解析 Markdown

在“更改默认行为”分组增加独立开关 `literalQuoteMarkdown`，默认关闭，配置编号为 47。
启用后，原生 QuoteSpan 覆盖范围内的反引号、星号、下划线、波浪号和竖线按普通文字发送，
保留引用和已经通过 HTML 或格式菜单添加的文字样式、链接、自定义 emoji。
引用外沿用 Telegram 的 Markdown 解析。手动引用、分享粘贴的引用和已还原的引用草稿均适用。

Hook `MediaDataController.getEntities(CharSequence[], boolean, boolean)` 的 Markdown 解析入口，
复制带 Span 的输入，并用当前文本及链接目标中未出现的等长字符临时替换引用内的标记。
解析结束后还原消息文字和 URL 实体的链接目标，保留 Telegram 计算的 UTF-16 范围。
自动 URL 识别仍可识别临时文字；已有链接目标也不会被误还原。
只处理本次调用的副本，不修改输入框或保存额外草稿信息；即使解析抛出异常或开关被关闭，也执行还原。

原生解析依据为 [MediaDataController.java:7373](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/messenger/MediaDataController.java#L7373)。
QuoteSpan 会被 [QuoteSpan.java:683](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/Components/QuoteSpan.java#L683)
的输入文本复制保留，发送时再转换为引用实体，因此无需在分享 HTML 中增加来源标记。

官方 13.4.4、13.3.1、13.2.2、13.1.1、NaGram 12.10.3、exteraGram 13.0.3 的定位检查均通过，
13.4.4 全量静态检查 47 项通过。新增单元测试覆盖标记保护、多引用、Unicode、位置变化及隐藏链接目标。
8 项单元测试全部通过，debug、release 构建通过，已执行 `installDebug` 并在设备上开启本功能。
设备最小测试复用本功能的保护代码和 Telegram 源码中的解析方法，验证完整引用、已有样式与 emoji 范围、
引用外的代码和粗斜体转换，以及自动 URL 识别和链接还原。用户已在设备上验收，确认功能正常。
检查文件位于 `~/Documents/Codex/scratch/MyInjectorPriv/literal-quote-markdown/`。

## Telegram 13.4.6 资料页适配

从设备提取官方 13.4.6（74211）的 base 和两个 split APK，并保存初始化日志。
默认隐藏电话号码失败于 `ThemeKeySwitch2TrackChecked`，资料页 ID 与 DC 共用的行适配失败于 `viewType` 定位。

颜色获取方法在此版本也被改名。隐藏电话号码改为跟踪礼物图标加载到 `PorterDuffColorFilter` 构造之间的
单参数颜色调用，取得其主题键字段，避免依赖 `getThemedColor` 方法名。
同时缓存该调用的方法描述符，隐藏号码图标渲染时使用反射方法调用，适配实际渲染路径中的同一处改名。
当前绑定方法为 `xo8.t(a59, int)`，颜色获取为 `ProfileActivity.i2(int)`，主题键为 `hjb.V6`。

资料页适配器同时包含 `d(int)` 和 `F(int)`，两者都返回 int，分别用于行类型和颜色获取。
原规则只检查签名，因而无法唯一定位。现在要求候选方法读取 ProfileActivity 的 int 行字段，
当前正确定位为 `xo8.d(int)`；ID 和 DC 的行插入及数据读取逻辑沿用原实现。

三项功能在官方 13.4.6、13.4.4、13.3.1、13.2.2、13.1.1、NaGram 12.10.3、exteraGram 13.0.3 上均通过静态回归，
13.4.6 全量静态检查 47 项通过。APK、日志及检查文件位于
`~/Documents/Codex/scratch/MyInjectorPriv/telegram-13.4.6-profile/`。
debug、release 构建通过。`installDebug` 的 ADB 上传卡住，改经 shell 上传 APK 并校验 SHA-256 后，
通过 `pm install -r` 完成更新。用户已在设备上验收，确认目前无异常。
冷启动 Telegram 后，初始化日志无 Hook 错误及崩溃。

## 2026-12-05 第三方构建适配

用户提供的 exteraGram 和 AyuGram 均为 13.4.4（74075）。CI release mapping 的 ID 与导出错误日志一致，
两份 APK 均可复现头像模糊和自定义地图位置的定位失败。

未混淆版 `LocationActivity` 同时保留 `positionMarker(Location)` 和 `lambda$startLocationUpdates$41(Location)`。
原来的单参数签名查询匹配两者，现优先按 `positionMarker` 的完整名称和参数定位，混淆版沿用已有规则。

新版 `ProfileGalleryBlurView` 不再包含 `actionsView` 和 `musicView`，`ProfileMusicView.drawingBlur(boolean)` 也已删除。
具名定位将模糊视图中的 actions 字段和旧 drawingBlur 方法视为可选，音乐视图从 ProfileActivity 获取，
继续使用已有的音乐卡片 onDraw、背景画笔和展开进度定位。
exteraGram 的模糊绘制回调仅在字段所属类型匹配时读取字段，避免对模糊视图读取属于 ProfileActivity 的音乐字段。
新结构的音乐背景仍由音乐视图自身的绘制 Hook 处理，actions 样式沿用现有的资料页绘制处理。

两个新 APK 及官方 13.4.6、13.4.4、13.3.1、13.2.2、13.1.1、NaGram 12.10.3、旧 exteraGram 13.0.3，
共 9 个 APK 的两项检查全部通过。debug、release 构建通过，用户已验收并确认修复无异常。
调试版已校验并安装，按用户要求未主动重启 Telegram。
分析、还原调用栈和检查结果位于 `~/Documents/Codex/scratch/MyInjectorPriv/telegram-third-party-20261205/`。

## 头像展开后的列表背景

启用“禁用资料头像模糊”且未启用“扩展头像显示范围到操作按钮下”时，
头像展开后，按钮区使用没有个性化头像配色时的默认主题样式。
通过 ProfileActivity 的资源提供器读取 windowBackgroundGray 和 windowBackgroundWhite，
分别作为列表背景和按钮卡片颜色，跟随浅色、深色和自定义主题。
新版在资料页容器 drawChild 绘制按钮前补画背景，位置在头像和阴影之上、按钮之下。
范围直接使用按钮当前的 y 坐标和 getActionsExtraHeight()，不依赖阴影视图缓存的高度，
首次打开和从头像查看器返回时也不会被上层头像、阴影或个性化底色盖住。
R8 会把容器与其他页面的类合并，hook 会核对实际资料页对象和按钮实例。
旧版容器没有对应的 drawChild 覆盖时，保留 TopView 补画路径，
原生头部高度在缩短头像阴影前记录，并把坐标转换到 TopView。
缩短阴影时扣除 getActionsExtraHeight() 返回的完整高度，包括音乐或余额胶囊行，
避免胶囊出现后按钮顶部仍留下灰色阴影。
头像视图创建后还会随胶囊行高度更新底部 padding，解决首次加载用户资料后留白仍为旧高度的问题。

按钮绘制期间临时替换颜色、渐变和玻璃背景入口，调用原生圆角卡片、文字与图标绘制，
随后恢复字段和画笔。这样头像本身仍使用个性配色，按钮不会继续从头像的玻璃效果取色。
按钮与音乐卡片的 parentExpanded 使用 0，使原生文字、图标对比度按实体背景计算。
音乐卡片在原生设置颜色时替换参数，不在每帧绘制后还原颜色，避免不断触发重绘。
余额胶囊通过音乐视图的 trailingView 找到，与音乐胶囊使用同一套绘制处理。
胶囊绘制期间还会临时清除 hasProfileColor，余额图标按无个性化配色的资料页选择，
绘制后恢复，收起头像仍使用原配色。
旧版没有音乐按钮颜色设置入口时，保留原来的音乐卡片处理。
启用扩展头像范围时沿用原来的头像浮层背景与文字处理。
默认样式在 isPulledDown 为 true 或 currentExpandAnimatorValue 大于 0 时保持有效，
避免收起动画先清除展开标志，导致按钮短暂恢复为黑色玻璃背景。
样式切换会使按钮重新绘制，收起动画完全结束后恢复原生绘制。
源码依据为 [ProfileActivity.java:1352](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/ProfileActivity.java#L1352)、
[ProfileActivity.java:4192](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/ProfileActivity.java#L4192)
及 [ProfileActionsView.java:375](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/Components/ProfileActionsView.java#L375)。

检查文件位于 `~/Documents/Codex/scratch/MyInjectorPriv/profile-list-background-style/`。
9 个 APK 的反混淆检查、debug 和 release 构建通过。
设备通过真实 Paint/Canvas 验证默认卡片覆盖渐变、嵌套和异常时恢复画笔，以及背景边界和裁剪。
已校验并安装调试版，未主动重启 Telegram，实际资料页效果已由用户验收。

胶囊修正的源码依据为
[ProfileActivity.java:6183](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/ProfileActivity.java#L6183)、
[ProfileMusicView.java:54](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/Components/ProfileMusicView.java#L54)
和 [ProfileBalanceView.java:74](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/Components/ProfileBalanceView.java#L74)。
检查文件位于 `~/Documents/Codex/scratch/MyInjectorPriv/profile-pills-style/`。
9 个 APK 的检查通过，包括伴随胶囊字段、余额继承绘制方法和图标配色字段。
debug、release 构建通过，调试版已校验并安装，未主动重启 Telegram。

过渡修正参考 [ProfileActivity.java:5265](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/ProfileActivity.java#L5265)、
[ProfileGalleryView.java:276](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/Components/ProfileGalleryView.java#L276)
及 [ProfileActivity.java:8870](https://github.com/DrKLO/Telegram/blob/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram/ui/ProfileActivity.java#L8870)。
检查文件位于 `~/Documents/Codex/scratch/MyInjectorPriv/profile-header-transitions/`。
9 个 APK 的定位检查和 debug、release 构建通过。
设备通过真实 View 验证胶囊高度晚到时更新 padding，且不重复请求布局；
展开／收起状态、Paint/Canvas 的背景和恢复检查也通过。
已校验并安装调试版，未主动重启 Telegram。用户已验收，目前未发现异常。
