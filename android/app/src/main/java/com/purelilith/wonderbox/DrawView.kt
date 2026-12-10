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

    private fun newPaint() = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = this@DrawView.color        // слева кисть, справа цвет, выбранный в палитре
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = brushWidth
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for (s in strokes) canvas.drawPath(s.path, s.paint)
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
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> current = null
        }
        return true
    }

    fun undo() {
        if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex)
        invalidate()
    }

    fun clear() {
        strokes.clear()
        invalidate()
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
        box.inset(-brushWidth * 1.5f, -brushWidth * 1.5f)   // запас под толщину линии и обводку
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
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
