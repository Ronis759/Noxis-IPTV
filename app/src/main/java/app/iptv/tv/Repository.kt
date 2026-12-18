package app.iptv.tv

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import java.io.File
import java.io.IOException

/** Получатель результатов загрузки программы передач; методы вызываются из фонового потока. */
interface EpgListener {
    /** Адрес программы нигде не задан. */
    fun onNoUrl()
    /** [eids] — идентификаторы XMLTV по порядку каналов, [matched] — у скольких каналов нашлась программа. */
    fun onEpg(eids: List<String>, map: Map<String, List<Prog>>, matched: Int)
    fun onError(e: Throwable)
}

/**
 * Один источник программы: [url] — адрес XMLTV, [chans] — каналы этого плейлиста,
 * [tz] — часовой пояс именно этого адреса (в минутах от UTC).
 * Каждый плейлист грузит свою программу: адрес из формы плейлиста, общий адрес — запасной.
 */
class EpgSource(val url: String, val chans: List<Channel>, val tz: Int = 0)

/**
 * Слой данных: файлы серверов, плейлист с кэшем, программа передач с кэшем.
 * Ничего не знает об экранах — результат отдаётся возвращаемым значением или через [EpgListener].
 */
class Repository(private val ctx: Context, private val prefs: SharedPreferences) {
    class Loaded(val list: Playlist, val fromCache: Boolean)

    /**
     * Сохраняет выбранный пользователем плейлист (есть #EXTINF) как локальный файл.
     * Читать и писать нужно из фонового потока. true — это был плейлист.
     * [key] — «local» или «local:метка». В имени файла метка без префикса «local:»:
     * раньше файл писался как «local_local:метка.m3u», а читался «local_метка.m3u» — выбранный файл «не добавлялся».
     */
    fun importText(t: String, key: String = "local"): Boolean {
        val isPlaylist = t.contains("#EXTINF")
        if (isPlaylist) {
            val id = key.removePrefix("local:")
            if (id.isEmpty()) File(ctx.filesDir, "local.m3u").writeText(t)
            else File(ctx.filesDir, "local_$id.m3u").writeText(t)
        }
        return isPlaylist
    }

    /**
     * Сохранённая копия плейлиста [pl] без обращения к сети: экран заполняется сразу при запуске.
     * null — копии ещё нет или файл пуст/битый. Вызывать из фонового потока.
     */
    fun loadCachedPlaylist(pl: String): Loaded? = try {
        val f = playlistFile(ctx.filesDir, pl)
        if (f.exists()) Iptv.parseM3u(f.readText()).takeIf { it.ch.isNotEmpty() }?.let { Loaded(it, true) } else null
    } catch (e: Exception) { null }

    /** Загружает плейлист [pl] (адрес или «local»); при недоступном сервере берёт сохранённую копию. Вызывать из фонового потока. */
    fun loadPlaylist(pl: String): Loaded {
        File(ctx.filesDir, "pl.m3u").delete()   // старый общий кэш: он не различал серверы
        val f = playlistFile(ctx.filesDir, pl)
        var cached = false
        val txt = if (pl.startsWith("local")) f.readText()
        else try { Iptv.text(Iptv.http(pl)).also { f.writeText(it) } }
        catch (e: Exception) { if (f.exists()) { cached = true; f.readText() } else throw e }
        val list = Iptv.parseM3u(txt)
        if (list.ch.isEmpty()) throw IOException(L.t("в плейлисте нет каналов"))
        return Loaded(list, cached)
    }

    private val epgLock = Any()

    /**
     * Программа передач. Правила:
     *  1. Кэш разобранной программы показывается сразу и не зависит ни от списка каналов, ни от наличия скачанного файла.
     *  2. Свежий файл скачивается и разбирается в фоне, только если старому больше [EPG_MAX_AGE_MS] (или кэш не совпал с каналами).
     *  3. Любая ошибка сети/разбора оставляет на экране прежнюю программу.
     * [haveData] — программа уже показана (тихое обновление по таймеру): кэш повторно не читаем.
     * [plEpg] — адрес из заголовка плейлиста, [defaultEpg] — запасной. Вызывать из фонового потока.
     */
    /** Старый вызов: один общий адрес на все каналы. Оставлен для совместимости. */
    fun loadEpg(chs: List<Channel>, plEpg: String, defaultEpg: String, force: Boolean, tz: Int, l: EpgListener, haveData: Boolean = false, profile: EpgProfile = EpgProfile.NORMAL) {
        val global = (prefs.getString("epg", "") ?: "").ifEmpty { plEpg }.ifEmpty { defaultEpg }
        val sources = splitEpgUrls(global).map { EpgSource(it, chs) }
        loadEpg(sources, force, tz, l, haveData, profile)
    }

    /**
     * Новая загрузка: у каждого плейлиста свой адрес программы. Результаты всех источников
     * сливаются в одну карту, каждому каналу ставится eid из его собственного XMLTV.
     */
    fun loadEpg(sources: List<EpgSource>, force: Boolean, @Suppress("UNUSED_PARAMETER") tz: Int, l: EpgListener, haveData: Boolean = false, profile: EpgProfile = EpgProfile.NORMAL) {
        synchronized(epgLock) {   // два обновления одновременно не должны писать в одни и те же файлы
            try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) } catch (e: Exception) {}
            val all = ArrayList<EpgSource>()
            for (s in sources) {
                if (s.chans.isEmpty()) continue
                for (u in splitEpgUrls(s.url)) all.add(EpgSource(u, s.chans, s.tz))
            }
            if (all.isEmpty()) { if (!haveData) l.onNoUrl(); return }

            val resultMap = HashMap<String, List<Prog>>()
            val resultEids = HashMap<Channel, String>()
            var anyPublished = false
            var lastError: Throwable? = null

            for (src in all) {
                val eu = src.url
                // Файл и кэш — по хэшу адреса: у разных плейлистов разные XMLTV и не должны перезаписывать друг друга.
                val tag = Integer.toHexString(eu.hashCode())
                val ef = File(ctx.filesDir, "epg_$tag.bin")
                // префикс `v6` — формат per-playlist; старый `epg.cache`/`epg.bin` больше не используется
                val cf = File(ctx.filesDir, "epg_$tag.cache")
                // Пояс входит в ключ: смена пояса у одного адреса пересоберёт только его кэш.
                val key = "v6|" + eu + "|" + src.tz + "|" + profile.name
                val ckeys = src.chans.map { it.id + "\u0002" + it.name }
                var downloaded = false

                fun publish(eids: List<String>, map: Map<String, List<Prog>>): Int {
                    var m = 0
                    src.chans.forEachIndexed { i, c ->
                        val id = eids.getOrElse(i) { "" }
                        resultEids[c] = id
                        c.eid = id
                        if (id.isNotEmpty() && map.containsKey(id)) m++
                    }
                    resultMap.putAll(map)
                    val matched = resultEids.values.count { id -> id.isNotEmpty() && resultMap.containsKey(id) }
                    // Снимок карты: после возврата из onEpg фоновый поток продолжит менять resultMap,
                    // а UI-поток сохраняет переданную ссылку и читает её при отрисовке.
                    val snapshot = HashMap(resultMap)
                    l.onEpg(all.flatMap { s -> s.chans }.map { resultEids[it] ?: "" }, snapshot, matched)
                    return m
                }
                fun parseAndPublish(): Int {
                    val e = Iptv.parseEpg(ef, src.tz, src.chans, profile)
                    val eids = src.chans.map { Iptv.matchEid(e, it) }
                    val m = publish(eids, e.map)
                    try { EpgCache.save(cf, key, ef.lastModified(), ckeys, eids, e.map) } catch (x: Exception) { cf.delete() }
                    return m
                }
                try {
                    var shown = false
                    var inSync = false
                    if (!force && cf.exists()) {
                        try {
                            val c = EpgCache.load(cf, key)
                            if (c != null) {
                                val byKey = HashMap<String, String>()
                                c.chKeys.forEachIndexed { i, k -> byKey[k] = c.eids[i] }
                                publish(ckeys.map { byKey[it] ?: "" }, c.map)
                                shown = true
                                anyPublished = true
                                inSync = ef.exists() && c.src == ef.lastModified() && ckeys.all { byKey.containsKey(it) }
                            }
                        } catch (x: Exception) { cf.delete() }
                    }
                    val canParse = ef.exists()
                    val fresh = !force && canParse && System.currentTimeMillis() - ef.lastModified() < EPG_MAX_AGE_MS
                    if (shown && inSync && fresh) continue
                    if (!fresh) {
                        try {
                            Iptv.download(eu, ef)
                            downloaded = true
                        } catch (dl: Exception) {
                            if (shown) continue   // не скачалось — остаёмся на кэше этого источника
                            if (!canParse) throw dl
                        }
                    }
                    if (shown && inSync && !downloaded) continue
                    var m = try { parseAndPublish() } catch (ex: Exception) {
                        if (downloaded) { ef.delete(); throw ex }   // битый файл: в следующий раз скачаем заново
                        -1
                    }
                    if (m > 0) anyPublished = true
                    if (m <= 0 && !downloaded) { try { Iptv.download(eu, ef); downloaded = true; m = parseAndPublish(); if (m > 0) anyPublished = true } catch (ex: Exception) { if (m < 0) throw ex } }
                } catch (ex: Exception) {
                    // Один недоступный источник не должен ронять программу остальных.
                    // Ошибку покажем один раз после цикла, если программу так и не удалось получить.
                    lastError = ex
                }
            }
            // «адрес не указан» — только если адресов действительно нет. Если адрес был,
            // но программа не загрузилась/не совпала — это уже ошибка загрузки, а не отсутствие адреса.
            if (!anyPublished && !haveData) l.onError(lastError ?: IOException(L.t("не удалось загрузить программу передач")))
        }
    }

    /** Несколько адресов в одном поле перечисляются через запятую (или пробел после запятой). */
    fun splitEpgUrls(raw: String): List<String> = raw.split(',')
        .map { it.trim() }
        .filter { it.startsWith("http://", true) || it.startsWith("https://", true) }
        .distinct()

    companion object {
        /** Файл программы старше этого возраста скачивается заново. */
        const val EPG_MAX_AGE_MS = 6 * 3600000L

        /**
         * Где хранится плейлист [pl]: локальный файл лежит под своим именем, остальные — в кэше по хэшу адреса.
         * Метка локального плейлиста («local:метка») в имени файла идёт без префикса «local:».
         */
        fun playlistFile(dir: File, pl: String): File = when {
            pl == "local" -> File(dir, "local.m3u")
            pl.startsWith("local:") -> File(dir, "local_" + pl.removePrefix("local:") + ".m3u")
            else -> File(dir, "pl_" + Integer.toHexString(pl.hashCode()) + ".m3u")
        }

        /** Удалить сохранённую копию плейлиста, чтобы он больше не подхватывался из кэша. */
        fun deletePlaylistCache(dir: File, pl: String) {
            try { playlistFile(dir, pl).delete() } catch (e: Exception) { }
        }
    }
}
