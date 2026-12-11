package app.iptv.tv

/**
 * Чистая логика экрана «мультивью»: какие каналы взять, какую раскладку показать,
 * какое окно активно и откуда идёт звук. Без зависимостей от Android — чтобы покрыть юнит-тестами.
 *
 * Окна нумеруются 0..3 слева направо, сверху вниз. В режиме 2 окна заняты 0 и 1.
 */
object MultiViewLogic {
    /** Сколько каналов можно передать через Intent (чтобы не превысить лимит Binder). */
    const val MAX_CHANNELS = 120

    /** Стартовые каналы: текущий, затем следующие за ним в упорядоченном списке. */
    fun initialChannels(all: List<String>, current: String?, need: Int): List<String> {
        val out = LinkedHashSet<String>()
        if (!current.isNullOrEmpty()) out.add(current)
        for (name in all) {
            if (out.size >= need) break
            if (name != current) out.add(name)
        }
        return out.toList()
    }

    /** Каналы для [count] окон: дополняем из списка, если не хватило. */
    fun fillWindows(windows: List<String?>, count: Int, all: List<String>): List<String?> {
        val out = windows.take(count).toMutableList()
        while (out.size < count) out.add(null)
        val used = out.filterNotNull().toMutableSet()
        var i = 0
        for (w in 0 until count) {
            if (out[w] != null) continue
            while (i < all.size && all[i] in used) i++
            if (i >= all.size) break
            out[w] = all[i]; used.add(all[i]); i++
        }
        return out
    }

    /** Соседнее окно по стрелке; null — перехода нет (край сетки). */
    fun neighbour(active: Int, key: Int, count: Int): Int? {
        if (active !in 0 until count) return null
        val cols = if (count == 4) 2 else 2
        val rows = if (count == 4) 2 else 1
        val r = active / cols
        val c = active % cols
        val nr = when (key) {
            KEY_UP -> r - 1
            KEY_DOWN -> r + 1
            else -> r
        }
        val nc = when (key) {
            KEY_LEFT -> c - 1
            KEY_RIGHT -> c + 1
            else -> c
        }
        if (nr !in 0 until rows || nc !in 0 until cols) return null
        return nr * cols + nc
    }

    /** У активного громкость 1, у остальных 0. */
    fun volumes(active: Int, count: Int): List<Float> =
        (0 until count).map { if (it == active) 1f else 0f }

    const val KEY_LEFT = 21
    const val KEY_RIGHT = 22
    const val KEY_UP = 19
    const val KEY_DOWN = 20
}
