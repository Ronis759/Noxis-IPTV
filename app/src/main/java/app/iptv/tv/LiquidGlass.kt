package app.iptv.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.provider.Settings
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.widget.AdapterView
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * «Жидкое стекло» (анимации в стиле tvOS): одна стеклянная пластина-линза на окно, которая
 * на пружинах перелетает за выделением — по кнопкам, строкам списков и вкладкам настроек.
 *
 * Основа (следование за фокусом на пружине) перенесена из CleanYourTV
 * (https://github.com/Gathin23/cleanyourtv), MIT License, Copyright (c) 2026 Gathin.
 *
 * Оптика линзы и пружины переработаны по библиотеке liquid-glass
 * (https://github.com/bilalgursen/liquid-glass), MIT License, Copyright (c) 2026 Bilal Abdullah Gursen:
 * — фаска с внутренними тенями по нормали (как в шейдере runtime.ts);
 * — светящаяся кромка: справа по центру ярче, слева слабее, снизу тёплый блик-каустика;
 * — верхнее затемнение-отражение (top reflection) и мягкая тень под пластиной;
 * — «покачивание» размеров: пружины X и Y с разной скоростью и затуханием (HOVER_X / HOVER_Y),
 *   поэтому при смене размера выделения стекло колышется как капля жидкости;
 * — пружина нажатия (PRESS): при удержании OK стекло слегка сжимается и пружинит обратно.
 *
 * Искажения фона под пластиной нет (фон не захватывается) — только стиль линзы.
 *
 * Пластина лежит в наложении окна и на разметку экранов не влияет. Перед выводом кадра она смотрит,
 * где сейчас выбранная строка: прокрутку повторяет точно, а смену элемента проходит пружиной.
 * Пока всё стоит на месте, ни одного кадра не запрашивается.
 */
class LiquidGlass private constructor(private val host: ViewGroup) : View(host.context),
    Choreographer.FrameCallback, ViewTreeObserver.OnPreDrawListener {

    companion object {
        // ── Пружины (значения из liquid-glass: controls/glass/physics.ts) ──
        /** Перелёт пластины за фокусом: omega ≈ sqrt(480), затухание 0.58. */
        private const val MOVE_OMEGA = 21.91f
        private const val MOVE_ZETA = 0.58f
        /** Самый большой отскок в пикселях: дальний перелёт не должен проскакивать слишком сильно. */
        private const val MAX_BOUNCE_DP = 36f

        /**
         * Покачивание размеров (HOVER_X / HOVER_Y). У ширины и высоты разные скорость и затухание,
         * поэтому они перелетают цель не в такт и стекло колышется, как капля.
         */
        private const val HOVER_X_OMEGA = 17f
        private const val HOVER_X_ZETA = 0.42f
        private const val HOVER_Y_OMEGA = 12f
        private const val HOVER_Y_ZETA = 0.34f

        /** Пружина нажатия (PRESS): мягкое сжатие при удержании кнопки. */
        private const val PRESS_OMEGA = 16f
        private const val PRESS_ZETA = 0.6f
        private const val PRESS_GROW_X = 0.025f      // на сколько расширяется по X при нажатии
        private const val PRESS_SHRINK_Y = 0.07f     // на сколько сжимается по Y при нажатии

        // ── Оптика линзы (константы шейдера liquid-glass: controls/glass/runtime.ts) ──
        private const val BEVEL_RATIO = 0.42f        // ширина фаски от высоты пластины
        private const val CENTRE_FLAT = 0.7142857f   // 1 / 1.4 — пологость плоской середины
        private const val INNER_SHADE = 0.30f        // сила внутренних теней фаски
        private const val TOP_REFLECTION = 0.30f     // верхнее отражение
        private const val RIM_INTENSITY = 0.85f      // яркость светящейся кромки
        private const val CAUSTIC = 0.14f            // тёплый блик-каустика снизу
        private const val SHADOW_OPACITY = 0.38f     // тень под пластиной
        private const val SHADOW_OFFSET_RATIO = 0.16f
        private const val SHADOW_SOFT_RATIO = 0.26f
        private const val GLOSS_POW = 0.4545f        // 1 / 2.2 — перевод линейного множителя в sRGB

        /** Заливка пластины цветом темы: сверху плотнее, снизу прозрачнее (как было раньше). */
        private const val PLATE_TOP_ALPHA = 0x24
        private const val PLATE_BOTTOM_ALPHA = 0x0C
        private const val GLOW_ALPHA = 0x30
        private const val GLOW_RINGS = 12
        private const val FADE_IN = 150L
        private const val FADE_OUT = 130L
        /** Пластина выступает за элемент на столько dp — место под свечение и тень. */
        private const val OUTSET_DP = 16f
        private const val RADIUS_DP = 12f
        /** Скругление как доля высоты: у невысоких кнопок пластина становится капсулой. */
        private const val RADIUS_RATIO = 0.42f
        /** Предел пикселей для расчёта линзы: большие пластины считаются в уменьшенном виде и растягиваются. */
        private const val MAX_CACHED_PIXELS = 64000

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
            host.viewTreeObserver.also { g.observer = it; it.addOnPreDrawListener(g) }
            return g
        }
    }

    /** Пружина: текущее значение [x] и скорость [v]. */
    private class Spring(var x: Float = 0f, var v: Float = 0f)

    private val dp = resources.displayMetrics.density
    private val outset = OUTSET_DP * dp
    private val maxBounce = MAX_BOUNCE_DP * dp
    private val at = IntArray(2)

    // положение пластины (смещение от центра выделения; цель — 0)
    private val moveX = Spring()
    private val moveY = Spring()
    private var moveZeta = MOVE_ZETA
    // масштаб размеров (цель — 1); разные пружины для X и Y дают «жидкое» покачивание
    private val hoverX = Spring(1f)
    private val hoverY = Spring(1f)
    // нажатие (цель — 0 или 1)
    private val pressS = Spring()
    private var pressTarget = 0f

    private var target: View? = null
    private var observer: ViewTreeObserver? = null
    private var disposed = false
    private var targetLeft = 0
    private var targetTop = 0
    private var cx = 0f
    private var cy = 0f
    private var shown = false
    private var running = false
    private var last = 0L
    private var radius = 0f

    // кэш отрисованной линзы (пересчитывается при смене размера или цвета темы)
    private var lens: Bitmap? = null
    private var lensW = 0
    private var lensH = 0
    private var lensRadius = 0f
    private var lensAccent = 0

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val box = RectF()
    private val ring = RectF()
    private val dst = RectF()

    init {
        setFocusable(false)
        isClickable = false
        setWillNotDraw(false)
        alpha = 0f
        setLayerType(LAYER_TYPE_HARDWARE, null)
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
        val bw = Math.round(w + 2 * outset)
        val bh = Math.round(h + 2 * outset)
        val oldBw = width
        val oldBh = height
        if (bw != oldBw || bh != oldBh) {
            // размер меняется сразу, а «покачивание» догоняет новую ширину и высоту пружинами:
            // стартуем с прежнего видимого размера, чтобы стекло плавно перетекало в новый
            val sizeChanged = shown && oldBw > 0 && oldBh > 0
            if (sizeChanged) {
                hoverX.x = (oldBw * hoverX.x / bw).coerceIn(0.55f, 1.6f)
                hoverY.x = (oldBh * hoverY.x / bh).coerceIn(0.55f, 1.6f)
            }
            layout(0, 0, bw, bh)
            if (sizeChanged) ensureLoop()
            invalidate()
        }
        val rr = lensRadius(w.toFloat(), h.toFloat())
        if (abs(rr - radius) > 0.5f) {
            radius = rr
            invalidate()
        }
        f.getLocationInWindow(at)
        val x = at[0] + w / 2f
        val y = at[1] + h / 2f
        if (!shown) {                   // первое появление — сразу на месте, только проявляется
            stop()
            resetSprings()
            shown = true
            animate().cancel()
            animate().alpha(1f).setDuration(FADE_IN).start()
        } else if (f != target) {       // выделение перешло дальше: скорость пружины сохраняется
            moveX.x = cx - x
            moveY.x = cy - y
            startMove()
        } else if (f.left != targetLeft || f.top != targetTop) {  // элемент прокрутился
            moveX.x -= f.left - targetLeft
            moveY.x -= f.top - targetTop
            startMove()
        }
        target = f
        targetLeft = f.left
        targetTop = f.top
        cx = x + moveX.x
        cy = y + moveY.x
        translationX = cx - bw / 2f
        translationY = cy - bh / 2f
        // нажатие (удержание OK): отдельная пружина сжимает стекло
        val p = if (f.isPressed) 1f else 0f
        if (p != pressTarget) {
            pressTarget = p
            ensureLoop()
        }
        applyScale()
    }

    /** Запуск перелёта: затухание подбирается так, чтобы отскок не превысил [maxBounce]. */
    private fun startMove() {
        moveZeta = dampingFor(hypot(moveX.x, moveY.x))
        ensureLoop()
    }

    /** Затухание, при котором отскок после перелёта на distance не превышает предела. */
    private fun dampingFor(distance: Float): Float {
        if (distance <= maxBounce) return MOVE_ZETA
        val l = ln(distance / maxBounce)          // отскок затухающей пружины: distance · e^(−πζ/√(1−ζ²))
        return max(MOVE_ZETA, l / sqrt((Math.PI * Math.PI).toFloat() + l * l))
    }

    /** Плавно убрать: выделять нечего. */
    private fun fadeOut() {
        if (!shown) return
        shown = false
        target = null
        stop()
        resetSprings()
        animate().cancel()
        animate().alpha(0f).setDuration(FADE_OUT).start()
    }

    /** Убрать сразу: экран перестраивается, следующее появление будет без перелёта. */
    fun reset() {
        shown = false
        target = null
        stop()
        resetSprings()
        animate().cancel()
        alpha = 0f
    }

    private fun resetSprings() {
        moveX.x = 0f; moveX.v = 0f
        moveY.x = 0f; moveY.v = 0f
        hoverX.x = 1f; hoverX.v = 0f
        hoverY.x = 1f; hoverY.v = 0f
        pressS.x = 0f; pressS.v = 0f
        pressTarget = 0f
        applyScale()
    }

    private fun stop() {
        if (!running) return
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
    }

    private fun ensureLoop() {
        if (running) return
        running = true
        last = System.nanoTime()
        Choreographer.getInstance().postFrameCallback(this)
    }

    /** Применить масштаб: покачивание размеров и сжатие при нажатии. */
    private fun applyScale() {
        scaleX = hoverX.x * (1f + PRESS_GROW_X * pressS.x)
        scaleY = hoverY.x * (1f - PRESS_SHRINK_Y * pressS.x)
    }

    /**
     * Шаг затухающей пружины (масса 1) за время dt к цели target; новая цель не обнуляет скорость.
     * Точное решение, как stepSpring в physics.ts библиотеки liquid-glass.
     */
    private fun Spring.step(target: Float, omega: Float, zeta: Float, dt: Float) {
        val d = x - target
        val wd = omega * sqrt(1f - zeta * zeta)
        val b = (v + zeta * omega * d) / wd
        val e = exp(-zeta * omega * dt)
        val c = cos(wd * dt)
        val s = sin(wd * dt)
        val nx = target + (d * c + b * s) * e
        v = e * wd * (b * c - d * s) - zeta * omega * (nx - target)
        x = nx
    }

    private fun moveAtRest() = abs(moveX.x) < 0.75f && abs(moveX.v) < 45f && abs(moveY.x) < 0.75f && abs(moveY.v) < 45f

    private fun settled(s: Spring, target: Float, eps: Float, velEps: Float) =
        abs(s.x - target) < eps && abs(s.v) < velEps

    private fun stepMove(dt: Float): Boolean {
        if (moveAtRest()) { moveX.x = 0f; moveX.v = 0f; moveY.x = 0f; moveY.v = 0f; return false }
        moveX.step(0f, MOVE_OMEGA, moveZeta, dt)
        moveY.step(0f, MOVE_OMEGA, moveZeta, dt)
        val done = moveAtRest()
        if (done) { moveX.x = 0f; moveX.v = 0f; moveY.x = 0f; moveY.v = 0f }
        return !done
    }

    private fun stepHover(dt: Float): Boolean {
        if (settled(hoverX, 1f, 0.0006f, 0.004f) && settled(hoverY, 1f, 0.0006f, 0.004f)) {
            hoverX.x = 1f; hoverX.v = 0f; hoverY.x = 1f; hoverY.v = 0f
            return false
        }
        hoverX.step(1f, HOVER_X_OMEGA, HOVER_X_ZETA, dt)
        hoverY.step(1f, HOVER_Y_OMEGA, HOVER_Y_ZETA, dt)
        val done = settled(hoverX, 1f, 0.0006f, 0.004f) && settled(hoverY, 1f, 0.0006f, 0.004f)
        if (done) { hoverX.x = 1f; hoverX.v = 0f; hoverY.x = 1f; hoverY.v = 0f }
        return !done
    }

    private fun stepPress(dt: Float): Boolean {
        if (settled(pressS, pressTarget, 0.001f, 0.005f)) { pressS.x = pressTarget; pressS.v = 0f; return false }
        pressS.step(pressTarget, PRESS_OMEGA, PRESS_ZETA, dt)
        val done = settled(pressS, pressTarget, 0.001f, 0.005f)
        if (done) { pressS.x = pressTarget; pressS.v = 0f }
        return !done
    }

    override fun doFrame(time: Long) {
        if (!running) return
        val dt = max(0f, min(0.064f, (time - last) / 1e9f))
        last = max(last, time)
        val moving = stepMove(dt)
        val hovering = stepHover(dt)
        val pressing = stepPress(dt)
        val t = target
        if (t != null) {
            t.getLocationInWindow(at)
            cx = at[0] + t.width / 2f + moveX.x
            cy = at[1] + t.height / 2f + moveY.x
            translationX = cx - width / 2f
            translationY = cy - height / 2f
        }
        applyScale()
        if (moving || hovering || pressing) Choreographer.getInstance().postFrameCallback(this)
        else stop()
    }

    /** Снимает слушатель pre-draw: иначе ViewTreeObserver удерживает пластину и всё окно после пересоздания. */
    private fun detachListener() {
        observer?.let { if (it.isAlive) it.removeOnPreDrawListener(this) }
        observer = null
    }

    /** Полностью отключить пластину: остановить анимацию, снять слушатель и убрать из наложения окна. */
    fun dispose() {
        if (disposed) return
        disposed = true
        stop()
        detachListener()
        runCatching { host.overlay.remove(this) }
    }

    override fun onDetachedFromWindow() {
        stop()
        detachListener()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        // масштабирование (покачивание и нажатие) — вокруг центра пластины
        pivotX = w / 2f
        pivotY = h / 2f
    }

    // ── Отрисовка линзы ──

    private fun clamp01(v: Float) = if (v < 0f) 0f else if (v > 1f) 1f else v

    /** Плавный переход 0…1 между e0 и e1 (как smoothstep в GLSL; работает и при e0 > e1). */
    private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = clamp01((x - e0) / (e1 - e0))
        return t * t * (3f - 2f * t)
    }

    /** Расстояние со знаком до скруглённого прямоугольника (отрицательное внутри). */
    private fun sdRound(px: Float, py: Float, halfW: Float, halfH: Float, r: Float): Float {
        val qx = abs(px) - (halfW - r)
        val qy = abs(py) - (halfH - r)
        val ox = if (qx > 0f) qx else 0f
        val oy = if (qy > 0f) qy else 0f
        return hypot(ox, oy) + min(max(qx, qy), 0f) - r
    }

    /** Высота фаски: 0 у самой кромки, 1 в плоской середине (профиль из шейдера liquid-glass). */
    private fun bevelHeight(dist: Float, bevel: Float): Float {
        val t = clamp01(-dist / bevel)
        val a = 1f - t.pow(CENTRE_FLAT)
        return sqrt(max(0f, 1f - a * a))
    }

    /** Скругление пластины: не больше половины меньшей стороны и растёт с высотой (капсула у кнопок). */
    private fun lensRadius(pw: Float, ph: Float): Float = min(min(pw, ph) / 2f, max(RADIUS_DP * dp, ph * RADIUS_RATIO))

    /** Свечение вокруг пластины — цвет темы, подсветлённый к белому. */
    private fun glowColor(accent: Int): Int {
        fun mix(c: Int) = (c + (255 - c) * 0.55f).toInt().coerceIn(0, 255)
        return Color.rgb(mix(Color.red(accent)), mix(Color.green(accent)), mix(Color.blue(accent)))
    }

    private fun lensBitmap(w: Int, h: Int, rr: Float, accent: Int): Bitmap {
        val old = lens
        if (old != null && lensW == w && lensH == h && lensRadius == rr && lensAccent == accent) return old
        val bm = renderLens(w, h, rr, accent)
        lens = bm
        lensW = w
        lensH = h
        lensRadius = rr
        lensAccent = accent
        return bm
    }

    /**
     * Расчёт пикселей линзы (порт шейдера liquid-glass без преломления фона):
     * фаска и её внутренние тени, светящаяся кромка, верхнее отражение, каустика, тень и заливка темы.
     */
    private fun renderLens(w: Int, h: Int, r: Float, accent: Int): Bitmap {
        // большие пластины считаем в уменьшенном виде (потом растягиваем) — чтобы не подтормаживать на ТВ
        val count = w * h
        val scale = if (count > MAX_CACHED_PIXELS) sqrt(MAX_CACHED_PIXELS.toFloat() / count) else 1f
        val bw = max(1, Math.round(w * scale))
        val bh = max(1, Math.round(h * scale))
        val pixels = IntArray(bw * bh)
        val invScale = 1f / scale

        val halfW = (w - 2f * outset) / 2f
        val halfH = (h - 2f * outset) / 2f
        val cx = w / 2f
        val cy = h / 2f
        val plateH = 2f * halfH
        val ph = h - 2f * outset
        val bevel = min(halfH, max(2f * dp, plateH * BEVEL_RATIO))
        val step = max(0.75f * dp, plateH * 0.0104f)
        val rimW = max(1.0f * dp, 1.5f)
        val shOff = plateH * SHADOW_OFFSET_RATIO
        val shSoft = max(6f * dp, plateH * SHADOW_SOFT_RATIO)
        val borderPx = 8f * dp
        val topA = PLATE_TOP_ALPHA / 255f
        val botA = PLATE_BOTTOM_ALPHA / 255f
        val aR = Color.red(accent) / 255f
        val aG = Color.green(accent) / 255f
        val aB = Color.blue(accent) / 255f
        val gaussK = halfH * 0.5f
        val deepDist = -(bevel + rimW * 3.4f)

        var idx = 0
        for (by in 0 until bh) {
            val fy = (by + 0.5f) * invScale
            val ly = fy - cy
            val lyN = ly / halfH
            val ty = clamp01((fy - outset) / ph)
            val alpha0 = topA + (botA - topA) * ty
            for (bx in 0 until bw) {
                val fx = (bx + 0.5f) * invScale
                val lx = fx - cx
                val dist = sdRound(lx, ly, halfW, halfH, r)

                if (dist >= 0.5f) {
                    // снаружи линзы — только мягкая тень под пластиной
                    val dNear = sdRound(lx, ly - shOff, halfW, halfH, r)
                    val dFar = sdRound(lx, ly - shOff * 1.6f, halfW, halfH, r)
                    val nearF = 1f - smoothstep(-0.05f * plateH, shSoft, dNear)
                    val farF = 1f - smoothstep(-0.08f * plateH, shSoft * 1.5f, dFar)
                    var sh = (nearF + farF) * SHADOW_OPACITY
                    sh *= smoothstep(-0.1f, 0.9f, lyN) * 0.92f + 0.08f
                    sh *= smoothstep(-4f * dp, 14f * dp, dist)
                    sh = min(sh, 0.85f)
                    val edgeD = min(min(fx, fy), min(w - fx, h - fy))
                    sh *= smoothstep(0f, borderPx, edgeD)
                    val sa = Math.round(clamp01(sh) * 255f)
                    pixels[idx++] = if (sa <= 0) 0 else sa shl 24
                    continue
                }

                val cov = clamp01(0.5f - dist)
                var shade = 1f
                var rimI = 0f
                var rimR = 1f
                var rimG = 1f
                var rimB = 1f
                var causticI = 0f

                if (dist > deepDist) {
                    val hgt = bevelHeight(dist, bevel)
                    val depth = clamp01(1f - hgt)
                    // направление наружу от кромки (градиент SDF)
                    val sdx = sdRound(lx + step, ly, halfW, halfH, r) - dist
                    val sdy = sdRound(lx, ly + step, halfW, halfH, r) - dist
                    val slen = hypot(sdx, sdy)
                    val dirX = if (slen > 1e-5f) sdx / slen else 0f
                    val dirY = if (slen > 1e-5f) sdy / slen else 0f
                    val up = max(-dirY, 0f)
                    val down = max(dirY, 0f)
                    val left = max(-dirX, 0f)
                    val right = max(dirX, 0f)

                    // внутренние тени фаски (три полосы, как в шейдере)
                    val f1 = clamp01(1f - smoothstep(-0.19f * bevel, -0.024f * bevel, dist) *
                        (up + left * 0.6f + right * 0.3f + down * 0.15f) * INNER_SHADE * 2.2f)
                    val f2 = clamp01(1f - smoothstep(-0.73f * bevel, -0.13f * bevel, dist) *
                        left * INNER_SHADE * 2.0f)
                    val ex = (dist + 0.45f * bevel) / (0.26f * bevel)
                    val f3 = clamp01(1f - exp(-ex * ex) *
                        (right * 0.9f + up * 0.5f + left * 0.4f + down * 0.3f) * INNER_SHADE * 1.5f)
                    shade = (f1 * f2 * f3).pow(GLOSS_POW)

                    // светящаяся кромка: справа по центру ярче всего, слева слабее, снизу чуть-чуть
                    val rd = abs(dist + rimW * 1.8f)
                    val rimMask = 1f - smoothstep(0f, rimW * 1.6f, rd)
                    if (rimMask > 0f) {
                        val gy = ly / gaussK
                        val gauss = exp(-gy * gy)
                        val wRim = right * right * gauss * 0.9f + down * down * 0.2f + left * left * 0.55f
                        rimI = rimMask * wRim * RIM_INTENSITY
                        if (rimI > 0f) {
                            val nx = lx / halfW
                            val warmMix = smoothstep(0.1f, -0.5f, nx) // слева тепло, справа холоднее
                            val ccR = 0.82f + (1.20f - 0.82f) * warmMix
                            val ccG = 0.90f + (0.95f - 0.90f) * warmMix
                            val ccB = 1.08f + (0.78f - 1.08f) * warmMix
                            val dm = down * 0.6f
                            rimR = 1f + (ccR - 1f) * dm
                            rimG = 1f + (ccG - 1f) * dm
                            rimB = 1f + (ccB - 1f) * dm
                        }
                    }

                    // тёплый блик-каустика у нижней кромки
                    causticI = smoothstep(0.72f, 0.98f, depth) * down * CAUSTIC
                }

                // верхнее отражение: слегка затемняет и холодит верхнюю часть линзы
                val nxL = lx / halfW
                val topVal = smoothstep(0.75f, -0.05f, lyN) * (1f - 0.12f * nxL)
                val tBase = topVal * 0.6f * TOP_REFLECTION + 0.02f
                val tfRG = clamp01(1f - tBase).pow(GLOSS_POW)
                val tfB = clamp01(1f - 0.72f * tBase).pow(GLOSS_POW)

                // заливка пластины цветом темы (как прежний градиент), затемнённая фаской
                var pr = aR * alpha0 * shade * tfRG
                var pg = aG * alpha0 * shade * tfRG
                var pb = aB * alpha0 * shade * tfB
                var pa = alpha0

                // светящаяся кромка и каустика — аддитивно, как свет поверх стекла
                if (rimI > 0f) {
                    pr += rimR * rimI
                    pg += rimG * rimI
                    pb += rimB * rimI
                    pa += rimI * (1f - pa)
                }
                if (causticI > 0f) {
                    pr += 1.0f * causticI
                    pg += 0.92f * causticI
                    pb += 0.86f * causticI
                    pa += causticI * (1f - pa)
                }

                // сглаживание края линзы
                pr *= cov
                pg *= cov
                pb *= cov
                pa *= cov

                val ai = Math.round(clamp01(pa) * 255f)
                if (ai <= 0) {
                    pixels[idx++] = 0
                    continue
                }
                val inv = 1f / pa
                val ri = (clamp01(pr * inv) * 255f + 0.5f).toInt().coerceIn(0, 255)
                val gi = (clamp01(pg * inv) * 255f + 0.5f).toInt().coerceIn(0, 255)
                val bi = (clamp01(pb * inv) * 255f + 0.5f).toInt().coerceIn(0, 255)
                pixels[idx++] = (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
            }
        }
        val bm = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        bm.setPixels(pixels, 0, bw, 0, 0, bw, bh)
        return bm
    }

    override fun onDraw(c: Canvas) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val pw = w - 2f * outset
        val ph = h - 2f * outset
        if (pw <= 0f || ph <= 0f) return
        val accent = Theme.accent
        val rr = lensRadius(pw, ph)
        val bm = lensBitmap(w, h, rr, accent)

        // мягкое свечение вокруг пластины в цвет темы
        box.set(outset, outset, w - outset, h - outset)
        glowPaint.strokeWidth = outset / GLOW_RINGS + 0.5f
        val gc = glowColor(accent)
        for (i in 0 until GLOW_RINGS) {
            val o = outset / GLOW_RINGS * (i + 0.5f)
            val a = Math.round(GLOW_ALPHA * (1f - i / GLOW_RINGS.toFloat()))
            glowPaint.color = (a shl 24) or (gc and 0xFFFFFF)
            ring.set(box)
            ring.inset(-o, -o)
            c.drawRoundRect(ring, rr + o, rr + o, glowPaint)
        }
        dst.set(0f, 0f, w.toFloat(), h.toFloat())
        c.drawBitmap(bm, null, dst, bitmapPaint)
    }
}
