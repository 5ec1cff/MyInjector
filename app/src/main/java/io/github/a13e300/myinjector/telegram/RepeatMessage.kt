package io.github.a13e300.myinjector.telegram

import android.view.View
import android.widget.Toast
import io.github.a13e300.myinjector.arch.ObfsInfo
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.call
import io.github.a13e300.myinjector.arch.callOrig
import io.github.a13e300.myinjector.arch.getObj
import io.github.a13e300.myinjector.arch.getObjSAs
import io.github.a13e300.myinjector.arch.setObj
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.FieldUsingType
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod

// Ported from TMoe's HistoricalNewsOption, with an independent switch.
// https://github.com/cinit/TMoe
class RepeatMessage : MyDynHook("repeatMessage") {
    override fun isFeatureEnabled(): Boolean = TelegramHandler.settings.repeatMessage

    override fun onHook() {
        val chatClass = MessageMenuHook.initialize(classLoader)
        val menu = messageMenuMembers(TelegramHandler.creator)
        val members = repeatMembers(TelegramHandler.creator, chatClass.name,
            menu.getValue("createMenu").descriptor, menu.getValue("options").descriptor)
        val sender = MessageRepeater(classLoader, members)
        MessageMenuHook.register("repeatMessage", "复读", "msg_retry", ::isEnabled,
            { onHookError(it) }, sender::action)
    }
}

private class MessageRepeater(loader: ClassLoader, members: Map<String, ObfsInfo>) {
    private val fields = repeatFields.associateWith {
        DexField(members.getValue(it).descriptor).getFieldInstance(loader).apply { isAccessible = true }
    }
    private val methods = (repeatKeys - repeatFields.toSet()).associateWith {
        DexMethod(members.getValue(it).descriptor).getMethodInstance(loader).apply { isAccessible = true }
    }
    private val mentionName = loader.loadClass("org.telegram.tgnet.TLRPC\$TL_messageEntityMentionName")
    private val inputMention = loader.loadClass("org.telegram.tgnet.TLRPC\$TL_inputMessageEntityMentionName")
        .getDeclaredConstructor()
    private val inputUser = telegramApiMethod(loader, "org.telegram.messenger.MessagesController", "getInputUser", "long")
    private val messageId = telegramApiMethod(loader, "org.telegram.messenger.MessageObject", "getId")
    private val isSticker = telegramApiMethod(loader, "org.telegram.messenger.MessageObject", "isAnyKindOfSticker")
    private val isEmoji = telegramApiMethod(loader, "org.telegram.messenger.MessageObject", "isAnimatedEmoji")
    private val getDocument = telegramApiMethod(loader, "org.telegram.messenger.MessageObject", "getDocument")
    private val getMedia = telegramApiMethod(loader, "org.telegram.messenger.MessageObject", "getMedia", "org.telegram.tgnet.TLRPC\$Message")
    private val dice = loader.loadClass("org.telegram.tgnet.TLRPC\$TL_messageMediaDice")
    private val chatMethods = repeatChatApis().mapValues { (name, params) ->
        telegramApiMethod(loader, "org.telegram.messenger.ChatObject", name, *params.toTypedArray())
    }
    private val userMethods = listOf("isDeleted", "isReplyUser", "isBotForum").associateWith {
        telegramApiMethod(loader, "org.telegram.messenger.UserObject", it, "org.telegram.tgnet.TLRPC\$User")
    }
    private val blockedPeers = runCatching {
        telegramApiField(loader, "org.telegram.messenger.MessagesController", "blockePeers")
    }.getOrNull()

    private fun canChat(name: String, vararg args: Any?): Boolean {
        // R8 may inline canSendAnyMedia and reorder the other API arguments.
        if (name == "canSendAnyMedia") return repeatMediaApis().any { canChat(it, *args) }
        val method = chatMethods.getValue(name)
        val ordered = method.parameterTypes.map { type ->
            args.single { type.isInstance(it) || type == Int::class.javaPrimitiveType && it is Int }
        }.toTypedArray()
        return method.invoke(null, *ordered) as Boolean
    }

    private fun canSend(chat: Any): Boolean {
        val input = fields.getValue("input").get(chat) as? View ?: return false
        val restriction = fields.getValue("restrictionOverlay").get(chat) as? View
        if (restriction?.visibility == View.VISIBLE) return false
        if (!fields.getValue("searchVisible").getBoolean(chat)) return input.visibility == View.VISIBLE
        // Search hides both the composer and channel buttons, even in writable
        // chats. Check live rights instead of treating that layout as a ban.
        val buttons = fields.getValue("channelButtons").get(chat) as? View
        return buttons?.visibility != View.VISIBLE && canSendWhileSearching(chat)
    }

    private fun canSendWhileSearching(chat: Any): Boolean {
        val user = fields.getValue("currentUser").get(chat)
        if (user != null) {
            val id = user.getObj("id") as Long
            if (userMethods.getValue("isDeleted").invoke(null, user) == true || userMethods.getValue("isReplyUser").invoke(null, user) == true || id == 489000L) return false
            val blocked = blockedPeers?.get(chat.call("getMessagesController")!!)
            if (blocked?.let { value -> value?.let { (it.call("indexOfKey", id) as Int) >= 0 } == true } == true) return false
        }
        val currentChat = fields.getValue("currentChat").get(chat) ?: return true
        if (!canChat("canSendMessages", currentChat) && !canChat("canSendAnyMedia", currentChat)) return false
        val account = chat.call("getCurrentAccount") as Int
        val subscriber = canChat("isMonoForum", currentChat) &&
            !canChat("canManageMonoForum", account, currentChat)
        if (!subscriber) {
            val notJoined = canChat("isNotInChat", currentChat) && userMethods.getValue("isBotForum").invoke(null, user) != true
            val cannotWrite = !canChat("canWriteToChat", currentChat)
            val mustJoin = currentChat.getObj("join_to_send") == true || fields.getValue("thread").get(chat) == null ||
                canChat("isForum", currentChat)
            if ((notJoined || cannotWrite) && mustJoin) return false
            val topic = fields.getValue("forumTopic").get(chat)
            if (topic?.getObj("closed") == true && !canChat("canManageTopic", account, currentChat, topic)) return false
            if (methods.getValue("forumReplyRequired").invoke(chat) == true) return false
        }
        return true
    }

    fun action(chat: Any, message: Any): MessageMenuAction? {
        if (!canSend(chat)) return null
        // Snapshot the album before dismissing the menu clears selectedObjectGroup.
        val group = fields.getValue("group").get(chat)
        val messages = ArrayList<Any>()
        if (group == null) messages.add(message)
        else {
            @Suppress("UNCHECKED_CAST")
            messages.addAll(fields.getValue("groupMessages").get(group) as Collection<Any>)
            messages.sortBy { messageId.invoke(it) as Int }
        }
        return MessageMenuAction(click = click@ { view ->
            // Rights can change while the menu is open.
            if (!canSend(chat)) {
                MessageMenuHook.dismiss(chat)
                return@click
            }
            val controller = chat.call("getMessagesController")!!
            val dialogId = fields.getValue("dialog").getLong(chat)
            val thread = fields.getValue("thread").get(chat)
            val currentChat = fields.getValue("currentChat").get(chat)
            // AntiAntiCopy hooks this API. Check its original result for this
            // destination rather than relying on its global, possibly stale flag.
            val restricted = methods.getValue("chatNoForwards").callOrig(controller, currentChat) as Boolean ||
                (dialogId > 0 && methods.getValue("userNoForwards").callOrig(controller, dialogId) as Boolean) ||
            messages.any { fields.getValue("messageOwner").get(it).getObj("noforwards") == true }
            if (thread == null && !restricted) {
                try {
                    // Native forwarding handles slow mode, media restrictions
                    // and paid-message confirmation; retain TMoe's attribution.
                    val forward = methods.getValue("forward")
                    val args = mutableListOf<Any?>(ArrayList(messages), false, false, true, 0, 0L)
                    // Some forks retain the mono-forum/suggestion arguments
                    // that R8 folds into the six-argument Telegram method.
                    if (forward.parameterCount >= 7) {
                        args += methods.getValue("monoPeer").invoke(chat)
                    }
                    if (forward.parameterCount == 8) {
                        args += fields.getValue("suggestion").get(chat)
                    }
                    forward.invoke(chat, *args.toTypedArray())
                } finally {
                    MessageMenuHook.dismiss(chat)
                }
                return@click
            }

            // In threads and protected chats, TMoe repeats only the selected
            // sticker or text (including media captions), not the whole album.
            val owner = fields.getValue("messageOwner").get(message)
            val sticker = isSticker.invoke(message) == true && isEmoji.invoke(message) != true &&
                !dice.isInstance(getMedia.invoke(null, owner))
            val document = if (sticker) getDocument.invoke(message) else null
            val text = owner.getObj("message") as String?
            val sendArgs = methods.getValue("chatArgs").invoke(chat)
            val monoPeer = methods.getValue("monoPeer").invoke(chat) as Long
            val suggestion = fields.getValue("suggestion").get(chat)
            MessageMenuHook.dismiss(chat)
            if (document == null && text.isNullOrEmpty()) {
                Toast.makeText(view.context, "当前聊天仅支持复读文字或贴纸", Toast.LENGTH_SHORT).show()
                return@click
            }
            if (methods.getValue("slowMode").invoke(chat) != true) return@click
            val helper = chat.call("getSendMessagesHelper")!!
            if (document != null) {
                // Resolve ReplyQuote by the signature; its class is obfuscated.
                methods.getValue("sendSticker").invoke(helper, document, null, dialogId, thread, thread,
                    null, null, null, true, 0, 0, false, null, sendArgs, 0L, monoPeer, suggestion)
            } else {
                val factory = methods.getValue("textParams")
                val params = factory.invoke(null, *factory.parameterTypes.map {
                    val value: Any? = if (it == String::class.java) text else dialogId
                    value
                }.toTypedArray())
                fun set(name: String, value: Any?) { fields.getValue("params.$name").set(params, value) }
                set("notify", true)
                set("searchLinks", false)
                set("replyToMsg", thread)
                set("replyToTopMsg", thread)
                set("entities", copyEntities(owner.getObj("entities") as Collection<*>?, controller))
                set("sendMessageChatArguments", sendArgs)
                set("monoForumPeer", monoPeer)
                set("suggestionParams", suggestion)
                methods.getValue("sendText").invoke(helper, params)
            }
        })
    }

    private fun copyEntities(entities: Collection<*>?, controller: Any): ArrayList<Any>? {
        if (entities.isNullOrEmpty()) return null
        return entities.mapTo(ArrayList()) { entity ->
            requireNotNull(entity)
            if (mentionName.isInstance(entity)) {
                inputMention.newInstance().apply {
                    setObj("offset", entity.getObj("offset"))
                    setObj("length", entity.getObj("length"))
                    setObj("user_id", inputUser.invoke(controller, entity.getObj("user_id") as Long))
                }
            } else entity
        }
    }
}

private val repeatFields = listOf("messageOwner", "dialog", "thread", "suggestion", "group", "groupMessages", "currentChat", "input", "restrictionOverlay",
    "searchVisible", "channelButtons", "currentUser", "forumTopic") +
    listOf("notify", "searchLinks", "replyToMsg", "replyToTopMsg", "entities", "sendMessageChatArguments", "monoForumPeer", "suggestionParams").map { "params.$it" }
private val repeatKeys = repeatFields + listOf("forward", "slowMode", "monoPeer", "chatArgs",
    "sendSticker", "sendText", "textParams", "chatNoForwards", "userNoForwards", "forumReplyRequired")

private fun repeatMembers(creator: ObfsTableCreator, chat: String, menu: String, options: String): Map<String, ObfsInfo> {
    val found by lazy { findRepeatMessage(creator.bridge, chat, menu, options) }
    return repeatKeys.associateWith { key -> creator.create("RepeatMessage.$key") {
        val descriptor = found.getValue(key)
        if (key in repeatFields) {
            val field = DexField(descriptor)
            ObfsInfo(field.className, field.name, descriptor)
        } else {
            val method = DexMethod(descriptor)
            ObfsInfo(method.className, method.name, descriptor)
        }
    } }
}

internal fun findRepeatMessage(bridge: DexKitBridge, chat: String, createMenu: String, options: String): Map<String, String> {
    val message = telegramApiClass(bridge, "org.telegram.messenger.MessageObject")
    val suggestion = telegramApiClass(bridge, "org.telegram.messenger.MessageSuggestionParams")
    val chatArgs = telegramApiClass(bridge, "org.telegram.messenger.SendMessageChatArguments")
    val helper = telegramApiClass(bridge, "org.telegram.messenger.SendMessagesHelper")
    val params = telegramApiClass(bridge, "org.telegram.messenger.SendMessagesHelper\$SendMessageParams")
    val forward = telegramNamedMethod(bridge, chat, "forwardMessages", "java.util.ArrayList", "boolean", "boolean", "boolean", "int", "long", "long") ?: bridge.findMethod { matcher {
        declaredClass(chat); returnType("void")
        addInvoke { declaredClass(helper) }
    } }.single {
        val prefix = listOf("java.util.ArrayList", "boolean", "boolean", "boolean", "int", "long")
        it.paramTypeNames == prefix || it.paramTypeNames == prefix + listOf("long", suggestion)
    }
    val forwardFields = forward.usingFields.map { it.field }.distinctBy { it.descriptor }
    fun forwardField(type: String) = (bridge.getClassData(chat)!!.fields.singleOrNull {
        it.name == when (type) { "long" -> "dialog_id"; message -> "threadMessageObject"; else -> "" }
    } ?: forwardFields.single { it.className == chat && it.typeName == type }).descriptor
    // processSelectedOption first reads the selected album in its Retry branch;
    // the later GroupedMessages field holds the forwarding selection instead.
    val group = bridge.getMethodData(options)!!.usingFields.first { field ->
        field.field.className == chat && field.field.typeName != message && field.field.type.fields.any { it.typeName == "java.util.ArrayList" } &&
            field.field.type.fields.any { it.typeName == "long" } && field.field.type.fields.any { it.typeName == "boolean" } &&
            field.field.type.methods.any { it.paramTypeNames == listOf("int") && it.returnTypeName == message }
    }.field
    val groupClass = bridge.getClassData(group.typeName)!!
    val groupMessageCandidates = groupClass.fields.filter { field ->
        field.typeName == "java.util.ArrayList" && groupClass.methods.any { method ->
            method.paramTypeNames == listOf("int") && method.returnTypeName == message &&
                method.usingFields.any { it.field.descriptor == field.descriptor }
        }
    }
    check(groupMessageCandidates.size == 1)
    fun invoked(result: String) = forward.invokes.distinctBy { it.descriptor }.single {
        it.className == chat && it.paramCount == 0 && it.returnTypeName == result
    }.descriptor
    val sticker = bridge.findMethod { matcher {
        declaredClass(helper); returnType("void"); paramCount(17)
    } }.single { it.paramTypeNames.take(6) == listOf("org.telegram.tgnet.TLRPC\$Document", "java.lang.String", "long",
        message, message, "org.telegram.tgnet.tl.TL_stories\$StoryItem") }
    check(sticker.paramTypeNames.drop(8) == listOf("boolean", "int", "int", "boolean", "java.lang.Object", chatArgs, "long", "long", suggestion))
    val controller = telegramApiClass(bridge, "org.telegram.messenger.MessagesController")
    fun restriction(name: String, argument: String) = telegramApiMethod(bridge, "org.telegram.messenger.MessagesController", name, argument).descriptor
    // updateSecretStatus owns the full-send restriction overlay, separate from
    // the composer hidden by updateBottomOverlay for read-only destinations.
    val status = bridge.findMethod { matcher {
        declaredClass(chat); paramTypes(); returnType("void")
        usingTelegramResource(bridge, "string", "EncryptionProcessing")
        usingTelegramResource(bridge, "string", "SendMessageRestrictedForever")
    } }.single()
    val input = status.usingFields.map { it.field }.distinctBy { it.descriptor }.single {
        it.className == chat && (it.typeName == "org.telegram.ui.Components.ChatActivityEnterView" ||
            it.type.superClass?.name == "org.telegram.ui.Components.ChatActivityEnterView")
    }
    val statusCalls = scanTelegramDex(bridge, status).calls
    val processing = statusCalls.first { it.args.any { arg -> arg.isResource("EncryptionProcessing") } }
    val overlay = bridge.getClassData(chat)!!.fields.singleOrNull { it.name == "bottomOverlay" } ?: statusCalls.first { it.offset > processing.offset && it.method.name == "setVisibility" }
        .receiver!!.field!!
    check(overlay.className == chat && (overlay.typeName == "android.widget.FrameLayout" || overlay.type.superClass?.name == "android.widget.FrameLayout"))
    val bottomUpdate = bridge.findMethod { matcher {
        declaredClass(chat); paramTypes("boolean"); returnType("void")
        usingTelegramResource(bridge, "string", "OnlyPremiumCanMessage")
    } }.single()
    val openSearch = bridge.findMethod { matcher {
        declaredClass(chat); paramTypes("java.lang.String"); returnType("void")
        addInvoke { descriptor(telegramSearchMethod(bridge, "searchMessagesInChat").descriptor) }
    } }.single()
    val searchWrites = openSearch.usingFields.filter { it.usingType == FieldUsingType.Write }
        .map { it.field.descriptor }.toSet()
    val bottomFields = bottomUpdate.usingFields.map { it.field }.distinctBy { it.descriptor }
    val searchVisible = bottomFields.single { it.className == chat && it.typeName == "boolean" && it.descriptor in searchWrites }
    // canSendMessage reads only the encrypted chat and the channel buttons;
    // canScheduleMessage has additional calls and must not match here.
    val nativeCanSend = telegramNamedMethod(bridge, chat, "canSendMessage") ?: bridge.findMethod { matcher {
        declaredClass(chat); paramTypes(); returnType("boolean")
        addUsingField { type("org.telegram.tgnet.TLRPC\$EncryptedChat") }
        addInvoke { name("getVisibility"); paramTypes(); returnType("int") }
    } }.single { it.invokes.all { method -> method.name == "getVisibility" } }
    val buttons = scanTelegramDex(bridge, nativeCanSend).calls.single { it.method.name == "getVisibility" }.receiver!!.field!!
    val forumReply = telegramNamedMethod(bridge, chat, "shouldDisplaySwipeToLeftToReplyInForum") ?: bottomUpdate.invokes.distinctBy { it.descriptor }.single {
        it.className == chat && it.paramCount == 0 && it.returnTypeName == "boolean" &&
            it.invokes.any { method -> method.descriptor == telegramApiMethod(bridge, "org.telegram.messenger.ChatObject", "canManageTopic", "int", "org.telegram.tgnet.TLRPC\$Chat", "org.telegram.tgnet.TLRPC\$TL_forumTopic").descriptor }
    }
    val fullFactory = bridge.findMethod { matcher { declaredClass(params); returnType(params) } }.single {
        it.paramCount >= 27 && it.paramTypeNames.take(2) == listOf("java.lang.String", "java.lang.String") &&
            it.usingFields.count { field -> field.usingType == FieldUsingType.Write } == it.paramCount
    }
    val factoryFields = telegramFactoryFields(bridge, fullFactory)
    // Validate the full factory's argument order before mapping its field writes.
    check(fullFactory.paramTypeNames.slice(listOf(12, 13, 15, 17, 20)) ==
        listOf(message, message, "boolean", "java.util.ArrayList", "boolean"))
    val paramFields = mapOf("notify" to 20, "searchLinks" to 15, "replyToMsg" to 12, "replyToTopMsg" to 13, "entities" to 17)
        .mapValues { (_, index) -> factoryFields[index].descriptor }.toMutableMap()
    for ((name, type) in listOf("sendMessageChatArguments" to chatArgs, "suggestionParams" to suggestion)) {
        paramFields[name] = bridge.findField { matcher { declaredClass(params); type(type) } }.single().descriptor
    }
    val sendText = bridge.findMethod { matcher { declaredClass(helper); paramTypes(params); returnType("void") } }.single()
    val applyMono = bridge.findMethod { matcher {
        declaredClass(helper); paramTypes("org.telegram.tgnet.TLRPC\$TL_messages_sendMessage", "long")
        addUsingField { name("monoforum_peer_id") }
    } }.single()
    paramFields["monoForumPeer"] = bridge.getClassData(params)!!.fields.singleOrNull { it.name == "monoForumPeer" }?.descriptor
        ?: scanTelegramDex(bridge, sendText).calls.filter { it.method.descriptor == applyMono.descriptor }
            .mapNotNull { it.args[1]?.field }.distinctBy { it.descriptor }
            .single { it.className == params && it.typeName == "long" }.descriptor
    return mapOf(
        "messageOwner" to telegramApiField(bridge, "org.telegram.messenger.MessageObject", "messageOwner").descriptor,
        "input" to input.descriptor,
        "restrictionOverlay" to overlay.descriptor,
        "searchVisible" to searchVisible.descriptor,
        "channelButtons" to buttons.descriptor,
        "currentUser" to bottomFields.single { it.className == chat && it.typeName == "org.telegram.tgnet.TLRPC\$User" }.descriptor,
        "forumTopic" to bottomFields.single { it.className == chat && it.typeName == "org.telegram.tgnet.TLRPC\$TL_forumTopic" }.descriptor,
        "forumReplyRequired" to forumReply.descriptor,
        "forward" to forward.descriptor,
        "slowMode" to invoked("boolean"),
        "monoPeer" to if (bridge.getClassData("org.telegram.messenger.ChatObject") != null) bridge.findMethod { matcher {
            declaredClass(chat); paramTypes(); returnType("long")
            addInvoke { declaredClass("org.telegram.messenger.ChatObject"); name("isMonoForum") }
            addInvoke { declaredClass("org.telegram.messenger.ChatObject"); name("canManageMonoForum") }
        } }.single().descriptor else bridge.findMethod { matcher {
            declaredClass(chat); paramTypes(); returnType("long")
            addUsingField { type("org.telegram.tgnet.TLRPC\$Chat") }
            addInvoke { declaredClass(telegramApiClass(bridge, "org.telegram.messenger.ChatObject")); paramTypes("org.telegram.tgnet.TLRPC\$Chat") }
            usingNumbers(24)
        } }.single().descriptor,
        "dialog" to forwardField("long"),
        "thread" to forwardField(message),
        "suggestion" to bridge.findField { matcher { declaredClass(chat); type(suggestion) } }.single().descriptor,
        "group" to group.descriptor,
        "groupMessages" to groupMessageCandidates.single().descriptor,
        "currentChat" to bridge.findField { matcher {
            declaredClass(chat); type("org.telegram.tgnet.TLRPC\$Chat"); addReadMethod { descriptor(createMenu) }
        } }.single().descriptor,
        "chatArgs" to bridge.findMethod { matcher { declaredClass(chat); paramTypes(); returnType(chatArgs) } }.single().descriptor,
        "sendSticker" to sticker.descriptor,
        "sendText" to sendText.descriptor,
        "textParams" to bridge.findMethod { matcher { declaredClass(params); paramCount(2); returnType(params) } }.single { it.paramTypeNames.sorted() == listOf("java.lang.String", "long") }.descriptor,
        "chatNoForwards" to restriction("isChatNoForwards", "org.telegram.tgnet.TLRPC\$Chat"),
        "userNoForwards" to restriction("isUserNoForwards", "long")
    ) + paramFields.mapKeys { "params.${it.key}" }
}

internal fun repeatMediaApis(): List<String> {
    return listOf("canSendPhoto", "canSendVideo", "canSendRoundVideo", "canSendVoice", "canSendDocument", "canSendMusic", "canSendStickers")
}

internal fun repeatChatApis(): Map<String, List<String>> {
    val chat = "org.telegram.tgnet.TLRPC\$Chat"
    return (repeatMediaApis() + listOf("canSendMessages", "isMonoForum", "isNotInChat", "canWriteToChat", "isForum"))
        .associateWith { listOf(chat) } + mapOf(
            "canManageMonoForum" to listOf("int", chat),
            "canManageTopic" to listOf("int", chat, "org.telegram.tgnet.TLRPC\$TL_forumTopic"),
        )
}
