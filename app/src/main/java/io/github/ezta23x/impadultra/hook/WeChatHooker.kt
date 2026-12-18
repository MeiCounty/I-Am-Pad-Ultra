package io.github.ezta23x.impadultra.hook

import android.util.Log
import io.github.ezta23x.impadultra.BuildConfig
import io.github.ezta23x.impadultra.core.AppHooker
import io.github.ezta23x.impadultra.core.DexMethodCache
import io.github.ezta23x.impadultra.core.afterApplicationAttach
import io.github.ezta23x.impadultra.core.hookToReturn
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.wrap.DexMethod
import java.lang.reflect.Modifier
import kotlin.coroutines.Continuation

internal class WeChatHooker : AppHooker {

    override val name: String = "WeChat"

    companion object {
        private const val TAG = "${BuildConfig.APPLICATION_ID}.WeChat"
    }

    override fun matches(param: XposedModuleInterface.PackageReadyParam): Boolean =
        param.packageName == "com.tencent.mm"

    override fun hook(
        module: XposedModule,
        param: XposedModuleInterface.PackageReadyParam,
        processName: String?,
    ) {
        if (processName != null && processName.contains(':')) {
            return
        }
        module.afterApplicationAttach(param.classLoader, TAG) { context ->
            val cache = DexMethodCache(module, context)
            val classLoader = context.classLoader

            runCatching {
                val finders = linkedMapOf<String, DexKitBridge.() -> DexMethod>(
                    "m_w1" to {
                        findMethod {
                            excludePackages("android", "androidx", "com")
                            matcher {
                                modifiers(Modifier.PUBLIC or Modifier.FINAL)
                                paramCount(3)
                                paramTypes(
                                    String::class.java,
                                    String::class.java,
                                    Continuation::class.java,
                                )
                                usingStrings(
                                    "MicroMsg.CgiCheckLoginAsPad",
                                    "/cgi-bin/micromsg-bin/checkloginaspad",
                                )
                            }
                        }.single().toDexMethod()
                    },
                    "m_w2" to {
                        findMethod {
                            searchPackages("com.tencent.mm.ui")
                            matcher {
                                modifiers(Modifier.PUBLIC or Modifier.STATIC)
                                paramCount(0)
                                usingStrings("royole", "tecno", "ro.os_foldable_screen_support")
                                returnType(Boolean::class.javaPrimitiveType!!)
                            }
                        }.singleOrNull()?.toDexMethod() ?: findMethod {
                            searchPackages("com.tencent.mm.ui")
                            matcher {
                                modifiers(Modifier.PUBLIC or Modifier.STATIC)
                                paramCount(0)
                                returnType(Boolean::class.javaPrimitiveType!!)
                                invokeMethods {
                                    add { usingStrings("royole") }
                                    add { usingStrings("ro.os_foldable_screen_support") }
                                }
                            }
                        }.singleOrNull()?.toDexMethod() ?: findMethod {
                            searchPackages("com.tencent.mm")
                            matcher {
                                modifiers(Modifier.PUBLIC or Modifier.STATIC)
                                paramCount(0)
                                returnType(Boolean::class.javaPrimitiveType!!)
                                usingStrings("inTabletEnv")
                            }
                        }.single().toDexMethod()
                    },
                )
                val resolved = cache.findOrLoadAllWithCallers(classLoader, "m_wc", finders)
                val checkLoginAsPad = resolved.methods.getValue("m_w1")
                val isFoldableOrTablet = resolved.methods.getValue("m_w2")
                module.hookToReturn(checkLoginAsPad, true, protective = true)
                module.hookToReturn(isFoldableOrTablet, true, protective = true)
                var deoptimized = 0
                for (caller in resolved.callers) {
                    if (runCatching { module.deoptimize(caller) }.getOrDefault(false)) {
                        deoptimized++
                    }
                }
                module.log(
                    Log.INFO,
                    TAG,
                    "WeChat hooked m_w1/m_w2 (deoptimized=$deoptimized/${resolved.callers.size})",
                )
            }.onFailure {
                module.log(Log.ERROR, TAG, "WeChat atomic pad hook skipped: ${it.message}")
            }
        }
    }
}
