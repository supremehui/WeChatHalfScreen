package com.custom.wechathalfscreen.common

object Constants {
    const val MODULE_PACKAGE = "com.custom.wechathalfscreen"
    const val WECHAT_PACKAGE = "com.tencent.mm"
    const val SYSTEMUI_PACKAGE = "com.android.systemui"
    const val PREFS_NAME = "wechat_half_screen_prefs"
    const val LOG_PREFIX = "[WeChatHalfScreen]"

    // Broadcast actions
    const val ACTION_OPEN_HALF_CHAT = "com.custom.wechathalfscreen.OPEN_HALF_CHAT"
    const val ACTION_SNIFF_CAPTURED = "com.custom.wechathalfscreen.SNIFF_CAPTURED"
    const val ACTION_QUICK_HALF_CHAT = "com.custom.wechathalfscreen.ACTION_QUICK_HALF_CHAT"
    const val ACTION_SYNC_CONFIG = "com.custom.wechathalfscreen.SYNC_CONFIG"
    const val ACTION_WXID_DISCOVERED = "com.custom.wechathalfscreen.WXID_DISCOVERED"
    const val ACTION_NOTIF_TOUCH_POINT = "com.custom.wechathalfscreen.NOTIF_TOUCH_POINT"

    // Intent extras
    const val EXTRA_WXID = "wxid"
    const val EXTRA_NICKNAME = "nickname"
    const val EXTRA_CONFIG_JSON = "config_json"
    const val EXTRA_FROM_HALF_HOOK = "extra_from_half_hook"
    const val EXTRA_NOTIF_POST_TIME = "extra_notif_post_time"
    const val EXTRA_ANIM_STYLE = "extra_anim_style"
    const val EXTRA_NOTIF_ID = "extra_notif_id"
    const val EXTRA_NOTIF_TAG = "extra_notif_tag"
    const val EXTRA_ORIGINAL_PENDING_INTENT = "extra_original_pi"
    const val EXTRA_SPLIT_TAP_MODE = "extra_split_tap_mode"
    const val EXTRA_TAP_RATIO = "extra_tap_ratio"
    const val EXTRA_TAP_TIME = "extra_tap_time"
    const val EXTRA_SNIFF_JSON = "sniff_json"

    const val ANIM_STYLE_HEADS_UP = "heads_up"
    const val ANIM_STYLE_BOTTOM_SHEET = "bottom_sheet"

    // Notification hijack modes
    const val NOTIF_MODE_OFF = 0
    const val NOTIF_MODE_ACTION_BUTTON = 1
    const val NOTIF_MODE_REPLACE_CONTENT = 2
    const val NOTIF_MODE_SPLIT_TAP = 3

    // SharedPreferences keys
    const val KEY_MODULE_ENABLED = "module_enabled"
    const val KEY_SNIFFER_ENABLED = "sniffer_enabled"
    const val KEY_NOTIF_HIJACK_MODE = "notif_hijack_mode"
    const val KEY_SPLIT_RATIO_PERCENT = "split_ratio_percent"
    const val KEY_HALF_HEIGHT_PERCENT = "half_height_percent"
    const val KEY_DIM_ALPHA_PERCENT = "dim_alpha_percent"
    const val KEY_TARGET_ACTIVITY = "target_activity_class"
    const val KEY_WXID_KEY = "wxid_param_key"
    const val KEY_EXTRAS_JSON = "extras_template_json"
    const val KEY_CONTACTS_JSON = "favorite_contacts_json"
    const val KEY_DISCOVERED_WXIDS_JSON = "discovered_wxids_json"
    const val KEY_SNIFF_LOGS_JSON = "sniff_logs_json"

    // Defaults
    const val DEFAULT_WXID_KEY = "Chat_User"
    const val DEFAULT_HALF_HEIGHT_PERCENT = 72
    const val DEFAULT_DIM_ALPHA_PERCENT = 45
    const val DEFAULT_SPLIT_RATIO_PERCENT = 60
    const val MAX_SNIFF_LOGS = 50
}
