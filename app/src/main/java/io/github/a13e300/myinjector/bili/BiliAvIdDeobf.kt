package io.github.a13e300.myinjector.bili

import io.github.a13e300.myinjector.arch.ObfsInfo
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.toObfsInfo
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.FieldUsingType

internal fun locateBiliAvHeadline(bridge: DexKitBridge): Map<String, ObfsInfo> {
    val render = bridge.findMethod { matcher {
        usingEqStrings("AV", "bv.pattern_rule_bv_only")
        paramTypes("androidx.compose.ui.Modifier", "androidx.compose.runtime.Composer", "int")
        returnType("void")
    } }.single()
    val calls = render.invokes.distinctBy { it.descriptor }
    val aid = calls.single {
        it.className.startsWith("com.bilibili.ship.theseus2.ugc.intro.ugcheadline.") &&
            it.paramCount == 0 && it.returnTypeName == "long"
    }
    val bvid = calls.single {
        it.className == aid.className && it.paramCount == 0 && it.returnTypeName == "java.lang.String"
    }
    val helper = render.usingFields.filter {
        it.usingType == FieldUsingType.Read && it.field.className == render.className &&
            it.field.typeName == aid.className
    }.map { it.field }.distinctBy { it.descriptor }.single()
    val item = bridge.findMethod { matcher { usingEqStrings("UgcMetaItem(text=") } }.single()
        .declaredClass!!.methods.single { it.isConstructor }
    check(render.invokes.any { it.descriptor == item.descriptor })
    return mapOf("render" to render.toObfsInfo(), "helper" to helper.toObfsInfo(),
        "aid" to aid.toObfsInfo(), "bvid" to bvid.toObfsInfo(), "item" to item.toObfsInfo())
}

internal fun biliAvHeadlineMembers(creator: ObfsTableCreator): Map<String, ObfsInfo> {
    val found by lazy { locateBiliAvHeadline(creator.bridge) }
    return listOf("render", "helper", "aid", "bvid", "item").associateWith { key ->
        creator.create("showAv.$key") { found.getValue(key) }
    }
}

internal fun locateBiliLegacyVideoId(bridge: DexKitBridge): Map<String, ObfsInfo> {
    val component = bridge.getClassData("com.bilibili.ship.theseus.ugc.intro.ugcheadline.UgcIntroductionComponent")!!
    val update = bridge.findMethod { matcher { usingEqStrings("AV%d") } }.single {
        it.paramTypeNames.take(2) == listOf("android.widget.TextView", component.name) &&
            it.invokes.any { call -> call.className == "com.bilibili.droid.BVCompat" }
    }
    val helper = component.fields.single {
        it.typeName.startsWith("com.bilibili.ship.theseus.ugc.intro.ugcheadline.UgcHeadlineService\$")
    }
    val callback = bridge.getClassData(helper.typeName)!!
    val copy = callback.methods.single { it.paramTypeNames == listOf("java.lang.String", "boolean") }
    val service = callback.fields.single {
        it.typeName == "com.bilibili.ship.theseus.ugc.intro.ugcheadline.UgcHeadlineService"
    }
    val context = bridge.getClassData(service.typeName)!!.fields.single { it.typeName == "android.content.Context" }
    return mapOf("update" to update.toObfsInfo(), "helper" to helper.toObfsInfo(),
        "copy" to copy.toObfsInfo(), "service" to service.toObfsInfo(), "context" to context.toObfsInfo())
}
