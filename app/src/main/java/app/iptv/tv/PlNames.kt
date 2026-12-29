package app.iptv.tv

/**
 * Логика имён плейлистов. Имя живёт в двух местах: карточка в `saved_playlists`
 * («Плейлисты» — главное место) и переопределение в `plnames` («своё имя»).
 * Правило выбора и запись сюда — без Android, чтобы проверялось юнит-тестами.
 */
object PlNames {
    /** Убирает переводы строк и табуляцию, чтобы не сломать формат хранения. */
    fun clean(name: String): String = name.trim().replace("\t", " ").replace("\n", " ")

    /** Главное имя — из «Плейлистов» (`saved_playlists`); если пусто — своё из `plnames`. */
    fun pick(savedName: String?, customName: String?): String? =
        savedName?.trim()?.takeIf { it.isNotEmpty() } ?: customName?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * Текст `saved_playlists` (строки «имя\tключ\tepg») с новым именем плейлиста [key].
     * Существующая строка обновляется (epg сохраняется), новая добавляется при непустом имени;
     * пустое имя очищает название, но строку оставляет.
     */
    fun savedWithName(savedText: String, key: String, name: String): String {
        val n = clean(name)
        var found = false
        val out = savedText.split("\n").filter { it.isNotEmpty() }.map { line ->
            val p = line.split("\t")
            if (p.getOrNull(1) == key) {
                found = true
                listOf(n, key, p.getOrElse(2) { "" }).joinToString("\t")
            } else line
        }.toMutableList()
        if (!found && n.isNotEmpty()) out.add(listOf(n, key, "").joinToString("\t"))
        return out.joinToString("\n")
    }

    /**
     * Текст `plnames` (строки «ключ\tимя») с именем [name] для ключа [key].
     * [removeKey] — старый ключ (при смене ссылки), его запись тоже убирается.
     * Пустое имя удаляет переопределение.
     */
    fun namesWithCustom(text: String, key: String, name: String, removeKey: String = ""): String {
        val n = clean(name)
        val out = text.split("\n").filter { line ->
            line.isNotEmpty() && line.substringBefore("\t") != key &&
                (removeKey.isEmpty() || line.substringBefore("\t") != removeKey)
        }.toMutableList()
        if (n.isNotEmpty()) out.add(key + "\t" + n)
        return out.joinToString("\n")
    }
}
