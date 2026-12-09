package io.github.a13e300.myinjector.telegram

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.URLSpan
import io.github.a13e300.myinjector.arch.ObfsInfo
import io.github.a13e300.myinjector.arch.hook
import io.github.a13e300.myinjector.bridge.HookParam
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.wrap.DexMethod
import java.util.concurrent.ConcurrentHashMap

class LiteralQuoteMarkdown : MyDynHook("literalQuoteMarkdown") {
    override fun isFeatureEnabled(): Boolean = TelegramHandler.settings.literalQuoteMarkdown

    override fun onHook() {
        val creator = TelegramHandler.creator
        val found by lazy { findLiteralQuoteMarkdown(creator.bridge) }
        val getEntities = creator.create("LiteralQuoteMarkdown.entities") {
            val descriptor = found.getValue("entities")
            DexMethod(descriptor).let { ObfsInfo(it.className, it.name, descriptor) }
        }
        val quote = creator.create("LiteralQuoteMarkdown.quote") { ObfsInfo(found.getValue("quote"), "") }
        val quoteClass = findClass(quote.className)
        val url = findClass("org.telegram.tgnet.TLRPC\$MessageEntity").getField("url")
        val active = ConcurrentHashMap<HookParam, QuoteMarkdownText>()
        DexMethod(getEntities.descriptor).getMethodInstance(classLoader).hook(before = { param ->
            if (!isEnabled() || param.args[2] != true) return@hook
            @Suppress("UNCHECKED_CAST")
            val message = param.args[0] as Array<CharSequence?>
            val source = message.firstOrNull() as? Spanned ?: return@hook
            val ranges = source.getSpans(0, source.length, quoteClass).map {
                source.getSpanStart(it) until source.getSpanEnd(it)
            }
            // Link targets can contain letters absent from the visible text.
            val urls = source.getSpans(0, source.length, URLSpan::class.java).joinToString("\n") { it.url }
            val text = QuoteMarkdownText.protect(source.toString(), ranges, urls) ?: return@hook
            // Copy spans onto the masked text without changing the editor itself.
            message[0] = copySpans(text.masked, source)
            active[param] = text
        }, after = { param ->
            // Restore even if the feature was disabled during this invocation.
            val text = active.remove(param) ?: return@hook
            @Suppress("UNCHECKED_CAST")
            val message = param.args[0] as Array<CharSequence?>
            message[0]?.let { message[0] = copySpans(text.restore(it.toString()), it) }
            // Native URL entities may contain text copied from the masked input.
            (param.result as? List<*>)?.filterNotNull()?.forEach { entity ->
                (url.get(entity) as? String)?.let { url.set(entity, text.restore(it)) }
            }
        })
    }

    private fun copySpans(text: String, source: CharSequence): CharSequence {
        if (source !is Spanned) return text
        return SpannableStringBuilder(text).also {
            TextUtils.copySpansFrom(source, 0, source.length, Any::class.java, it, 0)
        }
    }
}

internal fun findLiteralQuoteMarkdown(bridge: DexKitBridge): Map<String, String> {
    val controller = telegramApiClass(bridge, "org.telegram.messenger.MediaDataController")
    val entities = bridge.findMethod { matcher {
        declaredClass(controller)
        paramTypes("java.lang.CharSequence[]", "boolean", "boolean")
        returnType("java.util.ArrayList")
        usingEqStrings("`", "```")
    } }.single()
    val quote = entities.usingFields.mapNotNull { it.field.declaredClass }.distinctBy { it.name }.single {
        it.interfaces.any { type -> type.name == "android.text.style.LeadingMarginSpan" }
    }
    return mapOf("entities" to entities.descriptor, "quote" to quote.name)
}
