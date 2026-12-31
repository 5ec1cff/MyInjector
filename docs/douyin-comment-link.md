# 抖音评论链接复制

分析样本为设备上的抖音 41.7.0（410701）。默认启用，可在「MyInjector 设置」中通过独立的「复制评论链接」开关关闭，安装和运行异常接入 Hook 错误汇报。

## 行为

在视频、图文的评论长按菜单中，原生「复制评论」下方依次增加「复制链接」「复制该评论+链接」。复用原生菜单项的样式与图标，原有复制操作保持不变。

本地读取当前菜单中的作品 ID 和被长按评论的 ID，生成原始 HTTPS 地址，不请求分享接口，也不生成短链接或附加追踪参数：

```text
https://www.douyin.com/share/video/作品ID?cid=评论ID
https://www.douyin.com/share/note/作品ID?cid=评论ID
```

`/share` 路径匹配原生 AppLink 入口，`cid` 是评论定位参数。模块在详情页解析参数前补齐评论 ID，之后原生详情页会打开评论区并将 ID 交给评论加载逻辑。链接使用被长按评论自身的 ID，不替换成主评论 ID；用户已验证评论和子评论均可定位。

「复制链接」的纯文本是 URL，HTML 是同一 URL 的超链接。「复制该评论+链接」的纯文本为：

```text
[抖音] @评论者 的评论
评论正文
评论链接
```

HTML 格式参考哔哩哔哩的同类功能：评论者标题链接到评论地址，正文放入引用块，末尾不重复显示 URL。两项都显式声明 `text/plain` 与 `text/html`，正文保留评论模型 `text` 中的表情文字、空白和换行，HTML 对用户名、正文和 URL 转义。

## 实现

通过 `CommentLongPressItemProvider`、`createVerticalItem` 定位菜单组装方法，41.7.0 对应 `X.0d3u.LIZ`。通过剪贴板证书字符串定位 `CopyActionItem` 的实际复制方法，并根据它的调用关系找到从当前评论内容模型读取 `Aweme` 的方法。

菜单返回的是 `VerListRectModel` 面板模型列表，实际菜单项位于基类 `PanelModel` 的 `SparseArray<ArrayList<ChannelModel>>` 中。通过面板的原生菜单项追加方法所读取的字段定位该容器，41.7.0 对应 `PanelModel.i`。读取各面板的分组，复制目标 `ArrayList`，在原生复制项之后插入两个新建的 `CopyActionItem`，再替换该面板的目标分组。

只替换带模块标记的新实例的标题、标签和点击操作；继承原项的面板引用与显示类型，使用原生视图渲染。复制内容在菜单创建时保存快照，避免后续打开其他评论改变目标。复制完成后关闭当前评论菜单，不进入原生分享流程。

首版将返回值误认为分组列表，查找原生复制项时直接跳过，导致两个新增项均不显示且没有异常。已按实际面板容器修正，定位缓存版本升至 2。

## HTTPS 评论定位

设备反馈链接只能打开作品，没有自动展开评论区。继续追踪发现，原生分享链接转换器把 `/share/video/ID`、`/share/note/ID` 转为 `snssdk1128://detail?id=ID`，保留查询参数；通用路由又把完整 URI 保存为 `uri_string`。但详情参数解析方法仅通过 `Intent.getStringExtra("cid")` 读取目标评论，不会从这个 URI 提取 `cid`。之前找到能识别 `commentId`、`cid` 的 `aweme/detail/ID`、`tuwen/detail/ID` 属于另一条路由，不能据此认为 HTTPS 链接已经完成定位参数传递。

通过 `uri_string`、`cid`、`force_load_reply_for_cid` 定位 `(FeedParam, Intent) -> void` 的公共详情参数解析方法，41.7.0 对应 `X.1lpW.LJIIJ`，普通详情页和 Ultra 详情页均调用它。开启「复制评论链接」时，在解析前从 `uri_string`（没有时读取 Intent data）提取目标评论并写入 `cid` extra。仅接受 `snssdk1128://detail?id=数字ID` 和本功能生成的 HTTPS 分享路径，校验作品和评论 ID，以及已有作品 ID 的一致性；已有 `cid` 时保留原值。支持原生 `commentId` 别名，不增加其他强制展开参数。

复制出的链接保持原始 HTTPS 格式，之前复制的链接也适用。此修复依赖接收端启用模块，未修改其他设备的原生路由行为。

按用户要求只编译 APK，不运行自动测试、不安装应用、不操作设备界面。用户安装后确认功能有效，评论和子评论均可定位。

`:app:assembleRelease` 构建通过。
