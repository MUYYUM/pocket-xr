package com.hayeco.flipspaces.addon

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.NotificationManagerCompat
import com.hayeco.flipspaces.core.Disclosure
import com.hayeco.flipspaces.core.Look

/**
 * 1.1.11 (Google Play): the add-on's own screen, and the prominent disclosure and consent before either of its services
 * is switched on. Pocket XR opens it at one disclosure ([EXTRA_KIND]: "pointer" or "notes"); from the launcher it shows
 * both. "Agree and turn on" opens Android's page for that service, where the user switches it on; "No thanks" leaves it
 * off. The texts are [Disclosure]'s.
 */
class SetupActivity : Activity() {
    private lateinit var column: LinearLayout

    @android.annotation.SuppressLint("DiscouragedApi")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Core's disclosure words in the phone's language: core names a string in this add-on's strings.xml.
        val res = applicationContext.resources
        com.hayeco.flipspaces.core.UiText.lookup = { key ->
            res.getIdentifier(key, "string", packageName).takeIf { it != 0 }?.let { res.getString(it) }
        }
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(28))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Look.PAGE)
            fitsSystemWindows = true
            addView(column, MATCH_PARENT, WRAP_CONTENT)
        })
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        render()
    }

    private fun render() {
        column.removeAllViews()
        column.addView(titleRow())
        column.addView(text(getString(R.string.addon_setup_intro), 15f, Look.INK_2), gap(16))
        val only = kindOf(intent)
        for (kind in Disclosure.Kind.entries) if (only == null || only == kind) column.addView(card(kind), gap(16))
    }

    /**
     * Add-on 1.3.4 (Mike: "this screen is missing a back button"): a back arrow beside the title, as on the app's own settings
     * pages (the Wallpaper page's back arrow). It closes this screen, the same as Android's back gesture: back to Pocket
     * XR when Pocket XR opened it, or to the home screen from the launcher.
     */
    private fun titleRow(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(ImageButton(this@SetupActivity).apply {
            setImageResource(R.drawable.ic_back)
            imageTintList = android.content.res.ColorStateList.valueOf(Look.INK)
            contentDescription = getString(R.string.addon_back)
            background = TypedValue().let { tv ->
                theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
                getDrawable(tv.resourceId)
            }
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = -dp(12); marginEnd = dp(4) })
        addView(text(getString(R.string.app_name), 26f, Look.INK, bold = true))
    }

    private fun card(kind: Disclosure.Kind): View {
        val t = Disclosure.text(kind)
        val on = isOn(kind)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = GradientDrawable().apply {
                setColor(Look.CARD)
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Look.RIM)
            }
            addView(text(t.title, 19f, Look.INK, bold = true))
            addView(text(t.intro, 15f, Look.INK), gap(10))
            addView(text(getString(R.string.addon_setup_it_reads), 15f, Look.INK, bold = true), gap(10))
            for (line in t.reads) addView(text("•  $line", 15f, Look.INK), gap(4))
            addView(text(t.use, 15f, Look.INK), gap(10))
            addView(text(t.sharing, 15f, Look.INK, bold = true), gap(10))
            addView(text(t.withoutIt, 14f, Look.INK_2), gap(10))
            if (on) {
                addView(text(getString(R.string.addon_setup_on), 15f, Look.ACCENT, bold = true), gap(14))
                addView(button(getString(R.string.addon_setup_open_settings), filled = false) { openSettings(kind) }, gap(8))
            } else {
                // 1.3 (Mike, Pocket XR's GitHub build: "App was denied access" on Yes): Android's Restricted settings. An
                // add-on installed from a file may not turn on either service until the user allows it once in App info.
                // 1.3.3 (Mike: "it should highlight the App Info button first ... and then it should highlight the Agree
                // and turn on button since thats the next step"): the step to take next is the filled button. Android 17
                // will not tell the add-on whether it is allowed yet (1.3.2's log: SecurityException reading the op), so
                // App info counts as done once it has been opened.
                val restricted = restricted()
                val appInfoNext = restricted && !appInfoOpened()
                if (restricted) {
                    addView(text(getString(R.string.addon_restricted_note), 14f, Look.INK_2), gap(12))
                    addView(button(getString(R.string.addon_app_info), filled = appInfoNext) { openAppInfo() }, gap(8))
                }
                addView(button(Disclosure.AGREE, filled = !appInfoNext) { answer(kind, agreed = true) }, gap(14))
                addView(button(Disclosure.DECLINE, filled = false) { answer(kind, agreed = false) }, gap(8))
            }
        }
    }

    private fun answer(kind: Disclosure.Kind, agreed: Boolean) {
        Log.i(TAG, "disclosure ${kind.name}: ${if (agreed) "agreed" else "declined"}")
        when (Disclosure.after(agreed)) {
            Disclosure.Step.OPEN_SETTINGS -> openSettings(kind)
            Disclosure.Step.STAY_OFF -> if (kindOf(intent) != null) finish()
        }
    }

    private fun openSettings(kind: Disclosure.Kind) {
        val own = ComponentName(this, if (kind == Disclosure.Kind.POINTER) PointerAccess::class.java else NotesListener::class.java)
        val (details, list) = if (kind == Disclosure.Kind.POINTER) {
            Intent(DETAILS_ACTION).putExtra(Intent.EXTRA_COMPONENT_NAME, own) to Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        } else {
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, own.flattenToString()) to
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        }
        runCatching { startActivity(details) }.recoverCatching { startActivity(list) }
            .onFailure { Log.w(TAG, "no settings page for ${kind.name}: ${it.message}") }
    }

    /**
     * 1.3: whether Android's Restricted settings still hold this add-on back (Android 13 and later, not yet allowed in App
     * info), from the add-on's own ACCESS_RESTRICTED_SETTINGS app op. 1.3.1 (Mike's Flip 7: the op read "ignore", but the
     * add-on, reinstalled over adb, was recorded as from "other", not a file, and 1.3 hid the note): the op alone decides;
     * an app from a store has it allowed.
     */
    private fun restricted(): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return false
        val read = runCatching {
            getSystemService(android.app.AppOpsManager::class.java)
                .unsafeCheckOpNoThrow("android:access_restricted_settings", android.os.Process.myUid(), packageName)
        }
        read.getOrNull()?.let { mode ->
            Log.i(TAG, "restricted settings: app op mode $mode")
            return mode != android.app.AppOpsManager.MODE_ALLOWED && mode != android.app.AppOpsManager.MODE_DEFAULT
        }
        // 1.3.2 (Mike's Flip 7, Android 17: 1.3.1 logged no mode, so the read failed and the note stayed hidden while
        // Android refused): when the op cannot be read, the note shows unless the add-on came from a store.
        val fromStore = fromStore()
        Log.i(TAG, "restricted settings: the app op could not be read (${read.exceptionOrNull()?.let { "${it.javaClass.simpleName}: ${it.message}" }}); from a store: $fromStore")
        return !fromStore
    }

    /** 1.3.2: whether a store installed the add-on (Google Play, or any installer that said it is a store). */
    private fun fromStore(): Boolean = runCatching {
        val info = packageManager.getInstallSourceInfo(packageName)
        info.installingPackageName == "com.android.vending" || info.packageSource == android.content.pm.PackageInstaller.PACKAGE_SOURCE_STORE
    }.getOrDefault(false)

    private fun openAppInfo() {
        // 1.3.3: remembered, so Agree and turn on is the highlighted step when the user comes back.
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_APP_INFO_OPENED, true).apply()
        Log.i(TAG, "App info opened for Restricted settings; Agree and turn on is the next step")
        runCatching {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)))
        }.onFailure { Log.w(TAG, "no App info page: ${it.message}") }
    }

    /** 1.3.3: whether App info was opened from here (Restricted settings' first step), so Agree and turn on is next. */
    private fun appInfoOpened(): Boolean = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_APP_INFO_OPENED, false)

    private fun isOn(kind: Disclosure.Kind): Boolean = when (kind) {
        Disclosure.Kind.POINTER -> getSystemService(AccessibilityManager::class.java)
            ?.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            ?.any { it.resolveInfo.serviceInfo.packageName == packageName } == true
        Disclosure.Kind.NOTES -> NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
    }

    private fun text(s: String, sp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setLineSpacing(0f, 1.15f)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun button(label: String, filled: Boolean, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTextColor(if (filled) 0xFFFFFFFF.toInt() else Look.ACCENT)
        gravity = Gravity.CENTER
        minHeight = dp(52)
        background = GradientDrawable().apply {
            cornerRadius = dp(26).toFloat()
            if (filled) setColor(Look.ACCENT) else setStroke(dp(1), Look.ACCENT)
        }
        setOnClickListener { onClick() }
    }

    private fun gap(top: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val TAG = "PocketXRAddon"
        private const val PREFS = "setup"
        private const val KEY_APP_INFO_OPENED = "app_info_opened"

        /** Which disclosure to show: [KIND_POINTER] or [KIND_NOTES]; both when absent. */
        const val EXTRA_KIND = "kind"
        const val KIND_POINTER = "pointer"
        const val KIND_NOTES = "notes"

        /** The hidden Settings action for one service's page (AOSP AccessibilityDetailsSettingsActivity). */
        private const val DETAILS_ACTION = "android.settings.ACCESSIBILITY_DETAILS_SETTINGS"

        fun kindOf(intent: Intent?): Disclosure.Kind? = when (intent?.getStringExtra(EXTRA_KIND)) {
            KIND_POINTER -> Disclosure.Kind.POINTER
            KIND_NOTES -> Disclosure.Kind.NOTES
            else -> null
        }
    }
}
