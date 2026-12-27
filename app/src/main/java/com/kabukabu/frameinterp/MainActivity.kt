package com.kabukabu.frameinterp

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Window
import android.view.WindowInsets
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.kabukabu.frameinterp.Config.Entry
import rikka.shizuku.Shizuku
import com.qmdeve.liquidglass.widget.LiquidGlassView
import android.view.Choreographer
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher

class MainActivity : Activity() {

    // src -1 = auto (picked from the measured FPS)
    private val modes = listOf(-1 to 0, 0 to 0, 30 to 60, 45 to 90, 48 to 144, 55 to 165, 60 to 120, 60 to 185)
    private var entries = mutableListOf<Entry>()
    private lateinit var listBox: LinearLayout
    private lateinit var statusView: TextView
    private lateinit var heroTitle: TextView
    private lateinit var metricsView: TextView
    private lateinit var heroHz: TextView
    private lateinit var heroFps: TextView
    private lateinit var heroTemp: TextView
    private var warnCard: LinearLayout? = null
    private var battCard: LinearLayout? = null
    private val checklistRefresh = mutableListOf<() -> Unit>()
    // Hiraku-style liquid glass bottom bar state (v1.17.3): one
    // spring-driven position value in tab units, like Hiraku's
    // Animatable; velocity feeds the squash, press feeds the lift.
    private var navPos = 0f
    private var navVel = 0f
    private var navTarget = 0f
    private var navPress = 1f
    private var navPressVel = 0f
    private var navPressTarget = 1f
    private var navSpringRunning = false
    private var navDragging = false
    private var navInit = false
    private var warnDismissed = false
    private var setupOverlay: FrameLayout? = null
    private var setupBack: (() -> Unit)? = null
    private var mainScroll: ScrollView? = null
    private var currentTab = 0
    private var navIndicator: View? = null
    private var navLabels: List<TextView> = emptyList()
    private lateinit var toggleBtn: Button
    private lateinit var diagView: TextView
    private var adjustBtn: Button? = null
    private val handler = Handler(Looper.getMainLooper())
    private var dumpSending = false
    private val prefs get() = Config.prefs(this)

    private fun changed() { Config.save(this, entries); render(); WatchService.push(this) }

    // ---- palette (Dynamic Color on SDK 31+, fallback otherwise) ----
    private data class Palette(
        val bg: Int, val card: Int, val cardAlt: Int, val primary: Int, val onPrimary: Int,
        val primaryContainer: Int, val onPrimaryContainer: Int, val text: Int, val textSub: Int,
        val outline: Int, val danger: Int, val ok: Int
    )
    private lateinit var pal: Palette
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun palette(): Palette {
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        if (Build.VERSION.SDK_INT >= 31) {
            fun c(id: Int) = getColor(id)
            return if (dark) Palette(
                c(android.R.color.system_neutral1_900), c(android.R.color.system_neutral1_800),
                c(android.R.color.system_neutral2_800), c(android.R.color.system_accent1_200),
                c(android.R.color.system_accent1_800), c(android.R.color.system_accent1_700),
                c(android.R.color.system_accent1_100), c(android.R.color.system_neutral1_50),
                c(android.R.color.system_neutral2_200), c(android.R.color.system_neutral2_600),
                0xFFF2B8B5.toInt(), 0xFF9BD8A8.toInt()
            ) else Palette(
                c(android.R.color.system_neutral1_50), 0xFFFFFFFF.toInt(),
                c(android.R.color.system_neutral2_100), c(android.R.color.system_accent1_600),
                0xFFFFFFFF.toInt(), c(android.R.color.system_accent1_100),
                c(android.R.color.system_accent1_900), c(android.R.color.system_neutral1_900),
                c(android.R.color.system_neutral2_700), c(android.R.color.system_neutral2_300),
                0xFFB3261E.toInt(), 0xFF1E7A34.toInt()
            )
        }
        return if (dark) Palette(
            0xFF121212.toInt(), 0xFF1E1E1E.toInt(), 0xFF2A2A2A.toInt(), 0xFFA8C7FA.toInt(),
            0xFF062E6F.toInt(), 0xFF0842A0.toInt(), 0xFFD3E3FD.toInt(), 0xFFE3E3E3.toInt(),
            0xFFB0B0B0.toInt(), 0xFF5A5A5A.toInt(), 0xFFF2B8B5.toInt(), 0xFF9BD8A8.toInt()
        ) else Palette(
            0xFFF7F7F7.toInt(), 0xFFFFFFFF.toInt(), 0xFFEFF1F5.toInt(), 0xFF0B57D0.toInt(),
            0xFFFFFFFF.toInt(), 0xFFD3E3FD.toInt(), 0xFF041E49.toInt(), 0xFF1B1B1B.toInt(),
            0xFF5F6368.toInt(), 0xFFC4C7C5.toInt(), 0xFFB3261E.toInt(), 0xFF1E7A34.toInt()
        )
    }
    private fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int) = (((a shr shift) and 0xFF) * (1 - t) + ((b shr shift) and 0xFF) * t).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
    private val accent get() = blend(pal.primary, 0xFF00BFA5.toInt(), 0.35f)
    private fun alpha(color: Int, a: Int) = (a shl 24) or (color and 0x00FFFFFF)
    private fun roundBg(color: Int, radiusDp: Int, stroke: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
            if (stroke != 0) setStroke(dp(1), stroke)
        }

    /** Hiraku-style press feedback: a soft ripple clipped to the
     *  same rounded shape, drawn by hand (no GPL code copied). */
    private fun rippleBg(color: Int, radiusDp: Int, stroke: Int = 0): RippleDrawable =
        RippleDrawable(ColorStateList.valueOf(alpha(pal.primary, 40)),
            roundBg(color, radiusDp, stroke), roundBg(Color.WHITE, radiusDp))

    // ---- common components ----
    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundBg(pal.card, 24, alpha(pal.outline, 90))
        elevation = dp(1).toFloat()
        setPadding(dp(16), dp(16), dp(16), dp(16))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
    }
    private fun sectionHeader(t: String) = TextView(this).apply {
        text = t; textSize = 13f; setTextColor(pal.primary)
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.04f
        setPadding(0, 0, 0, dp(8))
    }
    private fun badge(t: String) = TextView(this).apply {
        text = t; textSize = 11f; typeface = Typeface.DEFAULT_BOLD
        setTextColor(pal.onPrimaryContainer)
        background = roundBg(pal.primaryContainer, 24)
        setPadding(dp(8), dp(2), dp(8), dp(2))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(6); topMargin = dp(4) }
    }
    private fun baseBtn(t: String, bg: Int, fg: Int, stroke: Int = 0) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 15f
        setTextColor(fg); background = rippleBg(bg, 16, stroke)
        stateListAnimator = null
        minHeight = dp(52)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) }
    }
    private fun filledButton(t: String, click: () -> Unit) =
        baseBtn(t, pal.primary, pal.onPrimary).apply { setOnClickListener { click() } }
    private fun tonalButton(t: String, click: () -> Unit) =
        baseBtn(t, pal.primaryContainer, pal.onPrimaryContainer).apply { setOnClickListener { click() } }
    private fun outlinedButton(t: String, click: () -> Unit) =
        baseBtn(t, Color.TRANSPARENT, pal.primary, pal.outline).apply { setOnClickListener { click() } }
    private fun rowBtns(vararg btns: Button): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        for (b in btns) addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            .apply { rightMargin = dp(6); topMargin = dp(6) })
    }
    private fun compactBtn(b: Button): Button = b.apply {
        textSize = 13f; maxLines = 1; setSingleLine(true)
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding(dp(2), 0, dp(2), 0); minWidth = 0; minimumWidth = 0
    }
    private fun switchRow(key: String, def: Boolean, label: String, push: Boolean = true,
                          onChange: ((Boolean) -> Unit)? = null): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
            addView(TextView(this@MainActivity).apply {
                text = label; textSize = 15f; setTextColor(pal.text)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Switch(this@MainActivity).apply {
                thumbTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(pal.onPrimary, pal.card))
                trackTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(accent, alpha(pal.outline, 160)))
                isChecked = prefs.getBoolean(key, def)
                setOnCheckedChangeListener { _, v ->
                    prefs.edit().putBoolean(key, v).apply()
                    onChange?.invoke(v)
                    if (push) WatchService.push(this@MainActivity)
                }
            })
        }
    private fun labelText(t: String, size: Float = 15f, sub: Boolean = false) = TextView(this).apply {
        text = t; textSize = size; setTextColor(if (sub) pal.textSub else pal.text)
        setPadding(0, dp(8), 0, 0)
    }


    // ---- Hiraku-style sheet dialogs (own implementation) ----
    // Every dialog is a rounded card in the app palette (white /
    // light-blue in light mode, dynamic color otherwise) floating
    // over a dimmed scrim, instead of the stock dark AlertDialog
    // rectangle. Buttons are the same tonal/filled pills as the
    // main UI.
    private fun sheet(title: String, content: View,
                      buttons: List<Pair<String, (Dialog) -> Unit>> = emptyList(),
                      primaryLast: Boolean = true): Dialog {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg(pal.card, 28, alpha(pal.outline, 90))
            setPadding(dp(20), dp(20), dp(20), dp(16))
        }
        // Grab handle, like a bottom sheet
        col.addView(View(this).apply {
            background = roundBg(alpha(pal.outline, 150), 3)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(5)).apply {
                gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(14)
            }
        })
        if (title.isNotEmpty()) col.addView(TextView(this).apply {
            text = title; textSize = 19f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.text); setPadding(dp(2), 0, dp(2), dp(12))
        })
        col.addView(content, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (buttons.isNotEmpty()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(14), 0, 0)
            }
            buttons.forEachIndexed { i, (label, action) ->
                val primary = primaryLast && i == buttons.lastIndex
                val b = if (primary) filledButton(label) { action(dialog) }
                        else tonalButton(label) { action(dialog) }
                b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { if (i > 0) leftMargin = dp(8) }
                row.addView(b)
            }
            col.addView(row)
        }
        dialog.setContentView(col)
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.45f)
            val w = (resources.displayMetrics.widthPixels * 0.92f).toInt()
            setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
            // Predictive-back friendly: let the system animate the
            // dialog away on Android 14+ instead of a hard cut.
            if (Build.VERSION.SDK_INT >= 34) {
                try { setWindowAnimations(0) } catch (_: Exception) {}
            }
        }
        dialog.show()
        return dialog
    }

    /** Scrollable monospace/text block on a soft inset card. */
    private fun textBlock(text: String, mono: Boolean = false, size: Float = 13f,
                          selectable: Boolean = false, maxHeightDp: Int = 420): ScrollView {
        val tv = TextView(this).apply {
            this.text = text; textSize = size
            if (mono) typeface = Typeface.MONOSPACE
            setTextColor(pal.text)
            if (selectable) setTextIsSelectable(true)
            setLineSpacing(0f, 1.25f)
        }
        return ScrollView(this).apply {
            background = roundBg(pal.cardAlt, 18)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isVerticalScrollBarEnabled = false
            addView(tv)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            post {
                if (height > dp(maxHeightDp)) {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(maxHeightDp))
                }
            }
        }
    }

    /** Whitelist / alias badge text for a package, shared by the
     *  target-app list and the app picker. Null = nothing to show. */
    private fun whitelistBadge(pkg: String): String? {
        val st = WatchService.status
        val officialPkgs = st?.optString("officialPkgs")?.split(",")?.toSet() ?: emptySet()
        val alias = Config.pkgAliases[pkg]
        return when {
            pkg in officialPkgs ->
                tr("公式対応（白名单入り）", "Officially supported (whitelisted)")
            alias != null && alias in officialPkgs ->
                tr("名義変換で公式対応", "Official via name conversion")
            st?.optBoolean("officialLoaded") == true && officialPkgs.isNotEmpty() ->
                if (alias != null) tr("白名单外（名義変換あり）", "Not whitelisted (name conversion available)")
                else tr("白名单外", "Not whitelisted")
            alias != null -> tr("名義変換あり", "Name conversion available")
            else -> null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Config.applyLang(this)
        super.onCreate(savedInstanceState)
        pal = palette()
        // Android 15 (targetSdk 35) is edge-to-edge by default;
        // opt in explicitly on 11+ too so every version looks the
        // same, and pad for the system bars via insets below.
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
            val darkBars = (resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_YES
            var flags = window.decorView.systemUiVisibility
            flags = if (darkBars) flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    else flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            if (Build.VERSION.SDK_INT >= 26) {
                flags = if (darkBars) flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                        else flags and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
            }
            @Suppress("DEPRECATION") window.decorView.systemUiVisibility = flags
        }
        // Predictive back (Android 13+): the setup wizard steps
        // back instead of exiting; everywhere else the system
        // preview animation finishes the activity.
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                OnBackInvokedCallback {
                    val back = setupBack
                    if (setupOverlay != null && back != null) back() else finish()
                })
        }
        entries = Config.load(this)
        if (WatchService.running) WatchService.send(this, "")

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
        }
        val root = FrameLayout(this).apply { setBackgroundColor(pal.bg) }
        // Top app bar
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(8))
            addView(TextView(this@MainActivity).apply {
                text = "OriginOS-MEMC"; textSize = 22f
                typeface = Typeface.DEFAULT_BOLD; setTextColor(pal.text)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { "" }
            addView(badge("v$ver"))
        }
        content.addView(bar)

        val pages = List(4) {
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(8), dp(16), dp(140))
                visibility = View.GONE
            }
        }
        val scroll = ScrollView(this).apply {
            val holder = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            pages.forEach { holder.addView(it) }
            addView(holder)
        }
        mainScroll = scroll
        content.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        // Android 16/17 large screens: orientation/resizability
        // restrictions are ignored on sw600dp+ (opt-out removed in
        // 17), so the layout itself adapts — cap the content column
        // at 840dp and center it on tablets/foldables instead of
        // stretching cards edge to edge.
        val swDp = resources.configuration.smallestScreenWidthDp
        val contentW = if (swDp >= 600) dp(840)
            else ViewGroup.LayoutParams.MATCH_PARENT
        root.addView(content, FrameLayout.LayoutParams(
            contentW, ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.CENTER_HORIZONTAL))

        // Floating bottom bar, ported from Hiraku's liquid-glass
        // tab bar (v1.17.3): on Android 13+ the bar body and the
        // indicator pill are real LiquidGlassViews (QmDeve 1.0.3,
        // the same library Hiraku uses) sampling the page content;
        // the pill is carried by a critically damped spring
        // (stiffness 1000), squashes with velocity and lifts on
        // press, and a sideways drag makes it follow the finger.
        // Below Android 13 (no AGSL) it falls back to the previous
        // translucent pill styling with the same spring mechanics.
        val tabLabels = listOf(
            tr("ホーム", "Home"), tr("アプリ", "Apps"),
            tr("表示", "Display"), tr("設定", "Settings")
        )
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val glassOn = Build.VERSION.SDK_INT >= 33
        fun barParams() = FrameLayout.LayoutParams(
            // Same 840dp cap as the content column on large screens.
            if (swDp >= 600) dp(800) else ViewGroup.LayoutParams.MATCH_PARENT,
            dp(62),
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            leftMargin = dp(20); rightMargin = dp(20); bottomMargin = dp(20)
        }
        var barGlass: LiquidGlassView? = null
        if (glassOn) {
            barGlass = LiquidGlassView(this).apply {
                setCornerRadius(dp(31).toFloat())
                setTintColorRed(((pal.card shr 16) and 0xFF) / 255f)
                setTintColorGreen(((pal.card shr 8) and 0xFF) / 255f)
                setTintColorBlue((pal.card and 0xFF) / 255f)
                setTintAlpha(if (dark) 0.54f else 0.62f)
                setBlurRadius(24f)
                elevation = dp(8).toFloat()
            }
            root.addView(barGlass, barParams())
        }
        val nav = FrameLayout(this).apply {
            if (!glassOn) {
                background = roundBg(alpha(blend(pal.card, pal.primary, 0.08f), 222), 31,
                    alpha(pal.outline, 140))
            }
            // Must sit above barGlass in Z order: barGlass carries
            // elevation 8dp for its shadow, and Android draws
            // elevated siblings above later-added ones regardless
            // of add order, so with elevation 0 here the glass
            // body covered the labels and pill and blurred them
            // out (v1.17.3 bug, seen on device). Hiraku's glass
            // view has no elevation at all; here the shadow is
            // kept and the label layer is lifted one step above.
            elevation = dp(9).toFloat()
            contentDescription = tabLabels.joinToString(" / ")
        }
        val indicator: View = if (glassOn) {
            LiquidGlassView(this).apply {
                setCornerRadius(dp(27).toFloat())
                // Hiraku's pill tuning: white at 0.10 alpha in dark;
                // in light a white pill would vanish, so tint with
                // the primary color instead.
                val tint = if (dark) 0xFFFFFFFF.toInt() else pal.primary
                setTintColorRed(((tint shr 16) and 0xFF) / 255f)
                setTintColorGreen(((tint shr 8) and 0xFF) / 255f)
                setTintColorBlue((tint and 0xFF) / 255f)
                setTintAlpha(if (dark) 0.10f else 0.16f)
                setBlurRadius(12f)
                setRefractionHeight(dp(14).toFloat())
                setRefractionOffset(-dp(20).toFloat())
                setDispersion(0.2f)
                isClickable = false
                isFocusable = false
            }
        } else {
            View(this).apply {
                background = roundBg(blend(pal.primaryContainer, 0xFF00BFA5.toInt(), 0.18f), 27)
            }
        }
        navIndicator = indicator
        nav.addView(indicator, FrameLayout.LayoutParams(0, dp(54)).apply {
            topMargin = dp(4)
        })
        val navRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        navLabels = tabLabels.map { label ->
            TextView(this).apply {
                text = label; textSize = 13f; gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }.also {
                navRow.addView(it, LinearLayout.LayoutParams(0, dp(62), 1f))
            }
        }
        nav.addView(navRow, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // One gesture handler for the whole bar (Hiraku mechanics):
        // tap selects, sideways drag follows the finger and the
        // drop is judged by finger position, not pill position.
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var lastX = 0f
        nav.setOnTouchListener { v, e ->
            val tabW = if (navLabels.isEmpty()) 0f else v.width.toFloat() / navLabels.size
            if (tabW <= 0f) return@setOnTouchListener false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.x; lastX = e.x; navDragging = false
                    navPressTarget = 1.06f; startNavSpring(nav)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lastX = e.x
                    if (!navDragging && kotlin.math.abs(e.x - downX) > touchSlop) navDragging = true
                    if (navDragging) {
                        navTarget = (e.x / tabW - 0.5f).coerceIn(0f, (navLabels.size - 1).toFloat())
                        startNavSpring(nav)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    navPressTarget = 1f
                    if (!navDragging) {
                        val idx = (downX / tabW).toInt().coerceIn(0, navLabels.size - 1)
                        if (idx != currentTab) selectTab(idx, pages, nav)
                        else { navTarget = currentTab.toFloat(); startNavSpring(nav) }
                    } else {
                        navDragging = false
                        val idx = kotlin.math.round(lastX / tabW - 0.5f).toInt()
                            .coerceIn(0, navLabels.size - 1)
                        if (idx != currentTab) selectTab(idx, pages, nav)
                        else { navTarget = currentTab.toFloat(); startNavSpring(nav) }
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    navPressTarget = 1f; navDragging = false
                    navTarget = currentTab.toFloat(); startNavSpring(nav)
                    true
                }
                else -> false
            }
        }
        // Indicator width/position depend on the bar width; recompute
        // on every layout (rotation, multi-window) instead of only
        // in selectTab, which left it misplaced after resizes.
        nav.addOnLayoutChangeListener { _, l, _, r, _, ol, _, orr, _ ->
            if (r - l != orr - ol) layoutNavIndicator(nav)
        }
        root.addView(nav, barParams())
        if (glassOn) {
            root.post {
                barGlass?.bind(content)
                (indicator as? LiquidGlassView)?.bind(content)
            }
        }

        // Edge-to-edge insets: keep the app bar below the status
        // bar and lift the floating nav above the gesture bar.
        root.setOnApplyWindowInsetsListener { v, insets ->
            val top: Int; val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(
                    WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                top = bars.top; bottom = bars.bottom
            } else {
                @Suppress("DEPRECATION") top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION") bottom = insets.systemWindowInsetBottom
            }
            v.setPadding(0, top, 0, 0)
            val navLp = nav.layoutParams as FrameLayout.LayoutParams
            navLp.bottomMargin = dp(20) + bottom
            nav.layoutParams = navLp
            barGlass?.let {
                val lp = it.layoutParams as FrameLayout.LayoutParams
                lp.bottomMargin = dp(20) + bottom
                it.layoutParams = lp
            }
            insets
        }

        buildHome(pages[0])
        buildApps(pages[1])
        buildDisplay(pages[2])
        buildSettings(pages[3])

        setContentView(root)
        selectTab(prefs.getInt("currentTab", 0).coerceIn(0, 3), pages, nav)
        if (!prefs.getBoolean("setupDone", false)) showSetup(root)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2)
        render()
        if (Watchdog.wanted(this)) Watchdog.schedule(this)
        // Re-apply keep-alive exemptions every time the app opens.
        WatchService.service?.let { s2 ->
            Thread {
                try {
                    val out = s2.shell(Config.keepAliveCmd(packageName))
                    prefs.edit().putString("keepAliveResult", out.trim().take(600)).apply()
                } catch (_: Exception) {}
            }.start()
        }
        if (prefs.getBoolean("autoStart", false) && !prefs.getBoolean("manualStop", false) && !WatchService.running) startService()
    }

    private fun selectTab(i: Int, pages: List<LinearLayout>, nav: FrameLayout) {
        currentTab = i
        prefs.edit().putInt("currentTab", i).apply()
        mainScroll?.scrollTo(0, 0)
        pages.forEachIndexed { j, p -> p.visibility = if (j == i) View.VISIBLE else View.GONE }
        styleNavLabels(i)
        navTarget = i.toFloat()
        if (!navInit) {
            // First placement: snap, never animate in from tab 0.
            navInit = true
            navPos = navTarget; navVel = 0f
            nav.post { layoutNavIndicator(nav) }
        } else {
            startNavSpring(nav)
        }
    }

    private fun styleNavLabels(selected: Int) {
        navLabels.forEachIndexed { j, tv ->
            if (j == selected) {
                tv.setTextColor(pal.onPrimaryContainer)
                tv.typeface = Typeface.DEFAULT_BOLD
            } else {
                tv.setTextColor(pal.textSub)
                tv.typeface = Typeface.DEFAULT
            }
        }
    }

    /** Position the pill for the current [navPos] (Hiraku geometry:
     * 4dp content padding, pill = tab width - 8dp, 54dp tall). */
    private fun layoutNavIndicator(nav: FrameLayout) {
        val ind = navIndicator ?: return
        if (nav.width <= 0 || navLabels.isEmpty()) return
        val tabW = nav.width.toFloat() / navLabels.size
        val w = (tabW - dp(8)).toInt().coerceAtLeast(0)
        val lp = ind.layoutParams as FrameLayout.LayoutParams
        if (lp.width != w) { lp.width = w; ind.layoutParams = lp }
        ind.translationX = tabW * navPos + dp(4)
        // Velocity squash, magnitude-only (Hiraku item 90): stretch
        // along X, thin along Y, capped at 0.2 in both directions.
        val vNorm = kotlin.math.abs(navVel * tabW) / 8000f
        val termX = (vNorm * 0.75f).coerceAtMost(0.2f)
        val termY = (vNorm * 0.25f).coerceAtMost(0.2f)
        ind.scaleX = navPress / (1f - termX)
        ind.scaleY = navPress * (1f - termY)
    }

    /** Critically damped spring (stiffness 1000, Hiraku's value
     * spring) for the pill position, plus the press-lift spring. */
    private fun startNavSpring(nav: FrameLayout) {
        if (navSpringRunning) return
        navSpringRunning = true
        var lastNs = 0L
        val frame = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNs: Long) {
                val dt = if (lastNs == 0L) 1f / 60f
                    else ((frameTimeNs - lastNs) / 1e9f).coerceIn(0.001f, 1f / 30f)
                lastNs = frameTimeNs
                // Substep for stability at stiffness 1000.
                val steps = 4
                val h = dt / steps
                repeat(steps) {
                    val accel = 1000f * (navTarget - navPos) - 63.25f * navVel
                    navVel += accel * h
                    navPos += navVel * h
                    val pAccel = 250f * (navPressTarget - navPress) - 20.5f * navPressVel
                    navPressVel += pAccel * h
                    navPress += navPressVel * h
                }
                navPos = navPos.coerceIn(-0.25f, (navLabels.size - 1).toFloat() + 0.25f)
                layoutNavIndicator(nav)
                styleNavLabels(kotlin.math.round(navPos).toInt().coerceIn(0, navLabels.size - 1))
                val settled = kotlin.math.abs(navTarget - navPos) < 0.001f &&
                    kotlin.math.abs(navVel) < 0.01f &&
                    kotlin.math.abs(navPressTarget - navPress) < 0.001f &&
                    kotlin.math.abs(navPressVel) < 0.01f
                if (settled && !navDragging) {
                    navPos = navTarget; navVel = 0f
                    navPress = navPressTarget; navPressVel = 0f
                    layoutNavIndicator(nav)
                    styleNavLabels(currentTab)
                    navSpringRunning = false
                } else {
                    Choreographer.getInstance().postFrameCallback(this)
                }
            }
        }
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun buildHome(page: LinearLayout) {
        // Picasso stack warning (shown after the startup check fails)
        warnCard = card().apply {
            visibility = View.GONE
            val head = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            head.addView(TextView(this@MainActivity).apply {
                text = tr("この端末では補間が効かない可能性", "Interpolation may not work on this device")
                textSize = 16f; typeface = Typeface.DEFAULT_BOLD; setTextColor(pal.danger)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            head.addView(TextView(this@MainActivity).apply {
                text = "×"; textSize = 22f; setTextColor(pal.textSub)
                setPadding(dp(12), 0, dp(4), 0)
                setOnClickListener { warnDismissed = true; warnCard?.visibility = View.GONE }
            })
            addView(head)
            addView(labelText(tr(
                "Picasso系スタック（libpicasso / jlogic）が見つからなかった。fi値を書いても補間を処理する側がいないので、この端末では効かない可能性が高い。",
                "No Picasso stack found (libpicasso / jlogic). The fi values can be written, but nothing processes them, so interpolation likely will not work on this device."), 14f, sub = true))
            addView(outlinedButton(tr("今後表示しない（自動チェック停止）", "Don't show again (stop auto check)")) {
                prefs.edit().putBoolean("picassoCheck", false).apply()
                warnDismissed = true; warnCard?.visibility = View.GONE
                WatchService.push(this@MainActivity)
            })
        }
        page.addView(warnCard)
        battCard = card().apply {
            addView(sectionHeader(tr("電池最適化から除外してね", "Exclude from battery optimization")))
            addView(labelText(tr(
                "除外しないと、バックグラウンドで止められて補間が切れることがある。",
                "Without the exemption the system may stop it in the background and interpolation will cut out."), 14f, sub = true))
            addView(filledButton(tr("電池最適化を無効にする", "Disable battery optimization")) {
                requestBatteryExemption()
            })
        }
        page.addView(battCard)
        val upd = prefs.getString("updateAvailable", "") ?: ""
        if (upd.isNotEmpty()) page.addView(card().apply {
            addView(sectionHeader(tr("新しいバージョン v$upd がある（GitHub）", "New version v$upd available (GitHub)")))
            addView(filledButton(tr("新しいバージョン v$upd がある（GitHub）", "New version v$upd available (GitHub)")) {
                startActivity(Intent(Intent.ACTION_VIEW,
                    Uri.parse(prefs.getString("updateUrl", null)
                        ?: "https://github.com/kabukabu-a11y/OriginOS-MEMC/releases")))
            })
        })
        // Hero status: big numbers beside the running state
        page.addView(card().apply {
            val titleRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            heroTitle = TextView(this@MainActivity).apply {
                text = tr("停止中", "Stopped"); textSize = 24f
                typeface = Typeface.DEFAULT_BOLD; setTextColor(pal.text)
            }
            titleRow.addView(heroTitle, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            fun bigNum(label: String): TextView {
                val col = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(10), 0, dp(2), 0)
                }
                val v = TextView(this@MainActivity).apply {
                    text = "-"; textSize = 30f; typeface = Typeface.DEFAULT_BOLD
                    setTextColor(accent); gravity = Gravity.CENTER
                }
                col.addView(v)
                col.addView(TextView(this@MainActivity).apply {
                    text = label; textSize = 11f; setTextColor(pal.textSub)
                    gravity = Gravity.CENTER
                })
                titleRow.addView(col)
                return v
            }
            heroHz = bigNum("Hz")
            heroFps = bigNum("fps")
            heroTemp = bigNum("℃")
            addView(titleRow)
            statusView = TextView(this@MainActivity).apply {
                textSize = 14f; setTextColor(pal.textSub); setPadding(0, dp(4), 0, 0)
            }
            addView(statusView)
            metricsView = TextView(this@MainActivity).apply {
                textSize = 14f; setTextColor(pal.text); setPadding(0, dp(8), 0, 0)
            }
            addView(metricsView)
            toggleBtn = filledButton(tr("開始", "Start")) {
                if (WatchService.running) stopService() else startService()
            }
            addView(toggleBtn)
        })
        // Quick actions
        page.addView(card().apply {
            addView(sectionHeader(tr("クイック操作", "Quick actions")))
            addView(rowBtns(
                tonalButton(tr("自動モード再計測", "Re-measure auto")) {
                    WatchService.send(this@MainActivity, WatchService.ACTION_REMEASURE) },
                tonalButton(tr("今回だけSR切替", "Toggle SR once")) {
                    WatchService.send(this@MainActivity, WatchService.ACTION_TOGGLE_SR) },
                tonalButton(tr("今回だけHz固定切替", "Toggle Hz lock once")) {
                    WatchService.send(this@MainActivity, WatchService.ACTION_TOGGLE_HZ) }
            ))
            addView(outlinedButton(tr("前面アプリを一時的にテスト適用（60→120）", "Test-apply to foreground app (60→120)")) {
                WatchService.testForeground(this@MainActivity)
                statusView.text = WatchService.message
                toast(WatchService.message)
            })
        })
        // Manual Hz segment
        page.addView(card().apply {
            addView(sectionHeader(tr("手動Hz固定", "Manual Hz lock")))
            val hzBtns = listOf(60, 90, 120, 144, 165).map { hz ->
                compactBtn(tonalButton("$hz") {
                    prefs.edit().putInt("manualHz", hz).apply()
                    WatchService.push(this@MainActivity)
                    toast(tr("${hz}Hz固定を送信", "Sent ${hz}Hz lock"))
                })
            } + compactBtn(outlinedButton(tr("解除", "Off")) {
                prefs.edit().putInt("manualHz", 0).apply()
                WatchService.push(this@MainActivity)
                toast(tr("Hz固定を解除", "Hz lock released"))
            })
            addView(rowBtns(*hzBtns.toTypedArray()))
        })
        // Reset & play records
        page.addView(card().apply {
            addView(sectionHeader(tr("プレイ記録", "Play sessions")))
            addView(outlinedButton(tr("元に戻す（Hz固定・補間・超解像を全部解除）", "Reset (release Hz lock, interpolation and SR)")) {
                WatchService.send(this@MainActivity, WatchService.ACTION_RESET)
                toast(tr("解除した", "Reset done"))
            })
            addView(tonalButton(tr("プレイ記録をモード別に比較", "Compare play sessions by mode")) { sessionCompareDialog() })
            addView(rowBtns(
                tonalButton(tr("温度/FPS推移グラフ", "Temp/FPS graph")) { sessionGraphDialog() },
                tonalButton(tr("プレイ記録CSVをコピー", "Copy sessions CSV")) {
                    copy(sessionsCsv()); toast(tr("クリップボードにコピーした", "Copied to clipboard")) }
            ))
        })
        // Diagnostics
        page.addView(card().apply {
            addView(sectionHeader(tr("診断情報", "Diagnostics")))
            diagView = TextView(this@MainActivity).apply {
                textSize = 12f; typeface = Typeface.MONOSPACE; setTextColor(pal.text)
                background = roundBg(pal.cardAlt, 16)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setLineSpacing(0f, 1.25f)
            }
            addView(diagView)
            addView(rowBtns(
                tonalButton(tr("診断情報をコピー（Issue用）", "Copy diagnostics (for issues)")) { copyDiagnostics() },
                outlinedButton(tr("GitHubでIssueを報告", "Report an issue on GitHub")) { reportIssue() }
            ))
            addView(labelText(tr(
                "端末調査ダンプは、端末の補間まわり（Picasso・白名单・ecosystem・XPQ等）を読み取り専用で調べる。コピーしてIssueに貼るか、確認して開発者へ直接送信できる。シリアル等の個人情報は含めない。",
                "The device probe dump inspects this device's interpolation stack (Picasso, whitelists, ecosystem, XPQ, ...) read-only. Copy it into an issue, or review and send it directly to the developer. No serial numbers or personal data are included."), 13f, sub = true))
            addView(tonalButton(tr("端末調査ダンプ（補間まわりの構成）", "Device probe dump (interpolation stack)")) { deviceDump() })
            addView(tonalButton(tr("セルフテスト", "Self-test")) { selfTest() })
        })
    }

    private fun buildApps(page: LinearLayout) {
        page.addView(card().apply {
            addView(sectionHeader(tr("対象アプリ", "Target apps")))
            addView(filledButton(tr("アプリを追加", "Add app")) { pickApp() })
            addView(tonalButton(tr("プリセットを追加（人気ゲーム）", "Add presets (popular games)")) { addPresets() })
            addView(labelText(tr(
                "原神 / ゼンゼロ / スターレイル / 鳴潮 / 学マス / 白銀の城 / アークナイツ / ブルアカ / ウマ娘 / FGO / モンスト / ブロスタ / クラロワ / PUBG / CoD Mobile など人気ゲーム52件。インストール済みのものだけ追加する。",
                "Genshin, Zenless Zone Zero, Honkai: Star Rail, Wuthering Waves, Gakuen Idolmaster, Silver Palace, Arknights, Blue Archive, Uma Musume, FGO, Monster Strike, Brawl Stars, Clash Royale, PUBG, CoD Mobile and 52 popular games in total. Only installed games are added."), 13f, sub = true))
        })
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(listBox)
    }

    private fun buildDisplay(page: LinearLayout) {
        page.addView(card().apply {
            addView(sectionHeader(tr("オーバーレイ", "Overlay")))
            addView(switchRow("overlay", false, tr("FPSオーバーレイ表示", "FPS overlay"), push = false) { v ->
                if (v && !Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                }
            })
            addView(switchRow("overlayOnlySelected", true, tr("オーバーレイ: 選択したアプリでのみ表示", "Overlay: only in selected apps")))
            addView(switchRow("island", true, tr("ピル表示（補間の開始時に一瞬表示）", "Pill when interpolation starts"), push = false))
        })
        page.addView(card().apply {
            addView(sectionHeader(tr("表示項目", "Overlay items")))
            for ((key, label) in listOf(
                "showFps" to tr("オーバーレイ: FPS表示", "Overlay: FPS"),
                "showCpuTemp" to tr("オーバーレイ: CPU温度", "Overlay: CPU temp"),
                "showGpuTemp" to tr("オーバーレイ: GPU温度", "Overlay: GPU temp"),
                "showBattTemp" to tr("オーバーレイ: 電池温度", "Overlay: battery temp"),
                "showHz" to tr("オーバーレイ: リフレッシュレート", "Overlay: refresh rate")
            )) addView(switchRow(key, true, label, push = false))
        })
        page.addView(card().apply {
            addView(sectionHeader(tr("オーバーレイ", "Overlay")))
            adjustBtn = tonalButton(tr("オーバーレイ位置調整", "Adjust overlay position")) {}
            val btn = adjustBtn!!
            fun label() {
                btn.text = if (WatchService.overlayAdjust)
                    tr("位置調整中（ドラッグで移動・もう一度押すと終了）", "Adjusting position (drag to move, tap again to finish)")
                else tr("オーバーレイ位置調整", "Adjust overlay position")
            }
            label()
            btn.setOnClickListener {
                if (!WatchService.running) {
                    toast(tr("先に開始してShizukuに接続してね", "Start first so Shizuku is connected"))
                    return@setOnClickListener
                }
                val on = !WatchService.overlayAdjust
                if (on) prefs.edit().putBoolean("overlay", true).apply()
                WatchService.sendAdjust(this@MainActivity, on)
                label()
            }
            addView(btn)
            val ovLabel = labelText("")
            fun ovText() { ovLabel.text = tr("オーバーレイ文字サイズ: ", "Overlay text size: ") + prefs.getInt("overlaySize", 13) +
                " / " + tr("背景の濃さ: ", "Background opacity: ") + prefs.getInt("overlayAlpha", 40) + "%" }
            ovText(); addView(ovLabel)
            addView(SeekBar(this@MainActivity).apply {
                progressTintList = ColorStateList.valueOf(accent)
                thumbTintList = ColorStateList.valueOf(accent)
                progressBackgroundTintList = ColorStateList.valueOf(alpha(pal.outline, 140))
                max = 12; progress = prefs.getInt("overlaySize", 13) - 10
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, pr: Int, fromUser: Boolean) {
                        prefs.edit().putInt("overlaySize", 10 + pr).apply(); ovText()
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            })
            addView(SeekBar(this@MainActivity).apply {
                progressTintList = ColorStateList.valueOf(accent)
                thumbTintList = ColorStateList.valueOf(accent)
                progressBackgroundTintList = ColorStateList.valueOf(alpha(pal.outline, 140))
                max = 10; progress = prefs.getInt("overlayAlpha", 40) / 10
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, pr: Int, fromUser: Boolean) {
                        prefs.edit().putInt("overlayAlpha", pr * 10).apply(); ovText()
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            })
        })
    }

    private fun buildSettings(page: LinearLayout) {
        page.addView(card().apply {
            addView(sectionHeader(tr("補間・画質", "Interpolation & quality")))
            addView(switchRow("hzLock", false,
                tr("補間中はリフレッシュレートも固定（vivo HiHz統合）", "Lock refresh rate during interpolation (vivo HiHz built in)")))
            // Hz auto-avoid memory must be clearable, or an avoided game
            // could never get its Hz lock back.
            val hzAvoidBtn = outlinedButton("") {}
            fun hzAvoidLabel() {
                val n = prefs.all.keys.count { it.startsWith("hzAvoid_") }
                hzAvoidBtn.text = tr("Hz固定の自動回避をリセット", "Reset Hz lock auto-avoid") +
                    if (n > 0) " ($n)" else ""
            }
            hzAvoidLabel()
            hzAvoidBtn.setOnClickListener {
                val ed = prefs.edit().remove("hzAvoidSeenAt")
                for (k in prefs.all.keys) if (k.startsWith("hzAvoid_")) ed.remove(k)
                ed.apply(); hzAvoidLabel()
                WatchService.push(this@MainActivity)
                toast(tr("Hz固定の自動回避をリセットした", "Hz lock auto-avoid reset"))
            }
            addView(hzAvoidBtn)
            addView(switchRow("sr", false, tr("超解像（SR）もON（アプリ別設定が優先）", "Also turn on super resolution (per-app setting wins)")))
            addView(switchRow("rtForce", false,
                tr("レイトレ強制（実験的・効く保証なし）", "Force ray tracing (Experimental, may not work)")))
            addView(labelText(tr(
                "実験的: 対象アプリをレイトレ白名单（light_track / XPQ）へ追加して強制適用を試みる。元の値は保存し、停止時に必ず戻す。実機で効くかは未検証。",
                "Experimental: adds the target app to the ray-tracing whitelist (light_track / XPQ) and tries to force it on. Original values are saved and always restored on stop. Unverified on real hardware."), 13f, sub = true))
            addView(switchRow("ecoRewrite", true,
                tr("ecosystemのswitchStateを3に書き換える（補間が戻される端末向け）",
                    "Rewrite ecosystem switchState to 3 (for devices that reset interpolation)")))
            addView(switchRow("hzAutoDetect", true,
                tr("画面リフレッシュレートを自動判別（パネル最大Hzに合わせる）",
                    "Auto-detect panel refresh rate (cap to panel max Hz)")))
            addView(switchRow("picassoCheck", true,
                tr("起動時にPicassoスタックを確認（対応可否チェック）",
                    "Check Picasso stack at startup (compatibility check)")))
            addView(switchRow("rootMode", false,
                tr("rootモード（Shizukuなしでsuで動かす）", "Root mode (run via su, no Shizuku)"), push = false))
            val profLabel = labelText("")
            fun profText() {
                profLabel.text = tr("プロファイル: ", "Profile: ") + when (Config.profile(this@MainActivity)) {
                    1 -> tr("自宅（高画質・上限120fps）", "Home (quality, cap 120fps)")
                    2 -> tr("外出（省電力・上限90fps）", "Out (power saving, cap 90fps)")
                    else -> tr("通常", "Normal")
                }
            }
            profText(); addView(profLabel)
            addView(rowBtns(*listOf(0 to tr("通常", "Normal"), 1 to tr("自宅", "Home"), 2 to tr("外出", "Out")).map { (idx, label) ->
                tonalButton(label) {
                    Config.switchProfile(this@MainActivity, idx); profText()
                    WatchService.push(this@MainActivity); recreate()
                }
            }.toTypedArray()))
            val notifBtn = outlinedButton("") {}
            fun notifLabel() {
                notifBtn.text = tr("通知の3つ目のボタン: ", "3rd notification button: ") +
                    if (prefs.getString("notifThird", "sr") == "hz")
                        tr("今回だけHz固定切替", "Toggle Hz lock once")
                    else tr("今回だけSR切替", "Toggle SR once")
            }
            notifLabel()
            notifBtn.setOnClickListener {
                val next = if (prefs.getString("notifThird", "sr") == "hz") "sr" else "hz"
                prefs.edit().putString("notifThird", next).apply(); notifLabel()
            }
            addView(notifBtn)
        })
        page.addView(card().apply {
            addView(sectionHeader(tr("温度・バッテリー保護", "Thermal & battery protection")))
            val hotLabel = labelText("")
            fun hotText() { hotLabel.text = tr("高温停止: ", "Thermal stop: ") + "${prefs.getInt("hot", 450) / 10}℃ / " + hotSourceLabel(prefs.getString("hotSource", "battery")!!) }
            hotText(); addView(hotLabel)
            addView(SeekBar(this@MainActivity).apply {
                progressTintList = ColorStateList.valueOf(accent)
                thumbTintList = ColorStateList.valueOf(accent)
                progressBackgroundTintList = ColorStateList.valueOf(alpha(pal.outline, 140))
                max = 10
                progress = prefs.getInt("hot", 450) / 10 - 40
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, pr: Int, fromUser: Boolean) {
                        prefs.edit().putInt("hot", (40 + pr) * 10).apply(); hotText()
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) { WatchService.push(this@MainActivity) }
                })
            })
            addView(outlinedButton(tr("高温停止に使う温度を選ぶ", "Choose which temperature to watch")) {
                val keys = listOf("battery", "cpu", "gpu", "max")
                rowDialog(tr("高温停止に使う温度を選ぶ", "Choose which temperature to watch"),
                    keys.map { hotSourceLabel(it) to
                        if (it == prefs.getString("hotSource", "battery")) "✓" else "" }) { i ->
                    prefs.edit().putString("hotSource", keys[i]).apply(); hotText(); WatchService.push(this@MainActivity)
                }
            })
            addView(switchRow("gradualThrottle", false,
                tr("高温時は段階的にモードを下げる（60→120→45→90→30→60）",
                    "Lower the mode step by step when hot (60→120→45→90→30→60)")))
            val guardBtn = outlinedButton("") {}
            fun guardLabel() {
                val v = prefs.getInt("hotGuard", 0)
                guardBtn.text = tr("高温停止ガード: ", "Hot-stop guard: ") +
                    if (v == 0) tr("なし", "off") else tr("${v}回で再開しない", "stop resuming after $v")
            }
            guardLabel()
            guardBtn.setOnClickListener {
                choose(listOf(0, 2, 3, 5),
                    { if (it == 0) tr("なし", "off") else tr("${it}回で再開しない", "stop resuming after $it") }) {
                    prefs.edit().putInt("hotGuard", it).apply(); guardLabel(); WatchService.push(this@MainActivity)
                }
            }
            addView(guardBtn)
            addView(switchRow("chargingOnly", false, tr("充電中だけ補間する", "Interpolate only while charging")))
            val battLabel = labelText("")
            fun battText() {
                val v = prefs.getInt("battStop", 0)
                battLabel.text = tr("電池残量で停止: ", "Stop at battery level: ") +
                    (if (v == 0) tr("なし", "off") else "$v%")
            }
            battText(); addView(battLabel)
            addView(SeekBar(this@MainActivity).apply {
                progressTintList = ColorStateList.valueOf(accent)
                thumbTintList = ColorStateList.valueOf(accent)
                progressBackgroundTintList = ColorStateList.valueOf(alpha(pal.outline, 140))
                max = 10; progress = prefs.getInt("battStop", 0) / 5
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, pr: Int, fromUser: Boolean) {
                        prefs.edit().putInt("battStop", pr * 5).apply(); battText()
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) { WatchService.push(this@MainActivity) }
                })
            })
            addView(switchRow("sessionFps", false,
                tr("プレイ記録に平均FPSを記録（計測負荷あり）", "Record average FPS in play sessions (adds measurement load)")))
        })
        page.addView(card().apply {
            addView(sectionHeader(tr("起動・検出", "Startup & detection")))
            addView(switchRow("autoStart", false, tr("自動開始（起動時・アプリを開いた時）", "Start automatically (boot / app open)")))
            addView(labelText(tr("自動起動を許可しておくと、再起動後やタスクキル後も復帰しやすくなる",
                "Allowing auto-start helps it come back after a reboot or task kill"), 14f, sub = true))
            addView(buildChecklist())
            addView(tonalButton(tr("バックグラウンド自動動作をオン（Shizuku）", "Allow background run (Shizuku)")) { enableBackground() })
            val detectBtn = outlinedButton("") {}
            fun detectLabel() {
                detectBtn.text = tr("前面アプリ検出方式: ", "Foreground detection: ") +
                    detectModeLabel(prefs.getString("detectMode", "shizuku") ?: "shizuku")
            }
            detectLabel()
            detectBtn.setOnClickListener {
                val modes = listOf("shizuku", "accessibility", "auto")
                rowDialog(tr("前面アプリ検出方式", "Foreground detection method"),
                    modes.map { detectModeLabel(it) to
                        if (it == (prefs.getString("detectMode", "shizuku") ?: "shizuku")) "✓" else "" }) { i ->
                    prefs.edit().putString("detectMode", modes[i]).apply()
                    detectLabel()
                    WatchService.push(this@MainActivity)
                }
            }
            addView(detectBtn)
            addView(labelText(tr(
                "ユーザー補助を有効にするとPayPayなど一部アプリが動かなくなることがあるため、Shizuku検出（推奨）が既定。Shizuku検出はdumpsysポーリングで少し遅れる。ユーザー補助は即時だが、対象アプリ側で問題が出たらShizukuへ切り替えてね。",
                "Enabling accessibility can break some apps such as PayPay, so Shizuku detection (recommended) is the default. Shizuku detection polls dumpsys and reacts a little slower. Accessibility is instant, but switch to Shizuku if an app misbehaves."), 13f, sub = true))
            addView(tonalButton(tr("前面アプリ検出をオン（ユーザー補助・Shizuku）", "Turn on app detection (accessibility, Shizuku)")) { enableAccessibility() })
        })
        page.addView(buildBgCard())
        page.addView(card().apply {
            addView(sectionHeader(tr("表示言語", "Display language")))
            val langBtn = outlinedButton("") {}
            fun langLabel() {
                langBtn.text = tr("表示言語: ", "Display language: ") + langName(prefs.getString("appLang", "system") ?: "system")
            }
            langLabel()
            langBtn.setOnClickListener {
                val codes = listOf("system", "ja", "en", "zh", "id", "hi", "pt", "es", "ru")
                rowDialog(tr("表示言語", "Display language"),
                    codes.map { langName(it) to if (it == (prefs.getString("appLang", "system") ?: "system")) "✓" else "" }) { i ->
                    prefs.edit().putString("appLang", codes[i]).apply()
                    Config.applyLang(this@MainActivity)
                    recreate()
                }
            }
            addView(langBtn)
        })
        page.addView(card().apply {
            addView(sectionHeader(tr("データ管理・クレジット", "Data & credits")))
            addView(rowBtns(
                tonalButton(tr("設定を書き出し", "Export settings")) {
                    copy(Config.export(this@MainActivity)); toast(tr("クリップボードにコピーした", "Copied to clipboard")) },
                tonalButton(tr("設定を読み込み", "Import settings")) { importDialog() }
            ))
            if ((prefs.getString("apiToken", "") ?: "").isEmpty())
                prefs.edit().putString("apiToken", newToken()).apply()
            val tokenLabel = labelText("", 13f)
            fun tokenText() {
                tokenLabel.text = tr("Intent APIトークン: ", "Intent API token: ") + prefs.getString("apiToken", "")
            }
            tokenText(); addView(tokenLabel)
            addView(rowBtns(
                tonalButton(tr("トークンをコピー", "Copy token")) {
                    copy(prefs.getString("apiToken", "") ?: ""); toast(tr("クリップボードにコピーした", "Copied to clipboard")) },
                outlinedButton(tr("トークンを再生成", "Regenerate token")) {
                    prefs.edit().putString("apiToken", newToken()).apply(); tokenText() }
            ))
            addView(labelText(tr("フレーム補間とFPS/温度読み取りの仕組みは SolCube（HerrKaizer）由来です。",
                "Frame interpolation and FPS/temperature reading are based on SolCube by HerrKaizer."), 13f, sub = true))
            addView(tonalButton(tr("セットアップをもう一度表示", "Show setup again")) {
                (window.decorView as? ViewGroup)?.let { showSetup(it) }
            })
            addView(outlinedButton("SolCube (GitHub)") {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/HerrKaizer/SolCube")))
            })
            addView(labelText(tr(
                "バックグラウンド／タスクキルのコマンド仕様は cameleonnbss/originos-toolkit（MIT License, Copyright (c) 2026 cameleonnbss）由来です。",
                "Background / task-kill command specs are based on cameleonnbss/originos-toolkit (MIT License, Copyright (c) 2026 cameleonnbss)."), 13f, sub = true))
            addView(outlinedButton("originos-toolkit (GitHub)") {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/cameleonnbss/originos-toolkit")))
            })
            addView(labelText(tr("作者の他のアプリ", "More by the author"), 13f, sub = true))
            addView(rowBtns(
                outlinedButton("Hiraku") {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/kabukabu-a11y/hiraku"))) },
                outlinedButton("SecondScreen-Next") {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/kabukabu-a11y/SecondScreen-Next"))) }
            ))
            addView(rowBtns(
                outlinedButton("ColorKeys") {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/kabukabu-a11y/ColorKeys"))) },
                outlinedButton("Force TV Patches") {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/kabukabu-a11y/force-tv-patches"))) }
            ))
        })
    }

    /** Background / task-kill tweaks (command specs from
     *  cameleonnbss/originos-toolkit, MIT; see Config). Toggles apply /
     *  revert through the existing Shizuku/root shell and read the live
     *  value back; one-shot actions ask first. While the shell service
     *  is disconnected nothing runs and the card says so. */
    private fun buildBgCard(): LinearLayout {
        val c = card()
        c.addView(sectionHeader(tr("バックグラウンド／タスクキル", "Background / task kill")))
        c.addView(labelText(tr(
            "OriginOSのメモリキラー対策などの調整。Shizuku（またはroot）接続中だけ実行でき、未接続時は実行しない。",
            "Tweaks against OriginOS's aggressive background killing. They run only while Shizuku (or root) is connected; nothing runs while disconnected."), 13f, sub = true))
        val connLabel = labelText("", 13f, sub = true)
        c.addView(connLabel)

        var suppress = false
        var readDone = false
        var reading = false
        // (switch, valueLabel, prefKey, readKey, isOn) per toggle, for read-back sync.
        data class BgToggle(val sw: Switch, val value: TextView, val prefKey: String,
                            val readKey: String, val isOn: (String?) -> Boolean,
                            val valueText: (String?) -> String)
        val toggles = mutableListOf<BgToggle>()

        fun valueLine(raw: String?): String = tr("現在値: ", "Current: ") + when {
            raw == null -> tr("未確認", "unknown")
            raw.isEmpty() || raw == "null" -> tr("未設定（既定）", "unset (default)")
            else -> raw
        }
        fun connText() {
            connLabel.text = if (WatchService.service != null)
                tr("Shizuku接続中。現在値を表示中。", "Shizuku connected. Showing live values.")
            else tr("Shizuku未接続（先に開始して接続してね）。未接続時は実行しない。",
                "Shizuku not connected (start first to connect). Nothing runs while disconnected.")
        }
        fun syncFrom(out: String) {
            for (t in toggles) {
                val raw = Config.parseBgValue(out, t.readKey)
                t.value.text = valueLine(raw)
                suppress = true
                t.sw.isChecked = t.isOn(raw)
                suppress = false
                prefs.edit().putBoolean(t.prefKey, t.sw.isChecked).apply()
            }
        }
        fun readNow() {
            val s = WatchService.service ?: run { connText(); return }
            if (reading) return
            reading = true
            Thread {
                val out = try { s.shell(Config.bgReadCmd()) } catch (_: Exception) { "" }
                handler.post {
                    reading = false
                    if (out.isNotBlank()) { readDone = true; syncFrom(out) }
                    connText()
                }
            }.start()
        }

        fun addToggle(label: String, desc: String, prefKey: String, readKey: String,
                      onCmd: String, offCmd: String, isOn: (String?) -> Boolean) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            row.addView(TextView(this).apply {
                text = label; textSize = 15f; setTextColor(pal.text)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val sw = Switch(this).apply {
                thumbTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(pal.onPrimary, pal.card))
                trackTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(accent, alpha(pal.outline, 160)))
                isChecked = prefs.getBoolean(prefKey, false)
            }
            row.addView(sw)
            c.addView(row)
            c.addView(labelText(desc, 13f, sub = true))
            val value = labelText(valueLine(null), 13f, sub = true)
            c.addView(value)
            val t = BgToggle(sw, value, prefKey, readKey, isOn) { valueLine(it) }
            toggles.add(t)
            sw.setOnCheckedChangeListener { _, v ->
                if (suppress) return@setOnCheckedChangeListener
                val s = WatchService.service
                if (s == null) {
                    suppress = true; sw.isChecked = !v; suppress = false
                    connText()
                    toast(tr("Shizuku未接続のため実行しない。先に開始して接続してね",
                        "Shizuku is not connected, so nothing was run. Start first to connect"))
                    return@setOnCheckedChangeListener
                }
                sw.isEnabled = false
                Thread {
                    val out = try {
                        s.shell((if (v) onCmd else offCmd) + "; " + Config.bgReadCmd())
                    } catch (_: Exception) { "" }
                    handler.post {
                        sw.isEnabled = true
                        val raw = Config.parseBgValue(out, readKey)
                        if (raw == null) {
                            suppress = true; sw.isChecked = !v; suppress = false
                            toast(tr("実行できなかった（Shizuku接続を確認してね）",
                                "Could not run it (check the Shizuku connection)"))
                        } else {
                            readDone = true
                            syncFrom(out)
                            if (t.isOn(raw) == v)
                                toast(if (v) tr("適用した", "Applied")
                                      else tr("元に戻した", "Reverted"))
                            else
                                toast(tr("反映されなかった。現在値を確認してね",
                                    "It did not take effect. Check the current value"))
                        }
                        connText()
                    }
                }.start()
            }
        }

        addToggle(
            tr("キャッシュプロセス上限を64に（メモリキラー対策）",
                "Raise cached-process limit to 64 (anti task-kill)"),
            tr("max_cached_processesを64にする。OriginOSがバックグラウンドのアプリを落としにくくなる。反映には再起動が必要。OFFで設定を削除して既定に戻す。",
                "Sets max_cached_processes to 64 so OriginOS kills background apps less aggressively. Needs a reboot to take effect. Turning it off deletes the setting, back to default."),
            "bgMaxCached", "max_cached",
            Config.BG_MAX_CACHED_ON, Config.BG_MAX_CACHED_OFF) { Config.bgMaxCachedOn(it) }
        addToggle(
            tr("アプリスタンバイを有効化", "Enable app standby"),
            tr("app_standby_enabledを1にする。使っていないアプリをスタンバイに回して電池を節約する。OFFで0に戻す。",
                "Sets app_standby_enabled to 1, putting unused apps into standby to save battery. Turning it off sets it back to 0."),
            "bgAppStandby", "app_standby",
            Config.BG_APP_STANDBY_ON, Config.BG_APP_STANDBY_OFF) { Config.bgAppStandbyOn(it) }

        fun confirmRun(title: String, warning: String, cmd: String, doneMsg: String) {
            val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            body.addView(labelText(warning, 14f, sub = true))
            sheet(title, body, listOf(
                tr("キャンセル", "Cancel") to { d: Dialog -> d.dismiss() },
                tr("実行する", "Run") to { d: Dialog ->
                    d.dismiss()
                    val s = WatchService.service
                    if (s == null) {
                        connText()
                        toast(tr("Shizuku未接続のため実行しない。先に開始して接続してね",
                            "Shizuku is not connected, so nothing was run. Start first to connect"))
                    } else Thread {
                        try { s.shell("$cmd; echo done") } catch (_: Exception) {}
                        handler.post { toast(doneMsg) }
                    }.start()
                }))
        }
        c.addView(tonalButton(tr("バックグラウンドのアプリを全部終了（am kill-all）",
            "Kill all background apps (am kill-all)")) {
            confirmRun(
                tr("バックグラウンドのアプリを全部終了", "Kill all background apps"),
                tr("警告: バックグラウンドで動いているアプリを今すぐ全部終了する。未保存の作業が消えたり、通知が止まったりすることがある。取り消せない（一回限り）。",
                    "Warning: this immediately kills every app running in the background. Unsaved work may be lost and notifications may stop. This cannot be undone (one-shot)."),
                Config.BG_KILL_ALL,
                tr("バックグラウンドのアプリを終了した", "Background apps killed"))
        })
        c.addView(tonalButton(tr("Dozeを強制アイドル（実験的）",
            "Force Doze idle (experimental)")) {
            confirmRun(
                tr("Dozeを強制アイドル", "Force Doze idle"),
                tr("警告（実験的）: 端末を強制的にDoze（アイドル）状態へ入れる。通知や同期が遅れることがある。画面を点ける・充電するなどの通常操作で戻る想定だが、機種により効かない場合がある（一回限り）。",
                    "Warning (experimental): forces the device into Doze idle. Notifications and sync may be delayed. Normal use such as turning the screen on or charging should bring it back, but it may not work on every device (one-shot)."),
                Config.BG_FORCE_IDLE,
                tr("Doze強制アイドルを実行した", "Force-idle run"))
        })
        c.addView(labelText(tr(
            "コマンド仕様は cameleonnbss/originos-toolkit（MIT License）由来。",
            "Command specs based on cameleonnbss/originos-toolkit (MIT License)."), 12f, sub = true))

        connText()
        readNow()
        // The shell service usually connects after this card is built;
        // pick the live values up once it appears (checked by the 1s
        // refresh loop, shell read runs only until it succeeds once).
        checklistRefresh.add {
            connText()
            if (!readDone && WatchService.service != null) readNow()
            if (WatchService.service == null) readDone = false
        }
        return c
    }

    override fun onResume() {
        super.onResume()
        WatchService.diagVisible = true
        handler.post(refresh)
    }

    override fun onPause() {
        if (WatchService.overlayAdjust) {
            WatchService.sendAdjust(this, false)
            adjustBtn?.text = tr("オーバーレイ位置調整", "Adjust overlay position")
        }
        WatchService.diagVisible = false
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    private val refresh = object : Runnable {
        override fun run() {
            diagView.text = diagText()
            val running = WatchService.running
            toggleBtn.text = if (running) tr("停止", "Stop") else tr("開始", "Start")
            heroTitle.text = if (running) tr("稼働中", "Running") else tr("停止中", "Stopped")
            val o = WatchService.status
            val sub = when {
                WatchService.message.isNotEmpty() -> WatchService.message
                WatchService.rootMode(this@MainActivity) -> "root"
                Shizuku.pingBinder() -> "Shizuku: " + tr("起動中", "running")
                else -> "Shizuku: " + tr("停止", "stopped")
            }
            statusView.text = sub
            if (o != null) {
                heroHz.text = o.optInt("hz").toString()
                val fps = o.optInt("fps", -1); val fpsOut = o.optInt("fpsOut", -1)
                heroFps.text = when {
                    fps < 0 -> "-"
                    o.optInt("pid") != 0 && o.optInt("src") > 0 && fpsOut > fps -> "$fps→$fpsOut"
                    else -> fps.toString()
                }
                heroFps.textSize = if (heroFps.text.length > 4) 22f else 30f
                heroTemp.text = (o.optInt("battery") / 10).toString()
            }
            metricsView.text = if (o == null) "" else buildString {
                val game = o.optString("game")
                if (o.optInt("pid") != 0 && game.isNotEmpty()) {
                    append(entries.firstOrNull { it.pkg == game }?.label ?: game)
                    append("  ").append(o.optInt("src")).append("→").append(o.optInt("dst"))
                    append("  ")
                }
                append(tr("電池 ", "Battery ")).append(o.optInt("battLevel")).append("%")
                if (o.optBoolean("charging")) append(tr("（充電中）", " (charging)"))
            }
            battCard?.visibility = if (batteryExempt()) View.GONE else View.VISIBLE
            checklistRefresh.forEach { try { it() } catch (_: Exception) {} }
            warnCard?.visibility = if (!warnDismissed && o != null &&
                o.optBoolean("picassoChecked") && !o.optBoolean("picassoOk") &&
                prefs.getBoolean("picassoCheck", true)) View.VISIBLE else View.GONE
            handler.postDelayed(this, 1000)
        }
    }

    private fun render() {
        listBox.removeAllViews()
        for (e in entries) {
            val row = card()
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val icon = ImageView(this).apply {
                background = roundBg(pal.cardAlt, 14)
                clipToOutline = true
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            try { icon.setImageDrawable(packageManager.getApplicationIcon(e.pkg)) } catch (_: Exception) {}
            top.addView(icon, LinearLayout.LayoutParams(dp(44), dp(44)))
            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0)
            }
            texts.addView(TextView(this).apply {
                text = e.label; textSize = 16f; typeface = Typeface.DEFAULT_BOLD
                setTextColor(pal.text); maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            val badges = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            badges.addView(badge(Config.modeLabel(e.src, e.dst)))
            val extra = buildList {
                if (e.hz > 0) add(tr("${e.hz}Hz固定", "${e.hz}Hz lock"))
                if (e.sr == 1) add(tr("超解像ON", "SR on")) else if (e.sr == 0) add(tr("超解像OFF", "SR off"))
                if (e.hot > 0) add(tr("${e.hot / 10}℃で停止", "stop at ${e.hot / 10}℃"))
                if (e.autoDelay > 0) add(tr("自動計測まで${e.autoDelay}秒待ち", "auto measure after ${e.autoDelay}s"))
                if (e.delay > 0) add(tr("起動後${e.delay}秒待ち", "start after ${e.delay}s"))
                if (e.battDst > 0) add(tr("電池少: ${e.battSrc}→${e.battDst}", "low battery: ${e.battSrc}→${e.battDst}"))
                if (e.chargeDst > 0) add(tr("充電中: ${e.chargeSrc}→${e.chargeDst}", "charging: ${e.chargeSrc}→${e.chargeDst}"))
            }
            // Whitelist / alias badge (shared with the app picker).
            whitelistBadge(e.pkg)?.let { badges.addView(badge(it)) }
            extra.forEach { badges.addView(badge(it)) }
            texts.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(badges)
            })
            top.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            texts.setOnClickListener {
                packageManager.getLaunchIntentForPackage(e.pkg)?.let { startActivity(it) }
            }
            row.addView(top)
            row.addView(rowBtns(
                tonalButton(tr("モード", "Mode")) { pickMode(e) },
                tonalButton(tr("詳細", "More")) { pickDetail(e) },
                outlinedButton(tr("削除", "Remove")) { entries.remove(e); changed() }
            ))
            listBox.addView(row)
        }
        if (entries.isEmpty()) {
            listBox.addView(card().apply {
                addView(labelText(tr("「アプリを追加」から対象を選んでね", "Add an app to get started"), 15f, sub = true))
            })
        }
    }

    private fun hotSourceLabel(k: String) = when (k) {
        "cpu" -> tr("CPU温度", "CPU temp")
        "gpu" -> tr("GPU温度", "GPU temp")
        "max" -> tr("一番高い温度", "Highest of all")
        else -> tr("電池温度", "Battery temp")
    }

    private fun diagText(): String {
        val sb = StringBuilder()
        val st0 = WatchService.status
        sb.append(tr("現在のHz: ", "Current Hz: ")).append(st0?.optInt("hz") ?: 0).append("\n")
        if (WatchService.rootMode(this)) {
            sb.append("root: ").append(
                if (WatchService.running && WatchService.service != null) tr("稼働中", "Running")
                else if (WatchService.running) tr("接続中", "Connecting")
                else tr("停止", "stopped")).append("\n")
        } else {
            sb.append("Shizuku: ").append(if (Shizuku.pingBinder()) tr("起動中", "running") else tr("停止", "stopped")).append("\n")
        }
        sb.append(tr("電池最適化: ", "Battery optimization: "))
            .append(if (batteryExempt()) tr("除外済み", "exempt") else tr("対象（除外してね）", "restricted (please exempt)"))
            .append("\n")
        val ka = prefs.getString("keepAliveResult", "") ?: ""
        if (ka.isNotEmpty()) sb.append(ka).append("\n")
        val o = WatchService.status
        sb.append(tr("前面アプリ検出: ", "App detection: "))
            .append(detectModeLabel(prefs.getString("detectMode", "shizuku") ?: "shizuku"))
            .append(" / ").append(o?.optString("fgSource")?.ifEmpty { "-" } ?: "-")
            .append(" / ").append(tr("ユーザー補助", "accessibility")).append(": ")
            .append(if (AppSwitchService.instance != null) tr("オン", "on") else tr("オフ", "off"))
            .append("\n")
        if (o == null) {
            sb.append(tr("補間サービス: 未接続", "Interpolation service: not connected"))
            return sb.toString()
        }
        sb.append(tr("対象: ", "Target: ")).append(o.optString("game")).append(" pid=").append(o.optInt("pid"))
        if (o.optBoolean("autoPending")) sb.append(tr(" 自動: 計測中", " auto: measuring"))
        else sb.append(" ").append(o.optInt("src")).append("→").append(o.optInt("dst"))
        if (o.optBoolean("auto")) sb.append(tr("（自動）", " (auto)"))
        sb.append("\nfi=").append(o.optString("fi"))
        sb.append("\ngpu=").append(o.optString("gpu"))
        sb.append("\n").append(tr("電池温度: ", "Battery: ")).append(o.optInt("battery") / 10.0).append("℃")
        val cpuT = o.optInt("cpuTemp", -1); val gpuT = o.optInt("gpuTemp", -1)
        if (cpuT > 0) sb.append(" CPU: ").append(cpuT).append("℃")
        if (gpuT > 0) sb.append(" GPU: ").append(gpuT).append("℃")
        val fps = o.optInt("fps", -1)
        if (fps >= 0) {
            sb.append("\nFPS: ").append(fps)
            val fpsOut = o.optInt("fpsOut", -1)
            if (fpsOut > 0) sb.append("→").append(fpsOut)
            // Raw SF global present rate / panel refresh config: MEMC
            // inserts after SurfaceFlinger, so these are pre-MEMC
            // diagnostics, not the interpolated output above.
            val fpsGlobal = o.optInt("fpsGlobal", -1)
            if (fpsGlobal >= 0) sb.append(" (SF global ").append(fpsGlobal).append(")")
            val refreshHz = o.optInt("refreshHz", -1)
            if (refreshHz > 0) sb.append(" refresh ").append(refreshHz).append("Hz")
        }
        val pr = o.optString("pauseReason")
        if (pr.isNotEmpty()) sb.append("\n").append(when (pr) {
            "battery" -> tr("電池条件で停止中", "Paused (battery condition)")
            "hot" -> tr("高温停止中", "Paused (hot)")
            "hotGuard" -> tr("高温停止（再開しない）", "Hot stop (no resume)")
            else -> pr
        })
        if (o.optBoolean("compatMaybe")) sb.append("\n").append(tr("非対応端末の可能性（rmsが見つからない）", "Possibly unsupported device (no rms found)"))
        if (!o.optBoolean("hasFiKey", true)) sb.append("\n").append(tr(
            "gamecube_frame_interpolationキーがまだない（GameCubeの補間を一度使うと作られる）",
            "No gamecube_frame_interpolation key yet (created after using GameCube interpolation once)"))
        val ph = o.optInt("panelHz")
        if (ph > 0) sb.append("\n").append(tr("パネル最大Hz: ", "Panel max Hz: ")).append(ph)
            .append(if (o.optBoolean("hzAutoDetect", true)) tr("（自動判別オン）", " (auto-detect on)")
                    else tr("（自動判別オフ）", " (auto-detect off)"))
        if (o.optBoolean("picassoChecked")) sb.append("\nPicasso: ")
            .append(if (o.optBoolean("picassoOk")) tr("あり", "present") else tr("なし", "missing"))
        val eco = o.optInt("ecoState", -999)
        if (eco > -999) sb.append("\n").append(tr("ecosystem switchState: ", "Ecosystem switchState: "))
            .append(eco).append(" (").append(o.optString("ecoNs")).append(")")
        val sv = o.optString("settingsVia")
        if (sv.isNotEmpty()) sb.append("\n").append(tr("設定読み取り: ", "Settings read via: ")).append(sv)
        val cc = o.optInt("conflictCount")
        if (cc > 0) sb.append("\n").append(tr("競合による上書き回数: ", "Conflict overwrites: ")).append(cc)
        val ce = o.optString("configError")
        if (ce.isNotEmpty()) sb.append("\n").append(tr("設定エラー: ", "Config error: ")).append(ce)
        if (o.optBoolean("throttled")) sb.append("\n").append(tr("高温のためモードを下げている", "Mode lowered due to heat"))
        sb.append("\n").append(tr("電池: ", "Battery: ")).append(o.optInt("battLevel")).append("%")
        if (o.optBoolean("charging")) sb.append(tr("（充電中）", " (charging)"))
        sb.append("\nmemc_effective=").append(o.optString("memcEffective"))
        if (o.optBoolean("rtForce")) sb.append("\n").append(tr("レイトレ強制（実験的）: ", "Force ray tracing (Experimental): "))
            .append(if (o.optBoolean("rtApplied")) tr("適用中", "applied") else tr("未適用", "not applied"))
            .append(" xpq_value=").append(o.optString("xpqValue"))
        if (o.optBoolean("officialLoaded")) sb.append("\n").append(tr("白名单件数: ", "Whitelist entries: "))
            .append(o.optInt("officialCount"))
        if (o.optBoolean("official")) sb.append("\n").append(tr("公式対応リスト: あり", "Official list: yes"))
        if (o.optBoolean("maybeIneffective")) sb.append("\n").append(tr(
            "補間が効いていない可能性（出力が入力とほぼ同じ。表示チップ側で効いていて数えられない場合もある。別のカメラのスローモーションで画面を撮ると確認できる）",
            "Interpolation may not be taking effect (output is about the same as input; it may also be working in the display chip where it cannot be counted. Filming the screen in slow motion with another camera can confirm it)"))
        val hist = o.optString("overwriteHistory")
        if (hist.isNotEmpty()) sb.append("\n").append(tr("上書き履歴:", "Overwrite history:")).append("\n").append(hist)
        val sessions = try { org.json.JSONArray(prefs.getString("sessions", "[]")) } catch (_: Exception) { org.json.JSONArray() }
        if (sessions.length() > 0) {
            sb.append("\n\n").append(tr("プレイ記録（新しい順）", "Play sessions (newest first)"))
            for (i in sessions.length() - 1 downTo maxOf(0, sessions.length() - 5)) {
                val x = sessions.getJSONObject(i)
                sb.append("\n").append(x.optString("pkg")).append(" ").append(x.optInt("src")).append("→").append(x.optInt("dst"))
                    .append(" avg ").append(x.optInt("avgFps").let { if (it < 0) "-" else "$it" }).append("fps")
                    .append(" max ").append(x.optDouble("maxTemp")).append("℃")
                    .append(" ").append(x.optLong("fiSec")).append("s")
                    .append(tr(" 高温停止", " hot-stops ")).append(x.optInt("hotStops"))
            }
        }
        return sb.toString()
    }

    private fun copy(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("OriginOS-MEMC", text))
    }
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    /** Aggregate saved sessions per game+mode: count, average FPS,
     *  highest temperature, total interpolation time, hot stops. */
    private fun sessionCompareDialog() {
        val sessions = try { org.json.JSONArray(prefs.getString("sessions", "[]")) }
            catch (_: Exception) { org.json.JSONArray() }
        if (sessions.length() == 0) {
            toast(tr("プレイ記録がまだない", "No play sessions yet")); return
        }
        data class Agg(var count: Int = 0, var fpsSum: Long = 0, var fpsCount: Int = 0,
                       var maxTemp: Double = 0.0, var fiSec: Long = 0, var hotStops: Int = 0)
        val byKey = linkedMapOf<String, Agg>()
        for (i in 0 until sessions.length()) {
            val x = sessions.getJSONObject(i)
            val label = entries.firstOrNull { it.pkg == x.optString("pkg") }?.label ?: x.optString("pkg")
            val key = label + " " + x.optInt("src") + "→" + x.optInt("dst")
            val a = byKey.getOrPut(key) { Agg() }
            a.count++
            val fps = x.optInt("avgFps", -1)
            if (fps >= 0) { a.fpsSum += fps; a.fpsCount++ }
            a.maxTemp = maxOf(a.maxTemp, x.optDouble("maxTemp"))
            a.fiSec += x.optLong("fiSec")
            a.hotStops += x.optInt("hotStops")
        }
        val text = byKey.entries.joinToString("\n\n") { (key, a) ->
            key + "\n" +
                tr("回数: ", "Sessions: ") + a.count +
                " / " + tr("平均FPS: ", "Avg FPS: ") +
                (if (a.fpsCount > 0) (a.fpsSum / a.fpsCount).toString() else "-") +
                "\n" + tr("最高温度: ", "Max temp: ") + a.maxTemp + "℃" +
                " / " + tr("補間時間: ", "Interpolation time: ") + a.fiSec + "s" +
                " / " + tr("高温停止", "hot-stops") + " " + a.hotStops
        }
        sheet(tr("プレイ記録をモード別に比較", "Compare play sessions by mode"),
            textBlock(text, size = 14f),
            listOf("OK" to { d: Dialog -> d.dismiss() }))
    }

    private fun newToken(): String {
        val bytes = ByteArray(12)
        java.security.SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /** Temperature/FPS series of the newest session that has one. */
    private fun sessionGraphDialog() {
        val sessions = try { org.json.JSONArray(prefs.getString("sessions", "[]")) }
            catch (_: Exception) { org.json.JSONArray() }
        var series: org.json.JSONArray? = null
        var title = ""
        for (i in sessions.length() - 1 downTo 0) {
            val x = sessions.getJSONObject(i)
            val ser = x.optJSONArray("series")
            if (ser != null && ser.length() >= 2) {
                series = ser
                title = (entries.firstOrNull { it.pkg == x.optString("pkg") }?.label
                    ?: x.optString("pkg")) + " " + x.optInt("src") + "→" + x.optInt("dst")
                break
            }
        }
        val ser = series
        if (ser == null) { toast(tr("推移データがまだない（30秒ごとに記録）", "No series data yet (recorded every 30s)")); return }
        val pts = (0 until ser.length()).map {
            val a = ser.getJSONArray(it)
            Triple(a.optLong(0), a.optInt(1) / 10f, a.optInt(2))
        }
        val view = object : android.view.View(this) {
            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                val w = width.toFloat(); val h = height.toFloat()
                val pad = 48f
                val maxSec = maxOf(pts.last().first, 1L).toFloat()
                val maxTemp = maxOf(pts.maxOf { it.second }, 50f)
                val maxFps = maxOf(pts.maxOf { it.third }, 60).toFloat()
                fun x(sec: Long) = pad + (w - pad * 2) * sec / maxSec
                val axis = android.graphics.Paint().apply { color = pal.outline; strokeWidth = 2f }
                canvas.drawLine(pad, h - pad, w - pad, h - pad, axis)
                canvas.drawLine(pad, pad, pad, h - pad, axis)
                val textPaint = android.graphics.Paint().apply { color = pal.textSub; textSize = 30f }
                canvas.drawText(tr("温度(赤) / FPS(青)", "Temp (red) / FPS (blue)"), pad, 36f, textPaint)
                canvas.drawText("${pts.last().first}s", w - pad - 80f, h - 12f, textPaint)
                val tempPaint = android.graphics.Paint().apply {
                    color = pal.danger; strokeWidth = 5f; strokeCap = android.graphics.Paint.Cap.ROUND; style = android.graphics.Paint.Style.STROKE }
                val fpsPaint = android.graphics.Paint().apply {
                    color = accent; strokeWidth = 5f; strokeCap = android.graphics.Paint.Cap.ROUND; style = android.graphics.Paint.Style.STROKE }
                val tempPath = android.graphics.Path(); val fpsPath = android.graphics.Path()
                pts.forEachIndexed { i, pt ->
                    val tx = x(pt.first)
                    val ty = h - pad - (h - pad * 2) * pt.second / maxTemp
                    if (i == 0) tempPath.moveTo(tx, ty) else tempPath.lineTo(tx, ty)
                    if (pt.third >= 0) {
                        val fy = h - pad - (h - pad * 2) * pt.third / maxFps
                        if (fpsPath.isEmpty) fpsPath.moveTo(tx, fy) else fpsPath.lineTo(tx, fy)
                    }
                }
                canvas.drawPath(tempPath, tempPaint)
                canvas.drawPath(fpsPath, fpsPaint)
            }
        }
        view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300))
        val box = FrameLayout(this).apply {
            background = roundBg(pal.cardAlt, 18)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            addView(view)
        }
        sheet(title, box, listOf("OK" to { d: Dialog -> d.dismiss() }))
    }

    private fun sessionsCsv(): String {
        val sessions = try { org.json.JSONArray(prefs.getString("sessions", "[]")) }
            catch (_: Exception) { org.json.JSONArray() }
        val sb = StringBuilder("pkg,src,dst,avgFps,maxTemp,fiSec,hotStops,sec,tempC,fps\n")
        for (i in 0 until sessions.length()) {
            val x = sessions.getJSONObject(i)
            val base = listOf(x.optString("pkg"), x.optInt("src"), x.optInt("dst"),
                x.optInt("avgFps"), x.optDouble("maxTemp"), x.optLong("fiSec"), x.optInt("hotStops"))
                .joinToString(",")
            val ser = x.optJSONArray("series")
            if (ser == null || ser.length() == 0) sb.append(base).append(",,,\n")
            else for (j in 0 until ser.length()) {
                val a = ser.getJSONArray(j)
                sb.append(base).append(",").append(a.optLong(0)).append(",")
                    .append(a.optInt(1) / 10.0).append(",").append(a.optInt(2)).append("\n")
            }
        }
        return sb.toString()
    }

    private fun reportIssue() {
        val o = WatchService.status
        val game = o?.optString("game") ?: ""
        val mode = if (o != null && o.optInt("src") > 0) "${o.optInt("src")}->${o.optInt("dst")}" else "-"
        val title = "[report] " + Build.MANUFACTURER + " " + Build.MODEL + " / " + game + " / " + mode
        val body = buildString {
            append(tr("効いた / 効かない: ", "Works / does not work: ")).append("\n")
            append(tr("機種: ", "Device: ")).append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append("\n")
            append(tr("ゲーム: ", "Game: ")).append(game).append("\n")
            append(tr("モード: ", "Mode: ")).append(mode).append("\n\n")
            append(diagText())
        }
        // Full diagnostics go to the clipboard: Japanese text expands
        // ~9x when percent-encoded, so a 6000-char body made a ~54KB
        // URL that GitHub refuses. The URL carries only a short
        // template; the user pastes the diagnostics into it.
        copy(body)
        toast(tr("診断情報をコピーした。Issue本文に貼り付けてね",
            "Diagnostics copied. Paste them into the issue body"))
        val shortBody = buildString {
            append(tr("効いた / 効かない: ", "Works / does not work: ")).append("\n")
            append(tr("機種: ", "Device: ")).append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append("\n")
            append(tr("ゲーム: ", "Game: ")).append(game).append("\n")
            append(tr("モード: ", "Mode: ")).append(mode).append("\n\n")
            append(tr("（診断情報はクリップボードから貼り付け）",
                "(paste the diagnostics from the clipboard here)"))
        }
        val url = "https://github.com/kabukabu-a11y/OriginOS-MEMC/issues/new?title=" +
            Uri.encode(title) + "&body=" + Uri.encode(shortBody)
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }

    private fun selfTest() {
        val s = WatchService.service
        Thread {
            val shellOut = try { s?.shell(
                "echo fi=\$(settings get system gamecube_frame_interpolation); " +
                "echo gpu=\$(settings get global gpu_memc_frame_rate); " +
                "echo memc_effective=\$(settings get system gamecube_memc_effective); " +
                Config.keepAliveCmd(packageName)) } catch (_: Exception) { null }
            val o = WatchService.status
            val checks = listOf(
                (s != null) to tr("補間サービス接続", "Interpolation service"),
                (o != null && o.optBoolean("hasRms")) to "rms",
                (o != null && o.optBoolean("picassoOk")) to "Picasso",
                Settings.canDrawOverlays(this@MainActivity) to tr("オーバーレイ権限", "Overlay permission"),
                (AppSwitchService.instance != null) to tr("ユーザー補助", "Accessibility"),
                batteryExempt() to tr("電池最適化除外", "Battery exemption"),
                (prefs.getString("keepAliveResult", "") ?: "").contains("keep-alive") to "keep-alive"
            )
            handler.post {
                val col = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                }
                for ((ok, label) in checks) {
                    col.addView(LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = roundBg(pal.cardAlt, 16)
                        setPadding(dp(14), dp(10), dp(14), dp(10))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(8) }
                        addView(TextView(this@MainActivity).apply {
                            text = if (ok) "✓" else "✗"
                            textSize = 17f; typeface = Typeface.DEFAULT_BOLD
                            setTextColor(if (ok) pal.ok else pal.danger)
                            gravity = Gravity.CENTER
                        }, LinearLayout.LayoutParams(dp(30), ViewGroup.LayoutParams.WRAP_CONTENT))
                        addView(TextView(this@MainActivity).apply {
                            text = label; textSize = 15f; setTextColor(pal.text)
                        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    })
                }
                if (!shellOut.isNullOrBlank()) {
                    col.addView(textBlock(shellOut.trim(), mono = true, size = 11f,
                        selectable = true, maxHeightDp = 240).apply {
                        (layoutParams as LinearLayout.LayoutParams).topMargin = dp(4)
                    })
                }
                sheet(tr("セルフテスト", "Self-test"), col,
                    listOf("OK" to { d: Dialog -> d.dismiss() }))
            }
        }.start()
    }

    private fun conflictApps(): List<String> {
        // Real applicationIds (checked in each project's build.gradle):
        // SolCube = dev.suite, vivo HiHz = jp.androplus.vivohz.
        val candidates = listOf(
            "dev.suite" to "SolCube",
            "jp.androplus.vivohz" to "vivo HiHz")
        return candidates.filter { (pkg, _) ->
            try { packageManager.getApplicationInfo(pkg, 0); true } catch (_: Exception) { false }
        }.map { it.second }.distinct()
    }

    /** Read-only probe of the device's interpolation stack (Picasso,
     *  gamecube whitelists, ecosystem / memc_effective / XPQ keys),
     *  shown as selectable text with one-tap copy for issue reports.
     *  No serials or personal data. Section labels stay English so
     *  pasted dumps read the same regardless of UI language. */
    private fun deviceDump() {
        val s = WatchService.service
        toast(tr("調査中…", "Probing…"))
        Thread {
            val shellOut = try { s?.shell(deviceProbeScript()) } catch (_: Exception) { null }
            val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { "?" }
            val text = buildString {
                append("OriginOS-MEMC ").append(ver).append(" device probe\n")
                append("Device: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
                    .append(" (").append(Build.DEVICE).append(")\n")
                append("Android: ").append(Build.VERSION.RELEASE).append(" / SDK ").append(Build.VERSION.SDK_INT).append("\n")
                append("Build: ").append(Build.DISPLAY).append("\n")
                append("Panel Hz: ").append(Config.panelModes(this@MainActivity).joinToString("/")).append("\n")
                if (shellOut.isNullOrBlank()) append("\n").append(tr(
                    "補間サービス未接続のため端末側は調べられなかった（開始してから再実行してね）",
                    "Interpolation service not connected, so the device side could not be probed (start the service and run again)"))
                else append("\n").append(shellOut.trim())
            }
            handler.post {
                val canSend = !shellOut.isNullOrBlank() && text.contains("=== done ===")
                val buttons = mutableListOf<Pair<String, (Dialog) -> Unit>>(
                    tr("閉じる", "Close") to { d: Dialog -> d.dismiss() },
                    tr("コピー", "Copy") to { _: Dialog ->
                        copy(text); toast(tr("クリップボードにコピーした", "Copied to clipboard")) }
                )
                if (canSend) buttons += tr("開発者へ送信", "Send to developer") to { d: Dialog ->
                    d.dismiss(); sendDumpDialog(text)
                }
                sheet(tr("端末調査ダンプ", "Device probe dump"),
                    textBlock(text, mono = true, size = 11f, selectable = true),
                    buttons)
            }
        }.start()
    }

    private fun dumpInput(hint: String, multiline: Boolean = false) = EditText(this).apply {
        this.hint = hint
        setHintTextColor(pal.textSub); setTextColor(pal.text)
        textSize = 14f
        background = roundBg(pal.cardAlt, 16)
        setPadding(dp(14), dp(11), dp(14), dp(11))
        if (multiline) {
            minLines = 2; maxLines = 4
            gravity = Gravity.TOP
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            filters = arrayOf(android.text.InputFilter.LengthFilter(500))
        } else {
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) }
    }

    /** Confirmation form for sending the probe dump to the developer's
     *  intake endpoint. Nothing is sent until the user checks consent
     *  and taps Send; the dump itself was just shown in full. */
    private fun findButtonByText(root: View, text: String): Button? {
        if (root is Button && root.text?.toString() == text) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findButtonByText(root.getChildAt(i), text)?.let { return it }
            }
        }
        return null
    }

    private fun sendDumpDialog(dump: String) {
        if (dumpSending) {
            toast(tr("送信中…", "Sending…")); return
        }
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        form.addView(labelText(tr(
            "上の画面で確認した端末調査ダンプを、開発者の受付ページへ送信する。送信内容は公開されず、対応端末・不具合の調査だけに使われ、90日以内に削除される。シリアル番号やアカウント情報は含まれない。",
            "Send the device probe dump you just reviewed to the developer's intake page. It is not published, is used only to investigate device support and bugs, and is deleted within 90 days. It contains no serial numbers or account information."), 13f, sub = true))
        form.addView(labelText(tr("フレーム補間は効きましたか？（任意）",
            "Did frame interpolation work? (optional)"), 14f))
        val results = listOf(
            "" to tr("未選択", "Not selected"),
            "worked" to tr("効いた", "It worked"),
            "not-worked" to tr("効かなかった", "It did not work"),
            "untested" to tr("まだ試していない", "Not tested yet")
        )
        val resultGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        results.forEachIndexed { i, (_, label) ->
            resultGroup.addView(RadioButton(this).apply {
                id = i; text = label; textSize = 14f; setTextColor(pal.text)
                buttonTintList = ColorStateList.valueOf(pal.primary)
                setPadding(dp(4), dp(2), dp(4), dp(2))
            })
        }
        resultGroup.check(0)
        form.addView(resultGroup)
        form.addView(labelText(tr("補足（任意）", "Note (optional)"), 14f))
        val noteInput = dumpInput(tr("例：対象ゲーム名・モード・症状など",
            "e.g. game name, mode, symptoms"), multiline = true)
        form.addView(noteInput)
        form.addView(labelText(tr("XのID（任意・連絡先）", "X ID (optional, for follow-up)"), 14f))
        val xInput = dumpInput("@example")
        form.addView(xInput)
        val consent = CheckBox(this).apply {
            isChecked = false
            text = tr("送信内容を、OriginOS-MEMCの対応端末・不具合の調査目的で利用することに同意する",
                "I agree that the submitted dump may be used to investigate OriginOS-MEMC device support and bugs")
            textSize = 13f; setTextColor(pal.text)
            buttonTintList = ColorStateList.valueOf(pal.primary)
            setPadding(dp(4), dp(10), dp(4), dp(4))
        }
        form.addView(consent)
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(form)
            post {
                if (height > dp(560)) layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(560))
            }
        }
        val sendLabel = tr("送信する", "Send")
        val dialog = sheet(tr("ダンプを開発者へ送信", "Send dump to developer"), scroll,
            listOf(
                tr("キャンセル", "Cancel") to { d: Dialog -> d.dismiss() },
                sendLabel to { d: Dialog ->
                    val xId = xInput.text.toString().trim()
                    when {
                        !consent.isChecked -> toast(tr(
                            "送信内容の取り扱いに同意してから送信してね",
                            "Please agree to the handling of the submitted dump first"))
                        xId.isNotEmpty() && !Regex("^@?[A-Za-z0-9_]{1,15}$").matches(xId) ->
                            toast(tr("XのIDの形式が正しくない（空欄でも送信できる）",
                                "The X ID format is invalid (you can leave it blank)"))
                        else -> {
                            val result = results.getOrNull(resultGroup.checkedRadioButtonId)?.first ?: ""
                            val agreed = consent.isChecked
                            d.dismiss()
                            submitDump(dump, result, noteInput.text.toString().trim(), xId, agreed)
                        }
                    }
                }
            ))
        // The send button stays disabled until consent is checked, so
        // there is no way to submit first and agree later.
        val sendButton = dialog.window?.decorView?.let { findButtonByText(it, sendLabel) }
        sendButton?.apply { isEnabled = false; alpha = 0.4f }
        consent.setOnCheckedChangeListener { _, checked ->
            sendButton?.apply { isEnabled = checked; alpha = if (checked) 1f else 0.4f }
        }
    }

    private fun submitDump(dump: String, result: String, note: String, xId: String, consent: Boolean) {
        dumpSending = true
        toast(tr("送信中…", "Sending…"))
        Thread {
            var okId: String? = null
            var error: String? = null
            try {
                val ver = try {
                    packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
                } catch (_: Exception) { "?" }
                val payload = org.json.JSONObject()
                    .put("dump", dump)
                    .put("result", result)
                    .put("note", note)
                    .put("xId", xId)
                    .put("consent", consent)
                    .put("website", "")
                    .toString()
                val conn = java.net.URL("https://kabukabu.dpdns.org/api/memc-dump")
                    .openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 15000; conn.readTimeout = 15000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.setRequestProperty("X-OriginOS-MEMC-Client", "android/$ver")
                conn.setRequestProperty("User-Agent", "OriginOS-MEMC/$ver Android")
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader()?.readText() ?: ""
                val json = try { org.json.JSONObject(body) } catch (_: Exception) { null }
                if (code in 200..299 && json?.optBoolean("ok") == true) {
                    okId = json.optString("id")
                } else {
                    error = dumpErrorMessage(json?.optString("code") ?: "")
                }
            } catch (_: Exception) {
                error = tr("送信できなかった。通信環境を確認してもう一度試してね",
                    "Could not send. Check your connection and try again")
            }
            handler.post {
                dumpSending = false
                val id = okId
                if (!id.isNullOrEmpty()) {
                    sheet(tr("ダンプを開発者へ送信", "Send dump to developer"),
                        textBlock(tr("送信ありがとうございました。受付ID: ",
                            "Thank you for sending. Receipt ID: ") + id +
                            tr("（削除希望の連絡時に使います）",
                                " (use this ID if you ask for deletion)")),
                        listOf(
                            tr("閉じる", "Close") to { d: Dialog -> d.dismiss() },
                            tr("受付IDをコピー", "Copy receipt ID") to { _: Dialog ->
                                copy(id); toast(tr("クリップボードにコピーした", "Copied to clipboard")) }
                        ))
                } else {
                    sheet(tr("送信できなかった", "Could not send"),
                        textBlock(error ?: tr("送信できなかった。通信環境を確認してもう一度試してね",
                            "Could not send. Check your connection and try again")),
                        listOf(tr("閉じる", "Close") to { d: Dialog -> d.dismiss() }))
                }
            }
        }.start()
    }

    private fun dumpErrorMessage(code: String): String = when (code) {
        "rate_limited" -> tr("短時間に送信が集中している。1時間ほど待ってからもう一度試してね",
            "Too many submissions in a short time. Please wait about an hour and try again")
        "invalid_dump" -> tr("ダンプとして読み取れなかった。サービスを開始した状態で取り直してね",
            "The dump could not be read. Start the service and take it again")
        "invalid_x_id" -> tr("XのIDの形式が正しくない（空欄でも送信できる）",
            "The X ID format is invalid (you can leave it blank)")
        "consent_required" -> tr("送信内容の取り扱いに同意してから送信してね",
            "Please agree to the handling of the submitted dump first")
        else -> tr("送信できなかった。通信環境を確認してもう一度試してね",
            "Could not send. Check your connection and try again")
    }

    /** Shell for deviceDump. Read-only only. § stands in for the shell
     *  dollar sign so the Kotlin raw string needs no escaping.
     *  "null" from settings get means the key is absent on this device,
     *  which is itself the finding for ecosystem / memc_effective. */
    private fun deviceProbeScript(): String = """
        echo "=== props ==="
        for p in ro.product.brand ro.product.manufacturer ro.product.model ro.product.device ro.vivo.os.version ro.vivo.product.version ro.vivo.os.build.display.id ro.build.version.release ro.build.version.sdk ro.build.display.id ro.build.fingerprint; do echo "§p=§(getprop §p)"; done
        echo "=== gamecube dirs ==="
        for d in /system/etc/gamecube /vendor/etc/gamecube /product/etc/gamecube /odm/etc/gamecube; do echo "-- §d"; ls -1 §d 2>/dev/null || echo "(absent)"; done
        echo "=== whitelists ==="
        for d in /system/etc/gamecube /vendor/etc/gamecube /product/etc/gamecube /odm/etc/gamecube; do for f in FrameInterConfigList.xml SuperResolutionConfigList.xml GameCameraConfigList.xml; do if [ -f §d/§f ]; then echo "§d/§f entries=§(grep -c 'pkgName=' §d/§f 2>/dev/null) version=§(grep -m1 -o '<version>[^<]*</version>' §d/§f 2>/dev/null)"; else echo "§d/§f (absent)"; fi; done; done
        echo "=== picasso ==="
        echo "lib:"; ls /vendor/lib64 /vendor/lib /system/lib64 2>/dev/null | grep -i picasso; echo "(end lib)"
        echo "service:"; service list 2>/dev/null | grep -iE 'picasso|jlogic'; echo "(end service)"
        for p in sys.game.memc.ememc.enable sys.game.memc.postprocessing.enable sys.game.memc.sw.enable; do echo "§p=§(getprop §p)"; done
        echo "=== key checks (null = absent) ==="
        for ns in system global secure; do echo "§ns key_frame_interpolation_ecosystem=§(settings get §ns key_frame_interpolation_ecosystem | cut -c1-1000)"; done
        for ns in system global secure; do echo "§ns gamecube_memc_effective=§(settings get §ns gamecube_memc_effective)"; done
        echo "=== current interpolation values ==="
        echo "system gamecube_frame_interpolation=§(settings get system gamecube_frame_interpolation)"
        echo "system gamecube_frame_interpolation_for_sr=§(settings get system gamecube_frame_interpolation_for_sr)"
        echo "secure gamecube_frame_interpolation_for_xpq=§(settings get secure gamecube_frame_interpolation_for_xpq)"
        echo "secure gamecube_super_resolution=§(settings get secure gamecube_super_resolution)"
        echo "global gpu_memc_frame_rate=§(settings get global gpu_memc_frame_rate)"
        echo "global xpq_value_from_gamecube=§(settings get global xpq_value_from_gamecube)"
        echo "global vsr_value_from_gamecube=§(settings get global vsr_value_from_gamecube)"
        echo "=== ray tracing (xpq/light_track) ==="
        echo "global gamecube_light_track_list entries=§(settings get global gamecube_light_track_list | grep -o pkgName | wc -l)"
        for k in xpq_whitelist_apps xpq_dynamic_whitelist_apps xpq_vulkan_whitelist_apps xpq_vulkan_dynamic_whitelist_apps xpq_gles_whitelist_apps xpq_conflict_list_apps; do echo "global §k=§(settings get global §k | cut -c1-500)"; done
        echo "=== related settings (lines truncated to 500 chars) ==="
        for ns in system global secure; do echo "-- §ns"; settings list §ns 2>/dev/null | grep -iE 'gamecube|memc|frame_interpolation|ecosystem|vsr|picasso|xpq|light_track' | cut -c1-500; done
        echo "=== gamecube package ==="
        dumpsys package com.vivo.gamecube 2>/dev/null | grep -m1 versionName
        echo "=== done ==="
    """.trimIndent().replace("§", "$")

    private fun copyDiagnostics() {
        val s = WatchService.service
        Thread {
            val os = try { s?.shell("getprop ro.vivo.os.build.display.id; getprop ro.vivo.product.version") } catch (_: Exception) { null }
            // HAL temperature lines help identify device-specific mType
            // numbers when CPU/GPU temps come back as -1 in issue reports.
            val hal = try {
                s?.shell("dumpsys thermalservice | grep -E 'Temperature\\{mValue' | head -12")
            } catch (_: Exception) { null }
            val related = try { s?.shell(
                "for ns in system global secure; do echo \$ns; settings list \$ns | grep -iE 'gamecube|memc|frame_interpolation|ecosystem|vsr|picasso|xpq|light_track'; done; " +
                "echo ---versions; dumpsys package com.vivo.gamecube 2>/dev/null | grep -m1 versionName; " +
                "ls /vendor/lib64 2>/dev/null | grep -i picasso; ls /system/etc/gamecube/ 2>/dev/null; " +
                "getprop ro.build.fingerprint") } catch (_: Exception) { null }
            val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { "?" }
            val text = buildString {
                append("OriginOS-MEMC ").append(ver).append("\n")
                append("Device: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append(" (").append(Build.DEVICE).append(")\n")
                append("Android: ").append(Build.VERSION.RELEASE).append(" / SDK ").append(Build.VERSION.SDK_INT).append("\n")
                append("Build: ").append(Build.DISPLAY).append("\n")
                if (!os.isNullOrBlank()) append("OriginOS: ").append(os.replace("\n", " / ")).append("\n")
                append("hzLock=").append(prefs.getBoolean("hzLock", false))
                append(" sr=").append(prefs.getBoolean("sr", false))
                append(" hot=").append(prefs.getInt("hot", 450)).append("/").append(prefs.getString("hotSource", "battery")).append("\n")
                append("Apps: ").append(entries.joinToString { "${it.pkg} ${Config.modeLabel(it.src, it.dst)}" + if (it.hz > 0) " ${it.hz}Hz" else "" }).append("\n")
                append(diagText())
                append("\nPanel Hz: ").append(Config.panelModes(this@MainActivity).joinToString("/")).append("\n")
                if (!related.isNullOrBlank()) append("\nRelated settings:\n").append(related)
                if (!hal.isNullOrBlank()) append("\nThermal HAL:\n").append(hal)
            }
            handler.post { copy(text); toast(tr("診断情報をコピーした", "Diagnostics copied")) }
        }.start()
    }

    private fun importDialog() {
        val input = EditText(this).apply {
            hint = tr("書き出したJSONを貼り付け", "Paste exported JSON")
            setHintTextColor(pal.textSub); setTextColor(pal.text)
            textSize = 13f; typeface = Typeface.MONOSPACE
            background = roundBg(pal.cardAlt, 18)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            minLines = 4; maxLines = 8
            gravity = Gravity.TOP
            val clip = getSystemService(ClipboardManager::class.java).primaryClip
            if (clip != null && clip.itemCount > 0) setText(clip.getItemAt(0).coerceToText(this@MainActivity))
        }
        sheet(tr("設定を読み込み", "Import settings"), input,
            listOf(
                tr("キャンセル", "Cancel") to { d: Dialog -> d.dismiss() },
                "OK" to { d: Dialog ->
                    if (Config.import(this, input.text.toString())) {
                        WatchService.push(this)
                        toast(tr("読み込んだ", "Imported"))
                        d.dismiss()
                        recreate() // reflect checkboxes immediately
                    } else toast(tr("読み込めなかった", "Could not import"))
                }
            ))
    }

    private fun addPresets() {
        // Popular games with well-known package names; only installed ones
        // are added (getApplicationInfo throws for the rest, skipped below).
        // Cover-image titles and heavy 3D games are 60->120, lighter or
        // variable-fps titles get auto (-1) so the measured fps decides.
        val presets = listOf(
            // 使い方記事カバーの8作（60->120）
            Triple("com.miHoYo.GenshinImpact", 60, 120),          // 原神 (global)
            Triple("com.miHoYo.Yuanshen", 60, 120),               // 原神 (CN)
            Triple("com.HoYoverse.hkrpgoversea", 60, 120),       // 崩壊：スターレイル (global)
            Triple("com.miHoYo.hkrpg", 60, 120),                 // 崩壊：スターレイル (CN)
            Triple("com.HoYoverse.Nap", 60, 120),                // ゼンゼロ
            Triple("com.miHoYo.Nap", 60, 120),                   // ゼンゼロ (CN)
            Triple("com.bandainamcoent.idolmaster_gakuen", 60, 120), // 学園アイドルマスター
            Triple("com.elementagames.silverpalace.google", 60, 120), // 白銀の城
            Triple("com.kurogame.wutheringwaves.global", 60, 120), // 鳴潮
            Triple("com.YoStarJP.Arknights", 60, 120),           // アークナイツ (JP)
            Triple("com.YoStarEN.Arknights", 60, 120),           // アークナイツ (global)
            // 人気ゲーム幅広く
            Triple("com.YostarJP.BlueArchive", 60, 120),         // ブルアカ (JP)
            Triple("com.nexon.bluearchive", 60, 120),            // ブルアカ (global)
            Triple("jp.co.cygames.umamusume", -1, 0),            // ウマ娘
            Triple("com.aniplex.fategrandorder", 30, 60),        // FGO (JP)
            Triple("jp.co.mixi.monsterstrike", 60, 120),         // モンスト
            Triple("jp.gungho.pad", 60, 120),                    // パズドラ
            Triple("com.sega.pjsekai", 60, 120),                 // プロセカ
            Triple("jp.colopl.wcat", 60, 120),                   // 白猫プロジェクト
            Triple("jp.co.ponos.battlecats", 30, 60),            // にゃんこ大戦争
            Triple("com.linecorp.LGTMTM", 60, 120),              // ツムツム
            Triple("jp.wfs.heavenburnsred", 60, 120),            // ヘブバン
            Triple("com.YoStarJP.AzurLane", 60, 120),            // アズールレーン (JP)
            Triple("com.YoStarEN.AzurLane", 60, 120),            // アズールレーン (global)
            Triple("com.hottagames.hotta.gp", 60, 120),          // 幻塔
            Triple("com.kurogame.gplay.punishing.grayraven.en", 60, 120), // パニグレ
            Triple("com.netmarble.sololv", 60, 120),             // 俺だけレベルアップな件
            Triple("com.supercell.brawlstars", 60, 120),         // ブロスタ
            Triple("com.supercell.clashroyale", 60, 120),        // クラロワ
            Triple("com.supercell.clashofclans", 60, 120),       // クラクラ
            Triple("com.tencent.ig", 60, 120),                   // PUBG Mobile
            Triple("com.pubg.krmobile", 60, 120),                // PUBG Mobile (KR/JP)
            Triple("com.activision.callofduty.shooter", 60, 120),// CoD Mobile
            Triple("com.netease.g93na", 60, 120),                // 荒野行動
            Triple("com.dts.freefireth", 60, 120),               // Free Fire
            Triple("com.dts.freefiremax", 60, 120),              // Free Fire MAX
            Triple("com.mobile.legends", 60, 120),               // Mobile Legends
            Triple("com.riotgames.league.wildrift", 60, 120),    // ワイルドリフト
            Triple("com.riotgames.tft", 60, 120),                // TFT
            Triple("com.blizzard.wtcg.hearthstone", 60, 120),    // ハースストーン
            Triple("com.netease.idv.googleplay", 60, 120),       // 第五人格 (global)
            Triple("com.netease.idv.jp", 60, 120),               // 第五人格 (JP)
            Triple("com.axlebolt.standoff2", 60, 120),           // Standoff 2
            Triple("jp.konami.pesam", 60, 120),                  // eFootball
            Triple("com.nianticlabs.pokemongo", -1, 0),          // Pokémon GO
            Triple("com.nianticlabs.monsterhunter", -1, 0),      // モンハンNow
            Triple("com.square_enix.android_googleplay.dqwalkj", -1, 0), // ドラクエウォーク
            Triple("com.mojang.minecraftpe", 60, 120),           // Minecraft
            Triple("com.roblox.client", 60, 120),                // Roblox
            Triple("com.gameloft.android.ANMP.GloftA9HM", 60, 120), // Asphalt Legends
            Triple("com.ea.games.r3_row", 60, 120),              // Real Racing 3
            Triple("com.ea.game.nfs14_row", 60, 120)             // NFS No Limits
        )
        var added = 0
        for ((pkg, src, dst) in presets) {
            if (entries.any { it.pkg == pkg }) continue
            val label = try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            } catch (_: Exception) { continue } // installed apps only
            entries.add(Entry(pkg, label, src, dst)); added++
        }
        changed()
        statusView.text = if (added > 0) tr("プリセット${added}件追加", "Added $added presets") else tr("プリセットは追加済み", "Presets already added")
    }

    private fun enableBackground() {
        val s2 = WatchService.service
        if (s2 == null) { statusView.text = tr("先に開始してShizukuに接続してね", "Start first so Shizuku is connected"); return }
        Thread {
            val out = try { s2.shell(Config.keepAliveCmd(packageName)) }
                catch (e: Exception) { "error: $e" }
            prefs.edit().putString("keepAliveResult", out.trim().take(600)).apply()
            handler.post { statusView.text = tr("バックグラウンド自動動作: ", "Background run: ") + out }
        }.start()
    }

    private fun enableAccessibility() {
        val s2 = WatchService.service
        if (s2 == null) {
            // No Shizuku yet: let the user turn it on by hand.
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); return
        }
        val me = "$packageName/${AppSwitchService::class.java.name}"
        Thread {
            val out = try {
                val cur = s2.shell("settings get secure enabled_accessibility_services").trim()
                val list = if (cur.isEmpty() || cur == "null") me
                    else if (cur.split(':').contains(me)) cur else "$cur:$me"
                val esc = list.replace(":", "\\:")
                s2.shell("content insert --uri content://settings/secure --bind name:s:enabled_accessibility_services --bind 'value:s:$esc'; " +
                        "content insert --uri content://settings/secure --bind name:s:accessibility_enabled --bind value:i:1; echo done")
            } catch (e: Exception) { "error: $e" }
            handler.post {
                statusView.text = tr("前面アプリ検出: ", "App detection: ") + out
                handler.postDelayed({
                    if (AppSwitchService.instance == null) startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }, 1500)
            }
        }.start()
    }


    // ---- setup wizard (Shizuku-Next style: welcome -> method -> recommended) ----
    private fun showSetup(parent: ViewGroup) {
        setupOverlay?.let { (it.parent as? ViewGroup)?.removeView(it) }
        var page = 0
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(pal.bg); isClickable = true; elevation = dp(16).toFloat()
        }
        setupOverlay = overlay
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(20))
        }
        val stepLabel = TextView(this).apply {
            textSize = 13f; setTextColor(pal.textSub); typeface = Typeface.DEFAULT_BOLD
        }
        val dots = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(4))
        }
        val dotViews = (0 until 3).map {
            View(this).apply {
                background = roundBg(pal.outline, 4)
                layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                    leftMargin = dp(4); rightMargin = dp(4)
                }
            }.also { dots.addView(it) }
        }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(body) }
        fun finish() {
            prefs.edit().putBoolean("setupDone", true).apply()
            (overlay.parent as? ViewGroup)?.removeView(overlay)
            setupOverlay = null
            setupBack = null
            // Rebuild so switches changed in the wizard are reflected in the
            // already-built tabs (currentTab is restored in onCreate).
            recreate()
        }
        val nextBtn = filledButton("") {}
        val skipBtn = outlinedButton(tr("スキップ", "Skip")) { finish() }
        fun bigTitle(t: String) = TextView(this).apply {
            text = t; textSize = 26f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.text); setPadding(0, dp(12), 0, dp(8))
        }
        fun bodyText(t: String) = TextView(this).apply {
            text = t; textSize = 15f; setTextColor(pal.textSub); setPadding(0, 0, 0, dp(12))
        }
        fun methodCard(title: String, desc: String, selected: Boolean, click: () -> Unit) =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundBg(if (selected) pal.primaryContainer else pal.card, 20,
                    if (selected) accent else pal.outline)
                setPadding(dp(16), dp(14), dp(16), dp(14))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
                isClickable = true
                addView(TextView(this@MainActivity).apply {
                    text = title; textSize = 17f; typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (selected) pal.onPrimaryContainer else pal.text)
                })
                addView(TextView(this@MainActivity).apply {
                    text = desc; textSize = 14f
                    setTextColor(if (selected) pal.onPrimaryContainer else pal.textSub)
                    setPadding(0, dp(4), 0, 0)
                })
                setOnClickListener { click() }
            }
        fun renderPage() {
            body.removeAllViews()
            stepLabel.text = tr("セットアップ ", "Setup ") + "${page + 1} / 3"
            dotViews.forEachIndexed { i, d ->
                d.background = roundBg(if (i == page) accent else pal.outline, 4)
                val lp = d.layoutParams as LinearLayout.LayoutParams
                lp.width = if (i == page) dp(22) else dp(8); d.layoutParams = lp
            }
            nextBtn.text = when (page) {
                0 -> tr("はじめる", "Get started")
                1 -> tr("次へ", "Next")
                else -> tr("完了", "Done")
            }
            when (page) {
                0 -> {
                    body.addView(bigTitle("OriginOS-MEMC"))
                    body.addView(bodyText(tr(
                        "vivo / iQOOのフレーム補間（MEMC）を、選んだアプリで有効化するアプリ。rootなしでShizuku経由、またはrootで動く。",
                        "Turns on vivo / iQOO frame interpolation (MEMC) for the apps you choose. Runs via Shizuku without root, or with root.")))
                    val conflicts = conflictApps()
                    if (conflicts.isNotEmpty()) {
                        body.addView(bodyText(
                            tr("競合の可能性: ", "Possible conflict: ") + conflicts.joinToString(" / ") +
                            tr(" が入っている。補間やHz固定が上書きされるので、止めてから使ってね。",
                               " is installed. It can overwrite interpolation / Hz lock, so stop it first.")))
                        body.addView(outlinedButton(tr("競合アプリの設定を開く", "Open conflicting app settings")) {
                            val pkg = listOf("dev.suite", "jp.androplus.vivohz")
                                .firstOrNull { try { packageManager.getApplicationInfo(it, 0); true } catch (_: Exception) { false } }
                            if (pkg != null) startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", pkg, null)))
                        })
                    }
                    body.addView(bodyText(tr(
                        "対応端末かどうかは起動時に自動チェックする。Picasso系スタックがない端末では効かない。",
                        "Compatibility is checked automatically at startup. Devices without the Picasso stack cannot use it.")))
                }
                1 -> {
                    body.addView(bigTitle(tr("権限の与え方を選ぶ", "Choose how to grant access")))
                    val root = prefs.getBoolean("rootMode", false)
                    body.addView(methodCard("Shizuku",
                        tr("rootなし。Shizukuを起動して許可するだけ。再起動後はShizukuの再起動が必要。",
                            "No root. Just start Shizuku and grant permission. Shizuku must be restarted after a reboot."),
                        !root) { prefs.edit().putBoolean("rootMode", false).apply(); renderPage() })
                    body.addView(methodCard("root",
                        tr("suで動かす。Shizuku不要で、再起動後もそのまま復帰できる。",
                            "Runs via su. No Shizuku needed, and it recovers by itself after a reboot."),
                        root) { prefs.edit().putBoolean("rootMode", true).apply(); renderPage() })
                    body.addView(filledButton(
                        if (root) tr("root権限を与える（開始）", "Grant root access (start)")
                        else tr("Shizuku権限を与える", "Grant Shizuku permission")) {
                        if (root) startService()
                        else if (!Shizuku.pingBinder())
                            toast(tr("Shizukuが起動してない。先にShizukuを起動してね",
                                "Shizuku is not running. Start Shizuku first"))
                        else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED)
                            Shizuku.requestPermission(1)
                        else toast(tr("許可済み", "Already granted"))
                    })
                }
                else -> {
                    body.addView(bigTitle(tr("おすすめ設定", "Recommended settings")))
                    body.addView(bodyText(tr(
                        "Shizuku権限で適用できるおすすめ設定。あとから設定タブでいつでも変えられる。",
                        "Recommended settings applied with Shizuku permission. You can change them any time in the Settings tab.")))
                    body.addView(card().apply {
                        addView(switchRow("autoStart", false,
                            tr("自動開始（起動時・アプリを開いた時）", "Start automatically (boot / app open)")))
                        addView(switchRow("hzAutoDetect", true,
                            tr("画面リフレッシュレートを自動判別（パネル最大Hzに合わせる）",
                                "Auto-detect panel refresh rate (cap to panel max Hz)")))
                        addView(switchRow("ecoRewrite", true,
                            tr("ecosystemのswitchStateを3に書き換える（補間が戻される端末向け）",
                                "Rewrite ecosystem switchState to 3 (for devices that reset interpolation)")))
                        addView(switchRow("island", true,
                            tr("ピル表示（補間の開始時に一瞬表示）", "Pill when interpolation starts"), push = false))
                    })
                    body.addView(card().apply {
                        addView(sectionHeader(tr("常駐チェックリスト", "Keep-alive checklist")))
                        addView(buildChecklist())
                    })
                    body.addView(tonalButton(tr("バックグラウンド自動動作をオン（Shizuku）", "Allow background run (Shizuku)")) { enableBackground() })
                    body.addView(tonalButton(tr("前面アプリ検出をオン（ユーザー補助・Shizuku）", "Turn on app detection (accessibility, Shizuku)")) { enableAccessibility() })
                    body.addView(labelText(tr(
                        "ユーザー補助を有効にするとPayPayなど一部アプリが動かなくなることがあるため、Shizuku検出（推奨）が既定。Shizuku検出はdumpsysポーリングで少し遅れる。ユーザー補助は即時だが、対象アプリ側で問題が出たらShizukuへ切り替えてね。",
                        "Enabling accessibility can break some apps such as PayPay, so Shizuku detection (recommended) is the default. Shizuku detection polls dumpsys and reacts a little slower. Accessibility is instant, but switch to Shizuku if an app misbehaves."), 13f, sub = true))
                    body.addView(outlinedButton(tr("おすすめ設定と一覧（GitHub）", "Recommended settings list (GitHub)")) {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(
                            "https://github.com/kabukabu-a11y/OriginOS-MEMC#recommended-settings")))
                    })
                }
            }
        }
        setupBack = {
            if (page > 0) { page--; renderPage() } else finish()
        }
        nextBtn.setOnClickListener {
            if (page < 2) { page++; renderPage() } else finish()
        }
        col.addView(stepLabel)
        col.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        col.addView(dots)
        col.addView(nextBtn)
        col.addView(skipBtn)
        overlay.addView(col, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        parent.addView(overlay, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        renderPage()
    }

    // ---- tappable row dialog (sheet style) ----
    private fun rowDialog(title: String, rows: List<Pair<String, String>>,
                          onPick: (Int) -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lateinit var dialog: Dialog
        rows.forEachIndexed { i, (label, value) ->
            val selected = value == "✓"
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = rippleBg(
                    if (selected) pal.primaryContainer else pal.cardAlt, 16)
                setPadding(dp(14), dp(13), dp(10), dp(13))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                isClickable = true
                addView(TextView(this@MainActivity).apply {
                    text = label; textSize = 15f
                    setTextColor(if (selected) pal.onPrimaryContainer else pal.text)
                    if (selected) typeface = Typeface.DEFAULT_BOLD
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (value.isNotEmpty() && !selected) addView(badge(value))
                addView(TextView(this@MainActivity).apply {
                    text = if (selected) "✓" else "›"
                    textSize = 18f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (selected) accent else pal.textSub)
                    setPadding(dp(6), 0, dp(2), 0)
                })
                setOnClickListener { dialog.dismiss(); onPick(i) }
            }
            box.addView(row)
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(box)
        }
        dialog = sheet(title, scroll)
        scroll.post {
            if (scroll.height > dp(480)) {
                scroll.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(480))
            }
        }
    }

    private fun pickDetail(e: Entry) {
        val rows = listOf(
            tr("Hz固定", "Hz lock") to (if (e.hz > 0) "${e.hz}Hz" else tr("なし", "none")),
            tr("超解像", "Super resolution") to when (e.sr) {
                1 -> "ON"; 0 -> "OFF"; else -> tr("全体設定に従う", "follow global") },
            tr("高温停止", "Thermal stop") to
                (if (e.hot > 0) "${e.hot / 10}℃" else tr("全体設定に従う", "follow global")),
            tr("自動モード計測開始まで", "Auto measure delay") to
                (if (e.autoDelay > 0) tr("${e.autoDelay}秒", "${e.autoDelay}s") else tr("なし", "none")),
            tr("起動後ディレイ（固定モード）", "Start delay (fixed mode)") to
                (if (e.delay > 0) tr("${e.delay}秒", "${e.delay}s") else tr("なし", "none")),
            tr("電池残量少のとき", "On low battery") to
                (if (e.battDst > 0) "${e.battSrc}→${e.battDst}" else tr("停止（全体設定）", "stop (global)")),
            tr("充電中のモード", "Mode while charging") to
                (if (e.chargeDst > 0) "${e.chargeSrc}→${e.chargeDst}" else tr("通常モード", "normal mode"))
        )
        rowDialog(e.label, rows) { i ->
            when (i) {
                0 -> choose(listOf(0, 60, 90, 120, 144, 165, 185), { if (it == 0) tr("なし", "none") else "$it Hz" }) { e.hz = it; changed() }
                1 -> choose(listOf(-1, 1, 0), { when (it) { 1 -> "ON"; 0 -> "OFF"; else -> tr("全体設定に従う", "follow global") } }) { e.sr = it; changed() }
                2 -> choose(listOf(0) + (40..50).map { it * 10 }, { if (it == 0) tr("全体設定に従う", "follow global") else "${it / 10}℃" }) { e.hot = it; changed() }
                3 -> choose(listOf(0, 5, 10, 15, 20, 30, 45, 60),
                    { if (it == 0) tr("なし", "none") else tr("${it}秒", "${it}s") }) { e.autoDelay = it; changed() }
                4 -> choose(listOf(0, 3, 5, 10, 15, 20, 30),
                    { if (it == 0) tr("なし", "none") else tr("${it}秒", "${it}s") }) { e.delay = it; changed() }
                5 -> choose(listOf(0 to 0, 45 to 90, 30 to 60),
                    { if (it.second == 0) tr("停止（全体設定）", "stop (global)") else "${it.first}→${it.second}" }) {
                    e.battSrc = it.first; e.battDst = it.second; changed() }
                6 -> choose(listOf(0 to 0, 60 to 120, 45 to 90, 30 to 60),
                    { if (it.second == 0) tr("通常モード", "normal mode") else "${it.first}→${it.second}" }) {
                    e.chargeSrc = it.first; e.chargeDst = it.second; changed() }
            }
        }
    }

    private fun <T> choose(opts: List<T>, label: (T) -> String, done: (T) -> Unit) {
        rowDialog(tr("選択", "Choose"), opts.map { label(it) to "" }) { done(opts[it]) }
    }

    private fun detectModeLabel(mode: String): String = when (mode) {
        "accessibility" -> tr("ユーザー補助", "Accessibility")
        "auto" -> tr("自動（ユーザー補助優先）", "Auto (accessibility first)")
        else -> tr("Shizuku（推奨）", "Shizuku (recommended)")
    }

    private fun langName(code: String): String = when (code) {
        "ja" -> "日本語"; "en" -> "English"; "zh" -> "中文"; "id" -> "Bahasa Indonesia"
        "hi" -> "हिन्दी"; "pt" -> "Português"; "es" -> "Español"; "ru" -> "Русский"
        else -> tr("システム言語", "System language")
    }

    private fun batteryExempt(): Boolean = try {
        getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(packageName) == true
    } catch (_: Exception) { false }

    private fun requestBatteryExemption() {
        if (batteryExempt()) { toast(tr("除外済み", "Already exempt")); return }
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)))
            }
        }
    }

    /** vivo keep-alive checklist. Battery exemption state is readable
     *  (shown with ✓); vivo's own switches have no API, so those rows
     *  open the setting and let the user tick them off. */
    private fun buildChecklist(): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun row(label: String, key: String?, open: (() -> Unit)?): Pair<CheckBox, TextView> {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            val cb = CheckBox(this).apply {
                buttonTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(accent, pal.outline))
                if (key != null) {
                    isChecked = prefs.getBoolean(key, false)
                    setOnCheckedChangeListener { _, v ->
                        prefs.edit().putBoolean(key, v).apply()
                    }
                } else isEnabled = false
            }
            val tv = TextView(this).apply {
                text = label; textSize = 15f; setTextColor(pal.text)
            }
            r.addView(cb)
            r.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (open != null) r.addView(Button(this).apply {
                text = tr("開く", "Open"); isAllCaps = false; textSize = 13f
                setTextColor(pal.onPrimaryContainer)
                background = rippleBg(pal.primaryContainer, 20)
                stateListAnimator = null
                minHeight = dp(40)
                setOnClickListener { open() }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            box.addView(r)
            return cb to tv
        }
        row(tr("自動起動を許可", "Allow auto-start"), "chkAutoStart") { openAutostart() }
        row(tr("関連起動を許可", "Allow linked start"), "chkRelatedStart") { openAutostart() }
        row(tr("バックグラウンド高耗電を許可", "Allow high background power use"), "chkHighPower") { openHighPower() }
        val (battCb, battTv) = row(tr("電池最適化を無効（電池無制限）", "Battery optimization off (unrestricted)"), null) {
            requestBatteryExemption()
        }
        row(tr("最近のタスクでロック", "Lock in recent tasks"), "chkTaskLock", null)
        row(tr("加速白名单（スピードアップ白名单）に追加", "Add to speedup whitelist"), "chkSpeedupWhitelist") { openWhitelist() }
        fun refreshBatt() {
            val ok = batteryExempt()
            battCb.isChecked = ok
            battTv.text = tr("電池最適化を無効（電池無制限）", "Battery optimization off (unrestricted)") +
                if (ok) " ✓" else ""
        }
        refreshBatt()
        checklistRefresh.add { refreshBatt() }
        box.addView(labelText(tr(
            "自動起動・関連起動・高耗電はvivo側のスイッチで、アプリからは状態を読めない。設定を開いてONにしたらチェックしてね。タスクロックは最近のアプリ画面でこのアプリを長押し→ロック。自動起動リストに出ない場合は、設定で「自動起動」「関連起動」を検索し、i管家の加速白名单も確認してね。",
            "Auto-start, linked start and high power use are vivo switches whose state the app cannot read. Open the setting, turn them on, then tick them. For task lock, long-press this app in Recents and lock it. If this app does not appear in the auto-start list, search Settings for auto-start / linked start, and check the speedup whitelist in i Manager."), 13f, sub = true))
        return box
    }

    private fun openScreen(candidates: List<Intent>) {
        for (i in candidates) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // Resolve first: blind startActivity on a missing vivo screen
            // throws on some builds instead of falling through.
            val ok = try { packageManager.resolveActivity(i, 0) != null }
                catch (_: Exception) { false }
            if (!ok) continue
            try { startActivity(i); return } catch (_: Throwable) {}
        }
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null)))
    }

    private fun openAutostart() {
        openScreen(listOf(
            Intent("com.iqoo.secure.BGSTARTUPMANAGER").setPackage("com.vivo.permissionmanager"),
            Intent().setComponent(ComponentName("com.vivo.permissionmanager",
                "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")),
            Intent().setComponent(ComponentName("com.iqoo.secure",
                "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")),
            Intent().setComponent(ComponentName("com.iqoo.secure",
                "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager")),
            Intent().setComponent(ComponentName("com.iqoo.secure",
                "com.iqoo.secure.safeguard.PurviewTabActivity")),
            Intent().setComponent(ComponentName("com.vivo.permissionmanager",
                "com.vivo.permissionmanager.activity.PurviewTabActivity")),
            Intent().setComponent(ComponentName("com.iqoo.secure",
                "com.iqoo.secure.ui.phoneoptimize.BgStartUpManagerActivity"))
        ))
    }

    private fun openWhitelist() {
        openScreen(listOf(
            Intent().setComponent(ComponentName("com.iqoo.secure",
                "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")),
            Intent().setComponent(ComponentName("com.vivo.permissionmanager",
                "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"))
        ))
    }

    private fun openHighPower() {
        openScreen(listOf(
            Intent().setComponent(ComponentName("com.vivo.abe",
                "com.vivo.abe.ExcessivePowerManagerActivity")),
            Intent().setComponent(ComponentName("com.iqoo.powersaving",
                "com.iqoo.powersaving.PowerSavingManagerActivity")),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        ))
    }

    private fun pickMode(e: Entry) {
        val rows = modes.map {
            val label = when (it.first) {
                -1 -> tr("自動（実際のFPSから選ぶ）", "Auto (pick from measured FPS)")
                0 -> tr("補間なし（Hz固定のみ）", "No interpolation (Hz lock only)")
                else -> "${it.first} → ${it.second} fps"
            }
            label to if (it.first == e.src && it.second == e.dst) "✓" else ""
        }
        rowDialog(e.label, rows) { i -> e.src = modes[i].first; e.dst = modes[i].second; changed() }
    }

    private fun pickApp() {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
        val search = EditText(this).apply {
            hint = tr("検索", "Search")
            setHintTextColor(pal.textSub); setTextColor(pal.text)
            textSize = 15f
            background = roundBg(pal.cardAlt, 24)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(listBox)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(480))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(search)
            addView(scroll)
        }
        lateinit var dialog: Dialog
        fun rebuild(q: String) {
            listBox.removeAllViews()
            val filtered = if (q.isEmpty()) apps else apps.filter {
                it.second.lowercase().contains(q) || it.first.lowercase().contains(q)
            }
            if (filtered.isEmpty()) {
                listBox.addView(labelText(
                    tr("見つからない", "No matches"), 14f, sub = true).apply {
                    gravity = Gravity.CENTER; setPadding(0, dp(16), 0, dp(16))
                })
                return
            }
            for ((pkg, label) in filtered) {
                val already = entries.any { it.pkg == pkg }
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = rippleBg(pal.cardAlt, 16)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(8) }
                    isClickable = true
                    alpha = if (already) 0.55f else 1f
                }
                val icon = ImageView(this@MainActivity).apply {
                    background = roundBg(pal.cardAlt, 12)
                    clipToOutline = true
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }
                try { icon.setImageDrawable(packageManager.getApplicationIcon(pkg)) }
                catch (_: Exception) {}
                row.addView(icon, LinearLayout.LayoutParams(dp(40), dp(40)))
                val texts = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, 0, 0)
                }
                texts.addView(TextView(this@MainActivity).apply {
                    text = label; textSize = 15f; typeface = Typeface.DEFAULT_BOLD
                    setTextColor(pal.text); maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                texts.addView(TextView(this@MainActivity).apply {
                    text = pkg; textSize = 11f; setTextColor(pal.textSub)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                whitelistBadge(pkg)?.let { texts.addView(badge(it)) }
                row.addView(texts, LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (already) row.addView(badge(tr("追加済み", "Added")))
                row.setOnClickListener {
                    if (!already) {
                        entries.add(Entry(pkg, label, 60, 120))
                        changed()
                    }
                    dialog.dismiss()
                }
                listBox.addView(row)
            }
        }
        rebuild("")
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                rebuild(s?.toString()?.lowercase() ?: "")
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        dialog = sheet(tr("アプリを選択", "Choose an app"), col)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // The setup wizard is an overlay, not an activity: back should step
        // back / close it instead of exiting the app.
        val back = setupBack
        if (setupOverlay != null && back != null) { back(); return }
        @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun startService() {
        if (WatchService.rootMode(this)) {
            WatchService.send(this, WatchService.ACTION_START)
            statusView.text = tr("接続中…", "Connecting…")
            return
        }
        if (!Shizuku.pingBinder()) {
            statusView.text = tr("Shizukuが起動してない。先にShizukuを起動してね", "Shizuku is not running. Start Shizuku first")
            return
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(1)
            statusView.text = tr("Shizukuの許可を出したら、もう一度「開始」を押してね", "Grant Shizuku permission, then tap Start again")
            return
        }
        WatchService.send(this, WatchService.ACTION_START)
        statusView.text = tr("接続中…", "Connecting…")
    }

    private fun stopService() {
        WatchService.send(this, WatchService.ACTION_STOP)
        statusView.text = tr("停止中", "Stopped")
    }
}
