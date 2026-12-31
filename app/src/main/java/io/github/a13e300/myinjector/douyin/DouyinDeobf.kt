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

internal fun locateDouyinEmojiImageLoader(bridge: DexKitBridge): Map<String, ObfsInfo> {
    val create = bridge.findMethod {
        matcher {
            declaredClass("com.ss.android.ugc.aweme.comment.ui.ImageDetailActivity")
            name("onCreate")
            paramTypes("android.os.Bundle")
        }
    }.single()
    val load = create.invokes.distinctBy { it.descriptor }.single { method ->
        Modifier.isStatic(method.modifiers) && method.returnTypeName == "void" &&
            method.paramTypeNames.size == 1 && method.paramTypeNames[0].startsWith("X.") &&
            bridge.getClassData(method.paramTypeNames.single())!!.fields.any {
                it.typeName == "com.ss.android.ugc.aweme.base.model.UrlModel"
            }
    }
    val animate = create.usingFields.single {
        it.usingType == FieldUsingType.Write && it.field.className == load.paramTypeNames.single() &&
            it.field.typeName == "boolean"
    }.field
    return mapOf("load" to load.toObfsInfo(), "animate" to animate.toObfsInfo())
}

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

internal fun locateDouyinCommentMenu(bridge: DexKitBridge): Map<String, ObfsInfo> {
    val provider = bridge.findMethod {
        matcher {
            usingEqStrings("CommentLongPressItemProvider", "createVerticalItem")
            paramCount(2)
            returnType("java.util.List")
        }
    }.single()
    val click = bridge.findMethod {
        matcher {
            declaredClass("com.ss.android.ugc.aweme.comment.manager.longclickaction.actions.CopyActionItem")
            usingEqStrings("bpea-clipboard_for_comment_copy")
            paramTypes("int")
            returnType("void")
        }
    }.single()
    val aweme = click.invokes.distinctBy { it.descriptor }.single {
        Modifier.isStatic(it.modifiers) && it.paramTypeNames.size == 1 &&
            it.returnTypeName == "com.ss.android.ugc.aweme.feed.model.Aweme"
    }
    val style = provider.usingFields.single {
        it.usingType == FieldUsingType.Write && it.field.typeName == "int" &&
            it.field.className == "com.ss.android.ugc.aweme.sharer.panelmodel.base.ChannelModel"
    }.field
    val addItem = provider.invokes.distinctBy { it.descriptor }.single {
        it.className == "com.ss.android.ugc.aweme.sharer.panelmodel.base.PanelModel" &&
            it.paramTypeNames == listOf("int", "com.ss.android.ugc.aweme.sharer.panelmodel.base.ChannelModel")
    }
    val items = addItem.usingFields.map { it.field }.distinctBy { it.descriptor }.single {
        it.className == addItem.className && it.typeName == "android.util.SparseArray"
    }
    return mapOf("provider" to provider.toObfsInfo(), "click" to click.toObfsInfo(),
        "aweme" to aweme.toObfsInfo(), "style" to style.toObfsInfo(), "items" to items.toObfsInfo())
}

internal fun locateDouyinCommentRoute(bridge: DexKitBridge): ObfsInfo = bridge.findMethod {
    matcher {
        paramTypes("com.ss.android.ugc.aweme.feed.param.FeedParam", "android.content.Intent")
        returnType("void")
        usingEqStrings("uri_string", "cid", "force_load_reply_for_cid")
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

internal fun locateDouyinDownloadPermission(bridge: DexKitBridge): ObfsInfo = bridge.findMethod {
    matcher {
        declaredClass("com.ss.android.ugc.aweme.spi.ConsumerPermissionServiceImp")
        paramTypes("com.ss.android.ugc.aweme.feed.model.Aweme")
        usingEqStrings("下载通用场景")
    }
}.single().toObfsInfo()

internal fun locateDouyinBackgroundPlay(bridge: DexKitBridge): Map<String, ObfsInfo> {
    val enable = bridge.findMethod {
        matcher {
            paramTypes("com.ss.android.ugc.aweme.feed.model.Aweme")
            returnType("boolean")
            usingEqStrings("BgPlayFilterHelper", "shouldEnableBackgroundPlay(): enableBgPlay=")
        }
    }.single()
    val filters = enable.invokes.distinctBy { it.descriptor }.filter {
        Modifier.isStatic(it.modifiers) && it.className == enable.className &&
            it.paramTypeNames == enable.paramTypeNames && it.returnTypeName == "boolean"
    }
    val copyright = filters.single { method ->
        method.usingFields.any {
            it.usingType == FieldUsingType.Read &&
                it.field.className == "com.ss.android.ugc.aweme.feed.model.AwemeStatus"
        }
    }
    val video = filters.single { it.descriptor != copyright.descriptor }
    return mapOf("enable" to enable.toObfsInfo(), "copyright" to copyright.toObfsInfo(),
        "video" to video.toObfsInfo())
}

internal fun locateDouyinBackgroundPlayLabel(bridge: DexKitBridge): Map<String, ObfsInfo> {
    val presenter = bridge.findMethod {
        matcher {
            declaredClass("com.ss.android.ugc.aweme.feed.quick.presenter.FeedReportWarnPresenter")
            name("onBindSafe")
            paramTypes("com.ss.android.ugc.aweme.kiwi.model.QModel")
        }
    }.single()
    val finish = presenter.invokes.distinctBy { it.descriptor }.single {
        Modifier.isStatic(it.modifiers) && it.returnTypeName == "void" && it.paramTypeNames == listOf(
            "com.ss.android.ugc.aweme.feed.model.Aweme", "java.lang.String", "android.widget.LinearLayout",
            "android.view.View\$OnClickListener", "java.lang.Runnable")
    }
    val reset = presenter.invokes.distinctBy { it.descriptor }.single {
        it.className == finish.className && it.returnTypeName == "void" &&
            it.paramTypeNames == listOf("android.widget.LinearLayout")
    }
    val companion = presenter.usingFields.map { it.field }.distinctBy { it.descriptor }.single {
        it.className == presenter.className && it.name == "Companion"
    }.typeName
    val visible = presenter.invokes.distinctBy { it.descriptor }.single {
        it.className == companion && Modifier.isStatic(it.modifiers) && it.returnTypeName == "boolean" &&
            it.paramTypeNames == listOf("com.ss.android.ugc.aweme.feed.model.VideoItemParams")
    }
    val component = finish.callers.distinctBy { it.descriptor }.single { method ->
        method.declaredClass!!.interfaces.any { it.name == "com.ss.android.ugc.aweme.kiwi.flux.IComponent" }
    }
    return mapOf("presenter" to presenter.toObfsInfo(), "component" to component.toObfsInfo(),
        "finish" to finish.toObfsInfo(), "reset" to reset.toObfsInfo(), "visible" to visible.toObfsInfo())
}

internal fun locateDouyinOwnPost(bridge: DexKitBridge): ObfsInfo = bridge.findMethod {
    matcher {
        declaredClass("com.ss.android.ugc.aweme.feed.long_press_panel.modules.business.homepage.LppDownloadModule")
        paramTypes("com.ss.android.ugc.aweme.feed.long_press_panel.model.LongPressPanelParams")
        returnType("int")
    }
}.single().invokes.single {
    it.className == "com.ss.android.ugc.aweme.feed.utils.AwemeUtils" &&
        it.paramTypeNames == listOf("com.ss.android.ugc.aweme.feed.model.Aweme") &&
        it.returnTypeName == "boolean"
}.toObfsInfo()

internal fun locateDouyinDownloadAction(bridge: DexKitBridge): ObfsInfo = bridge.findMethod {
    matcher {
        name("execute")
        paramTypes("android.content.Context", "com.ss.android.ugc.aweme.sharer.ui.SharePackage")
        returnType("void")
        usingEqStrings("DownloadAction", "downloadAction hidden but invoke ")
    }
}.single().toObfsInfo()

internal fun locateDouyinAudioMenu(bridge: DexKitBridge): Map<String, ObfsInfo> {
    val create = bridge.findMethod {
        matcher {
            declaredClass("com.ss.android.ugc.aweme.feed.long_press_panel.modules.business.homepage.LppDownloadModule")
            paramTypes("android.content.Context", "android.view.ViewGroup")
            returnType("android.view.View")
        }
    }.single()
    val item = create.invokes.distinctBy { it.descriptor }.single {
        Modifier.isStatic(it.modifiers) &&
            it.returnTypeName == "com.ss.android.ugc.aweme.feed.long_press_panel.ui.framework.LongPressPanelCommonItemView" &&
            it.paramTypeNames == listOf("android.content.Context",
                "com.ss.android.ugc.aweme.feed.long_press_panel.model.LongPressPanelParams")
    }
    val dismiss = bridge.findMethod {
        matcher {
            declaredClass("com.ss.android.ugc.aweme.feed.long_press_panel.modules.LongPressPanelAbsModule")
            paramCount(0)
            returnType("void")
        }
    }.single { method ->
        method.invokes.any { it.className == "androidx.lifecycle.LiveData" && it.methodName == "setValue" }
    }
    return mapOf("item" to item.toObfsInfo(), "dismiss" to dismiss.toObfsInfo())
}

internal fun locateDouyinRealDownload(bridge: DexKitBridge, actionClass: String): ObfsInfo = bridge.findMethod {
    matcher {
        declaredClass(actionClass)
        paramTypes("com.ss.android.ugc.aweme.sharer.ui.SharePackage")
        returnType("void")
        usingEqStrings("realDownload")
    }
}.single().toObfsInfo()

internal fun locateDouyinDownloadStatusResult(bridge: DexKitBridge): ObfsInfo = bridge.findMethod {
    matcher {
        name("accept")
        paramTypes("java.lang.Object")
        returnType("void")
        usingEqStrings("download_test", "resp status", "该视频已删除")
    }
}.single().toObfsInfo()

internal fun locateDouyinOriginalDownload(bridge: DexKitBridge): Map<String, ObfsInfo> {
    val gallery = bridge.findMethod {
        matcher { usingEqStrings("GalleryShareHelper_<init>_mHandler") }
    }.single().declaredClass!!
    val start = gallery.methods.single {
        it.returnTypeName == "void" && it.paramTypeNames == listOf(
            "com.ss.android.ugc.aweme.feed.model.Aweme", "java.lang.String")
    }
    val setup = start.invokes.single {
        it.isConstructor && it.paramTypeNames == listOf(gallery.name,
            "com.ss.android.ugc.aweme.feed.model.Aweme", "java.lang.String")
    }.declaredClass!!.methods.single {
        it.returnTypeName == "void" && it.paramTypeNames == listOf("boolean")
    }
    val play = setup.invokes.distinctBy { it.descriptor }.single {
        it.className == "com.ss.android.ugc.aweme.feed.model.Video" &&
            it.paramTypeNames.isEmpty() &&
            it.returnTypeName == "com.ss.android.ugc.aweme.feed.model.VideoUrlModel"
    }
    val process = bridge.findMethod {
        matcher { usingEqStrings("WaterMarkComposer download filePath size == 0: ") }
    }.single()
    val flags = process.usingFields.filter {
        it.usingType == FieldUsingType.Read && it.field.className == gallery.name &&
            it.field.typeName == "boolean"
    }.distinctBy { it.field.descriptor }.map { it.field }
    check(flags.size == 3) { "Unexpected Douyin watermark flags: $flags" }
    val success = gallery.methods.single { method ->
        method.returnTypeName == "void" && method.paramTypeNames == listOf("java.lang.Boolean") &&
            method.invokes.any {
                it.className == "com.ss.android.ugc.aweme.video.FileHelper" &&
                    it.paramTypeNames == listOf("java.lang.String") && it.returnTypeName == "boolean"
            }
    }
    val photos = bridge.findMethod {
        // 41.4 把调度器构造代码内联到了外部 Runnable，取消任务的方法仍在调度器内。
        matcher { usingEqStrings("the running multi pic task is canceled, cur duration is ") }
    }.single().declaredClass!!.methods.single {
        it.returnTypeName == "void" && it.paramTypeNames.size == 5 &&
            it.paramTypeNames.take(2) == listOf("android.content.Context", "java.util.List") &&
            it.paramTypeNames.last() == "com.ss.android.ugc.aweme.feed.model.Aweme"
    }
    return buildMap {
        put("videoSetup", setup.toObfsInfo())
        put("videoPlay", play.toObfsInfo())
        put("videoProcess", process.toObfsInfo())
        put("videoSuccess", success.toObfsInfo())
        put("photoDownload", photos.toObfsInfo())
        flags.forEachIndexed { index, flag -> put("watermark$index", flag.toObfsInfo()) }
    }
}
