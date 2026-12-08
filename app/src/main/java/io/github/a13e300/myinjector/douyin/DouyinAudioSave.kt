package io.github.a13e300.myinjector.douyin

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** 直接保存图文配乐源文件，不转码，不阻挡继续浏览。 */
internal object DouyinAudioSave {
    private val saving = ConcurrentHashMap.newKeySet<String>()
    private val main = Handler(Looper.getMainLooper())

    fun save(activity: Activity, source: DouyinAudioSource, reportError: (Throwable) -> Unit): Boolean {
        if (Build.VERSION.SDK_INT < 29 && activity.checkSelfPermission(
                Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 0x4d41)
            Toast.makeText(activity, "授予存储权限后再次保存", Toast.LENGTH_SHORT).show()
            return false
        }
        val context = activity.applicationContext
        if (!saving.add(source.postId)) {
            Toast.makeText(context, "该图文的音频正在保存", Toast.LENGTH_SHORT).show()
            return true
        }
        Toast.makeText(context, "正在保存音频", Toast.LENGTH_SHORT).show()
        thread(name = "DouyinSaveAudio") {
            val result = runCatching { download(context, source) }
            saving.remove(source.postId)
            result.exceptionOrNull()?.let(reportError)
            main.post {
                Toast.makeText(context, if (result.isSuccess) "音频已保存到 Music/Douyin"
                    else "音频保存失败：${result.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
            }
        }
        return true
    }

    private fun download(context: Context, source: DouyinAudioSource) {
        var failure: IOException? = null
        for (url in source.urls) {
            val connection = URL(url).openConnection() as HttpURLConnection
            var received = false
            try {
                connection.connectTimeout = 20_000
                connection.readTimeout = 30_000
                connection.useCaches = false
                connection.setRequestProperty("Accept-Encoding", "identity")
                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    throw IOException("下载音频失败：HTTP ${connection.responseCode}")
                }
                connection.inputStream.buffered().use { input ->
                    received = true
                    input.mark(64)
                    val header = ByteArray(64)
                    var count = 0
                    while (count < header.size) {
                        val size = input.read(header, count, header.size - count)
                        if (size < 0) break
                        count += size
                    }
                    input.reset()
                    val format = format(header.copyOf(count)) ?: throw IOException("无法识别音频格式")
                    write(context, source, input, connection.contentLengthLong, format)
                }
                return
            } catch (error: IOException) {
                // 已开始写文件后不换源，避免重复保存或掩盖存储错误。
                if (received) throw error
                failure = error
            } finally {
                connection.disconnect()
            }
        }
        throw failure ?: IOException("没有可用的音频地址")
    }

    private data class Format(val extension: String, val mime: String)

    private fun format(header: ByteArray): Format? {
        fun at(offset: Int, text: String) = header.size >= offset + text.length &&
            text.indices.all { header[offset + it].toInt() and 255 == text[it].code }
        return when {
            at(0, "ID3") -> Format("mp3", "audio/mpeg")
            at(4, "ftyp") -> Format("m4a", "audio/mp4")
            at(0, "OggS") -> Format("ogg", "audio/ogg")
            at(0, "fLaC") -> Format("flac", "audio/flac")
            at(0, "RIFF") && at(8, "WAVE") -> Format("wav", "audio/x-wav")
            header.size >= 2 && header[0].toInt() and 255 == 255 -> {
                val second = header[1].toInt() and 255
                when {
                    second and 0xf6 == 0xf0 -> Format("aac", "audio/aac")
                    second and 0xe0 == 0xe0 && second and 6 != 0 -> Format("mp3", "audio/mpeg")
                    else -> null
                }
            }
            else -> null
        }
    }

    private fun write(context: Context, source: DouyinAudioSource, input: InputStream,
                      expectedSize: Long, format: Format) {
        val title = source.title?.takeIf { it.isNotBlank() } ?: "douyin_audio"
        val safeTitle = title.replace(Regex("[\\p{Cntrl}/\\\\:*?\"<>|]"), "_").take(60)
        val name = "${safeTitle}_${source.postId}_${UUID.randomUUID().toString().take(8)}.${format.extension}"
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.MIME_TYPE, format.mime)
            put(MediaStore.Audio.Media.TITLE, title)
            put(MediaStore.Audio.Media.ARTIST, source.author)
            put(MediaStore.Audio.Media.IS_MUSIC, 1)
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Douyin")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            } else {
                @Suppress("DEPRECATION")
                val directory = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "Douyin")
                if (!directory.isDirectory && !directory.mkdirs()) throw IOException("无法创建音频目录")
                @Suppress("DEPRECATION")
                put(MediaStore.Audio.Media.DATA, File(directory, name).absolutePath)
            }
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("无法创建音频文件")
        try {
            val output = resolver.openOutputStream(uri) ?: throw IOException("无法写入音频文件")
            output.use {
                val size = input.copyTo(it)
                if (size == 0L || (expectedSize >= 0 && size != expectedSize)) throw IOException("音频下载不完整")
            }
            if (Build.VERSION.SDK_INT >= 29) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            }
        } catch (error: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
    }
}
