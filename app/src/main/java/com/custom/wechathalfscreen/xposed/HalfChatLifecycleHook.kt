package com.custom.wechathalfscreen.xposed

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.custom.wechathalfscreen.common.Constants
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.min

/**
 * Manages lifecycle, floating translucent half-screen window geometry,
 * smooth choreographed entry / top-to-bottom exit / expand-to-fullscreen / IME-lift animations,
 * interactive drag-to-dismiss header, and graceful exit (finishAndRemoveTask).
 */
object HalfChatLifecycleHook {

    private const val HEADER_TAG = "wechathalf_native_header"

    // Material Emphasized / iOS-like smooth curves
    private val ENTRY_INTERPOLATOR = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val EXIT_INTERPOLATOR = PathInterpolator(0.4f, 0f, 1f, 1f)
    private val STANDARD_INTERPOLATOR = PathInterpolator(0.2f, 0f, 0f, 1f)

    private fun configuredDim(): Float =
        (XPrefsReader.reloadAndRead().dimAlphaPercent.coerceIn(0, 75)) / 100f

    private fun configuredHalfHeightRatio(): Float =
        (XPrefsReader.reloadAndRead().halfHeightPercent.coerceIn(60, 85)) / 100f

    private fun isLandscape(activity: Activity): Boolean {
        val dm = activity.resources.displayMetrics
        return activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
            dm.widthPixels > dm.heightPixels
    }

    /**
     * Immediately closes any currently open half-screen chat Activity so opening a new notification
     * cleanly switches instead of stacking two half-screen windows.
     */
    fun dismissExistingHalfActivitiesImmediately() {
        val snapshot = synchronized(trackedActivities) { trackedActivities.toList() }
        for (act in snapshot) {
            try {
                if (!act.isFinishing && !act.isDestroyed) {
                    performFinalDismiss(act)
                }
            } catch (_: Throwable) {
            }
        }
    }

    private val trackedActivities: MutableSet<Activity> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    private val expandedActivities: MutableSet<Activity> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    private val entryAnimatedActivities: MutableSet<Activity> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    private val exitingActivities: MutableSet<Activity> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    private val imeStateMap: MutableMap<Activity, ImeLiftState> =
        Collections.synchronizedMap(WeakHashMap())

    private val inFinishAndRemoveTask = object : ThreadLocal<Boolean>() {
        override fun initialValue(): Boolean = false
    }

    private data class ImeLiftState(
        var listenerAttached: Boolean = false,
        var isLifted: Boolean = false,
        var cachedImeHeight: Int = 0,
        var activeAnimator: ValueAnimator? = null
    )

    fun install() {
        hookActivityOnCreate()
        hookActivityOnResume()
        hookActivityFinish()
        hookActivityOnBackPressed()
        XLog.i("HalfChatLifecycleHook installed")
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
                            if (!intent.getBooleanExtra(Constants.EXTRA_FROM_HALF_HOOK, false)) return

                            trackedActivities.add(activity)
                            disableSystemTransition(activity)
                            XLog.i("Applying floating half-screen window to ${activity.javaClass.name} (taskId=${activity.taskId})")
                            applyFloatingHalfWindow(activity, imeHeight = 0, dimAmount = 0f)
                            scheduleEntryAnimation(activity)
                        } catch (t: Throwable) {
                            XLog.e("Error in Activity.onCreate lifecycle hook", t)
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            XLog.e("Failed to hook Activity.onCreate", t)
        }
    }

    private fun hookActivityOnResume() {
        try {
            XposedHelpers.findAndHookMethod(
                Activity::class.java,
                "onResume",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        try {
                            val activity = param.thisObject as? Activity ?: return
                            if (!isTrackedHalfActivity(activity)) return
                            if (expandedActivities.contains(activity) || exitingActivities.contains(activity)) return

                            val state = imeStateMap.getOrPut(activity) { ImeLiftState() }
                            val dim = if (entryAnimatedActivities.contains(activity)) configuredDim() else 0f
                            applyFloatingHalfWindow(activity, if (state.isLifted) state.cachedImeHeight else 0, dim)
                            activity.window?.decorView?.post {
                                if (!activity.isFinishing && !expandedActivities.contains(activity) && !exitingActivities.contains(activity)) {
                                    installHalfScreenHeader(activity)
                                    attachImeLiftObserver(activity)
                                }
                            }
                        } catch (t: Throwable) {
                            XLog.e("Error in Activity.onResume lifecycle hook", t)
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            XLog.e("Failed to hook Activity.onResume", t)
        }
    }

    /**
     * Plays entry animation tailored to launch source:
     * - [Constants.ANIM_STYLE_HEADS_UP]: When tapping a freshly popped top floating notification pill,
     *   unfolds smoothly from top-center (scale 0.88 -> 1.0 + gentle drop-in from -44dp -> 0) so it
     *   feels like the top floating pill organically morphs into the half-screen chat card.
     * - [Constants.ANIM_STYLE_BOTTOM_SHEET]: Slides smoothly up from below while fading in the dim scrim.
     */
    private fun scheduleEntryAnimation(activity: Activity) {
        if (!entryAnimatedActivities.add(activity)) return
        val decor = activity.window?.decorView ?: return
        val dm = activity.resources.displayMetrics
        val animStyle = activity.intent?.getStringExtra(Constants.EXTRA_ANIM_STYLE)
            ?: Constants.ANIM_STYLE_BOTTOM_SHEET
        val isHeadsUp = animStyle == Constants.ANIM_STYLE_HEADS_UP

        val startOffsetY = if (isHeadsUp) -44f * dm.density else dm.heightPixels * 0.24f
        val startScale = if (isHeadsUp) 0.88f else 1f

        decor.alpha = 0f
        decor.translationY = startOffsetY
        decor.scaleX = startScale
        decor.scaleY = startScale

        val listener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                decor.viewTreeObserver.removeOnPreDrawListener(this)
                if (activity.isFinishing || exitingActivities.contains(activity)) return true

                if (isHeadsUp) {
                    decor.pivotX = decor.width / 2f
                    decor.pivotY = 0f
                }

                val targetDim = configuredDim()
                val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = if (isHeadsUp) 310L else 280L
                    interpolator = ENTRY_INTERPOLATOR
                    addUpdateListener { va ->
                        val f = va.animatedValue as Float
                        decor.translationY = startOffsetY * (1f - f)
                        if (isHeadsUp) {
                            val s = startScale + (1f - startScale) * f
                            decor.scaleX = s
                            decor.scaleY = s
                        }
                        decor.alpha = (f * 1.45f).coerceAtMost(1f)
                        updateWindowDim(activity, targetDim * f)
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            decor.translationY = 0f
                            decor.scaleX = 1f
                            decor.scaleY = 1f
                            decor.alpha = 1f
                            if (!exitingActivities.contains(activity) && !expandedActivities.contains(activity)) {
                                updateWindowDim(activity, targetDim)
                            }
                        }
                    })
                }
                anim.start()
                return true
            }
        }
        decor.viewTreeObserver.addOnPreDrawListener(listener)
    }

    /**
     * Smoothly slides the half-screen sheet down off-screen while dissolving the dim scrim,
     * then finishes and removes the isolated task stack.
     */
    private fun animateDismissHalfActivity(activity: Activity) {
        if (expandedActivities.contains(activity)) {
            performFinalDismiss(activity)
            return
        }
        if (!exitingActivities.add(activity)) return

        try {
            val decor = activity.window?.decorView
            if (decor == null || decor.height <= 0) {
                performFinalDismiss(activity)
                return
            }

            val startY = decor.translationY
            val endY = decor.height.toFloat()
            val startDim = activity.window?.attributes?.dimAmount ?: configuredDim()

            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 220L
                interpolator = EXIT_INTERPOLATOR
                addUpdateListener { va ->
                    val f = va.animatedValue as Float
                    decor.translationY = startY + (endY - startY) * f
                    decor.alpha = 1f - 0.35f * f
                    updateWindowDim(activity, startDim * (1f - f))
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        performFinalDismiss(activity)
                    }

                    override fun onAnimationCancel(animation: Animator) {
                        performFinalDismiss(activity)
                    }
                })
                start()
            }
        } catch (t: Throwable) {
            XLog.e("Error running exit animation, dismissing directly", t)
            performFinalDismiss(activity)
        }
    }

    private fun performFinalDismiss(activity: Activity) {
        if (inFinishAndRemoveTask.get() == true) return
        inFinishAndRemoveTask.set(true)
        try {
            trackedActivities.remove(activity)
            expandedActivities.remove(activity)
            entryAnimatedActivities.remove(activity)
            exitingActivities.remove(activity)
            imeStateMap.remove(activity)?.activeAnimator?.cancel()
            activity.finishAndRemoveTask()
            disableSystemTransition(activity)
        } finally {
            inFinishAndRemoveTask.set(false)
        }
    }

    private fun applyFloatingHalfWindow(activity: Activity, imeHeight: Int, dimAmount: Float = configuredDim()) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    activity.setTranslucent(true)
                } catch (_: Throwable) {
                    callConvertToTranslucent(activity)
                }
            } else {
                callConvertToTranslucent(activity)
            }

            val win = activity.window ?: return
            val dm = activity.resources.displayMetrics
            val dp = { v: Int -> (v * dm.density).toInt() }
            val screenW = dm.widthPixels
            val screenH = dm.heightPixels
            val statusBarH = getStatusBarHeight(activity)
            val landscape = isLandscape(activity)

            val targetWidth: Int
            val targetHeight: Int
            val targetX: Int
            val targetY: Int
            val targetGravity: Int

            if (landscape) {
                // Landscape right-side floating card so games/videos remain visible on the left
                targetWidth = (screenW * 0.48f).toInt().coerceAtLeast(dp(320))
                val maxH = (screenH - statusBarH - imeHeight - dp(16)).coerceAtLeast(dp(200))
                targetHeight = min((screenH * 0.88f).toInt(), maxH)
                targetX = dp(12)
                targetY = if (imeHeight > 0) imeHeight else 0
                targetGravity = if (imeHeight > 0) (Gravity.END or Gravity.BOTTOM) else (Gravity.END or Gravity.CENTER_VERTICAL)
            } else {
                val defaultHalfHeight = (screenH * configuredHalfHeightRatio()).toInt()
                targetWidth = WindowManager.LayoutParams.MATCH_PARENT
                targetX = 0
                targetGravity = Gravity.BOTTOM
                if (imeHeight > 0) {
                    val maxAvailable = (screenH - statusBarH - imeHeight - dp(12)).coerceAtLeast(dp(240))
                    targetHeight = min(defaultHalfHeight, maxAvailable)
                    targetY = imeHeight
                } else {
                    targetHeight = defaultHalfHeight
                    targetY = 0
                }
            }

            win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            win.setGravity(targetGravity)
            win.setDimAmount(dimAmount)
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            @Suppress("DEPRECATION")
            win.clearFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN or
                    WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
            )
            win.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
            )

            val lp = win.attributes
            if (lp.width != targetWidth ||
                lp.height != targetHeight ||
                lp.x != targetX ||
                lp.y != targetY ||
                lp.gravity != targetGravity
            ) {
                lp.width = targetWidth
                lp.height = targetHeight
                lp.x = targetX
                lp.y = targetY
                lp.gravity = targetGravity
                win.attributes = lp
            }

            activity.setFinishOnTouchOutside(true)
            applyCornerRadius(win.decorView, 18f * dm.density, allCorners = landscape)
        } catch (t: Throwable) {
            XLog.e("Failed to apply floating half-screen window geometry", t)
        }
    }

    private fun animateWindowToImeHeight(activity: Activity, state: ImeLiftState, imeHeight: Int) {
        val win = activity.window ?: return
        val dm = activity.resources.displayMetrics
        val dp = { v: Int -> (v * dm.density).toInt() }
        val screenH = dm.heightPixels
        val statusBarH = getStatusBarHeight(activity)
        val defaultHalfHeight = if (isLandscape(activity)) {
            (screenH * 0.88f).toInt()
        } else {
            (screenH * configuredHalfHeightRatio()).toInt()
        }

        val targetHeight = if (imeHeight > 0) {
            min(defaultHalfHeight, (screenH - statusBarH - imeHeight - dp(12)).coerceAtLeast(dp(240)))
        } else {
            defaultHalfHeight
        }
        val targetY = imeHeight.coerceAtLeast(0)

        val startLp = win.attributes
        val startH = if (startLp.height > 0) startLp.height else defaultHalfHeight
        val startY = startLp.y

        if (startH == targetHeight && startY == targetY) return

        state.activeAnimator?.cancel()
        state.activeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 200L
            interpolator = STANDARD_INTERPOLATOR
            addUpdateListener { va ->
                if (activity.isFinishing || expandedActivities.contains(activity) || exitingActivities.contains(activity)) {
                    cancel()
                    return@addUpdateListener
                }
                val f = va.animatedValue as Float
                val lp = win.attributes
                lp.height = (startH + (targetHeight - startH) * f).toInt()
                lp.y = (startY + (targetY - startY) * f).toInt()
                win.attributes = lp
            }
            start()
        }
    }

    private fun attachImeLiftObserver(activity: Activity) {
        val state = imeStateMap.getOrPut(activity) { ImeLiftState() }
        if (state.listenerAttached) return
        state.listenerAttached = true

        val decor = activity.window?.decorView ?: return
        decor.viewTreeObserver.addOnGlobalLayoutListener {
            try {
                if (activity.isFinishing || expandedActivities.contains(activity) || exitingActivities.contains(activity)) {
                    return@addOnGlobalLayoutListener
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val rootInsets = decor.rootWindowInsets ?: return@addOnGlobalLayoutListener
                    val imeVisible = rootInsets.isVisible(WindowInsets.Type.ime())
                    val imeBottom = rootInsets.getInsets(WindowInsets.Type.ime()).bottom
                    if (imeBottom > 0) {
                        state.cachedImeHeight = imeBottom
                    }

                    if (imeVisible) {
                        val liftH = if (state.cachedImeHeight > 0) {
                            state.cachedImeHeight
                        } else {
                            (activity.resources.displayMetrics.heightPixels * 0.38f).toInt()
                        }
                        if (!state.isLifted) {
                            state.isLifted = true
                            animateWindowToImeHeight(activity, state, liftH)
                        }
                    } else if (state.isLifted) {
                        state.isLifted = false
                        animateWindowToImeHeight(activity, state, 0)
                    }
                } else {
                    val rect = Rect()
                    decor.getWindowVisibleDisplayFrame(rect)
                    val screenH = activity.resources.displayMetrics.heightPixels
                    val diff = screenH - rect.bottom
                    val imeVisible = diff > screenH * 0.15f
                    if (imeVisible && !state.isLifted) {
                        state.cachedImeHeight = diff
                        state.isLifted = true
                        animateWindowToImeHeight(activity, state, diff)
                    } else if (!imeVisible && state.isLifted) {
                        state.isLifted = false
                        animateWindowToImeHeight(activity, state, 0)
                    }
                }
            } catch (t: Throwable) {
                XLog.e("Error in IME lift observer", t)
            }
        }
    }

    /**
     * Smoothly expands the floating half-screen window into fullscreen WeChat chat:
     * animates height -> screenHeight, y -> 0, corner radius -> 0, dim -> 0, and
     * cross-fades custom half-screen header into WeChat's original ActionBar.
     */
    private fun expandToFullScreen(activity: Activity, originalActionBar: View?, customHeader: View) {
        if (!expandedActivities.add(activity)) return
        try {
            imeStateMap[activity]?.activeAnimator?.cancel()
            val win = activity.window ?: return
            val dm = activity.resources.displayMetrics
            val screenH = dm.heightPixels
            val startLp = win.attributes
            val startH = if (startLp.height > 0) startLp.height else (screenH * 0.72f).toInt()
            val startY = startLp.y
            val startDim = startLp.dimAmount
            val startRadius = 18f * dm.density

            originalActionBar?.apply {
                alpha = 0f
                visibility = View.VISIBLE
            }

            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 260L
                interpolator = STANDARD_INTERPOLATOR
                addUpdateListener { va ->
                    if (activity.isFinishing) {
                        cancel()
                        return@addUpdateListener
                    }
                    val f = va.animatedValue as Float
                    val lp = win.attributes
                    lp.height = (startH + (screenH - startH) * f).toInt()
                    lp.y = (startY * (1f - f)).toInt()
                    lp.dimAmount = startDim * (1f - f)
                    win.attributes = lp

                    applyCornerRadius(win.decorView, startRadius * (1f - f), allCorners = false)
                    customHeader.alpha = (1f - f * 1.4f).coerceAtLeast(0f)
                    originalActionBar?.alpha = f
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (activity.isFinishing) return
                        customHeader.visibility = View.GONE
                        originalActionBar?.alpha = 1f
                        originalActionBar?.visibility = View.VISIBLE

                        val lp = win.attributes
                        lp.width = WindowManager.LayoutParams.MATCH_PARENT
                        lp.height = WindowManager.LayoutParams.MATCH_PARENT
                        lp.y = 0
                        lp.dimAmount = 0f
                        lp.gravity = Gravity.FILL
                        win.attributes = lp
                        win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                        @Suppress("DEPRECATION")
                        win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                        win.decorView.clipToOutline = false
                        win.decorView.outlineProvider = ViewOutlineProvider.BACKGROUND
                        activity.setFinishOnTouchOutside(false)
                        XLog.i("Expanded half-screen chat to fullscreen for ${activity.javaClass.name}")
                    }
                })
                start()
            }
        } catch (t: Throwable) {
            XLog.e("Failed to animate expand to fullscreen", t)
        }
    }

    /**
     * Replaces standard ChattingUI's '< title ...' ActionBar visually with a flat WeChat native
     * half-screen header supporting interactive finger-following drag-down-to-dismiss.
     */
    private fun installHalfScreenHeader(activity: Activity) {
        try {
            val contentRoot = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
            if (contentRoot.findViewWithTag<View>(HEADER_TAG) != null) return

            val dm = activity.resources.displayMetrics
            val dp = { v: Int -> (v * dm.density).toInt() }
            val isDark = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES

            val headerBg = if (isDark) Color.parseColor("#191919") else Color.parseColor("#EDEDED")
            val fgColor = if (isDark) Color.parseColor("#E5E5E5") else Color.parseColor("#191919")
            val handleColor = if (isDark) Color.parseColor("#4A4A4A") else Color.parseColor("#C7C7C7")
            val dividerColor = if (isDark) Color.parseColor("#2A2A2A") else Color.parseColor("#E2E2E2")

            val originalActionBar = findActionBarView(activity.window.decorView, dm.density)
            val originalTitleView = originalActionBar?.let { findTitleTextView(it) }

            val headerHeight = if (originalActionBar != null && originalActionBar.height >= dp(44)) {
                originalActionBar.height
            } else {
                dp(56)
            }

            originalActionBar?.visibility = View.INVISIBLE

            val headerContainer = LinearLayout(activity).apply {
                tag = HEADER_TAG
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(headerBg)
                elevation = 0f
                isClickable = true
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    headerHeight,
                    Gravity.TOP
                )
            }

            val handleBar = View(activity).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(2).toFloat()
                    setColor(handleColor)
                }
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = dp(6)
                }
            }
            headerContainer.addView(handleBar)

            val titleRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), 0, dp(8), 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
            }

            val closeBtn = IconButtonView(activity, IconType.CLOSE, fgColor).apply {
                layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
                setOnClickListener {
                    animateDismissHalfActivity(activity)
                }
            }

            val titleText = TextView(activity).apply {
                text = originalTitleView?.text?.toString()?.takeIf { it.isNotBlank() }
                    ?: activity.title?.toString()?.takeIf { it.isNotBlank() }
                    ?: ""
                textSize = 16.5f
                setTextColor(fgColor)
                paint.isFakeBoldText = true
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(4)
                    marginEnd = dp(4)
                }
            }

            originalTitleView?.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (!s.isNullOrBlank()) {
                        titleText.text = s
                    }
                }
                override fun afterTextChanged(s: Editable?) {}
            })

            val expandBtn = IconButtonView(activity, IconType.EXPAND, fgColor).apply {
                layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
                setOnClickListener {
                    expandToFullScreen(activity, originalActionBar, headerContainer)
                }
            }

            titleRow.addView(closeBtn)
            titleRow.addView(titleText)
            titleRow.addView(expandBtn)
            headerContainer.addView(titleRow)

            headerContainer.addView(View(activity).apply {
                setBackgroundColor(dividerColor)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
            })

            // Interactive finger-tracking drag-down on the header bar
            val decor = activity.window.decorView
            var downRawY = 0f
            var dragging = false
            headerContainer.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawY = event.rawY
                        dragging = false
                        false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dy = (event.rawY - downRawY).coerceAtLeast(0f)
                        if (dy > dp(8)) dragging = true
                        if (dragging) {
                            decor.translationY = dy
                            val ratio = (dy / decor.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                            updateWindowDim(activity, configuredDim() * (1f - ratio))
                            true
                        } else {
                            false
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (dragging) {
                            dragging = false
                            val dy = decor.translationY
                            if (dy > dp(72)) {
                                animateDismissHalfActivity(activity)
                            } else {
                                // Snap smoothly back to resting position
                                decor.animate()
                                    .translationY(0f)
                                    .setDuration(180L)
                                    .setInterpolator(ENTRY_INTERPOLATOR)
                                    .start()
                                updateWindowDim(activity, configuredDim())
                            }
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            }

            contentRoot.addView(headerContainer)
        } catch (t: Throwable) {
            XLog.e("Failed to install native-style half-screen header", t)
        }
    }

    private fun applyCornerRadius(view: View, radiusPx: Float, allCorners: Boolean) {
        if (radiusPx <= 0.5f) {
            view.clipToOutline = false
            view.outlineProvider = ViewOutlineProvider.BACKGROUND
        } else {
            view.clipToOutline = true
            view.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    val bottom = if (allCorners) v.height else v.height + radiusPx.toInt()
                    outline.setRoundRect(0, 0, v.width, bottom, radiusPx)
                }
            }
        }
    }

    private fun updateWindowDim(activity: Activity, dim: Float) {
        try {
            val win = activity.window ?: return
            val lp = win.attributes
            val clamped = dim.coerceIn(0f, 1f)
            if (lp.dimAmount != clamped) {
                lp.dimAmount = clamped
                win.attributes = lp
            }
        } catch (_: Throwable) {
        }
    }

    private fun disableSystemTransition(activity: Activity) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, 0, 0)
                activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
            } else {
                @Suppress("DEPRECATION")
                activity.overridePendingTransition(0, 0)
            }
        } catch (_: Throwable) {
        }
    }

    private fun getStatusBarHeight(context: Context): Int {
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) context.resources.getDimensionPixelSize(resId) else (28 * context.resources.displayMetrics.density).toInt()
    }

    private fun findActionBarView(root: View, density: Float): View? {
        val minH = (40 * density).toInt()
        val maxH = (150 * density).toInt()
        val queue = ArrayDeque<View>()
        queue.add(root)
        var fallbackCandidate: View? = null

        while (queue.isNotEmpty()) {
            val v = queue.removeFirst()
            if (v.tag == HEADER_TAG) continue

            val idName = try {
                if (v.id != View.NO_ID) v.resources.getResourceEntryName(v.id).lowercase() else ""
            } catch (_: Throwable) {
                ""
            }
            val clsName = v.javaClass.name.lowercase()

            if (v.height in minH..maxH && v.width > (200 * density)) {
                if (idName == "action_bar_container" || idName == "action_bar" ||
                    clsName.contains("actionbarcontainer") || clsName.endsWith(".toolbar")
                ) {
                    return v
                }
                if (fallbackCandidate == null && (idName.contains("actionbar") || idName.contains("action_bar"))) {
                    fallbackCandidate = v
                }
            }

            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    queue.add(v.getChildAt(i))
                }
            }
        }
        return fallbackCandidate
    }

    private fun findTitleTextView(actionBar: View): TextView? {
        val queue = ArrayDeque<View>()
        queue.add(actionBar)
        var best: TextView? = null
        while (queue.isNotEmpty()) {
            val v = queue.removeFirst()
            if (v is TextView && v.visibility == View.VISIBLE) {
                if (!v.text.isNullOrBlank()) {
                    if (best == null || v.textSize > best.textSize) {
                        best = v
                    }
                } else if (best == null) {
                    best = v
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    queue.add(v.getChildAt(i))
                }
            }
        }
        return best
    }

    private enum class IconType { CLOSE, EXPAND }

    private class IconButtonView(
        context: Context,
        private val type: IconType,
        color: Int
    ) : View(context) {
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 1.8f * resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = 6.5f * resources.displayMetrics.density

            when (type) {
                IconType.CLOSE -> {
                    canvas.drawLine(cx - r, cy - r, cx + r, cy + r, strokePaint)
                    canvas.drawLine(cx + r, cy - r, cx - r, cy + r, strokePaint)
                }
                IconType.EXPAND -> {
                    val a = 4.5f * resources.displayMetrics.density
                    canvas.drawLine(cx - r, cy + r, cx + r, cy - r, strokePaint)
                    canvas.drawLine(cx + r - a, cy - r, cx + r, cy - r, strokePaint)
                    canvas.drawLine(cx + r, cy - r, cx + r, cy - r + a, strokePaint)
                    canvas.drawLine(cx - r, cy + r - a, cx - r, cy + r, strokePaint)
                    canvas.drawLine(cx - r, cy + r, cx - r + a, cy + r, strokePaint)
                }
            }
        }
    }

    private fun callConvertToTranslucent(activity: Activity) {
        try {
            XposedHelpers.callMethod(activity, "convertToTranslucent", null, null)
        } catch (_: Throwable) {
        }
    }

    private fun hookActivityFinish() {
        try {
            XposedHelpers.findAndHookMethod(
                Activity::class.java,
                "finish",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        try {
                            val activity = param.thisObject as? Activity ?: return
                            if (!isTrackedHalfActivity(activity)) return
                            if (inFinishAndRemoveTask.get() == true) return

                            // Intercept finish() (e.g. outside touch or back) and play slide-down exit animation
                            param.result = null
                            animateDismissHalfActivity(activity)
                        } catch (t: Throwable) {
                            XLog.e("Error in Activity.finish lifecycle hook", t)
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            XLog.e("Failed to hook Activity.finish", t)
        }
    }

    private fun hookActivityOnBackPressed() {
        try {
            XposedHelpers.findAndHookMethod(
                Activity::class.java,
                "onBackPressed",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        try {
                            val activity = param.thisObject as? Activity ?: return
                            if (!isTrackedHalfActivity(activity)) return
                            if (expandedActivities.contains(activity)) return

                            // Play smooth top-to-bottom exit animation on system back press
                            param.result = null
                            animateDismissHalfActivity(activity)
                        } catch (t: Throwable) {
                            XLog.e("Error in Activity.onBackPressed hook", t)
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            XLog.e("Failed to hook Activity.onBackPressed", t)
        }
    }

    private fun isTrackedHalfActivity(activity: Activity): Boolean {
        if (trackedActivities.contains(activity)) return true
        return try {
            activity.intent?.getBooleanExtra(Constants.EXTRA_FROM_HALF_HOOK, false) == true
        } catch (_: Throwable) {
            false
        }
    }
}
