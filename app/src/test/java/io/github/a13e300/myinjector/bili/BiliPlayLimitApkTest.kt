package io.github.a13e300.myinjector.bili

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.luckypray.dexkit.DexKitBridge

class BiliPlayLimitApkTest {
    private fun checkApk(variable: String) {
        val apk = System.getenv(variable)
        val library = System.getenv("DEXKIT_HOST_LIBRARY")
        assumeTrue("Requires $variable and a host DexKit JNI library", apk != null && library != null)
        System.load(library!!)
        DexKitBridge.create(apk!!).use { bridge ->
            assertEquals("boolean", bridge.getFieldData(locateBiliKArcSupport(bridge).descriptor)!!.typeName)
            val copy = bridge.getClassData("com.bapis.bilibili.app.playerunite.v1.KPlayViewUniteReply")!!
                .methods.single { it.methodName == "copy\$default" }
            assertTrue("com.bapis.bilibili.playershared.KPlayArcConf" in copy.paramTypeNames)
            assertEquals(listOf("int", "java.lang.Object"), copy.paramTypeNames.takeLast(2))
            assertTrue(bridge.getClassData("com.bapis.bilibili.playershared.KPlayArcConf")!!.methods.any {
                it.isConstructor && it.paramTypeNames == listOf("int", "java.util.Map")
            })
            assertTrue(bridge.getClassData("com.bapis.bilibili.playershared.ArcConf")!!.methods.any {
                it.methodName == "getUnsupportSceneValueList" && it.paramCount == 0
            })
            val menu = locateBiliRestrictionMenu(bridge)
            for (key in listOf("aid", "cid")) assertEquals("kotlinx.coroutines.flow.MutableStateFlow",
                bridge.getFieldData(menu.getValue(key).descriptor)!!.typeName)
            val shared = locateBiliSubtitles(bridge)
            val menuMethod = bridge.getMethodData(shared.getValue("menu").descriptor)!!
            val click = bridge.getMethodData(shared.getValue("click").descriptor)!!
            val dismiss = bridge.getMethodData(shared.getValue("dismiss").descriptor)!!
            for (kind in listOf("ugc", "ogv")) {
                val callback = bridge.getFieldData(menu.getValue("$kind.owner").descriptor)!!.declaredClass
                val methods = callback.methods + callback.interfaces.flatMap { it.methods }
                assertTrue(methods.any { it.methodName == menuMethod.methodName && it.paramTypeNames == menuMethod.paramTypeNames })
                assertTrue(methods.any { it.methodName == click.methodName && it.paramTypeNames == click.paramTypeNames })
                assertTrue(methods.any { it.methodName == dismiss.methodName && it.paramCount == 0 })
            }
            for ((owner, method) in listOf(
                "app.playerunite.v1.PlayerMoss" to "executePlayViewUnite",
                "app.playurl.v1.PlayURLMoss" to "executePlayView",
                "app.listener.v1.ListenerMoss" to "executePlayURL",
                "app.view.v1.ViewMoss" to "executeView",
            )) assertTrue(bridge.getClassData("com.bapis.bilibili.$owner")!!.methods.any {
                it.methodName == method && it.paramCount == 1
            })
        }
    }

    @Test fun supports925() = checkApk("BILI_925_APK")
    @Test fun supports919() = checkApk("BILI_NEW_SHARE_APK")
}
