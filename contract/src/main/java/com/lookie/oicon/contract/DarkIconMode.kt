package com.lookie.oicon.contract

object DarkIconMode {
    const val CACHE_PREFS_NAME = "oicon_module_state"
    const val CACHE_VERSION_KEY = "icon_cache_version"
    const val CACHE_VERSION = 30

    val DARK_BACKGROUND_TOP: Int = 0xFF383838.toInt()
    val DARK_BACKGROUND_BOTTOM: Int = 0xFF151515.toInt()

    fun shouldForceBackground(isDefaultStyle: Boolean, isDarkIconEnabled: Boolean): Boolean =
        isDefaultStyle && isDarkIconEnabled
}
