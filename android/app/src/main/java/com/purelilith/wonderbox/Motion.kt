package com.purelilith.wonderbox

import android.app.Activity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator

/** Мелкие анимации: появление карточек, нажатие, вход контента при смене вкладки. */
object Motion {
    const val EXTRA_FROM = "dock_from"

    /** Карточки по очереди выплывают снизу. Не играет, если пришли с вкладки нижней панели. */
    fun rise(activity: Activity, views: List<View>) {
        if (activity.intent.getIntExtra(EXTRA_FROM, -1) >= 0) return
        val d = activity.resources.displayMetrics.density
        views.forEachIndexed { i, v ->
            v.alpha = 0f
            v.translationY = 24 * d
            v.animate().alpha(1f).translationY(0f).setStartDelay(60L * i).setDuration(380)
                .setInterpolator(DecelerateInterpolator(1.6f)).start()
        }
    }

    /** Упругое «вдавливание» при нажатии. Клики не перехватывает. */
    @Suppress("ClickableViewAccessibility")
    fun press(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    view.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(220)
                        .setInterpolator(OvershootInterpolator(3f)).start()
            }
            false
        }
    }

    /** Содержимое экрана (всё, кроме нижней панели) мягко заезжает со стороны вкладки. */
    fun enterContent(activity: Activity, host: View, to: Int) {
        val from = activity.intent.getIntExtra(EXTRA_FROM, -1)
        if (from < 0 || host.getTag(R.id.dockHost) != null) return
        host.setTag(R.id.dockHost, true)
        val parent = host.parent as? android.view.ViewGroup ?: return
        val d = activity.resources.displayMetrics.density
        val dir = if (to >= from) 1f else -1f
        for (i in 0 until parent.childCount) {
            val c = parent.getChildAt(i)
            if (c === host || c.tag == "wallpaper") continue
            c.alpha = 0f
            c.translationX = dir * 40 * d
            c.animate().alpha(1f).translationX(0f).setDuration(300)
                .setInterpolator(DecelerateInterpolator(1.8f)).start()
        }
    }
}
