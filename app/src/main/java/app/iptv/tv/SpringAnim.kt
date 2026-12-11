package app.iptv.tv

import android.view.View
import android.view.animation.Interpolator

/**
 * Пружинное появление панелей (список каналов, архив, настройки, серверы).
 *
 * Панель выезжает от своего края и с лёгким перелётом встаёт на место — та же математика
 * затухающей пружины, что у пластины «жидкого стекла» ([LiquidGlass]), но для одного вида.
 * Анимация включается вместе с «Анимациями tvOS» в Настройках → Оформление.
 */
object SpringAnim {

    /** Направление выезда: панель слева, справа или по центру (тогда — снизу). */
    const val LEFT = -1
    const val RIGHT = 1
    const val CENTER = 0

    private const val DURATION = 460L
    private const val STIFFNESS = 480.0
    private const val DAMPING = 0.62
    /** Насколько панель стартует в стороне от своего места, dp. */
    private const val SHIFT_DP = 56f
    /** Центральные панели выезжают снизу на столько dp. */
    private const val RISE_DP = 24f

    /** Точное решение затухающей пружины: 0 → 1 с небольшим перелётом (~6 %). */
    private val spring = Interpolator { t ->
        if (t >= 1f) 1f
        else {
            val w0 = Math.sqrt(STIFFNESS)
            val g = DAMPING * w0
            val wd = w0 * Math.sqrt(1 - DAMPING * DAMPING)
            val s = t * (DURATION / 1000.0)
            (1.0 - Math.exp(-g * s) * (Math.cos(wd * s) + g / wd * Math.sin(wd * s))).toFloat()
        }
    }

    /** Пружинный интерполятор — для анимаций, где панель не выезжает, а меняет размер (разворот плашки канала). */
    val interpolator: Interpolator get() = spring

    /**
     * Показывает панель пружиной. [side] — [LEFT], [RIGHT] или [CENTER].
     * Если анимации tvOS выключены — панель просто появляется, как раньше.
     */
    fun appear(v: View, side: Int) {
        if (!LiquidGlass.enabled) { reset(v); return }
        val density = v.resources.displayMetrics.density
        v.animate().cancel()
        v.alpha = 0f
        val a = v.animate().alpha(1f).setDuration(DURATION).setInterpolator(spring)
        if (side == CENTER) {
            v.translationX = 0f
            v.translationY = RISE_DP * density
            a.translationY(0f)
        } else {
            v.translationY = 0f
            v.translationX = side * SHIFT_DP * density
            a.translationX(0f)
        }
        a.start()
    }

    /** Возвращает панель в обычное состояние после выключения анимаций (иначе остаются alpha/сдвиг). */
    fun reset(v: View) {
        v.animate().cancel()
        v.alpha = 1f
        v.translationX = 0f
        v.translationY = 0f
        v.scaleX = 1f
        v.scaleY = 1f
    }
}
