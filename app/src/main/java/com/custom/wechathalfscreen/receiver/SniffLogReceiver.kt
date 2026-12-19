package com.custom.wechathalfscreen.receiver

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.custom.wechathalfscreen.R
import com.custom.wechathalfscreen.common.Constants
import com.custom.wechathalfscreen.common.PrefsHelper
import com.custom.wechathalfscreen.common.SniffRecord
import com.custom.wechathalfscreen.ui.MainActivity
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Receives captured WeChat Intent/Dialog records from SnifferHook,
 * persists them to SharedPreferences, notifies active UI listeners,
 * and posts a status notification when permitted.
 */
class SniffLogReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        when (intent.action) {
            Constants.ACTION_SNIFF_CAPTURED -> {
                val raw = intent.getStringExtra(Constants.EXTRA_SNIFF_JSON) ?: return
                val record = SniffRecord.fromJsonString(raw) ?: return

                PrefsHelper.appendSniffLog(context, record)
                if (record.detectedWxidValue.isNotBlank()) {
                    PrefsHelper.recordDiscoveredWxid(context, record.detectedWxidValue, "")
                }
                listeners.forEach { listener ->
                    try {
                        listener(record)
                    } catch (_: Throwable) {
                    }
                }

                if (record.detectedWxidKey.isNotEmpty() || record.detectedHalfKey.isNotEmpty()) {
                    showSniffNotification(context, record)
                }
            }

            Constants.ACTION_WXID_DISCOVERED -> {
                val wxid = intent.getStringExtra(Constants.EXTRA_WXID)?.trim().orEmpty()
                val nickname = intent.getStringExtra(Constants.EXTRA_NICKNAME)?.trim().orEmpty()
                if (wxid.isNotEmpty()) {
                    PrefsHelper.recordDiscoveredWxid(context, wxid, nickname)
                }
            }

            Constants.ACTION_NOTIF_TOUCH_POINT -> {
                lastTapRatio = intent.getFloatExtra(Constants.EXTRA_TAP_RATIO, -1f)
                lastTapTime = intent.getLongExtra(Constants.EXTRA_TAP_TIME, System.currentTimeMillis())
            }
        }
    }

    private fun showSniffNotification(context: Context, record: SniffRecord) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return
            }
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "嗅探参数捕获",
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(channel)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("open_tab", 1)
        }
        val pi = PendingIntent.getActivity(
            context,
            1001,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val shortClass = record.componentClass.substringAfterLast('.')
        val summary = buildString {
            append(shortClass)
            if (record.detectedWxidKey.isNotEmpty()) append(" · ${record.detectedWxidKey}")
            if (record.detectedHalfKey.isNotEmpty()) append(" · ${record.detectedHalfKey}")
        }

        val notif = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_half_chat)
            .setContentTitle("已捕获微信跳转参数")
            .setContentText(summary)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()

        nm.notify(NOTIF_ID, notif)
    }

    companion object {
        private const val CHANNEL_ID = "wechathalfscreen_sniff"
        private const val NOTIF_ID = 2001

        @Volatile
        var lastTapRatio: Float = -1f

        @Volatile
        var lastTapTime: Long = 0L

        private val listeners = CopyOnWriteArraySet<(SniffRecord) -> Unit>()

        fun addListener(listener: (SniffRecord) -> Unit) {
            listeners.add(listener)
        }

        fun removeListener(listener: (SniffRecord) -> Unit) {
            listeners.remove(listener)
        }
    }
}
