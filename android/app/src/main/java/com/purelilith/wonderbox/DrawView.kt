package com.purelilith.wonderbox

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.util.Base64
import android.view.MotionEvent
import android.view.View
import java.io.ByteArrayOutputStream

/** Холст для рисования пальцем. Запоминает каждую линию отдельно, чтобы работала кнопка "отмена". */
class DrawView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    // Одна линия = путь (точки, по которым прошёл палец) + кисть (цвет и толщина)
    private class Stroke(val path: Path, val paint: Paint)

    private val strokes = mutableListOf<Stroke>()
    private var current: Stroke? = null
    private var lastX = 0f
    private var lastY = 0f

    var color: Int = Color.parseColor("#222222")
    private val brushWidth = 10f * resources.displayMetrics.density   // 10dp -> пиксели
    var thick = false                                                 // толстая кисть для фона
    private var paper: Int? = null                                    // цвет заливки листа (для фона)

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#D9D3C0") }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#A8A18C")
        textAlign = Paint.Align.CENTER
        textSize = 18f * resources.displayMetrics.scaledDensity
    }

    var onChange: () -> Unit = {}                                     // сообщить экрану, что рисунок изменился

    val isEmpty: Boolean get() = strokes.isEmpty() && paper == null

    /** 🪣 Закрашивает весь лист выбранным цветом. */
    fun fill() {
        paper = color
        invalidate()
        onChange()
    }

    private fun newPaint() = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = this@DrawView.color        // слева кисть, справа цвет, выбранный в палитре
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = if (thick) brushWidth * 4 else brushWidth
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        paper?.let { canvas.drawColor(it) }
        if (paper == null) drawDots(canvas)               // точки только на экране, в рисунок не попадают
        for (s in strokes) canvas.drawPath(s.path, s.paint)
        if (isEmpty) canvas.drawText("Рисуй пальцем здесь", width / 2f, height / 2f, hintPaint)
    }

    private fun drawDots(canvas: Canvas) {
        val step = 24f * resources.displayMetrics.density
        var y = step
        while (y < height) {
            var x = step
            while (x < width) {
                canvas.drawCircle(x, y, step / 16, dotPaint)
                x += step
            }
            y += step
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val p = Path()
                p.moveTo(e.x, e.y)
                p.lineTo(e.x + 0.1f, e.y)          // крошечная линия, чтобы одиночное касание давало точку
                current = Stroke(p, newPaint()).also { strokes.add(it) }
                lastX = e.x; lastY = e.y
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                // Рисуем плавную кривую до середины между прошлой и новой точкой
                current?.path?.quadTo(lastX, lastY, (e.x + lastX) / 2, (e.y + lastY) / 2)
                lastX = e.x; lastY = e.y
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { current = null; onChange() }
        }
        return true
    }

    fun undo() {
        if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex) else paper = null
        invalidate()
        onChange()
    }

    fun clear() {
        strokes.clear()
        paper = null
        invalidate()
        onChange()
    }

    /** Весь лист целиком как картинка фона (непрозрачная), длинная сторона = maxSide. */
    fun exportBackground(maxSide: Int): String? {
        if (isEmpty || width == 0 || height == 0) return null
        val k = maxSide.toFloat() / maxOf(width, height)
        val bmp = Bitmap.createBitmap((width * k).toInt(), (height * k).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(k, k)
        canvas.drawColor(paper ?: Color.parseColor("#F7F4EA"))
        for (s in strokes) canvas.drawPath(s.path, s.paint)
        return toDataUrl(bmp)
    }

    private fun toDataUrl(bmp: Bitmap): String {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /**
     * Превращает рисунок в PNG с прозрачным фоном, обрезанный по краям рисунка,
     * квадратом size x size, и возвращает строкой вида "data:image/png;base64,...".
     * Если ничего не нарисовано, возвращает null.
     */
    fun exportPngDataUrl(size: Int): String? {
        if (strokes.isEmpty()) return null

        // 1. Рамка вокруг всего нарисованного
        val box = RectF()
        var first = true
        for (s in strokes) {
            val r = RectF()
            s.path.computeBounds(r, true)
            if (first) { box.set(r); first = false } else box.union(r)
        }
        val margin = strokes.maxOf { it.paint.strokeWidth } / 2 + brushWidth
        box.inset(-margin, -margin)   // запас под толщину линии и обводку
        val side = maxOf(box.width(), box.height())

        // 2. Пустая прозрачная картинка и холст для рисования на ней
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(size / side, size / side)
        canvas.translate(
            -box.left + (side - box.width()) / 2,
            -box.top + (side - box.height()) / 2
        )

        // 3. Сначала белая обводка потолще ("наклейка"), потом сами линии сверху.
        //    Так герой виден и на тёмном фоне.
        for (s in strokes) {
            val outline = Paint(s.paint).apply {
                color = Color.WHITE
                strokeWidth = s.paint.strokeWidth + brushWidth * 0.8f
            }
            canvas.drawPath(s.path, outline)
        }
        for (s in strokes) canvas.drawPath(s.path, s.paint)

        // 4. Сжимаем в PNG и кодируем в текст (base64)
        return toDataUrl(bmp)
    }
}
