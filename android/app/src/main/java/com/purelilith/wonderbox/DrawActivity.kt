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

        drawView = findViewById(R.id.drawView)
        buildPalette(findViewById(R.id.paletteRow))

        findViewById<Button>(R.id.undoButton).setOnClickListener { drawView.undo() }
        findViewById<Button>(R.id.clearButton).setOnClickListener { drawView.clear() }
        findViewById<Button>(R.id.doneButton).setOnClickListener { finishDrawing() }
    }

    // Цветные кружки создаём кодом, чтобы не писать 8 одинаковых кусков XML
    private fun buildPalette(row: LinearLayout) {
        val density = resources.displayMetrics.density
        val sizePx = (48 * density).toInt()
        val marginPx = (6 * density).toInt()
        val colors = listOf(
            "#222222", "#E53935", "#FB8C00", "#FDD835",
            "#43A047", "#1E88E5", "#8E24AA", "#6D4C41"
        )
        for (hex in colors) {
            val dot = View(this)
            dot.layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                setMargins(marginPx, marginPx, marginPx, marginPx)
            }
            dot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor(hex))
                setStroke((3 * density).toInt(), Color.WHITE)
            }
            dot.setOnClickListener { drawView.color = Color.parseColor(hex) }
            row.addView(dot)
        }
    }

    private fun finishDrawing() {
        // Пробуем 256 пикселей; если файл вышел слишком тяжёлым, уменьшаем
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
