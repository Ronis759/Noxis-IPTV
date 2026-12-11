package app.iptv.tv

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.provider.Settings
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.widget.AdapterView

/**
 * «Жидкое стекло» (анимации в стиле tvOS): одна стеклянная пластина на окно, которая на пружинах
 * перелетает за выделением — по кнопкам, строкам списков и вкладкам настроек.
 *
 * Внешний вид и поведение перенесены из CleanYourTV (https://github.com/Gathin23/cleanyourtv),
 * MIT License, Copyright (c) 2026 Gathin (полный текст — в assets/licenses.txt).
 * Отличия: пластина работает с любыми видами (не только стеклянными), размер выделенного элемента
 * не меняется, анимации включаются в Настройках → Оформление.
 *
 * Пластина лежит в наложении окна и на разметку экранов не влияет. Перед выводом кадра она смотрит,
 * где сейчас выбранная строка: прокрутку повторяет точно, а смену элемента проходит пружиной.
 * Пока всё стоит на месте, ни одного кадра не запрашивается.
 */
class LiquidGlass private constructor(private val host: ViewGroup) : View(host.context),
    Choreographer.FrameCallback, ViewTreeObserver.OnPreDrawListener {

    companion object {
        /** Пружина: жёсткость и затухание (от затухания зависит «желейность»). */
        private const val STIFFNESS = 480f
        private const val DAMPING = 0.58
        /** Самый большой отскок в пикселях: дальний перелёт не должен проскакивать слишком сильно. */
        private const val MAX_BOUNCE = 36f

        private const val RIM = 0xD9FFFFFF.toInt()
        private const val GLOW_ALPHA = 0x30
        /**
         * Пластина подсвечивает элемент цветом темы: полупрозрачная акцентная заливка с бликом.
         * Раньше она была тёмной, но это приглушало и фон, и текст; подсветка делает выделение ярче.
         * Прозрачность небольшая, чтобы белый текст на тёмном фоне и тёмный текст на акцентных
         * кнопках оставались читаемыми.
         */
        private const val PLATE_TOP_ALPHA = 0x24
        private const val PLATE_BOTTOM_ALPHA = 0x0C
        private const val SHINE_TOP = 0x22FFFFFF
        private const val GLOW_RINGS = 12
        private const val FADE_IN = 150L
        private const val FADE_OUT = 130L
        /** Пластина выступает за элемент на столько dp — место под свечение. */
        private const val OUTSET_DP = 8f
        private const val RADIUS_DP = 12f

        /** Цвет темы с прозрачностью [alpha] — заливка пластины (меняется вместе с темой). */
        private fun plate(alpha: Int): Int = (alpha shl 24) or (Theme.accent and 0xFFFFFF)

        /** Включены ли анимации tvOS (Настройки → Оформление). */
        @Volatile var enabled = true

        /**
         * Временно убрать пластину (например, в сетке телепрограммы, где выделение рисует сам View).
         * Пока true — пластина скрыта и не следует за фокусом.
         */
        @Volatile var suppressed = false

        /** Подключить стекло к окну экрана или диалога. null — анимации выключены в настройках или в системе. */
        fun watch(w: Window): LiquidGlass? {
            if (!enabled) return null
            try {
                if (Settings.Global.getFloat(w.context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f) return null
            } catch (e: Exception) {
                // нет доступа к настройкам системы — считаем, что анимации включены
            }
            val host = w.decorView as ViewGroup
            val g = LiquidGlass(host)
            host.overlay.add(g)
            host.viewTreeObserver.addOnPreDrawListener(g)
            return g
        }
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val ring = RectF()
    private val at = IntArray(2)
    private val dp = resources.displayMetrics.density
    private val outset = OUTSET_DP * dp
    private val maxBounce = MAX_BOUNCE * dp
    private var damping = DAMPING
    private var radius = 0f
    private var target: View? = null
    private var targetLeft = 0
    private var targetTop = 0
    private var cx = 0f
    private var cy = 0f
    private var offX = 0f
    private var offY = 0f
    private var velX = 0f
    private var velY = 0f
    private var shown = false
    private var running = false
    private var last = 0L

    init {
        setFocusable(false)
        isClickable = false
        setWillNotDraw(false)
        alpha = 0f
        setLayerType(LAYER_TYPE_HARDWARE, null)
        rim.style = Paint.Style.STROKE
        rim.strokeWidth = Math.max(1.5f, 2.5f * dp)
        rim.color = RIM
        glow.style = Paint.Style.STROKE
    }

    override fun onPreDraw(): Boolean {
        follow()
        return true
    }

    /** Куда сейчас указывает выделение: строка списка вместо самого списка. */
    private fun focusTarget(): View? {
        var f = host.findFocus()
        if (f is AdapterView<*>) f = f.selectedView ?: f
        return f
    }

    private fun follow() {
        if (!enabled || suppressed) { fadeOut(); return }
        val f = focusTarget()
        if (f == null || f.width == 0 || f.height == 0 || f.alpha == 0f || !f.isShown) {
            fadeOut()
            return
        }
        val w = f.width
        val h = f.height
        // размер пластины меняется сразу, пружинит только положение
        val bw = Math.round(w + 2 * outset)
        val bh = Math.round(h + 2 * outset)
        val rr = Math.min(RADIUS_DP * dp, Math.min(bw, bh) / 2f)
        if (bw != width || bh != height) {
            layout(0, 0, bw, bh)
            invalidate()
        }
        if (Math.abs(rr - radius) > 0.5f) {
            radius = rr
            invalidate()
        }
        f.getLocationInWindow(at)
        val x = at[0] + w / 2f
        val y = at[1] + h / 2f
        if (!shown) {                   // первое появление — сразу на месте, только проявляется
            stop()
            offX = 0f
            offY = 0f
            shown = true
            animate().cancel()
            animate().alpha(1f).setDuration(FADE_IN).start()
        } else if (f != target) {       // выделение перешло дальше: скорость пружины сохраняется
            offX = cx - x
            offY = cy - y
            start()
        } else if (f.left != targetLeft || f.top != targetTop) {  // элемент прокрутился
            offX -= f.left - targetLeft
            offY -= f.top - targetTop
            start()
        }
        target = f
        targetLeft = f.left
        targetTop = f.top
        cx = x + offX
        cy = y + offY
        translationX = cx - bw / 2f
        translationY = cy - bh / 2f
    }

    private fun start() {
        damping = dampingFor(Math.hypot(offX.toDouble(), offY.toDouble()))
        if (running) return
        running = true
        last = System.nanoTime()
        Choreographer.getInstance().postFrameCallback(this)
    }

    /** Затухание, при котором отскок после перелёта на distance не превышает предела. */
    private fun dampingFor(distance: Double): Double {
        if (distance <= maxBounce) return DAMPING
        val ln = Math.log(distance / maxBounce)          // отскок затухающей пружины: distance · e^(−πζ/√(1−ζ²))
        return Math.max(DAMPING, ln / Math.sqrt(Math.PI * Math.PI + ln * ln))
    }

    /** Плавно убрать: выделять нечего. */
    private fun fadeOut() {
        if (!shown) return
        shown = false
        target = null
        stop()
        animate().cancel()
        animate().alpha(0f).setDuration(FADE_OUT).start()
    }

    /** Убрать сразу: экран перестраивается, следующее появление будет без перелёта. */
    fun reset() {
        shown = false
        target = null
        stop()
        animate().cancel()
        alpha = 0f
    }

    private fun stop() {
        velX = 0f
        velY = 0f
        if (!running) return
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
    }

    override fun doFrame(time: Long) {
        if (!running) return
        val dt = Math.max(0f, Math.min(0.064f, (time - last) / 1e9f))
        last = Math.max(last, time)
        val x = spring(offX, velX, dt, damping)
        val y = spring(offY, velY, dt, damping)
        offX = x[0]
        velX = x[1]
        offY = y[0]
        velY = y[1]
        if (rest(x) && rest(y)) {
            offX = 0f
            offY = 0f
            stop()
        } else Choreographer.getInstance().postFrameCallback(this)
        val t = target ?: return
        t.getLocationInWindow(at)
        cx = at[0] + t.width / 2f + offX
        cy = at[1] + t.height / 2f + offY
        translationX = cx - width / 2f
        translationY = cy - height / 2f
    }

    private fun rest(s: FloatArray) = Math.abs(s[0]) < 0.75f && Math.abs(s[1]) < 45f

    /** Точное решение затухающей пружины (масса 1) за время dt: смещение от цели и скорость. Новая цель не обнуляет скорость. */
    private fun spring(off: Float, vel: Float, dt: Float, zeta: Double): FloatArray {
        val w0 = Math.sqrt(STIFFNESS.toDouble())
        val g = zeta * w0
        val wd = w0 * Math.sqrt(1 - zeta * zeta)
        val e = Math.exp(-g * dt)
        val cos = Math.cos(wd * dt)
        val sin = Math.sin(wd * dt)
        val b = (vel + g * off) / wd
        val pos = e * (off * cos + b * sin)
        val v = e * (cos * (b * wd - g * off) - sin * (off * wd + g * b))
        return floatArrayOf(pos.toFloat(), v.toFloat())
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        fill.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), plate(PLATE_TOP_ALPHA), plate(PLATE_BOTTOM_ALPHA), Shader.TileMode.CLAMP)
        shine.shader = LinearGradient(0f, 0f, 0f, h * 0.45f, SHINE_TOP, 0x00FFFFFF, Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        val w = width
        val h = height
        box.set(outset, outset, w - outset, h - outset)
        glow.strokeWidth = outset / GLOW_RINGS + 0.5f
        for (i in 0 until GLOW_RINGS) {
            val o = outset / GLOW_RINGS * (i + 0.5f)
            val t = 1f - i / GLOW_RINGS.toFloat()
            glow.setColor((Math.round(GLOW_ALPHA * t) shl 24) or 0xFFFFFF)
            ring.set(box)
            ring.inset(-o, -o)
            c.drawRoundRect(ring, radius + o, radius + o, glow)
        }
        c.drawRoundRect(box, radius, radius, fill)
        c.save()
        c.clipRect(0f, 0f, w.toFloat(), h * 0.45f)
        c.drawRoundRect(box, radius, radius, shine)
        c.restore()
        c.drawRoundRect(box, radius, radius, rim)
    }
}
