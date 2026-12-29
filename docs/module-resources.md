# 模块更新后的资源加载

最低支持 Android 11（API 30）。模块加载时通过 fd 创建 `ResourcesProvider`，后续资源共享同一个 `ResourcesLoader`。模块 APK 安装路径被删除后，旧进程仍能使用与旧代码配套的资源。不再登记包依赖，也不再保留 `/proc/self/fd/<fd>` 路径。

## 加载与生命周期

`Entry.initModule` 在初次加载和热重载时，用当前模块 APK 的 `sourceDir` 创建 `ModuleResources`。它立即以只读方式打开 APK，并调用公开接口 `ResourcesProvider.loadFromApk`。该接口复制 fd，原始 `ParcelFileDescriptor` 在 `use` 结束时关闭。

每个模块代际有一份 provider 和 loader。模块代际以及使用资源的框架对象共同维持其生命周期。热重载时不关闭旧 provider，也不清空旧 loader 的 provider 列表，因此已经打开的旧弹窗仍能读取旧 APK。最后一个使用者和系统资源缓存都释放后，底层 `ApkAssets` 回收时会释放其 fd。

回收并不保证立即发生。`ResourcesManager` 的资源缓存键也会引用 loader，配置更新时会清理已经失效的缓存项。测试中仅执行 GC 后仍有 APK fd，配置更新清理缓存并完成后续 GC 后 fd 归零。这属于框架仍持有资源对象，与 `detachFd()` 后无人管理的 fd 不同。旧 APK 文件也会在仍被使用时继续占用磁盘空间。

## 三类资源入口

- `Entry.moduleRes`：从系统 Context 创建独立配置 Context，再加入模块 loader，供直接读取图标等资源使用。
- 设置对话框和小红书悬浮窗：从宿主创建独立配置 Context，再加入模块 loader。配置覆盖使用空 `Configuration`，保留框架后续传播配置变化的能力。主题、窗口和配置回调仍通过现有包装类处理。
- 安全中心和 Telegram 隐藏手机号：`addModuleAssets()` 将 loader 加到宿主现有 `Resources`，由公开资源接口保持配置重建时的关联。

这些入口都不再按模块 APK 安装路径新建资源，也不再伪造 `ApplicationInfo` 调用 `createApplicationContext`。独立资源同样通过 `ResourcesManager` 管理，不使用旧的 `Resources(AssetManager, ...)` 构造方式。

共享宿主资源通过弱引用记录。只有在宿主允许热重载后，才从这些资源中移除旧 loader，避免反复重载时在同一个宿主资源对象上累积旧 provider。独立资源 Context 不受此清理影响，旧弹窗仍可继续使用。重复给同一个资源对象添加同一 loader，会由系统去重。

`ResourcesLoader` 和 `ResourcesProvider` 都是框架对象，不使用模块定义的子类或资源回调。资源持有它们不会因此直接保留旧模块的 ClassLoader。新增资源入口应复用 `ModuleResources`，不能重新按 APK 安装路径打开。

## 设置中的更新提示

`ModuleResources` 保留本代模块 APK 的原安装路径，仅用于检查文件是否存在。每次打开宿主内的设置对话框时，公共基类 `SettingDialog` 会重新检查：路径仍存在时显示“重启”，路径已不存在时显示“重启（可更新）”。点击仍执行原有的宿主重启流程，以便新进程加载当前安装的模块。

该提示不查询包版本，也不轮询已经打开的对话框。系统延迟清理旧 APK 时，提示会在旧路径消失后出现；如果更新复用了原路径，则不会通过此判断显示提示。资源加载继续使用 provider 持有的 fd，不受路径检查影响。

## 源码依据

- [ResourcesProvider.loadFromApk](https://developer.android.com/reference/android/content/res/loader/ResourcesProvider#loadFromApk(android.os.ParcelFileDescriptor))：API 30 起可用，复制传入的 fd，调用方可以关闭原 fd。
- [Android 16 ResourcesProvider.java，第 151 行起](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-16.0.0_r1/core/java/android/content/res/loader/ResourcesProvider.java#151)：通过 `ApkAssets.loadFromFd` 加载 APK。
- [Android 16 ApkAssets.java，第 493 行起](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-16.0.0_r1/core/java/android/content/res/ApkAssets.java#493)：回收时调用 `close` 和 native 释放逻辑。
- [Android 11 ResourcesManager.java，第 1333 行起](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-11.0.0_r1/core/java/android/app/ResourcesManager.java#1333)：将 loader 放入资源配置键，更新对应资源实现。
- [Android 11 ResourcesManager.java，第 1093 行附近](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-11.0.0_r1/core/java/android/app/ResourcesManager.java#1093)：配置变化时清理资源实现已经回收的缓存项。

## 验证

- `./gradlew :app:assembleDebug`、`:app:assembleRelease` 和 `:app:testDebugUnitTest` 通过。单元测试共 179 项，146 项通过，33 项因缺少 APK 样本或宿主 DexKit JNI 按原条件跳过。
- `DialogTestActivity` 默认使用新的资源 Context。在 Android 11、16 上运行 `scripts/check_settings_ui.py --dialogs-only`，弹窗、联动、拒绝写入、嵌套弹窗、搜索、键盘提交及再次打开后配置回调释放均通过。

临时验证程序从实际构建的 debug APK 加载 `ModuleResources`，在独立 Android 11（API 30）和 Android 16（API 36）模拟器中执行：

1. 创建 provider 后删除 APK 原路径，再首次创建独立资源、资源 Context 和共享宿主资源，均可读取模块字符串、drawable 和未压缩文件的 fd。
2. 创建模块主题并加载浮窗 XML，切换资源 Context 的夜间模式和字体缩放后仍能读取资源。
3. 重复添加 loader 不累积；移除共享宿主的旧 loader 后，旧独立 Context 仍能读取旧资源。
4. 新 APK 使用不同的字符串值，模拟新代际加载。同一进程中新宿主资源和新 Context 读取新值，旧 Context 继续读取旧值。
5. 丢弃两代对象、执行配置变化和 GC 后，代际对象和 loader 的弱引用清空，相关 APK fd 从 4 个归零。

验证不依靠真实宿主或 Xposed 框架，不代表已验证各宿主自己的热重载清理逻辑。模拟器 UI 使用去除 arm64 原生库并重新签名的临时 debug APK，只用于 Java/Kotlin 界面验证，未向真机安装应用。
