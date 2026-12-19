package com.custom.wechathalfscreen.xposed

import android.app.Application
import com.custom.wechathalfscreen.common.Constants
import com.custom.wechathalfscreen.common.ModuleStatus
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * Xposed / LSPosed entry point registered in assets/xposed_init.
 * Hooks all WeChat processes (main, :tools, :toolsmp, :appbrand*) for Sniffer & Lifecycle
 * so half-screen chats triggered from WebView/Official Accounts/MiniPrograms are always captured.
 */
class MainHook : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        try {
            when (lpparam.packageName) {
                Constants.MODULE_PACKAGE -> hookSelfStatus(lpparam)
                Constants.WECHAT_PACKAGE -> {
                    val isMainProcess = lpparam.processName == Constants.WECHAT_PACKAGE
                    hookWeChatProcess(lpparam.processName, isMainProcess)
                }
                Constants.SYSTEMUI_PACKAGE -> {
                    SystemUiTouchHook.install(lpparam)
                }
            }
        } catch (t: Throwable) {
            XLog.e("Unhandled error in MainHook.handleLoadPackage", t)
        }
    }

    private fun hookSelfStatus(lpparam: XC_LoadPackage.LoadPackageParam) {
        try {
            XposedHelpers.findAndHookMethod(
                ModuleStatus::class.java.name,
                lpparam.classLoader,
                "isModuleActive",
                XC_MethodReplacement.returnConstant(true)
            )
            XLog.i("Module self-status hook active")
        } catch (t: Throwable) {
            XLog.e("Failed to hook ModuleStatus.isModuleActive", t)
        }
    }

    private fun hookWeChatProcess(processName: String, isMainProcess: Boolean) {
        XLog.i("Initializing hooks in WeChat process=$processName (main=$isMainProcess)")

        try {
            XposedHelpers.findAndHookMethod(
                Application::class.java,
                "onCreate",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        try {
                            val app = param.thisObject as? Application ?: return
                            SnifferHook.setAppContext(app, processName)
                            NotificationHijackHook.setAppContext(app)
                            HalfChatLaunchReceiver.registerOnce(app, isMainProcess, processName)
                        } catch (t: Throwable) {
                            XLog.e("Error in Application.onCreate hook ($processName)", t)
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            XLog.e("Failed to hook Application.onCreate ($processName)", t)
        }

        SnifferHook.install(processName)
        HalfChatLifecycleHook.install()
        NotificationHijackHook.install()
    }
}
