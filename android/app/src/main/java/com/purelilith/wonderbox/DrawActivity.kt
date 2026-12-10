package com.purelilith.wonderbox

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class DrawActivity : AppCompatActivity() {

    private lateinit var drawView: DrawView
    private val dots = mutableListOf<Pair<View, String>>()
    private var selectedHex = "#222222"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_draw)

        val theme = AppTheme.current(this)
        val density = resources.displayMetrics.density

        findViewById<View>(R.id.drawRoot).setBackgroundColor(theme.bgScreen)

        // Шапка в цвете темы
        val title = findViewById<TextView>(R.id.drawTitle)
        title.background = AppTheme.shape(theme.bgHud, theme.border, 1.5f, 22f, density)
        title.setTextColor(theme.titleGold)

        // Лист для рисунка: светлая "бумага" с толстой рамкой цвета темы
        drawView = findViewById(R.id.drawView)
        drawView.background = AppTheme.shape(Color.parseColor("#F7F4EA"), theme.lightFill, 5f, 28f, density)

        // Панель с цветами и кнопками
        AppTheme.styleCard(findViewById(R.id.paletteCard), theme, density)

        val undoBtn = findViewById<Button>(R.id.undoButton)
        val clearBtn = findViewById<Button>(R.id.clearButton)
        val doneBtn = findViewById<Button>(R.id.doneButton)

        for (b in listOf(undoBtn, clearBtn)) {
            b.background = AppTheme.shape(theme.lightFill, theme.lightStroke, 2f, 18f, density)
            b.setTextColor(Color.parseColor("#23332E"))
            b.backgroundTintList = null
            b.stateListAnimator = null
        }
        AppTheme.styleCtaButton(doneBtn, theme, density)
        doneBtn.stateListAnimator = null

        buildPalette(findViewById(R.id.paletteRow))

        undoBtn.setOnClickListener { drawView.undo() }
        clearBtn.setOnClickListener { drawView.clear() }
        doneBtn.setOnClickListener { finishDrawing() }
    }

    private fun buildPalette(row: LinearLayout) {
        val density = resources.displayMetrics.density
        val sizePx = (34 * density).toInt()
        val colors = listOf(
            "#222222", "#E53935", "#FB8C00", "#FDD835",
            "#43A047", "#1E88E5", "#8E24AA", "#6D4C41"
        )
        for (hex in colors) {
            // Каждый кружок в своей ячейке одинаковой ширины, чтобы все 8 цветов помещались
            val cell = FrameLayout(this)
            cell.layoutParams = LinearLayout.LayoutParams(0, (44 * density).toInt(), 1f)
            val dot = View(this)
            dot.layoutParams = FrameLayout.LayoutParams(sizePx, sizePx, Gravity.CENTER)
            dot.setOnClickListener {
                selectedHex = hex
                drawView.color = Color.parseColor(hex)
                refreshDots()
            }
            cell.addView(dot)
            row.addView(cell)
            dots.add(dot to hex)
        }
        drawView.color = Color.parseColor(selectedHex)
        refreshDots()
    }

    /** Выбранный цвет крупнее и с толстой белой обводкой. */
    private fun refreshDots() {
        val density = resources.displayMetrics.density
        for ((v, hex) in dots) {
            val sel = hex == selectedHex
            v.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor(hex))
                setStroke(((if (sel) 4f else 2f) * density).toInt(), Color.WHITE)
            }
            v.scaleX = if (sel) 1.2f else 1f
            v.scaleY = if (sel) 1.2f else 1f
        }
    }

    private fun finishDrawing() {
        val sprite = listOf(256, 160, 96)
            .firstNotNullOfOrNull { s -> drawView.exportPngDataUrl(s)?.takeIf { it.length <= 250_000 } }

        if (sprite == null) {
            Toast.makeText(this, "Сначала нарисуй героя! ✏️", Toast.LENGTH_SHORT).show()
            return
        }
        setResult(RESULT_OK, Intent().putExtra("sprite", sprite))
        finish()
    }
}
