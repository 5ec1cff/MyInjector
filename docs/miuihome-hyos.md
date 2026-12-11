# Rust/Flutter 小米桌面支持

通过 LSPosed 的 HYOS 支持加载 arm64 `native_init` 入口，使用旧版 Hook/Unhook API。
安装完整模块 APK，同时启用**系统框架**和 **com.miui.home** 作用域，然后重启设备。
升级后打开一次模块设置，连接服务后会将旧设置迁移到 remote prefs。
桌面冷启动通过系统桥接读取已保存配置，不依赖再次打开模块，也不依赖尚未公开的 native API 103。

模块在安装 hook 前解析 `libapp.so`、`libapp_launcher.so` 的 `.gnu_debugdata`、
指令结构和重定位，动态取得最近任务相关的八处 hook、对象字段、事件 CID、Runtime 和广播虚表。
已用同一份 C++ 解析器验证 7751、8584、8593、8602 和 9248 的 APK；不按桌面版本号或完整文件
SHA 白名单放行。支持的 Dart VM ABI、入口参数和 Arc/Mutex 布局仍须通过校验，
信息缺失、候选有歧义或布局变化时停用 native hook，并在日志中说明原因。
旧 Java 桌面继续使用 `MiuiHomeHandler`。具体规则和边界见
[动态解析实现](miuihome-dynamic-resolver.md)。

## 功能与实现

- **禁用预启动**：在 system_server 拦截来自桌面 UID 的
  `AMS.preStartProcess(String, Intent, int)`。这个功能独立于 native 版本适配。
- **拖动强停**：native 观察 Dart 的拖动开始、纵横向结束、指针取消和真实清理提交。
  松手时冻结时长，达到 700ms 且提交的 taskId、userId、包名均匹配时，请求
  system_server 执行 `forceStopPackage`。取消、换卡和配置变化会撤销标记；
  不把删除动画计入拖动时间。准备强停时显示“停止进程”Toast，不查询系统最近任务列表；
  未修改 Flutter 卡片标题。
- **长按应用信息**：按住最近任务菜单的信息按钮 500ms，通过 system_server 的
  `TaskStackBuilder` 打开 AOSP `SubSettings / AppInfoDashboardFragment`。
  使用请求中的包名和用户打开设置，不要求任务仍在运行，重启后恢复的最近任务也可使用。
  短按保留原行为，移动超过阈值或取消指针会撤销长按。只消费该按钮的 void
  `onPressed` 闭包，异步 Dart 方法仍执行原逻辑。
- **侧边工具箱滑动选择**：达到系统的侧滑停顿条件后，在松手前展开工具箱。
  滑到应用图标会高亮，松手通过原点击回调打开小窗；悬停达到系统长按时长后
  展开原菜单，滑到菜单项目松手即可触发；停在应用图标松手仍打开小窗。
  图标和菜单项都在启动前停止菜单动画并立即隐藏菜单，避免原启动回调只关闭菜单而不收起工具条。
  高亮在图标外增加 6dp 间距。手指超出列表上下边界时自动滚动，
  离边界越远越快。在图标扩展命中区和菜单之外松手保留工具箱。

### 侧边工具箱原型

在模块的「系统桌面」中打开「侧边工具箱滑动选择」，启用 `com.miui.home` 与
`com.miui.securitycenter` 作用域，并将系统导航设置中的「侧滑停顿呼出功能」设为
「侧边工具箱」。首次加载需要重启桌面和手机管家的工具箱进程。

桌面 native hook 从精简符号表解析侧滑窗口的触摸回调、停顿判定和工具箱代理，
不使用固定地址。满足原停顿条件且手机管家握手成功时，给原手势发送 CANCEL
清理返回手势状态，继续接收同一次物理触摸。后续位置由 worker 通过现有
`ISidebarOverlay` Binder 的模块专用事务发给手机管家，触摸回调不等待 IPC。
手机管家校验桌面 UID、握手 PID、协议和手势代次，再在主线程更新原工具箱。

原桌面的 CANCEL 仍可能根据滑动状态进入返回提交判断。模块接管期间，
`GestureInputBackHelper::try_delegate_back_to_sidebar` 直接返回已接管，
让原逻辑执行 `on_back_cancelled`。判断不再依赖异步展开的工具箱是否已经可见，
避免先慢拖出返回箭头、再快速同向划动时同时展开工具箱和触发返回。

回到起始侧距屏幕边缘 9dp 内才收起，不按回划距离缩放。收起后超过 88dp，
停顿 50ms 或在外侧保持 600ms 可以再次展开；同一次触摸可重复展开与收起。
回划收起调用原带动画的隐藏入口，使用与点击工具条外侧相同的退场动画。
左右侧由 DOWN 位置确定，划过屏幕中线不会改变方向。图标悬停复用原菜单和
启动回调。图标命中区按原图标高度，向屏幕内侧扩展工具条宽度的 1.5 倍，
扩展区域也支持悬停和上下自动滚动。菜单按钮优先命中；右侧菜单交换全屏与分屏的模型顺序，
让全屏按钮始终靠近工具条。快速在旁边松手打开小窗，停留到菜单出现后可在同一位置选择全屏。
菜单每次由原逻辑生成，不改变后续普通长按菜单的顺序。
不调用原长按中的系统 DragAndDrop。从菜单移到列表上下滚动区域时关闭菜单并继续滚动。
列表滚动速度按边界距离平方增长，
在 96dp 处达到上限 900dp/s。接管后取消触摸或失去桌面心跳会清理选择并收起。

原型已在当前设备的竖屏环境验证：Android 17 / OS4.0.6.0.XPBCNXM、桌面
`RELEASE-8.01.02.8602`、手机管家 `13.8.0-261020.0.1`。实测覆盖未松手展开、
左右侧带动画收起、退场动画中快速再次展开、图标高亮、松手启动小窗、悬停菜单及全屏和分屏菜单项启动、
上下自动滚动、从菜单转入滚动、命中范围外松手保留，
以及左右侧扩展区域快速松手打开小窗、原地停留后松手打开全屏和右侧菜单顺序交换。
手机管家侧使用当前版本的类名和字段名，其他版本及横屏仍需验证。

新版桌面没有 `FORCE_STOP_PACKAGES` 权限，因此强停由 system_server 执行。
native 在 Dart 所在线程中复制任务身份，通过队列交给 worker；不跨线程保存 Dart
对象。汇编入口保存寄存器、浮点状态和 Dart 的 X15 栈，观察回调中不进入 VM、
不分配对象、不执行 Binder 调用。后端对本模块修改的页设置 `madvise` guard，
防范 runtime 冷页回收路径丢弃补丁，支持 16KB 页。已静态确认本机 runtime 存在
该路径，尚未跟踪它是否实际命中这些补丁页；来源、地址及证据边界见
[madvise 分析](miuihome-madvise.md)。

## 远程配置与广播桥接

模块通过 libxposed service 102 将四个开关写入 `miuihome` remote preferences。
system_server 通过 Java API 从同一组读取配置并监听变化，校验特权命令时也使用该配置。
模块端旧数据导入、离线补交和自动同步保持不变，见 [配置迁移](remote-preferences.md)。
不再由模块 Activity 广播 protobuf，也不恢复 system_server/宿主的配置文件持久化。
module metadata 使用 minApiVersion=102、targetApiVersion=102。

HYOS 使用恢复后的旧通道消费配置：

1. native 等待桌面的 Runtime 初始化，通过 Broadcast_register_receiver 注册
   `io.github.a13e300.myinjector.miuihome.CONFIG` 接收器。发送者必须持有
   `android.permission.BROADCAST_PACKAGE_REMOVED` 系统权限，普通应用不能伪造下发。
2. 注册后通过 marker Intent 请求初始快照；首次收到配置之前每秒重试，最多 60 次。
   稳定状态由广播驱动，空闲 worker 阻塞于 eventfd。
3. system_server 在桥接就绪、Java 配置更新、初始握手及正常卸载时广播快照；
   卸载时下发全关配置。已有配置直接从框架读取，不依赖打开模块 Activity。

广播显式发给 `com.miui.home`，携带 protocol、mask 和单调递增的 revision。
mask 的位 0、1、2 分别对应拖动强停、AOSP 设置、禁用预启动。
native 拒绝未知协议、非法位和过期版本；worker 切换配置并使旧手势失效。
侧边工具箱开关由手机管家直接订阅同组配置，通过上述 Binder 握手告知桌面，
不占用这个广播 mask。

接收器沿用动态解析器校验的 Rust Arc/Mutex 布局和 native API 所有权规则。
原 inline/PLT hook 与 madvise guard 不变；不再包含 native 103 头文件或远程订阅代码。

配置握手和强停等上行命令仍通过专用 marker Intent 进入 AMS.preStartProcess。
system_server 校验调用者是对应 Android 用户的桌面，检查请求参数和同组配置，
再交给自己的线程执行。上行请求携带操作、手势代次、用户、包名和时长，
taskId 仅在 native 内部用于任务身份匹配。
marker 使用不存在的包名，避免桥接失效时变成对普通应用的预启动请求。
预启动、AOSP 信息页及 Toast 保持原有实现。

## 构建与验证

```sh
./gradlew :app:assembleRelease
python3 scripts/check_miuihome_native.py \
  --launcher /path/to/MiuiHome-rs.apk \
  --launcher /path/to/系统桌面_RELEASE-8.01.02.8584-260918-10231931-R.apk \
  --launcher /path/to/系统桌面_RELEASE-8.01.02.8593-260918-10241550-R.apk \
  --module app/build/outputs/apk/release/MyInjector-<版本>-release.apk
```

检查需要主机的 Clang、CMake 和 Python 标准库，自动编译模块的同一份 C++ 解析器。
离线检查覆盖配置乱序、手势计时与身份、三份样本的动态解析和模拟内存映像校验，
以及损坏调试数据、未知 VM ABI、调用约定变化、符号歧义等拒绝路径。
同时检查模块 native 入口、导出符号及 APK/ELF 的 16KB 对齐。
9248 已验证最近任务菜单长按设置打开原生应用信息；用户后续真机复测确认桌面相关功能均已恢复。
9248 的 snapshot 版本与广播 setter 合并适配见[动态解析实现](miuihome-dynamic-resolver.md#9248-系统更新适配)。
侧边工具箱的真机验证范围见前文，状态测试另覆盖边缘容差、重复展开、结束后不重开和起始侧判断。

native 库更新需要重新加载 HYOS 进程，仅 Java 热重载不能替换已映射的 `.so`。
通过 PackageManager 安装完整 APK，保留上一份完整模块 APK 便于回退。
日志标签为 `MyInjectorMiuiHome`、`MyInjectorHyosMadvise` 和 `MyInjectorSidebar`，
手机管家侧日志使用 `MyInjector`。
