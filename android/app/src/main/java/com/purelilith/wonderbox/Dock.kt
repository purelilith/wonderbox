package com.purelilith.wonderbox

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Нижняя панель: Мастерская · Лента · Студия · Профиль. Цвета берёт из выбранной темы. */
object Dock {
    const val HOME = 0
    const val FEED = 1
    const val STUDIO = 2
    const val PROFILE = 3

    private val tabs = listOf("🛠" to "Мастерская", "🌍" to "Лента", "✏️" to "Студия", "👤" to "Профиль")

    fun attach(activity: Activity, host: FrameLayout, selected: Int) {
        val theme = AppTheme.current(activity)
        val d = activity.resources.displayMetrics.density
        host.removeAllViews()

        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = AppTheme.shape(theme.bgBar, theme.border, 1.5f, 28f, d)
            setPadding((6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt())
        }
        tabs.forEachIndexed { i, (icon, name) ->
            val on = i == selected
            val item = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumHeight = (56 * d).toInt()
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins((3 * d).toInt(), 0, (3 * d).toInt(), 0) }
                background = if (on) AppTheme.gradientCta(theme, d) else null
                contentDescription = name
            }
            val ic = TextView(activity).apply { text = icon; textSize = 22f; gravity = Gravity.CENTER }
            item.addView(ic)
            item.addView(TextView(activity).apply {
                text = name
                textSize = 11f
                typeface = Fonts.semibold(activity)
                gravity = Gravity.CENTER
                setTextColor(if (on) theme.onCta else theme.textSecondary)
            })
            Motion.press(item)
            item.setOnClickListener {
                if (!on) {
                    it.animate().scaleX(1.08f).scaleY(1.08f).setDuration(110).withEndAction { go(activity, selected, i) }.start()
                }
            }
            bar.addView(item)
            if (on && activity.intent.getIntExtra(Motion.EXTRA_FROM, -1) >= 0 && host.getTag(R.id.dockHost) == null) {
                item.scaleX = 0.85f; item.scaleY = 0.85f
                item.animate().scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(OvershootInterpolator(2.5f)).start()
                ic.translationY = 6 * d
                ic.animate().translationY(0f).setDuration(420).setInterpolator(OvershootInterpolator(4f)).start()
            }
        }
        host.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins((12 * d).toInt(), (6 * d).toInt(), (12 * d).toInt(), (10 * d).toInt()) })
        host.setBackgroundColor(Color.TRANSPARENT)
        Motion.enterContent(activity, host, selected)
    }

    /** Мастерская всегда внизу стека: на неё возвращаемся, остальные вкладки заменяют друг друга. */
    @Suppress("DEPRECATION")
    private fun go(activity: Activity, from: Int, to: Int) {
        val target = when (to) {
            HOME -> MainActivity::class.java
            FEED -> FeedActivity::class.java
            STUDIO -> StudioActivity::class.java
            else -> ProfileActivity::class.java
        }
        val intent = Intent(activity, target).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            .putExtra(Motion.EXTRA_FROM, from)
        if (to == HOME) intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        activity.startActivity(intent)
        if (from != HOME && to != HOME) activity.finish()
        activity.overridePendingTransition(0, 0)
    }
}
