package io.github.a13e300.myinjector.bili

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.FieldUsingType

/** 用当前宿主样本检查新菜单读取的内容确实来自原生复制回调。 */
class BiliCommentContentApkTest {
    @Test
    fun usesTheSameRawTextFieldAsNativeCopy() {
        val apk = System.getenv("BILI_COMMENT_APK")
        val library = System.getenv("DEXKIT_HOST_LIBRARY")
        assumeTrue("Requires a Bili APK and a host DexKit JNI library", apk != null && library != null)
        System.load(library!!)
        DexKitBridge.create(apk!!).use { bridge ->
            val members = locateBiliCommentLink(bridge)
            val body = bridge.getFieldData(members.getValue("rawText").descriptor)!!
            assertEquals("java.lang.String", body.typeName)
            assertEquals("java.lang.String", bridge.getFieldData(members.getValue("authorName").descriptor)!!.typeName)
            val nativeCopy = body.readers.single { it.methodName == "invoke" && it.paramCount == 0 }
            val stringReads = nativeCopy.usingFields.filter {
                it.usingType == FieldUsingType.Read && it.field.className == body.className &&
                    it.field.typeName == "java.lang.String"
            }.map { it.field.descriptor }.distinct()
            assertEquals(listOf(body.descriptor), stringReads)
            assertTrue(nativeCopy.invokes.any {
                it.className == "kotlin.jvm.functions.Function1" && it.methodName == "invoke"
            })
            val menu = bridge.getMethodData(members.getValue("menu").descriptor)!!
            assertTrue(menu.invokes.any { it.isConstructor && it.className == nativeCopy.className })
        }
    }
}
