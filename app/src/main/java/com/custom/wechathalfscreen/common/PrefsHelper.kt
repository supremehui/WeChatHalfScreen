package com.custom.wechathalfscreen.common

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences

/**
 * SharedPreferences helper used inside the module app process.
 * Uses MODE_WORLD_READABLE when LSPosed New XSharedPreferences API is active,
 * falling back cleanly to MODE_PRIVATE otherwise.
 */
object PrefsHelper {

    @Suppress("DEPRECATION")
    @SuppressLint("WorldReadableFiles")
    fun getPrefs(context: Context): SharedPreferences {
        return try {
            context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_WORLD_READABLE)
        } catch (_: SecurityException) {
            context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        }
    }

    fun isWorldReadableAvailable(context: Context): Boolean {
        return try {
            @Suppress("DEPRECATION")
            @SuppressLint("WorldReadableFiles")
            context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_WORLD_READABLE)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun loadConfig(context: Context): ModuleConfig {
        val prefs = getPrefs(context)
        return ModuleConfig(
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
    }

    fun saveConfig(context: Context, config: ModuleConfig) {
        getPrefs(context).edit()
            .putBoolean(Constants.KEY_MODULE_ENABLED, config.moduleEnabled)
            .putBoolean(Constants.KEY_SNIFFER_ENABLED, config.snifferEnabled)
            .putInt(Constants.KEY_NOTIF_HIJACK_MODE, config.notifHijackMode)
            .putInt(Constants.KEY_SPLIT_RATIO_PERCENT, config.splitRatioPercent.coerceIn(30, 80))
            .putInt(Constants.KEY_HALF_HEIGHT_PERCENT, config.halfHeightPercent.coerceIn(60, 85))
            .putInt(Constants.KEY_DIM_ALPHA_PERCENT, config.dimAlphaPercent.coerceIn(0, 75))
            .putString(Constants.KEY_TARGET_ACTIVITY, config.targetActivityClass.trim())
            .putString(Constants.KEY_WXID_KEY, config.wxidKey.trim().ifEmpty { Constants.DEFAULT_WXID_KEY })
            .putString(Constants.KEY_EXTRAS_JSON, config.extrasJson.trim().ifEmpty { "{}" })
            .apply()

        // Also push live config via broadcast to all running WeChat processes as an immediate sync
        try {
            val syncIntent = Intent(Constants.ACTION_SYNC_CONFIG).apply {
                setPackage(Constants.WECHAT_PACKAGE)
                putExtra(Constants.EXTRA_CONFIG_JSON, config.toJsonString())
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            }
            context.sendBroadcast(syncIntent)
        } catch (_: Throwable) {
        }
    }

    fun loadDiscoveredWxids(context: Context): List<FavoriteContact> {
        val raw = getPrefs(context).getString(Constants.KEY_DISCOVERED_WXIDS_JSON, "[]") ?: "[]"
        return FavoriteContact.listFromJson(raw)
    }

    fun recordDiscoveredWxid(context: Context, wxid: String, nickname: String) {
        val cleanWxid = wxid.trim()
        if (cleanWxid.isEmpty()) return
        val cleanName = nickname.trim().ifEmpty { cleanWxid }
        val current = loadDiscoveredWxids(context).toMutableList()
        val existingIdx = current.indexOfFirst { it.wxid == cleanWxid }
        if (existingIdx >= 0) {
            val existing = current.removeAt(existingIdx)
            val bestName = if (cleanName != cleanWxid) cleanName else existing.name
            current.add(0, FavoriteContact(bestName, cleanWxid))
        } else {
            current.add(0, FavoriteContact(cleanName, cleanWxid))
        }
        val trimmed = if (current.size > 30) current.subList(0, 30) else current
        getPrefs(context).edit()
            .putString(Constants.KEY_DISCOVERED_WXIDS_JSON, FavoriteContact.listToJson(trimmed))
            .apply()
    }

    fun loadContacts(context: Context): List<FavoriteContact> {
        val raw = getPrefs(context).getString(Constants.KEY_CONTACTS_JSON, "[]") ?: "[]"
        return FavoriteContact.listFromJson(raw)
    }

    fun saveContacts(context: Context, contacts: List<FavoriteContact>) {
        getPrefs(context).edit()
            .putString(Constants.KEY_CONTACTS_JSON, FavoriteContact.listToJson(contacts))
            .apply()
    }

    fun loadSniffLogs(context: Context): List<SniffRecord> {
        val raw = getPrefs(context).getString(Constants.KEY_SNIFF_LOGS_JSON, "[]") ?: "[]"
        return SniffRecord.listFromJson(raw)
    }

    fun appendSniffLog(context: Context, record: SniffRecord): List<SniffRecord> {
        val current = loadSniffLogs(context).toMutableList()
        current.add(0, record)
        val trimmed = if (current.size > Constants.MAX_SNIFF_LOGS) {
            current.subList(0, Constants.MAX_SNIFF_LOGS)
        } else {
            current
        }
        getPrefs(context).edit()
            .putString(Constants.KEY_SNIFF_LOGS_JSON, SniffRecord.listToJson(trimmed))
            .apply()
        return trimmed
    }

    fun clearSniffLogs(context: Context) {
        getPrefs(context).edit()
            .putString(Constants.KEY_SNIFF_LOGS_JSON, "[]")
            .apply()
    }
}
