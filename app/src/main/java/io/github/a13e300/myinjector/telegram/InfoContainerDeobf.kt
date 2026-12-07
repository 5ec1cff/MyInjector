package io.github.a13e300.myinjector.telegram

import io.github.a13e300.myinjector.arch.ObfsInfo
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.FieldData
import org.luckypray.dexkit.result.FieldUsingType
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod

internal fun findInfoContainer(bridge: DexKitBridge, profileMenu: String): Map<String, String> {
    val found = linkedMapOf<String, String>()
    val menu = bridge.getMethodData(profileMenu)!!
    val profileCreate = bridge.findMethod { matcher {
        declaredClass(menu.className); paramTypes(); returnType("boolean")
        usingEqStrings("user_id", "chat_id", "topic_id", "my_profile")
    } }.single()
    found["profileTopic"] = scanTelegramDex(bridge, profileCreate).writes.single {
        it.field.className == menu.className && it.value?.bundleKey == "topic_id"
    }.field.descriptor
    val profileCode = scanTelegramDex(bridge, menu)
    val profileView = bridge.findMethod { matcher {
        declaredClass(menu.className); name("createView"); paramTypes("android.content.Context")
    } }.single()
    val editItem = scanTelegramDex(bridge, profileView).writes.filter {
        it.field.className == menu.className && it.value.isResource("group_edit_profile")
    }.map { it.field }.distinctBy { it.descriptor }.single()
    val written = profileCode.writes.map { it.field.descriptor }.toSet()
    // Newer builds move button visibility into an animated helper.
    val visibilityCode = listOf(profileCode) + menu.invokes.filter {
        it.className == menu.className && it.usingFields.any { f -> f.field.descriptor == editItem.descriptor }
    }.map { scanTelegramDex(bridge, it) }
    val editVisible = visibilityCode.flatMap { code -> code.calls.mapNotNull { call ->
        if (call.receiver?.field?.descriptor != editItem.descriptor && call.args.none { it?.field?.descriptor == editItem.descriptor }) return@mapNotNull null
        code.compares.lastOrNull { cmp -> cmp.offset < call.offset && cmp.fields.any { it.typeName == "boolean" } }
            ?.fields?.singleOrNull { it.className == menu.className && it.typeName == "boolean" && it.descriptor in written }
    }
    }.distinctBy { it.descriptor }.single()
    found["editVisible"] = editVisible.descriptor
    found["editItem"] = editItem.descriptor
    found["setIcon"] = generateSequence(editItem.type) { it.superClass }.flatMap { it.methods }
        .first { it.name == "setIcon" && it.paramTypeNames == listOf("int") && it.returnTypeName == "void" }.descriptor

    val update = bridge.findMethod { matcher {
        paramTypes("boolean", "boolean"); returnType("void")
        usingTelegramResource(bridge, "string", "ChannelAdministrators")
        usingTelegramResource(bridge, "string", "ChannelBlacklist")
    } }.single()
    found["updateFields"] = update.descriptor
    val edit = update.className
    val create = bridge.findMethod { matcher { declaredClass(edit); name("createView"); paramTypes("android.content.Context"); returnType("android.view.View") } }.single()
    found["editCreate"] = create.descriptor
    val updateCode = scanTelegramDex(bridge, update)
    val createCode = scanTelegramDex(bridge, create)
    fun cell(resource: String, code: TgDexCode): FieldData = bridge.getClassData(edit)!!.fields.singleOrNull {
        it.name == mapOf("ChannelAdministrators" to "adminCell", "ChannelBlacklist" to "blockCell", "EventLog" to "logCell")[resource]
    } ?: code.calls.filter {
        it.receiver?.field?.className == edit && it.args.any { arg -> arg.isResource(resource) }
    }.map { it.receiver!!.field!! }.distinctBy { it.descriptor }.single()
    val admin = cell("ChannelAdministrators", updateCode)
    found["adminCell"] = admin.descriptor
    found["blockCell"] = cell("ChannelBlacklist", updateCode).descriptor
    found["logCell"] = cell("EventLog", createCode).descriptor
    // NaGram removes the non-admin setVisibility calls. Find the container
    // through its native child, and the separator preceding the type settings.
    found["infoContainer"] = createCode.calls.filter { call ->
        call.method.name == "addView" && call.args.firstOrNull()?.field?.descriptor == admin.descriptor &&
            call.receiver?.field?.className == edit
    }.map { it.receiver!!.field!! }.distinctBy { it.descriptor }.single().descriptor
    val typeCell = updateCode.calls.filter { call ->
        call.receiver?.field?.className == edit && call.args.any { it.isResource("ChannelType") || it.isResource("GroupType") }
    }.map { it.receiver!!.field!! }.distinctBy { it.descriptor }.single()
    val typeContainerField = createCode.calls.filter { call ->
        call.method.name == "addView" && call.args.firstOrNull()?.field?.descriptor == typeCell.descriptor &&
            call.receiver?.field?.className == edit
    }.map { it.receiver!!.field!! }.distinctBy { it.descriptor }.single()
    val typeContainer = createCode.calls.first {
        it.method.name == "setOrientation" && it.receiver?.field?.descriptor == typeContainerField.descriptor
    }
    found["settingsTopSection"] = createCode.calls.last { call ->
        call.offset < typeContainer.offset && call.method.name == "addView" &&
            call.args.firstOrNull()?.field?.let { it.className == edit && it.typeName != "android.widget.LinearLayout" } == true
    }.args.first()!!.field!!.descriptor
    found["editChat"] = bridge.findField { matcher { declaredClass(edit); type("org.telegram.tgnet.TLRPC\$Chat") } }.single().descriptor
    // Reuse the native TextCell overload. R8 inserts/reorders the animated flag.
    found["setAdminText"] = updateCode.calls.first { it.receiver?.field?.descriptor == admin.descriptor && it.args.any { arg -> arg.isResource("ChannelAdministrators") } }.method.descriptor

    val usersCreate = bridge.findMethod { matcher {
        name("createView"); paramTypes("android.content.Context"); returnType("android.view.View")
        usingTelegramResource(bridge, "string", "ChannelSearchException")
    } }.single()
    found["usersCreate"] = usersCreate.descriptor
    val users = usersCreate.className
    found["usersDiscard"] = bridge.findMethod { matcher {
        declaredClass(users); paramTypes("boolean"); returnType("boolean")
        for (resource in listOf("UserRestrictionsApplyChanges", "ChannelSettingsChangedAlert", "GroupSettingsChangedAlert")) {
            usingTelegramResource(bridge, "string", resource)
        }
    } }.single().descriptor
    val usersCreateCode = scanTelegramDex(bridge, usersCreate)
    found["doneOwner"] = ""
    for ((key, resource) in mapOf("searchItem" to "outline_header_search", "doneItem" to "ic_ab_done")) {
        val own = bridge.getClassData(users)!!.fields.singleOrNull { it.name == key }
            ?: usersCreateCode.writes.filter { it.field.className == users && it.value.isResource(resource) }
                .map { it.field }.distinctBy { it.descriptor }.singleOrNull()
        if (own != null) found[key] = own.descriptor
        else {
            check(key == "doneItem")
            // SimpleActionBar owns the text Done button. R8 may keep the item
            // ID, style and shape in the full createDoneButton overload.
            val call = usersCreateCode.calls.distinctBy { it.method.descriptor }.single {
                it.receiver?.field?.name == "simpleActionBar" && it.args.any { arg -> arg.isResource("Save") } &&
                    it.method.returnType?.superClass?.name in listOf("android.widget.FrameLayout", "android.view.View")
            }
            found["doneOwner"] = call.receiver!!.field!!.descriptor
            found[key] = call.method.usingFields.map { it.field }.distinctBy { it.descriptor }
                .single { it.typeName == call.method.returnTypeName }.descriptor
        }
    }
    val constructor = bridge.findMethod { matcher { declaredClass(users); name("<init>"); paramTypes("android.os.Bundle") } }.single()
    found["usersType"] = scanTelegramDex(bridge, constructor).writes.single { it.field.className == users && it.value?.bundleKey == "type" }.field.descriptor
    found["usersChat"] = bridge.findField { matcher { declaredClass(users); type("org.telegram.tgnet.TLRPC\$Chat") } }.single().descriptor
    val rows = bridge.findMethod { matcher { declaredClass(users); paramTypes(); returnType("void") } }
        .single { method -> method.usingFields.count { it.usingType == FieldUsingType.Write && it.field.className == users && it.field.typeName == "int" } > 50 }
    found["updateRows"] = rows.descriptor
    val reset = scanTelegramDex(bridge, rows).writes.filter { it.field.className == users && it.field.typeName == "int" }
    val allRows = reset.filter { it.value?.number == -1 }.map { it.field }.distinctBy { it.descriptor }
    check(allRows.size > 50)
    val count = reset.first { it.value?.number == 0 }.field
    found["rowCount"] = count.descriptor
    found["rowFields"] = allRows.joinToString("\n") { it.descriptor }
    val namedRows = bridge.getClassData(users)!!.fields
    if (namedRows.any { it.name == "participantsDivider2Row" }) {
        for (key in listOf("recentActionsRow", "addNewSectionRow", "participantsDivider2Row", "removedUsersRow")) {
            found[key] = namedRows.single { it.name == key }.descriptor
        }
        return found
    }
    // Recent actions was removed from the newer adapter, but its reset field
    // still precedes the anti-spam rows. Disabled native rows need no shifting.
    found["recentActionsRow"] = allRows.first().descriptor
    val viewType = bridge.findMethod { matcher { paramTypes("int"); returnType("int") } }.single { method ->
        method.usingFields.map { it.field.descriptor }.intersect(allRows.map { it.descriptor }.toSet()).size > 30
    }
    val viewCode = scanTelegramDex(bridge, viewType)
    // getItemViewType's three OR comparisons jump to the native separator
    // type (3): addNewSectionRow, participantsDividerRow, divider2 in order.
    val separatorReturn = viewCode.returns.single { it.value?.number == 3 }
    fun fallthroughJump(offset: Int): Int? {
        val code = viewType.insns
        val pos = offset + 2 // if-* occupies two code units
        return when (code[pos].code and 0xff) {
            0x28 -> pos + (code[pos].code ushr 8).toByte()
            0x29 -> pos + code[pos + 1].code.toShort()
            0x2a -> pos + (code[pos + 1].code or (code[pos + 2].code shl 16))
            else -> null
        }
    }
    val separators = viewCode.compares.filter {
        it.target == separatorReturn.offset - 1 || fallthroughJump(it.offset) == separatorReturn.offset - 1
    }
        .flatMap { it.fields }.filter { it.className == users }.distinctBy { it.descriptor }
    check(separators.size == 3)
    found["addNewSectionRow"] = separators.first().descriptor
    found["participantsDivider2Row"] = separators.last().descriptor
    val removedReturn = viewCode.returns.single { it.value?.number == 6 }
    found["removedUsersRow"] = viewCode.compares.last { it.offset < removedReturn.offset }
        .fields.single { it.className == users }.descriptor
    return found
}

internal val infoContainerMethodKeys = listOf("setIcon", "updateFields", "editCreate", "setAdminText", "usersCreate", "usersDiscard", "updateRows")
private val infoContainerKeys = infoContainerMethodKeys + listOf("profileTopic", "editVisible", "editItem", "adminCell", "blockCell", "logCell",
    "infoContainer", "settingsTopSection", "editChat", "searchItem", "doneItem", "doneOwner", "usersType", "usersChat", "rowCount", "rowFields",
    "recentActionsRow", "addNewSectionRow", "participantsDivider2Row", "removedUsersRow")

internal fun infoContainerMembers(creator: ObfsTableCreator, menu: String): Map<String, ObfsInfo> {
    val found by lazy { findInfoContainer(creator.bridge, menu) }
    return infoContainerKeys.associateWith { key -> creator.create("InfoContainer.$key") {
        val descriptor = found.getValue(key)
        when {
            descriptor.isEmpty() -> ObfsInfo("", "")
            key == "rowFields" -> ObfsInfo("", "", descriptor)
            key in infoContainerMethodKeys -> {
                val method = DexMethod(descriptor)
                ObfsInfo(method.className, method.name, descriptor)
            }
            else -> {
                val field = DexField(descriptor)
                ObfsInfo(field.className, field.name, descriptor)
            }
        }
    } }
}
