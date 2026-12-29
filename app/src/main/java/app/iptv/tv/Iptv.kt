package app.iptv.tv

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Calendar
import java.util.TimeZone
import java.util.zip.GZIPInputStream

class Channel(
    val idx: Int, val id: String, val name: String, val tname: String, val logo: String, val group: String,
    val url: String, val days: Int, val ctype: String, val csrc: String
) {
    /** Идентификатор передачи в XMLTV: пишется в фоне, читается потоком интерфейса. */
    @Volatile var eid: String = ""
    /** Уникальный ключ для «своего порядка»: у дублей названия (один канал в разных группах) добавляется #2, #3… */
    var okey: String = name
    /** Источник канала: адрес плейлиста или «local:метка». Пусто — источник неизвестен (старый кэш). */
    var src: String = ""
    /** Подпись источника для списка групп: имя сервера, имя файла или адрес. */
    var srcName: String = ""
}

class Prog(val s: Long, val e: Long, val title: String, val description: String = "")
/** Общая ссылка на телепрограмму, когда у плейлиста нет своего url-tvg. */
const val DEFAULT_EPG = "https://epgx.net/epg.xml.gz"
class Playlist(val ch: List<Channel>, val epgUrl: String)
class HttpCodeException(val code: Int) : IOException("HTTP $code")
/** Ответ больше допустимого размера (защита от огромных плейлистов, логотипов и «gzip-бомб»). */
class TooBigException(limit: Long) : IOException(L.f("Ответ слишком большой (лимит {0} МБ)", limit / 1048576))
class Epg(val map: Map<String, List<Prog>>, val names: Map<String, String>, val ids: Map<String, String>)
class Server(val name: String, val pl: String, val epg: String)
/** Подключённый источник: [key] — адрес плейлиста или «local:метка», [name] — подпись для интерфейса. */
class Source(val key: String, val name: String)

object Iptv {
    const val DEFAULT_UA = "Mozilla/5.0 (Linux; Android TV) IPTV"
    /** Предельные размеры ответов, байт. Плейлист — после распаковки gzip. */
    const val MAX_PLAYLIST = 64L * 1024 * 1024
    const val MAX_LOGO = 4L * 1024 * 1024
    const val MAX_JSON = 2L * 1024 * 1024
    /**
     * Предельная длина названия и описания передачи. Некоторые серверы кладут в <desc> целые страницы:
     * без ограничения память на ТВ-боксе заканчивается, и телевизор может зависнуть.
     * Для окна подробностей с прокруткой этого достаточно с большим запасом.
     */
    const val MAX_TITLE = 300
    const val MAX_DESC = 1000
    @Volatile var customUa: String = ""
    /** User-Agent, с которым сервер реально ответил (если пришлось подбирать). Передаётся и в плеер. */
    @Volatile var goodUa: String? = null
    /** Вызывается из фонового потока, когда подобран новый рабочий User-Agent. */
    @Volatile var onUa: ((String) -> Unit)? = null
    private val UAS = listOf(
        "Mozilla/5.0", "VLC/3.0.20 LibVLC/3.0.20", "okhttp/4.12.0",
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    )

    /** true — редирект переводит защищённое соединение (https) на открытое (http). */
    fun isDowngrade(from: String, to: String): Boolean =
        from.startsWith("https://", true) && to.startsWith("http://", true)

    /** Открывает соединение с ручной обработкой редиректов; возвращает его только при коде 200. */
    private fun connect(url: String, ua: String): HttpURLConnection {
        var u = url
        for (i in 0 until 6) {
            val c = URL(u).openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 40000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", ua)
            c.setRequestProperty("Accept", "*/*")
            val code = try { c.responseCode } catch (e: IOException) { c.disconnect(); throw e }
            if (code in 300..399) {
                val l = c.getHeaderField("Location")
                c.disconnect()
                if (l == null) break
                val next = URL(URL(u), l).toString()
                // https -> http: логин и ключи из ссылки ушли бы в открытом виде
                if (isDowngrade(u, next)) throw IOException(L.f("Редирект с https на http заблокирован: {0}", redactUrl(u)))
                u = next
                continue
            }
            if (code != 200) { c.disconnect(); throw HttpCodeException(code) }
            return c
        }
        throw IOException(L.f("Не удалось загрузить: {0}", redactUrl(url)))
    }

    /** Перебирает User-Agent при 401/403/406/429/451 и отдаёт открытое соединение в [block]. */
    private fun <T> withUa(url: String, remember: Boolean, rotate: Boolean = true, fixedUa: String? = null, block: (HttpURLConnection) -> T): T {
        // fixedUa — служебные запросы (GitHub): свой User-Agent, без подбора и без влияния на общий goodUa
        val list = if (fixedUa != null) listOf(fixedUa)
        else if (customUa.isNotEmpty()) listOf(customUa)
        else if (!rotate) listOf(goodUa ?: UAS[0])
        else listOfNotNull(goodUa) + UAS.filter { it != goodUa }
        var last: IOException? = null
        for ((idx, ua) in list.withIndex()) {
            var c: HttpURLConnection? = null
            try {
                c = connect(url, ua)
                val r = block(c)
                // Запоминаем UA только если пришлось подбирать (не первый в списке)
                if (remember && fixedUa == null && customUa.isEmpty() && idx > 0) { goodUa = ua; onUa?.invoke(ua) }
                return r
            } catch (e: HttpCodeException) {
                last = e
                if (e.code !in intArrayOf(401, 403, 406, 429, 451)) throw e
            } finally {
                c?.disconnect()
            }
        }
        throw last ?: IOException("HTTP 403")
    }

    /** [remember] = false для побочных запросов (логотипы): они не меняют общий User-Agent и не перебирают их при 403. */
    fun http(url: String, remember: Boolean = true, max: Long = MAX_PLAYLIST, ua: String? = null): ByteArray =
        withUa(url, remember && ua == null, remember && ua == null, ua) { c ->
            if (c.contentLength >= 0 && c.contentLength.toLong() > max) throw TooBigException(max)
            c.inputStream.use { readLimited(it, max) }
        }

    /** Читает поток целиком, но не больше [max] байт: иначе TooBigException. */
    fun readLimited(i: InputStream, max: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(65536)
        var total = 0L
        while (true) {
            val n = i.read(buf)
            if (n < 0) break
            total += n
            if (total > max) throw TooBigException(max)
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** Копирует поток, но не больше [max] байт: иначе TooBigException. Возвращает число записанных байт. */
    fun copyLimited(i: InputStream, o: java.io.OutputStream, max: Long): Long {
        val buf = ByteArray(65536)
        var total = 0L
        while (true) {
            val n = i.read(buf)
            if (n < 0) break
            total += n
            if (total > max) throw TooBigException(max)
            o.write(buf, 0, n)
        }
        return total
    }

    /**
     * Потоковая загрузка в файл (без хранения всего ответа в памяти). Старый файл заменяется только при успехе.
     * Обрыв соединения посередине не должен выглядеть успехом: если сервер указал размер, а получено меньше — IOException.
     * (Иначе обрезанный файл программы передач заменял рабочий.)
     */
    fun download(url: String, dest: File, ua: String? = null, max: Long = Long.MAX_VALUE) {
        val tmp = File(dest.parentFile, dest.name + ".tmp")
        try {
            withUa(url, ua == null, ua == null, ua) { c ->
                val len = c.contentLength.toLong()
                if (len > max) throw TooBigException(max)
                val got = c.inputStream.use { i -> tmp.outputStream().use { o -> copyLimited(i, o, max) } }
                if (len > 0 && got < len) throw IOException(L.f("файл загружен не полностью ({0} из {1} байт)", got, len))
            }
            if (!tmp.renameTo(dest)) {
                dest.delete()
                if (!tmp.renameTo(dest)) throw IOException(L.t("Не удалось сохранить файл"))
            }
        } finally {
            tmp.delete()
        }
    }

    private fun isGz(b: ByteArray) = b.size > 2 && b[0] == 0x1f.toByte() && b[1] == 0x8b.toByte()

    fun text(b: ByteArray): String {
        val raw = if (isGz(b)) GZIPInputStream(ByteArrayInputStream(b)).use { readLimited(it, MAX_PLAYLIST) } else b
        return decode(raw).removePrefix("\uFEFF")
    }

    /** Строго UTF-8; если байты не образуют корректный UTF-8 — считаем, что это windows-1251 (старые русские плейлисты). */
    fun decode(raw: ByteArray): String = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(raw)).toString()
    } catch (e: CharacterCodingException) {
        String(raw, Charset.forName("windows-1251"))
    }

    private val URL_IN_TEXT = Regex("""[A-Za-z][A-Za-z0-9+.\-]*://[^\s"'<>]+""")

    /** «схема://хост»: путь, параметры и логин:пароль отбрасываются, чтобы секреты из ссылки не попадали на экран. */
    fun redactUrl(u: String): String {
        val i = u.indexOf("://")
        if (i < 0) return "…"
        var rest = u.substring(i + 3)
        val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
        if (end >= 0) rest = rest.substring(0, end)
        rest = rest.substringAfterLast('@')
        return u.substring(0, i + 3) + rest
    }

    /** Заменяет все ссылки в произвольном тексте на «схема://хост». */
    fun redactUrls(t: String): String = URL_IN_TEXT.replace(t) { redactUrl(it.value) }

    /**
     * Для окна диагностики: «схема://хост/…/папка/файл» — оставляем только последние два сегмента пути
     * и убираем параметры, чтобы токен из пути/query не попал на экран.
     */
    fun diagUrl(u: String): String {
        val i = u.indexOf("://")
        if (i < 0) return "…"
        val rest = u.substring(i + 3).substringBefore('#').substringBefore('?')
        val slash = rest.indexOf('/')
        if (slash < 0) return u.substring(0, i + 3) + rest.substringAfterLast('@')
        val host = rest.substring(0, slash).substringAfterLast('@')
        val segs = rest.substring(slash + 1).split('/').filter { it.isNotEmpty() }
        return u.substring(0, i + 3) + host + "/…/" + segs.takeLast(2).joinToString("/")
    }

    /** Текст ошибки для показа пользователю: все ссылки в нём заменены на «схема://хост». */
    fun safeMsg(e: Throwable): String = redactUrls(e.message ?: e.javaClass.simpleName)

    private val AT = Regex("([\\w-]+)=\"([^\"]*)\"")
    private fun attrs(s: String): Map<String, String> =
        AT.findAll(s).associate { it.groupValues[1].lowercase() to it.groupValues[2] }

    /** Атрибуты заголовка #EXTM3U: значение может быть в двойных/одинарных кавычках или без них. */
    private val AT_HEAD = Regex("""([\w-]+)=(?:"([^"]*)"|'([^']*)'|([^\s]+))""")
    private fun headAttrs(s: String): Map<String, String> =
        AT_HEAD.findAll(s).associate { m ->
            val v = m.groups[2]?.value ?: m.groups[3]?.value ?: m.groups[4]?.value ?: ""
            m.groupValues[1].lowercase() to v
        }

    fun parseM3u(t: String): Playlist {
        val out = ArrayList<Channel>()
        var head: Map<String, String> = emptyMap()
        var a: Map<String, String>? = null
        var name = ""
        var grp: String? = null
        for (raw in t.lineSequence()) {
            val l = raw.trim()
            if (l.isEmpty()) continue
            when {
                l.startsWith("#EXTM3U") -> head = headAttrs(l)
                l.startsWith("#EXTINF") -> {
                    a = attrs(l)
                    // название — после первой запятой вне кавычек (запятая внутри названия или атрибутов не мешает)
                    name = EXTINF_HEAD.find(l)?.let { l.substring(it.value.length).trim() } ?: ""
                    grp = null
                }
                l.startsWith("#EXTGRP:") -> grp = l.substring(8).trim()
                l.startsWith("#") -> {}
                else -> {
                    val x = a
                    if (x != null) {
                        val days = (x["catchup-days"] ?: x["tvg-rec"] ?: head["catchup-days"])?.toIntOrNull() ?: 0
                        out.add(
                            Channel(
                                out.size, x["tvg-id"] ?: "", name.ifEmpty { x["tvg-name"] ?: "Канал" }, x["tvg-name"] ?: "",
                                x["tvg-logo"] ?: "", x["group-title"] ?: grp ?: "Без группы", l, days,
                                x["catchup"] ?: x["catchup-type"] ?: head["catchup"] ?: head["catchup-type"] ?: "",
                                x["catchup-source"] ?: head["catchup-source"] ?: ""
                            )
                        )
                        a = null
                    }
                }
            }
        }
        val seen = HashMap<String, Int>()
        for (c in out) {
            val n = (seen[c.name] ?: 0) + 1
            seen[c.name] = n
            if (n > 1) c.okey = c.name + "#" + n
        }
        return Playlist(out, (head["url-tvg"] ?: head["x-tvg-url"] ?: head["tvg-url"] ?: "").split(",")[0].trim())
    }

    /**
     * Устойчивые ключи каналов: по названию, у одинаковых названий — «#2», «#3»…
     * Порядок каналов в плейлисте на ключ не влияет, поэтому избранное, категории и история
     * переживают обновление плейлиста. Раньше ключ включал номер канала в общем списке
     * («название#5»), и после любой перестановки каналов сохранённые данные «терялись».
     */
    fun assignKeys(chs: List<Channel>): List<Channel> {
        val used = HashSet<String>()
        val count = HashMap<String, Int>()
        for (c in chs) {
            var n = count[c.name] ?: 0
            var key: String
            do {
                n++
                key = if (n == 1) c.name else c.name + "#" + n
            } while (!used.add(key))
            count[c.name] = n
            c.okey = key
        }
        return chs
    }

    /**
     * Переводит сохранённые ключи каналов на устойчивые ([assignKeys]).
     * Понимает прежний формат «название#номер в общем списке» и голое название.
     * Одноимённые каналы получают ключи по порядку, чтобы дубли не сливались в один.
     * В результат попадают только найденные каналы: ключи, которых сейчас нет в списке,
     * остаются как есть — канал может вернуться в следующем плейлисте.
     */
    fun migrateKeys(old: Collection<String>, chs: List<Channel>): Map<String, String> {
        val stable = chs.mapTo(HashSet()) { it.okey }
        val res = HashMap<String, String>()
        val todo = LinkedHashMap<String, MutableList<String>>()
        for (k in old) {
            if (k in stable) continue   // уже устойчивый ключ
            val cut = k.lastIndexOf('#')
            val name = if (cut > 0 && k.substring(cut + 1).toIntOrNull() != null) k.substring(0, cut) else k
            todo.getOrPut(name) { ArrayList() }.add(k)
        }
        for ((name, keys) in todo) {
            val targets = chs.filter { it.name == name }
            if (targets.isEmpty()) continue
            // старые номера — по возрастанию: так дубли сохраняют порядок
            val sorted = keys.sortedWith(compareBy({ it.substringAfterLast('#').toIntOrNull() ?: -1 }, { it }))
            sorted.forEachIndexed { i, k -> targets.getOrNull(i)?.let { res[k] = it.okey } }
        }
        return res
    }

    private val EXTINF_HEAD = Regex("""^#EXTINF:(?:[^,"]|"[^"]*")*,""")
    private val FILL = Regex("""\$?\{(\w+)\}""")

    /** Запас от «сейчас» для архива идущей передачи: последние сегменты ещё могут не быть записаны. */
    const val ARCHIVE_TAIL_GUARD_SEC = 15L

    /**
     * Конец окна архива. Для прошедшей передачи — как есть, а для идущей — не позже «сейчас − 15 с»,
     * чтобы в VOD-плейлист не попали ещё не записанные сегменты (плеер буферизует вперёд и падал на них).
     */
    fun archiveEnd(s: Long, e: Long, nowSec: Long): Long {
        if (e <= nowSec) return e
        val guarded = nowSec - ARCHIVE_TAIL_GUARD_SEC
        return if (guarded > s) guarded else maxOf(s + 1, nowSec)
    }

    fun arcUrl(c: Channel, s: Long, e: Long, def: String): String =
        arcUrlAt(c, s, e, def, System.currentTimeMillis() / 1000)

    private fun arcUrlAt(c: Channel, s: Long, e: Long, def: String, n: Long): String {
        val ee = archiveEnd(s, e, n)
        val d = ee - s
        // Для идущей передачи lutc/timestamp — тоже конец записанного окна, а не «сейчас»
        val lutc = if (e > n) ee else n
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.timeInMillis = s * 1000
        fun f(x: Int) = x.toString().padStart(2, '0')
        val v = mapOf(
            "start" to "$s", "utc" to "$s", "end" to "$ee", "lutc" to "$lutc", "timestamp" to "$lutc",
            "offset" to "${n - s}", "duration" to "$d",
            "Y" to "${cal.get(Calendar.YEAR)}", "m" to f(cal.get(Calendar.MONTH) + 1),
            "d" to f(cal.get(Calendar.DAY_OF_MONTH)), "H" to f(cal.get(Calendar.HOUR_OF_DAY)),
            "M" to f(cal.get(Calendar.MINUTE)), "S" to f(cal.get(Calendar.SECOND))
        )
        fun fill(t: String) = FILL.replace(t) { v[it.groupValues[1]] ?: it.value }
        val type = (c.ctype.ifEmpty { if (c.csrc.isNotEmpty()) "default" else def }).lowercase()
        val url = c.url
        if (type == "append") return url + fill(c.csrc.ifEmpty { "?utc={start}&lutc={timestamp}" })
        // "default" без catchup-source раньше возвращал ссылку прямого эфира; теперь такой случай идёт по общему запасному пути ниже
        if (c.csrc.isNotEmpty() && type != "shift" && !type.startsWith("flus") && type != "fs") {
            val t = fill(c.csrc)
            return if (t.startsWith("http")) t else url + t
        }
        if (type.startsWith("flus") || type == "fs") {
            val p = url.substringBefore('?')
            val q = if (url.contains('?')) "?" + url.substringAfter('?') else ""
            val b = p.substringBeforeLast('/')
            return if (p.contains("mpegts") || p.endsWith(".ts")) "$b/timeshift_abs-$s.ts$q"
            else "$b/index-$s-$d.m3u8$q"
        }
        return url + (if (url.contains('?')) "&" else "?") + "utc=$s&lutc=$lutc"
    }

    /**
     * Варианты ссылки на архив в порядке попыток:
     * сначала перематываемые HLS-варианты (`index-…m3u8`, `video-…m3u8`, в т.ч. на конечном хосте после редиректа),
     * затем `?utc=&lutc=` и в самом конце не перематываемый `timeshift_abs-…ts`.
     * Правило из плейлиста (`catchup-source`) всегда первое.
     * Число — устойчивый номер формата (запоминается для сервера).
     */
    fun arcCandidates(c: Channel, s: Long, e: Long, def: String, resolved: String? = null): List<Pair<Int, String>> {
        val n = System.currentTimeMillis() / 1000
        val ee = archiveEnd(s, e, n)
        val d = ee - s
        val lutc = if (e > n) ee else n
        val url = c.url
        val p = url.substringBefore('?')
        val q = if (url.contains('?')) "?" + url.substringAfter('?') else ""
        val b = p.substringBeforeLast('/')
        val type = (c.ctype.ifEmpty { if (c.csrc.isNotEmpty()) "default" else def }).lowercase()
        val flussonic = type.startsWith("flus") || type == "fs"
        val primary = arcUrlAt(c, s, e, def, n)
        val primaryIsTs = primary.substringBefore('?').endsWith(".ts", ignoreCase = true)
        val l = ArrayList<Pair<Int, String>>()
        val addResolved = resolved != null && resolved != url
        // Правило из плейлиста (catchup-source) — самое надёжное, пробуем первым
        if (c.csrc.isNotEmpty()) l.add(0 to primary)
        // Если прямой поток перенаправили на другой адрес (балансировщик → сервер вещания),
        // архивные ссылки строим на конечном адресе: на балансировщике пути архива обычно 404.
        if (addResolved) {
            val rp = resolved!!.substringBefore('?')
            val rq = if (resolved.contains('?')) "?" + resolved.substringAfter('?') else ""
            val rb = rp.substringBeforeLast('/')
            l.add(10 to "$rb/index-$s-$d.m3u8$rq")
            l.add(12 to "$rb/video-$s-$d.m3u8$rq")
        }
        // Основная ссылка по типу архива — первой, кроме Flussonic mpegts: там она .ts (не перематывается),
        // поэтому её ставим в конец, а сначала пробуем HLS-архив того же сервера.
        if (c.csrc.isEmpty() && !(flussonic && primaryIsTs)) l.add(0 to primary)
        l.add(2 to "$b/video-$s-$d.m3u8$q")
        l.add(3 to "$b/index-$s-$d.m3u8$q")
        l.add(1 to url + (if (url.contains('?')) "&" else "?") + "utc=$s&lutc=$lutc")
        if (addResolved) {
            val rp = resolved!!.substringBefore('?')
            val rq = if (resolved.contains('?')) "?" + resolved.substringAfter('?') else ""
            val rb = rp.substringBeforeLast('/')
            l.add(11 to "$rb/timeshift_abs-$s.ts$rq")
        }
        if (p.contains("mpegts") || p.endsWith(".ts")) l.add(4 to "$b/timeshift_abs-$s.ts$q")
        if (flussonic && primaryIsTs) l.add(0 to primary)
        return l.distinctBy { it.second }
    }

    private val XR = Regex("""^(\d{4})(\d\d)(\d\d)(\d\d)(\d\d)(\d\d)?\s*([+-]\d{4})?""")

    private fun xt(s: String?, tz: Int): Long {
        val m = XR.find(s ?: "") ?: return 0L
        val g = m.groupValues
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        c.clear()
        c.set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].toInt(), g[5].toInt(), if (g[6].isEmpty()) 0 else g[6].toInt())
        var z = tz * 60   // tz — часовой пояс программы в минутах от UTC
        if (g[7].isNotEmpty()) {
            val sign = if (g[7][0] == '-') -1 else 1
            z = sign * (g[7].substring(1, 3).toInt() * 3600 + g[7].substring(3).toInt() * 60)
        }
        return c.timeInMillis / 1000 - z
    }

    fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")

    fun matchEid(e: Epg, c: Channel): String {
        if (c.id.isNotEmpty()) {
            if (e.map.containsKey(c.id)) return c.id
            val x = e.ids[c.id.lowercase()]
            if (x != null) return x
        }
        for (n in listOf(c.tname, c.name)) {
            if (n.isEmpty()) continue
            val k = norm(n)
            val a = e.names[k]
            if (a != null) return a
            val b = e.names[k.removeSuffix("hd")]
            if (b != null) return b
        }
        return ""
    }

    fun hostOf(u: String): String = try { URL(u).host } catch (e: Exception) { u }

    fun parseServers(t: String): List<Server> {
        val out = ArrayList<Server>()
        for (raw in t.split(Regex("\r\n|\r|\n"))) {
            val l = raw.trim()
            if (l.isEmpty() || l.startsWith("#") || l.startsWith("//")) continue
            val tk = l.split("|").map { it.trim() }
            val sv = when {
                tk.size == 1 -> Server(hostOf(tk[0]), tk[0], "")
                tk.size == 2 -> Server(tk[0], tk[1], "")
                else -> Server(tk[0], tk[1], tk[2])
            }
            if (sv.pl.startsWith("http")) out.add(sv)
        }
        return out
    }

    /**
     * Потоковый разбор XMLTV из файла (gzip определяется по сигнатуре).
     * Если передан [chans], в памяти остаются только передачи каналов плейлиста
     * и только в окне, которое реально нужно архиву — это резко снижает расход памяти.
     * [parser] — разборщик XML (по умолчанию android.util.Xml; тесты передают kxml2, доступный в JVM).
     */
    fun parseEpg(f: File, tz: Int, chans: List<Channel>?, profile: EpgProfile? = null, parser: () -> XmlPullParser = { Xml.newPullParser() }): Epg {
        // Всё чтение — внутри use: если исключение случится между созданием потока и inp.use,
        // BufferedInputStream всё равно закроется (иначе оставался открытый файловый дескриптор).
        return BufferedInputStream(FileInputStream(f), 65536).use { raw ->
            raw.mark(2)
            val b0 = raw.read()
            val b1 = raw.read()
            raw.reset()
            val inp: InputStream = if (b0 == 0x1f && b1 == 0x8b) GZIPInputStream(raw, 65536) else raw
            inp.use { parseEpgStream(it, tz, chans, profile, parser) }
        }
    }

    /** Текст элемента до закрывающего тега; при ошибке атрибутов — без них. */
    private fun textOf(p: XmlPullParser): String = try {
        p.nextText().trim()
    } catch (e: org.xmlpull.v1.XmlPullParserException) {
        try { (p.text ?: "").trim() } catch (x: Exception) { "" }
    }

    private fun parseEpgStream(inp: InputStream, tz: Int, chans: List<Channel>?, profile: EpgProfile?, parser: () -> XmlPullParser): Epg {
        val p = parser()
        p.setInput(inp, null)
        val map = HashMap<String, MutableList<Prog>>()
        val names = HashMap<String, String>()
        val ids = HashMap<String, String>()
        val titles = HashMap<String, String>()
        val nowS = System.currentTimeMillis() / 1000
        val pr = profile ?: EpgProfile.NORMAL
        val keepDays = (chans?.maxOfOrNull { if (it.days > 0) it.days else pr.daysBack } ?: (if (pr == EpgProfile.ECONOMY) 1 else 14)).coerceIn(1, 14)
        val back = if (pr == EpgProfile.ECONOMY) pr.daysBack else keepDays
        val lo = nowS - maxOf(back, pr.daysBack) * 86400L
        val hi = nowS + pr.daysForward * 86400L
        // Фильтр по нужным каналам: раньше он строился на первой же передаче и только по уже
        // прочитанным <channel>. Если секции <channel> не было (или шла после передач),
        // список получался пустым и отбрасывались ВСЕ передачи. Теперь решения принимаем
        // только после полного прохода: сначала собираем всё, потом убираем лишнее.
        var chId = ""; var inCh = false; var pch = ""
        var s = 0L; var e = 0L; var title = ""; var description = ""; var inProg = false
        data class RawProg(val ch: String, val s: Long, val e: Long, val title: String, val desc: String)
        val raw = ArrayList<RawProg>()
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                when (p.name) {
                    "channel" -> { inCh = true; chId = p.getAttributeValue(null, "id") ?: ""; ids[chId.lowercase()] = chId }
                    "display-name" -> if (inCh) {
                        val k = norm(textOf(p))
                        if (k.isNotEmpty()) {
                            if (!names.containsKey(k)) names[k] = chId
                            val k2 = k.removeSuffix("hd")
                            if (k2.isNotEmpty() && !names.containsKey(k2)) names[k2] = chId
                        }
                    }
                    "programme" -> {
                        inProg = true; title = ""; description = ""
                        pch = p.getAttributeValue(null, "channel") ?: ""
                        s = xt(p.getAttributeValue(null, "start"), tz)
                        e = xt(p.getAttributeValue(null, "stop"), tz)
                    }
                    // неверный атрибут (например, lang="х") в заголовке не должен ронять разбор: текст читаем и без него
                    "title" -> if (inProg && title.isEmpty()) title = textOf(p)
                    "desc" -> if (inProg && description.isEmpty()) description = textOf(p)
                }
            } else if (ev == XmlPullParser.END_TAG) {
                when (p.name) {
                    "channel" -> inCh = false
                    "programme" -> {
                        if (inProg) raw.add(RawProg(pch, s, e, title, description))
                        inProg = false
                    }
                }
            }
            ev = p.next()
        }
        // Сопоставляем каналы с XMLTV по полному справочнику имён и идентификаторов.
        // Если нужные каналы не найдены (например, это другой плейлист) — оставляем всё,
        // чтобы не потерять программу: пользователь всё равно увидит только свои каналы.
        val epgAll = Epg(emptyMap(), names, ids)
        val wanted: Set<String>? = if (chans == null) null else {
            val m = chans.mapNotNullTo(HashSet<String>()) { c -> matchEid(epgAll, c).takeIf { it.isNotEmpty() } }
            if (m.isEmpty()) null else m
        }
        for (r in raw) {
            if (r.e <= r.s || r.e <= lo || r.s >= hi) continue
            if (wanted != null && r.ch !in wanted) continue
            val t = titles.getOrPut(r.title.take(MAX_TITLE)) { r.title.take(MAX_TITLE) }
            // описание ограничиваем сразу, чтобы оно не попало ни в память, ни в кэш целиком
            map.getOrPut(r.ch) { ArrayList() }.add(Prog(r.s, r.e, t, r.desc.take(pr.maxDesc)))
        }
        map.values.forEach { l -> l.sortBy { it.s } }
        return Epg(map, names, ids)
    }
}
