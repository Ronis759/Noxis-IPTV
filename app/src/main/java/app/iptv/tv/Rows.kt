package app.iptv.tv

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.TextUtils
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/** Масштаб шрифта списков и всплывающих панелей (Настройки → «Размер шрифта»). 1.0 = 100 %. */
object UiScale { @Volatile var f = 1f }

/** Цвета состояний в архиве: доступно в архиве — голубой, будущая передача — серый (цвет темы). */
private val ARCHIVE_INK = 0xFF7FC8FF.toInt()
private val FUTURE_INK: Int get() = Theme.gray

/**
 * Строка списка. [prog] — прогресс текущей передачи 0..1 (меньше нуля — без полосы),
 * [mark] — значки справа («▶» играет, «★» избранное, «⇅» переносится).
 * [date] — дата перед временем в архиве («сегодня», «вчера», «21.11»): рисуется акцентным цветом.
 * [kind] — состояние строки в архиве (прошлая/текущая/будущая): цвет текста и полоска слева.
 */
class Row(
    val title: String, val sub: String = "", val tag: Any? = null, val dim: Boolean = false, val icon: String = "", val short: String = "",
    val prog: Float = -1f, val mark: String = "", val date: String = "",
    /** Ключ выбора: у источников и их групп заголовок отличается от ключа (например, «НТВ+ · Кино»). */
    val key: String = title,
    /** Состояние в архиве; [KIND_NONE] — обычный список без полоски. */
    val kind: Int = KIND_NONE,
    /** Имя плейлиста (источника) — показывается в правой части строки списка каналов. */
    val source: String = "",
    /** Есть ли у канала архив: показывать значок архива справа. */
    val archive: Boolean = false
) {
    companion object {
        const val KIND_NONE = 0
        const val KIND_ARCHIVE = 1
        const val KIND_LIVE = 2
        const val KIND_FUTURE = 3
    }
}

class RowAdapter(private val ctx: Context) : BaseAdapter() {
    private var rows: List<Row> = emptyList()
    var icons = false
    var compact = false
        set(v) { if (field != v) { field = v; notifyDataSetChanged() } }
    var active = ""
    fun set(r: List<Row>) { rows = r; notifyDataSetChanged() }
    fun row(i: Int): Row = rows[i]
    override fun getCount() = rows.size
    override fun getItem(i: Int): Any = rows[i]
    override fun getItemId(i: Int) = i.toLong()
    override fun getView(i: Int, cv: View?, parent: ViewGroup?): View {
        val d = ctx.resources.displayMetrics.density
        fun px(x: Int) = (x * d).toInt()
        val box = (cv as? LinearLayout) ?: LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(6), px(8), px(10), px(8))
            // 0: цветная полоска состояния в архиве (архив / текущая / будущая); у обычных списков скрыта
            addView(View(ctx), LinearLayout.LayoutParams(px(4), px(34)).apply { rightMargin = px(8) })
            // 1: логотип
            addView(ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER }, LinearLayout.LayoutParams(px(48), px(36)))
            // 2: название, передача, полоса прогресса
            val lp = LinearLayout.LayoutParams(0, -2, 1f)
            lp.leftMargin = px(8)
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(ctx).apply { textSize = 20f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                addView(TextView(ctx).apply { textSize = 16f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setTextColor(Theme.sub) })
                addView(ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 1000
                    progressTintList = ColorStateList.valueOf(Theme.accent)
                    progressBackgroundTintList = ColorStateList.valueOf(Theme.stroke)
                }, LinearLayout.LayoutParams(-1, px(3)).apply { topMargin = px(5) })
            }, lp)
            // 3: правая часть строки — имя плейлиста, значки (`▶`, `★`) и значок архива
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                // 0: имя плейлиста
                addView(TextView(ctx).apply {
                    textSize = 13f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    maxWidth = px(110)
                    setTextColor(Theme.sub)
                }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = px(4) })
                // 1: значки состояния (`▶` играет, `★` избранное, `⇅` переносится)
                addView(TextView(ctx).apply { maxLines = 1; setTextColor(Theme.accent) }, LinearLayout.LayoutParams(-2, -2))
                // 2: значок архива (часы/стрелка назад)
                addView(ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageResource(R.drawable.ic_rail_archive)
                    setColorFilter(Theme.sub)
                }, LinearLayout.LayoutParams(px(18), px(18)).apply { leftMargin = px(6) })
            }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = px(8) })
        }
        val r = rows[i]
        val comp = compact
        val stripe = box.getChildAt(0)
        stripe.visibility = if (r.kind == Row.KIND_NONE) View.GONE else View.VISIBLE
        if (r.kind != Row.KIND_NONE) stripe.setBackgroundColor(when (r.kind) {
            Row.KIND_ARCHIVE -> ARCHIVE_INK
            Row.KIND_FUTURE -> FUTURE_INK
            else -> Theme.accent
        })
        val img = box.getChildAt(1) as ImageView
        img.visibility = if (icons) View.VISIBLE else View.GONE
        Logos.load(img, r.icon)
        val tx = box.getChildAt(2) as LinearLayout
        box.gravity = Gravity.CENTER_VERTICAL
        (tx.getChildAt(0) as TextView).apply {
            // служебные группы («Все», «История») и «Без группы» переводятся; названия каналов и групп плейлиста — как есть
            val shownTitle = if (r.tag == "all" || r.tag == "hist" || r.title == "Без группы") L.t(r.title) else r.title
            text = if (comp) r.short.ifEmpty { shownTitle.take(1).uppercase() } else shownTitle
            textSize = if (comp) 24f else 20f * UiScale.f
            gravity = if (comp) Gravity.CENTER_HORIZONTAL else Gravity.START
            setTextColor(when {
                r.kind == Row.KIND_ARCHIVE -> ARCHIVE_INK
                r.kind == Row.KIND_FUTURE -> FUTURE_INK
                r.key == active && active.isNotEmpty() -> Theme.accent
                r.dim -> Theme.gray
                else -> Color.WHITE
            })
        }
        (tx.getChildAt(1) as TextView).apply {
            textSize = 16f * UiScale.f
            visibility = if ((r.sub.isEmpty() && r.date.isEmpty()) || comp) View.GONE else View.VISIBLE
            // будущее приглушено, у архива и текущей передачи дата акцентная
            val subInk = if (r.kind == Row.KIND_FUTURE) Theme.gray else Theme.sub
            val dateInk = if (r.kind == Row.KIND_FUTURE) FUTURE_INK else Theme.accent
            if (r.date.isEmpty()) { text = r.sub; setTextColor(subInk) } else {
                // дата цветом состояния, время и статус передачи — светлым, чтобы дата отличалась от названия
                val full = r.date + "  " + r.sub
                val sp = SpannableString(full)
                sp.setSpan(ForegroundColorSpan(dateInk), 0, r.date.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sp.setSpan(ForegroundColorSpan(subInk), r.date.length, full.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                text = sp
            }
        }
        (tx.getChildAt(2) as ProgressBar).apply {
            visibility = if (r.prog >= 0f && !comp) View.VISIBLE else View.GONE
            progress = (r.prog.coerceIn(0f, 1f) * 1000).toInt()
        }
        val right = box.getChildAt(3) as LinearLayout
        val sourceVisible = !comp && r.source.isNotEmpty()
        (right.getChildAt(0) as TextView).apply {
            visibility = if (sourceVisible) View.VISIBLE else View.GONE
            text = r.source
            textSize = 13f * UiScale.f
        }
        val markVisible = r.mark.isNotEmpty() && !comp
        (right.getChildAt(1) as TextView).apply {
            visibility = if (markVisible) View.VISIBLE else View.GONE
            text = r.mark; textSize = 18f * UiScale.f
        }
        val archiveVisible = r.archive && !comp
        right.getChildAt(2).visibility = if (archiveVisible) View.VISIBLE else View.GONE
        right.visibility = if (sourceVisible || markVisible || archiveVisible) View.VISIBLE else View.GONE
        return box
    }
}
