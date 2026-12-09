# 第三方代码说明

`app/src/main/java/io/github/a13e300/myinjector/battery/` 的电池信息功能改编自
[HyperCeiler](https://github.com/ReChronoRain/HyperCeiler)，来源提交为
`208136a99828f634c93294ccddf18762579eb070`，原文件为 `BatteryHealth.kt` 和
`MoreBatteryInfoNew.kt`，采用 GNU Affero General Public License v3.0 或更高版本。
移植后使用 MyInjector 的 Hook 和 DexKit 缓存接口，独立增加信息分组，
通过电池广播刷新，并修复将健康度属性误作循环次数的问题。
保留上游版权声明，许可证原文位于 `licenses/LICENSE.HyperCeiler`。

设置界面通过 Gradle 使用 AndroidX Compose、Material 3、Activity、Lifecycle、SavedState 和 Navigation 3，
采用 Apache License 2.0；圆形填充图标使用 `com.composables` 的 Material Symbols Compose 库，
其 Maven 元数据声明为 [MIT License](https://github.com/composablehorizons/composeicons/blob/main/LICENSE)。
相关版本固定在 `gradle/libs.versions.toml`。界面仅参考 mpvRx 的设计风格，未复制其实现代码。

Telegram 自定义 emoji 映射通过 [jsoup](https://jsoup.org/) 1.24.1 解析剪贴板 HTML 的文本节点和源码位置。
按源码位置替换匹配文字，保留原有标签和属性。jsoup 采用 MIT 许可证，许可证原文保存在
`app/src/main/assets/licenses/LICENSE.jsoup`，随 APK 打包。

`app/src/main/cpp/miuihome/` 下的 HYOS native 后端文件：

- `lsposed_hook_backend.cpp`
- `lsposed_hook_backend.h`
- `native_api.h`

改编自 [wxxsfxyzm/MiuiBackGestureHook](https://github.com/wxxsfxyzm/MiuiBackGestureHook)，
来源提交为 `b6e582fc32f83bda3d153b12e3ded2d411acf7f3`，采用 Apache License 2.0。
修改后的后端直接解析并串联已加载 runtime 的 GOT 槽，保留原有页保护和 inline hook
接口约定，不附带 LSPlt。许可证原文保存在
`app/src/main/cpp/miuihome/LICENSE.MiuiBackGestureHook`。

`app/src/main/cpp/miuihome/xz/` 中的解码器代码来自
[Tukaani XZ Embedded](https://github.com/tukaani-project/xz-embedded)，
固定来源提交为 `ae63ae3a36ed01724674e8f3d750dc47bf125410`，采用 0BSD 许可证。
按上游的 userspace 嵌入方式复制所需文件，以构建选项启用 SINGLE、CRC64，
符号保持隐藏；调用方将输出限制为 16MiB。许可证原文保存在该目录的 `COPYING`。
