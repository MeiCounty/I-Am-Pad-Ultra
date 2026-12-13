package io.github.ezta23x.impadultra.zygisk

import android.content.pm.ApplicationInfo
import io.github.libxposed.api.XposedModuleInterface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleActivatorTest {

    @Test
    fun packageReadyParam_getAppComponentFactory_returnsNullWithoutClassCastException() {
        val appInfo = ApplicationInfo().apply {
            packageName = "com.tencent.mm"
            appComponentFactory = "androidx.core.app.CoreComponentFactory"
        }
        val hostLoader = ModuleActivatorTest::class.java.classLoader!!
        val param = ModuleActivator.synthesizePackageReadyParam(
            appInfo = appInfo,
            hostLoader = hostLoader,
            ifaceLoader = XposedModuleInterface.PackageReadyParam::class.java.classLoader!!,
        )

        assertEquals("com.tencent.mm", param.packageName)
        assertSame(appInfo, param.applicationInfo)
        assertSame(hostLoader, param.classLoader)
        assertSame(hostLoader, param.defaultClassLoader)
        assertTrue(param.isFirstPackage)
        // Must conform to libxposed 101 AppComponentFactory? return contract (not String).
        assertNull(param.appComponentFactory)
    }

    @Test
    fun zygiskEntryInit_returnsBooleanContractAndFalseOnFailure() {
        val initMethod = ZygiskEntry::class.java.getDeclaredMethod(
            "init",
            String::class.java,
            Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
        )
        assertEquals(Boolean::class.javaPrimitiveType, initMethod.returnType)

        ZygiskEntry.resetForTesting()
        assertFalse(ZygiskEntry.init("", false, false))
        assertFalse(ZygiskEntry.init("   :push", false, false))
        // Without native JNI registration on host JVM, nativeInitialize() throws UnsatisfiedLinkError -> returns false.
        assertFalse(ZygiskEntry.init("com.tencent.mm", false, false))
        ZygiskEntry.resetForTesting()
    }
}
