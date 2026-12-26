package io.github.a13e300.myinjector.bili

import io.github.a13e300.myinjector.arch.ObfsInfo
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.toObfsInfo
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.enums.StringMatchType
import org.luckypray.dexkit.result.FieldUsingType

internal fun locateBiliCommentEmote(bridge: DexKitBridge): Map<String, ObfsInfo> {
    val content = bridge.findMethod { matcher {
        addUsingString("kntr.common.comment.card.ui.EmotePreviewContent (EmotePreview.kt:", StringMatchType.StartsWith)
        returnType("void")
    } }.single()
    val emote = bridge.findMethod { matcher {
        declaredClass(content.paramTypeNames.first())
        usingEqStrings("Emote(id=", ", packageId=", ", text=", ", url=", ", animUrl=", ", jumpTitle=")
        name = "toString"
    } }.single()
    val fields = emote.usingFields.filter {
        it.usingType == FieldUsingType.Read && it.field.className == emote.className
    }.map { it.field }.distinctBy { it.descriptor }
    // 模型按 id、packageId、text、size、url、animUrl、jumpTitle 的顺序输出。
    val texts = fields.filter { it.typeName == "java.lang.String" }
    val text = content.invokes.distinctBy { it.descriptor }.single {
        it.className == "androidx.compose.foundation.text.BasicTextKt" &&
            it.methodName.startsWith("BasicText-") && it.paramTypeNames.first() == "java.lang.String"
    }
    check(text.paramTypeNames == listOf(
        "java.lang.String", "androidx.compose.ui.Modifier", "androidx.compose.ui.text.TextStyle",
        "kotlin.jvm.functions.Function1", "int", "boolean", "int", "int",
        "androidx.compose.ui.graphics.ColorProducer", "androidx.compose.foundation.text.TextAutoSize",
        "androidx.compose.runtime.Composer", "int", "int",
    ))
    return mapOf(
        "content" to content.toObfsInfo(), "text" to text.toObfsInfo(),
        "packageId" to fields.filter { it.typeName == "long" }[1].toObfsInfo(),
        "emoteText" to texts[0].toObfsInfo(), "jumpTitle" to texts[3].toObfsInfo(),
    )
}

internal fun biliCommentEmoteMembers(creator: ObfsTableCreator): Map<String, ObfsInfo> {
    val found by lazy { locateBiliCommentEmote(creator.bridge) }
    return listOf("content", "text", "packageId", "emoteText", "jumpTitle").associateWith { key ->
        creator.create("commentEmote.$key") { found.getValue(key) }
    }
}
