package app.iptv.tv

/**
 * Чистая логика сетки телепрограммы: окно времени, раскладка передач, перемещение.
 * Без Android — чтобы проверять юнит-тестами.
 *
 * Время — секунды (как в [Prog] и [MainActivity.now]). Окно [start, start + span]
 * прокручивается стрелками ←/→. Одна передача = прямоугольник от max(p.s,start)
 * до min(p.e,start+span); частично видимые обрезаются.
 */
object EpgAllLogic {
    /** Ширина окна по умолчанию: 2,5 часа. */
    const val DEFAULT_SPAN = 9000L
    /** Шаг прокрутки стрелкой: 30 минут. */
    const val STEP = 1800L

    data class Block(val prog: Prog, val from: Long, val to: Long) {
        val visible: Boolean get() = to > from
    }

    /** Передачи канала в окне [start, start+span], обрезанные по краям; без программы — пусто. */
    fun blocks(list: List<Prog>, start: Long, span: Long): List<Block> =
        list.filter { it.e > it.s && it.e > start && it.s < start + span }
            .sortedBy { it.s }
            .map { Block(it, maxOf(it.s, start), minOf(it.e, start + span)) }
            .filter { it.visible }

    /** Ближайшая передача, в которой находится [t] (или первая после неё). */
    fun currentIndex(list: List<Prog>, t: Long): Int {
        val i = list.indexOfFirst { it.s <= t && t < it.e }
        if (i >= 0) return i
        return list.indexOfFirst { it.s > t }.takeIf { it >= 0 } ?: list.lastIndex.coerceAtLeast(0)
    }

    /** Новое начало окна при прокрутке; не уходит раньше [minStart]. */
    fun scroll(start: Long, dir: Int, span: Long, minStart: Long): Long =
        maxOf(minStart, start + dir * STEP)

    /**
     * Центрирует окно вокруг выбранной передачи, но не раньше [minStart].
     * Возвращает новое начало окна.
     */
    fun centerOn(p: Prog, span: Long, minStart: Long): Long =
        maxOf(minStart, (p.s + p.e - span) / 2)

    /** Подпись времени «чч:мм» по секундам (для юнит-тестов без Android-форматирования). */
    fun hhmm(sec: Long): String {
        val s = ((sec % 86400) + 86400) % 86400
        return "${(s / 3600).toString().padStart(2, '0')}:${((s % 3600) / 60).toString().padStart(2, '0')}"
    }
}
