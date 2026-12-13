package io.github.ezta23x.impadultra

import android.os.Build
import android.os.Process
import android.util.Log
import io.github.ezta23x.impadultra.core.AppHooker
import io.github.ezta23x.impadultra.core.ProcessResolver
import io.github.ezta23x.impadultra.hook.CustomWeWorkHooker
import io.github.ezta23x.impadultra.hook.DingTalkHooker
import io.github.ezta23x.impadultra.hook.PddHooker
import io.github.ezta23x.impadultra.hook.QqHooker
import io.github.ezta23x.impadultra.hook.WeChatHooker
import io.github.ezta23x.impadultra.hook.WeWorkHooker
import io.github.ezta23x.impadultra.hook.XhsHooker
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.util.concurrent.ConcurrentHashMap

class HookEntrance : XposedModule() {

    @Volatile
    private var moduleProcessName: String? = null
    private val activatedHookers: MutableSet<String> = ConcurrentHashMap.newKeySet()

    // Keep WeWorkHooker before CustomWeWorkHooker so standard com.tencent.wework
    // does not get routed to CustomWeWorkHooker.
    internal val hookers: List<AppHooker> = listOf(
        QqHooker(),
        WeChatHooker(),
        WeWorkHooker(),
        XhsHooker(),
        DingTalkHooker(),
        PddHooker(),
        CustomWeWorkHooker(),
    )

    internal fun findHooker(param: XposedModuleInterface.PackageReadyParam): AppHooker? =
        hookers.firstOrNull { it.matchesPackage(param.packageName) }
            ?: hookers.firstOrNull { it.matchesClassLoader(param.classLoader) }

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        super.onModuleLoaded(param)
        moduleProcessName = param.processName
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (!param.isFirstPackage) {
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            runCatching { Process.isIsolated() }.getOrDefault(false)
        ) {
            return
        }
        val hooker = findHooker(param) ?: run {
            val processName = ProcessResolver.resolve(moduleProcessName)
            runCatching {
                log(
                    Log.INFO,
                    BuildConfig.APPLICATION_ID,
                    "No matching adapter for ${param.packageName} (process=${processName ?: "unknown"})",
                )
            }
            return
        }
        if (!activatedHookers.add(hooker.name)) {
            return
        }
        val processName = ProcessResolver.resolve(moduleProcessName)
        hooker.hook(this, param, processName)
    }
}
