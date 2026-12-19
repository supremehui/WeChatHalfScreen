package com.custom.wechathalfscreen.xposed

import com.custom.wechathalfscreen.common.Constants
import de.robv.android.xposed.XposedBridge

object XLog {
    fun i(msg: String) {
        try {
            XposedBridge.log("${Constants.LOG_PREFIX} $msg")
        } catch (_: Throwable) {
        }
    }

    fun e(msg: String, t: Throwable? = null) {
        try {
            XposedBridge.log("${Constants.LOG_PREFIX} [ERROR] $msg${if (t != null) ": ${t.message}" else ""}")
            if (t != null) {
                XposedBridge.log(t)
            }
        } catch (_: Throwable) {
        }
    }
}
