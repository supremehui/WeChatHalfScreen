package com.custom.wechathalfscreen.common

/**
 * Runtime Xposed activation marker.
 * MainHook hooks [isModuleActive] in the module's own process to return true.
 */
object ModuleStatus {
    @JvmStatic
    fun isModuleActive(): Boolean = false
}
