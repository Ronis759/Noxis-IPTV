package app.iptv.tv

/**
 * Напоминания о передачах. Хранятся одной строкой в настройках: по напоминанию на строку,
 * поля разделены табуляцией и экранированы. Без зависимостей от Android — проверяется юнит-тестами.
 *
 * Напоминание привязано к устойчивому ключу канала ([Channel.okey]) и времени начала передачи,
 * поэтому переживает перезапуск, пересортировку каналов и обновление плейлиста.
 */
object Reminders {
    /**
     * [okey] — устойчивый ключ канала, [s]/[e] — начало и конец передачи в секундах.
     * [auto] — true: в начале передачи сразу переключиться на канал, без окна напоминания.
     */
    data class Item(
        val okey: String,
        val s: Long,
        val e: Long,
        val name: String,
        val title: String,
        val auto: Boolean = false
    )

    fun contains(list: List<Item>, okey: String, s: Long): Boolean =
        list.any { it.okey == okey && it.s == s }

    fun remove(list: List<Item>, okey: String, s: Long): List<Item> =
        list.filterNot { it.okey == okey && it.s == s }

    /** Ставит напоминание или снимает уже поставленное. Порядок — по времени начала. */
    fun toggle(list: List<Item>, item: Item): List<Item> =
        if (contains(list, item.okey, item.s)) remove(list, item.okey, item.s)
        else (list + item).sortedWith(compareBy({ it.s }, { it.okey }))

    /** Напоминания, которые ещё не потеряли смысл: передача не закончилась. */
    fun alive(list: List<Item>, now: Long): List<Item> = list.filter { it.e > now }

    /** Наступившие напоминания: передача уже началась, но ещё идёт. */
    fun due(list: List<Item>, now: Long): List<Item> =
        list.filter { it.s <= now && it.e > now }.sortedBy { it.s }

    fun encode(list: List<Item>): String = list.joinToString("\n") { r ->
        listOf(r.okey, r.s.toString(), r.e.toString(), r.name, r.title, if (r.auto) "1" else "0")
            .joinToString("\t") { esc(it) }
    }

    fun decode(text: String): List<Item> {
        if (text.isEmpty()) return emptyList()
        return text.split("\n").mapNotNull { line ->
            val f = line.split("\t")
            if (f.size < 5) return@mapNotNull null
            val s = f[1].toLongOrNull() ?: return@mapNotNull null
            val e = f[2].toLongOrNull() ?: return@mapNotNull null
            val okey = unesc(f[0])
            if (okey.isEmpty() || e <= s) return@mapNotNull null
            Item(okey, s, e, unesc(f[3]), unesc(f[4]), f.getOrNull(5) == "1")
        }.distinctBy { it.okey to it.s }
    }

    private fun esc(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) when (c) {
            '\\' -> sb.append("\\\\")
            '\t' -> sb.append("\\t")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            else -> sb.append(c)
        }
        return sb.toString()
    }

    private fun unesc(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    't' -> sb.append('\t')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    '\\' -> sb.append('\\')
                    else -> sb.append(c).append(s[i + 1])
                }
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }
}
