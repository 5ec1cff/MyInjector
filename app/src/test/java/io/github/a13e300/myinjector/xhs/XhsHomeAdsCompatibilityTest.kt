package io.github.a13e300.myinjector.xhs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.luckypray.dexkit.DexKitBridge
import java.lang.reflect.Modifier

/** XHS_HOME_ADS_APK 提供设备上的 9.61.0 样本。 */
class XhsHomeAdsCompatibilityTest {
    @Test fun locatesHomeAdPathsIn9610() {
        val apk = System.getenv("XHS_HOME_ADS_APK")
        val library = System.getenv("DEXKIT_HOST_LIBRARY")
        assumeTrue("Requires XHS 9.61.0 and a host DexKit JNI library", apk != null && library != null)
        System.load(library!!)
        DexKitBridge.create(apk!!).use { bridge ->
            val targets = locateXhsHomeAds(bridge).mapValues { it.value.descriptor }
            assertEquals(mapOf(
                "process" to "Lrrd/x;->te(Lrrd/x;ZLjava/util/List;ZZZILjava/lang/Object;)Lkotlin/Pair;",
                "store" to "Lrrd/x;->Ge(Ljava/util/List;Z)V",
                "cache" to "Lnsd/j;->ie(Ljava/lang/String;)Ljava/util/List;",
                "restore" to "Lxrd/o0;->J0(Ljava/util/List;Ljava/util/List;Landroid/os/Parcelable;Z)Z",
                "view" to "Lrrd/x;->e:Lxrd/o0;",
                "channel" to "Lxrd/o0;->I:Lcom/xingin/entities/BaseChannelData;",
            ), targets)
            val process = bridge.getMethodData(targets.getValue("process"))!!
            assertTrue(Modifier.isStatic(process.modifiers))
            assertEquals(process.className, process.paramTypeNames[0])
            assertEquals(listOf(2), process.paramTypeNames.indices.filter { process.paramTypeNames[it] == "java.util.List" })
            assertTrue(process.callers.any { it.descriptor == "Lxrd/o0;->M0(Ljava/lang/String;)V" })
            for (name in listOf("com.xingin.entities.NoteItemBean", "com.xingin.entities.NativeMediaBean",
                "com.xingin.entities.explorefeed.MediaBean")) {
                val fields = bridge.getClassData(name)!!.fields
                assertEquals("boolean", fields.single { it.fieldName == "isAd" }.typeName)
                val tipName = if (name.endsWith("NoteItemBean")) "isShowAdTips" else "isShowAdsTip"
                assertEquals("boolean", fields.single { it.fieldName == tipName }.typeName)
            }
            assertEquals("com.xingin.entities.ad.AdsInfo", bridge.getClassData("com.xingin.entities.NoteItemBean")!!
                .fields.single { it.fieldName == "adsInfo" }.typeName)
            assertEquals("java.lang.String", bridge.getClassData("com.xingin.entities.NoteItemBean")!!
                .fields.single { it.fieldName == "modelType" }.typeName)
            assertEquals("java.lang.String", bridge.getClassData("com.xingin.entities.ad.AdsInfo")!!
                .fields.single { it.fieldName == "adsDesc" }.typeName)
        }
    }
}
