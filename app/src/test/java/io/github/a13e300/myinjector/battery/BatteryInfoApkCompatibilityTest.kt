package io.github.a13e300.myinjector.battery

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.luckypray.dexkit.DexKitBridge

/** 两个安全中心样本由环境变量提供，不将 APK 放入仓库。 */
class BatteryInfoApkCompatibilityTest {
    @Test fun locatesCapacityAndDateInterfaces() {
        val apks = System.getenv("SECURITY_CENTER_APKS")
        val library = System.getenv("DEXKIT_HOST_LIBRARY")
        assumeTrue("Requires Security Center APKs and host DexKit JNI", apks != null && library != null)
        System.load(library!!)
        val expected = listOf(
            mapOf("full" to "LI7/g;->h()I", "design" to "LI7/g;->i()I",
                "production" to "LI7/m;->e()Ljava/lang/String;", "firstUse" to "LI7/m;->m()Ljava/lang/String;"),
            mapOf("full" to "Lxh/i;->i()I", "design" to "Lxh/i;->j()I",
                "production" to "Lxh/o;->e()Ljava/lang/String;", "firstUse" to "Lxh/o;->m()Ljava/lang/String;"),
        )
        val paths = apks!!.split(java.io.File.pathSeparator)
        assertEquals(expected.size, paths.size)
        paths.forEachIndexed { index, apk ->
            DexKitBridge.create(apk).use { bridge ->
                assertEquals(expected[index], batteryInfoStrings.keys.associateWith {
                    locateBatteryInfoMethod(bridge, it).descriptor
                })
                val category = bridge.getClassData("miuix.preference.PreferenceCategory")!!
                assertEquals(1, category.methods.count {
                    it.isConstructor && it.paramTypeNames == listOf("android.content.Context", "android.util.AttributeSet")
                })
                val text = bridge.getClassData("miuix.preference.TextPreference")!!
                assertEquals(1, text.methods.count {
                    it.methodName == "setText" && it.paramTypeNames == listOf("java.lang.String")
                })
                val fragment = bridge.getClassData("com.miui.powercenter.nightcharge.ChargeProtectFragment")!!
                assertEquals(1, fragment.methods.count {
                    it.methodName == "onCreatePreferences" &&
                        it.paramTypeNames == listOf("android.os.Bundle", "java.lang.String")
                })
            }
        }
    }
}
