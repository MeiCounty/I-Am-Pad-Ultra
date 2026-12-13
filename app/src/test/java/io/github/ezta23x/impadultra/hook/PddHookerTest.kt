package io.github.ezta23x.impadultra.hook

import io.github.ezta23x.impadultra.HookEntrance
import io.github.ezta23x.impadultra.bridge.IHookBridge
import io.github.ezta23x.impadultra.zygisk.EmbeddedXposedInterface
import io.github.libxposed.api.XposedInterfaceWrapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Constructor
import java.lang.reflect.Executable
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Member
import java.lang.reflect.Method
import java.lang.reflect.Modifier

class PddHookerTest {

    @Suppress("unused")
    private object FakePddSystemProperties {
        @JvmStatic
        fun get(key: String): String = when (key) {
            "ro.build.characteristics" -> "nosdcard"
            "ro.product.model" -> "25067PYE3C"
            else -> ""
        }

        @JvmStatic
        fun get(key: String, def: String): String = when (key) {
            "ro.build.characteristics" -> "nosdcard"
            "ro.product.model" -> "25067PYE3C"
            else -> def
        }

        @JvmStatic
        fun getInt(key: String, def: Int): Int = def
    }

    private class RecordingHookBridge : IHookBridge {
        val callbacks = mutableMapOf<Member, IHookBridge.IMemberHookCallback>()

        override fun hookMethod(
            member: Member,
            callback: IHookBridge.IMemberHookCallback,
            priority: Int,
        ): IHookBridge.MemberUnhookHandle {
            callbacks[member] = callback
            return object : IHookBridge.MemberUnhookHandle {
                override fun unhook() {
                    callbacks.remove(member)
                }
            }
        }

        override fun deoptimize(executable: Executable): Boolean = false

        override fun invokeOriginalMethod(method: Method, thisObject: Any?, args: Array<Any?>): Any? =
            try {
                if (Modifier.isStatic(method.modifiers)) {
                    method.invoke(null, *args)
                } else {
                    method.invoke(thisObject, *args)
                }
            } catch (e: InvocationTargetException) {
                throw e.targetException ?: e
            }

        override fun <T> invokeOriginalConstructor(ctor: Constructor<T?>, thisObject: T, args: Array<Any?>) = Unit

        override fun <T> newInstanceOrigin(constructor: Constructor<T?>, vararg args: Any?): T {
            throw UnsupportedOperationException()
        }
    }

    private class TestHookParam(
        override val member: Member,
        override val thisObject: Any?,
        override val args: Array<Any?>,
    ) : IHookBridge.IMemberHookParam {
        override var result: Any? = null
        override var throwable: Throwable? = null
        override var extra: Any? = null
    }

    @Test
    fun isTargetPackage_matchesPddAndClones() {
        assertTrue(PddHooker.isTargetPackage("com.xunmeng.pinduoduo"))
        assertTrue(PddHooker.isTargetPackage("com.xunmeng.pinduoduo2"))
        assertTrue(PddHooker.isTargetPackage("clone.com.xunmeng.pinduoduo"))
        assertFalse(PddHooker.isTargetPackage("com.xunmeng.pinduoduos"))
        assertFalse(PddHooker.isTargetPackage("com.tencent.mm"))
        assertFalse(PddHooker.isTargetPackage(null))
    }

    @Test
    fun characteristicsHelpers_matchAndOverrideOnlyCharacteristicsProperty() {
        assertEquals("tablet", PddHooker.resolveCharacteristicsOverride("ro.build.characteristics"))
        assertNull(PddHooker.resolveCharacteristicsOverride("ro.product.model"))
        assertNull(PddHooker.resolveCharacteristicsOverride("ro.vivo.device.type"))
        assertNull(PddHooker.resolveCharacteristicsOverride(null))

        assertTrue(PddHooker.isTabletCharacteristics("tablet"))
        assertTrue(PddHooker.isTabletCharacteristics("nosdcard,tablet"))
        assertFalse(PddHooker.isTabletCharacteristics("nosdcard"))
        assertFalse(PddHooker.isTabletCharacteristics(null))

        assertFalse(PddHooker.needsJavaHookFallback(charOk = true))
        assertTrue(PddHooker.needsJavaHookFallback(charOk = false))
    }

    @Test
    fun installPropertyHooks_overridesCharacteristicsAndPassesThroughOtherKeys() {
        val bridge = RecordingHookBridge()
        val embedded = EmbeddedXposedInterface(bridge)
        val module = HookEntrance()
        (module as XposedInterfaceWrapper).attachFramework(embedded)

        val clazz = FakePddSystemProperties::class.java
        val installed = PddHooker().installPropertyHooks(module, clazz, "FakePddSystemProperties")
        assertEquals(2, installed)

        fun invokeHooked(method: Method, vararg args: Any?): Any? {
            val callback = bridge.callbacks.getValue(method)
            val param = TestHookParam(method, null, arrayOf(*args))
            callback.beforeHookedMember(param)
            assertNull(param.throwable)
            return param.result
        }

        val getSingle = clazz.getDeclaredMethod("get", String::class.java)
        val getWithDef = clazz.getDeclaredMethod("get", String::class.java, String::class.java)
        val getInt = clazz.getDeclaredMethod("getInt", String::class.java, Int::class.javaPrimitiveType)

        assertEquals("tablet", invokeHooked(getSingle, "ro.build.characteristics"))
        assertEquals("25067PYE3C", invokeHooked(getSingle, "ro.product.model"))
        assertEquals("", invokeHooked(getSingle, "ro.unknown.prop"))

        assertEquals("tablet", invokeHooked(getWithDef, "ro.build.characteristics", ""))
        assertEquals("25067PYE3C", invokeHooked(getWithDef, "ro.product.model", "fallback"))
        assertEquals("fallback", invokeHooked(getWithDef, "ro.unknown.prop", "fallback"))

        assertFalse(bridge.callbacks.containsKey(getInt))
    }
}
