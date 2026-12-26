package io.github.a13e300.myinjector.bili

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.luckypray.dexkit.DexKitBridge

class BiliCommentEmoteApkTest {
    private fun checkPopup(variable: String) {
        val apk = System.getenv(variable)
        val library = System.getenv("DEXKIT_HOST_LIBRARY")
        assumeTrue("Requires $variable and a host DexKit JNI library", apk != null && library != null)
        System.load(library!!)
        DexKitBridge.create(apk!!).use { bridge ->
            val members = locateBiliCommentEmote(bridge)
            val content = bridge.getMethodData(members.getValue("content").descriptor)!!
            assertEquals(listOf("kntr.common.comment.richtext.b", "boolean", "int",
                "kotlin.jvm.functions.Function0", "androidx.compose.runtime.Composer", "int"),
                content.paramTypeNames)
            assertEquals("Lkntr/common/comment/richtext/b;->b:J", members.getValue("packageId").descriptor)
            assertEquals("Lkntr/common/comment/richtext/b;->c:Ljava/lang/String;", members.getValue("emoteText").descriptor)
            assertEquals("Lkntr/common/comment/richtext/b;->g:Ljava/lang/String;", members.getValue("jumpTitle").descriptor)
            assertTrue(content.invokes.any { it.descriptor == members.getValue("text").descriptor })
            for (key in listOf("emoteText", "jumpTitle")) {
                assertTrue(content.usingFields.any { it.field.descriptor == members.getValue(key).descriptor })
            }
        }
    }

    @Test
    fun locates925PopupAndPackageField() = checkPopup("BILI_925_APK")

    @Test
    fun locates919PopupAndPackageField() = checkPopup("BILI_NEW_SHARE_APK")
}
