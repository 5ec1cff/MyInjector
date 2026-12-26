package io.github.a13e300.myinjector.system_server

import io.github.a13e300.myinjector.Entry
import io.github.a13e300.myinjector.arch.*
import io.github.a13e300.myinjector.bridge.Unhook
import io.github.a13e300.myinjector.bridge.Xposed
import io.github.a13e300.myinjector.logD
import io.github.libxposed.api.XposedInterface

/** 只调整服务端数量策略，窗口加入、替换和退出仍由系统处理。 */
internal class FreeformWindowLimitHook(readLimit: () -> Int) : IHook() {
    private val policy = FreeformWindowLimit(readLimit)
    private val hooks = mutableListOf<Unhook>()

    override fun onHook() {
        val strategy = findClass("com.android.server.wm.MiuiFreeFormStackDisplayStrategy")
        val stack = findClass("com.android.server.wm.MiuiFreeFormActivityStack")
        val count = Xposed.findMethodExact(strategy, "getMaxMiuiFreeFormStackCount", arrayOf(
            String::class.java, stack,
        ))
        val game = Xposed.findMethodExact(stack, "isGameApp", emptyArray())
        val added = strategy.declaredMethods.single { it.name == "onMiuiFreeFormStasckAdded" }
        check(added.parameterCount == 3 && added.parameterTypes[2] == stack)
        try {
            hooks += count.hookBefore { param ->
                val limit = policy.limit
                if (limit > 0 && param.args[1] != null) param.result = limit
            }
            hooks += game.hookBefore { param ->
                if (policy.useTotalLimitForGame(param.thisObject)) param.result = false
            }
            hooks += Unhook(Entry.instance.hook(added)
                .setExceptionMode(XposedInterface.ExceptionMode.PASSTHROUGH)
                .intercept { chain ->
                    policy.withAdding(chain.args[2]) {
                        chain.proceedWith(chain.thisObject!!, chain.args.toTypedArray())
                    }
                })
            // 热更新时调用方可能已内联数量和游戏判断，让它重新经过 Hook。
            added.deoptimize()
            logD("freeform window limit hooks ready, limit=${policy.limit}")
        } catch (error: Throwable) {
            onUnhook()
            throw error
        }
    }

    override fun onUnhook(): Boolean {
        hooks.asReversed().forEach { it.unhook() }
        hooks.clear()
        return true
    }
}
