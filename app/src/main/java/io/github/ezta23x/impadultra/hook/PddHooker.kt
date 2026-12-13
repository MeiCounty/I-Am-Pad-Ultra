package io.github.ezta23x.impadultra.hook

import android.annotation.SuppressLint
import android.util.Log
import com.highcapable.kavaref.extension.toClassOrNull
import io.github.ezta23x.impadultra.BuildConfig
import io.github.ezta23x.impadultra.core.AppHooker
import io.github.ezta23x.impadultra.core.DexMethodCache
import io.github.ezta23x.impadultra.core.PropCowNative
import io.github.ezta23x.impadultra.core.ZygiskRuntimeInfo
import io.github.ezta23x.impadultra.core.afterApplicationAttach
import io.github.ezta23x.impadultra.core.hasAnyClass
import io.github.ezta23x.impadultra.core.isIgnoredAuxProcess
import io.github.ezta23x.impadultra.core.matchesPackageFamily
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Zero-DexKit tablet co-login adapter for Pinduoduo (`com.xunmeng.pinduoduo` and clones):
 * - Both Pinduoduo's login pad gate and global `isTablet` telemetry helper short-circuit on
 *   `ro.build.characteristics` containing `"tablet"` across all device brands.
 * - Uses per-process `/dev/__properties__` Copy-On-Write (`ro.build.characteristics=tablet`)
 *   under both Zygisk (in `preAppSpecialize` + `dlclose`) and LSPosed (`libimpad_cow.so`),
 *   covering main, `:titan`, and auxiliary business processes with zero ART hooks and no DexKit.
 * - Falls back to hooking `android.os.SystemProperties.get` (and `android.os.PddSystemProperties.get`
 *   if needed) only when COW is unavailable or the ROM lacks the property slot.
 */
internal class PddHooker : AppHooker {

    override val name: String = "Pinduoduo"

    companion object {
        private const val TAG = "${BuildConfig.APPLICATION_ID}.PDD"
        internal const val TARGET_PACKAGE = "com.xunmeng.pinduoduo"
        internal const val PROP_CHARACTERISTICS = "ro.build.characteristics"
        internal const val VALUE_TABLET = "tablet"
        private const val SYS_PROPS_CLASS = "android.os.SystemProperties"
        private const val PDD_SYS_PROPS_CLASS = "android.os.PddSystemProperties"

        internal fun isTargetPackage(packageName: String?): Boolean =
            packageName != null && matchesPackageFamily(packageName, TARGET_PACKAGE)

        internal fun isTabletCharacteristics(value: String?): Boolean =
            value?.contains(VALUE_TABLET) == true

        internal fun resolveCharacteristicsOverride(key: String?): String? =
            if (key == PROP_CHARACTERISTICS) VALUE_TABLET else null

        internal fun needsJavaHookFallback(charOk: Boolean): Boolean = !charOk
    }

    private val hooked = AtomicBoolean(false)

    override fun matchesPackage(packageName: String): Boolean =
        isTargetPackage(packageName)

    override fun matchesClassLoader(classLoader: ClassLoader?): Boolean =
        classLoader.hasAnyClass(
            "com.xunmeng.pinduoduo.ui.activity.MainFrameActivity",
            "com.xunmeng.pinduoduo.ui.activity.HomeActivity",
            "com.xunmeng.pinduoduo.basekit.BaseApplication",
            PDD_SYS_PROPS_CLASS,
        )

    override fun hook(
        module: XposedModule,
        param: XposedModuleInterface.PackageReadyParam,
        processName: String?,
    ) {
        if (isIgnoredAuxProcess(processName)) {
            return
        }
        if (processName == null || processName == param.packageName) {
            cleanupPddLegacyTraces(param)
        }
        if (!hooked.compareAndSet(false, true)) {
            return
        }

        val procLabel = processName ?: "unknown"
        if (ZygiskRuntimeInfo.processName == null) {
            val charOk = PropCowNative.applyTabletCharacteristics()
            if (!needsJavaHookFallback(charOk)) {
                module.log(Log.INFO, TAG, "PDD zero-hook COW active (LSPosed, $procLabel)")
                return
            }
            module.log(
                Log.WARN,
                TAG,
                "PDD native COW unavailable, falling back to Java property hook ($procLabel)",
            )
        } else {
            val liveCharOk = probeLiveCharacteristics(param.classLoader)
            if (liveCharOk != null && !needsJavaHookFallback(liveCharOk)) {
                module.log(Log.INFO, TAG, "PDD zero-hook COW active (Zygisk, $procLabel)")
                return
            }
        }

        val sysPropInstalled = runCatching {
            @SuppressLint("PrivateApi")
            val sysPropsClass = Class.forName(SYS_PROPS_CLASS, false, param.classLoader)
            installPropertyHooks(module, sysPropsClass, "SystemProperties")
        }.onFailure {
            module.log(Log.WARN, TAG, "PDD SystemProperties lookup failed: ${it.message}")
        }.getOrDefault(0)

        if (sysPropInstalled >= 2) {
            module.log(
                Log.INFO,
                TAG,
                "PDD SystemProperties fallback hook installed ($sysPropInstalled methods, $procLabel)",
            )
            return
        }

        val pddSysPropsDirect = PDD_SYS_PROPS_CLASS.toClassOrNull(param.classLoader)
        if (pddSysPropsDirect != null) {
            val pddInstalled = installPropertyHooks(module, pddSysPropsDirect, "PddSystemProperties")
            val total = sysPropInstalled + pddInstalled
            if (total > 0) {
                module.log(
                    Log.INFO,
                    TAG,
                    "PDD property fallback hook installed ($total methods, $procLabel)",
                )
            } else {
                module.log(Log.WARN, TAG, "PDD property fallback installed 0 methods ($procLabel)")
            }
            return
        }

        module.afterApplicationAttach(param.classLoader, TAG) { context ->
            val pddCls = PDD_SYS_PROPS_CLASS.toClassOrNull(context.classLoader)
            if (pddCls == null) {
                if (sysPropInstalled == 0) {
                    module.log(Log.WARN, TAG, "PDD PddSystemProperties not found ($procLabel)")
                }
                return@afterApplicationAttach
            }
            val pddInstalled = installPropertyHooks(module, pddCls, "PddSystemProperties")
            val total = sysPropInstalled + pddInstalled
            if (total > 0) {
                module.log(
                    Log.INFO,
                    TAG,
                    "PDD deferred property fallback installed ($total methods, $procLabel)",
                )
            } else {
                module.log(Log.WARN, TAG, "PDD deferred property fallback installed 0 methods ($procLabel)")
            }
        }
    }

    internal fun installPropertyHooks(
        module: XposedModule,
        targetClass: Class<*>,
        label: String,
    ): Int {
        var installed = 0
        val interceptor = { chain: XposedInterface.Chain ->
            val key = chain.args.firstOrNull() as? String
            resolveCharacteristicsOverride(key) ?: chain.proceed()
        }

        runCatching {
            val getSingle = targetClass.getDeclaredMethod("get", String::class.java)
            getSingle.isAccessible = true
            module.hook(getSingle)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(interceptor)
            installed++
        }.onFailure {
            module.log(Log.WARN, TAG, "PDD hook $label.get(String) failed: ${it.message}")
        }

        runCatching {
            val getWithDef = targetClass.getDeclaredMethod(
                "get",
                String::class.java,
                String::class.java,
            )
            getWithDef.isAccessible = true
            module.hook(getWithDef)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(interceptor)
            installed++
        }.onFailure {
            module.log(Log.WARN, TAG, "PDD hook $label.get(String,String) failed: ${it.message}")
        }

        return installed
    }

    @SuppressLint("PrivateApi")
    private fun probeLiveCharacteristics(classLoader: ClassLoader): Boolean? =
        runCatching {
            val sysPropsClass = Class.forName(SYS_PROPS_CLASS, false, classLoader)
            val getWithDef = sysPropsClass.getDeclaredMethod(
                "get",
                String::class.java,
                String::class.java,
            ).apply { isAccessible = true }
            val charVal = getWithDef.invoke(null, PROP_CHARACTERISTICS, "") as? String
            isTabletCharacteristics(charVal)
        }.getOrNull()

    private fun cleanupPddLegacyTraces(param: XposedModuleInterface.PackageReadyParam) {
        DexMethodCache.cleanupLegacyTraces(
            dataDir = param.applicationInfo.dataDir,
            removeMethodCache = true,
        )
    }
}
