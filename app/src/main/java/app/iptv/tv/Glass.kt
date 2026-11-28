package app.iptv.tv

import android.app.Activity
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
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
 * [Backdrop] — снимок экрана под окном, уменьшенный и размытый: «матовое стекло» подложек.
 * Видео (SurfaceView) в снимок не попадает — под ним остаётся тёмная вуаль.
 */
object Glass {
    /** Включён ли стеклянный стиль (Настройки → Оформление). Читается при построении экрана. */
    @Volatile var on = true

    /** Кромка неактивного стекла и почти белая кромка выбранного элемента. */
    const val RIM = 0x26FFFFFF.toInt()
    const val RIM_FOCUS = 0xDDFFFFFF.toInt()

    /** Насколько ярче заливка в фокусе: полупрозрачный белый поверх базового цвета. */
    private const val FOCUS_BLEND = 0x38

    /**
     * Стекло с состояниями: обычное и в фокусе/нажатии.
     * [normal]/[focused] — заливка (цвет темы с нужной прозрачностью), [radiusDp] — скругление.
     */
    fun bg(normal: Int, focused: Int = overWhite(normal, FOCUS_BLEND), radiusDp: Float = 16f): Drawable {
        if (!on) return StateListDrawable().apply {
            addState(intArrayOf(), fill(normal, radiusDp))
            addState(intArrayOf(android.R.attr.state_focused, android.R.attr.state_pressed), fill(focused, radiusDp))
        }
        return StateListDrawable().apply {
            addState(intArrayOf(), shape(normal, radiusDp, RIM))
            addState(intArrayOf(android.R.attr.state_focused, android.R.attr.state_pressed), shape(focused, radiusDp, RIM_FOCUS))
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
}

/**
 * Снимок экрана под диалогом, уменьшенный и размытый: «матовое стекло».
 * [capture] вызывается один раз при открытии окна, [frostBg] возвращает готовый фон.
 */
object Backdrop {
    private var soft: Bitmap? = null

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
