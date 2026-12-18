package io.github.ezta23x.impadultra

import android.os.Process
import io.github.ezta23x.impadultra.core.AppHooker
import io.github.ezta23x.impadultra.core.ProcessResolver
import io.github.ezta23x.impadultra.hook.CustomWeWorkHooker
import io.github.ezta23x.impadultra.hook.DingTalkHooker
import io.github.ezta23x.impadultra.hook.PddHooker
import io.github.ezta23x.impadultra.hook.QqHooker
import io.github.ezta23x.impadultra.hook.TimHooker
import io.github.ezta23x.impadultra.hook.WeChatHooker
import io.github.ezta23x.impadultra.hook.WeWorkHooker
import io.github.ezta23x.impadultra.hook.XhsHooker
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface

class HookEntrance : XposedModule() {

    @Volatile
    private var moduleProcessName: String? = null

    // Keep WeWorkHooker before CustomWeWorkHooker so standard com.tencent.wework
    // does not get routed to CustomWeWorkHooker.
    internal val hookers: List<AppHooker> = listOf(
        QqHooker(),
        TimHooker(),
        WeChatHooker(),
        WeWorkHooker(),
        XhsHooker(),
        DingTalkHooker(),
        PddHooker(),
        CustomWeWorkHooker(),
    )

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        super.onModuleLoaded(param)
        moduleProcessName = param.processName
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (runCatching { Process.isIsolated() }.getOrDefault(false)) {
            return
        }
        val processName = ProcessResolver.resolve(moduleProcessName ?: runCatching { param.processName }.getOrNull())
        hookers.firstOrNull { it.matches(param) }?.hook(this, param, processName)
    }
}
