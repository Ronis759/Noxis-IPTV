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

    /** Сколько строк описания можно показать: не больше, чем есть, и не меньше нуля. */
    fun descMaxScroll(total: Int, visible: Int): Int = maxOf(0, total - maxOf(1, visible))

    /** Ограничивает позицию прокрутки описания [0 .. descMaxScroll]. */
    fun clampScroll(value: Int, total: Int, visible: Int): Int =
        value.coerceIn(0, descMaxScroll(total, visible))

    /** Подпись времени «чч:мм» по секундам (для юнит-тестов без Android-форматирования). */
    fun hhmm(sec: Long): String {
        val s = ((sec % 86400) + 86400) % 86400
        return "${(s / 3600).toString().padStart(2, '0')}:${((s % 3600) / 60).toString().padStart(2, '0')}"
    }

    /** То же время, но со смещением часового пояса в секундах (как локальные часы приложения). */
    fun hhmm(sec: Long, offsetSec: Long): String = hhmm(sec + offsetSec)

    /** Индекс передачи в списке по паре (s,e); -1 если её уже нет в программе. */
    fun indexOf(list: List<Prog>, p: Prog?): Int =
        if (p == null) -1 else list.indexOfFirst { it.s == p.s && it.e == p.e }

    /**
     * Соседняя передача: [dir] = -1 — предыдущая, +1 — следующая.
     * Если выбранной нет — возвращаем текущую для [t]. По краям списка остаёмся на крайней передаче.
     */
    fun neighbor(list: List<Prog>, current: Prog?, dir: Int, t: Long): Prog? {
        if (list.isEmpty()) return null
        val i = indexOf(list, current)
        if (i < 0) return list.getOrNull(currentIndex(list, t))
        return list.getOrNull((i + dir).coerceIn(0, list.lastIndex))
    }

    /**
     * Сдвигает окно так, чтобы передача была видна целиком (насколько позволяет [span]),
     * но не раньше [minStart]. Возвращает новое начало окна.
     */
    fun reveal(p: Prog, start: Long, span: Long, minStart: Long): Long {
        val end = start + span
        val newStart = when {
            p.e > end -> p.e - span
            p.s < start -> p.s
            else -> start
        }
        return maxOf(minStart, newStart)
    }

    /**
     * Окно, в котором момент [t] стоит ровно по центру. Не уходит раньше [minStart],
     * поэтому в начале отсчёта (когда до «сейчас» меньше половины окна) полоса всё равно видна.
     */
    fun centerOnTime(t: Long, span: Long, minStart: Long): Long =
        maxOf(minStart, t - span / 2)

    /** Длительность передачи в минутах (округлено вверх). */
    fun minutes(p: Prog): Int = ((p.e - p.s + 59) / 60).toInt().coerceAtLeast(0)
}
