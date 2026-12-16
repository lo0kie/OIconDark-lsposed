package com.lookie.oicon

import com.lookie.oicon.hooks.IconHookInstaller
import com.lookie.oicon.hooks.ModuleLog
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface

class OIconDarkModule : XposedModule() {
    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        ModuleLog.info("模块已加载：${param.processName}")
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        runCatching {
            IconHookInstaller.install(
                module = this,
                classLoader = param.classLoader,
                packageName = param.packageName,
            )
        }.onFailure {
            ModuleLog.error("安装图标 Hook 失败：${param.packageName}", it)
        }
    }
}
