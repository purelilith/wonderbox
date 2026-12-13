package com.purelilith.wonderbox

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ImageSpan
import androidx.core.content.ContextCompat

/**
 * Свои картинки вместо смайликов: сердечко, закладка, глазик.
 * Чтобы поставить свою, замени файл с тем же именем в res/drawable-nodpi:
 *   ic_like.png / ic_like_on.png   сердечко (не стоит / стоит)
 *   ic_save.png / ic_save_on.png   закладка «Избранное» (не стоит / стоит)
 *   ic_views.png                   просмотры
 * Везде в приложении (лента, профиль, финал квеста) картинки берутся отсюда.
 */
object Icons {
    val LIKE = R.drawable.ic_like
    val LIKE_ON = R.drawable.ic_like_on
    val SAVE = R.drawable.ic_save
    val SAVE_ON = R.drawable.ic_save_on
    val VIEWS = R.drawable.ic_views

    /** Только картинка (для вставки в строку). Высота sizeDp, пропорции сохраняются. */
    fun icon(ctx: Context, res: Int, sizeDp: Float): CharSequence {
        val d = ContextCompat.getDrawable(ctx, res)?.mutate() ?: return ""
        val h = (sizeDp * ctx.resources.displayMetrics.density).toInt().coerceAtLeast(1)
        val ratio = if (d.intrinsicHeight > 0) d.intrinsicWidth.toFloat() / d.intrinsicHeight else 1f
        d.setBounds(0, 0, (h * ratio).toInt().coerceAtLeast(1), h)
        val s = SpannableStringBuilder("￼")
        s.setSpan(CenterImageSpan(d), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return s
    }

    /** Картинка + пробел + текст: «[сердечко] 12». */
    fun label(ctx: Context, res: Int, text: CharSequence, sizeDp: Float = 20f): CharSequence =
        SpannableStringBuilder().append(icon(ctx, res, sizeDp)).append(" ").append(text)

    /** Твоя картинка drawable-nodpi/[name].png, а пока файла нет, смайлик [emoji]. */
    fun custom(ctx: Context, name: String, emoji: String, sizeDp: Float = 22f): CharSequence {
        val res = ctx.resources.getIdentifier(name, "drawable", ctx.packageName)
        return if (res != 0) icon(ctx, res, sizeDp) else emoji
    }

    fun joystick(ctx: Context, sizeDp: Float = 22f) = custom(ctx, "ic_joystick", "🎮", sizeDp)
    fun trophy(ctx: Context, sizeDp: Float = 22f) = custom(ctx, "ic_trophy", "🏆", sizeDp)

    /** Картинка, текст, ещё картинка, текст... Например: icons(ctx, 18f, LIKE_ON to "3", VIEWS to "10"). */
    fun row(ctx: Context, sizeDp: Float, vararg parts: Pair<Int, String>): CharSequence {
        val b = SpannableStringBuilder()
        parts.forEachIndexed { i, (res, text) ->
            if (i > 0) b.append("   ")
            b.append(icon(ctx, res, sizeDp)).append(" ").append(text)
        }
        return b
    }

    /** Картинка по центру строки (обычный ImageSpan прижимает её к низу). */
    private class CenterImageSpan(d: Drawable) : ImageSpan(d, ALIGN_BOTTOM) {
        override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
            val b = drawable.bounds
            if (fm != null) {
                val mid = (fm.ascent + fm.descent) / 2
                fm.ascent = minOf(fm.ascent, mid - b.height() / 2)
                fm.descent = maxOf(fm.descent, mid + b.height() / 2)
                fm.top = fm.ascent
                fm.bottom = fm.descent
            }
            return b.right
        }

        override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
            val b = drawable
            val fm = paint.fontMetricsInt
            val centerY = y + (fm.ascent + fm.descent) / 2f
            canvas.save()
            canvas.translate(x, centerY - b.bounds.height() / 2f)
            b.draw(canvas)
            canvas.restore()
        }
    }
}
