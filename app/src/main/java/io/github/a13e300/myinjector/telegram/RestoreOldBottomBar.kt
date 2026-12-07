package io.github.a13e300.myinjector.telegram

import io.github.a13e300.myinjector.arch.ObfsInfo
import io.github.a13e300.myinjector.arch.call
import io.github.a13e300.myinjector.arch.hook
import io.github.a13e300.myinjector.arch.hookAfter
import io.github.a13e300.myinjector.arch.hookAllC
import io.github.a13e300.myinjector.arch.hookBefore
import io.github.a13e300.myinjector.bridge.Unhook
import io.github.a13e300.myinjector.logE
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.wrap.DexMethod

class RestoreOldBottomBar : MyDynHook("restoreOldBottomBar") {
    override fun isFeatureEnabled(): Boolean =
        TelegramHandler.settings.restoreOldBottomBar && needsRestoreOldBottomBar()

    override fun onHook() {
        val creator = TelegramHandler.creator
        val found by lazy { findRestoreOldBottomBar(creator.bridge) }
        val keys = listOf("tabs", "news", "newsAllowed", "callsShown", "refresh", "menu", "add", "iconArg", "textArg", "present", "setAccount")
        val members = keys.associateWith { key -> creator.create("OldBottomBar.$key") {
            val value = found.getValue(key)
            when (key) {
                "tabs", "news" -> ObfsInfo(value, "")
                "iconArg", "textArg" -> ObfsInfo("", value)
                else -> DexMethod(value).let { ObfsInfo(it.className, it.name, value) }
            }
        } }
        fun method(key: String) = DexMethod(members.getValue(key).descriptor)
            .getMethodInstance(classLoader).apply { isAccessible = true }
        val tabs = findClass(members.getValue("tabs").className)
        val news = findClass(members.getValue("news").className).getDeclaredConstructor()
            .apply { isAccessible = true }
        val newsAllowed = method("newsAllowed")
        val present = method("present")
        val setAccount = method("setAccount")
        val add = method("add")
        val iconArg = members.getValue("iconArg").memberName.toInt()
        val textArg = members.getValue("textArg").memberName.toInt()
        val clickArg = add.parameterTypes.indexOf(Runnable::class.java)
        val contactsIcon = TelegramResources.table.id("drawable", "msg_contacts")
        val newsIcon = TelegramResources.table.id("drawable", "msg_channel")
        val newsTitleId = TelegramResources.table.id("string", "NewsTitle")
        val locale = TelegramLocale(classLoader)

        // Only the main tabs see News as disabled. The News page and channel
        // actions still use Telegram's real availability for the current account.
        val tabScope = ThreadLocal<Int>()
        fun enterTabs() { tabScope.set((tabScope.get() ?: 0) + 1) }
        fun leaveTabs() {
            val depth = (tabScope.get() ?: 1) - 1
            if (depth == 0) tabScope.remove() else tabScope.set(depth)
        }
        val menuOwner = ThreadLocal<Any>()
        val installed = mutableListOf<Unhook>()
        try {
            installed += newsAllowed.hookAfter(cond = ::isEnabled) { param ->
                if (tabScope.get() != null) param.result = false
            }
            // Keep Settings in the third position even if the user enabled Calls.
            installed += method("callsShown").hookAfter(cond = ::isEnabled) { it.result = false }
            installed += tabs.hookAllC(cond = ::isEnabled, before = { enterTabs() }, after = { leaveTabs() })
            installed += method("refresh").hook(cond = ::isEnabled,
                before = { enterTabs() }, after = { leaveTabs() })
            installed += method("menu").hook(cond = ::isEnabled,
                before = { menuOwner.set(it.thisObject) }, after = { menuOwner.remove() })
            installed += add.hookBefore(cond = ::isEnabled) { param ->
                val owner = menuOwner.get() ?: return@hookBefore
                if (param.args[iconArg] != contactsIcon) return@hookBefore
                if (newsAllowed.invoke(owner.call("getMessagesController")) != true) return@hookBefore
                val account = owner.call("getCurrentAccount") as Int
                param.args[iconArg] = newsIcon
                param.args[textArg] = locale.string("NewsTitle", newsTitleId)
                param.args[clickArg] = Runnable {
                    runCatching {
                        val fragment = news.newInstance()
                        setAccount.invoke(fragment, account)
                        present.invoke(owner, fragment)
                    }.onFailure { logE("RestoreOldBottomBar open News failed", it); onHookError(it) }
                }
            }
        } catch (t: Throwable) {
            installed.asReversed().forEach { it.unhook() }
            throw t
        }
    }
}

internal fun findRestoreOldBottomBar(bridge: DexKitBridge): Map<String, String> {
    if (!needsRestoreOldBottomBar()) return emptyMap()
    for (icon in listOf("msg_contacts", "msg_channel")) TelegramResources.table.id("drawable", icon)
    telegramApiMethod(bridge, "org.telegram.messenger.LocaleController", "getString", "java.lang.String", "int")
    val base = telegramApiClass(bridge, "org.telegram.ui.ActionBar.BaseFragment")
    val createTabs = bridge.findMethod { matcher {
        usingTelegramResource(bridge, "string", "NewsTitle")
        usingTelegramResource(bridge, "string", "MainTabsContacts")
        usingTelegramResource(bridge, "string", "MainTabsChats")
    } }.single()
    val tabs = createTabs.declaredClass!!
    val constructor = tabs.methods.single { it.isConstructor && it.paramCount == 0 }
    val controller = telegramApiClass(bridge, "org.telegram.messenger.MessagesController")
    val newsAllowed = constructor.invokes.distinctBy { it.descriptor }.single {
        it.className == controller && it.paramCount == 0 && it.returnTypeName == "boolean" &&
            it.usingStrings.containsAll(listOf("premium", "enabled", "disabled"))
    }
    val callsShown = constructor.invokes.distinctBy { it.descriptor }.single {
        it.className == controller && it.paramCount == 0 && it.returnTypeName == "boolean" &&
            it.invokes.any { call -> call.descriptor == newsAllowed.descriptor }
    }
    val refresh = tabs.methods.single {
        !it.isConstructor && it.paramCount == 0 && it.returnTypeName == "void" &&
            it.invokes.any { call -> call.descriptor == newsAllowed.descriptor } &&
            it.invokes.any { call -> call.descriptor == callsShown.descriptor }
    }
    val factory = tabs.methods.single { it.paramTypeNames == listOf("int") && it.returnTypeName == base }
    val news = factory.invokes.distinctBy { it.descriptor }.single {
        it.isConstructor && it.paramCount == 0 && it.declaredClass?.superClass?.name == base
    }.className
    val menu = bridge.findMethod { matcher {
        paramTypes(); returnType("void")
        usingTelegramResource(bridge, "string", "Contacts")
        usingTelegramResource(bridge, "string", "Calls")
        usingTelegramResource(bridge, "string", "NewGroup")
    } }.single()
    val add = scanTelegramDex(bridge, menu).calls.single {
        it.args.any { arg -> arg.isResource("msg_contacts") } && it.args.any { arg -> arg.isResource("Contacts") }
    }
    check(add.method.paramTypeNames.count { it == "java.lang.Runnable" } == 1)
    val baseClass = bridge.getClassData(base)!!
    val present = baseClass.methods.single { it.name == "presentFragment" && it.paramTypeNames == listOf(base) }
    val setAccount = baseClass.methods.single { it.name == "setCurrentAccount" && it.paramTypeNames == listOf("int") }
    return mapOf("tabs" to tabs.name, "news" to news, "newsAllowed" to newsAllowed.descriptor,
        "callsShown" to callsShown.descriptor, "refresh" to refresh.descriptor, "menu" to menu.descriptor,
        "add" to add.method.descriptor, "iconArg" to add.args.indexOfFirst { it.isResource("msg_contacts") }.toString(),
        "textArg" to add.args.indexOfFirst { it.isResource("Contacts") }.toString(),
        "present" to present.descriptor, "setAccount" to setAccount.descriptor)
}

internal fun needsRestoreOldBottomBar(): Boolean {
    // These resources belong to the News tab and the main bottom bar. Their
    // presence depends on the APK, not the account's current News availability.
    return listOf("NewsTitle", "MainTabsContacts", "MainTabsChats").all {
        TelegramResources.table.contains("string", it)
    }
}
