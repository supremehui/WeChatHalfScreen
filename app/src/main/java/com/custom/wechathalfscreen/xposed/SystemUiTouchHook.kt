package com.custom.wechathalfscreen.xposed

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.MotionEvent
import android.view.View
import com.custom.wechathalfscreen.common.Constants
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.reflect.Method

/**
 * Lightweight hook inside com.android.systemui that records the horizontal touch ratio (0.0..1.0)
 * when touching notifications in the Notification Shade (NotificationStackScrollLayout and
 * ExpandableNotificationRow) without modifying any notification layout or appearance.
 */
object SystemUiTouchHook {

    @Volatile
    private var lastSentTime = 0L

    @Volatile
    private var lastSentAction = -1

    fun install(lpparam: XC_LoadPackage.LoadPackageParam) {
        var hookedCount = 0

        // 1. Primary: NotificationStackScrollLayout.onInterceptTouchEvent (covers the entire shade list)
        val stackClass = XposedHelpers.findClassIfExists(
            "com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayout",
            lpparam.classLoader
        )
        if (stackClass != null) {
            if (hookMotionMethodInHierarchy(stackClass, "onInterceptTouchEvent", isRowView = false)) {
                hookedCount++
            }
        } else {
            XLog.i("NotificationStackScrollLayout not found in SystemUI")
        }

        // 2. Secondary: ExpandableNotificationRow.onTouchEvent & onInterceptTouchEvent
        val rowClass = XposedHelpers.findClassIfExists(
            "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow",
            lpparam.classLoader
        )
        if (rowClass != null) {
            if (hookMotionMethodInHierarchy(rowClass, "onTouchEvent", isRowView = true)) {
                hookedCount++
            }
            if (hookMotionMethodInHierarchy(rowClass, "onInterceptTouchEvent", isRowView = true)) {
                hookedCount++
            }
        } else {
            XLog.i("ExpandableNotificationRow not found in SystemUI")
        }

        XLog.i("SystemUiTouchHook initialized (hookedMethods=$hookedCount)")
    }

    private fun hookMotionMethodInHierarchy(
        targetClass: Class<*>,
        methodName: String,
        isRowView: Boolean
    ): Boolean {
        val method = findMethodUpHierarchy(targetClass, methodName, MotionEvent::class.java)
        if (method == null) {
            XLog.i("Method $methodName(MotionEvent) not found in hierarchy of ${targetClass.simpleName}")
            return false
        }

        // Avoid hooking View/ViewGroup globally — only hook if declared on a SystemUI class
        if (!method.declaringClass.name.startsWith("com.android.systemui")) {
            XLog.i("Skipping $methodName on ${method.declaringClass.name} (framework base class)")
            return false
        }

        return try {
            XposedBridge.hookMethod(
                method,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        try {
                            val event = param.args.getOrNull(0) as? MotionEvent ?: return
                            val action = event.actionMasked
                            if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_UP) return

                            val view = param.thisObject as? View ?: return
                            val ctx = view.context ?: return
                            val now = System.currentTimeMillis()
                            if (action == lastSentAction && now - lastSentTime < 50L) return
                            lastSentTime = now
                            lastSentAction = action

                            val ratio = computeHorizontalRatio(view, ctx, event, isRowView)
                            sendTapRatio(ctx, ratio, now)
                        } catch (_: Throwable) {
                        }
                    }
                }
            )
            XLog.i("Hooked ${method.declaringClass.simpleName}.$methodName(MotionEvent)")
            true
        } catch (t: Throwable) {
            XLog.e("Failed to hook ${method.declaringClass.name}.$methodName", t)
            false
        }
    }

    private fun computeHorizontalRatio(
        view: View,
        ctx: Context,
        event: MotionEvent,
        isRowView: Boolean
    ): Float {
        if (isRowView && view.width > 0) {
            val loc = IntArray(2)
            view.getLocationOnScreen(loc)
            val localX = (event.rawX - loc[0]).coerceIn(0f, view.width.toFloat())
            return (localX / view.width.toFloat()).coerceIn(0f, 1f)
        }
        val screenW = ctx.resources.displayMetrics.widthPixels.coerceAtLeast(1)
        return (event.rawX / screenW.toFloat()).coerceIn(0f, 1f)
    }

    private fun sendTapRatio(ctx: Context, ratio: Float, timestamp: Long) {
        val broadcast = Intent(Constants.ACTION_NOTIF_TOUCH_POINT).apply {
            component = ComponentName(
                Constants.MODULE_PACKAGE,
                "${Constants.MODULE_PACKAGE}.receiver.SniffLogReceiver"
            )
            addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND)
            putExtra(Constants.EXTRA_TAP_RATIO, ratio)
            putExtra(Constants.EXTRA_TAP_TIME, timestamp)
        }
        ctx.sendBroadcast(broadcast)
    }

    private fun findMethodUpHierarchy(
        startClass: Class<*>,
        name: String,
        vararg paramTypes: Class<*>
    ): Method? {
        var cur: Class<*>? = startClass
        while (cur != null && cur != Any::class.java) {
            try {
                return cur.getDeclaredMethod(name, *paramTypes)
            } catch (_: NoSuchMethodException) {
                cur = cur.superclass
            }
        }
        return null
    }
}
