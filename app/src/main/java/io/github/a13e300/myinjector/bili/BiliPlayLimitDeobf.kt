package io.github.a13e300.myinjector.bili

import io.github.a13e300.myinjector.arch.ObfsInfo
import io.github.a13e300.myinjector.arch.toObfsInfo
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.FieldUsingType

internal fun locateBiliKArcSupport(bridge: DexKitBridge): ObfsInfo {
    val text = bridge.findMethod { matcher {
        declaredClass("com.bapis.bilibili.playershared.KArcConf")
        usingEqStrings("KArcConf(isSupport=")
    } }.single()
    return text.usingFields.first {
        it.usingType == FieldUsingType.Read && it.field.className == text.className && it.field.typeName == "boolean"
    }.field.toObfsInfo()
}

/** 新版普通视频与番剧共用 Archive 状态，CID 随选集更新。 */
internal fun locateBiliRestrictionMenu(bridge: DexKitBridge): Map<String, ObfsInfo> {
    val bind = bridge.findMethod { matcher {
        usingEqStrings("Archive initial view has already been bound")
    } }.single()
    val flows = bind.usingFields.filter {
        it.usingType == FieldUsingType.Read && it.field.className == bind.className &&
            it.field.typeName == "kotlinx.coroutines.flow.MutableStateFlow"
    }.map { it.field }.distinctBy { it.descriptor }
    // 初始化依次写入 BVID、CID、版权、时长、AV 号、标题，读取相同的 Flow 可跟随切集。
    check(flows.size == 6)
    check(bind.invokes.filter { it.methodName in setOf("getBvid", "getCid", "getCopyright", "getDuration", "getAid", "getTitle") }
        .map { it.methodName } == listOf("getBvid", "getCid", "getCopyright", "getDuration", "getAid", "getTitle"))
    val result = mutableMapOf("aid" to flows[4].toObfsInfo(), "cid" to flows[1].toObfsInfo())
    for ((key, owner) in listOf(
        "ugc" to "com.bilibili.ship.theseus2.ugc.intro.kingposition.UgcKingPositionService",
        "ogv" to "com.bilibili.ship.theseus2.ogv.intro.kingposition.OgvKingPositionShareService",
    )) {
        fun field(ownerName: String, typeName: String) = bridge.findField { matcher {
            declaredClass(ownerName); type(typeName)
        } }.single().toObfsInfo()
        result["$key.owner"] = field("$owner\$createSharePanel\$callback\$1", owner)
        result["$key.archive"] = field(owner, bind.className)
        result["$key.context"] = field(owner, "kntr.common.trio.vertex.VertexContext")
    }
    return result
}
