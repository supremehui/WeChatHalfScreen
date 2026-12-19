package com.custom.wechathalfscreen.xposed

import com.custom.wechathalfscreen.common.Constants
import com.custom.wechathalfscreen.common.ModuleConfig
import de.robv.android.xposed.XSharedPreferences
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reads module configuration inside hooked WeChat processes.
 * Combines LSPosed XSharedPreferences with live broadcast-synced in-memory config
 * so changes (like toggling Sniffer Mode) take effect immediately across all WeChat processes.
 */
object XPrefsReader {
    private val prefs: XSharedPreferences by lazy {
        XSharedPreferences(Constants.MODULE_PACKAGE, Constants.PREFS_NAME).apply {
            makeWorldReadable()
        }
    }

    @Volatile
    private var liveSyncedConfig: ModuleConfig? = null

    @Volatile
    private var liveSyncedAtMs: Long = 0L

    private val loggedStatus = AtomicBoolean(false)

    fun updateLiveConfig(config: ModuleConfig) {
        liveSyncedConfig = config
        liveSyncedAtMs = System.currentTimeMillis()
        XLog.i("Live config synced: enabled=${config.moduleEnabled}, sniffer=${config.snifferEnabled}, notifMode=${config.notifHijackMode}")
    }

    fun reloadAndRead(): ModuleConfig {
        return try {
            prefs.reload()
            val file = prefs.file
            val readable = file != null && file.canRead()
            if (loggedStatus.compareAndSet(false, true)) {
                XLog.i("XSharedPreferences status: file=${file?.absolutePath}, canRead=$readable")
            }

            if (readable) {
                val fileModified = file.lastModified()
                val synced = liveSyncedConfig
                if (synced != null && liveSyncedAtMs >= fileModified) {
                    return synced
                }
                ModuleConfig(
                    moduleEnabled = prefs.getBoolean(Constants.KEY_MODULE_ENABLED, true),
                    snifferEnabled = prefs.getBoolean(Constants.KEY_SNIFFER_ENABLED, false),
                    notifHijackMode = prefs.getInt(Constants.KEY_NOTIF_HIJACK_MODE, Constants.NOTIF_MODE_ACTION_BUTTON),
                    splitRatioPercent = prefs.getInt(Constants.KEY_SPLIT_RATIO_PERCENT, Constants.DEFAULT_SPLIT_RATIO_PERCENT).coerceIn(30, 80),
                    halfHeightPercent = prefs.getInt(Constants.KEY_HALF_HEIGHT_PERCENT, Constants.DEFAULT_HALF_HEIGHT_PERCENT).coerceIn(60, 85),
                    dimAlphaPercent = prefs.getInt(Constants.KEY_DIM_ALPHA_PERCENT, Constants.DEFAULT_DIM_ALPHA_PERCENT).coerceIn(0, 75),
                    targetActivityClass = prefs.getString(Constants.KEY_TARGET_ACTIVITY, "") ?: "",
                    wxidKey = prefs.getString(Constants.KEY_WXID_KEY, Constants.DEFAULT_WXID_KEY) ?: Constants.DEFAULT_WXID_KEY,
                    extrasJson = prefs.getString(Constants.KEY_EXTRAS_JSON, "{}") ?: "{}"
                )
            } else {
                liveSyncedConfig ?: ModuleConfig()
            }
        } catch (t: Throwable) {
            XLog.e("Failed to read XSharedPreferences", t)
            liveSyncedConfig ?: ModuleConfig()
        }
    }
}
