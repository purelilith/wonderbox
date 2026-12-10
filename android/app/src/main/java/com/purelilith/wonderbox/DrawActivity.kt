package com.purelilith.wonderbox

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class DrawActivity : AppCompatActivity() {

    private lateinit var drawView: DrawView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_draw)

        val theme = AppTheme.current(this)
        val density = resources.displayMetrics.density

        findViewById<View>(R.id.drawRoot).setBackgroundColor(theme.bgScreen)
        AppTheme.styleLabel(findViewById(R.id.drawTitle), theme)

        drawView = findViewById(R.id.drawView)
        drawView.background = AppTheme.shape(theme.bgCard, theme.accent, 2f, 18f, density)

        val undoBtn = findViewById<Button>(R.id.undoButton)
        val clearBtn = findViewById<Button>(R.id.clearButton)
        val doneBtn = findViewById<Button>(R.id.doneButton)
        AppTheme.styleSecondaryButton(undoBtn, theme, density)
        AppTheme.styleSecondaryButton(clearBtn, theme, density)
        AppTheme.stylePrimaryButton(doneBtn, theme, density)

        buildPalette(findViewById(R.id.paletteRow))

        undoBtn.setOnClickListener { drawView.undo() }
        clearBtn.setOnClickListener { drawView.clear() }
        doneBtn.setOnClickListener { finishDrawing() }
    }

    private fun buildPalette(row: LinearLayout) {
        val density = resources.displayMetrics.density
        val sizePx = (48 * density).toInt()
        val marginPx = (6 * density).toInt()
        val colors = listOf(
            "#FFFFFF", "#E53935", "#FB8C00", "#FDD835",
            "#43A047", "#4FC3F7", "#BA68C8", "#A1887F"
        )
        for (hex in colors) {
            val dot = View(this)
            dot.layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                setMargins(marginPx, marginPx, marginPx, marginPx)
            }
            dot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor(hex))
                setStroke((2.5f * density).toInt(), Color.parseColor("#88FFFFFF"))
            }
            dot.setOnClickListener { drawView.color = Color.parseColor(hex) }
            row.addView(dot)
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
