# WeChatHalfScreen

基于 LSPosed / Xposed API 的 Android 模块，实现微信聊天窗口在**微信内任意界面**以及**其他第三方 App 之上**以半屏浮层形式独立呼出、回复并无缝关闭，无需切换离开当前正在浏览的应用。

- **包名**：`com.custom.wechathalfscreen`
- **作用域**：`com.tencent.mm`（微信，必选）、`com.android.systemui`（系统界面，使用「左右分区点击通知」模式时必选）
- **系统要求**：Android 9+（`minSdk 28`、`targetSdk 35`、`compileSdk 36`），适配 Android 14/15/16 动态广播 `RECEIVER_EXPORTED`、新 Activity 转场 API 与 LSPosed New XSharedPreferences API。

---

## 核心特性

### 1. 独立 Task 跨 App 透明半屏浮层
- 在微信主进程动态注册广播 `com.custom.wechathalfscreen.OPEN_HALF_CHAT`（携带 `wxid`）。
- 启动时强制附加 `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_NEW_DOCUMENT | FLAG_ACTIVITY_MULTIPLE_TASK | FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS`，严格隔离任务栈，防止拉起微信主界面 (`LauncherUI`) 遮挡底层 App。
- 退出时自动拦截 `finish()` / 返回键 / 点击空白蒙层，改为调用 `finishAndRemoveTask()` 彻底销毁临时任务栈，焦点无缝交还给底层 App。
- 打开新半屏时自动关闭旧半屏窗口防止叠窗，并自动清除状态栏对应的原微信通知。

### 2. 仿微信原生半屏标题栏与全套流畅动画
- **仿原生半屏标题栏**（自动适配浅色 / 深色模式）：顶部居中拖拽横条、左侧 `✕` 关闭按钮、居中实时同步联系人/群聊标题、右侧 `⤢` 展开全屏按钮。
- **差异化入场动画**：
  - 点击刚弹出的顶部悬浮消息（如 Samsung One UI Brief Pop-up / Heads-Up）：顶部居中缩放展开绽放动画，并屏蔽系统默认通知转场闪烁；
  - 从通知栏下拉或模块内拉起：底部平滑滑升 + 蒙层淡入动画。
- **优雅退场与展开动画**：
  - 点击 `✕` / 返回键 / 空白蒙层：自上而下完整滑出关闭；标题栏支持**实时跟手下拉关闭**；
  - 点击右上角 `⤢`：窗口平滑过渡至全屏并交叉淡入微信原标题栏。
- **软键盘自适应上抬**：通过 `ViewTreeObserver.OnGlobalLayoutListener` + `WindowInsets.isVisible(ime)` 实时感知键盘高度，弹出键盘时半屏窗口平滑上移至键盘上沿，避免遮挡输入框。
- **横屏适配 & 自定义外观**：横屏（看视频 / 玩游戏）自动切换为右侧浮窗卡片；设置页支持滑块调节**竖屏半屏高度（60%~85%）**与**背景蒙层暗度（0%~75%）**。

### 3. 四种通知栏劫持模式（含无侵入「左右分区点击」）
覆盖微信全进程（含后台 `:push` 进程），通过 Hook `PendingIntent.getActivity` + `NotificationManager.notify` 可靠解析联系人 `wxid`，支持 4 种模式自由切换：
1. **关闭**
2. **追加「半屏回复」按钮**：在原通知上附加「半屏回复」快捷按钮。
3. **直接替换通知默认点击行为**：点击微信通知直接弹出半屏聊天。
4. **左右分区点击（推荐，不改变原通知任何外观与内容）**：
   - 完全保留系统原生通知样式与内容；
   - 配合系统界面 (`com.android.systemui`) 极轻量触摸坐标采集，在设置页自定义左右分界线（30%~80%，默认左 60% / 右 40%）：
     - **点击左侧**：触发原通知 `PendingIntent`，100% 原生打开微信；
     - **点击右侧**：直接弹出半屏聊天回复。

### 4. 自动采集 `wxid` 与参数嗅探器（版本兜底）
- **自动获取 `wxid`**：在微信中点开任意聊天窗口或收到消息通知时，模块自动记录对应联系人昵称与 `wxid`，首页点击 **「自动获取 wxid」** 即可一键添加到常用联系人。
- **嗅探模式（Sniffer Mode）**：跨微信全进程 Hook `Activity.onCreate` / `onNewIntent` / `startActivityForResult` / `Instrumentation.execStartActivity` / `Dialog.show`，捕获跳转类名、Flags 与完整带类型 Extras，作为微信未来大版本升级的模板兜底工具。
- **外部 Intent 唤起**：支持 Tasker / 快捷指令等第三方工具通过 Action `com.custom.wechathalfscreen.ACTION_QUICK_HALF_CHAT` 传入 Extra `wxid` 直接拉起指定联系人半屏聊天。

---

## 编译构建

需要 **JDK 17+** 与 **Android SDK**（无任何外部运行时第三方依赖，APK 体积精简）：

```bash
# Linux / macOS
./gradlew assembleDebug

# Windows PowerShell
.\gradlew.bat assembleDebug
```

编译完成后，APK 位于：
`app/build/outputs/apk/debug/app-debug.apk`

---

## 安装与使用步骤

1. 安装编译生成的 `app-debug.apk`（也可直接从 GitHub Actions 构建产物下载）。
2. 打开 **LSPosed Manager** -> **模块** -> 启用 **WeChatHalfScreen**。
3. 勾选作用域：
   - **微信 (`com.tencent.mm`)**（必选）
   - **系统界面 (`com.android.systemui`)**（如需使用「左右分区点击通知」模式则必选）
4. **强行停止并重启微信**（若首次勾选了系统界面，请重启一次系统界面或重启手机）。
5. 打开 **WeChatHalfScreen**，确认顶部显示 **「✓ LSPosed 模块已激活」**：
   - 日常使用**无需手动填写模板配置**，开箱即用；
   - 在首页选择喜欢的「通知栏劫持模式」，并可按习惯调节半屏高度与蒙层暗度；
   - 如需测试，直接点击「测试拉起」（默认 `filehelper` 文件传输助手）或点击「自动获取 wxid」添加常用联系人即可。

---

## 安全性与免责声明

- 本模块仅在标准 Android Framework UI / Intent / Notification / SystemUI 触摸分发层执行最小化 Hook，**不触碰任何微信底层消息数据库、收发通信协议或风控检测类**。
- 所有 Hook 回调均使用 `try-catch` 完整包裹，调试日志统一带前缀 `[WeChatHalfScreen]` 输出至 `XposedBridge.log`。
- 本项目仅供 Android 技术学习与个人效率提升研究使用，请遵守相关法律法规及软件使用条款。

## License

[MIT License](LICENSE)
