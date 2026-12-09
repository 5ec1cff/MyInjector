package io.github.a13e300.myinjector.telegram

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import io.github.a13e300.myinjector.arch.currentApplication
import io.github.a13e300.myinjector.arch.findBaseActivity
import io.github.a13e300.myinjector.arch.hookAllAfter
import io.github.a13e300.myinjector.logE
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.nodes.Entities
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import java.io.File

// 支持导入和使用自定义 emoji 文本映射
// 参见： https://github.com/5ec1cff/my-tg-emoji
object CustomEmojiMapping : MyDynHook("customEmojiMapping") {
    override fun isFeatureEnabled(): Boolean = TelegramHandler.settings.customEmojiMapping

    sealed class Emoji
    data class SingleEmoji(val id: String, val text: String) : Emoji()
    data class MultiEmojiItem(val id: String, val text: String, val key: String)
    data class MultiEmoji(val list: List<MultiEmojiItem>) : Emoji()

    // emoji name -> (emoji id, emoji)
    data class EmotionMap(
        val map: Map<String, Emoji>,
        val regex: Regex
    )

    private var _emotionMap: EmotionMap? = null

    private fun loadEmojiMapLegacy(data: JSONObject): EmotionMap {
        val mp = mutableMapOf<String, Emoji>()
        for (k in data.keys()) {
            val v = data.getJSONArray(k)
            when (v.get(0)) {
                is String -> {
                    val id = v.getString(0)
                    val name = v.getJSONArray(1).getString(0)
                    mp[k] = SingleEmoji(id, name)
                }

                is JSONArray -> {
                    val l = mutableListOf<MultiEmojiItem>()
                    for (i in 0 until v.length()) {
                        val item = v.getJSONArray(i)
                        val id = item.getString(0)
                        val name = item.getJSONArray(1).getString(0)
                        val key = item.getString(2)
                        val mei = MultiEmojiItem(id, name, key)
                        l.add(mei)
                    }
                    mp[k] = MultiEmoji(l)
                }

                else -> {
                    logE("unexpected value: ${v.get(0)}")
                }
            }
        }
        val regex = Regex(mp.keys.joinToString("|") { Regex.escape(it) })
        return EmotionMap(mp, regex)
    }

    private fun loadEmojiMap(data: JSONObject): EmotionMap {
        val packs = data.getJSONArray("packs")
        val mp = mutableMapOf<String, MutableList<MultiEmojiItem>>()
        val keyOrder: List<String> = (data.opt("key_order") as? JSONArray)?.let { o ->
            mutableListOf<String>().apply {
                for (i in 0 until o.length()) {
                    add(o.getString(i))
                }
            }
        } ?: emptyList()
        val comparator = object : Comparator<MultiEmojiItem> {
            override fun compare(
                p0: MultiEmojiItem,
                p1: MultiEmojiItem
            ): Int {
                val k0 = keyOrder.indexOf(p0.key).let { if (it == -1) keyOrder.size else it }
                val k1 = keyOrder.indexOf(p1.key).let { if (it == -1) keyOrder.size else it }
                if (k0 == k1) {
                    return p0.key.compareTo(p1.key)
                } else {
                    return k0.compareTo(k1)
                }
            }

        }
        for (i in 0 until packs.length()) {
            val pack = packs.getJSONObject(i)
            val emojis = pack.getJSONArray("emojis")
            val key = pack.opt("key") as? String ?: ""
            for (j in 0 until emojis.length()) {
                val emoji = emojis.getJSONObject(j)
                val name = emoji.getString("name")
                val tgId = emoji.getString("telegram_custom_emoji_id")
                val emojiStr = emoji.getString("emoji")
                val l = mp[name] ?: mutableListOf<MultiEmojiItem>().also { mp[name] = it }
                l.add(MultiEmojiItem(tgId, emojiStr, key))
            }
        }
        val m = mp.mapValues {
            if (it.value.size == 1) {
                val s = it.value.single()
                SingleEmoji(s.id, s.text)
            } else {
                it.value.sortWith(comparator)
                MultiEmoji(it.value)
            }
        }
        val regex = Regex(m.keys.joinToString("|") { Regex.escape(it) })
        return EmotionMap(m, regex)
    }

    private fun loadEmotionMap(json: String): EmotionMap {
        val data = JSONObject(json)
        if (data.has("packs")) {
            return loadEmojiMap(data)
        } else {
            return loadEmojiMapLegacy(data)
        }
    }

    private fun Context.getEmotionMapFile(): File {
        return File(getExternalFilesDir(""), "emotion_map.json")
    }

    val emotionMap: EmotionMap
        get() {
            val m = _emotionMap
            if (m == null) {
                synchronized(this) {
                    val m2 = _emotionMap
                    if (m2 == null) {
                        val f = currentApplication().getEmotionMapFile()
                        val mp = runCatching {
                            if (f.isFile)
                                loadEmotionMap(f.readText())
                            else null
                        }.onFailure {
                            logE("load emotion map from $f failed  ", it)
                        }.getOrNull() ?: EmotionMap(emptyMap(), Regex(""))
                        _emotionMap = mp
                        return mp
                    }
                    return m2
                }
            }
            return m
        }

    private fun hookPasteCustomEmoji() {
        ClipboardManager::class.java.hookAllAfter("getPrimaryClip", cond = ::isEnabled) { param ->
            // logD("afterHookedMethod: getPrimaryClip")
            val result = param.result as? ClipData ?: return@hookAllAfter
            if (result.itemCount == 0) return@hookAllAfter
            val item = result.getItemAt(0)
            val converted = convertClipboardText(item.text, item.htmlText, emotionMap) ?: return@hookAllAfter
            param.result = ClipData.newHtmlText("", converted.text, converted.html)
        }
    }

    internal data class ClipboardText(val text: String, val html: String)

    internal fun convertClipboardText(text: CharSequence?, html: String?, mp: EmotionMap): ClipboardText? {
        if (mp.map.isEmpty()) return null
        val original = text?.toString().orEmpty()
        val prefKeys = mutableListOf<String>()
        var prefix = ""
        if (original.startsWith("!!use:")) {
            val end = original.indexOfFirst { it == ' ' || it == '\n' }
            if (end != -1) {
                prefKeys.addAll(original.substring(6, end).split(","))
                prefix = original.substring(0, end)
            }
        }
        fun replacement(keyword: String): SingleEmoji? = when (val emoji = mp.map[keyword]) {
            is SingleEmoji -> emoji
            is MultiEmoji -> {
                var item: MultiEmojiItem? = null
                for (key in prefKeys) item = emoji.list.find { it.key == key }
                val selected = item ?: emoji.list.first()
                SingleEmoji(selected.id, selected.text)
            }
            null -> null
        }
        fun replaceText(value: String, start: Int = 0, escape: (String) -> String): ClipboardText? {
            val plain = StringBuilder()
            val rich = StringBuilder()
            var pos = start
            var changed = start != 0
            for (match in mp.regex.findAll(value, start)) {
                val emoji = replacement(match.value) ?: continue
                plain.append(value.substring(pos, match.range.first)).append(emoji.text)
                rich.append(escape(value.substring(pos, match.range.first)))
                    .append("<animated-emoji data-document-id=\"${emoji.id}\">&#${emoji.text.firstUnicodeChar()};</animated-emoji>")
                pos = match.range.last + 1
                changed = true
            }
            if (!changed) return null
            plain.append(value.substring(pos))
            rich.append(escape(value.substring(pos)))
            return ClipboardText(plain.toString(), rich.toString())
        }
        val plainStart = if (prefix.isEmpty()) 0 else prefix.length + 1
        if (html.isNullOrEmpty()) return replaceText(original, plainStart, String::toHtml)

        val document = Parser.htmlParser().setTrackPosition(true).parseInput(html, "")
        val nodes = mutableListOf<TextNode>()
        val ignoredTags = setOf("animated-emoji", "head", "script", "style")
        document.forEachNode { node ->
            if (node is TextNode && generateSequence(node.parent()) { it.parent() }.none {
                    it.normalName() in ignoredTags
                }) nodes += node
        }
        val first = nodes.firstOrNull { !it.wholeText.isBlank() }
        // Edit the original source ranges so tags, attributes and whitespace
        // outside the changed text nodes keep their original form.
        val converted = StringBuilder(html)
        var changed = false
        for (node in nodes.sortedByDescending { it.sourceRange().startPos() }) {
            val range = node.sourceRange()
            if (!range.isTracked) continue
            val value = node.wholeText
            var start = 0
            if (node === first && prefix.isNotEmpty() && value.startsWith(prefix)) {
                start = prefix.length
                if (value.getOrNull(start) == ' ' || value.getOrNull(start) == '\n') start++
            }
            val replaced = replaceText(value, start, Entities::escape) ?: continue
            converted.replace(range.startPos(), range.endPos(), replaced.html)
            changed = true
        }
        if (!changed) return null
        val plain = if (text != null) replaceText(original, plainStart, String::toHtml)?.text ?: original
            else Parser.parse(converted.toString(), "").body().wholeText()
        return ClipboardText(plain, converted.toString())
    }

    private const val IMPORT_EMOJI_REQUEST_CODE = 114514

    fun importEmojiMap(context: Context) {

        Toast.makeText(context, "选择一个 emoji 映射的 json 配置文件", Toast.LENGTH_SHORT)
            .show()
        val activity = context.findBaseActivity()
        activity.startActivityForResult(
            Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "*/*"
            },
            IMPORT_EMOJI_REQUEST_CODE
        )
    }

    private fun hookEmojiManage() {
        Activity::class.java.hookAllAfter("dispatchActivityResult") { param ->
            if (param.args[1] == IMPORT_EMOJI_REQUEST_CODE) {
                // logD("dispatchActivityResult: " + param.args[3])
                val ctx = param.thisObject as Activity
                (param.args[3] as? Intent)?.data?.let { url ->
                    ctx.contentResolver.openInputStream(url)?.let {
                        val text = it.readBytes().toString(Charsets.UTF_8)
                        val mp = try {
                            loadEmotionMap(text)
                        } catch (t: Throwable) {
                            logE("loadEmotionMap: ", t)
                            Toast.makeText(ctx, "load failed: $t", Toast.LENGTH_LONG).show()
                            return@hookAllAfter
                        }
                        synchronized(this@CustomEmojiMapping) {
                            _emotionMap = mp
                        }
                        ctx.getEmotionMapFile().writeText(text)
                        Toast.makeText(ctx, "加载成功", Toast.LENGTH_SHORT).show()
                        return@hookAllAfter
                    }
                }
                Toast.makeText(ctx, "未提供文件", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onHook() {
        hookPasteCustomEmoji()
        hookEmojiManage()
    }
}
