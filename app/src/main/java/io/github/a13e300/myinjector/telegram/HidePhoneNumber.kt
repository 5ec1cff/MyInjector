package io.github.a13e300.myinjector.telegram

import android.annotation.SuppressLint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.view.View
import android.widget.TextView
import io.github.a13e300.myinjector.Entry
import io.github.a13e300.myinjector.R
import io.github.a13e300.myinjector.arch.InstanceOpType
import io.github.a13e300.myinjector.arch.ObfsTable
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.addModuleAssets
import io.github.a13e300.myinjector.arch.call
import io.github.a13e300.myinjector.arch.decodeConstHigh16
import io.github.a13e300.myinjector.arch.decodeIInstanceOp
import io.github.a13e300.myinjector.arch.decodeInvoke
import io.github.a13e300.myinjector.arch.extraField
import io.github.a13e300.myinjector.arch.getInsnWide
import io.github.a13e300.myinjector.arch.getObjAs
import io.github.a13e300.myinjector.arch.getObjS
import io.github.a13e300.myinjector.arch.hookAfter
import io.github.a13e300.myinjector.arch.hookAfter
import io.github.a13e300.myinjector.arch.hookAllAfter
import io.github.a13e300.myinjector.arch.toObfsInfo
import io.github.a13e300.myinjector.logD
import org.luckypray.dexkit.result.FieldData
import kotlin.math.min

class HidePhoneNumber : MyDynHook("hidePhoneNumber") {
    override fun isFeatureEnabled(): Boolean = TelegramHandler.settings.hidePhoneNumber

    private fun deobf(creator: ObfsTableCreator): ObfsTable {

        val settingsActivitySetInfo = creator.create("SettingsActivitySetInfo") { bridge ->
            telegramNamedMethod(bridge, "org.telegram.ui.SettingsActivity", "setInfo", "org.telegram.tgnet.TLRPC\$User")
                ?.let { return@create it.toObfsInfo() }
            bridge.findMethod {
                matcher {
                    usingEqStrings(" • @")
                }
            }.single().toObfsInfo()
        }

        var located = false

        var subtitleView: FieldData? = null
        var titleView: FieldData? = null

        fun locateViews() {
            val bridge = creator.bridge
            if (located) return
            located = true
            bridge.getClassData("org.telegram.ui.SettingsActivity")?.let { cls ->
                subtitleView = cls.fields.single { it.name == "subtitleView" }
                titleView = cls.fields.single { it.name == "titleView" }
                return
            }

            val createView =
                bridge.findMethod {
                    matcher {
                        name("createView")
                        declaredClass(settingsActivitySetInfo.className)
                    }
                }.single()

            val insns = createView.insns
            var pos = 0
            val poss = mutableListOf<Int>()
            while (pos < insns.size) {
                val w = getInsnWide(insns, pos)
                poss.add(pos)
                pos += w
            }


            for (i in 0 until poss.size - 3) {
                val op1 = insns[poss[i]].code
                val op2 = insns[poss[i + 1]].code
                val op3 = insns[poss[i + 2]].code
                //
                //    0096dac4: 0c02                    028a: move-result-object  v2
                //                             .line 652
                //    0096dac6: 5b02 7fee               028b: iput-object         v2, v0, Lorg/telegram/ui/y91;->J:Landroid/widget/TextView; # field@ee7f
                //                             .line 654
                //    0096daca: 1506 5041               028d: const/high16        v6, 0x41500000 (13.0f)
                //                             .line 656
                //    0096dace: 6e30 f60a 3206          028f: invoke-virtual      {v2, v3, v6}, Landroid/widget/TextView;->setTextSize(I, F)V # method@0af6
                if (op1.and(0xff) == 0x5b && op2.and(0xff) == 0x15 && op3.and(0xff) == 0x6e) {
                    val iput = decodeIInstanceOp(insns, poss[i]) ?: continue
                    if (iput.type != InstanceOpType.IPutObject) continue
                    val iputField =
                        bridge.getFieldDataByDexAndId(createView.dexId, iput.ref) ?: continue
                    if (iputField.typeName != "android.widget.TextView") {
                        continue
                    }
                    val constHigh = decodeConstHigh16(insns, poss[i + 1]) ?: continue
                    val invoke = decodeInvoke(insns, poss[i + 2]) ?: continue
                    if (invoke.regs.size != 3) {
                        continue
                    }
                    val invokeMethod =
                        bridge.getMethodDataByDexAndId(createView.dexId, invoke.ref) ?: continue
                    if (invokeMethod.descriptor != "Landroid/widget/TextView;->setTextSize(IF)V") {
                        continue
                    }
                    if (invoke.regs[0] != iput.srcReg) {
                        continue
                    }
                    if (invoke.regs[2] != constHigh.dstReg) {
                        continue
                    }
                    when (java.lang.Float.intBitsToFloat(constHigh.value)) {
                        13f -> {
                            subtitleView = iputField
                        }

                        22f -> {
                            titleView = iputField
                        }
                    }
                    if (subtitleView != null && titleView != null) break
                }
            }
        }

        creator.create("SettingsActivitySubtitleView") {
            if (subtitleView == null) {
                locateViews()
            }
            require(subtitleView != null) { "could not locate subtitleView" }
            subtitleView.toObfsInfo()
        }

        creator.create("SettingsActivityTitleView") {
            if (titleView == null) {
                locateViews()
            }
            require(titleView != null) { "could not locate titleView" }
            titleView.toObfsInfo()
        }

        locateProfileActivityOnBindViewHolderAndRowFields(creator)

        creator.create("TextDetailCell") { bridge ->
            bridge.findClass {
                matcher {
                    // onInitializeAccessibilityNodeInfo
                    usingEqStrings(": ")
                    superClass("android.widget.FrameLayout")
                    addField {
                        type {
                            superClass("android.widget.TextView")
                        }
                    }
                    addField {
                        type("android.widget.ImageView")
                    }
                }
            }.single().toObfsInfo()
        }

        creator.create("ProfileActivityUserId") { bridge ->
            bridge.findMethod {
                matcher {
                    declaredClass("org.telegram.ui.ProfileActivity")
                    name("onFragmentCreate")
                }
            }.single().let {
                val insns = it.insns
                var pos = 0
                val poss = mutableListOf<Int>()
                while (pos < insns.size) {
                    val w = getInsnWide(insns, pos)
                    poss.add(pos)

                    pos += w
                }

                val searchUserIdMax = 10

                // the first iput-wide in onFragmentCreated
                //     0092757c: 5ae0 41b9               000a: iput-wide           v0, v14, Lorg/telegram/ui/ProfileActivity;->d1:J # field@b941
                var userIdField: FieldData? = null

                for (i in 0 until min(poss.size, searchUserIdMax)) {
                    val iop = decodeIInstanceOp(insns, poss[i]) ?: continue
                    if (iop.type != InstanceOpType.IPutWide) continue
                    userIdField = bridge.getFieldDataByDexAndId(it.dexId, iop.ref) ?: continue
                    break
                }

                userIdField!!.toObfsInfo()
            }
        }

        return creator.obfsTable
    }

    private fun locateProfileActivityOnBindViewHolderAndRowFields(creator: ObfsTableCreator) {
        val bridge = creator.bridge
        val onBindViewHolder = creator.create("ProfileActivityListAdapterOnBindViewHolder") {
            bridge.findMethod { matcher {
                usingEqStrings("ProfileBirthdayTodayValueYear")
            } }.single().toObfsInfo()
        }
        val code by lazy { scanTelegramDex(bridge, bridge.getMethodData(onBindViewHolder.descriptor)!!) }

        fun row(resource: String): FieldData {
            val label = code.calls.first { call -> call.args.any { it.isResource(resource) } }
            // R8 may inline synthetic getters. Read the field used in the row
            // comparison, before the localized label in that branch.
            return code.compares.last { cmp ->
                cmp.offset < label.offset && cmp.target > label.offset && cmp.fields.any {
                    it.className == "org.telegram.ui.ProfileActivity" && it.typeName == "int"
                }
            }.fields.single { it.className == "org.telegram.ui.ProfileActivity" && it.typeName == "int" }
        }
        creator.create("ProfileActivityNumberRow") { row("NumberUnknown").toObfsInfo() }
        creator.create("ProfileActivityPhoneRow") { row("PhoneMobile").toObfsInfo() }
        val giftColor by lazy {
            val gift = code.calls.first { it.args.any { arg -> arg.isResource("msg_input_gift") } }
            val tint = code.calls.first {
                it.offset > gift.offset && it.method.descriptor ==
                    "Landroid/graphics/PorterDuffColorFilter;-><init>(ILandroid/graphics/PorterDuff\$Mode;)V"
            }
            // The color getter is also renamed in 13.4.6. Follow the gift tint.
            code.calls.single {
                it.offset > gift.offset && it.offset < tint.offset &&
                    it.method.paramTypeNames == listOf("int") && it.method.returnTypeName == "int" &&
                    it.args.singleOrNull()?.field?.typeName == "int"
            }
        }
        creator.create("ThemeKeySwitch2TrackChecked") { giftColor.args.single()!!.field!!.toObfsInfo() }
        creator.create("ProfileActivityGetThemedColor") { giftColor.method.toObfsInfo() }
    }

    @SuppressLint("DiscouragedApi", "SetTextI18n")
    override fun onHook() {
        var show = false
        // hide phone number in drawer
        // this only exists in older version
        findClassOrNull("org.telegram.ui.Cells.DrawerProfileCell")?.let { classDrawerProfileCell ->
            classDrawerProfileCell.hookAllAfter("setUser", cond = ::isEnabled) { param ->
                val phoneTextView = param.thisObject.getObjAs<TextView>("phoneTextView")
                val currentNumber = phoneTextView.text
                phoneTextView.text = if (show) currentNumber else "点击显示电话号码"
                phoneTextView.setOnClickListener {
                    show = !show
                    phoneTextView.text = if (show) currentNumber else "点击显示电话号码"
                }
            }
        }

        val table = deobf(TelegramHandler.creator)
        val SettingsActivitySetInfo = table["SettingsActivitySetInfo"]!!
        val SettingsActivitySubtitleView = table["SettingsActivitySubtitleView"]!!
        val SettingsActivityTitleView = table["SettingsActivityTitleView"]!!


        // hide phone number in settings
        // exists in 12.4.0

        org.luckypray.dexkit.wrap.DexMethod(SettingsActivitySetInfo.descriptor)
            .getMethodInstance(classLoader).hookAfter(cond = ::isEnabled) { param ->
            val subtitleView =
                param.thisObject.getObjAs<TextView>(SettingsActivitySubtitleView.memberName)
            val oldText = subtitleView.text.toString()
            val indexAfterPhone = oldText.indexOf(" • @")
            val currentNumber =
                if (indexAfterPhone >= 0) oldText.substring(0 until indexAfterPhone) else oldText
            val textAfterPhone =
                if (indexAfterPhone >= 0) oldText.substring(indexAfterPhone until oldText.length) else ""

            subtitleView.text =
                (if (show) currentNumber else "点击显示电话号码") + textAfterPhone
            subtitleView.setOnClickListener {
                show = !show
                subtitleView.text =
                    (if (show) currentNumber else "点击显示电话号码") + textAfterPhone
            }
            // subtitleView is too thin, so also allow click title to switch state
            val titleView =
                param.thisObject.getObjAs<TextView>(SettingsActivityTitleView.memberName)
            titleView.setOnClickListener {
                show = !show
                subtitleView.text =
                    (if (show) currentNumber else "点击显示电话号码") + textAfterPhone
            }
        }

        val ProfileActivityListAdapterOnBindViewHolder =
            table["ProfileActivityListAdapterOnBindViewHolder"]!!
        val ProfileActivityPhoneRow = table["ProfileActivityPhoneRow"]!!
        val ProfileActivityNumberRow = table["ProfileActivityNumberRow"]!!
        val TextDetailCell = table["TextDetailCell"]!!
        val ThemeKeySwitch2TrackChecked = table["ThemeKeySwitch2TrackChecked"]!!
        val ProfileActivityUserId = table["ProfileActivityUserId"]!!

        val themeClass = findClass(ThemeKeySwitch2TrackChecked.className)
        val key_switch2TrackChecked by lazy { themeClass.getObjS(ThemeKeySwitch2TrackChecked.memberName) }
        val getThemedColor = org.luckypray.dexkit.wrap.DexMethod(table.getValue("ProfileActivityGetThemedColor").descriptor)
            .getMethodInstance(classLoader).apply { isAccessible = true }

        val classProfileActivity_ListAdapter =
            findClass(ProfileActivityListAdapterOnBindViewHolder.className)
        val locale = TelegramLocale(classLoader)
        val clientUserId = telegramApiMethod(classLoader, "org.telegram.messenger.UserConfig", "getClientUserId")
        val profileActivityClass = findClass("org.telegram.ui.ProfileActivity")
        val profileActivityUserid =
            profileActivityClass.getDeclaredField(ProfileActivityUserId.memberName)
                .also { it.isAccessible = true }
        val listAdapterThis0Field =
            classProfileActivity_ListAdapter.declaredFields.single { it.type == profileActivityClass }
                .also { it.isAccessible = true }
        val numberRowField = org.luckypray.dexkit.wrap.DexField(ProfileActivityNumberRow.descriptor)
            .getFieldInstance(classLoader).also { it.isAccessible = true }
        val phoneRowField = org.luckypray.dexkit.wrap.DexField(ProfileActivityPhoneRow.descriptor)
            .getFieldInstance(classLoader).also { it.isAccessible = true }
        val onBindViewHolder =
            classProfileActivity_ListAdapter.declaredMethods.single { it.name == ProfileActivityListAdapterOnBindViewHolder.memberName }
        // onBindViewHolder(RecyclerView.Holder, int)
        val holderClass = onBindViewHolder.parameterTypes[0]
        // the only View field
        val holderItemViewField = holderClass.declaredFields.single { it.type == View::class.java }
            .also { it.isAccessible = true }

        val textDetailClass = findClass(TextDetailCell.className)
        // the only field which type is TextView's subclass and different form any other one
        val textDetailCellTextViewField = textDetailClass.declaredFields
            .filter { TextView::class.java.isAssignableFrom(it.type) && it.type != TextView::class.java }
            .groupBy { it.type }
            .toList()
            .single { it.second.size == 1 }
            .second.single().also { it.isAccessible = true }
        logD("TextDetailCell.textView = $textDetailCellTextViewField")

        onBindViewHolder.hookAfter(
            cond = ::isEnabled
        ) { param ->
            val profileActivity = listAdapterThis0Field.get(param.thisObject)!!
            val phoneRow = phoneRowField.getInt(profileActivity)
            val numberRow = numberRowField.getInt(profileActivity)
            if (param.args[1] != phoneRow && param.args[1] != numberRow) return@hookAfter
            val cell = holderItemViewField.get(param.args[0]) as View
            val ctx = cell.context
            ctx.addModuleAssets(Entry.modulePath)
            val tv = textDetailCellTextViewField.get(cell) as TextView
            val phoneNumber = tv.text
            val phoneHidden = locale.string("PhoneHidden", TelegramResources.table.id("string", "PhoneHidden"))
            if (phoneNumber == phoneHidden) {
                return@hookAfter
            }

            var show by extraField(
                profileActivity,
                "showPhoneNumber",
                if (TelegramHandler.settings.hidePhoneNumberForSelfOnly) {
                    val currentUserId = clientUserId.invoke(profileActivity.call("getUserConfig")) as Long
                    val userId = profileActivityUserid.getLong(profileActivity)
                    currentUserId != userId
                } else false
            )
            tv.text = if (show) phoneNumber else "号码已隐藏"
            fun setIcon() {
                val icon =
                    (if (show) ctx.getDrawable(R.drawable.ic_visible) else ctx.getDrawable(R.drawable.ic_invisible))!!
                // dontApplyPeerColor simply returns the color
                val filter = PorterDuffColorFilter(
                    getThemedColor.invoke(profileActivity, key_switch2TrackChecked) as Int,
                    PorterDuff.Mode.MULTIPLY
                )
                icon.colorFilter = filter
                // not obfuscated
                cell.call("setImage", icon)
            }
            setIcon()
            // not obfuscated
            cell.call("setImageClickListener", object : View.OnClickListener {
                override fun onClick(v: View) {
                    val newShow = !show
                    show = newShow
                    setIcon()
                    tv.text = if (newShow) phoneNumber else "号码已隐藏"
                }
            })
        }
    }
}
