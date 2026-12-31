package io.github.a13e300.myinjector.xhs

import android.graphics.Bitmap
import io.github.a13e300.myinjector.arch.ObfsInfo
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.callOrig
import io.github.a13e300.myinjector.arch.findClass
import io.github.a13e300.myinjector.arch.hookBefore
import io.github.a13e300.myinjector.arch.hookReplace
import io.github.a13e300.myinjector.arch.toObfsInfo
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod
import java.io.File

internal fun locateXhsOriginalLivePhoto(bridge: DexKitBridge): Map<String, ObfsInfo> {
    val videoUrl = bridge.findMethod {
        matcher {
            paramTypes("java.lang.String", "boolean")
            usingEqStrings("CommonImageS.getLiveVideoU")
        }
    }.single()
    val holderName = "com.xingin.notebase.entities.notedetail.DetailNoteFeedHolder"
    val model = videoUrl.declaredClass!!.fields.single { field ->
        bridge.getClassData(field.typeName)?.methods?.any { it.returnTypeName == holderName } == true
    }
    val holder = bridge.getClassData(model.typeName)!!.methods.single { it.returnTypeName == holderName }
    val note = bridge.getClassData(holderName)!!.methods.single {
        it.returnTypeName == "com.xingin.entities.notedetail.NoteFeed" && it.paramCount == 0
    }
    val images = bridge.findMethod {
        matcher {
            declaredClass = note.returnTypeName
            paramCount = 0
            returnType = "java.util.ArrayList"
            usingFields {
                add {
                    name = "imageList"
                    declaredClass = note.returnTypeName
                }
            }
        }
    }.single()
    val playback = bridge.getClassData("com.xingin.entities.video.VideoInfoV2")!!.methods.single {
        it.paramTypeNames == listOf("java.lang.String") && it.returnTypeName == "com.xingin.entities.VideoInfo"
    }
    val playbackUrl = bridge.getClassData(playback.returnTypeName)!!.fields.single { it.fieldName == "url" }
    val batch = bridge.findMethod {
        matcher {
            name = "toString"
            usingEqStrings("DownloadImage(fieldId=", ", livePhotoVideoPath=")
        }
    }.single().declaredClass!!.methods.single { it.isConstructor }
    val single = bridge.findMethod {
        matcher {
            name = "toString"
            usingEqStrings("FeedbackDownloadImage(fieldId=", ", livePhotoVideoPath=")
        }
    }.single().declaredClass!!.methods.single { it.isConstructor }
    val compose = bridge.findMethod {
        matcher {
            usingEqStrings("CommonLivePho.checkSaveSuc", "save live checkLivePhotoSave2System : imageFile.exists=")
        }
    }.single()
    val mux = compose.declaredClass!!.methods.single {
        it.paramCount == 3 && it.paramTypeNames.takeLast(2) == listOf("java.io.File", "java.io.File")
    }
    val muxers = bridge.findClass { matcher { superClass(compose.className) } }
        .flatMap { cls -> cls.methods.filter { it.paramTypeNames == mux.paramTypeNames } }
        .sortedBy { it.descriptor }
    check(muxers.isNotEmpty()) { "No live photo encoders" }
    return mapOf(
        "videoUrl" to videoUrl.toObfsInfo(), "model" to model.toObfsInfo(),
        "holder" to holder.toObfsInfo(), "note" to note.toObfsInfo(), "images" to images.toObfsInfo(),
        "playback" to playback.toObfsInfo(), "playbackUrl" to playbackUrl.toObfsInfo(),
        "batch" to batch.toObfsInfo(), "single" to single.toObfsInfo(),
    ) + muxers.associate { "mux.${it.descriptor}" to it.toObfsInfo() }
}

internal fun prepareXhsLivePhotoCover(source: File, directory: File, encodeJpeg: (File, File) -> Unit): File {
    val target = File.createTempFile("original_live_", ".jpg", directory)
    try {
        val jpeg = source.inputStream().use { it.read() == 0xff && it.read() == 0xd8 && it.read() == 0xff }
        if (jpeg) source.copyTo(target, overwrite = true) else encodeJpeg(source, target)
        check(target.length() > 0) { "Empty live photo cover" }
        return target
    } catch (t: Throwable) {
        target.delete()
        throw t
    }
}

internal fun hookXhsOriginalLivePhoto(
    creator: ObfsTableCreator,
    classLoader: ClassLoader,
    isEnabled: () -> Boolean,
    directory: File,
    decodeBitmap: (File) -> Bitmap,
) {
    val targets = locateXhsOriginalLivePhoto(creator.bridge)
    fun info(key: String) = creator.create("saveOriginalLivePhoto.$key") { targets.getValue(key) }
    fun method(key: String) = DexMethod(info(key).descriptor).getMethodInstance(classLoader)
        .apply { isAccessible = true }
    val model = DexField(info("model").descriptor).getFieldInstance(classLoader).apply { isAccessible = true }
    val holder = method("holder")
    val note = method("note")
    val images = method("images")
    val playback = method("playback")
    val playbackUrl = DexField(info("playbackUrl").descriptor).getFieldInstance(classLoader)
        .apply { isAccessible = true }
    val imageClass = classLoader.findClass("com.xingin.entities.ImageBean")
    val liveFileId = imageClass.getDeclaredMethod("getLivePhotoVideoFileId")
    val livePhoto = imageClass.getDeclaredMethod("getLivePhoto")
    val just = classLoader.findClass("io.reactivex.Observable").getDeclaredMethod("just", Any::class.java)

    for (key in listOf("batch", "single")) {
        DexMethod(info(key).descriptor).getConstructorInstance(classLoader).hookBefore(cond = isEnabled) { param ->
            if (!(param.args[6] as? String).isNullOrEmpty()) param.args[4] = true
        }
    }
    method("videoUrl").hookBefore(cond = isEnabled) { param ->
        val feed = note.invoke(holder.invoke(model.get(param.thisObject)))
        val image = (images.invoke(feed) as List<*>).firstOrNull {
            liveFileId.invoke(it) == param.args[0]
        } ?: error("No original live photo video for file id")
        val video = playback.invoke(livePhoto.invoke(image), "")
        val url = playbackUrl.get(video) as String
        check(url.isNotEmpty()) { "Empty original live photo video URL" }
        // 使用播放地址，跳过生成带水印视频的接口
        param.result = just.invoke(null, url)
    }
    for (key in targets.keys.filter { it.startsWith("mux.") }) {
        val mux = method(key)
        mux.hookReplace(cond = isEnabled) { param ->
            // 合成器需要 JPEG，且部分机型会删除输入封面，不能直接交出图片缓存
            val cover = prepareXhsLivePhotoCover(param.args[1] as File, directory) { source, target ->
                val bitmap = decodeBitmap(source)
                try {
                    target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it)) }
                } finally {
                    bitmap.recycle()
                }
            }
            try {
                val args = param.args.copyOf().apply { this[1] = cover }
                mux.callOrig(param.thisObject, *args)
            } finally {
                cover.delete()
            }
        }
    }
}
