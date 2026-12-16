package com.lookie.oicon.hooks

import com.lookie.oicon.contract.ModuleContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HookProfilesTest {
    @Test
    fun launcherGetsSharedAndLauncherCapabilities() {
        assertEquals(
            setOf(
                HookCapability.ICON_LOADING,
                HookCapability.THEME_ICON_CACHE_BYPASS,
                HookCapability.LAUNCHER_CACHE_RESET,
            ),
            HookProfiles.find(ModuleContract.LAUNCHER_PACKAGE)?.capabilities,
        )
    }

    @Test
    fun settingsAndSidebarGetOnlySharedCapabilities() {
        val sharedCapabilities =
            setOf(
                HookCapability.ICON_LOADING,
                HookCapability.THEME_ICON_CACHE_BYPASS,
            )

        assertEquals(
            sharedCapabilities,
            HookProfiles.find(ModuleContract.SETTINGS_PACKAGE)?.capabilities,
        )
        assertEquals(
            sharedCapabilities,
            HookProfiles.find(ModuleContract.SMART_SIDEBAR_PACKAGE)?.capabilities,
        )
    }

    @Test
    fun unknownPackageGetsNoProfile() {
        assertNull(HookProfiles.find("com.example.icon"))
    }
}
