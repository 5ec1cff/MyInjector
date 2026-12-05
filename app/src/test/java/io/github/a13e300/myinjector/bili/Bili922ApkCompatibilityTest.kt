package io.github.a13e300.myinjector.bili

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.luckypray.dexkit.DexKitBridge

/** 使用用户设备提取的 9.22.0 样本验证定位与调用参数，APK 不随仓库分发。 */
class Bili922ApkCompatibilityTest {
    private fun withApk(block: (DexKitBridge) -> Unit) {
        val apk = System.getenv("BILI_LATEST_APK")
        val library = System.getenv("DEXKIT_HOST_LIBRARY")
        assumeTrue("Requires the 9.22.0 APK and a host DexKit JNI library", apk != null && library != null)
        System.load(library!!)
        DexKitBridge.create(apk!!).use(block)
    }

    @Test
    fun locatesVideoToolsAndKeepsTheirClickContract() = withApk { bridge ->
        val members = locateBiliSubtitles(bridge)
        val item = bridge.getMethodData(members.getValue("toolbarItem").descriptor)!!
        assertEquals("com.bilibili.playerbizcommonv2.widget.setting.channel.VideoSettingButtonComponent", item.className)
        assertEquals(listOf("z013", "androidx.compose.runtime.Composer", "int"), item.paramTypeNames)
        assertEquals(listOf("androidx.compose.ui.Modifier", "boolean", "kotlin.jvm.functions.Function0", "int", "java.lang.Object"),
            bridge.getMethodData(members.getValue("toolbarClickable").descriptor)!!.paramTypeNames)
        assertEquals("com.bilibili.ship.theseus2.ugc.intro.kingposition.UgcKingPositionService\$createSharePanel\$callback\$1",
            members.getValue("menu").className)
        assertEquals("Leeh2\$a;-><init>(Ljava/lang/String;Ljava/lang/String;Landroidx/compose/ui/graphics/ImageBitmap;Ljava/lang/String;Lorg/jetbrains/compose/resources/DrawableResource;Ljava/lang/String;Ljava/lang/String;Ljava/util/ArrayList;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V",
            members.getValue("itemConstructor").descriptor)
    }

    @Test
    fun locatesOpusButtonsAfterSourceLinesMove() = withApk { bridge ->
        val members = locateBiliOpusTask(bridge)
        assertEquals("Ltwv1;->invoke(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", members.getValue("bar").descriptor)
        assertEquals("Lzwv1;->a(IILandroidx/compose/runtime/Composer;Landroidx/compose/ui/Modifier;Landroidx/compose/ui/graphics/painter/Painter;Lkotlin/jvm/functions/Function0;ZZ)V",
            members.getValue("icon").descriptor)
        assertEquals(listOf("androidx.compose.ui.graphics.painter.Painter", "java.lang.String", "java.lang.String",
            "kotlin.jvm.functions.Function0", "boolean", "androidx.compose.runtime.Composer", "int", "int"),
            bridge.getMethodData(members.getValue("pill").descriptor)!!.paramTypeNames)
    }

    @Test
    fun historyNoLongerHasALegacyVersionButStillHasAnObservablePage() = withApk { bridge ->
        assertFalse(biliHistorySupportsLegacy(bridge))
        val page = locateBiliInterfaceTrace(bridge,
            "kntr.home.history.ui.HistoryRootScreen (HistoryRootScreen.kt:120)")
        assertEquals("kntr.home.history.ui.HistoryRootScreenKt", page.className)
        assertNotNull(bridge.getMethodData(page.descriptor))
    }
}
