package com.lookie.oicon.hooks.launcher

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.lookie.oicon.contract.DarkIconMode
import com.lookie.oicon.hooks.IconReflection
import com.lookie.oicon.hooks.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule

internal object LauncherIconCacheResetHook {
    private const val APP_STATE_CLASS = "com.android.launcher3.LauncherAppState"
    private const val GET_ICON_CACHE = "getIconCache"
    private const val CLEAR_ICON_CACHE = "clearIconsCacheAndDb"
    private const val WORKSPACE_DATABASE = "launcher.db"
    private val WORKSPACE_ICON_TABLES =
        listOf(
            "singledesktopitems",
            "singledesktopitems_draw",
            "singledesktopitems_simple",
        )

    private val resetLock = Any()

    @Volatile
    private var resetAttempted = false

    fun install(module: XposedModule, classLoader: ClassLoader): Int {
        val appStateClass =
            IconReflection.loadClass(classLoader, APP_STATE_CLASS)
                ?: run {
                    ModuleLog.warn("未找到 Launcher 图标缓存入口：$APP_STATE_CLASS")
                    return 0
                }
        val getIconCache =
            IconReflection.findMethod(appStateClass, GET_ICON_CACHE)
                ?: run {
                    ModuleLog.warn("未找到 LauncherAppState#$GET_ICON_CACHE")
                    return 0
                }

        return runCatching {
            module
                .hook(getIconCache)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val iconCache = chain.proceed()
                    if (iconCache != null) {
                        resetOnce(chain.thisObject, iconCache)
                    }
                    iconCache
                }
            1
        }.getOrElse {
            ModuleLog.error("安装图标缓存 Hook 失败", it)
            0
        }
    }

    private fun resetOnce(owner: Any?, iconCache: Any) {
        synchronized(resetLock) {
            if (resetAttempted) return
            resetAttempted = true
            runCatching { resetIfNeeded(owner, iconCache) }
                .onFailure {
                    ModuleLog.warnOnce("cache:reset", "检查图标缓存失败", it)
                }
        }
    }

    private fun resetIfNeeded(owner: Any?, iconCache: Any) {
        val context =
            contextOf(owner, iconCache)
                ?: run {
                    ModuleLog.warnOnce("cache:context", "无法获取 Launcher 上下文，跳过旧图标缓存清理")
                    return
                }
        val preferences =
            context.getSharedPreferences(DarkIconMode.CACHE_PREFS_NAME, Context.MODE_PRIVATE)
        if (preferences.getInt(DarkIconMode.CACHE_VERSION_KEY, 0) >= DarkIconMode.CACHE_VERSION) {
            return
        }

        val clearMethod =
            IconReflection.findMethod(iconCache.javaClass, CLEAR_ICON_CACHE)
                ?: run {
                    ModuleLog.warnOnce("cache:clear-method", "未找到图标缓存清理方法：$CLEAR_ICON_CACHE")
                    return
                }
        val workspaceRows = clearWorkspaceIconBlobs(context)
        clearMethod.invoke(iconCache)
        preferences
            .edit()
            .putInt(DarkIconMode.CACHE_VERSION_KEY, DarkIconMode.CACHE_VERSION)
            .apply()
        ModuleLog.info(
            "旧图标缓存已清理，将按 OIconDark 规则重建（桌面图标=$workspaceRows）",
        )
    }

    private fun clearWorkspaceIconBlobs(context: Context): Int {
        val databaseFile = context.getDatabasePath(WORKSPACE_DATABASE)
        if (!databaseFile.isFile) return 0

        return runCatching {
            SQLiteDatabase.openDatabase(
                databaseFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READWRITE,
            ).use { database ->
                var updatedRows = 0
                database.beginTransaction()
                try {
                    val values = ContentValues().apply { putNull("icon") }
                    for (table in WORKSPACE_ICON_TABLES) {
                        if (!tableExists(database, table)) continue
                        updatedRows +=
                            database.update(
                                table,
                                values,
                                "itemType = 0 AND icon IS NOT NULL",
                                null,
                            )
                    }
                    database.setTransactionSuccessful()
                } finally {
                    database.endTransaction()
                }
                updatedRows
            }
        }.getOrElse {
            ModuleLog.warnOnce("cache:workspace-db", "清理桌面工作区图标缓存失败", it)
            0
        }
    }

    private fun tableExists(database: SQLiteDatabase, table: String): Boolean =
        database
            .rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ? LIMIT 1",
                arrayOf(table),
            )
            .use { cursor -> cursor.moveToFirst() }

    private fun contextOf(owner: Any?, iconCache: Any): Context? {
        val ownerContext =
            owner?.let {
                IconReflection.findMethod(it.javaClass, "getContext")
                    ?.invoke(it) as? Context
            }
        return ownerContext
            ?: IconReflection.findField(iconCache.javaClass, "mContext")
                ?.get(iconCache) as? Context
    }
}
