package com.lookie.oicon.hooks

import java.lang.reflect.Field
import java.lang.reflect.Method

internal object IconReflection {
    fun loadClass(classLoader: ClassLoader, name: String): Class<*>? =
        runCatching { Class.forName(name, false, classLoader) }.getOrNull()

    fun findMethod(type: Class<*>, name: String, vararg parameters: Class<*>): Method? =
        runCatching { type.getMethod(name, *parameters) }.getOrNull()
            ?: runCatching { type.getDeclaredMethod(name, *parameters) }.getOrNull()?.also {
                it.isAccessible = true
            }

    fun findField(type: Class<*>, name: String): Field? =
        runCatching { type.getField(name) }.getOrNull()
            ?: runCatching { type.getDeclaredField(name) }.getOrNull()?.also {
                it.isAccessible = true
            }
}
