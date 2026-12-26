package io.github.a13e300.myinjector.bili

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.FieldUsingType

class BiliSettingsEntryApkTest {
    private fun withApk(variable: String, block: (DexKitBridge) -> Unit) {
        val apk = System.getenv(variable)
        val library = System.getenv("DEXKIT_HOST_LIBRARY")
        assumeTrue("Requires $variable and a host DexKit JNI library", apk != null && library != null)
        System.load(library!!)
        DexKitBridge.create(apk!!).use(block)
    }

    private fun checkMenuList(bridge: DexKitBridge, expected: String) {
        val members = locateBiliLegacySettingsEntry(bridge)
        val groups = members.getValue("groups")
        assertEquals(expected, groups.descriptor)
        val render = bridge.getMethodData(members.getValue("render").descriptor)!!
        assertTrue(render.usingFields.any {
            it.usingType == FieldUsingType.Read && it.field.descriptor == groups.descriptor
        })
        assertEquals(listOf(BILI_MINE_ITEM), bridge.getMethodData(members.getValue("click").descriptor)!!.paramTypeNames)
        assertEquals(listOf("tv.danmaku.bili.MainActivityV2", BILI_MINE_V2_ITEM),
            bridge.getMethodData(locateBiliNewSettingsClick(bridge).descriptor)!!.paramTypeNames)
    }

    @Test
    fun ignoresOtherListsIn925() = withApk("BILI_925_APK") { bridge ->
        val fragment = bridge.getClassData("tv.danmaku.bili.ui.main2.mine.HomeUserCenterFragment")!!
        assertTrue(fragment.fields.filter { it.typeName == "java.util.List" }.distinctBy { it.descriptor }.size > 1)
        checkMenuList(bridge, "Ltv/danmaku/bili/ui/main2/mine/HomeUserCenterFragment;->j1:Ljava/util/List;")
    }

    @Test
    fun keeps919MenuListAndClickRoutes() = withApk("BILI_NEW_SHARE_APK") { bridge ->
        checkMenuList(bridge, "Ltv/danmaku/bili/ui/main2/mine/HomeUserCenterFragment;->a1:Ljava/util/List;")
    }
}
