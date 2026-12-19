package com.custom.wechathalfscreen.xposed

import android.app.Activity
import android.app.Dialog
import android.app.Instrumentation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.custom.wechathalfscreen.common.Constants
import com.custom.wechathalfscreen.common.SniffRecord
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/**
 * Multi-process Sniffer Mode:
 * Captures Intent parameters & Dialog popups across ALL WeChat processes
 * (including com.tencent.mm, :tools, :toolsmp, :appbrand*) via:
 * - Activity.onCreate(Bundle) & Activity.onNewIntent(Intent) (catches ALL opened activities regardless of caller)
 * - Activity.startActivityForResult(Intent, int, Bundle)
 * - Instrumentation.execStartActivity(...)
 * - Dialog.show()
 *
 * Also auto-discovers contact wxids whenever a chat Intent is opened.
 */
object SnifferHook {

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var currentProcessName: String = Constants.WECHAT_PACKAGE

    private val lastSignature = StringBuilder()
    private val lastCaptureTime = AtomicLong(0L)

    private val WXID_KEY_CANDIDATES = setOf(
        "chat_user", "talker", "username", "user_name",
        "contact_user", "main_user", "chat_talker", "to_user"
    )

    private val NICKNAME_KEY_CANDIDATES = setOf(
        "chat_user_nick", "contact_nick", "k_tmpl_title", "title", "nickname", "nick_name"
    )

    private val HALF_KEY_KEYWORDS = listOf(
        "half", "dialog", "float", "popup", "sheet", "mini",
        "translucent", "chatting_mode", "is_half", "halfscreen", "half_screen",
        "quick_reply", "quickreply", "in_half"
    )

    fun setAppContext(context: Context, processName: String) {
        appContext = context.applicationContext ?: context
        currentProcessName = processName
    }

    fun install(processName: String) {
        currentProcessName = processName
        hookActivityOnCreate()
        hookActivityOnNewIntent()
        hookActivityStartActivityForResult()
        hookInstrumentationExecStartActivity()
        hookDialogShow()
        XLog.i("SnifferHook installed in process=$processName")
    }

    private fun hookActivityOnCreate() {
        try {
            XposedHelpers.findAndHookMethod(
                Activity::class.java,
                "onCreate",
                Bundle::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        try {
                            val activity = param.thisObject as? Activity ?: return
                            val intent = activity.intent ?: return
                            val config = XPrefsReader.reloadAndRead()
                            if (!config.moduleEnabled) return

                            // Always auto-discover wxid when user opens any chat activity
                            maybeBroadcastDiscoveredWxid(activity, intent)

                            if (!config.snifferEnabled) return
                            captureIntent(
                                source = "Activity.onCreate[${shortProc()}]",
                                intent = intent,
                                context = activity,
                                overrideClassName = activity.javaClass.name
                            )
                        } catch (t: Throwable) {
                            XLog.e("Error in Activity.onCreate sniff hook", t)
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            XLog.e("Failed to hook Activity.onCreate for sniffing", t)
        }
    }

    private fun hookActivityOnNewIntent() {
        try {
            XposedHelpers.findAndHookMethod(
                Activity::class.java,
                "onNewIntent",
                Intent::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        try {
                            val activity = param.thisObject as? Activity ?: return
                            val intent = param.args.getOrNull(0) as? Intent ?: return
                            val config = XPrefsReader.reloadAndRead()
                            if (!config.moduleEnabled) return

                            maybeBroadcastDiscoveredWxid(activity, intent)

                            if (!config.snifferEnabled) return
                            captureIntent(
                                source = "Activity.onNewIntent[${shortProc()}]",
                                intent = intent,
                                context = activity,
                                overrideClassName = activity.javaClass.name
                            )
                        } catch (t: Throwable) {
                            XLog.e("Error in Activity.onNewIntent sniff hook", t)
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            XLog.e("Failed to hook Activity.onNewIntent for sniffing", t)
        }
    }

    private fun hookActivityStartActivityForResult() {
        try {
            XposedHelpers.findAndHookMethod(
                Activity::class.java,
                "startActivityForResult",
                Intent::class.java,
                Int::class.javaPrimitiveType,
                Bundle::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        try {
                            val config = XPrefsReader.reloadAndRead()
                            if (!config.moduleEnabled || !config.snifferEnabled) return
                            val intent = param.args.getOrNull(0) as? Intent ?: return
                            val activity = param.thisObject as? Activity
                            captureIntent("startActivityForResult[${shortProc()}]", intent, activity ?: appContext)
                        } catch (t: Throwable) {
                            XLog.e("Error in startActivityForResult sniff hook", t)
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            XLog.e("Failed to hook Activity.startActivityForResult", t)
        }
    }

    private fun hookInstrumentationExecStartActivity() {
        try {
            XposedBridge.hookAllMethods(
                Instrumentation::class.java,
                "execStartActivity",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        try {
                            val config = XPrefsReader.reloadAndRead()
                            if (!config.moduleEnabled || !config.snifferEnabled) return
                            val intent = param.args.firstOrNull { it is Intent } as? Intent ?: return
                            val ctx = param.args.firstOrNull { it is Context } as? Context ?: appContext
                            captureIntent("execStartActivity[${shortProc()}]", intent, ctx)
                        } catch (t: Throwable) {
                            XLog.e("Error in Instrumentation.execStartActivity sniff hook", t)
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            XLog.e("Failed to hook Instrumentation.execStartActivity", t)
        }
    }

    private fun hookDialogShow() {
        try {
            XposedHelpers.findAndHookMethod(
                Dialog::class.java,
                "show",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        try {
                            val config = XPrefsReader.reloadAndRead()
                            if (!config.moduleEnabled || !config.snifferEnabled) return
                            val dialog = param.thisObject as? Dialog ?: return
                            captureDialog(dialog)
                        } catch (t: Throwable) {
                            XLog.e("Error in Dialog.show sniff hook", t)
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            XLog.e("Failed to hook Dialog.show", t)
        }
    }

    private fun captureIntent(
        source: String,
        intent: Intent,
        context: Context?,
        overrideClassName: String = ""
    ) {
        // Ignore our own synthetic half-screen launches so Sniffer logs stay clean
        if (runCatching { intent.getBooleanExtra(Constants.EXTRA_FROM_HALF_HOOK, false) }.getOrDefault(false)) {
            return
        }

        val componentClass = overrideClassName.ifEmpty { intent.component?.className ?: "" }
        val action = intent.action ?: ""
        if (componentClass.isEmpty() && action.isEmpty()) return

        if (componentClass.isNotEmpty() && !componentClass.startsWith("com.tencent.")) return

        val extrasObj = JSONObject()
        var detectedWxidKey = ""
        var detectedWxidVal = ""
        var detectedHalfKey = ""

        val bundle = try {
            intent.extras
        } catch (_: Throwable) {
            null
        }

        if (bundle != null) {
            for (key in bundle.keySet()) {
                val value = try {
                    @Suppress("DEPRECATION")
                    bundle.get(key)
                } catch (_: Throwable) {
                    null
                }
                val entry = serializeExtraValue(value)
                extrasObj.put(key, entry)

                val lowerKey = key.lowercase()
                val strVal = value?.toString() ?: ""

                if (detectedWxidKey.isEmpty()) {
                    if (WXID_KEY_CANDIDATES.contains(lowerKey) ||
                        (value is String && isLikelyWxid(strVal))
                    ) {
                        detectedWxidKey = key
                        detectedWxidVal = strVal
                    }
                }

                if (detectedHalfKey.isEmpty()) {
                    if (HALF_KEY_KEYWORDS.any { lowerKey.contains(it) }) {
                        detectedHalfKey = "$key=$strVal"
                    }
                }
            }
        }

        val extrasJson = extrasObj.toString()
        val signature = "$componentClass|$action|${intent.flags}|$extrasJson"
        if (isDuplicate(signature)) return

        val record = SniffRecord(
            id = System.currentTimeMillis(),
            timestamp = System.currentTimeMillis(),
            source = source,
            componentClass = componentClass,
            flags = intent.flags,
            action = action,
            detectedWxidKey = detectedWxidKey,
            detectedWxidValue = detectedWxidVal,
            detectedHalfKey = detectedHalfKey,
            extrasJson = extrasJson
        )

        XLog.i(
            "SNIFF [$source] class=$componentClass flags=0x${Integer.toHexString(intent.flags)} " +
                "wxidKey=$detectedWxidKey($detectedWxidVal) halfKey=$detectedHalfKey extras=$extrasJson"
        )

        sendToModuleUi(context ?: appContext, record)
    }

    private fun captureDialog(dialog: Dialog) {
        val dialogClass = dialog.javaClass.name
        if (!dialogClass.startsWith("com.tencent.")) return

        val ownerClass = dialog.ownerActivity?.javaClass?.name ?: ""
        val window = dialog.window
        val lp = window?.attributes

        val info = JSONObject().apply {
            put("_dialog_class", typedObj("String", dialogClass))
            put("_owner_activity", typedObj("String", ownerClass))
            if (lp != null) {
                put("_window_width", typedObj("Int", lp.width))
                put("_window_height", typedObj("Int", lp.height))
                put("_window_gravity", typedObj("Int", lp.gravity))
                put("_window_dim", typedObj("Float", lp.dimAmount))
            }
        }

        val signature = "Dialog|$dialogClass|$ownerClass"
        if (isDuplicate(signature)) return

        val record = SniffRecord(
            id = System.currentTimeMillis(),
            timestamp = System.currentTimeMillis(),
            source = "Dialog.show[${shortProc()}]",
            componentClass = dialogClass,
            flags = 0,
            action = "",
            detectedWxidKey = "",
            detectedWxidValue = "",
            detectedHalfKey = "Dialog(owner=$ownerClass)",
            extrasJson = info.toString()
        )

        XLog.i("SNIFF [Dialog.show] class=$dialogClass owner=$ownerClass info=$info")
        sendToModuleUi(dialog.context ?: appContext, record)
    }

    private fun maybeBroadcastDiscoveredWxid(context: Context, intent: Intent) {
        try {
            val bundle = intent.extras ?: return
            var foundWxid = ""
            var foundNick = ""
            for (key in bundle.keySet()) {
                @Suppress("DEPRECATION")
                val v = bundle.get(key) as? String ?: continue
                val lower = key.lowercase()
                if (foundWxid.isEmpty() && (WXID_KEY_CANDIDATES.contains(lower) || isLikelyWxid(v))) {
                    if (isLikelyWxid(v)) foundWxid = v.trim()
                }
                if (foundNick.isEmpty() && NICKNAME_KEY_CANDIDATES.contains(lower) && v.isNotBlank()) {
                    foundNick = v.trim()
                }
            }
            if (foundWxid.isNotEmpty()) {
                sendDiscoveredWxid(context, foundWxid, foundNick)
            }
        } catch (_: Throwable) {
        }
    }

    fun sendDiscoveredWxid(context: Context?, wxid: String, nickname: String) {
        val ctx = context ?: appContext ?: return
        if (wxid.isBlank()) return
        try {
            val intent = Intent(Constants.ACTION_WXID_DISCOVERED).apply {
                component = ComponentName(
                    Constants.MODULE_PACKAGE,
                    "${Constants.MODULE_PACKAGE}.receiver.SniffLogReceiver"
                )
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND)
                putExtra(Constants.EXTRA_WXID, wxid.trim())
                putExtra(Constants.EXTRA_NICKNAME, nickname.trim())
            }
            ctx.sendBroadcast(intent)
        } catch (_: Throwable) {
        }
    }

    private fun isLikelyWxid(value: String): Boolean {
        val s = value.trim()
        if (s.isEmpty() || s.length > 128) return false
        return s.startsWith("wxid_") ||
            s.endsWith("@chatroom") ||
            s.endsWith("@openim") ||
            s.startsWith("gh_") ||
            s == "filehelper"
    }

    private fun shortProc(): String {
        val idx = currentProcessName.indexOf(':')
        return if (idx >= 0) currentProcessName.substring(idx) else "main"
    }

    private fun serializeExtraValue(value: Any?): JSONObject {
        return when (value) {
            null -> typedObj("null", JSONObject.NULL)
            is Boolean -> typedObj("Boolean", value)
            is Int -> typedObj("Int", value)
            is Long -> typedObj("Long", value)
            is Float -> typedObj("Float", value.toDouble())
            is Double -> typedObj("Double", value)
            is Short -> typedObj("Short", value.toInt())
            is Byte -> typedObj("Byte", value.toInt())
            is String -> typedObj("String", value)
            is Array<*> -> {
                val arr = JSONArray()
                value.forEach { arr.put(it?.toString() ?: "") }
                typedObj("StringArray", arr)
            }
            is IntArray -> {
                val arr = JSONArray()
                value.forEach { arr.put(it) }
                typedObj("IntArray", arr)
            }
            else -> typedObj(value.javaClass.simpleName, value.toString())
        }
    }

    private fun typedObj(type: String, value: Any): JSONObject = JSONObject().apply {
        put("type", type)
        put("value", value)
    }

    @Synchronized
    private fun isDuplicate(signature: String): Boolean {
        val now = System.currentTimeMillis()
        val prevTime = lastCaptureTime.get()
        if (now - prevTime < 400L && lastSignature.toString() == signature) {
            return true
        }
        lastSignature.setLength(0)
        lastSignature.append(signature)
        lastCaptureTime.set(now)
        return false
    }

    private fun sendToModuleUi(context: Context?, record: SniffRecord) {
        val ctx = context ?: return
        try {
            val broadcast = Intent(Constants.ACTION_SNIFF_CAPTURED).apply {
                component = ComponentName(
                    Constants.MODULE_PACKAGE,
                    "${Constants.MODULE_PACKAGE}.receiver.SniffLogReceiver"
                )
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND)
                putExtra(Constants.EXTRA_SNIFF_JSON, record.toJsonString())
            }
            ctx.sendBroadcast(broadcast)
        } catch (t: Throwable) {
            XLog.e("Failed to broadcast sniffed record to module UI", t)
        }
    }
}
