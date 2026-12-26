package io.github.a13e300.myinjector.bili

internal enum class BiliPlayAbility(val id: Int, val title: String, val legacyGetter: String?) {
    CAST(2, "投屏", "getCastConf"),
    BACKGROUND(9, "后台播放", "getBackgroundPlayConf"),
    SMALL_WINDOW(23, "小窗播放", "getSmallWindowConf"),
    LISTEN(36, "听视频", null),
}

internal data class BiliPlayRestriction(
    val supported: Boolean,
    val disabled: Boolean,
    val reason: String = "",
    val scenes: List<String> = emptyList(),
)

internal data class BiliPlayRestrictions(val values: Map<BiliPlayAbility, BiliPlayRestriction>) {
    fun text(): String = BiliPlayAbility.entries.joinToString("\n\n") { ability ->
        val value = values[ability]
        if (value == null) "${ability.title}：接口未返回" else buildString {
            append(ability.title).append("：")
            append(when {
                !value.supported && value.disabled -> "不支持，已禁用"
                !value.supported -> "不支持"
                value.disabled -> "已禁用"
                value.scenes.isNotEmpty() -> "部分场景受限"
                else -> "无限制"
            })
            if (value.reason.isNotBlank()) append("\n原因：").append(value.reason)
            if (value.scenes.isNotEmpty()) append("\n受限场景：")
                .append(value.scenes.distinct().joinToString("、", transform = ::biliPlaySceneName))
        }
    }
}

internal fun biliPlaySceneName(value: String): String = when (value) {
    "1", "PREMIERE" -> "首映（PREMIERE，1）"
    "0", "UNKNOWN_SCENE" -> "未知场景（0）"
    else -> "未知场景（$value）"
}

/** CID 对应当前分 P 或剧集。只有 CID 缺失时才用 aid，不回退到其他分 P 的数据。 */
internal data class BiliPlayTarget(val aid: Long, val cid: Long) {
    val key: Pair<Boolean, Long> get() = if (cid > 0) true to cid else false to aid
    val valid: Boolean get() = cid > 0 || aid > 0
}

/** 保存接口原值，不从已经解除限制的响应反推。 */
internal class BiliPlayRestrictionStore {
    private val values = object : LinkedHashMap<Pair<Boolean, Long>, BiliPlayRestrictions>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Boolean, Long>, BiliPlayRestrictions>?) = size > 256
    }
    private val observers = mutableListOf<(BiliPlayTarget) -> Unit>()

    fun record(target: BiliPlayTarget, restrictions: BiliPlayRestrictions) {
        if (!target.valid || restrictions.values.isEmpty()) return
        val notify = synchronized(this) {
            if (values[target.key] == restrictions) return
            values[target.key] = restrictions
            observers.toList()
        }
        notify.forEach { it(target) }
    }

    @Synchronized fun text(target: BiliPlayTarget): String = values[target.key]?.text() ?: "尚未获取当前视频的播放限制信息"

    @Synchronized fun observe(observer: (BiliPlayTarget) -> Unit): () -> Unit {
        observers += observer
        return { synchronized(this) { observers -= observer } }
    }
}
