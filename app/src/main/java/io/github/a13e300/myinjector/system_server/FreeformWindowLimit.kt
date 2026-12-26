package io.github.a13e300.myinjector.system_server

/** 一次窗口加入操作使用同一个上限，游戏判断只在该操作内放开。 */
internal class FreeformWindowLimit(private val readLimit: () -> Int) {
    private data class Adding(val stack: Any?, val limit: Int)
    private val adding = ThreadLocal<Adding>()

    val limit: Int get() = adding.get()?.limit ?: readLimit()

    fun useTotalLimitForGame(stack: Any?): Boolean {
        val operation = adding.get() ?: return false
        return operation.limit > 0 && operation.stack === stack
    }

    fun <T> withAdding(stack: Any?, block: () -> T): T {
        val previous = adding.get()
        adding.set(Adding(stack, readLimit()))
        try {
            return block()
        } finally {
            if (previous == null) adding.remove() else adding.set(previous)
        }
    }
}
