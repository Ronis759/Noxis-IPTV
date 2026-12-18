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
import java.util.TimeZone
import kotlin.math.min

/**
 * Сетка телепрограммы: слева каналы, сверху время, справа блоки передач.
 * Сверху — панель с подробным описанием выбранной передачи.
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

    /** Тип выбранной передачи — определяет действие по OK. */
    enum class Kind { LIVE, ARCHIVE, FUTURE, OLD }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /**
     * Масштаб сетки: настройка размера шрифта × плотность экрана.
     * Список каналов задаёт размеры в sp/dp (система сама умножает на плотность), поэтому без
     * плотности сетка на ТВ с density 2 получалась вдвое мельче списка «Все каналы».
     */
    private val scale: Float get() = UiScale.f * resources.displayMetrics.density

    /**
     * Время по часовому поясу устройства — как в часах приложения и списке каналов.
     * [EpgAllLogic.hhmm] без смещения показывает UTC, из-за чего цифры в сетке не совпадали
     * с настоящим временем. Смещение берём для конкретного момента (учитывает DST).
     */
    private fun localHm(sec: Long): String =
        EpgAllLogic.hhmm(sec, TimeZone.getDefault().getOffset(sec * 1000L) / 1000L)

    /** Шкала времени чуть уже, чем было (48*scale), но подписи 20*scale всё ещё влезают. */
    private val headerH: Int get() = (40 * scale).toInt()
    /** Минимум панели описания: полоса прогресса и отступ под ней (~178*scale). */
    private val minInfoH: Int get() = (180 * scale).toInt()

    /**
     * Панель описания уменьшается ровно настолько, чтобы под ней и шкалой влезло 5 полных строк
     * сетки и чуть-чуть (четверть) шестой. Больше исходных 206*scale не раздуваем.
     */
    private val infoH: Int
        get() {
            val max = (206 * scale).toInt()
            if (height <= 0) return max
            val gridForFive = 5 * rowH + (rowH * 0.25f).toInt()
            return (height - headerH - gridForFive).coerceIn(minInfoH, max)
        }

    /** Высота строки — не ниже строки списка «Все каналы» (dp(68): отступы, название, подпись, полоса). */
    private val rowH: Int get() = maxOf((74 * scale).toInt(), dp(68))
    private val colW: Int get() = (270 * scale).toInt()

    private var rows: List<ChannelRow> = emptyList()
    private var start: Long = 0
    private var span: Long = EpgAllLogic.DEFAULT_SPAN
    private var selectedRow = 0
    private var selectedProg: Prog? = null
    private var selectedKind = Kind.LIVE
    private var archiveMark: (Channel, Prog) -> Boolean = { _, _ -> false }
    private var reminderMark: (Channel, Prog) -> Boolean = { _, _ -> false }
    /** Подпись дня по местному календарю: «сегодня / вчера / завтра / dd.MM» (из MainActivity). */
    private var dateLabel: (Long) -> String = { "" }
    private var scrollY = 0
    private var descScroll = 0   // прокрутка описания в верхней панели (в строках)
    private var descTotal = 0    // всего строк описания (последняя вёрстка)
    private var descVisible = 0  // сколько строк влезает в панель
    private val logoCache = HashMap<String, Drawable>()
    private val markIcon: Drawable? by lazy {
        runCatching { resources.getDrawable(R.drawable.ic_rail_archive, null) }.getOrNull()
    }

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

    /** Рисует логотип с сохранением пропорций внутри области [boxW]×[boxH] с верхним левым углом (left, top). */
    private fun drawLogo(c: Canvas, logo: Drawable, left: Float, top: Float, boxW: Float, boxH: Float) {
        val iw = logo.intrinsicWidth
        val ih = logo.intrinsicHeight
        val scale = if (iw > 0 && ih > 0) min(boxW / iw, boxH / ih) else 1f
        val w = (iw * scale).toInt().coerceAtLeast(1)
        val h = (ih * scale).toInt().coerceAtLeast(1)
        val l = (left + (boxW - w) / 2f).toInt()
        val t = (top + (boxH - h) / 2f).toInt()
        logo.setBounds(l, t, l + w, t + h)
        logo.draw(c)
    }

    fun setData(
        list: List<ChannelRow>, start: Long, span: Long, selectedRow: Int,
        selectedProg: Prog?, kind: Kind = Kind.LIVE,
        archiveMark: (Channel, Prog) -> Boolean = { _, _ -> false },
        reminderMark: (Channel, Prog) -> Boolean = { _, _ -> false },
        dateLabel: (Long) -> String = { "" }
    ) {
        this.rows = list
        this.start = start
        this.span = span
        this.selectedRow = selectedRow.coerceIn(0, maxOf(0, list.size - 1))
        if (this.selectedProg?.s != selectedProg?.s || this.selectedProg?.e != selectedProg?.e) {
            descScroll = 0; descTotal = 0; descVisible = 0
        }
        this.selectedProg = selectedProg
        this.selectedKind = kind
        this.archiveMark = archiveMark
        this.reminderMark = reminderMark
        this.dateLabel = dateLabel
        keepSelectionVisible()
        invalidate()
    }

    /** Максимальный сдвиг прокрутки: нижняя строка должна встать над нижним краем экрана. */
    private fun maxScroll(): Int {
        val contentH = infoH + headerH + rows.size * rowH
        return maxOf(0, contentH - height)
    }

    /**
     * Держим выбранную строку в видимой части сетки (между панелью описания и низом экрана).
     * Координаты строк считаем от начала сетки: панель [infoH] сверху, прокрутка [scrollY] сдвигает
     * содержимое вверх, поэтому экранная координата строки = infoH + headerH + i*rowH - scrollY.
     */
    private fun keepSelectionVisible() {
        if (height <= 0 || rows.isEmpty()) return
        val rowTop = infoH + headerH + selectedRow * rowH - scrollY
        val rowBottom = rowTop + rowH
        // Шкала времени закреплена сверху, поэтому строки начинаются ниже неё.
        val viewTop = infoH + headerH
        val viewBottom = height
        if (rowBottom > viewBottom) scrollY += rowBottom - viewBottom
        else if (rowTop < viewTop) scrollY -= viewTop - rowTop
        scrollY = scrollY.coerceIn(0, maxScroll())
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

        // Панель описания выбранной передачи (сверху, как на скриншоте).
        drawInfo(c, infoH)

        // Шкала времени закреплена под панелью описания и не уезжает при прокрутке каналов.
        val headerTop = infoH
        val contentTop = infoH + headerH
        val gridTop = contentTop - scrollY

        // Подложка под шкалу, чтобы плашки не просвечивали сквозь цифры при прокрутке.
        c.drawRect(0f, headerTop.toFloat(), width.toFloat(), contentTop.toFloat(),
            paint.apply { color = adjustAlpha(Theme.deep, 0.98f) })

        // Текущее время над колонкой каналов: жирным, акцентным цветом.
        textPaint.textSize = 20f * scale
        textPaint.color = accent
        textPaint.isFakeBoldText = true
        c.drawText(localHm(System.currentTimeMillis() / 1000), 8f * scale, contentTop - 14f, textPaint)
        textPaint.isFakeBoldText = false

        // Шкала времени: каждые 30 минут. Рисуем ДО клипа, иначе шапка обрезается.
        val step = EpgAllLogic.STEP
        val first = ((start + step - 1) / step) * step
        textPaint.textSize = 20f * scale
        textPaint.color = Theme.gray
        var t = first
        while (t <= start + span) {
            val x = timeX(t)
            c.drawLine(x, contentTop.toFloat(), x, height.toFloat(), linePaint.apply { color = adjustAlpha(Theme.gray, 0.22f); strokeWidth = 1f })
            // На границе суток подписываем день: сегодня → вчера → dd.MM (как листается архив влево).
            val hm = localHm(t)
            val day = dateLabel(t)
            val label = if (hm == "00:00" && day.isNotEmpty()) day else hm
            c.drawText(label, x + 6f, contentTop - 14f, textPaint)
            t += step
        }
        // Разделитель под шкалой.
        c.drawLine(0f, contentTop.toFloat(), width.toFloat(), contentTop.toFloat(),
            linePaint.apply { color = adjustAlpha(Theme.gray, 0.35f); strokeWidth = 1f })

        // Далее клип — только для строк и плашек, чтобы они не заезжали под шапку.
        c.save()
        c.clipRect(0f, contentTop.toFloat(), width.toFloat(), height.toFloat())

        // Строки каналов.
        val top0 = gridTop
        for (i in rows.indices) {
            val row = rows[i]
            val top = top0 + i * rowH
            if (top > height) break
            val bottom = min(top + rowH, height)
            if (bottom <= contentTop) continue

            if (i == selectedRow) {
                c.drawRect(0f, top.toFloat(), width.toFloat(), bottom.toFloat(),
                    boxPaint.apply { color = adjustAlpha(Theme.accent, 0.16f) })
            }
            c.drawLine(0f, bottom.toFloat(), width.toFloat(), bottom.toFloat(),
                linePaint.apply { color = adjustAlpha(Theme.gray, 0.20f); strokeWidth = 1f })

            // Колонка канала: логотип с сохранением пропорций в области 64×44 dp.
            textPaint.textSize = 20f * scale
            textPaint.color = if (i == selectedRow) Theme.accent else Color.WHITE
            textPaint.isFakeBoldText = i == selectedRow
            val logo = row.logo ?: logoOf(row.channel.logo)
            if (logo != null) {
                drawLogo(c, logo, 8f, top + (rowH - 44 * scale) / 2, 64 * scale, 44 * scale)
            }
            val nameX = (8 + 64 + 10) * scale
            val title = (if (row.favorite) "★ " else "") + row.channel.name
            val maxW = (colW - nameX - 8f).toInt()
            c.drawText(TextUtils.ellipsize(title, textPaint, maxW.toFloat(), TextUtils.TruncateAt.END).toString(),
                nameX, (top + rowH / 2f + 7f), textPaint)
            textPaint.isFakeBoldText = false

            // Блоки передач.
            val blocks = EpgAllLogic.blocks(row.programs, start, span)
            if (blocks.isEmpty()) {
                textPaint.color = Theme.gray
                textPaint.textSize = 18f * scale
                c.drawText(L.t("Нет EPG телепрограммы"), colW + 12f, top + rowH / 2f + 6f, textPaint)
            } else {
                for (b in blocks) {
                    val x1 = timeX(b.from)
                    val x2 = timeX(b.to)
                    clipRect.set(x1 + 3f, (top + 6).toFloat(), x2 - 3f, (bottom - 6).toFloat())
                    if (clipRect.width() < 8f) continue
                    val n = System.currentTimeMillis() / 1000
                    val live = b.prog.s <= n && n < b.prog.e
                    val archived = b.prog.e <= n && !live && archiveMark(row.channel, b.prog)
                    boxPaint.color = when {
                        live -> adjustAlpha(Theme.accent, 0.45f)
                        archived -> adjustAlpha(complement(Theme.accent), 0.30f)  // архив — цвет, отличный от акцента темы
                        else -> adjustAlpha(Theme.accent, 0.22f)
                    }
                    c.drawRoundRect(clipRect, 10f, 10f, boxPaint)
                    val selected = selectedProg?.s == b.prog.s && selectedProg?.e == b.prog.e && i == selectedRow
                    if (selected) {
                        boxStroke.color = accent
                        c.drawRoundRect(clipRect, 10f, 10f, boxStroke)
                    }
                    c.save()
                    c.clipRect(clipRect)
                    textPaint.color = Color.WHITE
                    textPaint.textSize = 20f * scale   // как название канала в списке «Все каналы»
                    c.drawText(TextUtils.ellipsize(b.prog.title, textPaint, clipRect.width() - 16f, TextUtils.TruncateAt.END).toString(),
                        clipRect.left + 8f, clipRect.top + 24f * scale, textPaint)
                    subPaint.textSize = 16f * scale   // как подпись в списке «Все каналы»
                    c.drawText("${localHm(b.prog.s)}–${localHm(b.prog.e)}",
                        clipRect.left + 8f, clipRect.top + 46f * scale, subPaint)
                    // Прошедшая передача, доступная в архиве, — значок.
                    if (clipRect.width() > 42f) {
                        val s = (22 * scale).toInt()
                        val l = (clipRect.right - s - 8f).toInt()
                        val tp = (clipRect.top + 6f).toInt()
                        when {
                            b.prog.s > n && reminderMark(row.channel, b.prog) -> {
                                // Будущая передача с напоминанием — будильник.
                                textPaint.color = Theme.accent
                                textPaint.textSize = 20f * scale
                                c.drawText("⏰", l.toFloat(), tp + s.toFloat(), textPaint)
                            }
                            archived -> markIcon?.let {
                                it.setBounds(l, tp, l + s, tp + s)
                                it.draw(c)
                            }
                        }
                    }
                    c.restore()
                }
            }
        }

        // Вертикальная полоса «сейчас»: широкая белая полоса с прозрачностью 50%.
        val now = System.currentTimeMillis() / 1000
        if (now in start..start + span) {
            val x = timeX(now)
            val topY = contentTop.toFloat()
            val halfW = 10f * scale
            val nowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            nowPaint.color = (0x80 shl 24) or 0xFFFFFF   // белый, 50% прозрачности
            c.drawRect(x - halfW, topY, x + halfW, height.toFloat(), nowPaint)
        }
        c.restore()
    }

    /**
     * Верхняя панель в две колонки:
     * слева — канал, передача в фокусе, время и прогресс;
     * справа — подробное описание на всю оставшуюся ширину.
     */
    private fun drawInfo(c: Canvas, h: Int) {
        val row = rows.getOrNull(selectedRow)
        val p = selectedProg
        val pad = 24f * scale
        val accent = Theme.accent
        c.drawRect(0f, 0f, width.toFloat(), h.toFloat(), paint.apply { color = adjustAlpha(Theme.deep, 0.96f) })
        c.drawLine(0f, h.toFloat(), width.toFloat(), h.toFloat(), linePaint.apply { color = adjustAlpha(accent, 0.5f); strokeWidth = 2f })

        val leftW = (width * 0.25f).toInt()
        val rightX = leftW + pad.toInt()
        val rightW = (width - rightX - pad.toInt()).coerceAtLeast(0)

        // Разделитель между колонками.
        if (rightW > 0) {
            c.drawLine(leftW.toFloat(), 18f * scale, leftW.toFloat(), h - 18f * scale,
                linePaint.apply { color = adjustAlpha(Theme.gray, 0.25f); strokeWidth = 1f })
        }

        val kindText = when (selectedKind) {
            Kind.LIVE -> L.t("Сейчас в эфире")
            Kind.ARCHIVE -> L.t("Архив")
            Kind.FUTURE -> L.t("Скоро")
            Kind.OLD -> ""
        }

        // Левая колонка: логотип канала + название.
        val logoBox = 56 * scale
        val logoTop = 10f * scale
        var textX = pad
        val logo = row?.let { it.logo ?: logoOf(it.channel.logo) }
        if (logo != null) {
            drawLogo(c, logo, pad, logoTop, logoBox, logoBox)
            textX = pad + logoBox + 10f * scale
        }
        textPaint.color = accent
        textPaint.textSize = 24f * scale
        textPaint.isFakeBoldText = true
        val chanTitle = if (row == null) "" else (if (row.favorite) "★ " else "") + row.channel.name
        val nameW = (leftW - textX - pad * 0.5f).coerceAtLeast(0f)
        c.drawText(TextUtils.ellipsize(chanTitle, textPaint, nameW, TextUtils.TruncateAt.END).toString(),
            textX, 36f * scale, textPaint)
        textPaint.isFakeBoldText = false

        if (p == null) {
            textPaint.textSize = 20f * scale
            textPaint.color = Theme.gray
            c.drawText(L.t("Выберите передачу"), pad, 80f * scale, textPaint)
        } else {
            textPaint.textSize = 28f * scale
            textPaint.color = Color.WHITE
            textPaint.isFakeBoldText = true
            c.drawText(TextUtils.ellipsize(p.title, textPaint, (leftW - 2 * pad).toFloat(), TextUtils.TruncateAt.END).toString(),
                pad, 80f * scale, textPaint)
            textPaint.isFakeBoldText = false

            // Только день и время начала/окончания — продолжительность убрана, чтобы цифры не лезли
            // на правый блок описания. Строку обрезаем по ширине левой колонки, как название канала.
            val day = dateLabel(p.s)
            val dayPrefix = if (day.isNotEmpty()) "$day " else ""
            val info = "$dayPrefix${localHm(p.s)}–${localHm(p.e)}"
            textPaint.textSize = 18f * scale
            textPaint.color = accent
            c.drawText(TextUtils.ellipsize(info, textPaint, (leftW - 2 * pad), TextUtils.TruncateAt.END).toString(),
                pad, 112f * scale, textPaint)

            var kindY = 140f * scale
            if (kindText.isNotEmpty()) {
                textPaint.textSize = 16f * scale
                textPaint.color = Theme.gray
                c.drawText(kindText, pad, kindY, textPaint)
                kindY += 26f * scale
            }

            val n = System.currentTimeMillis() / 1000
            if (p.s <= n && n < p.e) {
                val barTop = kindY + 6f * scale
                val barW = leftW - 2 * pad
                paint.color = adjustAlpha(Theme.gray, 0.35f)
                c.drawRoundRect(RectF(pad, barTop, pad + barW, barTop + 6f * scale), 3f, 3f, paint)
                val frac = ((n - p.s).toFloat() / (p.e - p.s).toFloat()).coerceIn(0f, 1f)
                paint.color = accent
                c.drawRoundRect(RectF(pad, barTop, pad + barW * frac, barTop + 6f * scale), 3f, 3f, paint)
            }
        }

        // Правая колонка: полное название (жирным) + подробное описание во всю ширину.
        if (rightW > 0) drawInfoRight(c, p, rightX, rightW, h)
    }

    /** Прокрутить описание в верхней панели на [dir] страниц (вызывается с PageUp/PageDown). */
    fun scrollDesc(dir: Int) {
        if (descTotal <= descVisible) return
        val page = descVisible.coerceAtLeast(1)
        descScroll = EpgAllLogic.clampScroll(descScroll + dir * page, descTotal, descVisible)
        invalidate()
    }

    /** Полное название (жирным) + описание крупнее; если не влезает — Description прокручивается. */
    private fun drawInfoRight(c: Canvas, p: Prog?, rightX: Int, rightW: Int, h: Int) {
        val top = 36f * scale
        if (p == null) {
            textPaint.textSize = 20f * scale
            textPaint.color = Theme.gray
            c.drawText(L.t("Выберите передачу"), rightX.toFloat(), top, textPaint)
            return
        }

        val titleLineH = 28f * scale
        val descLineH = 26f * scale

        // Полное название — жирным, переносится по словам; приоритет по высоте.
        textPaint.textSize = 24f * scale
        textPaint.color = Color.WHITE
        textPaint.isFakeBoldText = true
        val titleLines = wrap(textPaint, p.title, rightW, (h - top - 14f * scale).toInt())
        var y = top
        for (line in titleLines) {
            c.drawText(line, rightX.toFloat(), y, textPaint)
            y += titleLineH
        }
        textPaint.isFakeBoldText = false

        if (p.description.isEmpty()) {
            textPaint.textSize = 20f * scale
            textPaint.color = Theme.gray
            c.drawText(L.t("Нет описания"), rightX.toFloat(), y + 4f * scale, textPaint)
            return
        }
        y += 8f * scale

        // Описание — крупнее, обрезается по высоте панели и прокручивается.
        textPaint.textSize = 20f * scale
        textPaint.color = Color.WHITE
        val leftH = (h - y - 10f * scale).toInt().coerceAtLeast(0)
        val visible = (leftH / descLineH).toInt().coerceAtLeast(1)
        val lines = descLines(p.description, rightW)
        descTotal = lines.size
        descVisible = visible
        descScroll = EpgAllLogic.clampScroll(descScroll, lines.size, visible)
        val from = descScroll.coerceIn(0, maxOf(0, lines.size - visible))

        c.save()
        c.clipRect(rightX.toFloat(), y - 20f * scale, (rightX + rightW).toFloat(), h.toFloat())
        for (i in from until minOf(lines.size, from + visible)) {
            c.drawText(lines[i], rightX.toFloat(), y, textPaint)
            y += descLineH
        }
        c.restore()
    }

    /** Строки описания с переносом по словам (без обрезки по высоте). */
    private fun descLines(text: String, maxW: Int): List<String> = wrap(textPaint, text, maxW, Int.MAX_VALUE)

    /** Переносит текст по словам; обрезает, если строк больше [maxLinesPx]. */
    private fun wrap(p: Paint, text: String, maxW: Int, maxLinesPx: Int): List<String> {
        val out = ArrayList<String>()
        val lineH = 28f * scale
        val maxLines = if (maxLinesPx == Int.MAX_VALUE) Int.MAX_VALUE else maxOf(1, (maxLinesPx / lineH).toInt())
        for (paragraph in text.split('\n')) {
            var line = ""
            for (word in paragraph.split(Regex("\\s+")).filter { it.isNotEmpty() }) {
                val test = if (line.isEmpty()) word else "$line $word"
                if (p.measureText(test) <= maxW) line = test
                else {
                    if (line.isNotEmpty()) out.add(line)
                    line = word
                    if (out.size >= maxLines) return out.take(maxLines)
                }
            }
            if (line.isNotEmpty()) out.add(line)
            if (out.size >= maxLines) return out.take(maxLines)
        }
        return out
    }

    private fun adjustAlpha(color: Int, f: Float): Int {
        val a = (Color.alpha(color) * f).toInt().coerceIn(0, 255)
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    /**
     * Дополнительный к акценту цвет (сдвиг оттенка на 180°) — архивные плашки отличаются от темы.
     * Насыщенность и яркость не даём стать слишком низкими, чтобы цвет читался на тёмном фоне.
     */
    private fun complement(color: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[0] = (hsv[0] + 180f) % 360f
        hsv[1] = hsv[1].coerceAtLeast(0.55f)
        hsv[2] = hsv[2].coerceAtLeast(0.85f)
        return Color.HSVToColor(hsv)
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
        // Сначала отсекаем клики по панели описания и шапке: иначе отрицательная координата
        // при делении на rowH округляется к нулю и срабатывает как клик по строке 0.
        val y = motionY - infoH - headerH + scrollY
        if (y >= 0f) {
            val row = (y / rowH).toInt()
            if (row in rows.indices) onRowClick?.invoke(row, progAt(row, motionX))
        }
        return super.performClick()
    }

    private var motionY = 0f
    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        motionX = event.x; motionY = event.y
        if (event.action == android.view.MotionEvent.ACTION_UP) performClick()
        return true
    }
}
