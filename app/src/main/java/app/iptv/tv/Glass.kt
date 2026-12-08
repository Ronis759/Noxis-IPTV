package app.iptv.tv

import android.app.Activity
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable

/**
 * Стеклянный интерфейс (стиль Noxis_TV_Launcher).
 *
 * [Glass] — фоны-«таблетки»: полупрозрачная заливка с бликом сверху, тонкая светлая кромка;
 * у выбранного элемента заливка ярче, а кромка почти белая. Выключается в настройках —
 * тогда остаются прежние сплошные заливки без кромки.
 *
 * [Backdrop] — «матовое стекло»: снимок экрана под окном (диалоги) или размытый кадр видео
 * (OSD и панели, если плеер работает через TextureView и включён захват кадра).
 */
object Glass {
    /** Включён ли стеклянный стиль (Настройки → Оформление). Читается при построении экрана. */
    @Volatile var on = true

    /** Захват кадра видео для матового стекла (включается вместе со стеклянным интерфейсом). Плеер должен работать через TextureView. */
    @Volatile var frostVideo = true

    /** Кромка неактивного стекла и почти белая кромка выбранного элемента. */
    const val RIM = 0x26FFFFFF.toInt()
    const val RIM_FOCUS = 0xDDFFFFFF.toInt()

    /** Насколько ярче заливка в фокусе: полупрозрачный белый поверх базового цвета. */
    private const val FOCUS_BLEND = 0x38

    /**
     * Стекло с состояниями: обычное и в фокусе/нажатии.
     * [normal]/[focused] — заливка (цвет темы с нужной прозрачностью), [radiusDp] — скругление.
     * Порядок addState важен: Android берёт первое подходящее состояние, а пустой набор «обычное»
     * подходит всегда — поэтому он последним. Фокус и нажатие заданы отдельными наборами:
     * «фокус И нажатие» требует совпадения всех флагов сразу и по одному из них не срабатывает.
     */
    fun bg(normal: Int, focused: Int = overWhite(normal, FOCUS_BLEND), radiusDp: Float = 16f): Drawable {
        val base = if (on) shape(normal, radiusDp, RIM) else fill(normal, radiusDp)
        val hot = if (on) shape(focused, radiusDp, RIM_FOCUS) else fill(focused, radiusDp)
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), hot)
            addState(intArrayOf(android.R.attr.state_pressed), hot)
            addState(intArrayOf(), base)
        }
    }

    /** Заливка карточки в стиле сайта: тёмный сине-фиолетовый градиент сверху вниз. */
    fun siteCard(fill: Int, radiusDp: Float = 20f): Drawable {
        val top = overWhite(fill, 0x16)
        val mid = Color.rgb(
            (Color.red(fill) * 0.5f + 32).toInt().coerceIn(0, 255),
            (Color.green(fill) * 0.5f + 28).toInt().coerceIn(0, 255),
            (Color.blue(fill) * 0.5f + 46).toInt().coerceIn(0, 255)
        ) or 0xFF000000.toInt()
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp
            orientation = GradientDrawable.Orientation.TOP_BOTTOM
            colors = intArrayOf(top, mid, fill)
            setStroke(Math.max(1, (radiusDp / 14f).toInt()), RIM)
        }
    }

    /** Полупрозрачный белый поверх [f] (блик стекла); непрозрачность исходного цвета сохраняется. */
    fun overWhite(f: Int, a: Int): Int {
        fun ch(c: Int) = c * (255 - a) / 255 + a
        return (f and 0xFF000000.toInt()) or
            (ch(f shr 16 and 255) shl 16) or
            (ch(f shr 8 and 255) shl 8) or
            ch(f and 255)
    }

    /** Заливка с бликом сверху (верх чуть светлее) и кромкой [rim]. */
    private fun shape(fill: Int, radiusDp: Float, rim: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp
        orientation = GradientDrawable.Orientation.TOP_BOTTOM
        colors = intArrayOf(overWhite(fill, 0x18), fill)
        setStroke(Math.max(1, Math.round(radiusDp / 12f)), rim)
    }

    /** Сплошная заливка без кромки (стекло выключено). */
    private fun fill(c: Int, radiusDp: Float): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp
        setColor(c)
    }

    /**
     * Стекло поверх видео: размытый кадр из [Backdrop] + вуаль [veil] + блик и кромка (стиль Frost лаунчера).
     * Кадра нет — рисуется одна вуаль (полупрозрачное стекло). Ставится один раз при построении экрана:
     * фон сам подхватывает свежий кадр при каждой перерисовке.
     */
    fun frost(host: android.view.View, veil: Int, radiusDp: Float = 16f): Drawable =
        FrostDrawable(host, veil, radiusDp)
}

/**
 * Размытый кадр видео как фон: вид показывает свой участок экрана, а не сжатый весь кадр.
 * Кадр берётся у TextureView плеера ([Backdrop.frostFrom]) и обновляется при каждом показе OSD.
 */
private class FrostDrawable(private val host: android.view.View, private val veil: Int, private val radius: Float) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bp = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
        // кадр под стеклом чуть приподнят по яркости и насыщенности — иначе на тёмном видео стекло выглядит грязным
        val m = android.graphics.ColorMatrix()
        m.setSaturation(1.2f)
        m.postConcat(android.graphics.ColorMatrix(floatArrayOf(
            0.85f, 0f, 0f, 0f, 28f,
            0f, 0.85f, 0f, 0f, 28f,
            0f, 0f, 0.85f, 0f, 28f,
            0f, 0f, 0f, 1f, 0f)))
        colorFilter = android.graphics.ColorMatrixColorFilter(m)
    }
    private val R = RectF()
    private val E = RectF()
    private val path = Path()
    private val at = IntArray(2)
    private var lastH = 0f
    private var tintShader: LinearGradient? = null
    private var glossShader: LinearGradient? = null
    private var rimShader: LinearGradient? = null

    override fun draw(c: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        if (h != lastH || tintShader == null) {
            lastH = h
            tintShader = LinearGradient(0f, 0f, 0f, h, TINT_TOP, TINT_BOT, Shader.TileMode.CLAMP)
            val gloss = Math.min(h * 0.5f, GLOSS_DP * host.resources.displayMetrics.density)
            glossShader = LinearGradient(0f, 0f, 0f, gloss, GLOSS, 0x00FFFFFF, Shader.TileMode.CLAMP)
            rimShader = LinearGradient(0f, 0f, 0f, h,
                intArrayOf(0x5CFFFFFF, 0x24FFFFFF, 0x1CFFFFFF, 0x34FFFFFF),
                floatArrayOf(0f, 0.35f, 0.72f, 1f), Shader.TileMode.CLAMP)
        }
        R.set(0f, 0f, w, h)
        path.reset()
        path.addRoundRect(R, radius, radius, Path.Direction.CW)
        val sc = c.save()
        c.clipPath(path)
        val bm = Backdrop.videoSoft
        if (bm != null && Backdrop.videoW > 0 && Backdrop.videoH > 0) {
            host.getLocationInWindow(at)
            // кадр рисуем так, чтобы под стеклом был свой участок экрана, а не сжатый целиком
            c.save()
            c.translate(-at[0].toFloat(), -at[1].toFloat())
            c.drawBitmap(bm, null, RectF(0f, 0f, Backdrop.videoW.toFloat(), Backdrop.videoH.toFloat()), bp)
            c.restore()
        }
        p.shader = null; p.color = veil
        c.drawRect(R, p)
        p.shader = tintShader
        c.drawRect(R, p)
        val gloss = Math.min(h * 0.5f, GLOSS_DP * host.resources.displayMetrics.density)
        p.shader = glossShader
        c.drawRect(0f, 0f, w, gloss, p)
        c.restoreToCount(sc)
        // кромка: светится сверху, гаснет по бокам, слабо отсвечивает снизу
        val sw = Math.max(1.2f, 1.5f * host.resources.displayMetrics.density)
        E.set(sw / 2, sw / 2, w - sw / 2, h - sw / 2)
        p.style = Paint.Style.STROKE
        p.strokeWidth = sw
        p.shader = rimShader
        c.drawRoundRect(E, Math.max(0f, radius - sw / 2), Math.max(0f, radius - sw / 2), p)
        p.style = Paint.Style.FILL
        p.shader = null
    }

    override fun setAlpha(alpha: Int) { }
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        // высветленность и блик Frost из лаунчера: верх чуть светлее низа, блестящая полоса сверху
        private const val TINT_TOP = 0x22FFFFFF.toInt()
        private const val TINT_BOT = 0x14FFFFFF.toInt()
        private const val GLOSS = 0x10FFFFFF.toInt()
        private const val GLOSS_DP = 52f
    }
}

/**
 * «Матовое стекло»: размытый кадр видео ([frostFrom], для OSD и панелей поверх эфира)
 * или снимок экрана под окном ([capture], для диалогов).
 */
object Backdrop {
    /** Размытый кадр видео и размер экрана, к которому он относится. */
    @Volatile var videoSoft: Bitmap? = null
    var videoW = 0
        private set
    var videoH = 0
        private set
    private var videoAt = 0L
    private var soft: Bitmap? = null

    /**
     * Кадр с TextureView [tv]: уменьшение в 8 раз, размытие. Не чаще раза в [minMs] мс —
     * при быстром переключении каналов кадр не переснимается зря.
     */
    fun frostFrom(tv: android.view.TextureView, minMs: Long = 400) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (videoSoft != null && now - videoAt < minMs) return
        try {
            val w = tv.width
            val h = tv.height
            if (w <= 0 || h <= 0) return
            val b = tv.getBitmap(Math.max(8, w / 8), Math.max(8, h / 8)) ?: return
            videoSoft = smooth(blur(b, 2))
            videoW = w
            videoH = h
            videoAt = now
        } catch (e: Throwable) {
            // кадр мог не найтись (видео ещё не показывается) — остаётся прежний или пустой фон
        }
    }

    /** Убрать кадр видео (панель закрыта, видео пошло заново). */
    fun clearVideo() {
        videoSoft = null
        videoAt = 0L
    }

    /** Снимок окна [a]: уменьшение в 8 раз, размытие. Вызывать до того, как окно добавлено на экран. */
    fun capture(a: Activity) {
        soft = null
        try {
            val d = a.window.decorView
            val w = d.width
            val h = d.height
            if (w <= 0 || h <= 0) return
            val b = Bitmap.createBitmap(Math.max(8, w / 8), Math.max(8, h / 8), Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            c.scale(b.width / w.toFloat(), b.height / h.toFloat())
            d.draw(c)
            soft = smooth(blur(b, 2))
        } catch (e: Throwable) {
            soft = null
        }
    }

    /** Фон «матового стекла»: размытый снимок + вуаль [dim]. null — снимка нет, берём сплошную вуаль. */
    fun frostBg(res: Resources, dim: Int): Drawable? {
        val bm = soft ?: return null
        val veil = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; setColor(dim) }
        return LayerDrawable(arrayOf(BitmapDrawable(res, bm), veil))
    }

    /** Убрать снимок (окно закрыто). */
    fun clear() { soft = null }

    /** Размытие «коробкой»: 3 прохода по горизонтали и вертикали, радиус [r]. */
    private fun blur(src: Bitmap, r: Int): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        repeat(3) {
            line(px, w, h, r, true)
            line(px, w, h, r, false)
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    /** Маленькая размытая картинка при растяжении даёт «пиксели»: увеличим и сгладим ещё одним проходом. */
    private fun smooth(src: Bitmap): Bitmap {
        var b = src
        repeat(2) { if (b.width < 400) b = Bitmap.createScaledBitmap(b, b.width * 2, b.height * 2, true) }
        if (b === src) return b
        val w = b.width
        val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        line(px, w, h, 2, true)
        line(px, w, h, 2, false)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    /** Один проход скользящего среднего по строкам или столбцам. */
    private fun line(px: IntArray, w: Int, h: Int, r: Int, horiz: Boolean) {
        val n = if (horiz) w else h
        val m = if (horiz) h else w
        val buf = IntArray(n)
        val win = 2 * r + 1
        fun idx(i: Int, j: Int) = if (horiz) j * w + i else i * h + j
        for (j in 0 until m) {
            var sr = 0; var sg = 0; var sb = 0
            for (k in -r..r) {
                val p = px[idx(k.coerceIn(0, n - 1), j)]
                sr += p shr 16 and 255; sg += p shr 8 and 255; sb += p and 255
            }
            for (i in 0 until n) {
                buf[i] = -0x1000000 or ((sr / win) shl 16) or ((sg / win) shl 8) or (sb / win)
                val add = px[idx(Math.min(n - 1, i + r + 1), j)]
                val rem = px[idx(Math.max(0, i - r), j)]
                sr += (add shr 16 and 255) - (rem shr 16 and 255)
                sg += (add shr 8 and 255) - (rem shr 8 and 255)
                sb += (add and 255) - (rem and 255)
            }
            for (i in 0 until n) px[idx(i, j)] = buf[i]
        }
    }
}
