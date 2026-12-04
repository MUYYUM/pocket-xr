package com.hayeco.flipspaces.pointer

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.pointer.PointerSetupCard
import com.hayeco.flipspaces.platform.AddonInstaller

/**
 * Unreleased (Crr66, 1 Dec 2026: Netflix full screen on the glasses, which said "check your phone"; the phone showed only
 * the trackpad, and the notification with Set up was missed): a card at the top of the trackpad with the pointer's Set
 * up (the same as the notification's, [AccessibilityPrompt.settingsIntent]), or Install add-on where the add-on is not
 * there, and Not now. What it shows is [PointerSetupNeed.current]; the trackpad calls [refresh].
 */
@SuppressLint("ViewConstructor")
class PointerSetupCardView(context: Context, private val cover: () -> Boolean) : FrameLayout(context) {
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    private val title = TextView(context).apply {
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val body = TextView(context).apply {
        setTextColor(Color.rgb(200, 208, 222))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
    }
    /** The restricted settings steps (Crr66: the pointer greyed out until Allow restricted settings). */
    private val steps = TextView(context).apply {
        setTextColor(Color.rgb(255, 214, 140))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        visibility = GONE
    }
    private val appInfo = button(primary = false).apply {
        text = context.getString(R.string.sys_addon_app_info)
        visibility = GONE
        setOnClickListener { if (counts()) pressAppInfo() }
    }
    private val setUp = button(primary = true).apply { setOnClickListener { if (counts()) pressSetUp() } }
    private val notNow = button(primary = false).apply {
        text = context.getString(R.string.pointer_card_not_now)
        setOnClickListener { if (counts()) pressNotNow() }
    }

    /** What is on show now, or null when the card is hidden. */
    var shown: PointerSetupCard.Show? = null
        private set
    private var shownAtMs = 0L

    init {
        visibility = GONE
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(16f), dp(18f), dp(14f))
            background = GradientDrawable().apply {
                cornerRadius = dp(20f).toFloat()
                setColor(Color.rgb(24, 30, 44))
                setStroke(dp(1f), Color.rgb(127, 168, 255))
            }
            isClickable = true // a tap on the card's text does not reach the trackpad below
        }
        card.addView(title)
        card.addView(body, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6f) })
        card.addView(steps, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8f) })
        // App info on a row of its own: its words are long in some languages ("Información de la aplicación").
        card.addView(appInfo, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(44f)).apply {
            topMargin = dp(10f)
            gravity = Gravity.END
        })
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        row.addView(notNow, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(44f)))
        row.addView(setUp, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(44f)).apply { marginStart = dp(10f) })
        card.addView(row, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12f) })
        addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
            leftMargin = dp(12f)
            rightMargin = dp(12f)
            topMargin = dp(12f)
        })
        // Below the status bar and the cameras' cutout, as the trackpad draws into both.
        setOnApplyWindowInsetsListener { v, insets ->
            val top = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).top
            v.setPadding(0, top, 0, 0)
            insets
        }
    }

    private fun button(primary: Boolean) = TextView(context).apply {
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        setPadding(dp(20f), 0, dp(20f), 0)
        background = GradientDrawable().apply {
            cornerRadius = dp(22f).toFloat()
            setColor(if (primary) Color.rgb(28, 95, 216) else Color.argb(40, 255, 255, 255))
        }
        isClickable = true
    }

    /** Reads [PointerSetupNeed.current] again and shows or hides the card. Main thread. */
    fun refresh() {
        val next = PointerSetupNeed.current(context, cover())
        if (next == shown) return
        if (next != null && shown == null) shownAtMs = SystemClock.uptimeMillis()
        shown = next
        if (next == null) {
            visibility = GONE
            return
        }
        title.text = when (next.kind) {
            PointerSetupCard.Kind.PROTECTED -> context.getString(R.string.pointer_card_protected_title, next.label)
            PointerSetupCard.Kind.OFF -> context.getString(R.string.pointer_card_off_title)
        }
        body.text = when (next.kind) {
            PointerSetupCard.Kind.PROTECTED -> context.getString(R.string.pointer_card_protected_text, next.label)
            PointerSetupCard.Kind.OFF -> context.getString(R.string.pointer_card_off_text)
        }
        setUp.text = context.getString(if (next.install) R.string.core_addon_install else R.string.sys_pointer_prompt_action)
        steps.text = if (next.restricted) restrictedSteps(context) else ""
        steps.visibility = if (next.restricted) VISIBLE else GONE
        appInfo.visibility = if (next.restricted) VISIBLE else GONE
        visibility = VISIBLE
        Log.i(TAG, "the trackpad shows the pointer card: ${next.kind}${next.label?.let { " for $it" } ?: ""}, its button ${if (next.install) "Install add-on" else "Set up"}${if (next.restricted) ", with the restricted settings steps and App info (installed from a file)" else ""}")
    }

    /**
     * A tap in the card's first [IGNORE_MS] presses nothing: the tap on the trackpad that opened the app on the glasses
     * must not land on a button as the card appears under the finger.
     */
    private fun counts(): Boolean = SystemClock.uptimeMillis() - shownAtMs >= IGNORE_MS

    /** Taps outside the card go on to the trackpad. */
    override fun onTouchEvent(event: MotionEvent): Boolean = false

    /** The tests: the buttons as a tap would press them, after the first second. */
    internal fun press(setUp: Boolean) {
        shownAtMs = SystemClock.uptimeMillis() - IGNORE_MS
        if (setUp) this.setUp.performClick() else notNow.performClick()
    }

    /** The tests: App info as a tap would press it. */
    internal fun pressAppInfoForTest() {
        shownAtMs = SystemClock.uptimeMillis() - IGNORE_MS
        appInfo.performClick()
    }

    /** The tests: whether App info is on show. */
    internal val appInfoShown: Boolean get() = appInfo.visibility == VISIBLE

    private fun pressSetUp() {
        val now = shown ?: return
        Log.i(TAG, "${if (now.install) "Install add-on" else "Set up"} pressed on the trackpad's pointer card (${now.kind})")
        PointerSetupNeed.protectedDone("${if (now.install) "Install add-on" else "Set up"} pressed")
        if (now.install) {
            AddonInstaller.install(context)
        } else {
            runCatching { context.startActivity(AccessibilityPrompt.settingsIntent(context)) }
                .onFailure { Log.w(TAG, "the pointer's setup did not open: ${it.javaClass.simpleName}: ${it.message}") }
        }
        refresh()
    }

    private fun pressAppInfo() {
        Log.i(TAG, "App info pressed on the trackpad's pointer card, for Allow restricted settings")
        runCatching { context.startActivity(PointerSetupNeed.appInfoIntent()) }
            .onFailure { Log.w(TAG, "App info did not open: ${it.javaClass.simpleName}: ${it.message}") }
    }

    private fun pressNotNow() {
        val now = shown ?: return
        when (now.kind) {
            PointerSetupCard.Kind.PROTECTED -> PointerSetupNeed.protectedDone("Not now pressed")
            PointerSetupCard.Kind.OFF -> PointerSetupNeed.dismissOff(context)
        }
        refresh()
    }

    companion object {
        private const val TAG = "FlipSpaces/Trackpad"
        private const val IGNORE_MS = 1_000L

        /** The restricted settings steps in order, naming the pointer as Accessibility lists it. Also the notification's. */
        fun restrictedSteps(context: Context): String =
            context.getString(R.string.pointer_card_restricted_steps, context.getString(R.string.sys_addon_app_info), context.getString(R.string.pointer_card_service_name))
    }
}
