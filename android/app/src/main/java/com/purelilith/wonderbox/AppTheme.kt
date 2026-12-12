package com.purelilith.wonderbox

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.view.ViewGroup

enum class AccentTheme(
    val key: String,
    val label: String,
    val bgScreen: Int,
    val bgHud: Int,
    val bgBar: Int,
    val border: Int,
    val titleGold: Int,
    val ctaStart: Int,
    val ctaEnd: Int,
    val ctaStroke: Int,
    val onCta: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val dotColor: Int,
    val islandRes: Int,
    val lightFill: Int,
    val lightStroke: Int
) {
    GREEN(
        key = "green",
        label = "Зелёный",
        bgScreen = Color.parseColor("#163331"),
        bgHud = Color.parseColor("#283E3C"),
        bgBar = Color.parseColor("#2A4644"),
        border = Color.parseColor("#4D7370"),
        titleGold = Color.parseColor("#F5DF7B"),
        ctaStart = Color.parseColor("#FFE885"),
        ctaEnd = Color.parseColor("#F3BE38"),
        ctaStroke = Color.parseColor("#FFF6C7"),
        onCta = Color.parseColor("#232012"),
        textPrimary = Color.parseColor("#F4FAF8"),
        textSecondary = Color.parseColor("#B6D4CE"),
        dotColor = Color.parseColor("#57C986"),
        islandRes = R.drawable.island_green,
        lightFill = Color.parseColor("#E8F0DC"),
        lightStroke = Color.parseColor("#F5FAEE")
    ),
    SPACE_BLUE(
        key = "space_blue",
        label = "Синий",
        bgScreen = Color.parseColor("#0E1830"),
        bgHud = Color.parseColor("#1A284A"),
        bgBar = Color.parseColor("#1E2F57"),
        border = Color.parseColor("#4362A8"),
        titleGold = Color.parseColor("#9CC2FF"),
        ctaStart = Color.parseColor("#8AB8FF"),
        ctaEnd = Color.parseColor("#528BFF"),
        ctaStroke = Color.parseColor("#D6E6FF"),
        onCta = Color.parseColor("#0B152B"),
        textPrimary = Color.parseColor("#F2F6FF"),
        textSecondary = Color.parseColor("#ADC0EB"),
        dotColor = Color.parseColor("#5B8CFF"),
        islandRes = R.drawable.island_blue,
        lightFill = Color.parseColor("#DCEBFA"),
        lightStroke = Color.parseColor("#F2F8FF")
    ),
    PINK(
        key = "pink",
        label = "Розовый",
        bgScreen = Color.parseColor("#291421"),
        bgHud = Color.parseColor("#3D1E32"),
        bgBar = Color.parseColor("#47233A"),
        border = Color.parseColor("#874870"),
        titleGold = Color.parseColor("#FFB3D9"),
        ctaStart = Color.parseColor("#FF99CC"),
        ctaEnd = Color.parseColor("#F059A3"),
        ctaStroke = Color.parseColor("#FFD6EB"),
        onCta = Color.parseColor("#290919"),
        textPrimary = Color.parseColor("#FFF2F8"),
        textSecondary = Color.parseColor("#E3B1CA"),
        dotColor = Color.parseColor("#FF69B4"),
        islandRes = R.drawable.island_pink,
        lightFill = Color.parseColor("#FADCE8"),
        lightStroke = Color.parseColor("#FFF2F8")
    );

    companion object {
        fun fromKey(key: String?): AccentTheme =
            entries.firstOrNull { it.key == key } ?: GREEN
    }
}

object AppTheme {
    fun current(activity: Activity): AccentTheme =
        AccentTheme.fromKey(Session.themeKey(activity))

    fun shape(
        fillColor: Int,
        strokeColor: Int? = null,
        strokeWidthDp: Float = 1.5f,
        radiusDp: Float = 16f,
        density: Float
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fillColor)
        cornerRadius = radiusDp * density
        if (strokeColor != null) {
            setStroke((strokeWidthDp * density).toInt().coerceAtLeast(1), strokeColor)
        }
    }

    fun gradientCta(theme: AccentTheme, density: Float): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(theme.ctaStart, theme.ctaEnd)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 18f * density
            setStroke((2f * density).toInt().coerceAtLeast(1), theme.ctaStroke)
        }

    fun circle(
        fillColor: Int,
        strokeColor: Int,
        strokeWidthDp: Float = 2.5f,
        density: Float
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fillColor)
        setStroke((strokeWidthDp * density).toInt().coerceAtLeast(1), strokeColor)
    }

    /** Статус-бар и панель навигации в цвет темы. */
    fun applySystemBars(activity: Activity) {
        val c = current(activity).bgScreen
        val w = activity.window
        w.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(c))
        @Suppress("DEPRECATION") run {
            w.statusBarColor = c
            w.navigationBarColor = c
        }
        val light = androidx.core.graphics.ColorUtils.calculateLuminance(c) > 0.5
        val ctl = androidx.core.view.WindowCompat.getInsetsController(w, w.decorView)
        ctl.isAppearanceLightStatusBars = light
        ctl.isAppearanceLightNavigationBars = light
    }

    /** Обои и цвет темы под всем экраном. Корень экрана становится прозрачным. */
    fun applyWallpaper(activity: Activity) {
        val theme = current(activity)
        applySystemBars(activity)
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        content.setBackgroundColor(theme.bgScreen)
        for (i in 0 until content.childCount) {
            val c = content.getChildAt(i)
            if (c.tag != "wallpaper") c.background = null
        }
        if (content.findViewWithTag<View>("wallpaper") != null) return
        val id = activity.resources.getIdentifier("bg_wallpaper", "drawable", activity.packageName)
        if (id == 0) return
        content.addView(ImageView(activity).apply {
            tag = "wallpaper"
            setImageResource(id)
            scaleType = ImageView.ScaleType.CENTER_CROP
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, 0, ViewGroup.LayoutParams(-1, -1))
    }

    fun styleCtaButton(btn: Button, theme: AccentTheme, density: Float) {
        btn.background = gradientCta(theme, density)
        btn.setTextColor(theme.onCta)
        btn.backgroundTintList = null
    }

    fun styleCard(view: View, theme: AccentTheme, density: Float) {
        view.background = shape(theme.bgBar, theme.border, 1.5f, 18f, density)
    }

    fun styleLightInput(edit: EditText, density: Float) {
        edit.background = shape(Color.parseColor("#F2EFE4"), null, 0f, 14f, density)
        edit.setTextColor(Color.parseColor("#2B3834"))
        edit.setHintTextColor(Color.parseColor("#6A7B75"))
    }

    fun styleLabel(tv: TextView, theme: AccentTheme, secondary: Boolean = false) {
        tv.setTextColor(if (secondary) theme.textSecondary else theme.textPrimary)
    }

    /** Ряд крупных цветных кружков: розовый, зелёный, синий. Нажал - тема сразу сменилась. */
    fun buildThemeDots(row: android.widget.LinearLayout, activity: Activity, sizeDp: Int, onChange: () -> Unit) {
        row.removeAllViews()
        val d = activity.resources.displayMetrics.density
        val size = (sizeDp * d).toInt()
        val margin = (8 * d).toInt()
        val active = current(activity)
        val order = listOf(AccentTheme.PINK, AccentTheme.GREEN, AccentTheme.SPACE_BLUE)
        for (t in order) {
            val dot = View(activity)
            dot.layoutParams = android.widget.LinearLayout.LayoutParams(size, size).apply {
                setMargins(margin, margin, margin, margin)
            }
            val sel = t == active
            dot.background = circle(
                t.dotColor,
                if (sel) Color.WHITE else Color.parseColor("#80FFFFFF"),
                if (sel) 4f else 1.5f,
                d
            )
            dot.scaleX = if (sel) 1.15f else 1f
            dot.scaleY = if (sel) 1.15f else 1f
            dot.contentDescription = t.label
            dot.setOnClickListener {
                Session.setThemeKey(activity, t.key)
                onChange()
            }
            row.addView(dot)
        }
    }

    /** Светлые "медальоны", пилюли и мини-кнопки красим в цвет выбранной темы (ищем по tag). */
    fun tintLight(root: View, theme: AccentTheme, density: Float) {
        when (root.tag) {
            "medOuter" -> root.background = circle(theme.lightFill, theme.lightStroke, 2.5f, density)
            "medInner" -> root.background = circle(Color.parseColor("#FBFCFA"), theme.lightFill, 1.5f, density)
            "pill" -> root.background = shape(Color.parseColor("#F7F9F8"), theme.lightFill, 2f, 14f, density)
            "tile" -> root.background = shape(theme.lightFill, theme.lightStroke, 1.5f, 14f, density)
        }
        if (root is ViewGroup) for (i in 0 until root.childCount) tintLight(root.getChildAt(i), theme, density)
    }
}