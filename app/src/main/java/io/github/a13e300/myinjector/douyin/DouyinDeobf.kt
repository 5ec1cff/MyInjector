package io.github.a13e300.myinjector.douyin

import io.github.a13e300.myinjector.arch.ObfsInfo
import io.github.a13e300.myinjector.arch.toObfsInfo
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.FieldUsingType
import java.lang.reflect.Modifier

internal fun locateDouyinEmojiDetail(bridge: DexKitBridge): ObfsInfo = bridge.findMethod {
    matcher {
        declaredClass("com.ss.android.ugc.aweme.emoji.service.EmojiServiceImpl")
        usingEqStrings("short_video_comment_emoji")
        paramCount(1)
        returnType("void")
    }
}.single().toObfsInfo()

internal fun locateDouyinImageDownload(bridge: DexKitBridge, downloadField: String): ObfsInfo = bridge.findMethod {
    matcher {
        declaredClass("com.ss.android.ugc.aweme.comment.model.CommentImageStruct")
        paramCount(0)
        returnType("com.ss.android.ugc.aweme.base.model.UrlModel")
    }
}.single { method ->
    method.usingFields.any {
        it.usingType == FieldUsingType.Read && it.field.className == method.className &&
            it.field.name == downloadField
    }
}.toObfsInfo()

internal fun locateDouyinCopyLink(bridge: DexKitBridge): ObfsInfo = bridge.findMethod {
    matcher {
        name("execute")
        paramTypes("android.content.Context", "com.ss.android.ugc.aweme.sharer.ui.SharePackage")
        returnType("void")
        usingEqStrings("LinkSharePlatformAction", "source_url_empty")
    }
}.single().toObfsInfo()

internal fun locateDouyinShareAweme(bridge: DexKitBridge): ObfsInfo = bridge.findMethod {
    matcher {
        declaredClass("com.ss.android.ugc.aweme.feed.share.VideoShareLinkParams")
        paramTypes("com.ss.android.ugc.aweme.sharer.ui.SharePackage")
        returnType("java.lang.String")
    }
}.flatMap { it.usingFields }.filter {
    it.usingType == FieldUsingType.Read &&
        it.field.typeName == "com.ss.android.ugc.aweme.feed.model.Aweme"
}.distinctBy { it.field.descriptor }.single().field.toObfsInfo()

internal fun locateDouyinPhotoCaption(bridge: DexKitBridge): Map<String, ObfsInfo> {
    val title = bridge.findMethod {
        matcher {
            declaredClass("com.bytedance.ies.ugc.aweme.photos.detail.flow.card.photos.extras.caption.TitleTextPresenter")
        }
    }.flatMap { it.invokes }.filter {
        Modifier.isStatic(it.modifiers) && it.returnTypeName == "java.lang.String" &&
            it.paramTypeNames == listOf("com.ss.android.ugc.aweme.feed.model.Aweme")
    }.distinctBy { it.descriptor }.single()
    val body = bridge.findMethod {
        matcher {
            declaredClass("com.bytedance.ies.ugc.aweme.photos.detail.flow.card.photos.extras.caption.TitleDescTextPresenter")
        }
    }.flatMap { it.invokes }.filter {
        it.className == title.className && it.descriptor != title.descriptor &&
            Modifier.isStatic(it.modifiers) && it.returnTypeName == "java.lang.String" &&
            it.paramTypeNames == title.paramTypeNames
    }.distinctBy { it.descriptor }.single()
    return mapOf("title" to title.toObfsInfo(), "body" to body.toObfsInfo())
}
