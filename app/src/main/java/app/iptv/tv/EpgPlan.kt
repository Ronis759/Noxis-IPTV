package app.iptv.tv

/**
 * Выбор адреса телепрограммы для каждого плейлиста. Без зависимостей от Android — проверяется юнит-тестами.
 *
 * Правила:
 *  1) у плейлиста есть встроенная программа (url-tvg / x-tvg-url / tvg-url в заголовке M3U) — используется она;
 *  2) встроенной нет — ручной адрес этого плейлиста из настроек, если он задан и не совпадает с общим/умолчанием;
 *  3) иначе — общий адрес из настроек, а если он пуст — встроенный по умолчанию https://epgx.net/epg.xml.gz.
 * Адрес соседнего плейлиста никогда не подставляется.
 */
object EpgPlan {
    /** Встроенный адрес из заголовка M3U или пустая строка. */
    fun builtIn(m3u: String?): String = m3u.orEmpty().trim()

    /** Общий (запасной) адрес: из настроек, иначе встроенный по умолчанию. */
    fun general(global: String?): String = global.orEmpty().trim().ifEmpty { DEFAULT_EPG }

    /** Итоговый адрес программы для одного плейлиста. */
    fun resolve(builtIn: String?, manual: String?, global: String?): String {
        val b = builtIn(builtIn)
        if (b.isNotEmpty()) return b
        val g = general(global)
        val m = manual.orEmpty().trim()
        // Старый «мусор» синхронизации (в слот плейлиста записывали общий адрес) не считаем ручным выбором.
        if (m.isNotEmpty() && m != g && m != DEFAULT_EPG) return m
        return g
    }

    /** Адреса для набора плейлистов: у каждого свой встроенный, у остальных — общий. */
    fun bySource(keys: Collection<String>, builtIn: Map<String, String>, manual: Map<String, String>, global: String?): Map<String, String> =
        keys.associateWith { k -> resolve(builtIn[k], manual[k], global) }
}
