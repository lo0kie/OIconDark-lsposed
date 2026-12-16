package com.lookie.oicon.contract

object ModuleContract {
    const val LOG_TAG = "OIconDark"
    const val LAUNCHER_PACKAGE = "com.android.launcher"
    const val SETTINGS_PACKAGE = "com.android.settings"
    const val SMART_SIDEBAR_PACKAGE = "com.coloros.smartsidebar"

    val targetPackages: Set<String> =
        setOf(
            LAUNCHER_PACKAGE,
            SETTINGS_PACKAGE,
            SMART_SIDEBAR_PACKAGE,
        )
}
