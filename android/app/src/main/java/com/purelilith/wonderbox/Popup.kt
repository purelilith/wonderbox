package com.purelilith.wonderbox

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView

/** Свои окошки и подсказки в цветах темы вместо белых системных. */
object Popup {
    private const val TOAST_TAG = "popupToast"

    /** Короткая подсказка внизу экрана, сама исчезает. */
    fun toast(activity: Activity, message: String) {
        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        root.findViewWithTag<View>(TOAST_TAG)?.let { root.removeView(it) }
        val theme = AppTheme.current(activity)
        val d = activity.resources.displayMetrics.density
        val view = text(activity, message, 16f, theme.textPrimary).apply {
            tag = TOAST_TAG
            background = AppTheme.shape(theme.bgBar, theme.border, 2f, 18f, d)
            elevation = 12 * d
        }
        val lp = FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        lp.setMargins(Ui.dp(activity, 24f), 0, Ui.dp(activity, 24f), Ui.dp(activity, 110f))
        root.addView(view, lp)
        view.postDelayed({ root.removeView(view) }, 2800)
    }

    /**
     * Окошко с заголовком, текстом, полем ввода (по желанию) и крупными кнопками.
     * Первая кнопка главная. Нажатие на любую кнопку закрывает окошко.
     */
    fun show(
        activity: Activity,
        title: String,
        message: String = "",
        buttons: List<Pair<String, () -> Unit>>,
        input: EditText? = null,
        cancelable: Boolean = true,
        onDismiss: (() -> Unit)? = null     // вызывается, когда окошко закрылось любым способом (кнопка, тап мимо, «назад»)
    ) {
        val theme = AppTheme.current(activity)
        val d = activity.resources.displayMetrics.density
        val dialog = Dialog(activity)
        val card = card(activity)
        card.addView(text(activity, title, 20f, theme.titleGold))
        if (message.isNotBlank()) card.addView(text(activity, message, 16f, theme.textPrimary))
        if (input != null) {
            AppTheme.styleLightInput(input, d)
            input.filters = arrayOf(InputFilter.LengthFilter(200))   // столько же принимает сервер
            input.setPadding(Ui.dp(activity, 14f), Ui.dp(activity, 12f), Ui.dp(activity, 14f), Ui.dp(activity, 12f))
            card.addView(input, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(activity, 8f) })
        }
        buttons.forEachIndexed { i, (label, action) ->
            val b = Button(activity).apply {
                text = label
                textSize = 16f
                isAllCaps = false
                stateListAnimator = null
                setOnClickListener { dialog.dismiss(); action() }
            }
            if (i == 0) AppTheme.styleCtaButton(b, theme, d) else {
                b.background = AppTheme.shape(theme.lightFill, theme.lightStroke, 2f, 18f, d)
                b.backgroundTintList = null
                b.setTextColor(Color.parseColor("#23332E"))
            }
            card.addView(b, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(activity, 8f) })
        }
        dialog.setCancelable(cancelable)
        if (onDismiss != null) dialog.setOnDismissListener { onDismiss() }
        open(activity, dialog, card)
    }

    /** Окошко ожидания. Возвращает само окошко и надпись, которую можно менять. */
    fun loading(activity: Activity, first: String): Pair<Dialog, TextView> {
        val dialog = Dialog(activity)
        val card = card(activity)
        val label = text(activity, first, 20f, AppTheme.current(activity).textPrimary)
        card.addView(ProgressBar(activity))
        card.addView(label)
        dialog.setCancelable(false)
        open(activity, dialog, card)
        return dialog to label
    }

    private fun card(activity: Activity) = LinearLayout(activity).apply {
        val theme = AppTheme.current(activity)
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val p = Ui.dp(activity, 20f)
        setPadding(p, p, p, p)
        background = AppTheme.shape(theme.bgScreen, theme.border, 2f, 26f, activity.resources.displayMetrics.density)
    }

    private fun text(activity: Activity, value: String, size: Float, color: Int) = TextView(activity).apply {
        text = value
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER
        val p = Ui.dp(activity, 8f)
        setPadding(p * 2, p, p * 2, p)
    }

    private fun open(activity: Activity, dialog: Dialog, card: View) {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(ScrollView(activity).apply { addView(card) })
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
        dialog.window?.setLayout((activity.resources.displayMetrics.widthPixels * 0.9f).toInt(), -2)
    }
}
