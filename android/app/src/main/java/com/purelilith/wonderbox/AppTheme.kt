package com.purelilith.wonderbox

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView

enum class AccentTheme(
    val key: String,
    val label: String,
    val bgScreen: Int,
    val bgCard: Int,
    val bgInput: Int,
    val bgButtonSecondary: Int,
    val border: Int,
    val accent: Int,
    val onAccent: Int,
    val textPrimary: Int,
    val textSecondary: Int
) {
    GREEN(
        key = "green",
        label = "Зелёный",
        bgScreen = Color.parseColor("#0D1B17"),
        bgCard = Color.parseColor("#162B25"),
        bgInput = Color.parseColor("#0B1613"),
        bgButtonSecondary = Color.parseColor("#1D3830"),
        border = Color.parseColor("#2E574B"),
        accent = Color.parseColor("#47D18C"),
        onAccent = Color.parseColor("#07150E"),
        textPrimary = Color.parseColor("#F1FBF6"),
        textSecondary = Color.parseColor("#9CC2B5")
    ),
    SPACE_BLUE(
        key = "space_blue",
        label = "Космос",
        bgScreen = Color.parseColor("#090E1D"),
        bgCard = Color.parseColor("#121B36"),
        bgInput = Color.parseColor("#070B17"),
        bgButtonSecondary = Color.parseColor("#19264B"),
        border = Color.parseColor("#2E447A"),
        accent = Color.parseColor("#5B8CFF"),
        onAccent = Color.parseColor("#070D1F"),
        textPrimary = Color.parseColor("#F2F5FF"),
        textSecondary = Color.parseColor("#9EB0E0")
    ),
    PINK(
        key = "pink",
        label = "Розовый",
        bgScreen = Color.parseColor("#1A0E15"),
        bgCard = Color.parseColor("#2B1623"),
        bgInput = Color.parseColor("#140A10"),
        bgButtonSecondary = Color.parseColor("#3B1E30"),
        border = Color.parseColor("#633250"),
        accent = Color.parseColor("#FF69B4"),
        onAccent = Color.parseColor("#1E0713"),
        textPrimary = Color.parseColor("#FFF2F8"),
        textSecondary = Color.parseColor("#D8A6BE")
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
        radiusDp: Float = 18f,
        density: Float
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fillColor)
        cornerRadius = radiusDp * density
        if (strokeColor != null) {
            setStroke((strokeWidthDp * density).toInt().coerceAtLeast(1), strokeColor)
        }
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

    fun stylePrimaryButton(btn: Button, theme: AccentTheme, density: Float) {
        btn.background = shape(theme.accent, null, 0f, 18f, density)
        btn.setTextColor(theme.onAccent)
        btn.backgroundTintList = null
    }

    fun styleSecondaryButton(btn: Button, theme: AccentTheme, density: Float) {
        btn.background = shape(theme.bgButtonSecondary, theme.border, 1.5f, 18f, density)
        btn.setTextColor(theme.textPrimary)
        btn.backgroundTintList = null
    }

    fun styleCard(view: View, theme: AccentTheme, density: Float) {
        view.background = shape(theme.bgCard, theme.border, 1.5f, 18f, density)
    }

    fun styleInput(edit: EditText, theme: AccentTheme, density: Float) {
        edit.background = shape(theme.bgInput, theme.border, 1.5f, 16f, density)
        edit.setTextColor(theme.textPrimary)
        edit.setHintTextColor(theme.textSecondary)
    }

    fun styleLabel(tv: TextView, theme: AccentTheme, secondary: Boolean = false) {
        tv.setTextColor(if (secondary) theme.textSecondary else theme.textPrimary)
    }
}
