package io.github.a13e300.myinjector.xhs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.luckypray.dexkit.DexKitBridge

/** XHS_LATEST_APK 提供设备上的 9.60.1 APK。 */
class XhsLivePhotoCompatibilityTest {
    @Test fun locatesOriginalLivePhotoSavePathsIn9601() {
        val apk = System.getenv("XHS_LATEST_APK")
        val library = System.getenv("DEXKIT_HOST_LIBRARY")
        assumeTrue("Requires XHS 9.60.1 and a host DexKit JNI library", apk != null && library != null)
        System.load(library!!)
        DexKitBridge.create(apk!!).use { bridge ->
            val targets = locateXhsOriginalLivePhoto(bridge).mapValues { it.value.descriptor }
            assertEquals(mapOf(
                "videoUrl" to "Lpw9/j;->f(Ljava/lang/String;Z)Lio/reactivex/Observable;",
                "model" to "Lpw9/j;->c:Ln1a/e;",
                "holder" to "Ln1a/e;->l()Lcom/xingin/notebase/entities/notedetail/DetailNoteFeedHolder;",
                "note" to "Lcom/xingin/notebase/entities/notedetail/DetailNoteFeedHolder;->b()Lcom/xingin/entities/notedetail/NoteFeed;",
                "images" to "Lcom/xingin/entities/notedetail/NoteFeed;->O0()Ljava/util/ArrayList;",
                "playback" to "Lcom/xingin/entities/video/VideoInfoV2;->b(Ljava/lang/String;)Lcom/xingin/entities/VideoInfo;",
                "playbackUrl" to "Lcom/xingin/entities/VideoInfo;->url:Ljava/lang/String;",
                "batch" to "Lye7/a;-><init>(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;ZLjava/lang/String;Ljava/lang/String;Z)V",
                "single" to "Lvo9/i;-><init>(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;ZLjava/lang/String;Ljava/lang/String;Z)V",
            ), targets.filterKeys { !it.startsWith("mux.") })
            assertEquals(listOf("c0", "d0", "f0", "h0", "r", "t", "w").map {
                "Lpw9/$it;->k(Lome/v;Ljava/io/File;Ljava/io/File;)V"
            }.toSet(), targets.filterKeys { it.startsWith("mux.") }.values.toSet())
            val saveImage = bridge.findMethod {
                matcher { usingEqStrings("decode bitmap is null", "save image failed without watermark") }
            }.single()
            assertEquals("Lbp8/d;->subscribe(Lome/v;)V", saveImage.descriptor)
            val constructorTypes = bridge.getClassData("ye7.a")!!.methods.single { it.isConstructor }.paramTypeNames
            assertEquals("boolean", constructorTypes[4])
            assertEquals("java.lang.String", constructorTypes[6])
            val mux = bridge.getClassData("pw9.h0")!!.methods.single { it.paramCount == 3 }
            assertTrue(mux.invokes.any { it.className == "com.xiaomi.livephoto.MiLivePhotoTools" && it.methodName == "muxLivephoto" })
        }
    }
}
