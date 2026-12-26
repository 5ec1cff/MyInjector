package io.github.a13e300.myinjector.bili

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.luckypray.dexkit.DexKitBridge

class BiliVideoCardTaskApkTest {
    private fun withApk(variable: String, block: (DexKitBridge) -> Unit) {
        val apk = System.getenv(variable)
        val library = System.getenv("DEXKIT_HOST_LIBRARY")
        assumeTrue("Requires $variable and a host DexKit JNI library", apk != null && library != null)
        System.load(library!!)
        DexKitBridge.create(apk!!).use(block)
    }

    @Test
    fun uses925ExtraActionsInBothMenus() = withApk("BILI_925_APK") { bridge ->
        val members = locateBiliNewRelateVideoMenu(bridge)
        val show = bridge.getMethodData(members.getValue("show").descriptor)!!
        assertEquals(18, show.paramCount)
        assertEquals("java.util.List", show.paramTypeNames[7])
        assertEquals("int", show.paramTypeNames.last())
        val entry = bridge.getMethodData(members.getValue("extraItem").descriptor)!!
        assertEquals(listOf("java.lang.String", "java.lang.String", "kotlin.jvm.functions.Function0"),
            entry.paramTypeNames)
        // 普通菜单读取同一个操作项，NF 菜单也接收额外操作列表并调用它的本地回调。
        assertTrue(show.usingFields.any { it.field.className == entry.className })
        assertTrue(show.invokes.any {
            it.isConstructor && it.className.endsWith("RelateCardMoreMenuHelper\$showNfMenu\$1") &&
                "java.util.List" in it.paramTypeNames
        })
        val nfClick = bridge.getClassData(
            "com.bilibili.ship.theseus2.united.page.intro.module.relate.RelateNfMenuService\$show\$2"
        )!!.methods.single {
            it.methodName.startsWith("invokeSuspend\$lambda\$") &&
                it.paramTypeNames.firstOrNull() == entry.className
        }
        assertTrue(nfClick.usingFields.any {
            it.field.className == entry.className && it.field.typeName == "kotlin.jvm.functions.Function0"
        })
        assertTrue(nfClick.invokes.any { it.className == "kotlin.jvm.functions.Function0" && it.methodName == "invoke" })
        assertEquals("long", bridge.getFieldData(members.getValue("id").descriptor)!!.typeName)
        assertFalse("nfMenu" in members)
    }

    @Test
    fun keeps919MenuAndFeedbackHooks() = withApk("BILI_NEW_SHARE_APK") { bridge ->
        val members = locateBiliNewRelateVideoMenu(bridge)
        val show = bridge.getMethodData(members.getValue("show").descriptor)!!
        assertEquals(13, show.paramCount)
        assertFalse("extraItem" in members)
        assertEquals(5, bridge.getMethodData(members.getValue("nfMenu").descriptor)!!.paramCount)
        assertEquals("invoke", members.getValue("nfClick").memberName)
        assertEquals("long", bridge.getFieldData(members.getValue("id").descriptor)!!.typeName)
    }
}
