package io.github.a13e300.myinjector.telegram

import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.ImageView
import io.github.a13e300.myinjector.Entry
import io.github.a13e300.myinjector.R
import io.github.a13e300.myinjector.arch.ObfsInfo
import io.github.a13e300.myinjector.arch.hook
import io.github.a13e300.myinjector.arch.hookAfter
import io.github.a13e300.myinjector.arch.hookBefore
import io.github.a13e300.myinjector.bridge.Unhook
import io.github.a13e300.myinjector.logE
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod

class LockEmojiPanel : MyDynHook("lockEmojiPanel") {
    override fun isFeatureEnabled(): Boolean = TelegramHandler.settings.lockEmojiPanel

    override fun onHook() {
        val creator = TelegramHandler.creator
        val found by lazy { findLockEmojiPanel(creator.bridge) }
        val fieldKeys = setOf("panel", "input", "owner", "button", "backspace")
        val keys = fieldKeys + listOf("create", "showing", "touch", "popupShowing", "openKeyboard")
        val members = keys.associateWith { key -> creator.create("LockEmojiPanel.$key") {
            val value = found.getValue(key)
            if (key in fieldKeys) DexField(value).let { ObfsInfo(it.className, it.name, value) }
            else DexMethod(value).let { ObfsInfo(it.className, it.name, value) }
        } }
        fun field(key: String) = DexField(members.getValue(key).descriptor)
            .getFieldInstance(classLoader).apply { isAccessible = true }
        fun method(key: String) = DexMethod(members.getValue(key).descriptor)
            .getMethodInstance(classLoader).apply { isAccessible = true }
        val panelField = field("panel")
        val inputField = field("input")
        val ownerField = field("owner")
        val buttonField = field("button")
        val backspaceField = field("backspace")
        fun state(panel: Any?): PanelLock? = panel?.let { (buttonField.get(it) as? View)?.tag as? PanelLock }
        fun ownerState(owner: Any) = state(panelField.get(owner))

        // Only this input's touch handler sees the panel as hidden. It can then
        // use normal text selection without entering Telegram's keyboard branch.
        val touching = ThreadLocal<Any>()
        val installed = mutableListOf<Unhook>()
        try {
            installed += method("create").hookAfter(cond = ::isEnabled) { param ->
                runCatching {
                    val panel = panelField.get(param.thisObject) as? View ?: return@runCatching
                    if (state(panel) != null) return@runCatching
                    val button = buttonField.get(panel) as ImageView
                    val backspace = backspaceField.get(panel) as ImageView
                    val input = inputField.get(param.thisObject) as EditText
                    val lock = PanelLock(input, button)
                    // Telegram keeps this search button hidden. Reuse its left
                    // corner layout, color updates and glass background.
                    button.tag = lock
                    button.scaleType = backspace.scaleType
                    button.colorFilter = backspace.colorFilter
                    button.stateListAnimator = backspace.stateListAnimator?.clone()
                    button.setOnClickListener {
                        if (isEnabled()) lock.setLocked(!lock.locked) else lock.reset()
                    }
                    button.accessibilityDelegate = object : View.AccessibilityDelegate() {
                        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                            super.onInitializeAccessibilityNodeInfo(host, info)
                            info.isCheckable = true
                            info.isChecked = lock.locked
                        }
                    }
                    panel.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(v: View) = Unit
                        override fun onViewDetachedFromWindow(v: View) { lock.close() }
                    })
                    lock.reset()
                    button.visibility = View.VISIBLE
                }.onFailure { logE("LockEmojiPanel button failed", it); onHookError(it) }
            }
            installed += method("showing").hookAfter { param ->
                state(param.thisObject)?.let { lock ->
                    val showing = param.args[0] as Boolean
                    if (!showing || !lock.showing || !isEnabled()) lock.reset()
                    lock.showing = showing
                    lock.button.visibility = if (isEnabled()) View.VISIBLE else View.GONE
                }
            }
            installed += method("touch").hook(before = { param ->
                val owner = ownerField.get(param.thisObject)
                val lock = ownerState(owner)
                if (!isEnabled()) lock?.reset()
                if (lock?.locked == true && lock.showing) touching.set(owner)
            }, after = { touching.remove() })
            installed += method("popupShowing").hookBefore {
                if (touching.get() === it.thisObject) it.result = false
            }
            // The keyboard icon remains an explicit way out of the lock.
            installed += method("openKeyboard").hookBefore { ownerState(it.thisObject)?.reset() }
        } catch (t: Throwable) {
            installed.asReversed().forEach { it.unhook() }
            throw t
        }
    }

    private class PanelLock(val input: EditText, val button: ImageView) {
        var locked = false
            private set
        var showing = false
        private var showSoftInputOnFocus = true

        fun setLocked(value: Boolean) {
            if (value != locked) {
                if (value) {
                    showSoftInputOnFocus = input.showSoftInputOnFocus
                    input.showSoftInputOnFocus = false
                } else {
                    input.showSoftInputOnFocus = showSoftInputOnFocus
                }
                locked = value
            }
            button.setImageDrawable(Entry.moduleRes.getDrawable(
                if (locked) R.drawable.ic_emoji_panel_locked else R.drawable.ic_emoji_panel_unlocked, null
            ))
            button.isSelected = locked
            button.contentDescription = if (locked) "解锁表情面板" else "锁定表情面板"
        }

        fun reset() { setLocked(false) }
        fun close() {
            reset()
            showing = false
        }
    }
}

internal fun findLockEmojiPanel(bridge: DexKitBridge): Map<String, String> {
    val enter = bridge.getClassData("org.telegram.ui.Components.ChatActivityEnterView")!!
    val getPanel = enter.methods.single { it.name == "getEmojiView" && it.paramCount == 0 }
    val panel = getPanel.usingFields.single().field
    val emoji = getPanel.returnType!!
    val init = emoji.methods.single { it.isConstructor && scanTelegramDex(bridge, it).calls.any { call ->
        call.method.name == "setImageResource" && call.args.singleOrNull().isResource("smiles_tab_clear")
    } }
    val backspace = viewFieldWithResource(bridge, init, "smiles_tab_clear")
    val button = viewFieldWithResource(bridge, init, "smiles_tab_search")
    // Do not take over a visible native search button in a different layout.
    val visibility = scanTelegramDex(bridge, init).calls.filter {
        it.receiver?.field?.descriptor == button.descriptor && it.method.name == "setVisibility"
    }
    check(visibility.isNotEmpty() && visibility.all { it.args.singleOrNull()?.number == 8 })
    val input = enter.methods.filter { it.name == "getEditField" && it.paramCount == 0 }
        .flatMap { it.usingFields.map { use -> use.field } }.distinctBy { it.descriptor }.single()
    val showing = emoji.methods.single { it.name == "setShowing" && it.paramTypeNames == listOf("boolean") }
    val create = enter.methods.single { it.paramCount == 0 && it.returnTypeName == "void" &&
        it.invokes.any { call -> call.descriptor == showing.descriptor } &&
        it.usingFields.any { use -> use.field.descriptor == panel.descriptor &&
            use.usingType == org.luckypray.dexkit.result.FieldUsingType.Write }
    }
    val inputClasses = generateSequence(input.type) { it.superClass }
        .map { it.name }.filterNot { it.startsWith("android.") }.toSet()
    // In unminified builds the field uses EditTextCaption, while the touch
    // handler is in a subclass. R8 may narrow the field to that subclass.
    val touch = bridge.findMethod { matcher {
        name("onTouchEvent"); paramTypes("android.view.MotionEvent"); returnType("boolean")
        addInvoke { declaredClass(enter.name); paramTypes(); returnType("void") }
    } }.single { method ->
        generateSequence(method.declaredClass!!) { it.superClass }.any { it.name in inputClasses }
    }
    val owner = touch.declaredClass!!.fields.single { it.typeName == enter.name }
    val popupShowing = touch.invokes.distinctBy { it.descriptor }.single {
        it.className == enter.name && it.paramCount == 0 && it.returnTypeName == "boolean" &&
            it.usingFields.size == 2 && it.usingFields.all { use -> use.field.typeName == "boolean" }
    }
    val openKeyboard = touch.invokes.distinctBy { it.descriptor }.single {
        it.className == enter.name && it.paramCount == 0 && it.returnTypeName == "void"
    }
    return mapOf("panel" to panel.descriptor, "input" to input.descriptor, "owner" to owner.descriptor,
        "button" to button.descriptor, "backspace" to backspace.descriptor, "create" to create.descriptor,
        "showing" to showing.descriptor, "touch" to touch.descriptor,
        "popupShowing" to popupShowing.descriptor, "openKeyboard" to openKeyboard.descriptor)
}
