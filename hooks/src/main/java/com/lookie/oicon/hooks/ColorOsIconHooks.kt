package com.lookie.oicon.hooks

import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import com.lookie.oicon.contract.DarkIconMode
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method

internal object ColorOsIconHooks {
    private const val LOADER_CLASS = "android.app.OplusUXIconLoaderImpl"
    private const val GET_LOADER = "getLoader"
    private const val IS_DARK_MODE_ENABLE = "isDarkModeEnable"
    private const val IS_THEME_DEFAULT = "isThemeDefault"
    private const val BUILD_ADAPTIVE = "buildAdaptiveIconDrawable"
    private const val BUILD_THIRD_PARTY = "buildAdaptiveIconDrawableForThirdParty"
    private const val STYLE_CLASS = "android.app.uxicons.style.DefaultStyle"
    private const val LOAD_CONTEXT_CLASS = "android.app.uxicons.UxIconLoadContext"
    private const val TRY_LOAD_THEME_ICON = "tryLoadThemeIcon"

    private val themeLoadDepth = ThreadLocal<Int?>()
    @Volatile
    private var cachedLoader: Any? = null
    private var getLoader: Method? = null
    private var isDarkModeEnable: Method? = null
    private var isThemeDefault: Method? = null

    fun install(module: XposedModule, classLoader: ClassLoader): Int {
        val loaderClass =
            IconReflection.loadClass(classLoader, LOADER_CLASS)
                ?: run {
                    ModuleLog.warn("未找到 ColorOS 图标加载器：$LOADER_CLASS")
                    return 0
                }

        isDarkModeEnable = IconReflection.findMethod(loaderClass, IS_DARK_MODE_ENABLE)
        isThemeDefault = IconReflection.findMethod(loaderClass, IS_THEME_DEFAULT)
        getLoader = IconReflection.findMethod(loaderClass, GET_LOADER)
        if (isDarkModeEnable == null) {
            ModuleLog.warnOnce(
                "coloros:isDarkModeEnable",
                "未找到 ColorOS 图标状态方法：$IS_DARK_MODE_ENABLE，将无法判断是否接管",
            )
        }
        if (isThemeDefault == null) {
            ModuleLog.warnOnce(
                "coloros:isThemeDefault",
                "未找到 ColorOS 图标主题方法：$IS_THEME_DEFAULT，将无法判断是否接管",
            )
        }
        if (getLoader == null) {
            ModuleLog.warnOnce(
                "coloros:getLoader",
                "未找到 ColorOS 图标加载器实例方法：$GET_LOADER，旧主题缓存绕过不可用",
            )
        }

        var hooked = 0
        hooked += hookNativeThemeLoad(module, classLoader, loaderClass)
        hooked +=
            hookBuilder(
                module = module,
                loaderClass = loaderClass,
                name = BUILD_ADAPTIVE,
                thirdParty = false,
            )
        hooked +=
            hookBuilder(
                module = module,
                loaderClass = loaderClass,
                name = BUILD_THIRD_PARTY,
                thirdParty = true,
            )
        return hooked
    }

    private fun hookNativeThemeLoad(
        module: XposedModule,
        classLoader: ClassLoader,
        loaderClass: Class<*>,
    ): Int {
        val styleClass =
            IconReflection.loadClass(classLoader, STYLE_CLASS)
                ?: run {
                    ModuleLog.warn("未找到图标样式基类：$STYLE_CLASS")
                    return 0
                }
        val contextClass =
            IconReflection.loadClass(classLoader, LOAD_CONTEXT_CLASS)
                ?: run {
                    ModuleLog.warn("未找到图标加载上下文：$LOAD_CONTEXT_CLASS")
                    return 0
                }
        val method =
            IconReflection.findMethod(
                styleClass,
                TRY_LOAD_THEME_ICON,
                loaderClass,
                contextClass,
                Drawable::class.java,
            ) ?: run {
                ModuleLog.warn("未找到系统主题图标加载方法：$TRY_LOAD_THEME_ICON")
                return 0
            }

        return runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val depth = themeLoadDepth.get() ?: 0
                    themeLoadDepth.set(depth + 1)
                    try {
                        chain.proceed()
                    } finally {
                        if (depth == 0) {
                            themeLoadDepth.remove()
                        } else {
                            themeLoadDepth.set(depth)
                        }
                    }
                }
            1
        }.getOrElse {
            ModuleLog.error("安装系统主题图标保护 Hook 失败", it)
            0
        }
    }

    fun shouldForceCurrent(): Boolean {
        val loader =
            cachedLoader
                ?: getLoader
                    ?.let { method ->
                        runCatching { method.invoke(null) }
                            .onFailure {
                                ModuleLog.warnOnce(
                                    "coloros:getLoader:invoke",
                                    "读取 ColorOS 图标加载器失败",
                                    it,
                                )
                            }
                            .getOrNull()
                    }
                    ?.also { instance -> cachedLoader = instance }
                ?: return false
        return shouldForce(loader)
    }

    private fun hookBuilder(
        module: XposedModule,
        loaderClass: Class<*>,
        name: String,
        thirdParty: Boolean,
    ): Int {
        val tailType: Class<*> =
            if (thirdParty) {
                Int::class.javaPrimitiveType ?: return 0
            } else {
                Boolean::class.javaPrimitiveType ?: return 0
            }
        val method =
            IconReflection.findMethod(
                loaderClass,
                name,
                Resources::class.java,
                Drawable::class.java,
                Drawable::class.java,
                Drawable::class.java,
                tailType,
                tailType,
            ) ?: run {
                ModuleLog.warn("未找到图标组装方法：$name")
                return 0
            }

        return runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain -> forceDarkBackground(chain) }
            1
        }.getOrElse {
            ModuleLog.error("安装图标组装 Hook 失败：$name", it)
            0
        }
    }

    private fun forceDarkBackground(chain: XposedInterface.Chain): Any? {
        if ((themeLoadDepth.get() ?: 0) > 0) return chain.proceed()
        val owner = chain.thisObject
        if (!shouldForce(owner)) return chain.proceed()

        val args = chain.args
        val foreground = args.getOrNull(1) as? Drawable
        val background = args.getOrNull(2) as? Drawable
        if (foreground == null && background == null) return chain.proceed()

        val context = IconProcessingContext()
        val newForeground =
            if (foreground != null) {
                IconForegroundProcessor.processAdaptiveForeground(foreground, context) ?: foreground
            } else {
                background?.let { IconForegroundProcessor.processLegacyIcon(it, context) }
                    ?: return chain.proceed()
            }
        val baseBackground = createDarkBackground()
        val newBackground =
            if (foreground != null && background != null) {
                IconForegroundProcessor.processAdaptiveBackground(
                    background,
                    baseBackground,
                    context,
                )
            } else {
                baseBackground
            }

        val newArgs = arrayOfNulls<Any>(6)
        newArgs[0] = args.getOrNull(0)
        newArgs[1] = newForeground
        newArgs[2] = newBackground
        newArgs[3] = args.getOrNull(3)
        newArgs[4] = args.getOrNull(4)
        newArgs[5] = args.getOrNull(5)
        return chain.proceed(newArgs)
    }

    private fun shouldForce(owner: Any?): Boolean {
        if (owner == null) return false
        val darkIconEnabled = invokeBoolean(owner, isDarkModeEnable) ?: return false
        if (!darkIconEnabled) return false
        val defaultStyle = invokeBoolean(owner, isThemeDefault) ?: return false
        return DarkIconMode.shouldForceBackground(
            isDefaultStyle = defaultStyle,
            isDarkIconEnabled = darkIconEnabled,
        )
    }

    private fun invokeBoolean(owner: Any, method: Method?): Boolean? {
        if (method == null) return null
        val result =
            runCatching { method.invoke(owner) as? Boolean }.getOrElse {
                ModuleLog.warnOnce(
                    "coloros:state:${method.name}",
                    "读取图标主题状态失败：${method.name}",
                    it,
                )
                return null
            }
        if (result == null) {
            ModuleLog.warnOnce(
                "coloros:state:${method.name}:type",
                "读取图标主题状态返回非布尔值：${method.name}",
            )
        }
        return result
    }

    private fun createDarkBackground(): Drawable =
        GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                DarkIconMode.DARK_BACKGROUND_TOP,
                DarkIconMode.DARK_BACKGROUND_BOTTOM,
            ),
        )
}
