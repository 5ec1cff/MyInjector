package io.github.a13e300.myinjector.douyin

import org.json.JSONObject

internal enum class DouyinFeature(val key: String, val title: String, val summary: String) {
    COMMENT_EMOJI("openStickerAsImage", "用图片方式打开评论表情",
        "全屏预览评论表情而不暂停视频，支持查看动图，并直接保存 HEIF、GIF 等原文件"),
    COMMENT_ORIGINAL("saveOriginalCommentImage", "保存无水印评论原图",
        "普通评论图片使用 origin_url 保存"),
    BETTER_SHARE("betterShare", "增强分享",
        "复制视频或图文的作者、完整文案和无追踪参数的原始链接，同时提供 HTML"),
    COMMENT_LINK("copyCommentLink", "复制评论链接",
        "评论菜单增加复制评论链接及内容，并修复打开评论链接的路由"),
    FORCE_SAVE("forceSave", "强制保存视频和图文",
        "补齐长按菜单中缺失或隐藏的保存项，启用置灰项并标注「（强制）」；处理作者关闭下载提示"),
    ORIGINAL_DOWNLOAD("originalDownload", "无水印保存视频和图文",
        "视频使用播放源并跳过水印及片尾合成，图文使用无水印图片源"),
    VIDEO_SAVE_SIZE("showVideoSize", "显示视频大小",
        "开启无水印保存时，在长按和分享菜单的保存按钮显示播放源大小；大小缺失时不显示，不联网探测"),
    PHOTO_AUDIO("savePhotoAudio", "保存图文音频",
        "图文长按菜单增加保存音频、查看音乐详情和所属账号主页；音频源文件保存到 Music/Douyin"),
    BACKGROUND_PLAY("allowAllVideoBackgroundPlay", "允许所有视频后台播放",
        "解除视频作品的后台播放限制，仍由抖音的后台播放开关控制"),
    BACKGROUND_PLAY_LABEL("showOriginalBackgroundPlay", "显示原始后台播放状态",
        "在作者声明栏显示「可后台播放」或「不可后台播放」，保留原有声明"),
}

internal data class DouyinHookConfig(
    private val enabled: Set<DouyinFeature> = DouyinFeature.entries.toSet(),
) {
    fun isEnabled(feature: DouyinFeature): Boolean = feature in enabled

    fun withFeature(feature: DouyinFeature, value: Boolean) =
        copy(enabled = if (value) enabled + feature else enabled - feature)

    fun toJson(): JSONObject = JSONObject().apply {
        DouyinFeature.entries.forEach { put(it.key, isEnabled(it)) }
    }

    companion object {
        fun fromJson(json: JSONObject) = DouyinHookConfig(
            DouyinFeature.entries.filter { json.optBoolean(it.key, true) }.toSet())
    }
}
