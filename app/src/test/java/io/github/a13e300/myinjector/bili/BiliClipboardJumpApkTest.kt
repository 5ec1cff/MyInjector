package io.github.a13e300.myinjector.bili

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.lang.reflect.Modifier
import org.luckypray.dexkit.DexKitBridge

class BiliClipboardJumpApkTest {
    private fun checkApk(variable: String) {
        val apk = System.getenv(variable)
        val library = System.getenv("DEXKIT_HOST_LIBRARY")
        assumeTrue("Requires $variable and a host DexKit JNI library", apk != null && library != null)
        System.load(library!!)
        DexKitBridge.create(apk!!).use { bridge ->
            val found = locateBiliClipboardJump(bridge)
            val show = bridge.getMethodData(found.getValue("show").descriptor)!!
            assertEquals("onShow", show.methodName)
            assertEquals(0, show.paramCount)
            assertEquals("void", show.returnTypeName)
            assertEquals("android.app.Application", bridge.getFieldData(found.getValue("context").descriptor)!!.typeName)
            assertTrue(show.invokes.any { it.className == "com.bilibili.lib.blrouter.BLRouter" })
            val finish = bridge.getMethodData(found.getValue("finish").descriptor)!!
            assertTrue(Modifier.isStatic(finish.modifiers))
            assertEquals(listOf("java.lang.String", "boolean", "android.content.Context"), finish.paramTypeNames)
            val setting = bridge.getMethodData(found.getValue("setting").descriptor)!!
            assertEquals(listOf("boolean"), setting.paramTypeNames)
            assertEquals("boolean", setting.returnTypeName)
            val factory = bridge.getMethodData(found.getValue("factory").descriptor)!!
            assertTrue(Modifier.isStatic(factory.modifiers))
            assertEquals(setting.className, factory.returnTypeName)
            // 被处理的回调只对应自动打开，确认弹窗使用另一套回调。
            val dispatch = bridge.findMethod { matcher {
                declaredClass("tv.danmaku.bili.ui.clipboard.ClipboardChecker")
                usingEqStrings("Clipboard jump page.")
            } }.single()
            val constructors = dispatch.invokes.filter { it.isConstructor && it.className == show.className }
            assertEquals(1, constructors.size)
            assertTrue(dispatch.invokes.any { it.methodName == "getMode" })
            assertTrue(dispatch.invokes.any { it.isConstructor && it.className != show.className &&
                it.declaredClass!!.interfaces.any { type -> type.name == "com.bilibili.app.dialogmanager.MainDialogManager\$IDialogInterface" } })
        }
    }

    @Test fun supports925() = checkApk("BILI_925_APK")
    @Test fun supports919() = checkApk("BILI_NEW_SHARE_APK")
}
