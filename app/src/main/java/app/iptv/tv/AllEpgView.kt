package app.iptv.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/**
 * Сетка телепрограммы: слева каналы, сверху время, справа блоки передач.
 * Данные задаются через [setData]; выбор и прокрутку ведёт MainActivity.
 */
class AllEpgView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    data class ChannelRow(
        val channel: Channel,
        val programs: List<Prog>,
        val logo: Drawable? = null,
        val favorite: Boolean = false
    )

    private val headerH: Int get() = (56 * UiScale.f).toInt()
    private val rowH: Int get() = (86 * UiScale.f).toInt()
    private val colW: Int get() = (250 * UiScale.f).toInt()

    private var rows: List<ChannelRow> = emptyList()
    private var start: Long = 0
    private var span: Long = EpgAllLogic.DEFAULT_SPAN
    private var selectedRow = 0
    private var selectedProg: Prog? = null
    private val logoCache = HashMap<String, Drawable>()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val boxStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 3f }
    private val clipRect = RectF()

    var onRowClick: ((Int, Prog?) -> Unit)? = null
    private var motionX = 0f

    /** Логотип из кэша; если его нет — запускаем загрузку и перерисовываем по готовности. */
    private fun logoOf(url: String): Drawable? {
        if (url.isEmpty()) return null
        logoCache[url]?.let { return it }
        val b: Bitmap? = Logos.bitmap(url) { invalidate() }
        if (b != null) {
            val d = BitmapDrawable(resources, b)
            logoCache[url] = d
            return d
        }
        return null
    }

    fun setData(list: List<ChannelRow>, start: Long, span: Long, selectedRow: Int, selectedProg: Prog?) {
        this.rows = list
        this.start = start
        this.span = span
        this.selectedRow = selectedRow.coerceIn(0, maxOf(0, list.size - 1))
        this.selectedProg = selectedProg
        invalidate()
    }

    private fun timeX(t: Long): Float {
        val avail = (width - colW).toFloat()
        return colW + ((t - start).toFloat() / span) * avail
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        c.drawColor(Theme.deep)
        if (rows.isEmpty() || width <= colW) return

        val accent = Theme.accent
        subPaint.color = Theme.gray
        boxPaint.color = adjustAlpha(accent, 0.30f)
        boxStroke.color = adjustAlpha(accent, 0.65f)

        // Шкала времени: каждые 30 минут.
        val step = EpgAllLogic.STEP
        val first = ((start + step - 1) / step) * step
        textPaint.textSize = 20f * UiScale.f
        textPaint.color = Theme.gray
        var t = first
        while (t <= start + span) {
            val x = timeX(t)
            c.drawLine(x, headerH - 8f, x, height.toFloat(), linePaint.apply { color = adjustAlpha(Theme.gray, 0.22f); strokeWidth = 1f })
            c.drawText(EpgAllLogic.hhmm(t), x + 6f, headerH - 16f, textPaint)
            t += step
        }

        // Строки каналов.
        val top0 = headerH
        for (i in rows.indices) {
            val row = rows[i]
            val top = top0 + i * rowH
            if (top > height) break
            val bottom = min(top + rowH, height)
            if (bottom <= top0) continue

            if (i == selectedRow) {
                c.drawRect(0f, top.toFloat(), width.toFloat(), bottom.toFloat(),
                    boxPaint.apply { color = adjustAlpha(Theme.accent, 0.16f) })
            }
            c.drawLine(0f, bottom.toFloat(), width.toFloat(), bottom.toFloat(),
                linePaint.apply { color = adjustAlpha(Theme.gray, 0.20f); strokeWidth = 1f })

            // Колонка канала.
            textPaint.textSize = 20f * UiScale.f
            textPaint.color = if (i == selectedRow) Theme.accent else Color.WHITE
            textPaint.isFakeBoldText = i == selectedRow
            val logo = row.logo ?: logoOf(row.channel.logo)
            if (logo != null) {
                logo.setBounds(8, top + (rowH - 44) / 2, 8 + 44, top + (rowH - 44) / 2 + 44)
                logo.draw(c)
            }
            val nameX = (8 + 44 + 10).toFloat()
            val title = (if (row.favorite) "★ " else "") + row.channel.name
            val maxW = (colW - nameX - 8).toInt()
            c.drawText(TextUtils.ellipsize(title, textPaint, maxW.toFloat(), TextUtils.TruncateAt.END).toString(),
                nameX, (top + rowH / 2f + 7f), textPaint)
            textPaint.isFakeBoldText = false

            // Блоки передач.
            val blocks = EpgAllLogic.blocks(row.programs, start, span)
            if (blocks.isEmpty()) {
                textPaint.color = Theme.gray
                textPaint.textSize = 18f * UiScale.f
                c.drawText(L.t("Нет EPG телепрограммы"), colW + 12f, top + rowH / 2f + 6f, textPaint)
            } else {
                for (b in blocks) {
                    val x1 = timeX(b.from)
                    val x2 = timeX(b.to)
                    clipRect.set(x1 + 3f, (top + 6).toFloat(), x2 - 3f, (bottom - 6).toFloat())
                    if (clipRect.width() < 8f) continue
                    val live = b.prog.s <= System.currentTimeMillis() / 1000 && System.currentTimeMillis() / 1000 < b.prog.e
                    boxPaint.color = if (live) adjustAlpha(Theme.accent, 0.45f) else adjustAlpha(Theme.accent, 0.22f)
                    c.drawRoundRect(clipRect, 10f, 10f, boxPaint)
                    val selected = selectedProg?.s == b.prog.s && selectedProg?.e == b.prog.e && i == selectedRow
                    if (selected) {
                        boxStroke.color = Theme.accent
                        c.drawRoundRect(clipRect, 10f, 10f, boxStroke)
                    }
                    c.save()
                    c.clipRect(clipRect)
                    textPaint.color = Color.WHITE
                    textPaint.textSize = 18f * UiScale.f
                    c.drawText(TextUtils.ellipsize(b.prog.title, textPaint, clipRect.width() - 16f, TextUtils.TruncateAt.END).toString(),
                        clipRect.left + 8f, clipRect.top + 22f * UiScale.f, textPaint)
                    subPaint.textSize = 15f * UiScale.f
                    c.drawText("${EpgAllLogic.hhmm(b.prog.s)}–${EpgAllLogic.hhmm(b.prog.e)}",
                        clipRect.left + 8f, clipRect.top + 42f * UiScale.f, subPaint)
                    c.restore()
                }
            }
        }

        // Вертикальная линия «сейчас».
        val now = System.currentTimeMillis() / 1000
        if (now in start..start + span) {
            val x = timeX(now)
            linePaint.color = Theme.accent
            linePaint.strokeWidth = 3f
            c.drawLine(x, headerH.toFloat(), x, height.toFloat(), linePaint)
        }
    }

    private fun adjustAlpha(color: Int, f: Float): Int {
        val a = (Color.alpha(color) * f).toInt().coerceIn(0, 255)
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    /** Передача под точкой касания (по времени), либо null если клик по пустому месту. */
    private fun progAt(row: Int, x: Float): Prog? {
        val list = rows.getOrNull(row)?.programs ?: return null
        if (x < colW) return null
        val t = start + ((x - colW) / (width - colW).toFloat()) * span
        return list.firstOrNull { it.s <= t && t < it.e }
            ?: list.firstOrNull { it.s > t }
    }

    override fun performClick(): Boolean {
        val row = (motionY - headerH).toInt() / rowH
        if (row in rows.indices) onRowClick?.invoke(row, progAt(row, motionX))
        return super.performClick()
    }

    private var motionY = 0f
    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        motionX = event.x; motionY = event.y
        if (event.action == android.view.MotionEvent.ACTION_UP) performClick()
        return true
    }
}
