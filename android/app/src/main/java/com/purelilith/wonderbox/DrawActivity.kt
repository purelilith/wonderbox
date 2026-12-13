package com.purelilith.wonderbox

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import androidx.appcompat.app.AppCompatActivity

class DrawActivity : AppCompatActivity() {

    /** Что можно нарисовать: ключ для игры, подпись вкладки и объяснение для ребёнка. */
    private class Part(val key: String, val tab: String, val title: String, val hint: String)

    private val parts = listOf(
        Part("hero", "🦸 Герой", "✏️ Нарисуй героя", "Это ты в игре! Героем ты управляешь пальцем."),
        Part("enemy", "👾 Враг", "✏️ Нарисуй врага", "Враг мешает. Коснёшься его и потеряешь сердечко ❤️"),
        Part("item", "⭐ Предмет", "✏️ Нарисуй предмет", "Это сокровище. Лови его, чтобы получать очки!"),
        Part("background", "🏞 Фон", "✏️ Нарисуй фон", "Это мир вокруг: небо, траву, море. 🪣 красит весь лист, 🖌 делает кисть толще.")
    )
    private val sheets = mutableListOf<DrawView>()     // у каждой вкладки свой лист
    private val tabs = mutableListOf<Button>()
    private lateinit var drawView: DrawView            // лист открытой вкладки
    private var current = 0
    private val dots = mutableListOf<Pair<View, String>>()
    private var selectedHex = "#222222"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_draw)

        val theme = AppTheme.current(this)
        val density = resources.displayMetrics.density

        AppTheme.applyWallpaper(this)

        // Шапка в цвете темы
        val title = findViewById<TextView>(R.id.drawTitle)
        title.background = AppTheme.shape(theme.bgHud, theme.border, 1.5f, 22f, density)
        title.setTextColor(theme.titleGold)

        // Назад: если что-то нарисовано, сначала спрашиваем, чтобы рисунок не пропал случайно
        findViewById<ImageView>(R.id.backButton).apply {
            Ui.roundCorners(this, 22f)
            setOnClickListener {
                if (sheets.all { it.isEmpty }) finish()
                else Popup.show(this@DrawActivity, "⬅️ Выйти?", "Рисунки не сохранятся.",
                    listOf("Выйти" to { finish() }, "Остаться" to {}))
            }
        }

        // Листы для рисунков: светлая "бумага" с толстой рамкой цвета темы
        val holder = findViewById<FrameLayout>(R.id.sheetHolder)
        val tabRow = findViewById<LinearLayout>(R.id.tabRow)
        parts.forEachIndexed { i, part ->
            val sheet = DrawView(this)
            sheet.background = AppTheme.shape(Color.parseColor("#FFFCF2"), null, 0f, 28f, density)
            // рамка поверх рисунка, чтобы заливка фона её не закрашивала
            sheet.foreground = AppTheme.shape(Color.TRANSPARENT, theme.ctaStart, 5f, 28f, density)
            Ui.roundCorners(sheet, 28f)
            holder.addView(sheet, FrameLayout.LayoutParams(-1, -1))
            sheet.onChange = { refreshTabs() }
            sheets.add(sheet)
            val tab = Button(this).apply {
                textSize = 12f
                isAllCaps = false
                maxLines = 2
                minWidth = 0; minimumWidth = 0
                setPadding(0, 0, 0, 0)
                stateListAnimator = null
                setOnClickListener { select(i) }
            }
            tabRow.addView(tab, LinearLayout.LayoutParams(0, Ui.dp(this, 60f), 1f)
                .apply { marginStart = Ui.dp(this@DrawActivity, 3f); marginEnd = Ui.dp(this@DrawActivity, 3f) })
            tabs.add(tab)
        }
        drawView = sheets[0]

        // Подсказка в "облачке" цвета темы
        findViewById<TextView>(R.id.drawHint).apply {
            background = AppTheme.shape(theme.bgBar, theme.border, 1.5f, 16f, density)
            setTextColor(theme.textPrimary)
        }

        // Панель с цветами и кнопками
        AppTheme.styleCard(findViewById(R.id.paletteCard), theme, density)

        val undoBtn = findViewById<Button>(R.id.undoButton)
        val clearBtn = findViewById<Button>(R.id.clearButton)
        val doneBtn = findViewById<Button>(R.id.doneButton)
        val fillBtn = findViewById<Button>(R.id.fillButton)
        val brushBtn = findViewById<Button>(R.id.brushButton)

        for (b in listOf(brushBtn, fillBtn, undoBtn, clearBtn)) {
            b.background = AppTheme.shape(theme.lightFill, theme.lightStroke, 2f, 18f, density)
            b.backgroundTintList = null
            b.stateListAnimator = null
            b.setTextColor(Color.parseColor("#23332E"))
            Motion.press(b)
        }
        AppTheme.styleCtaButton(doneBtn, theme, density)
        doneBtn.stateListAnimator = null

        buildPalette(findViewById(R.id.paletteRow))

        fillBtn.setOnClickListener { drawView.fill() }
        brushBtn.setOnClickListener {
            drawView.thick = !drawView.thick
            brushBtn.text = brushLabel()
        }
        select(0)

        undoBtn.setOnClickListener { drawView.undo() }
        clearBtn.setOnClickListener { drawView.clear() }
        doneBtn.setOnClickListener { finishDrawing() }
    }

    private fun select(i: Int) {
        current = i
        drawView = sheets[i]
        sheets.forEachIndexed { n, v -> v.visibility = if (n == i) View.VISIBLE else View.INVISIBLE }
        drawView.color = Color.parseColor(selectedHex)
        findViewById<TextView>(R.id.drawTitle).text = parts[i].title
        findViewById<TextView>(R.id.drawHint).text = parts[i].hint
        findViewById<View>(R.id.fillButton).visibility = if (parts[i].key == "background") View.VISIBLE else View.GONE
        findViewById<Button>(R.id.brushButton).text = brushLabel()
        refreshTabs()
    }

    private fun brushLabel() = if (drawView.thick) "🖌\nТолстая" else "✏️\nТонкая"

    /** Выбранная вкладка цвета темы, нарисованные отмечены галочкой. */
    private fun refreshTabs() {
        val density = resources.displayMetrics.density
        tabs.forEachIndexed { i, tab ->
            val theme = AppTheme.current(this)
            val on = i == current
            val label = parts[i].tab.replaceFirst(" ", "\n")   // смайлик сверху, слово снизу
            tab.text = if (sheets[i].isEmpty) label else "$label ✓"
            tab.background = if (on) AppTheme.gradientCta(theme, density)
                else AppTheme.shape(theme.bgBar, theme.border, 1.5f, 18f, density)
            tab.backgroundTintList = null
            tab.setTextColor(if (on) theme.onCta else theme.textPrimary)
        }
    }

    private fun buildPalette(row: LinearLayout) {
        val density = resources.displayMetrics.density
        val sizePx = (34 * density).toInt()
        val colors = listOf(
            "#222222", "#FFFFFF", "#E53935", "#FB8C00", "#FDD835",
            "#43A047", "#1E88E5", "#8E24AA"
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
                refreshTabs()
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
                setStroke(((if (sel) 4f else 2f) * density).toInt(), if (hex == "#FFFFFF") Color.parseColor("#90A4AE") else Color.WHITE)
            }
            v.scaleX = if (sel) 1.2f else 1f
            v.scaleY = if (sel) 1.2f else 1f
        }
    }

    private fun finishDrawing() {
        val art = JSONObject()
        parts.forEachIndexed { i, part ->
            val sheet = sheets[i]
            if (sheet.isEmpty) return@forEachIndexed
            // берём самый крупный размер, который не слишком тяжёлый
            val png = if (part.key == "background") {
                listOf(480, 360, 240).firstNotNullOfOrNull { s -> sheet.exportBackground(s)?.takeIf { it.length <= MAX_CHARS } }
            } else {
                listOf(192, 128, 96).firstNotNullOfOrNull { s -> sheet.exportPngDataUrl(s)?.takeIf { it.length <= MAX_CHARS } }
            }
            png?.let { art.put(part.key, it) }
        }

        if (art.length() == 0) {
            Popup.toast(this, "Сначала нарисуй что-нибудь! ✏️")
            return
        }
        setResult(RESULT_OK, Intent().putExtra("art", art.toString()))
        finish()
    }

    private companion object {
        const val MAX_CHARS = 70_000
    }
}
