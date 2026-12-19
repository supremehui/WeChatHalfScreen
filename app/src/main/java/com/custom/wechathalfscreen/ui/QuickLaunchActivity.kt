package com.custom.wechathalfscreen.ui

import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.app.PendingIntent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.custom.wechathalfscreen.common.Constants
import com.custom.wechathalfscreen.common.HalfChatTrigger
import com.custom.wechathalfscreen.common.PrefsHelper
import com.custom.wechathalfscreen.receiver.SniffLogReceiver

/**
 * Transparent trampoline Activity with all system transitions disabled (including Android 14+
 * overrideActivityTransition). Handles:
 * - Standard half-screen launch (with heads-up vs bottom-sheet animation detection)
 * - Split-tap notification routing:
 *   - If a recent tap inside the Notification Shade was recorded by SystemUiTouchHook:
 *     Left (< splitRatio) fires original WeChat PendingIntent natively,
 *     Right (>= splitRatio) opens Half-Screen chat with bottom_sheet animation.
 *   - If no recent Notification Shade tap was recorded (e.g. Samsung top Brief Pop-up pill):
 *     Opens Half-Screen chat with heads_up unfold animation.
 */
class QuickLaunchActivity : Activity() {

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        disableSystemTransitions()
        super.onCreate(savedInstanceState)

        val directWxid = intent?.getStringExtra(Constants.EXTRA_WXID)?.trim().orEmpty()
        if (directWxid.isNotEmpty()) {
            val notifTime = intent?.getLongExtra(Constants.EXTRA_NOTIF_POST_TIME, 0L) ?: 0L
            val notifId = intent?.getIntExtra(Constants.EXTRA_NOTIF_ID, -1) ?: -1
            val notifTag = intent?.getStringExtra(Constants.EXTRA_NOTIF_TAG)
            val isSplitTapMode = intent?.getBooleanExtra(Constants.EXTRA_SPLIT_TAP_MODE, false) == true
            val isFreshHeadsUp = notifTime > 0L && (System.currentTimeMillis() - notifTime) <= 8_000L

            if (isSplitTapMode) {
                val now = System.currentTimeMillis()
                if (now - SniffLogReceiver.lastTapTime <= 1_800L && SniffLogReceiver.lastTapRatio >= 0f) {
                    routeSplitTap(directWxid, isFreshHeadsUp, notifId, notifTag)
                } else {
                    // Brief 60ms wait in case SystemUI ACTION_DOWN/UP broadcast is still in flight
                    mainHandler.postDelayed({
                        if (!isFinishing) {
                            routeSplitTap(directWxid, isFreshHeadsUp, notifId, notifTag)
                        }
                    }, 60L)
                }
                return
            }

            val animStyle = if (isFreshHeadsUp) {
                Constants.ANIM_STYLE_HEADS_UP
            } else {
                Constants.ANIM_STYLE_BOTTOM_SHEET
            }
            launchHalfScreenAndFinish(directWxid, animStyle, notifId, notifTag)
            return
        }

        val contacts = PrefsHelper.loadContacts(this)
        if (contacts.isEmpty()) {
            Toast.makeText(this, "请先在 WeChatHalfScreen 中添加常用联系人", Toast.LENGTH_SHORT).show()
            finishQuietly()
            return
        }

        val labels = contacts.map { "${it.name} (${it.wxid})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("选择半屏聊天联系人")
            .setItems(labels) { _, which ->
                val selected = contacts[which]
                launchHalfScreenAndFinish(selected.wxid, Constants.ANIM_STYLE_BOTTOM_SHEET, -1, null)
            }
            .setOnCancelListener {
                finishQuietly()
            }
            .show()
    }

    private fun routeSplitTap(wxid: String, isFreshHeadsUp: Boolean, notifId: Int, notifTag: String?) {
        val config = PrefsHelper.loadConfig(this)
        val splitThreshold = config.splitRatioPercent / 100f
        val now = System.currentTimeMillis()
        val hasRecentShadeTap = (now - SniffLogReceiver.lastTapTime <= 2_000L) && SniffLogReceiver.lastTapRatio >= 0f

        if (hasRecentShadeTap) {
            if (SniffLogReceiver.lastTapRatio < splitThreshold) {
                // Left side tapped inside Notification Shade -> native WeChat open
                val origPi = getOriginalPendingIntent()
                if (origPi != null) {
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            @Suppress("DEPRECATION")
                            val opts = ActivityOptions.makeBasic()
                                .setPendingIntentBackgroundActivityStartMode(
                                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                                )
                                .toBundle()
                            origPi.send(this, 0, null, null, null, null, opts)
                        } else {
                            origPi.send()
                        }
                        finishQuietly()
                        return
                    } catch (_: Throwable) {
                    }
                }
            }
            // Right side tapped inside Notification Shade -> half-screen bottom sheet
            launchHalfScreenAndFinish(wxid, Constants.ANIM_STYLE_BOTTOM_SHEET, notifId, notifTag)
            return
        }

        // No Notification Shade touch recorded -> likely tapped top Brief Pop-up pill (or SystemUI scope unchecked)
        val animStyle = if (isFreshHeadsUp) Constants.ANIM_STYLE_HEADS_UP else Constants.ANIM_STYLE_BOTTOM_SHEET
        launchHalfScreenAndFinish(wxid, animStyle, notifId, notifTag)
    }

    private fun getOriginalPendingIntent(): PendingIntent? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent?.getParcelableExtra(Constants.EXTRA_ORIGINAL_PENDING_INTENT, PendingIntent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent?.getParcelableExtra(Constants.EXTRA_ORIGINAL_PENDING_INTENT)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun launchHalfScreenAndFinish(wxid: String, animStyle: String, notifId: Int, notifTag: String?) {
        HalfChatTrigger.sendLaunchBroadcast(this, wxid, animStyle, notifId, notifTag)
        mainHandler.postDelayed({
            finishQuietly()
        }, 150L)
    }

    private fun finishQuietly() {
        if (!isFinishing) {
            finish()
            disableSystemTransitions()
        }
    }

    private fun disableSystemTransitions() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            } else {
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        } catch (_: Throwable) {
        }
    }
}
