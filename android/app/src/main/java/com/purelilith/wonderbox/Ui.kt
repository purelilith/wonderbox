package com.purelilith.wonderbox

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Outline
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** Мелкие помощники для экранов ленты, квеста и профиля. */
object Ui {
    /** WebView показывает только нашу игру из приложения: без файлов телефона, сети и чужих страниц. */
    fun lockDown(web: android.webkit.WebView) {
        web.settings.allowFileAccess = false
        web.settings.mediaPlaybackRequiresUserGesture = false   // звуки игры с самого начала
        web.settings.allowContentAccess = false
        web.settings.blockNetworkLoads = true
        web.settings.textZoom = 100                              // игра не зависит от размера шрифта в настройках телефона
    }

    /** Масштаб шрифта из настроек телефона держим в разумных рамках: огромный или крошечный шрифт не ломает вёрстку. */
    fun clampFontScale(base: Context, min: Float = 0.85f, max: Float = 1.15f): Context {
        val cur = base.resources.configuration.fontScale
        val fixed = cur.coerceIn(min, max)
        if (fixed == cur) return base
        val cfg = Configuration(base.resources.configuration).apply { fontScale = fixed }
        return base.createConfigurationContext(cfg)
    }

    fun dp(ctx: Context, v: Float): Int = (v * ctx.resources.displayMetrics.density).toInt()

    /** Android 15+ рисует приложение под системными панелями: отступаем от них на корневом контейнере. */
    fun fitSystemBars(root: View) {
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsetsCompat.CONSUMED
        }
    }

    /** Скруглённые углы вместе с содержимым (WebView внутри карточки тоже обрежется). */
    fun roundCorners(view: View, radiusDp: Float) {
        val r = radiusDp * view.resources.displayMetrics.density
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, r)
            }
        }
        view.clipToOutline = true
    }

    /** 1234 -> 1.2K */
    fun count(n: Int): String = when {
        n >= 1_000_000 -> "%.1fM".format(n / 1_000_000f)
        n >= 1000 -> "%.1fK".format(n / 1000f)
        else -> n.toString()
    }

    fun parseColor(hex: String?, fallback: Int): Int =
        try { Color.parseColor(hex) } catch (e: Exception) { fallback }
}

object Anim {
    /** «Хлопок»: быстро увеличить и вернуть на место (лайк, награда, трофей). */
    fun pop(v: View, from: Float = 0.5f, durationMs: Long = 420) {
        v.animate().cancel()
        v.scaleX = from
        v.scaleY = from
        v.animate().scaleX(1f).scaleY(1f).setDuration(durationMs).setInterpolator(OvershootInterpolator(3f)).start()
    }

    /** Текст «печатается». Ещё не показанные буквы прозрачные, поэтому строки не прыгают. */
    fun typewriter(tv: TextView, full: String, charMs: Long = 28): ValueAnimator {
        val a = ValueAnimator.ofInt(0, full.length)
        a.duration = (full.length * charMs).coerceIn(300L, 6000L)
        a.interpolator = LinearInterpolator()
        a.addUpdateListener {
            val n = it.animatedValue as Int
            val s = SpannableString(full)
            if (n < full.length) s.setSpan(ForegroundColorSpan(Color.TRANSPARENT), n, full.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            tv.text = s
        }
        a.start()
        return a
    }

    /** Стрелка «свайпни вверх», которая подпрыгивает. */
    fun bounce(v: View): ObjectAnimator {
        val a = ObjectAnimator.ofFloat(v, View.TRANSLATION_Y, 0f, -14f * v.resources.displayMetrics.density)
        a.duration = 650
        a.repeatCount = ValueAnimator.INFINITE
        a.repeatMode = ValueAnimator.REVERSE
        a.interpolator = AccelerateDecelerateInterpolator()
        a.start()
        return a
    }

    /** Мягкое покачивание героя на заставке. */
    fun bob(v: View): ObjectAnimator {
        val a = ObjectAnimator.ofFloat(v, View.TRANSLATION_Y, -8f * v.resources.displayMetrics.density, 8f * v.resources.displayMetrics.density)
        a.duration = 1500
        a.repeatCount = ValueAnimator.INFINITE
        a.repeatMode = ValueAnimator.REVERSE
        a.interpolator = AccelerateDecelerateInterpolator()
        a.start()
        return a
    }
}
