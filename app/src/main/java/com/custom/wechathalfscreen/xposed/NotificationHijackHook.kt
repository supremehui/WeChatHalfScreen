package com.custom.wechathalfscreen.xposed

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import com.custom.wechathalfscreen.common.Constants
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.util.Collections
import java.util.WeakHashMap

/**
 * Hooks PendingIntent.getActivity and NotificationManager.notify across ALL WeChat processes
 * (including :push) so message notifications reliably resolve the sender's wxid without relying
 * on hidden PendingIntent.getIntent() APIs blocked on Android 12-15.
 */
object NotificationHijackHook {

    private const val ACTION_LABEL = "半屏回复"

    @Volatile
    private var appContext: Context? = null

    private val pendingIntentWxidCache: MutableMap<PendingIntent, String> =
        Collections.synchronizedMap(WeakHashMap())

    fun setAppContext(context: Context) {
        appContext = context.applicationContext ?: context
    }

    fun install() {
        hookPendingIntentGetActivity()
        hookNotificationManagerNotify()
        XLog.i("NotificationHijackHook installed")
    }

    private fun hookPendingIntentGetActivity() {
        try {
            XposedBridge.hookAllMethods(
                PendingIntent::class.java,
                "getActivity",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        try {
                            val pi = param.result as? PendingIntent ?: return
                            val intent = param.args.firstOrNull { it is Intent } as? Intent ?: return
                            val wxid = extractWxidFromIntent(intent, Constants.DEFAULT_WXID_KEY)
                            if (!wxid.isNullOrBlank()) {
                                pendingIntentWxidCache[pi] = wxid
                            }
                        } catch (_: Throwable) {
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            XLog.e("Failed to hook PendingIntent.getActivity", t)
        }
    }

    private fun hookNotificationManagerNotify() {
        try {
            XposedBridge.hookAllMethods(
                NotificationManager::class.java,
                "notify",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        try {
                            val config = XPrefsReader.reloadAndRead()
                            if (!config.moduleEnabled) return

                            val notification = param.args.firstOrNull { it is Notification } as? Notification ?: return
                            val tag = param.args.firstOrNull { it is String } as? String
                            val notifId = param.args.firstOrNull { it is Int } as? Int ?: 0

                            val wxid = extractWxid(notification, tag, config.wxidKey)
                            if (wxid.isNullOrBlank()) return

                            val ctx = appContext ?: return
                            val title = notification.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                            SnifferHook.sendDiscoveredWxid(ctx, wxid, title)

                            if (config.notifHijackMode == Constants.NOTIF_MODE_OFF) return

                            when (config.notifHijackMode) {
                                Constants.NOTIF_MODE_ACTION_BUTTON -> {
                                    val halfPi = buildHalfChatPendingIntent(
                                        context = ctx,
                                        wxid = wxid,
                                        notifId = notifId,
                                        notifTag = tag,
                                        originalContentIntent = null,
                                        splitTapMode = false
                                    )
                                    appendHalfReplyAction(notification, halfPi)
                                    XLog.i("Injected '半屏回复' action to notification id=$notifId wxid=$wxid")
                                }
                                Constants.NOTIF_MODE_REPLACE_CONTENT -> {
                                    val halfPi = buildHalfChatPendingIntent(
                                        context = ctx,
                                        wxid = wxid,
                                        notifId = notifId,
                                        notifTag = tag,
                                        originalContentIntent = null,
                                        splitTapMode = false
                                    )
                                    notification.contentIntent = halfPi
                                    XLog.i("Replaced contentIntent with half-screen launch for id=$notifId wxid=$wxid")
                                }
                                Constants.NOTIF_MODE_SPLIT_TAP -> {
                                    // Preserve 100% original notification appearance & content;
                                    // route click through QuickLaunchActivity with original PendingIntent attached
                                    val origPi = notification.contentIntent
                                    if (origPi != null && origPi.creatorPackage == Constants.MODULE_PACKAGE) return
                                    val splitPi = buildHalfChatPendingIntent(
                                        context = ctx,
                                        wxid = wxid,
                                        notifId = notifId,
                                        notifTag = tag,
                                        originalContentIntent = origPi,
                                        splitTapMode = true
                                    )
                                    notification.contentIntent = splitPi
                                    XLog.i("Enabled split-tap (left=native, right=half) for id=$notifId wxid=$wxid")
                                }
                            }
                        } catch (t: Throwable) {
                            XLog.e("Error in NotificationManager.notify hook", t)
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            XLog.e("Failed to hook NotificationManager.notify", t)
        }
    }

    private fun buildHalfChatPendingIntent(
        context: Context,
        wxid: String,
        notifId: Int,
        notifTag: String?,
        originalContentIntent: PendingIntent?,
        splitTapMode: Boolean
    ): PendingIntent {
        val intent = Intent(Constants.ACTION_QUICK_HALF_CHAT).apply {
            component = ComponentName(
                Constants.MODULE_PACKAGE,
                "${Constants.MODULE_PACKAGE}.ui.QuickLaunchActivity"
            )
            putExtra(Constants.EXTRA_WXID, wxid)
            putExtra(Constants.EXTRA_NOTIF_POST_TIME, System.currentTimeMillis())
            putExtra(Constants.EXTRA_NOTIF_ID, notifId)
            if (!notifTag.isNullOrEmpty()) {
                putExtra(Constants.EXTRA_NOTIF_TAG, notifTag)
            }
            if (splitTapMode) {
                putExtra(Constants.EXTRA_SPLIT_TAP_MODE, true)
                if (originalContentIntent != null) {
                    putExtra(Constants.EXTRA_ORIGINAL_PENDING_INTENT, originalContentIntent)
                }
            }
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
            )
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val requestCode = (wxid.hashCode() xor notifId) and 0x7FFFFFFF
        return PendingIntent.getActivity(context, requestCode, intent, flags)
    }

    private fun appendHalfReplyAction(notification: Notification, pendingIntent: PendingIntent) {
        val existing = notification.actions ?: emptyArray()
        if (existing.any { it.title?.toString() == ACTION_LABEL }) return

        val icon = Icon.createWithResource(Constants.WECHAT_PACKAGE, android.R.drawable.ic_menu_send)
        val action = Notification.Action.Builder(icon, ACTION_LABEL, pendingIntent).build()

        val updated = Array(existing.size + 1) { idx ->
            if (idx < existing.size) existing[idx] else action
        }
        notification.actions = updated
    }

    private fun extractWxid(notification: Notification, tag: String?, configuredWxidKey: String): String? {
        // 1. Primary: look up from our PendingIntent.getActivity hook cache (100% Android 12-16 safe)
        notification.contentIntent?.let { pi ->
            pendingIntentWxidCache[pi]?.let { cached ->
                if (cached.isNotBlank()) return cached
            }

            // 2. Fallback: hidden PendingIntent.getIntent() API
            val intent = try {
                XposedHelpers.callMethod(pi, "getIntent") as? Intent
            } catch (_: Throwable) {
                null
            }
            if (intent != null) {
                val fromIntent = extractWxidFromIntent(intent, configuredWxidKey)
                if (!fromIntent.isNullOrBlank()) return fromIntent
            }
        }

        // 3. Check Android 11+ shortcutId
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val shortcutId = notification.shortcutId
            if (!shortcutId.isNullOrBlank() && isLikelyWxid(shortcutId)) {
                return shortcutId
            }
        }

        // 4. Check notification tag
        if (!tag.isNullOrBlank() && isLikelyWxid(tag)) {
            return tag
        }

        return null
    }

    private fun extractWxidFromIntent(intent: Intent, configuredWxidKey: String): String? {
        val candidates = listOf(
            configuredWxidKey,
            "Main_User",
            "Chat_User",
            "talker",
            "username",
            "user_name",
            "Contact_User"
        )
        for (key in candidates) {
            if (key.isBlank()) continue
            val value = try {
                intent.getStringExtra(key)
            } catch (_: Throwable) {
                null
            }
            if (!value.isNullOrBlank() && isLikelyWxid(value)) {
                return value.trim()
            }
        }
        try {
            val extras = intent.extras
            if (extras != null) {
                for (k in extras.keySet()) {
                    @Suppress("DEPRECATION")
                    val v = extras.get(k) as? String ?: continue
                    if (isLikelyWxid(v)) return v.trim()
                }
            }
        } catch (_: Throwable) {
        }
        return null
    }

    private fun isLikelyWxid(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty() || trimmed.length > 128) return false
        return trimmed.startsWith("wxid_") ||
            trimmed.endsWith("@chatroom") ||
            trimmed.endsWith("@openim") ||
            trimmed.startsWith("gh_") ||
            trimmed == "filehelper"
    }
}
