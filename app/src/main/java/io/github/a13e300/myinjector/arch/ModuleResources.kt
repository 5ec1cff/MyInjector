package io.github.a13e300.myinjector.arch

import android.app.ActivityThread
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.content.res.loader.ResourcesLoader
import android.content.res.loader.ResourcesProvider
import android.os.ParcelFileDescriptor
import java.io.File
import java.util.WeakHashMap

internal class ModuleResources(path: String) {
    private val apkFile = File(path)
    val isUpdateAvailable: Boolean get() = !apkFile.exists()

    // Provider 复制并持有 fd，原 fd 在加载后关闭。旧资源仍可使用旧 APK。
    private val loader = ParcelFileDescriptor.open(
        apkFile, ParcelFileDescriptor.MODE_READ_ONLY
    ).use { fd ->
        ResourcesLoader().apply { addProvider(ResourcesProvider.loadFromApk(fd)) }
    }
    private val hosts = WeakHashMap<Resources, Unit>()

    fun addToHost(context: Context) {
        val resources = context.resources
        synchronized(hosts) {
            resources.addLoaders(loader)
            hosts[resources] = Unit
        }
    }

    fun createContext(host: Context): Context =
        host.createConfigurationContext(Configuration()).apply {
            resources.addLoaders(loader)
        }

    fun createResources(): Resources =
        createContext(ActivityThread.currentActivityThread().systemContext).resources

    fun removeFromHosts() {
        synchronized(hosts) {
            // 共享宿主资源不应在每次热重载后累积一个旧 loader。
            hosts.keys.forEach { it.removeLoaders(loader) }
            hosts.clear()
        }
        // 独立资源 Context 可能仍被旧弹窗使用，交由系统在回收资源时释放 fd。
    }
}
