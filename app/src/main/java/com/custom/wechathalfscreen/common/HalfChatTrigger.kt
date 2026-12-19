package com.custom.wechathalfscreen.common

import android.content.Context
import android.content.Intent

object HalfChatTrigger {
    fun sendLaunchBroadcast(
        context: Context,
        wxid: String,
        animStyle: String = Constants.ANIM_STYLE_BOTTOM_SHEET,
        notifId: Int = -1,
        notifTag: String? = null
    ) {
        val intent = Intent(Constants.ACTION_OPEN_HALF_CHAT).apply {
            setPackage(Constants.WECHAT_PACKAGE)
            putExtra(Constants.EXTRA_WXID, wxid.trim())
            putExtra(Constants.EXTRA_ANIM_STYLE, animStyle)
            if (notifId != -1) {
                putExtra(Constants.EXTRA_NOTIF_ID, notifId)
            }
            if (!notifTag.isNullOrEmpty()) {
                putExtra(Constants.EXTRA_NOTIF_TAG, notifTag)
            }
        }
        context.sendBroadcast(intent)
    }
}
