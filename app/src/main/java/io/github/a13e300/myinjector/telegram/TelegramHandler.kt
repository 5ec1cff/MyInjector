package io.github.a13e300.myinjector.telegram

import android.util.Log
import io.github.a13e300.myinjector.TelegramSettings
import io.github.a13e300.myinjector.arch.DynHook
import io.github.a13e300.myinjector.arch.DynHookManager
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.toObfsInfo
import java.io.InputStream
import java.io.OutputStream

abstract class MyDynHook(private val key: String) : DynHook() {
    override fun onHookError(t: Throwable) {
        TelegramHandler.hookErrors[key] = Log.getStackTraceString(t)
    }
}

object TelegramHandler : DynHookManager<TelegramSettings>() {
    override fun isEnabled(): Boolean = !settings.disabled

    private var _creator: ObfsTableCreator? = null
    val creator: ObfsTableCreator
        get() = _creator ?: ObfsTableCreator("tg", 8, appInfo = loadPackageParam.appInfo)
            .also {
                _creator = it
                TelegramResources.apkPaths = listOf(loadPackageParam.appInfo.sourceDir) + loadPackageParam.appInfo.splitSourceDirs.orEmpty()
            }
    val hookErrors = mutableMapOf<String, String>()

    override fun onHook() {
        super.onHook()

        creator.create("BaseFragment") { bridge ->
            (bridge.getClassData("org.telegram.ui.ActionBar.BaseFragment") ?: bridge.findClass {
                matcher {
                    fields {
                        add {
                            name("fragmentView")
                            type("android.view.View")
                        }
                    }
                }
            }.single()).toObfsInfo()
        }

        subHook(Settings())
        subHook(RestoreOldBottomBar())
        subHook(ContactPermission())
        subHook(AutoCheckDeleteMessageOption())
        subHook(CustomEmojiMapping)
        subHook(DisableMiuiVarFont())
        subHook(MutualContact())
        subHook(FakeInstallPermission())
        subHook(NoGoogleMaps())
        subHook(DisableVoiceOrCameraButton())
        subHook(DefaultSearchTab())
        subHook(HidePhoneNumber())
        subHook(AutoUncheckSharePhoneNumber())
        subHook(AlwaysShowStorySaveIcon())
        subHook(ShowMsgId())
        subHook(ProhibitChannelSwitching())
        subHook(UseSystemEmoji())
        subHook(LockEmojiPanel())
        subHook(LiteralQuoteMarkdown())
        subHook(AntiAntiCopy())
        subHook(ShowExactLastSeenTime())
        subHook(ChannelDetailNumbers())
        subHook(ShowIdInProfile())
        subHook(ShowDCInProfile())
        subHook(HistoricalNewsOption())
        subHook(RepeatMessage())
        subHook(AddSubItemChannel())
        subHook(AddInfoContainer())
        subHook(StickerLoadGuard())
        subHook(FixAccessibilityNodeClassName())
        subHook(OpenTgUserLink())
        subHook(FixHasAppToOpen())
        subHook(LongClickMention())
        subHook(AvatarPagerScrollToCurrent())
        subHook(DisableProfileAvatarBlur())

        subHook(AlwaysShowDownloadManager())
        subHook(RemoveArchiveFolder())
        subHook(SendImageWithHighQualityByDefault())
        subHook(HideFloatFab())
        subHook(CustomMapPosition())
        subHook(OpenLinkDialog())
        subHook(EmojiStickerMenu())
        subHook(RefreshStickerPacks())
        subHook(CopyPrivateChatLink())
        subHook(SaveSecretImage())
        finishDeobf()
    }

    override fun onChanged() {
        try {
            super.onChanged()
        } finally {
            // A newly enabled feature can open DexKit after initial startup.
            finishDeobf()
        }
    }

    private fun finishDeobf() {
        _creator?.let {
            it.persist()
            it.close()
            _creator = null
        }
    }

    override fun onReadSettings(input: InputStream): TelegramSettings =
        TelegramSettings.parseFrom(input)

    override fun defaultSettings(): TelegramSettings = TelegramSettings.getDefaultInstance()

    override fun onWriteSettings(output: OutputStream, setting: TelegramSettings) {
        settings.writeTo(output)
    }
}
