package com.lookie.oicon.hooks

import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import com.lookie.oicon.contract.DarkIconMode
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.Collections

internal object ThemeIconCacheBypassHook {
    private const val EXT_CLASS = "android.app.UxIconPackageManagerExt"
    private const val GET_CACHED = "getCachedIconForThemeHelper"

    private val bypassedKeys =
        Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    fun install(module: XposedModule, classLoader: ClassLoader): Int {
        val extClass =
            IconReflection.loadClass(classLoader, EXT_CLASS)
                ?: run {
                    ModuleLog.warn("未找到主题图标缓存扩展：$EXT_CLASS")
                    return 0
                }
        val getCached =
            IconReflection.findMethod(
                extClass,
                GET_CACHED,
                String::class.java,
                Int::class.javaPrimitiveType ?: return 0,
            ) ?: run {
                ModuleLog.warn("未找到主题图标缓存读取方法：$GET_CACHED")
                return 0
            }

        return runCatching {
            module
                .hook(getCached)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val cached = chain.proceed() as? Drawable
                    if (cached == null || !ColorOsIconHooks.shouldForceCurrent()) {
                        cached
                    } else if (isOIconDarkDrawable(cached)) {
                        cached
                    } else {
                        val packageName = chain.args.getOrNull(0) as? String
                        val resourceId = chain.args.getOrNull(1) as? Int
                        if (
                            packageName != null &&
                            resourceId != null &&
                            bypassedKeys.add("$packageName#$resourceId")
                        ) {
                            null
                        } else {
                            cached
                        }
                    }
                }
            1
        }.getOrElse {
            ModuleLog.error("安装主题图标缓存绕过 Hook 失败", it)
            0
        }
    }

    private fun isOIconDarkDrawable(drawable: Drawable): Boolean {
        if (drawable !is AdaptiveIconDrawable) return false
        if (drawable.foreground is ProcessedIconDrawable) return true
        if (drawable.background is LayeredIconBackgroundDrawable) return true
        val gradient = drawable.background as? GradientDrawable ?: return false
        val colors = gradient.colors ?: return false
        return colors.size == 2 &&
            colors[0] == DarkIconMode.DARK_BACKGROUND_TOP &&
            colors[1] == DarkIconMode.DARK_BACKGROUND_BOTTOM
    }
}
