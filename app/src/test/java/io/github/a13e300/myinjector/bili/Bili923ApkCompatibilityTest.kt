package io.github.a13e300.myinjector.bili

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.luckypray.dexkit.DexKitBridge

class Bili923ApkCompatibilityTest {
    @Test
    fun toolbarClickObjectHasAnR8BranchArgument() {
        val apk = System.getenv("BILI_923_APK")
        val library = System.getenv("DEXKIT_HOST_LIBRARY")
        assumeTrue("Requires the 9.23.0 APK and a host DexKit JNI library", apk != null && library != null)
        System.load(library!!)
        DexKitBridge.create(apk!!).use { bridge ->
            val members = locateBiliSubtitles(bridge)
            val render = bridge.getMethodData(members.getValue("toolbarItem").descriptor)!!
            val item = bridge.getClassData(render.paramTypeNames.first())!!
            val constructor = item.methods.single { it.isConstructor && it.paramCount == 7 }
            val click = bridge.getClassData(constructor.paramTypeNames[4])!!
            val clickConstructor = click.methods.single { it.isConstructor }
            assertEquals(List(6) { "java.lang.Object" } + "int", clickConstructor.paramTypeNames)
            assertTrue(click.methods.any { it.methodName == "invoke" && it.paramCount == 0 })
        }
    }
}
