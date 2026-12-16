package com.lookie.oicon.hooks

import com.lookie.oicon.hooks.launcher.LauncherIconCacheResetHook
import io.github.libxposed.api.XposedModule
import java.util.EnumSet

object IconHookInstaller {
    private val installLock = Any()
    private val installedCapabilities = EnumSet.noneOf(HookCapability::class.java)

    fun install(
        module: XposedModule,
        classLoader: ClassLoader,
        packageName: String,
    ) {
        val profile = HookProfiles.find(packageName) ?: return

        synchronized(installLock) {
            val installedCounts = linkedMapOf<HookCapability, Int>()
            for (capability in profile.capabilities) {
                if (capability in installedCapabilities) continue

                val count = installCapability(module, classLoader, packageName, capability)
                if (count > 0) {
                    installedCapabilities.add(capability)
                    installedCounts[capability] = count
                }
            }

            if (installedCounts.isNotEmpty()) {
                val summary =
                    installedCounts.entries.joinToString("，") { (capability, count) ->
                        "${capability.label()}=$count"
                    }
                ModuleLog.info("${profile.packageName} Hook 安装完成：$summary")
            } else if (profile.capabilities.any { it !in installedCapabilities }) {
                ModuleLog.warnOnce(
                    "install:no-hooks:${profile.packageName}",
                    "未安装任何 Hook，当前 ColorOS 版本可能不兼容",
                )
            }
        }
    }

    private fun installCapability(
        module: XposedModule,
        classLoader: ClassLoader,
        packageName: String,
        capability: HookCapability,
    ): Int =
        runCatching {
            when (capability) {
                HookCapability.ICON_LOADING ->
                    ColorOsIconHooks.install(module, classLoader)

                HookCapability.THEME_ICON_CACHE_BYPASS ->
                    ThemeIconCacheBypassHook.install(module, classLoader)

                HookCapability.LAUNCHER_CACHE_RESET ->
                    LauncherIconCacheResetHook.install(module, classLoader)
            }
        }.getOrElse {
            ModuleLog.error("安装${capability.label()} Hook 失败：$packageName", it)
            0
        }

    private fun HookCapability.label(): String =
        when (this) {
            HookCapability.ICON_LOADING -> "图标"
            HookCapability.THEME_ICON_CACHE_BYPASS -> "主题缓存"
            HookCapability.LAUNCHER_CACHE_RESET -> "桌面缓存"
        }
}
