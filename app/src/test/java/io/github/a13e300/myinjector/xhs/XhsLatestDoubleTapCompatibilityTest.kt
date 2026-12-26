package io.github.a13e300.myinjector.xhs

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.luckypray.dexkit.DexKitBridge

/** XHS_LATEST_APK 提供设备提取的 9.60.1 样本。 */
class XhsLatestDoubleTapCompatibilityTest {
    @Test fun locatesDoubleTapPathsIn9601() {
        val apk = System.getenv("XHS_LATEST_APK")
        val library = System.getenv("DEXKIT_HOST_LIBRARY")
        assumeTrue("Requires XHS 9.60.1 and a host DexKit JNI library", apk != null && library != null)
        System.load(library!!)
        DexKitBridge.create(apk!!).use { bridge ->
            val targets = locateXhsDoubleTapLike(bridge).mapValues { it.value.descriptor }
            assertEquals(mapOf(
                "imageClickType" to "Lpc2/b0;-><clinit>()V",
                "videoClickType" to "Lsh9/a;-><clinit>()V",
                "imageDispatch" to "Lrne/e;->onNext(Ljava/lang/Object;)V",
                "followPhoto0" to "Leca/s;->onDoubleTap(Landroid/view/MotionEvent;)Z",
                "followPhoto1" to "Lfca/p;->onDoubleTap(Landroid/view/MotionEvent;)Z",
                "imageBrowser0" to "Lix9/l\$b;->onDoubleTap(Landroid/view/MotionEvent;)Z",
                "imageBrowser1" to "Lix9/o;->onDoubleTap(Landroid/view/MotionEvent;)Z",
                "imageBrowser2" to "Lix9/s;->onDoubleTap(Landroid/view/MotionEvent;)Z",
                "imageBrowser3" to "Lmw9/w\$b;->onDoubleTap(Landroid/view/MotionEvent;)Z",
                "dailyElement" to "Lyt6/c;->onDoubleTapEvent(Landroid/view/MotionEvent;)Z",
                "podcast" to "Lvz9/l0;->invokeSuspend(Ljava/lang/Object;)Ljava/lang/Object;",
            ), targets)
            val animation = bridge.findMethod {
                matcher { usingEqStrings("ImageMatrixPresenter", "showLikeLottie") }
            }.single()
            assertEquals(setOf(targets.getValue("imageBrowser1"), targets.getValue("imageBrowser2")),
                animation.callers.map { it.descriptor }.toSet())
            val classes = listOf("e9d/a1", "g6d/a4", "i7d/n1", "kxb/t2", "lh9/y2", "nbb/t1",
                "o29/r0", "qbb/l2", "sh9/l4", "wje/s3", "yw8/b1")
            assertEquals(classes.flatMap { name ->
                listOf("b", "d").map { "L$name;->$it(Landroid/view/MotionEvent;)V" }
            }.toSet(), locateXhsVideoDoubleTapSources(bridge, "sh9.a").map { it.descriptor }.toSet())
        }
    }
}
