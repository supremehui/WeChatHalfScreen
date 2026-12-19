package com.custom.wechathalfscreen.common

import org.json.JSONArray
import org.json.JSONObject

data class ModuleConfig(
    val moduleEnabled: Boolean = true,
    val snifferEnabled: Boolean = false,
    val notifHijackMode: Int = Constants.NOTIF_MODE_ACTION_BUTTON,
    val splitRatioPercent: Int = Constants.DEFAULT_SPLIT_RATIO_PERCENT,
    val halfHeightPercent: Int = Constants.DEFAULT_HALF_HEIGHT_PERCENT,
    val dimAlphaPercent: Int = Constants.DEFAULT_DIM_ALPHA_PERCENT,
    val targetActivityClass: String = "",
    val wxidKey: String = Constants.DEFAULT_WXID_KEY,
    val extrasJson: String = "{}"
) {
    fun toJsonString(): String = JSONObject().apply {
        put("moduleEnabled", moduleEnabled)
        put("snifferEnabled", snifferEnabled)
        put("notifHijackMode", notifHijackMode)
        put("splitRatioPercent", splitRatioPercent)
        put("halfHeightPercent", halfHeightPercent)
        put("dimAlphaPercent", dimAlphaPercent)
        put("targetActivityClass", targetActivityClass)
        put("wxidKey", wxidKey)
        put("extrasJson", extrasJson)
    }.toString()

    companion object {
        fun fromJsonString(raw: String): ModuleConfig? = runCatching {
            val obj = JSONObject(raw)
            ModuleConfig(
                moduleEnabled = obj.optBoolean("moduleEnabled", true),
                snifferEnabled = obj.optBoolean("snifferEnabled", false),
                notifHijackMode = obj.optInt("notifHijackMode", Constants.NOTIF_MODE_ACTION_BUTTON),
                splitRatioPercent = obj.optInt("splitRatioPercent", Constants.DEFAULT_SPLIT_RATIO_PERCENT).coerceIn(30, 80),
                halfHeightPercent = obj.optInt("halfHeightPercent", Constants.DEFAULT_HALF_HEIGHT_PERCENT).coerceIn(60, 85),
                dimAlphaPercent = obj.optInt("dimAlphaPercent", Constants.DEFAULT_DIM_ALPHA_PERCENT).coerceIn(0, 75),
                targetActivityClass = obj.optString("targetActivityClass", ""),
                wxidKey = obj.optString("wxidKey", Constants.DEFAULT_WXID_KEY),
                extrasJson = obj.optString("extrasJson", "{}")
            )
        }.getOrNull()
    }
}

data class FavoriteContact(
    val name: String,
    val wxid: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("wxid", wxid)
    }

    companion object {
        fun fromJson(obj: JSONObject): FavoriteContact = FavoriteContact(
            name = obj.optString("name", ""),
            wxid = obj.optString("wxid", "")
        )

        fun listFromJson(raw: String): List<FavoriteContact> {
            val result = mutableListOf<FavoriteContact>()
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val contact = fromJson(item)
                    if (contact.wxid.isNotBlank()) result.add(contact)
                }
            }
            return result
        }

        fun listToJson(list: List<FavoriteContact>): String {
            val arr = JSONArray()
            list.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }
    }
}

data class SniffRecord(
    val id: Long = System.currentTimeMillis(),
    val timestamp: Long = System.currentTimeMillis(),
    val source: String = "",
    val componentClass: String = "",
    val flags: Int = 0,
    val action: String = "",
    val detectedWxidKey: String = "",
    val detectedWxidValue: String = "",
    val detectedHalfKey: String = "",
    val extrasJson: String = "{}"
) {
    fun toJsonString(): String = toJson().toString()

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("timestamp", timestamp)
        put("source", source)
        put("componentClass", componentClass)
        put("flags", flags)
        put("action", action)
        put("detectedWxidKey", detectedWxidKey)
        put("detectedWxidValue", detectedWxidValue)
        put("detectedHalfKey", detectedHalfKey)
        put("extrasJson", extrasJson)
    }

    companion object {
        fun fromJsonString(raw: String): SniffRecord? = runCatching {
            fromJson(JSONObject(raw))
        }.getOrNull()

        fun fromJson(obj: JSONObject): SniffRecord = SniffRecord(
            id = obj.optLong("id", System.currentTimeMillis()),
            timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
            source = obj.optString("source", ""),
            componentClass = obj.optString("componentClass", ""),
            flags = obj.optInt("flags", 0),
            action = obj.optString("action", ""),
            detectedWxidKey = obj.optString("detectedWxidKey", ""),
            detectedWxidValue = obj.optString("detectedWxidValue", ""),
            detectedHalfKey = obj.optString("detectedHalfKey", ""),
            extrasJson = obj.optString("extrasJson", "{}")
        )

        fun listFromJson(raw: String): List<SniffRecord> {
            val result = mutableListOf<SniffRecord>()
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    result.add(fromJson(item))
                }
            }
            return result
        }

        fun listToJson(list: List<SniffRecord>): String {
            val arr = JSONArray()
            list.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }
    }
}
