# 小窗数量上限

模块「系统组件 → 系统框架」增加「小窗数量上限（小米）」，手动输入非负整数。
配置键为 `system/freeformWindowLimit`，本地保存字符串，远程配置解析为
`SystemServerConfig.freeformWindowLimit`。

- `0` 或留空：跟随系统，保留原生总数与游戏规则。
- 正整数：普通、迷你、贴边小窗共用该总上限，游戏也使用这个总数。
- 编辑器拒绝负数、小数、非数字和超过 32 位整数范围的值；异常远程值按跟随系统处理。

## 服务端实现

`FreeformWindowLimitHook` 在 `system_server` 中拦截
`MiuiFreeFormStackDisplayStrategy.getMaxMiuiFreeFormStackCount`，有效配置大于 0 且窗口栈非空时
返回用户输入值。窗口加入、计数、选择替换对象和退出仍执行系统流程。

系统在 `onMiuiFreeFormStasckAdded` 中对新加入的游戏窗口另行执行替换规则。
启用自定义数量时，仅在这次调用内让新窗口的 `isGameApp()` 返回 false，
使它进入普通总数判断。窗口的游戏标记不变，该调用外的游戏识别也不变。
线程局部状态在 finally 中恢复，支持嵌套和异常；一次窗口加入固定使用进入时的配置快照。

不修改桌面、SystemUI、框架快捷启动入口、数量提示及自动排布的其他假设。
因此这些入口自身的数量检查仍可能限制操作。

## 热生效与热更新

配置沿用 RemoteConfig 监听，保存同步后，下次加入小窗直接读取新值，无需重启进程。
降低上限不会主动清理现有窗口；后续加入时仍按原生流程替换一个旧窗口，
现有窗口数已超上限时，需要手动关闭多余窗口才能降至新数量。

模块代码支持现有热更新：卸载时移除全部 Hook，重新加载时安装新 Hook，
不保存对系统对象的永久改写。安装新版后，在模块的「检查更新」中对 `system_server`
执行热更新即可加载此功能，无需重启系统。调用方 `onMiuiFreeFormStasckAdded` 会反优化，
避免此前已内联的数量和游戏判断绕过新增 Hook。

## 分析与验证

适配设备 `OS4.0.8.0.XPBCNXM`，直接提取的 `/system_ext/framework/miui-services.jar`
SHA-256：`6afaf35a65f057e4fb5cecc19a7449be17749b7b93e3ab44f288076800ee81b3`。

原生默认上限为 2，在 `onMiuiFreeFormStasckAdded` 比较当前栈数并执行替换；
游戏替换分支位于总数检查之前。设备日志也记录了第三个窗口加入后替换旧贴边窗口。

测试覆盖配置解析、运行中修改数量、恢复系统默认、游戏判断作用范围和嵌套异常清理。
Release 构建及 8 项相关测试通过，APK 已安装到连接设备。
实际多小窗、多个游戏及模块热更新由设备验收。
