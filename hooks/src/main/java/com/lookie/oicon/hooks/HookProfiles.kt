package com.lookie.oicon.hooks

import com.lookie.oicon.contract.ModuleContract

internal enum class HookCapability {
    ICON_LOADING,
    THEME_ICON_CACHE_BYPASS,
    LAUNCHER_CACHE_RESET,
}

internal data class HookProfile(
    val packageName: String,
    val capabilities: Set<HookCapability>,
)

internal object HookProfiles {
    private val sharedCapabilities =
        setOf(
            HookCapability.ICON_LOADING,
            HookCapability.THEME_ICON_CACHE_BYPASS,
        )

    fun find(packageName: String): HookProfile? =
        when (packageName) {
            ModuleContract.LAUNCHER_PACKAGE ->
                HookProfile(
                    packageName = packageName,
                    capabilities = sharedCapabilities + HookCapability.LAUNCHER_CACHE_RESET,
                )

            ModuleContract.SETTINGS_PACKAGE,
            ModuleContract.SMART_SIDEBAR_PACKAGE,
            ->
                HookProfile(
                    packageName = packageName,
                    capabilities = sharedCapabilities,
                )

            else -> null
        }
}
