package com.custom.wechathalfscreen.xposed

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.custom.wechathalfscreen.common.Constants
import com.custom.wechathalfscreen.common.ModuleConfig
import org.json.JSONArray
import org.json.JSONObject

/**
 * Core cross-app transparent half-screen launcher executed inside WeChat's main process.
 * Enforces strict Task isolation, prevents stacking multiple half-screen windows,
 * and auto-cancels the source WeChat notification when opened.
 */
object HalfChatLauncher {

    const val DEFAULT_CHATTING_ACTIVITY = "com.tencent.mm.ui.chatting.ChattingUI"

    fun launchHalfChat(
        context: Context,
        wxid: String,
        animStyle: String = Constants.ANIM_STYLE_BOTTOM_SHEET,
        notifId: Int = -1,
        notifTag: String? = null
    ): Boolean {
        return try {
            val config = XPrefsReader.reloadAndRead()
            if (!config.moduleEnabled) {
                XLog.i("Module disabled; ignoring launch request for wxid=$wxid")
                return false
            }
            if (wxid.isBlank()) {
                XLog.e("Cannot launch half chat: wxid is blank")
                return false
            }

            // Close any existing half-screen window first so multiple notifications never stack
            HalfChatLifecycleHook.dismissExistingHalfActivitiesImmediately()

            // Auto-clear the source WeChat notification so it doesn't linger in status bar
            if (notifId != -1) {
                cancelSourceNotification(context, notifTag, notifId)
            }

            // Use ChattingUI for reliable Task isolation (ChattingMainUI is singleTask in WeChat's
            // manifest and pulls WeChat's main task to foreground when launched externally)
            val configuredTarget = config.targetActivityClass.trim()
            val targetClass = when {
                configuredTarget.isEmpty() -> DEFAULT_CHATTING_ACTIVITY
                looksLikeDialogClass(configuredTarget) -> DEFAULT_CHATTING_ACTIVITY
                configuredTarget == "com.tencent.mm.ui.chatting.variants.ChattingMainUI" -> DEFAULT_CHATTING_ACTIVITY
                else -> configuredTarget
            }

            val intent = buildIsolatedIntent(
                targetClass = targetClass,
                wxid = wxid,
                config = config,
                animStyle = animStyle
            )

            try {
                context.startActivity(intent)
                XLog.i("Launched half-screen activity=$targetClass for wxid=$wxid animStyle=$animStyle")
                return true
            } catch (t: Throwable) {
                XLog.e("Direct launch failed for $targetClass, retrying with $DEFAULT_CHATTING_ACTIVITY", t)
                if (targetClass != DEFAULT_CHATTING_ACTIVITY) {
                    val fallbackIntent = buildIsolatedIntent(
                        targetClass = DEFAULT_CHATTING_ACTIVITY,
                        wxid = wxid,
                        config = config,
                        animStyle = animStyle
                    )
                    context.startActivity(fallbackIntent)
                    XLog.i("Fallback launched $DEFAULT_CHATTING_ACTIVITY for wxid=$wxid")
                    return true
                }
                false
            }
        } catch (t: Throwable) {
            XLog.e("launchHalfChat failed for wxid=$wxid", t)
            false
        }
    }

    private fun buildIsolatedIntent(
        targetClass: String,
        wxid: String,
        config: ModuleConfig,
        animStyle: String
    ): Intent {
        return Intent().apply {
            component = ComponentName(Constants.WECHAT_PACKAGE, targetClass)

            // Mandatory Task-isolation flags so LauncherUI is never pulled up
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                    Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_NO_USER_ACTION
            )

            // Apply template Extras JSON first
            applyExtrasFromJson(this, config.extrasJson)

            // Strip notification-trampoline extras that cause WeChat to wake LauncherUI first
            removeExtra("LAUNCH_FROM_NOTIFICATION")
            removeExtra("nofification_type")
            removeExtra("notification_msg_id")
            removeExtra("notification_create_time")
            removeExtra("notification_title")

            // Ensure ChattingUI exits directly instead of navigating back to LauncherUI
            if (!hasExtra("finish_direct")) {
                putExtra("finish_direct", true)
            }

            // Override/inject target wxid (also keep Main_User in sync if present in template)
            val wxidKey = config.wxidKey.trim().ifEmpty { Constants.DEFAULT_WXID_KEY }
            putExtra(wxidKey, wxid)
            if (hasExtra("Main_User") || targetClass.endsWith("ChattingMainUI")) {
                putExtra("Main_User", wxid)
            }

            // Mark this launch so HalfChatLifecycleHook applies half-screen bounds & finishAndRemoveTask()
            putExtra(Constants.EXTRA_FROM_HALF_HOOK, true)
            putExtra(Constants.EXTRA_WXID, wxid)
            putExtra(Constants.EXTRA_ANIM_STYLE, animStyle)
        }
    }

    /**
     * Parses template extras JSON. Supports both:
     * 1. Typed entries from Sniffer: { "key": { "type": "Boolean", "value": true } }
     * 2. Plain JSON key-value pairs: { "key": true, "mode": 1, "title": "hi" }
     */
    private fun applyExtrasFromJson(intent: Intent, rawJson: String) {
        if (rawJson.isBlank()) return
        try {
            val root = JSONObject(rawJson)
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key.startsWith("_")) continue
                val value = root.opt(key) ?: continue
                if (value == JSONObject.NULL) continue

                if (value is JSONObject && value.has("type") && value.has("value")) {
                    val type = value.optString("type", "")
                    val inner = value.opt("value") ?: continue
                    if (inner == JSONObject.NULL) continue
                    when (type) {
                        "Boolean" -> intent.putExtra(key, value.optBoolean("value"))
                        "Int" -> intent.putExtra(key, value.optInt("value"))
                        "Long" -> intent.putExtra(key, value.optLong("value"))
                        "Float" -> intent.putExtra(key, value.optDouble("value").toFloat())
                        "Double" -> intent.putExtra(key, value.optDouble("value"))
                        "Short" -> intent.putExtra(key, value.optInt("value").toShort())
                        "Byte" -> intent.putExtra(key, value.optInt("value").toByte())
                        "String" -> intent.putExtra(key, value.optString("value"))
                        "StringArray" -> {
                            val arr = value.optJSONArray("value") ?: JSONArray()
                            val list = Array(arr.length()) { idx -> arr.optString(idx) }
                            intent.putExtra(key, list)
                        }
                        "IntArray" -> {
                            val arr = value.optJSONArray("value") ?: JSONArray()
                            val list = IntArray(arr.length()) { idx -> arr.optInt(idx) }
                            intent.putExtra(key, list)
                        }
                        else -> intent.putExtra(key, inner.toString())
                    }
                } else {
                    when (value) {
                        is Boolean -> intent.putExtra(key, value)
                        is Int -> intent.putExtra(key, value)
                        is Long -> intent.putExtra(key, value)
                        is Double -> intent.putExtra(key, value)
                        is String -> intent.putExtra(key, value)
                    }
                }
            }
        } catch (t: Throwable) {
            XLog.e("Failed to parse extrasJson: $rawJson", t)
        }
    }

    private fun cancelSourceNotification(context: Context, tag: String?, notifId: Int) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (!tag.isNullOrEmpty()) {
                nm.cancel(tag, notifId)
            } else {
                nm.cancel(notifId)
            }
            XLog.i("Auto-cleared WeChat notification id=$notifId tag=$tag")
        } catch (t: Throwable) {
            XLog.e("Failed to cancel source notification id=$notifId", t)
        }
    }

    private fun looksLikeDialogClass(className: String): Boolean {
        val lower = className.lowercase()
        return lower.contains("dialog") && !lower.contains("activity") && !lower.endsWith("ui")
    }
}
