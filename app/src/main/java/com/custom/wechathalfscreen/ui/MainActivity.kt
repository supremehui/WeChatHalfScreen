package com.custom.wechathalfscreen.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.custom.wechathalfscreen.common.Constants
import com.custom.wechathalfscreen.common.FavoriteContact
import com.custom.wechathalfscreen.common.HalfChatTrigger
import com.custom.wechathalfscreen.common.ModuleConfig
import com.custom.wechathalfscreen.common.ModuleStatus
import com.custom.wechathalfscreen.common.PrefsHelper
import com.custom.wechathalfscreen.common.SniffRecord
import com.custom.wechathalfscreen.receiver.SniffLogReceiver
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Clean native Material-styled management UI for WeChatHalfScreen.
 * Two-tab interface:
 *   Tab 0: 配置与测试 (Activation status, switches, notification hijack mode, template editor, contacts & quick test)
 *   Tab 1: 嗅探日志 (Live captured WeChat Intent/Dialog records with one-click "设为半屏模板")
 */
class MainActivity : Activity() {

    private val colorPrimary = Color.parseColor("#07C160")
    private val colorBg = Color.parseColor("#F5F7FA")
    private val colorCard = Color.WHITE
    private val colorTextPrimary = Color.parseColor("#1A202C")
    private val colorTextSecondary = Color.parseColor("#64748B")
    private val colorBorder = Color.parseColor("#E2E8F0")

    private var currentTab = 0
    private lateinit var config: ModuleConfig
    private var contacts: MutableList<FavoriteContact> = mutableListOf()
    private var sniffLogs: MutableList<SniffRecord> = mutableListOf()

    private lateinit var tabConfigBtn: Button
    private lateinit var tabLogsBtn: Button
    private lateinit var configScrollView: ScrollView
    private lateinit var logsScrollView: ScrollView
    private lateinit var logsContainer: LinearLayout
    private lateinit var contactsContainer: LinearLayout
    private var splitTouchStatusView: TextView? = null

    // Template inputs
    private lateinit var targetActivityInput: EditText
    private lateinit var wxidKeyInput: EditText
    private lateinit var extrasJsonInput: EditText
    private lateinit var testWxidInput: EditText

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val sniffListener: (SniffRecord) -> Unit = {
        runOnUiThread {
            reloadSniffLogs()
            renderSniffLogs()
            updateTabLabels()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        config = PrefsHelper.loadConfig(this)
        contacts = PrefsHelper.loadContacts(this).toMutableList()
        sniffLogs = PrefsHelper.loadSniffLogs(this).toMutableList()
        currentTab = (intent?.getIntExtra("open_tab", 0) ?: 0).coerceIn(0, 1)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
            }
        }

        setContentView(buildRootView())
        selectTab(currentTab)
        SniffLogReceiver.addListener(sniffListener)
    }

    override fun onResume() {
        super.onResume()
        refreshSplitTouchStatus()
    }

    private fun refreshSplitTouchStatus() {
        val view = splitTouchStatusView ?: return
        val ratio = SniffLogReceiver.lastTapRatio
        val ts = SniffLogReceiver.lastTapTime
        if (ts > 0L && ratio >= 0f) {
            val pct = (ratio * 100f).toInt()
            val side = if (pct < config.splitRatioPercent) "左侧 → 原生打开" else "右侧 → 半屏打开"
            view.text = "✓ 系统界面触摸正常 · 上次点击位置：$pct%（$side，${timeFormat.format(Date(ts))}）"
            view.setTextColor(colorPrimary)
        } else {
            view.text = "尚未检测到通知栏触摸信号（请下拉通知栏点一下任意通知测试，并确认 LSPosed 已勾选系统界面）"
            view.setTextColor(Color.parseColor("#B45309"))
        }
    }

    override fun onDestroy() {
        SniffLogReceiver.removeListener(sniffListener)
        super.onDestroy()
    }

    private fun buildRootView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colorBg)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Top Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colorCard)
            setPadding(dp(16), dp(20), dp(16), dp(12))
            elevation = dp(2).toFloat()
        }
        header.addView(TextView(this).apply {
            text = "WeChatHalfScreen"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(colorTextPrimary)
        })
        header.addView(TextView(this).apply {
            text = "微信原生半屏悬浮聊天提取模块"
            textSize = 12f
            setTextColor(colorTextSecondary)
        })

        // Segmented Tab Bar
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setBackgroundColor(colorCard)
        }
        tabConfigBtn = Button(this).apply {
            text = "配置与测试"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(8) }
            setOnClickListener { selectTab(0) }
        }
        tabLogsBtn = Button(this).apply {
            text = "嗅探日志 (${sniffLogs.size})"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
            setOnClickListener {
                reloadSniffLogs()
                renderSniffLogs()
                selectTab(1)
            }
        }
        tabBar.addView(tabConfigBtn)
        tabBar.addView(tabLogsBtn)

        root.addView(header)
        root.addView(tabBar)

        // Content Area
        configScrollView = buildConfigTab().apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        logsScrollView = buildLogsTab().apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        root.addView(configScrollView)
        root.addView(logsScrollView)
        return root
    }

    private fun buildConfigTab(): ScrollView {
        val scroll = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(24))
        }

        // 1. Activation Status Banner
        val isActive = ModuleStatus.isModuleActive()
        val isWorldReadable = PrefsHelper.isWorldReadableAvailable(this)
        val statusCard = createCard(if (isActive) Color.parseColor("#E7F9EE") else Color.parseColor("#FFF4E5"))
        statusCard.addView(TextView(this).apply {
            text = if (isActive) "✓ LSPosed 模块已激活" else "⚠ 模块未激活"
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (isActive) colorPrimary else Color.parseColor("#B45309"))
        })
        statusCard.addView(TextView(this).apply {
            text = if (isActive) {
                if (isWorldReadable) "XSharedPreferences 同步正常 · 作用域: 微信 (com.tencent.mm)"
                else "模块已激活，但 XSharedPreferences 未就绪，请重启模块与微信"
            } else {
                "请在 LSPosed 中启用本模块、勾选「微信」，并强行停止重启微信"
            }
            textSize = 12f
            setTextColor(colorTextSecondary)
            setPadding(0, dp(4), 0, 0)
        })
        container.addView(statusCard)

        // 2. Core Switches Card
        val switchCard = createCard()
        switchCard.addView(sectionTitle("核心开关"))
        switchCard.addView(buildSwitchRow(
            title = "启用模块",
            subtitle = "总开关，关闭后暂停所有 Hook 与跨 App 唤起",
            checked = config.moduleEnabled
        ) { enabled ->
            config = config.copy(moduleEnabled = enabled)
            PrefsHelper.saveConfig(this, config)
        })
        switchCard.addView(dividerView())
        switchCard.addView(buildSwitchRow(
            title = "嗅探模式 (Sniffer Mode)",
            subtitle = "捕获微信内页面跳转 Intent 与 Dialog 参数，用于提取半屏模板",
            checked = config.snifferEnabled
        ) { enabled ->
            config = config.copy(snifferEnabled = enabled)
            PrefsHelper.saveConfig(this, config)
            toast(if (enabled) "嗅探模式已开启，请前往微信触发原生半屏聊天" else "嗅探模式已关闭")
        })
        container.addView(switchCard)

        // 3. Notification Hijack Card
        val notifCard = createCard()
        notifCard.addView(sectionTitle("通知栏劫持模式"))
        notifCard.addView(TextView(this).apply {
            text = "拦截微信新消息通知并提取联系人 wxid，支持从任意 App 下拉通知直接半屏回复"
            textSize = 12f
            setTextColor(colorTextSecondary)
            setPadding(0, dp(2), 0, dp(8))
        })
        val radioGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val rbOff = RadioButton(this).apply { id = 1000; text = "关闭" }
        val rbAction = RadioButton(this).apply { id = 1001; text = "追加「半屏回复」按钮" }
        val rbReplace = RadioButton(this).apply { id = 1002; text = "直接替换通知默认点击行为" }
        val rbSplit = RadioButton(this).apply { id = 1003; text = "左右分区点击：左侧原生 / 右侧半屏（不改通知外观）" }
        radioGroup.addView(rbOff)
        radioGroup.addView(rbAction)
        radioGroup.addView(rbReplace)
        radioGroup.addView(rbSplit)
        when (config.notifHijackMode) {
            Constants.NOTIF_MODE_OFF -> rbOff.isChecked = true
            Constants.NOTIF_MODE_REPLACE_CONTENT -> rbReplace.isChecked = true
            Constants.NOTIF_MODE_SPLIT_TAP -> rbSplit.isChecked = true
            else -> rbAction.isChecked = true
        }

        // Split-tap ratio slider & SystemUI scope tip (visible when Split-Tap mode is selected)
        val splitConfigBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(4))
            visibility = if (config.notifHijackMode == Constants.NOTIF_MODE_SPLIT_TAP) View.VISIBLE else View.GONE
        }
        val splitRatioLabel = TextView(this).apply {
            text = "分界线位置：左 ${config.splitRatioPercent}% 原生打开  |  右 ${100 - config.splitRatioPercent}% 半屏打开"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(colorPrimary)
        }
        val splitSeekBar = SeekBar(this).apply {
            max = 50 // 30% .. 80%
            progress = (config.splitRatioPercent - 30).coerceIn(0, 50)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val pct = 30 + progress
                    splitRatioLabel.text = "分界线位置：左 $pct% 原生打开  |  右 ${100 - pct}% 半屏打开"
                    if (fromUser) {
                        config = config.copy(splitRatioPercent = pct)
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    PrefsHelper.saveConfig(this@MainActivity, config)
                }
            })
        }
        val splitStatus = TextView(this).apply {
            textSize = 11f
            setPadding(0, dp(4), 0, 0)
        }
        splitTouchStatusView = splitStatus
        val splitTip = TextView(this).apply {
            text = "提示：此模式完全保留原通知样式与内容；需在 LSPosed 模块作用域中额外勾选「系统界面 (com.android.systemui)」并重启系统界面或手机生效。"
            textSize = 11f
            setTextColor(colorTextSecondary)
            setPadding(0, dp(4), 0, 0)
        }
        splitConfigBox.addView(splitRatioLabel)
        splitConfigBox.addView(splitSeekBar)
        splitConfigBox.addView(splitStatus)
        splitConfigBox.addView(splitTip)
        refreshSplitTouchStatus()

        radioGroup.setOnCheckedChangeListener { _, checkedId ->
            val mode = when (checkedId) {
                1000 -> Constants.NOTIF_MODE_OFF
                1002 -> Constants.NOTIF_MODE_REPLACE_CONTENT
                1003 -> Constants.NOTIF_MODE_SPLIT_TAP
                else -> Constants.NOTIF_MODE_ACTION_BUTTON
            }
            splitConfigBox.visibility = if (mode == Constants.NOTIF_MODE_SPLIT_TAP) View.VISIBLE else View.GONE
            config = config.copy(notifHijackMode = mode)
            PrefsHelper.saveConfig(this, config)
        }
        notifCard.addView(radioGroup)
        notifCard.addView(splitConfigBox)
        container.addView(notifCard)

        // 3.5 Appearance & Landscape Adaptation Card
        val appearanceCard = createCard()
        appearanceCard.addView(sectionTitle("半屏外观与交互"))

        val heightLabel = TextView(this).apply {
            text = "竖屏半屏高度：${config.halfHeightPercent}%（横屏自动切换为右侧浮窗）"
            textSize = 12f
            setTextColor(colorTextPrimary)
            setPadding(0, dp(4), 0, dp(2))
        }
        val heightSeek = SeekBar(this).apply {
            max = 25 // 60% .. 85%
            progress = (config.halfHeightPercent - 60).coerceIn(0, 25)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val pct = 60 + progress
                    heightLabel.text = "竖屏半屏高度：$pct%（横屏自动切换为右侧浮窗）"
                    if (fromUser) config = config.copy(halfHeightPercent = pct)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    PrefsHelper.saveConfig(this@MainActivity, config)
                }
            })
        }

        val dimLabel = TextView(this).apply {
            text = "背景蒙层暗度：${config.dimAlphaPercent}%"
            textSize = 12f
            setTextColor(colorTextPrimary)
            setPadding(0, dp(8), 0, dp(2))
        }
        val dimSeek = SeekBar(this).apply {
            max = 75 // 0% .. 75%
            progress = config.dimAlphaPercent.coerceIn(0, 75)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    dimLabel.text = "背景蒙层暗度：$progress%"
                    if (fromUser) config = config.copy(dimAlphaPercent = progress)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    PrefsHelper.saveConfig(this@MainActivity, config)
                }
            })
        }

        appearanceCard.addView(heightLabel)
        appearanceCard.addView(heightSeek)
        appearanceCard.addView(dimLabel)
        appearanceCard.addView(dimSeek)
        container.addView(appearanceCard)

        // 4. Template Configuration Card
        val templateCard = createCard()
        templateCard.addView(sectionTitle("半屏启动模板配置"))
        templateCard.addView(TextView(this).apply {
            text = "建议先在「嗅探日志」中一键导入，也可手动编辑："
            textSize = 12f
            setTextColor(colorTextSecondary)
            setPadding(0, dp(2), 0, dp(8))
        })

        templateCard.addView(fieldLabel("目标半屏 Activity 完整类名"))
        targetActivityInput = createEditText("例如 com.tencent.mm.ui.chatting.ChattingUI", config.targetActivityClass)
        templateCard.addView(targetActivityInput)

        templateCard.addView(fieldLabel("联系人 wxid 参数 Key"))
        wxidKeyInput = createEditText("默认 Chat_User", config.wxidKey)
        templateCard.addView(wxidKeyInput)

        templateCard.addView(fieldLabel("附加 Extras (JSON)"))
        extrasJsonInput = createEditText("{}", config.extrasJson, multiline = true)
        templateCard.addView(extrasJsonInput)

        val saveBtn = createPrimaryButton("保存模板配置") {
            val rawJson = extrasJsonInput.text.toString().trim().ifEmpty { "{}" }
            if (runCatching { JSONObject(rawJson) }.isFailure) {
                toast("Extras JSON 格式无效，请检查语法")
                return@createPrimaryButton
            }
            config = config.copy(
                targetActivityClass = targetActivityInput.text.toString().trim(),
                wxidKey = wxidKeyInput.text.toString().trim().ifEmpty { Constants.DEFAULT_WXID_KEY },
                extrasJson = rawJson
            )
            PrefsHelper.saveConfig(this, config)
            toast("半屏启动模板已保存")
        }
        templateCard.addView(saveBtn)
        container.addView(templateCard)

        // 5. Quick Test & Favorite Contacts Card
        val testCard = createCard()
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(sectionTitle("快捷测试与常用联系人").apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        headerRow.addView(createSecondaryButton("自动获取 wxid") { showDiscoveredWxidsDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
        })
        headerRow.addView(createSecondaryButton("+ 添加") { showAddContactDialog() })
        testCard.addView(headerRow)

        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        testWxidInput = createEditText(
            "输入 wxid（如 filehelper）",
            "filehelper"
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        val launchTestBtn = createPrimaryButton("测试拉起") {
            val wxid = testWxidInput.text.toString().trim()
            if (wxid.isEmpty()) {
                toast("请输入目标 wxid")
            } else {
                HalfChatTrigger.sendLaunchBroadcast(this, wxid)
                toast("已发送半屏拉起指令: $wxid")
            }
        }
        quickRow.addView(testWxidInput)
        quickRow.addView(launchTestBtn)
        testCard.addView(quickRow)

        contactsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        testCard.addView(contactsContainer)
        renderContacts()

        container.addView(testCard)
        scroll.addView(container)
        return scroll
    }

    private fun buildLogsTab(): ScrollView {
        val scroll = ScrollView(this)
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(24))
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        bar.addView(TextView(this).apply {
            text = "捕获的微信页面跳转参数"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(colorTextPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        bar.addView(createSecondaryButton("刷新") {
            reloadSniffLogs()
            renderSniffLogs()
            updateTabLabels()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
        })
        bar.addView(createSecondaryButton("清空") {
            PrefsHelper.clearSniffLogs(this)
            sniffLogs.clear()
            renderSniffLogs()
            updateTabLabels()
            toast("已清空嗅探日志")
        })
        wrapper.addView(bar)

        logsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrapper.addView(logsContainer)
        renderSniffLogs()

        scroll.addView(wrapper)
        return scroll
    }

    private fun renderContacts() {
        contactsContainer.removeAllViews()
        if (contacts.isEmpty()) {
            contactsContainer.addView(TextView(this).apply {
                text = "暂无常用联系人。点击上方「自动获取 wxid」或「+ 添加」后，可在列表一键测试半屏拉起。"
                textSize = 12f
                setTextColor(colorTextSecondary)
                setPadding(0, dp(4), 0, dp(4))
            })
            return
        }

        contacts.forEach { contact ->
            contactsContainer.addView(dividerView())
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            infoCol.addView(TextView(this).apply {
                text = contact.name
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(colorTextPrimary)
            })
            infoCol.addView(TextView(this).apply {
                text = contact.wxid
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setTextColor(colorTextSecondary)
            })

            val openBtn = createPrimaryButton("拉起") {
                HalfChatTrigger.sendLaunchBroadcast(this, contact.wxid)
                toast("已拉起 ${contact.name}")
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    dp(34)
                ).apply { marginEnd = dp(6) }
            }
            val delBtn = createSecondaryButton("删") {
                contacts.remove(contact)
                PrefsHelper.saveContacts(this, contacts)
                renderContacts()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(34))
            }

            row.addView(infoCol)
            row.addView(openBtn)
            row.addView(delBtn)
            contactsContainer.addView(row)
        }
    }

    private fun renderSniffLogs() {
        logsContainer.removeAllViews()
        if (sniffLogs.isEmpty()) {
            val emptyCard = createCard()
            emptyCard.addView(TextView(this).apply {
                text = "暂无嗅探记录"
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(colorTextPrimary)
            })
            emptyCard.addView(TextView(this).apply {
                text = "1. 在「配置与测试」中开启「嗅探模式」。\n" +
                    "2. 切换到微信，在公众号文章页等场景点击新消息横幅触发原生半屏聊天框。\n" +
                    "3. 返回此处查看捕获到的 ComponentName、Flags 与 Extras，点击「设为半屏模板」即可一键导入。"
                textSize = 12f
                setTextColor(colorTextSecondary)
                setPadding(0, dp(6), 0, 0)
            })
            logsContainer.addView(emptyCard)
            return
        }

        sniffLogs.forEach { record ->
            val card = createCard()
            card.addView(TextView(this).apply {
                text = "[${record.source}]  ${timeFormat.format(Date(record.timestamp))}  ·  flags=0x${Integer.toHexString(record.flags)}"
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setTextColor(colorTextSecondary)
            })
            card.addView(TextView(this).apply {
                text = record.componentClass.ifEmpty { "(无 ComponentName)" }
                textSize = 13f
                typeface = Typeface.MONOSPACE
                setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(colorTextPrimary)
                setPadding(0, dp(4), 0, dp(4))
            })

            if (record.detectedWxidKey.isNotEmpty()) {
                card.addView(TextView(this).apply {
                    text = "识别到 wxid: ${record.detectedWxidKey} = ${record.detectedWxidValue}"
                    textSize = 12f
                    setTextColor(colorPrimary)
                })
            }
            if (record.detectedHalfKey.isNotEmpty()) {
                card.addView(TextView(this).apply {
                    text = "疑似半屏标识: ${record.detectedHalfKey}"
                    textSize = 12f
                    setTextColor(Color.parseColor("#2563EB"))
                })
            }

            val prettyExtras = runCatching { JSONObject(record.extrasJson).toString(2) }.getOrDefault(record.extrasJson)
            var expanded = false
            val extrasView = TextView(this).apply {
                text = if (prettyExtras.length > 200) prettyExtras.take(200) + "..." else prettyExtras
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setTextColor(colorTextSecondary)
                setPadding(0, dp(6), 0, dp(6))
            }
            card.addView(extrasView)

            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            val expandBtn = createSecondaryButton("展开 Extras") {
                expanded = !expanded
                extrasView.text = if (expanded) prettyExtras else {
                    if (prettyExtras.length > 200) prettyExtras.take(200) + "..." else prettyExtras
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    dp(36)
                ).apply { marginEnd = dp(6) }
            }
            btnRow.addView(expandBtn)

            if (record.detectedWxidValue.isNotBlank()) {
                val saveWxidBtn = createSecondaryButton("存为联系人") {
                    showAddContactDialog(prefillWxid = record.detectedWxidValue)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        dp(36)
                    ).apply { marginEnd = dp(6) }
                }
                btnRow.addView(saveWxidBtn)
            }

            val applyBtn = createPrimaryButton("设为半屏模板") {
                applySniffRecordAsTemplate(record)
            }.apply {
                isEnabled = record.componentClass.isNotBlank()
            }
            btnRow.addView(applyBtn)
            card.addView(btnRow)

            logsContainer.addView(card)
        }
    }

    private fun applySniffRecordAsTemplate(record: SniffRecord) {
        val chosenKey = record.detectedWxidKey.ifBlank { Constants.DEFAULT_WXID_KEY }
        val cleanedExtras = stripDynamicWxidExtra(record.extrasJson, chosenKey)

        config = config.copy(
            targetActivityClass = record.componentClass,
            wxidKey = chosenKey,
            extrasJson = cleanedExtras
        )
        PrefsHelper.saveConfig(this, config)

        targetActivityInput.setText(config.targetActivityClass)
        wxidKeyInput.setText(config.wxidKey)
        extrasJsonInput.setText(config.extrasJson)

        toast("已设为半屏模板: ${record.componentClass.substringAfterLast('.')}")
        selectTab(0)
    }

    private fun showDiscoveredWxidsDialog() {
        val discovered = PrefsHelper.loadDiscoveredWxids(this).toMutableList()
        if (discovered.none { it.wxid == "filehelper" }) {
            discovered.add(FavoriteContact("文件传输助手（内置测试）", "filehelper"))
        }

        val labels = discovered.map { item ->
            if (item.name != item.wxid) "${item.name}\n${item.wxid}" else item.wxid
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("最近从微信捕获的 wxid（点击添加）")
            .setItems(labels) { _, which ->
                val picked = discovered[which]
                testWxidInput.setText(picked.wxid)
                showAddContactDialog(
                    prefillName = if (picked.name != picked.wxid) picked.name else "",
                    prefillWxid = picked.wxid
                )
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showAddContactDialog(prefillName: String = "", prefillWxid: String = "") {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val nameInput = createEditText("备注名称（如 文件传输助手）", prefillName)
        val wxidInput = createEditText("微信 wxid（如 filehelper / wxid_xxx）", prefillWxid)
        layout.addView(nameInput)
        layout.addView(wxidInput)

        AlertDialog.Builder(this)
            .setTitle("添加常用联系人")
            .setView(layout)
            .setPositiveButton("确定") { _, _ ->
                val wxid = wxidInput.text.toString().trim()
                val name = nameInput.text.toString().trim().ifEmpty { wxid }
                if (wxid.isEmpty()) {
                    toast("wxid 不能为空")
                    return@setPositiveButton
                }
                contacts.add(FavoriteContact(name, wxid))
                PrefsHelper.saveContacts(this, contacts)
                renderContacts()
                toast("已添加: $name")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun selectTab(index: Int) {
        currentTab = index
        configScrollView.visibility = if (index == 0) View.VISIBLE else View.GONE
        logsScrollView.visibility = if (index == 1) View.VISIBLE else View.GONE
        styleTabButton(tabConfigBtn, index == 0)
        styleTabButton(tabLogsBtn, index == 1)
        updateTabLabels()
    }

    private fun updateTabLabels() {
        tabLogsBtn.text = "嗅探日志 (${sniffLogs.size})"
    }

    private fun reloadSniffLogs() {
        sniffLogs = PrefsHelper.loadSniffLogs(this).toMutableList()
    }

    private fun styleTabButton(btn: Button, selected: Boolean) {
        btn.background = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setColor(if (selected) colorPrimary else Color.parseColor("#EDF2F7"))
        }
        btn.setTextColor(if (selected) Color.WHITE else colorTextPrimary)
    }

    private fun createCard(bgColor: Int = colorCard): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(bgColor)
                setStroke(dp(1), colorBorder)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
    }

    private fun sectionTitle(title: String): TextView = TextView(this).apply {
        text = title
        textSize = 15f
        setTypeface(null, Typeface.BOLD)
        setTextColor(colorTextPrimary)
        setPadding(0, 0, 0, dp(6))
    }

    private fun fieldLabel(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 12f
        setTextColor(colorTextSecondary)
        setPadding(0, dp(6), 0, dp(2))
    }

    private fun createEditText(hintText: String, initialValue: String, multiline: Boolean = false): EditText {
        return EditText(this).apply {
            hint = hintText
            setText(initialValue)
            textSize = 13f
            setTextColor(colorTextPrimary)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            if (multiline) {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                minLines = 3
                maxLines = 6
                typeface = Typeface.MONOSPACE
                gravity = Gravity.TOP or Gravity.START
            } else {
                isSingleLine = true
            }
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor("#F8FAFC"))
                setStroke(dp(1), colorBorder)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
    }

    private fun buildSwitchRow(
        title: String,
        subtitle: String,
        checked: Boolean,
        onToggle: (Boolean) -> Unit
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }
        textCol.addView(TextView(this).apply {
            text = title
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(colorTextPrimary)
        })
        textCol.addView(TextView(this).apply {
            text = subtitle
            textSize = 12f
            setTextColor(colorTextSecondary)
        })
        val sw = Switch(this).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        }
        row.addView(textCol)
        row.addView(sw)
        return row
    }

    private fun createPrimaryButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(colorPrimary)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun createSecondaryButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 12f
            setTextColor(colorTextPrimary)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor("#EDF2F7"))
            }
            setOnClickListener { onClick() }
        }
    }

    private fun dividerView(): View = View(this).apply {
        setBackgroundColor(colorBorder)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = dp(4)
            bottomMargin = dp(4)
        }
    }

    private fun stripDynamicWxidExtra(rawExtrasJson: String, wxidKey: String): String {
        return try {
            val obj = JSONObject(rawExtrasJson)
            val dynamicKeys = listOf(
                wxidKey,
                "Main_User",
                "notification_title",
                "notification_msg_id",
                "notification_create_time"
            )
            for (key in dynamicKeys) {
                if (key.isNotBlank() && obj.has(key)) {
                    obj.remove(key)
                }
            }
            obj.toString(2)
        } catch (_: Throwable) {
            rawExtrasJson.ifBlank { "{}" }
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
