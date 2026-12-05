package io.github.a13e300.myinjector.bili

import io.github.a13e300.myinjector.arch.ObfsInfo
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import org.luckypray.dexkit.DexKitBridge

internal fun locateBiliOpusTask(bridge: DexKitBridge): Map<String, ObfsInfo> {
    fun traced(name: String, file: String) = locateBiliInterfaceTrace(bridge,
        "kntr.app.following.opusDetail.ui.chrome.$name ($file)")
    return mapOf(
        "bar" to traced("OpusDetailNavBar.<anonymous>.<anonymous>", "OpusDetailNavBar.kt:160"),
        "pillBar" to traced("OpusMaskedActionPill", "OpusMaskedActionPill.kt:78"),
        "icon" to traced("NavIconButton", "OpusDetailNavBar.kt:292"),
        "pill" to traced("PillIconButton", "OpusMaskedActionPill.kt:154"),
    )
}

internal fun biliOpusTaskMembers(creator: ObfsTableCreator): Map<String, ObfsInfo> {
    val found by lazy { locateBiliOpusTask(creator.bridge) }
    return listOf("bar", "pillBar", "icon", "pill").associateWith { key ->
        creator.create("opusTask.$key") { found.getValue(key) }
    }
}
