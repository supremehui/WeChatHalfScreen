package com.custom.wechathalfscreen.xposed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.custom.wechathalfscreen.common.Constants
import com.custom.wechathalfscreen.common.ModuleConfig
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Dynamically registered inside WeChat processes:
 * - Main process handles both OPEN_HALF_CHAT and SYNC_CONFIG.
 * - Sub-processes (:tools, :toolsmp, :appbrand*) handle SYNC_CONFIG so Sniffer Mode toggles take effect immediately.
 */
class HalfChatLaunchReceiver(private val isMainProcess: Boolean) : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        try {
            if (context == null || intent == null) return
            when (intent.action) {
                Constants.ACTION_SYNC_CONFIG -> {
                    val raw = intent.getStringExtra(Constants.EXTRA_CONFIG_JSON) ?: return
                    val cfg = ModuleConfig.fromJsonString(raw) ?: return
                    XPrefsReader.updateLiveConfig(cfg)
                }

                Constants.ACTION_OPEN_HALF_CHAT -> {
                    if (!isMainProcess) return
                    val wxid = intent.getStringExtra(Constants.EXTRA_WXID)?.trim().orEmpty()
                    val animStyle = intent.getStringExtra(Constants.EXTRA_ANIM_STYLE)
                        ?: Constants.ANIM_STYLE_BOTTOM_SHEET
                    val notifId = intent.getIntExtra(Constants.EXTRA_NOTIF_ID, -1)
                    val notifTag = intent.getStringExtra(Constants.EXTRA_NOTIF_TAG)
                    XLog.i("Received OPEN_HALF_CHAT broadcast for wxid=$wxid animStyle=$animStyle notifId=$notifId")
                    if (wxid.isEmpty()) {
                        XLog.e("Ignored OPEN_HALF_CHAT broadcast: missing wxid extra")
                        return
                    }
                    Handler(Looper.getMainLooper()).post {
                        HalfChatLauncher.launchHalfChat(
                            context = context.applicationContext ?: context,
                            wxid = wxid,
                            animStyle = animStyle,
                            notifId = notifId,
                            notifTag = notifTag
                        )
                    }
                }
            }
        } catch (t: Throwable) {
            XLog.e("Error in HalfChatLaunchReceiver.onReceive", t)
        }
    }

    companion object {
        private val registered = AtomicBoolean(false)

        fun registerOnce(context: Context, isMainProcess: Boolean, processName: String) {
            if (!registered.compareAndSet(false, true)) return
            try {
                val appCtx = context.applicationContext ?: context
                val filter = IntentFilter().apply {
                    addAction(Constants.ACTION_SYNC_CONFIG)
                    if (isMainProcess) {
                        addAction(Constants.ACTION_OPEN_HALF_CHAT)
                    }
                }
                val receiver = HalfChatLaunchReceiver(isMainProcess)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    appCtx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    appCtx.registerReceiver(receiver, filter)
                }
                XLog.i("HalfChatLaunchReceiver registered in process=$processName (main=$isMainProcess)")
            } catch (t: Throwable) {
                registered.set(false)
                XLog.e("Failed to register HalfChatLaunchReceiver in $processName", t)
            }
        }
    }
}
