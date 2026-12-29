package app.iptv.tv

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.net.Uri
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.TextUtils
import android.text.TextWatcher
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import android.os.SystemClock
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

/** Коды запросов выбора файла: 7 — плейлист или список серверов, 9 — восстановить настройки, 11 — server_IPTV.txt. */
private const val RC_IMPORT = 9
private const val RC_PERM = 10
/** Сколько источников (плейлистов) можно подключить одновременно. */
private const val MAX_SOURCES = Sources.MAX
/** Открытый плейлист публичных каналов: добавляется кнопкой в настройках → Источник. */
private const val OPEN_PLAYLIST_URL = "https://ronis759.github.io/IPTV-playlist/IPTV-playlist.m3u"
/** Ключ выбора источника в списке групп: «src:<ключ>» или «src:<ключ>\u0001<группа>». */
private const val SRC_PREFIX = "src:"
private const val SRC_SEP = "\u0001"

/**
 * Экран на переднем плане: после recreate() (смена темы или языка) старый экран не показывает свои окна и сообщения.
 * Слабая ссылка: при recreate() новый экран может записать себя до того, как старый вызовет onDestroy —
 * обычная сильная ссылка в этот момент удерживала бы мёртвую Activity (утечка).
 */
@Volatile private var currentActivity: WeakReference<MainActivity>? = null

@UnstableApi
class MainActivity : Activity() {
    private lateinit var player: ExoPlayer
    /** Слушатели плеера хранятся в полях, чтобы их можно было снять в onDestroy (иначе утечка Activity). */
    private lateinit var playbackListener: Player.Listener
    private lateinit var tracksListener: Player.Listener
    private lateinit var pv: PlayerView
    private lateinit var root: FrameLayout
    private lateinit var hudBox: LinearLayout
    private lateinit var btHudAudio: TextView   // активный значок ♫ в инфобаре — выбор звука и субтитров
    private lateinit var btHudDesc: TextView    // активный значок ⓘ в инфобаре — подробное описание передачи
    private lateinit var hudT: TextView
    private lateinit var hudP: TextView
    private lateinit var hudLeft: TextView
    private lateinit var bufView: ProgressBar
    private lateinit var hudBar: ProgressBar
    private lateinit var hudN: TextView
    private lateinit var hudBadges: LinearLayout
    private lateinit var badgeRes: TextView
    private lateinit var badgeVCodec: TextView
    private lateinit var badgeACodec: TextView
    private lateinit var badgeBitrate: TextView
    private lateinit var badgeFps: TextView
    private lateinit var badgeEpg: TextView   // значок статуса телепрограммы в OSD-плашке
    private lateinit var clockView: TextView
    private lateinit var btClock: Button
    /** Часы: вкл/выкл и расположение (0 — верхний левый, 1 — верхний правый, 2 — нижний левый, 3 — нижний правый). */
    private var clockOn = false
    private var clockPos = 0
    private val clockCorners = intArrayOf(
        Gravity.TOP or Gravity.START, Gravity.TOP or Gravity.END,
        Gravity.BOTTOM or Gravity.START, Gravity.BOTTOM or Gravity.END
    )
    private val tickClock = object : Runnable {
        override fun run() {
            if (::clockView.isInitialized) clockView.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            ui.postDelayed(this, 30_000L)
        }
    }
    private var lastHoldSeek = 0L
    private var lastOsdSeekAt = 0L
    private lateinit var toastTv: TextView
    private lateinit var chPanel: LinearLayout
    private lateinit var arPanel: LinearLayout
    private lateinit var setup: View
    private lateinit var grpList: ListView
    private lateinit var chList: ListView
    private lateinit var progList: ListView
    private lateinit var arTitle: TextView   // название канала в шапке архива
    private lateinit var arPrefix: TextView  // надпись «Архив:»
    private lateinit var arLogo: ImageView   // значок канала в шапке архива
    private lateinit var arInfo: TextView    // тип архива и число дней
    private lateinit var etPl: EditText
    private lateinit var etEpg: EditText   // общий адрес-запасной (вкладка «Телепрограмма»)
    private lateinit var epgBox: LinearLayout
    /** Поля «адрес + пояс» для каждого плейлиста во вкладке «Телепрограмма». */
    private data class EpgField(val key: String, val url: EditText, val tz: EditText)
    private val epgFields = mutableListOf<EpgField>()
    private lateinit var btType: Button
    /** Кнопка во вкладке «Телепрограмма»: открывает окно с EPG плейлистов. */
    private lateinit var btEpgPlaylists: Button
    private lateinit var btSort: Button
    private lateinit var httpFactory: DefaultHttpDataSource.Factory
    private lateinit var tvStat: TextView
    /** Статус привязки телевизора к сайту во вкладке «Источники». */
    private lateinit var tvLink: TextView
    private lateinit var btEpgProfile: Button
    private lateinit var btEpgReset: Button

    private lateinit var tvSrv: Button
    private lateinit var btOpenPlaylist: Button
    private lateinit var btAddPlaylist: Button
    private lateinit var btRefreshPlaylist: Button   // обновить текущий плейлист по ссылке
    private lateinit var btLinkSite: LinearLayout
    private var linkIcon: ImageView? = null
    private var linkLabel: TextView? = null
    /** Код передачи с телефона: пока не null — опрашиваем Firebase. */
    // Код привязки читается и сбрасывается из разных потоков; AtomicReference даёт видимость
    // и не позволяет застать половинчатое состояние при сбросе (stopCodePoll).
    private val codePollCode = java.util.concurrent.atomic.AtomicReference<String?>(null)
    private var codePollStart = 0L
    private var codeStatus: TextView? = null
    private var codeTimer: TextView? = null
    /** Крупный код в окне привязки: после привязки меняется на «Привязан». */
    private var boxCode: TextView? = null
    /** Имя устройства обновляем в облаке один раз за запуск. */
    @Volatile private var nameSynced = false
    /** Обратный отсчёт срока действия кода (раз в секунду). */
    private val codeTick = object : Runnable {
        override fun run() {
            val t = codeTimer ?: return
            val code = codePollCode.get() ?: return
            val left = DeviceLink.TTL_MS - (System.currentTimeMillis() - codePollStart)
            if (left <= 0) {
                t.text = L.t("Код истёк")
                return
            }
            val sec = (left / 1000).toInt()
            t.text = L.f("Код действует: {0}:{1}", sec / 60, String.format(Locale.getDefault(), "%02d", sec % 60))
            ui.postDelayed(this, 1000)
        }
    }
    private val codePoll = object : Runnable {
        override fun run() = pollCode()
    }
    /** Окно ссылок: если задано, «Назад» сначала отменяет вопрос о несохранённых ссылках. */
    private var urlsDialogAsk: (() -> Boolean)? = null
    private var urlsDialogCancelAsk: (() -> Boolean)? = null
    /** Окно ссылок: своя навигация ↓/←/→ по полям и кнопкам строк. null — обычная навигация. */
    private var urlsDialogNav: ((Int, KeyEvent) -> Boolean)? = null
    /** Окно ссылок: «Назад» при открытой клавиатуре только прячет её, а не закрывает окно. */
    private var urlsDialogHideKeyboard: (() -> Boolean)? = null
    /** Открыта ли экранная клавиатура в окне ссылок (нужно для обработки «Назад»). */
    private var urlKbOpen = false
    private var pendingLocalPlaylistName = ""
    private var pendingLocalPlaylistKey = ""
    /** Форма «Новый плейлист»: выбранный файл и поле, куда подставить имя файла. */
    private var addFormFileKey = ""
    private var addFormFileName: EditText? = null
    private var addFormFileHint: TextView? = null
    /** Порядок плейлистов в менеджере: ключи через перевод строки. */
    private var plOrder: List<String> = emptyList()
    /** Удалённые пользователем плейлисты — больше не появляются в менеджере. */
    private var plRemoved: List<String> = emptyList()
    /** Подключённые источники (для списка групп) и раскрытые в нём источники. */
    private var sources: List<Source> = emptyList()
    private var multiSrc = false
    private val srcOpen = HashSet<String>()
    private lateinit var btEpg: Button
    // --- Новое меню настроек: левые табы (ELARA-style) ---
    private lateinit var setupTabs: LinearLayout
    private lateinit var setupTabsContent: LinearLayout
    private lateinit var setupTabButtons: MutableList<Button>
    private lateinit var setupTabPanels: MutableList<LinearLayout>
    private var setupTabSelected = 0
    private val keyBtnsLong = ArrayList<Button>()   // кнопки «Долгое нажатие» в разделе «Кнопки пульта»
    private val keyBtns = ArrayList<Button>()   // кнопки раздела «Кнопки пульта» (подписи обновляются при сбросе)
    private var appDlg: View? = null     // собственное окно источников: системные AlertDialog не везде берут фокус с пульта
    /** Пункты окна источников по порядку (строки списка, затем кнопки): фокус ходит только по ним, не уходит в меню под окном. */
    private val appDlgItems = ArrayList<View>()
    private var appDlgNavRebuild: (() -> Unit)? = null   // пересобрать обход пультом, если содержимое окна изменилось
    private lateinit var hudLogo: ImageView
    private lateinit var osdPanel: LinearLayout   // панель описания передачи — появляется над плашкой канала
    private lateinit var osdTitle: TextView       // время и название передачи в этой панели
    private lateinit var osdDesc: TextView        // описание передачи
    private lateinit var osdScroll: ScrollView    // прокрутка описания (▲▼), когда текст не влезает
    private lateinit var osdHint: TextView        // подсказка «◄ ► — другие передачи архива»
    private lateinit var seekBox: LinearLayout
    private lateinit var seekBar: ProgressBar
    private lateinit var seekT: TextView
    private lateinit var seekL: TextView
    private lateinit var seekR: TextView
    // левая полоса значков (обновление, настройки, архив, избранное, поиск, группы)
    private lateinit var rail: LinearLayout
    private lateinit var railUpd: ImageView
    private lateinit var railSet: ImageView
    private lateinit var railArc: ImageView
    private lateinit var railHist: ImageView
    private lateinit var railGuide: ImageView   // телепрограмма всех каналов (сетка)
    private lateinit var railFav: ImageView
    private lateinit var railFind: ImageView
    private lateinit var railGrp: ImageView
    private val categoryRail = ArrayList<ImageView>()
    private var groupsOpen = false                             // развёрнут список групп рядом с каналами
    private var railHintText: String? = null                   // подпись выбранного значка (показывается в заголовке списка)
    // окно настроек
    private lateinit var btUpd: Button
    private lateinit var tvUpdStat: TextView   // состояние проверки обновлений программы
    private lateinit var btShowAllGroups: Button
    private lateinit var groupsBox: LinearLayout
    private lateinit var tvGroupsInfo: TextView
    private lateinit var chTitle: TextView
    private lateinit var numTv: TextView                       // набор номера канала цифрами
    private val numBuf = StringBuilder()
    private var reopenSetup = false                            // после смены цветовой схемы вернуться в настройки
    private lateinit var btTheme: Button
    private lateinit var btLang: Button
    private lateinit var btGlass: Button                       // переключатель стеклянного интерфейса
    private lateinit var btTvos: Button                        // переключатель анимаций tvOS («жидкое стекло»)
    private var query = ""                                     // текст поиска каналов
    private lateinit var etFind: EditText                      // поле поиска в панели каналов
    private lateinit var findBar: LinearLayout                 // строка поиска над списком каналов
    private var findActive = false                             // открыт режим поиска
    private var findPrevGrp: String? = null                    // группа, в которую вернуться после поиска
    private var findPrevGroups = false                         // был ли развёрнут список групп до поиска
    private val findRun = Runnable {   // живой фильтр с небольшой задержкой
        if (!findActive) return@Runnable
        renderChans()
        if (shown.isNotEmpty() && chList.selectedItemPosition >= shown.size) chList.setSelection(shown.size - 1)
    }
    private val history = ArrayList<String>()                  // история просмотра: Channel.okey, свежие первыми
    private val resume = LinkedHashMap<String, Long>()         // позиции в архиве: «okey@начало» -> мс
    private var arcOwner: Channel? = null                      // канал текущей архивной передачи
    private var startPos = 0L                                  // с какой позиции начинать архивную передачу
    private var aspect = "fit"
    private var fontPct = 100
    private lateinit var btFont: Button
    private var epgStatus = "не загружена"
        set(v) { field = v; Session.epgStatus = v; refreshTitle(); updateEpgBadge(); refreshEpgStat() }
    /** Время последней удачной загрузки программы (секунды), 0 — ещё не было. */
    private var epgUpdatedAt = 0L
    /** Состояние программы: 0 — нет, 1 — ошибка/адрес, 2 — устарела/загрузка, 3 — свежая. */
    private fun epgState(): Int {
        if (epgStatus.startsWith(L.t("ошибка:")) || epgStatus == L.t("адрес не указан")) return 1
        if (epgStatus == L.t("загрузка…")) return 2
        if (epg.isEmpty()) return 0
        val t = epgUpdatedAt * 1000L
        return if (t > 0 && System.currentTimeMillis() - t < Repository.EPG_MAX_AGE_MS) 3 else 2
    }
    private fun updateEpgBadge() {
        if (!::badgeEpg.isInitialized) return
        val (text, color) = when (epgState()) {
            3 -> "EPG \u2713" to 0xFF8BC34A.toInt()
            2 -> "EPG \u25CF" to 0xFFFFD24A.toInt()
            1 -> "EPG \u2715" to 0xFFFF6B6B.toInt()
            else -> "EPG \u2013" to 0xFF9AA5B1.toInt()
        }
        badgeEpg.text = text
        badgeEpg.setTextColor(color)
        val fill = (0x2A shl 24) or (color and 0xFFFFFF)
        val hot = (0x45 shl 24) or (color and 0xFFFFFF)
        badgeEpg.background = Glass.bg(fill, hot, 7f)
        badgeEpg.visibility = View.VISIBLE
        hudBadges.visibility = View.VISIBLE
    }
    private fun epgProfileLabel(): String = L.f("Режим загрузки: {0}", L.t(when (EpgProfile.current(prefs)) {
        EpgProfile.ECONOMY -> "Экономный (для слабых боксов)"
        EpgProfile.FULL -> "Полный (для мощных боксов)"
        else -> "Обычный"
    }))
    private fun refreshEpgStat() {
        if (!::tvStat.isInitialized) return
        val base = L.f("Программа передач: {0}", L.t(epgStatus))
        val whenText = if (epgUpdatedAt > 0 && epgStatus != L.t("загрузка…")) {
            val d = java.text.SimpleDateFormat("d MMMM HH:mm", Locale.getDefault()).format(java.util.Date(epgUpdatedAt * 1000L))
            L.f(" · обновлено {0}", d)
        } else ""
        // Дату и время обновления выделяем акцентным цветом темы.
        val text = SpannableString(base + whenText)
        if (whenText.isNotEmpty()) {
            val from = base.length
            text.setSpan(
                android.text.style.ForegroundColorSpan(Theme.accent),
                from, from + whenText.length,
                android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        tvStat.text = text
    }
    // Номер текущей загрузки плейлиста: устаревшие потоки ничего не публикуют.
    // AtomicInteger — инкремент должен быть атомарным, иначе два потока получат одно поколение.
    private val loadGen = java.util.concurrent.atomic.AtomicInteger(0)
    private var started = false            // между onStart и onStop
    private var askedStorage = false      // разрешение на запись в «Загрузки» (Android 6–9) уже запрашивали
    private var restoring = false          // настройки восстановлены из файла: onStop не должен затирать их своими данными
    @Volatile private var plEpgUrl = ""   // адрес программы из заголовка плейлиста (url-tvg)
    @Volatile private var plEpgBySrc = emptyMap<String, String>()   // url-tvg по ключу каждого плейлиста

    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("cfg", MODE_PRIVATE) }
    private val types = listOf("flussonic", "shift", "append")
    /** Подписи типов архива: человеческое имя + техническое значение в скобках. */
    private val typeNames = mapOf(
        "flussonic" to "Флусоник (flussonic)",
        "shift" to "Таймшифт (shift)",
        "append" to "Дописывание (append)"
    )
    private val sorts = listOf("list", "az", "fav", "custom")
    private val sortNames = mapOf("list" to "как в плейлисте", "az" to "по алфавиту", "fav" to "избранные сверху", "custom" to "свой порядок")
    private var sortMode = "list"
    private var customOrder: MutableList<String> = ArrayList()   // свой порядок: названия каналов
    private var moving = false                                    // режим перемещения канала в списке
    private var chans: List<Channel> = emptyList()
    private var groups: List<String> = emptyList()
    private var epg: Map<String, List<Prog>> = emptyMap()
    private var shown: List<Channel> = emptyList()
    private val G_ALL = "Все"
    private val G_FAV = "★ Избранное"
    private val G_HIST = "◷ История"
    private val G_FIND = "⌕ Поиск…"
    private val G_LOADING = "Загрузка каналов…"   // плейлиста ещё нет (первый запуск: показывается заголовок списка)
    private var grp = G_ALL
    private lateinit var favs: PrefSet           // избранные каналы (по Channel.okey), общие для всех плейлистов
    private lateinit var categories: ChannelCategories
    private lateinit var hiddenGroups: PrefSet   // скрытые группы (по названию)
    private lateinit var repo: Repository        // слой данных: серверы, плейлист, программа передач
    private lateinit var updates: UpdateFlow
    private var zapGrp: String? = null                        // группа, по которой листают ↑/↓ (выбранная в панели); null — все каналы
    private var zapSnap: List<Channel> = emptyList()          // для «Истории» и поиска: список на момент выбора
    private var cur: Channel? = null
    private var arch: Prog? = null
    private var lastUrl = ""
    private var arcCands: List<Pair<Int, String>> = emptyList()   // варианты ссылки на архив
    private var arcIdx = 0
    private var archChecked = false          // текущий вариант архива уже проверен после READY
    private var archPosFixed = false         // позицию уже поправляли через seekTo после READY
    private var guide: Channel? = null   // канал, чья телепрограмма открыта в панели архива

    /* ---------- телепрограмма всех каналов (сетка) ---------- */
    private var epgAll: AllEpgView? = null
    private var glassPlate: LiquidGlass? = null   // пластина «Анимаций iOS27»
    private var epgAllRows: List<Channel> = emptyList()   // каналы текущей группы
    private var epgAllStart = 0L
    private var epgAllSpan = EpgAllLogic.DEFAULT_SPAN
    private var epgAllRow = 0
    private var epgAllProg: Prog? = null
    private var epgAllKind = AllEpgView.Kind.LIVE
    private var lastEpgAllNav = 0L   // троттлинг автоповтора ◄/► (мс)
    private val epgAllOpen: Boolean get() = epgAll?.visibility == View.VISIBLE
    private lateinit var btStart: Button
    private lateinit var btOpenMode: Button   // что показывать при открытии списка: каналы или группы
    private lateinit var btZap: Button
    private lateinit var btWrap: Button
    private lateinit var btOk: Button
    // долгое нажатие: кнопка с назначенным долгим действием ждёт отпускания (короткое действие) или 0,5 с (долгое)
    private var longKey = 0           // код (нормализованный) кнопки, которая сейчас держится; 0 — нет
    private var longState = 0         // 0 — ждём, 1 — долгое действие выполнено, 2 — долгое не сработало (при отпускании выполнится короткое)
    private var longAct = KeyAction.NONE
    private lateinit var btDim: Button
    private var osdBig = false                       // плашка канала развёрнута в панель с описанием передачи
    private var osdProg: Prog? = null                // передача, показанная в развёрнутой панели (листается ◄ ►)
    private var osdNoArchHint = false                // подсказка «архива нет» уже показана в этой панели
    private var osdAnim: android.animation.ValueAnimator? = null   // анимация разворота/сворачивания плашки
    private var osdOkDown = false                    // OK удерживается при видимом OSD (ждём долгое нажатие)
    private var osdOkLongFired = false               // долгое OK в OSD уже сработало — фокус ушёл на кнопки
    // Режим перемотки после долгого ← в OSD: короткие ← в течение 5 с мотают архив, а не открывают список каналов
    private var osdRewindUntil = 0L
    private var osdLeftDown = false                  // ← удерживается при видимом OSD (ждём долгое нажатие)
    private var osdLeftLongFired = false             // долгое ← уже сработало
    private val osdLeftHold = Runnable {
        if (!osdLeftDown || osdLeftLongFired) return@Runnable
        if (hudBox.visibility != View.VISIBLE || osdBig || arch != null || panelOpen() || appDlg != null) return@Runnable
        if (!rewindProg(fromOsd = true)) {
            // архива нет — ничего не делаем (и список каналов при отпускании не откроем)
            osdLeftDown = false
            return@Runnable
        }
        osdLeftDown = false
        osdLeftLongFired = true
        osdRewindUntil = android.os.SystemClock.uptimeMillis() + 5000L
        keepHudAlive()
    }
    private val resetOsdRewind = Runnable { osdRewindUntil = 0L }
    private val DIM_MIN = 30
    private val EPG_CHECK_MS = 30 * 60 * 1000L   // как часто проверять, не пора ли тихо обновить программу
    private var panelDim = 95   // непрозрачность подложки панелей (списки каналов, телепрограмма, группы, серверы), %
    private var triedHls = false
    private var ctype = "flussonic"
    // Куда плеер реально перенаправили по редиректу (исходный адрес → конечный).
    // Нужно для архива: балансировщик может отдавать прямой эфир, а архивные пути — только конечный сервер.
    private val urlRedirects = java.util.concurrent.ConcurrentHashMap<String, String>()
    // автовосстановление потока
    private var retries = 0
    private var retryHls = false
    private var readyMode: Boolean? = null   // null = поток ещё не заработал; true/false = с принудительным HLS или без
    private val maxRetries = 5
    private val retryRun = Runnable { if (lastUrl.isNotEmpty()) playUrl(lastUrl, retryHls) }
    private val stallRun = Runnable {
        if (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING && !scheduleRetry()) toast(L.t("Поток не отвечает"))
    }
    private val hideSeek = Runnable { seekBox.visibility = View.GONE; ui.removeCallbacks(seekTick); updateClock(); updateOsdFrostLoop() }
    // пока виден инфобар в архиве / при перемотке — полоса прогресса следует за позицией воспроизведения
    private val seekTick: Runnable = object : Runnable {
        override fun run() { if (hudBox.visibility == View.VISIBLE && arch != null) { updateHudProgress(); ui.postDelayed(this, 500) } }
    }
    private val hideHud = Runnable {
        // полоса и кнопки скрываются вместе с инфобаром — снимаем фокус, чтобы он не «завис» на невидимом элементе
        releaseHudFocus()
        ui.removeCallbacks(resetOsdRewind)
        osdRewindUntil = 0L
        hudBox.visibility = View.GONE; updateClock(); updateOsdFrostLoop()
    }
    /** Долгое OK при видимом OSD: через ≈0,5 с удержания фокус переходит на кнопку «ⓘ Описание». */
    private val osdOkHold = Runnable {
        if (!osdOkDown || osdOkLongFired) return@Runnable
        if (hudBox.visibility != View.VISIBLE || osdBig || panelOpen() || appDlg != null) return@Runnable
        osdOkDown = false
        osdOkLongFired = true
        keepHudAlive()
        focusHudDesc()
    }
    // Кружок буферизации: при переключении канала поток ещё ни разу не играл — ждём 3 с,
    // при подвисании во время просмотра — 2 с. Обычная задержка старта IPTV-потока остаётся незамеченной.
    private val bufDelayFresh = 3000L
    private val bufDelayStall = 2000L
    private val showBuf = Runnable { if (!panelOpen()) bufView.visibility = View.VISIBLE }
    private val hideToast = Runnable { toastTv.visibility = View.GONE }


    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()
    private fun now() = System.currentTimeMillis() / 1000
    private fun hm(t: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t * 1000))
    /** «Сегодня / вчера / завтра / dd.MM» по местному календарю — для подписей в сетке EPG. */
    private fun dateLabel(t: Long): String {
        val cal = Calendar.getInstance(); cal.timeInMillis = now() * 1000
        val today = cal.get(Calendar.YEAR) * 10000 + (cal.get(Calendar.MONTH) + 1) * 100 + cal.get(Calendar.DAY_OF_MONTH)
        cal.add(Calendar.DAY_OF_YEAR, -1)
        val yesterday = cal.get(Calendar.YEAR) * 10000 + (cal.get(Calendar.MONTH) + 1) * 100 + cal.get(Calendar.DAY_OF_MONTH)
        cal.add(Calendar.DAY_OF_YEAR, 2)
        val tomorrow = cal.get(Calendar.YEAR) * 10000 + (cal.get(Calendar.MONTH) + 1) * 100 + cal.get(Calendar.DAY_OF_MONTH)
        return when (dayOf(t)) {
            today -> L.t("сегодня")
            yesterday -> L.t("вчера")
            tomorrow -> L.t("завтра")
            else -> SimpleDateFormat("dd.MM", Locale.getDefault()).format(Date(t * 1000))
        }
    }
    private fun ad(l: ListView) = l.adapter as RowAdapter
    private fun nowProg(c: Channel): Prog? {
        // eid пишется в фоне (Repository.loadEpg); берём локальную копию, чтобы не прочитать
        // разные значения в одной проверке.
        val eid = c.eid
        if (eid.isEmpty()) return null
        val n = now()
        return epg[eid]?.firstOrNull { it.s <= n && n < it.e }
    }

    /** Язык интерфейса: настройка «Автоматически / Русский / English»; «Автоматически» — по языку системы. */
    override fun attachBaseContext(base: Context) {
        val pref = base.getSharedPreferences("cfg", MODE_PRIVATE).getString("lang", "auto")
        val en = L.resolveEn(pref, systemLang())
        L.en = en
        val loc = Locale(if (en) "en" else "ru")
        Locale.setDefault(loc)   // названия дней и языков звука — на языке интерфейса
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocale(loc)
        super.attachBaseContext(base.createConfigurationContext(cfg))
    }

    /** Язык системы (не язык приложения: [Locale.setDefault] его меняет). */
    @Suppress("DEPRECATION")
    private fun systemLang(): String {
        val c = android.content.res.Resources.getSystem().configuration
        return (if (android.os.Build.VERSION.SDK_INT >= 24) c.locales[0] else c.locale).language
    }

    override fun onResume() {
        super.onResume()
        // Вернулись к телевизору — сразу забираем правки, сделанные на сайте.
        if (prefs.getString("devlinked", "")?.isNotEmpty() == true) {
            ui.removeCallbacks(deviceSyncTick)
            ui.postDelayed(deviceSyncTick, 0)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        // Программу может запустить установщик обновлений — не корнем своей задачи. Тогда после
        // закрытия установщика экран закрывается вместе с чужой задачей. Перезапускаем себя
        // в собственной задаче; флаг own_task защищает от зацикливания, если корень снова не дадут.
        if (!isTaskRoot() && intent?.getBooleanExtra("own_task", false) != true) {
            startActivity(Intent(this, MainActivity::class.java)
                .putExtra("own_task", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            finish()
            return
        }
        currentActivity = WeakReference(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        setContentView(root)

        Theme.use(prefs.getString("theme", "blue"))
        Glass.on = prefs.getBoolean("glass", false) && Theme.current.id != "contrast"
        LiquidGlass.enabled = prefs.getBoolean("tvos", true)
        LiquidGlass.suppressed = false
        clockOn = prefs.getBoolean("clockon", false)
        clockPos = prefs.getInt("clockpos", 0)
        reopenSetup = prefs.getBoolean("reopen", false)
        if (reopenSetup) prefs.edit().remove("reopen").apply()
        restoring = prefs.getBoolean("restoring", false)
        if (restoring) {
            prefs.edit().remove("restoring").apply()
            // Флаг нужен только на время пересоздания экрана после восстановления:
            // дальше позиции архива снова должны сохраняться.
            ui.post { restoring = false }
        }
        Iptv.customUa = prefs.getString("ua", "") ?: ""
        Iptv.goodUa = prefs.getString("gua", "")?.ifEmpty { null }
        httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(Iptv.customUa.ifEmpty { Iptv.goodUa ?: Iptv.DEFAULT_UA })
            // Было true: плеер допускал понижение https → http при редиректе потока.
            // Iptv.connect() такой downgrade явно запрещает — здесь оставляем тот же уровень безопасности.
            .setAllowCrossProtocolRedirects(false)
            .setConnectTimeoutMs(15000).setReadTimeoutMs(20000)
        // Плеер получает тот же User-Agent, с которым сервер ответил на запрос плейлиста
        Iptv.onUa = { ua ->
            prefs.edit().putString("gua", ua).apply()
            ui.post { if (Iptv.customUa.isEmpty()) httpFactory.setUserAgent(ua) }
        }
        // Запоминаем конечный адрес после редиректов (его же используем для архива)
        val trackedHttp = object : DataSource.Factory {
            override fun createDataSource(): DataSource = RedirectTrackingDataSource(httpFactory.createDataSource()) { req, fin ->
                if (fin != null && fin != req) {
                    if (urlRedirects.size > 128) urlRedirects.clear()
                    urlRedirects[req] = fin
                }
            }
        }
        // DefaultDataSource поверх HTTP-фабрики: кроме http(s) работают udp://, rtp://, file:, content:
        // Сырой MPEG-TS (не HLS): без IDR-кадров и без разделителей access unit многие IPTV-потоки стартуют долго или с артефактами.
        // Эти флаги включают разбор таких потоков (на HLS-сегменты они не влияют — там свой экстрактор).
        val extractors = DefaultExtractorsFactory().setTsExtractorFlags(
            DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
        )
        // AC3/EAC3 декодируем программно через FFmpeg: системный декодер на части приставок
        // молчит или отдаёт звук только в HDMI-passthrough. Остальные кодеки остаются аппаратными.
        val codecs = MediaCodecSelector.DEFAULT
        val selector = MediaCodecSelector { mime, secure, tunnel ->
            if (mime == MimeTypes.AUDIO_AC3 || mime == MimeTypes.AUDIO_E_AC3) emptyList()
            else codecs.getDecoderInfos(mime, secure, tunnel)
        }
        val renderers = DefaultRenderersFactory(this)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setMediaCodecSelector(selector)
        player = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, trackedHttp), extractors)).build()
        playbackListener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                ui.removeCallbacks(stallRun)
                ui.removeCallbacks(showBuf); bufView.visibility = View.GONE
                when (state) {
                    // Кружок показывается, только если поток действительно долго молчит:
                    // при переключении канала поток ещё ни разу не играл — 3 с, при подвисании во время просмотра — 2 с.
                    // Обычная задержка старта IPTV-потока (до 2 с) остаётся незамеченной.
                    Player.STATE_BUFFERING -> {
                        ui.postDelayed(stallRun, 20000)
                        ui.postDelayed(showBuf, if (readyMode == null) bufDelayFresh else bufDelayStall)
                    }
                    Player.STATE_READY -> {
                        readyMode = triedHls; retries = 0
                        if (arch != null) checkArchiveReady()
                    }
                    // сервер закрыл соединение с прямым эфиром — переподключаемся
                    Player.STATE_ENDED -> if (arch == null) { if (lastUrl.isNotEmpty()) scheduleRetry() } else if (readyMode != null) archEnded()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    // Для архива это значит, что вариант ссылки отдал live-плейлист, а не архив
                    if (arch != null) { archiveFallback(); return }
                    player.seekToDefaultPosition(); player.prepare(); return
                }
                // фолбэк на HLS только для прямого эфира и пока поток ни разу не заработал
                if (arch == null && readyMode == null && !triedHls && lastUrl.startsWith("http") && !lastUrl.contains(".m3u8")) {
                    playUrl(lastUrl, true); return
                }
                // архив повторяем только при проблемах сети: ошибка адреса/типа сама не пройдёт
                val netErr = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                    error.errorCode == PlaybackException.ERROR_CODE_TIMEOUT
                if (arch != null) {
                    if (netErr && scheduleRetry()) return
                    archiveFallback()
                    return
                }
                if (scheduleRetry()) return
                toast(L.t("Ошибка воспроизведения: ") + error.errorCodeName)
            }
        }
        tracksListener = object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                if (hudBox.visibility == View.VISIBLE) updateStreamBadges()
            }
        }
        player.addListener(playbackListener)
        player.addListener(tracksListener)
        // TextureView вместо SurfaceView: из кадра делается размытие под панелями — всегда при включённом стекле
        Glass.frostVideo = Glass.on
        pv = if (Glass.frostVideo) (layoutInflater.inflate(R.layout.player_view, root, false) as PlayerView) else PlayerView(this)
        pv.useController = false
        pv.isFocusable = false
        pv.player = player
        pv.setOnClickListener { if (!panelOpen()) openChans() }
        root.addView(pv, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        // индикатор буферизации поверх видео, под панелями; появляется не сразу, чтобы не мигать на коротких паузах
        bufView = ProgressBar(this).apply {
            indeterminateTintList = ColorStateList.valueOf(Theme.accent)
            background = roundBg(Theme.hud)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            isFocusable = false; visibility = View.GONE
        }
        root.addView(bufView, FrameLayout.LayoutParams(dp(76), dp(76), Gravity.CENTER))
        aspect = prefs.getString("aspect", "fit") ?: "fit"
        applyAspect()
        applyTrackPrefs()

        fontPct = prefs.getInt("fs", 100).coerceIn(70, 160)
        UiScale.f = fontPct / 100f
        history.addAll((prefs.getString("hist", "") ?: "").split("\n").filter { it.isNotEmpty() })
        for (ln in (prefs.getString("resume", "") ?: "").split("\n")) {
            val i = ln.indexOf('|')
            // Ключ после '|' может отсутствовать (например, строка «12345|» от старой или
            // повреждённой настройки) — substring(i + 1) без проверки уронил бы приложение при старте.
            if (i > 0 && i + 1 < ln.length) {
                ln.substring(0, i).toLongOrNull()?.let { resume[ln.substring(i + 1)] = it }
            }
        }
        panelDim = prefs.getInt("dim", 85).coerceIn(DIM_MIN, 100)
        repo = Repository(this, prefs)
        updates = UpdateFlow(this, prefs, { toast(it) }) {
            runOnUiThread {
                if (isFinishing || isDestroyed || !isCurrent()) return@runOnUiThread
                refreshRail(); refreshUpdateUi()
            }
        }
        // commit(): при обновлении приложения установчик убивает процесс, и асинхронная запись (apply) может не успеть —
        // из-за этого избранное пропадало после обновления из самого приложения
        favs = PrefSet(prefs.getStringSet("fav", emptySet()) ?: emptySet()) { prefs.edit().putStringSet("fav", HashSet(it)).commit() }
        categories = ChannelCategories(loadCategories()) { saveCategories(it) }
        hiddenGroups = PrefSet(prefs.getStringSet("hg", emptySet()) ?: emptySet()) { prefs.edit().putStringSet("hg", HashSet(it)).commit() }
        reminders = Reminders.decode(prefs.getString("rem", "") ?: "")
        // Встроенные адреса программ (url-tvg) из плейлистов, сохранённые с прошлой загрузки
        plEpgBySrc = readPlEpgMap()

        buildHud(); buildOsdPanel(); buildSeek(); buildPanels(); buildSetup(); buildToast(); applyFont()
        glassPlate = LiquidGlass.watch(window)   // «жидкое стекло» tvOS: пластина перелетает за выделением
        // тип архива по умолчанию — flussonic (один раз переводим и ранее сохранённое значение по умолчанию)
        if (prefs.getInt("ctv", 0) < 1) prefs.edit().putString("ct", "flussonic").putInt("ctv", 1).apply()
        ctype = prefs.getString("ct", "flussonic") ?: "flussonic"
        sortMode = prefs.getString("sort", "list") ?: "list"
        customOrder = (prefs.getString("order", "") ?: "").split("\n").filter { it.isNotEmpty() }.toMutableList()
        plOrder = (prefs.getString("plorder", "") ?: "").split("\n").filter { it.isNotEmpty() }
        plRemoved = (prefs.getString("plremoved", "") ?: "").split("\n").filter { it.isNotEmpty() }
        // по умолчанию — сетевой плейлист, а не локальный файл
        if (prefs.getString("pl", "") == "local" && getString(R.string.default_playlist).isNotEmpty())
            prefs.edit().putString("pl", getString(R.string.default_playlist)).putString("epg", getString(R.string.default_epg)).apply()
        // после смены цветовой схемы (recreate) плейлист и программа берутся из памяти, без сети
        val keep = Session.keep && Session.chans.isNotEmpty() && Session.pl == (prefs.getString("pl", "") ?: "")
        Session.keep = false
        if (prefs.getString("pl", "").isNullOrEmpty()) {
            val d = getString(R.string.default_playlist)
            if (d.isNotEmpty()) {
                prefs.edit().putString("pl", d).putString("epg", getString(R.string.default_epg)).apply()
                loadAll(announce = false)
            } else openSetup()
        } else if (keep) restoreSession() else loadAll(announce = false)
        if (prefs.getString("devlinked", "")?.isNotEmpty() == true) {
            ui.removeCallbacks(deviceSyncTick)
            ui.postDelayed(deviceSyncTick, 0)
        }
        refreshRail()
        updates.check(false)
    }

    /* ---------- интерфейс ---------- */
    private fun roundBg(c: Int): android.graphics.drawable.Drawable = Glass.bg(c, radiusDp = 16f)

    /** Меняет фон панели при переключении «Стеклянный интерфейс» (без пересоздания экрана). */
    private fun refreshOsdBackgrounds() {
        if (!::hudBox.isInitialized) return
        hudBox.background = osdBg(hudBox)
        osdPanel.background = osdBg(osdPanel)
        seekBox.background = osdBg(seekBox)
        toastTv.background = if (Glass.on) Glass.frost(toastTv, osdVeil()) else roundBg(Theme.toast)
        numTv.background = osdBg(numTv)
    }

    /** Вуаль OSD-элементов поверх видео: тёмное матовое стекло, на ~10% прозрачнее. */
    private fun osdVeil(): Int = (0x97 shl 24) or Theme.panel

    /** Фон панели списков: сплошная подложка с выбранной прозрачностью — без размытия, как у списка каналов. */
    private fun panelBg(): android.graphics.drawable.Drawable = ColorDrawable(panelColor())

    /**
     * Фон OSD-панелей поверх видео (инфобар, описание, перемотка, номер канала):
     * при включённом стекле — матовое тёмное стекло с размытым обновляемым кадром видео.
     */
    private fun osdBg(v: View): android.graphics.drawable.Drawable =
        if (Glass.on) Glass.osdFrost(v, osdVeil(), 18f) else roundBg(Theme.hud)

    /** Снимает кадр видео для матового стекла OSD. Без TextureView (настройка выключена) — ничего не делает. */
    private fun frostFrame(minMs: Long = 400, scale: Int = 6) {
        if (!Glass.frostVideo || !::pv.isInitialized) return
        val tv = findTextureView(pv) ?: return
        Backdrop.frostFrom(tv, minMs, scale)
    }

    /**
     * Пока виден OSD, обновляем кадр видео под стеклом ~16 раз в секунду,
     * чтобы под панелью шло полноценное живое видео без размытия.
     */
    private val osdFrostTick: Runnable = object : Runnable {
        override fun run() {
            if (!Glass.on || !Glass.frostVideo || isFinishing || isDestroyed || !isCurrent()) return
            if (osdVisible()) {
                frostFrame(60, 2)
                // перерисовываем только OSD-панели, не весь экран
                if (::hudBox.isInitialized && hudBox.visibility == View.VISIBLE) hudBox.invalidate()
                if (::osdPanel.isInitialized && osdPanel.visibility == View.VISIBLE) osdPanel.invalidate()
                if (::seekBox.isInitialized && seekBox.visibility == View.VISIBLE) seekBox.invalidate()
                if (::numTv.isInitialized && numTv.visibility == View.VISIBLE) numTv.invalidate()
                if (::toastTv.isInitialized && toastTv.visibility == View.VISIBLE) toastTv.invalidate()
                ui.postDelayed(this, 60)
            }
        }
    }

    private fun updateOsdFrostLoop() {
        ui.removeCallbacks(osdFrostTick)
        if (Glass.on && Glass.frostVideo && osdVisible()) ui.postDelayed(osdFrostTick, 60)
    }

    /** Ищет TextureView внутри дерева вида (у PlayerView он внутри ContentFrameLayout). */
    private fun findTextureView(v: View): android.view.TextureView? {
        if (v is android.view.TextureView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) findTextureView(v.getChildAt(i))?.let { return it }
        return null
    }

    private fun buildHud() {
        hudBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = osdBg(this)
            setPadding(dp(28), dp(16), dp(28), dp(16))
            visibility = View.GONE
        }
        // значок канала слева от названия; полупрозрачная подложка, чтобы читались и тёмные, и светлые логотипы
        hudLogo = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(0x44FFFFFF)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            visibility = View.GONE
        }
        val lpLogo = LinearLayout.LayoutParams(dp(104), dp(64))
        lpLogo.rightMargin = dp(18)
        hudBox.addView(hudLogo, lpLogo)
        hudT = TextView(this).apply { textSize = 26f; setTextColor(Color.WHITE) }
        hudP = TextView(this).apply { textSize = 18f; setTextColor(Theme.accent) }
        hudN = TextView(this).apply { textSize = 16f; setTextColor(Theme.gray); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        hudP.maxLines = 1; hudP.ellipsize = TextUtils.TruncateAt.END
        hudLeft = TextView(this).apply { textSize = 16f; setTextColor(Theme.gray); maxLines = 1; visibility = View.GONE }
        // бейджи потока: разрешение, кодеки, битрейт, fps — справа от названия канала.
        // У каждого свой цвет, чтобы показатели различались с одного взгляда.
        fun badge(clr: Int): TextView = TextView(this).apply {
            textSize = 12f
            setTextColor(clr)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            val fill = (0x2A shl 24) or (clr and 0xFFFFFF)
            val hot = (0x45 shl 24) or (clr and 0xFFFFFF)
            background = Glass.bg(fill, hot, 7f)
        }
        badgeRes = badge(0xFFFFD24A.toInt())        // разрешение — жёлтый
        badgeVCodec = badge(0xFF4FD1B5.toInt())     // видео — бирюзовый
        badgeACodec = badge(0xFF6CB6FF.toInt())     // звук — голубой
        badgeBitrate = badge(0xFFFFA94D.toInt())    // битрейт — оранжевый
        badgeFps = badge(0xFFFF7AA2.toInt())        // fps — розовый
        badgeEpg = badge(0xFF8BC34A.toInt())
        // Прямоугольные активные кнопки в стиле значка EPG: ♫ — звук/субтитры, EPG — обновить программу.
        fun activeBadge(text0: String, desc: String): TextView {
            return TextView(this).apply {
                text = text0
                textSize = 12f
                setTextColor(Color.WHITE)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(dp(8), dp(3), dp(8), dp(3))
                val fill = (0x2A shl 24) or 0xFFFFFF
                val hot = (0x45 shl 24) or 0xFFFFFF
                background = Glass.bg(fill, hot, 7f)
                // По умолчанию не фокусируем: фокус ставится долгим OK из полосы прогресса (см. osdOkHold)
                isFocusable = false
                isClickable = true
                contentDescription = desc
            }
        }
        btHudDesc = activeBadge(L.t("ⓘ Описание"), L.t("Подробное описание передачи"))
        btHudAudio = activeBadge(L.t("♫"), L.t("Звуковая дорожка и субтитры"))
        badgeEpg.apply {
            isFocusable = false   // тоже только по фокусу с ♫ кнопкой ►
            isClickable = true
            contentDescription = L.t("Обновить телепрограмму")
            setOnClickListener { refreshEpgNow() }
        }
        btHudDesc.id = View.generateViewId(); btHudAudio.id = View.generateViewId(); badgeEpg.id = View.generateViewId()
        // Цепочка фокуса: Описание → ♫ → EPG (и назад).
        btHudDesc.nextFocusRightId = btHudAudio.id
        btHudAudio.nextFocusLeftId = btHudDesc.id
        btHudAudio.nextFocusRightId = badgeEpg.id
        badgeEpg.nextFocusLeftId = btHudAudio.id
        btHudDesc.setOnClickListener { expandOsd() }
        btHudAudio.setOnClickListener { showAudio() }
        hudBadges = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            for (b in listOf(badgeRes, badgeVCodec, badgeACodec, badgeBitrate, badgeFps, btHudDesc, btHudAudio, badgeEpg)) {
                addView(b, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) })
            }
        }
        val hudTitleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(hudT, LinearLayout.LayoutParams(0, -2, 1f))
            addView(hudBadges)
        }
        val hudRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(hudP, LinearLayout.LayoutParams(0, -2, 1f))
            addView(hudLeft, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(16) })
        }
        hudBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; visibility = View.GONE
            progressTintList = ColorStateList.valueOf(Theme.accent)
            progressBackgroundTintList = ColorStateList.valueOf(Theme.stroke)
            // полоса — основной элемент фокуса в OSD; подсветка фокуса меняет цвет и толщину
            isFocusable = true
            isFocusableInTouchMode = true
            onFocusChangeListener = View.OnFocusChangeListener { _, has -> styleHudBar(has) }
        }
        // описание передачи показывается не в плашке, а в отдельной панели над ней
        val hudCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(hudTitleRow); addView(hudRow)
            addView(hudBar, LinearLayout.LayoutParams(-1, dp(6)).apply { topMargin = dp(6); bottomMargin = dp(4) })
            addView(hudN)
        }
        hudBox.addView(hudCol, LinearLayout.LayoutParams(0, -2, 1f))
        val lp = FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)
        lp.setMargins(dp(20), 0, dp(20), dp(28))
        root.addView(hudBox, lp)
        // часы: создаём заранее, показываем только при включённой настройке и чистом экране
        clockView = TextView(this).apply {
            textSize = 18f
            setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = Glass.bg(0x66000000.toInt(), 0x88000000.toInt(), 12f)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            isFocusable = false; isClickable = false
            visibility = View.GONE
            text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        }
        root.addView(clockView, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            setMargins(dp(20), dp(16), 0, 0)
        })
    }

    /** Панель подробного описания передачи: появляется над плашкой канала, плашка остаётся на месте. */
    private fun buildOsdPanel() {
        osdTitle = TextView(this).apply {
            textSize = 20f; setTextColor(Theme.accent); maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        osdDesc = TextView(this).apply {
            textSize = 18f; setTextColor(Color.WHITE)
            setLineSpacing(dp(4).toFloat(), 1f)
        }
        osdScroll = ScrollView(this).apply {
            isFocusable = false
            isVerticalScrollBarEnabled = true
            addView(osdDesc)
        }
        osdHint = TextView(this).apply {
            textSize = 14f; setTextColor(Theme.gray); maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(12), 0, 0)
        }
        osdPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = osdBg(this)
            setPadding(dp(28), dp(16), dp(28), dp(16))
            visibility = View.GONE
            // нажатия «в пустоту» панель не перехватывает: кнопки пульта обрабатывает окно целиком
            isClickable = false
            isFocusable = false
            addView(osdTitle)
            addView(osdScroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })
            addView(osdHint)
        }
        val lp = FrameLayout.LayoutParams(-1, 0, Gravity.BOTTOM)
        lp.setMargins(dp(20), 0, dp(20), dp(28))
        root.addView(osdPanel, lp)
    }

    /** Панель перемотки архива: название передачи, полоса прогресса, время. */
    private fun buildSeek() {
        seekBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = osdBg(this)
            setPadding(dp(28), dp(16), dp(28), dp(16))
            visibility = View.GONE
        }
        seekT = TextView(this).apply { textSize = 18f; setTextColor(Theme.accent); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        seekBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(Theme.accent)
            progressBackgroundTintList = ColorStateList.valueOf(Theme.stroke)
        }
        seekL = TextView(this).apply { textSize = 16f; setTextColor(Color.WHITE) }
        seekR = TextView(this).apply { textSize = 16f; setTextColor(Theme.gray); gravity = Gravity.END }
        val times = LinearLayout(this).apply {
            addView(seekL, LinearLayout.LayoutParams(0, -2, 1f))
            addView(seekR, LinearLayout.LayoutParams(0, -2, 1f))
        }
        seekBox.addView(seekT)
        seekBox.addView(seekBar, LinearLayout.LayoutParams(-1, dp(10)).apply { topMargin = dp(8); bottomMargin = dp(6) })
        seekBox.addView(times)
        val lp = FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)
        lp.setMargins(dp(20), 0, dp(20), dp(28))
        root.addView(seekBox, lp)
    }

    private fun fmtT(ms: Long): String {
        val t = ms / 1000
        return String.format(Locale.US, "%d:%02d:%02d", t / 3600, t / 60 % 60, t % 60)
    }

    /** В архиве / при перемотке показываем тот же инфобар канала, а в его полосе — прогресс воспроизведения. */
    private fun showSeek() {
        if (arch == null) return
        seekBox.visibility = View.GONE
        if (hudBox.visibility == View.VISIBLE && !osdBig) {
            // плашка уже на экране — обновляем содержимое и продлеваем показ, не сбрасывая фокус
            fillHud()
            keepHudAlive()
        } else hud()
    }

    /** Полоса инфобара в архиве: позиция воспроизведения в передаче и время «позиция / длительность». */
    private fun updateHudProgress() {
        val a = arch ?: return
        val total = (a.e - a.s) * 1000
        // до prepare() позиция неизвестна (C.TIME_UNSET ≈ -9·10¹⁸): полоса и время не должны скакать
        if (total <= 0 || player.currentPosition < 0) return
        val pos = player.currentPosition.coerceIn(0L, total)
        hudBar.progress = (pos * 1000 / total).toInt(); hudBar.visibility = View.VISIBLE
        hudLeft.text = "⏪ " + fmtT(pos) + " / " + fmtT(total); hudLeft.visibility = View.VISIBLE
    }

    /** Перемотка в архиве на [d] мс с показом панели перемотки. */
    private fun seekArch(d: Long) {
        val a = arch ?: return
        val total = (a.e - a.s) * 1000
        val nowS = now()
        // Для идущей передачи архив заканчивается чуть раньше «сейчас» (запас от ещё не записанных сегментов)
        val playable = if (a.e > nowS) (Iptv.archiveEnd(a.s, a.e, nowS) - a.s) * 1000 else total
        // позиция неизвестна до prepare() (C.TIME_UNSET) — считаем от стартовой
        val from = if (player.currentPosition >= 0) player.currentPosition else startPos
        val raw = from + d
        // передача ещё идёт (перемотка прямого эфира): дошли до конца архива / до «сейчас» — возвращаемся в прямой эфир
        if (d > 0 && a.e > nowS && (raw >= playable - 2000 || raw >= (nowS - a.s) * 1000 - 5000)) {
            val c = arcOwner ?: cur
            if (c != null) { playChan(c); toast(L.t("Прямой эфир")); return }
        }
        val limit = maxOf(0L, minOf(total, playable) - 1000)
        val target = raw.coerceIn(0L, limit)
        player.seekTo(target)
        showSeek()
    }

    /** Долгое ← в прямом эфире: текущая передача включается из архива чуть раньше «сейчас»; дальше перематывает удержание. */
    private fun rewindLive(p: Prog) {
        val back = 30000L
        playArch(p, from = maxOf(0L, (now() - p.s) * 1000 - back), announce = false)
        showSeek()
    }

    /** Долгое ←: в прямом эфире включает текущую передачу из архива чуть раньше «сейчас»; в архиве — перематывает на 30 с назад. */
    private fun rewindProg(fromOsd: Boolean = false): Boolean {
        if (arch != null) { seekArch(-30000); return true }
        val c = cur ?: return false
        val p = nowProg(c) ?: return false
        if (p.e <= p.s) return false
        // без архива перематывать нечего — иначе playArch упал бы на пустом списке кандидатов
        if (Iptv.arcCandidates(c, p.s, p.e, ctype).isEmpty()) return false
        if (fromOsd) {
            // из OSD держим ←: длинное нажатие переходит в удержание развёрнутой перемотки
            osdLeftDown = false; osdLeftLongFired = true
        }
        rewindLive(p)
        return true
    }

    /**
     * Шаг перемотки с полосы OSD: [dir] -1 — назад, +1 — вперёд.
     * Короткое нажатие — 30 с; при удержании (повторные события) шаг растёт: 30 → 60 → 120 с.
     * В прямом эфире ← включает архив текущей передачи с позиции «сейчас − 30 с», → ничего не делает.
     */
    private fun osdSeek(dir: Int, e: KeyEvent) {
        keepHudAlive()
        val nowT = android.os.SystemClock.uptimeMillis()
        // повторы удержания — не чаще раза в 250 мс; первый шаг входа в архив тоже отмечаем,
        // иначе первый повтор сразу после переключения на архив шагнул бы ещё на 30 с
        if (e.repeatCount > 0 && nowT - lastOsdSeekAt < 250) return
        lastOsdSeekAt = nowT
        if (arch == null) {
            if (dir < 0 && !rewindProg()) toast(L.t("Архив этой передачи недоступен"))
            return
        }
        val hold = e.eventTime - e.downTime
        val sec = when {
            e.repeatCount == 0 || hold < 1500 -> 30L
            hold < 3500 -> 60L
            else -> 120L
        }
        seekArch(dir * sec * 1000L)
    }

    private fun buildToast() {
        toastTv = TextView(this).apply {
            textSize = 18f; setTextColor(Color.WHITE)
            background = if (Glass.on) Glass.frost(this, osdVeil()) else roundBg(Theme.toast)
            setPadding(dp(20), dp(10), dp(20), dp(10)); visibility = View.GONE
        }
        val lp = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        lp.topMargin = dp(24)
        root.addView(toastTv, lp)
        numTv = TextView(this).apply {
            textSize = 44f; setTextColor(Theme.accent)
            background = osdBg(this)
            setPadding(dp(28), dp(12), dp(28), dp(12)); visibility = View.GONE
        }
        val lpn = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END)
        lpn.topMargin = dp(24); lpn.rightMargin = dp(32)
        root.addView(numTv, lpn)
    }

    private fun lv(): ListView = ListView(this).apply {
        divider = null
        // При включённых «Анимациях iOS27» выделение рисует пластина LiquidGlass поверх списка —
        // собственный прямоугольный селектор ListView сделать невидимым (null нельзя: AbsListView
        // вылетает в setSelector), иначе под линзой остаётся матовая подложка.
        selector = if (LiquidGlass.enabled) android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT) else
            Glass.bg(Theme.selector, Glass.overWhite(Theme.selector, 0x38), 10f)
        isFocusable = true
        adapter = RowAdapter(this@MainActivity)
    }

    /** Панель справа или слева: заголовок и список под ним на всю ширину панели. */
    private fun panel(title: View, b: ListView, frac: Float, g: Int): LinearLayout {
        val p = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = panelBg()
            setPadding(dp(20), dp(20), dp(20), dp(20))
            visibility = View.GONE
        }
        p.addView(title)
        p.addView(b, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(p, FrameLayout.LayoutParams((resources.displayMetrics.widthPixels * frac).toInt(), -1, g))
        return p
    }

    private fun buildPanels() {
        grpList = lv(); chList = lv(); progList = lv()
        (chList.adapter as RowAdapter).icons = true
        chTitle = TextView(this).apply { textSize = 20f; maxLines = 2; text = L.t("Все каналы") }
        buildChPanel()
        // шапка архива: «Архив:» · значок канала · название канала, ниже — тип архива и число дней
        arPrefix = TextView(this).apply { text = L.t("Архив:"); textSize = 24f; setTextColor(Theme.gray) }
        arLogo = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; visibility = View.GONE }
        arTitle = TextView(this).apply {
            textSize = 24f; setTextColor(Color.WHITE); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        arInfo = TextView(this).apply { textSize = 14f; setTextColor(Theme.gray); maxLines = 2 }
        val arHead = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(10))
            addView(LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(arPrefix)
                addView(arLogo, LinearLayout.LayoutParams(dp(56), dp(40)).apply { leftMargin = dp(12) })
                addView(arTitle, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
            })
            addView(arInfo)
        }
        arPanel = panel(arHead, progList, panelFrac(), Gravity.END)

        // группы каналов: список свёрнут и разворачивается значком ☰ в левой полосе; OK — показать группу
        grpList.onItemClickListener = AdapterView.OnItemClickListener { _, _, pos, _ ->
            val r = ad(grpList).row(pos)
            if (r.tag == "src") selectSource(r.key) else selectGroup(r.key)
        }
        // удержание OK на группе — скрыть её (вернуть: Настройки → Группы каналов)
        grpList.onItemLongClickListener = AdapterView.OnItemLongClickListener { _, _, pos, _ ->
            val r = ad(grpList).row(pos)
            if (r.tag == "g") {
                toggleGroup(r.key)
                toast(L.f("Группа скрыта: {0}. Вернуть: Настройки → Группы каналов", groupName(r.key)))
                onGroupsChanged()
                grpList.setSelection(minOf(pos, ad(grpList).getCount() - 1))
            } else if (r.tag == "cat") {
                showCategoryMenu(r.key)
            } else if (r.tag == "src") {
                showSourceMenu(r.key)
            }
            true
        }
        chList.onFocusChangeListener = View.OnFocusChangeListener { _, has ->
            // при входе в список каналов курсор всегда на текущем (играющем) канале
            if (has) selectCurInChans()
        }
        chList.onItemClickListener = AdapterView.OnItemClickListener { _, _, pos, _ ->
            // Список мог обновиться между кликом и обработчиком — проверяем границы (в том числе pos >= 0).
            if (pos !in shown.indices) return@OnItemClickListener
            setZap(); playChan(shown[pos]); closePanels()
            if (findActive) finishFind()
        }
        // удержание OK на канале — в избранное / из избранного
        chList.onItemLongClickListener = AdapterView.OnItemLongClickListener { _, _, pos, _ ->
            if (pos in shown.indices) {
                val c = shown[pos]
                android.app.AlertDialog.Builder(this, R.style.GlassDialog)
                    .setTitle(c.name)
                    .setItems(arrayOf(if (isFav(c)) L.t("★ Убрать из избранного") else L.t("★ В избранное"), L.t("▣ Добавить в категорию"), L.t("⇅ Переместить (↑/↓)"), L.t("↺ Архив канала"))) { _, w ->
                        if (w == 0) favAt(pos) else if (w == 1) showCategoryPicker(c) else if (w == 2) startMove(pos) else { setZap(); playChan(c); closePanels(); openArch() }
                    }.show()
            }
            true
        }
        progList.onItemClickListener = AdapterView.OnItemClickListener { _, _, pos, _ ->
            val p = ad(progList).row(pos).tag as? Prog
            val c = guide ?: cur
            if (p != null && c != null) {
                val n = now()
                val eid = c.eid   // eid может измениться в фоне — фиксируем его на время обработчика
                when {
                    p.s > n -> {
                        // на будущую передачу — диалог «Напомнить / Автопереключение»;
                        // на синтетическую сетку без программы диалог не показываем
                        if (epg[eid].isNullOrEmpty()) toast(L.t("Для текущего канала нет программы передач"))
                        else futureProgDialog(c, p, fromGrid = false)
                    }
                    p.s <= n && n < p.e -> { playChan(c); closePanels() }
                    else -> { if (cur !== c) cur = c; playArch(p); closePanels() }
                }
            }
        }
    }

    /** Фон поля ввода: стекло с подсветкой в фокусе; [stroke] не используется — кромку даёт стекло. */
    @Suppress("UNUSED_PARAMETER")
    private fun focusBg(normal: Int, stroke: Int, fill: Int): android.graphics.drawable.Drawable = Glass.bg(normal, fill, 12f)

    /**
     * Цвет текста в фокусе. При включённых «Анимациях tvOS» поверх кнопки лежит тёмная пластина:
     * она затемняет акцентную заливку, поэтому текст остаётся белым — иначе тёмное на потемневшем не читается.
     * Без пластины (tvOS выключен) — тёмный текст на яркой акцентной кнопке, как раньше.
     */
    private fun focusInk(): Int = if (LiquidGlass.enabled) Color.WHITE else Theme.onAccent

    /**
     * Заливка кнопки в фокусе. При включённых «Анимациях tvOS» выделяет сама стеклянная пластина,
     * поэтому фон остаётся тёмным стеклом — на нём белый текст читается. Без пластины — яркий акцент
     * с тёмным текстом (как в оформлении без tvOS).
     */
    private fun focusFill(): Int =
        if (LiquidGlass.enabled) Glass.overWhite(Theme.btn, 0x34) else Theme.accent

    /** Кнопка для ТВ: стекло; в фокусе — стеклянная пластина (tvOS) или акцентная заливка. */
    private fun tvButton(t: String): Button = Button(this).apply {
        text = t; textSize = 18f; isAllCaps = false
        stateListAnimator = null
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        minHeight = dp(52); minimumHeight = dp(52)
        setPadding(dp(18), dp(8), dp(18), dp(8))
        setTextColor(ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_pressed), intArrayOf()),
            intArrayOf(focusInk(), focusInk(), Color.WHITE)))
        // стекло: обычное — тёмное с тонкой кромкой, в фокусе — светлая кромка (пластина tvOS) или акцент
        background = Glass.bg(Theme.btn, focusFill(), 8f)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
    }

    /**
     * Кнопка в стиле [tvButton], но с иконкой слева от надписи. Возвращает LinearLayout (фокусируемый).
     */
    private fun tvButtonWithIcon(t: String, iconRes: Int): LinearLayout {
        val b = tvButton("")
        val text = TextView(this).apply {
            text = t; textSize = 16f; isAllCaps = false
            setTextColor(ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_pressed), intArrayOf()),
                intArrayOf(focusInk(), focusInk(), Color.WHITE)))
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val ic = ImageView(this).apply {
            setImageResource(iconRes)
            setColorFilter(Theme.sub, android.graphics.PorterDuff.Mode.SRC_IN)
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(10) }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true; isClickable = true
            stateListAnimator = null
            minimumHeight = dp(52)
            setPadding(dp(18), dp(8), dp(18), dp(8))
            background = b.background
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
            addView(ic); addView(text)
        }
    }

    /** Обновить надпись и иконку кнопки привязки по текущему состоянию. */
    private fun updateLinkButton() {
        if (!::btLinkSite.isInitialized) return
        val linked = prefs.getString("devlinked", "")?.isNotEmpty() == true
        linkLabel?.text = if (linked) L.t("Подключено к сайту") else L.t("Привязать устройство к сайту")
        linkIcon?.setImageResource(if (linked) R.drawable.ic_link_on else R.drawable.ic_link_off)
        linkIcon?.setColorFilter(if (linked) Theme.LINK_OK else Theme.sub, android.graphics.PorterDuff.Mode.SRC_IN)
    }

    /** Левая панель: тонкая полоса значков и справа — группы (свёрнуты) и список каналов. */
    private fun buildChPanel() {
        val w = resources.displayMetrics.widthPixels
        railUpd = railBtn(R.drawable.ic_rail_update, L.t("Обновление"), Theme.Rail.UPDATE) { updates.promptInstall() }
        railSet = railBtn(R.drawable.ic_rail_settings, L.t("Настройки"), Theme.Rail.SETTINGS) { openSetup() }
        railArc = railBtn(R.drawable.ic_rail_archive, L.t("Архив"), Theme.Rail.ARCHIVE) { if (cur != null) openArch() else toast(L.t("Сначала выберите канал")) }
        railHist = railBtn(R.drawable.ic_rail_history, L.t("История просмотра"), Theme.Rail.HISTORY) { selectGroup(G_HIST) }
        railHist.setOnLongClickListener {
            showHistoryClear()
            true
        }
        railGuide = railBtn(R.drawable.ic_rail_guide, L.t("Телепрограмма всех каналов"), Theme.Rail.GUIDE) { openEpgAll() }
        railFav = railBtn(R.drawable.ic_rail_favorite, L.t("Избранное"), Theme.Rail.FAVORITE) { selectGroup(G_FAV) }
        railFind = railBtn(R.drawable.ic_rail_find, L.t("Поиск каналов"), Theme.Rail.FIND) { openFind() }
        railGrp = railBtn(R.drawable.ic_rail_groups, L.t("Группы каналов"), Theme.Rail.GROUPS) { toggleGroupsOpen() }
        rail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Theme.deep)
            setPadding(dp(2), dp(16), dp(2), dp(16))
            addView(railUpd); addView(railSet); addView(railArc); addView(railHist); addView(railGuide); addView(railFav); addView(railFind)
            for (b in categoryRail) addView(b)
            addView(railGrp)
        }
        rebuildCategoryRail()
        chTitle.setTextColor(Color.WHITE); chTitle.setPadding(0, 0, 0, dp(10))
        // поле поиска: живёт над заголовком списка и появляется только в режиме поиска
        etFind = EditText(this).apply {
            setSingleLine()
            hint = L.t("Введите название канала")
            textSize = 20f
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF667780.toInt())
            background = focusBg(Theme.field, Theme.stroke, Theme.fieldFocus)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnFocusChangeListener { _, has -> if (has) setRailHint(null) }
            setOnEditorActionListener { _, _, _ ->
                hideKeyboard()
                if (shown.isNotEmpty()) chList.requestFocus()
                true
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (!findActive) return
                    query = s?.toString()?.trim() ?: ""
                    ui.removeCallbacks(findRun)
                    ui.postDelayed(findRun, 120)
                }
            })
        }
        findBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(10))
            addView(etFind, LinearLayout.LayoutParams(-1, -2))
        }
        val lists = LinearLayout(this).apply {
            // при развёрнутых группах список каналов довольно узкий: панель больше не расширяется (половина экрана,
            // как и архив), поэтому группы занимают около трети ширины панели
            addView(grpList, LinearLayout.LayoutParams(0, -1, 1.4f))
            addView(chList, LinearLayout.LayoutParams(0, -1, 2.6f))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(20), dp(12), dp(20))
            addView(findBar)
            addView(chTitle)
            addView(lists, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        chPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(panelColor())
            visibility = View.GONE
            // Полоса прокручивается: при большом числе групп все кнопки остаются доступны.
            addView(android.widget.ScrollView(this@MainActivity).apply {
                isFocusable = false
                addView(rail, android.widget.FrameLayout.LayoutParams(dp(60), -2))
                setHorizontalScrollBarEnabled(false)
                setVerticalScrollBarEnabled(false)
            }, LinearLayout.LayoutParams(dp(60), -1))
            addView(content, LinearLayout.LayoutParams(0, -1, 1f))
        }
        root.addView(chPanel, FrameLayout.LayoutParams((w * (1f - panelFrac())).toInt(), -1, Gravity.START))
        setGroupsOpen(false)
        refreshTitle()   // пустой список при запуске: в заголовке «Загрузка каналов…»
    }

    /**
     * Значок левой полосы: нейтральная плашка и векторная иконка почти на всю плашку, строго по центру.
     * Все иконки одного кегля, слегка подсвечены цветом; подпись в заголовке списка в фокусе.
     */
    private fun railBtn(iconRes: Int, hint: String, color: Int, onClick: () -> Unit): ImageView = ImageView(this).apply {
        isFocusable = true; isClickable = true
        contentDescription = hint
        tag = color   // цвет подсветки иконки читается в styleRail()
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this@MainActivity, iconRes)?.mutate())
        layoutParams = LinearLayout.LayoutParams(dp(54), dp(54)).apply { topMargin = dp(8) }
        setOnClickListener { onClick() }
        onFocusChangeListener = View.OnFocusChangeListener { _, has ->
            if (has) setRailHint(hint) else if (!railFocused()) setRailHint(null)
            styleRail(this, false)
        }
    }

    private fun railFocused() = (listOf(railUpd, railSet, railArc, railHist, railGuide, railFav, railFind, railGrp) + categoryRail).any { it.isFocused }

    private fun setRailHint(t: String?) { railHintText = t; refreshTitle() }

    /** Заголовок списка каналов: просто название группы; у выбранного значка полосы — его название. */
    /** Название группы для показа: служебные группы и «Без группы» переводятся, группы из плейлиста остаются как есть. */
    /* ---------- источники в списке групп ---------- */
    /** Ключ источника из ключа выбора «src:<ключ>[\u0001<группа>]». null — это не источник. */
    private fun srcSel(g: String): String? =
        if (g.startsWith(SRC_PREFIX)) g.removePrefix(SRC_PREFIX).substringBefore(SRC_SEP) else null

    /** Группа внутри источника (пусто — все каналы источника). */
    private fun srcGrp(g: String): String = if (g.startsWith(SRC_PREFIX)) g.substringAfter(SRC_SEP, "") else ""

    /** Ключ скрытой группы: при нескольких источниках — «источник\u0001группа», иначе просто название. */
    private fun hideKey(src: String, group: String): String = if (multiSrc && src.isNotEmpty()) src + SRC_SEP + group else group

    /** Ключ скрытия для выбранного пункта списка групп. */
    private fun hideKeyOf(g: String): String {
        val sk = srcSel(g) ?: return g
        val gr = srcGrp(g)
        return if (gr.isEmpty()) g else hideKey(sk, gr)
    }

    /** Скрыт ли выбранный пункт (группа источника или обычная группа). */
    private fun isHiddenKey(g: String): Boolean = hideKeyOf(g) in hiddenGroups

    /** Скрыт ли канал (его группа или весь источник скрыт в настройках). */
    private fun isHiddenChannel(c: Channel): Boolean =
        hideKey(c.src, c.group) in hiddenGroups || c.group in hiddenGroups ||
            (c.src.isNotEmpty() && (SRC_PREFIX + c.src) in hiddenGroups)

    /** Существует ли ещё выбранная группа: источник и группа есть в текущем списке. */
    private fun validGroup(g: String): Boolean {
        val sk = srcSel(g)
        if (sk != null) {
            if (sources.none { it.key == sk }) return false
            val gr = srcGrp(g)
            return gr.isEmpty() || chans.any { it.src == sk && it.group == gr }
        }
        return g in groups || g in categories.names()
    }

    /** Нажатие на источник: раскрывает его и показывает все его каналы. */
    private fun selectSource(g: String) {
        srcSel(g)?.let { srcOpen.add(it) }
        selectGroup(g)
    }

    private fun groupName(g: String): String {
        val sk = srcSel(g)
        if (sk != null) {
            val s = sources.firstOrNull { it.key == sk }?.name ?: sk
            val gr = srcGrp(g)
            return if (gr.isEmpty()) s else s + " · " + gr
        }
        return if (g == G_ALL || g == G_FAV || g == G_HIST || g == G_FIND || g == G_LOADING || g == "Без группы") L.t(g) else g
    }

    private fun refreshTitle() {
        if (!::chTitle.isInitialized) return
        val head = when (grp) {
            // плейлист задан, но каналов ещё нет — идёт первая загрузка
            G_ALL -> if (chans.isEmpty() && !(prefs.getString("pl", "") ?: "").isEmpty()) L.t(G_LOADING) else L.t("Все каналы")
            G_FIND -> if (query.isEmpty()) L.t("Поиск каналов") else L.f("Поиск «{0}» · {1}", query, shown.size)
            else -> groupName(grp)
        }
        chTitle.text = railHintText ?: head
    }

    /** Обновляет вид значков: значок «Обновление» виден только при найденной новой версии, у выбранного режима — рамка. */
    private fun refreshRail() {
        if (!::railGrp.isInitialized || !::updates.isInitialized) return
        railUpd.visibility = if (updates.available != null) View.VISIBLE else View.GONE
        styleRail(railUpd, false, true)
        styleRail(railSet, false)
        styleRail(railArc, false)
        styleRail(railHist, grp == G_HIST)
        styleRail(railFav, grp == G_FAV)
        styleRail(railFind, findActive)
        categoryRail.forEachIndexed { i, v -> styleRail(v, categories.names().getOrNull(i) == grp) }
        styleRail(railGrp, groupsOpen || grp != G_FAV)
        styleRail(railGuide, epgAllOpen)
    }

    /** Показывает пользовательские категории отдельными кнопками сразу под «Избранное». */
    private fun rebuildCategoryRail() {
        if (!::rail.isInitialized) return
        // Удаляем только свои кнопки категорий по ссылкам: удаление по индексу ранее срезало
        // значок «Поиск каналов», оказавшийся на этом месте после добавления «Телепрограммы».
        categoryRail.forEach { rail.removeView(it) }
        categoryRail.clear()
        val names = categories.names().filter { it !in hiddenGroups }
        names.forEach { name ->
            categoryRail += railBtn(R.drawable.ic_rail_category, name, Theme.Rail.CATEGORY) { selectGroup(name) }
        }
        // Категории идут перед кнопкой «Группы каналов», не затрагивая остальные значки.
        val at = if (::railGrp.isInitialized) rail.indexOfChild(railGrp).takeIf { it >= 0 } ?: rail.childCount else rail.childCount
        categoryRail.forEachIndexed { i, button -> rail.addView(button, at + i) }
        refreshRail()
    }

    private fun styleRail(v: ImageView, active: Boolean, special: Boolean = false) {
        // нейтральная плашка: в фокусе и у активного пункта — чуть светлее
        val normal = if (active) Glass.overWhite(Theme.btn, 0x24) else Theme.btn
        v.background = Glass.bg(normal, focusFill(), 12f)
        // иконка почти на всю плашку, строго по центру (размер задан в vector drawable)
        // по умолчанию — однотонная белая; цветной становится только в фокусе
        val color = v.tag as? Int ?: Color.WHITE
        val iconColor = if (v.isFocused) color else if (active) Theme.accent else Color.WHITE
        v.drawable?.setColorFilter(iconColor, android.graphics.PorterDuff.Mode.SRC_IN)
    }

    /** Ширина панели (список каналов и архив) — постоянная половина экрана. */
    private fun panelFrac() = 0.5f

    /**
     * Список каналов и архив всегда одной ширины — половина экрана, при любом режиме (с развёрнутыми
     * и со свёрнутыми группами). Вместе они закрывают экран без промежутка.
     * Панель архива создаётся позже списка каналов, а setGroupsOpen(false) вызывается уже в buildChPanel():
     * пока arPanel не создан, подгонять нечего.
     */
    private fun fitArchPanel() {
        if (!::arPanel.isInitialized || !::chPanel.isInitialized) return
        val total = resources.displayMetrics.widthPixels
        val lp = chPanel.layoutParams
        lp.width = (total * (1f - panelFrac())).toInt()
        chPanel.layoutParams = lp
        val al = arPanel.layoutParams
        al.width = (total * panelFrac()).toInt()
        arPanel.layoutParams = al
    }

    /** Разворачивает / сворачивает список групп. Ширина панели не меняется: группы помещаются внутри той же половины экрана. */
    private fun setGroupsOpen(on: Boolean) {
        groupsOpen = on
        grpList.visibility = if (on) View.VISIBLE else View.GONE
        refreshRail()
    }

    private fun toggleGroupsOpen() {
        // из поиска ☰ сразу показывает группы, а не прячет их обратно
        if (findActive) {
            closeFind()
            if (groupsOpen) return
        }
        if (groupsOpen) { setGroupsOpen(false); railGrp.requestFocus(); return }
        val rows = groupRows()
        ad(grpList).active = grp
        ad(grpList).set(rows)
        setGroupsOpen(true)
        grpList.setSelection(rows.indexOfFirst { it.key == grp }.coerceAtLeast(0))
        grpList.requestFocus()
    }

    /** Показывает каналы группы [g] (в том числе избранное), сворачивает список групп и переводит фокус на каналы. */
    private fun selectGroup(g: String) {
        if (findActive) closeFind()
        grp = g
        prefs.edit().putString("lgrp", g).apply()
        setGroupsOpen(false)
        ad(grpList).active = g
        ad(grpList).notifyDataSetChanged()
        renderChans()
        refreshRail()
        if (shown.isEmpty()) {
            toast(when (g) {
                G_FAV -> L.t("Избранное пусто. Удерживайте OK на канале")
                G_HIST -> L.t("История пуста")
                else -> L.t("В группе нет каналов")
            })
            (if (g == G_FAV) railFav else if (g == G_HIST) railHist else railGrp).requestFocus()
        } else {
            // выделение — на текущем канале, если он в этой группе, иначе на первом
            val i = curInShown()
            chList.setSelection(if (i >= 0) i else 0)
            chList.requestFocus()
        }
    }

    /** Долгое нажатие на значок истории: спросить и очистить список просмотренных каналов. */
    private fun showHistoryClear() {
        if (history.isEmpty()) { toast(L.t("История пуста")); return }
        showOverlayDialog(L.t("История просмотра"), TextView(this).apply {
            text = L.t("Очистить историю просмотра?")
            textSize = 18f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setPadding(dp(12), dp(16), dp(12), dp(16))
        }, 0, true,
            L.t("Очистить") to {
                history.clear()
                prefs.edit().putString("hist", "").apply()
                if (grp == G_HIST) { renderChans(); chTitle.text = L.t("История пуста") }
                toast(L.t("История очищена"))
                closeAppDlg()
            },
            L.t("Отмена") to { closeAppDlg() })
    }
    /** Показ или скрытие группы изменилось: обновляем список групп, каналы и значки. */
    private fun onGroupsChanged() {
        zapGrp?.let { if (isHiddenKey(it)) zapGrp = null }
        ad(grpList).set(groupRows())
        renderChans()
        refreshRail()
    }

    /** Цвет подложки панелей: тёмно-серый с непрозрачностью [panelDim] %. */
    private fun panelColor(): Int = (((panelDim * 255 + 50) / 100) shl 24) or Theme.panel

    private fun dimLabel() = L.f("Затемнение подложки списков: {0}%  (◄ ► ±5)", panelDim)

    /** Меняет затемнение сразу для всех панелей и сохраняет значение. */
    private fun setDim(v: Int) {
        panelDim = v.coerceIn(DIM_MIN, 100)
        prefs.edit().putInt("dim", panelDim).apply()
        for (p in listOf(chPanel, arPanel)) p.background = panelBg()
        btDim.text = dimLabel()
    }

    private fun cardBg(): android.graphics.drawable.Drawable = Glass.bg(Theme.card, Glass.overWhite(Theme.card, 0x38), 14f)

    /** Логотип NOXIS IPTV для окна настроек: фон прозрачный, фокус не перехватывает. */
    private fun logoView(w: Int, h: Int) = ImageView(this).apply {
        setImageResource(R.drawable.logo_noxis)
        scaleType = ImageView.ScaleType.FIT_CENTER
        isFocusable = false; isClickable = false
        contentDescription = null
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = LinearLayout.LayoutParams(dp(w), dp(h))
    }

    private fun buildSetup() {
        val gray = Theme.gray
        fun field(h: String) = EditText(this).apply {
            setTextColor(Color.WHITE); setHintTextColor(0xFF667780.toInt()); hint = h; textSize = 15f
            setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            background = focusBg(Theme.field, Theme.stroke, Theme.fieldFocus)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            // Пульт: поле должно получать фокус и открывать экранную клавиатуру (на ТВ она не появляется сама).
            isFocusable = true; isFocusableInTouchMode = true; isClickable = true
            onFocusChangeListener = View.OnFocusChangeListener { v, has ->
                if (!has) hideKeyboardFor(v)
            }
            setOnClickListener { showKeyboard(this) }
            setOnKeyListener { v, k, e ->
                if (e.action == KeyEvent.ACTION_DOWN &&
                    (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                    showKeyboard(v); true
                } else false
            }
        }
        fun label(t: String) = TextView(this).apply {
            text = t; textSize = 12f; setTextColor(gray); setPadding(dp(2), dp(8), 0, dp(3))
        }
        // компактная кнопка: ниже и мельче стандартной
        fun small(b: Button): Button = b.apply {
            textSize = 16f; minHeight = dp(44); minimumHeight = dp(44)
            setPadding(dp(14), dp(4), dp(14), dp(4))
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(6)
        }
        fun gap() = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(14)).apply { topMargin = dp(14) }
        }

        etPl = field("http://…/playlist.m3u")
        etEpg = field(L.t("пусто = встроенный по умолчанию (epgx.net)"))

        // ----- Источник -----
        tvSrv = small(tvButton("")).apply {
            textSize = 16f
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setOnClickListener { showPlaylistsDialog() }
        }
        // Вторая кнопка: одна форма — ссылка, файл с устройства и программа передач.
        btAddPlaylist = small(tvButton(L.t("Добавить плейлист"))).apply {
            setOnClickListener { showAddPlaylistDialog() }
        }
        // Ниже — обновление текущего плейлиста по ссылке: сервер опрашивается заново,
        // старый список заменяется свежим (кэш не подставляется).
        btRefreshPlaylist = small(tvButton(L.t("Обновить плейлист"))).apply {
            setOnClickListener { refreshCurrentPlaylist() }
        }
        // Третья кнопка: привязка телевизора к сайту (бывшая «Добавить по коду»).
        btLinkSite = tvButtonWithIcon(L.t("Привязать устройство к сайту"), R.drawable.ic_link_off).apply {
            setOnClickListener { showCodeDialog() }
        }
        linkIcon = btLinkSite.getChildAt(0) as ImageView
        linkLabel = btLinkSite.getChildAt(1) as TextView
        updateLinkButton()
        // яркая кнопка: сразу подключает открытый плейлист публичных каналов
        btOpenPlaylist = small(tvButton(L.t("Добавить открытый плейлист"))).apply {
            textSize = 17f
            setTextColor(ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
                intArrayOf(Theme.onAccent, Theme.onAccent)))
            background = Glass.bg(Theme.accent, focusFill(), 8f)
            setOnClickListener { addOpenPlaylist() }
        }
        tvStat = TextView(this).apply { textSize = 13f; setTextColor(gray); setPadding(dp(2), dp(4), 0, 0) }
        tvLink = TextView(this).apply { textSize = 13f; setTextColor(gray); setPadding(dp(2), dp(2), 0, 0) }
        btEpg = small(tvButton(L.t("Обновить программу передач"))).apply {
            setOnClickListener {
                if (chans.isEmpty()) { toast(L.t("Сначала загрузите плейлист")) } else {
                    toast(L.t("Загрузка программы передач…"))
                    epgStatus = L.t("загрузка…")
                    refreshEpgStat()
                    val tzv = tzMin()
                    prefs.edit().putString("epg", etEpg.text.toString().trim()).putInt("tzm", tzv).apply()
                    persistEpgFields()
                    pushDeviceAsync()
                    val cs = chans; val g = loadGen.get()
                    Thread { loadEpgNow(cs, plEpgUrl, true, tzv, g) }.start()
                }
            }
        }
        btEpgPlaylists = small(tvButton("")).apply {
            setOnClickListener { showEpgPlaylistsDialog() }
        }
        btEpgProfile = small(tvButton("")).apply {
            setOnClickListener {
                val ps = EpgProfile.values()
                val names = listOf(
                    L.t("Экономный (для слабых боксов)"),
                    L.t("Обычный"),
                    L.t("Полный (для мощных боксов)"))
                showChoice(L.t("Загрузка программы передач"), names, ps.indexOf(EpgProfile.current(prefs))) { w ->
                    EpgProfile.save(prefs, ps[w]); text = epgProfileLabel()
                    toast(L.t("Профиль программы сохранён. Нажмите «Обновить программу передач»"))
                }
            }
        }
        btEpgReset = small(tvButton(L.t("Сбросить кэш программы"))).apply {
            setOnClickListener {
                toast(L.t("Сброс кэша…"))
                // Удаление файлов и запись настроек — на фоновом потоке: на медленном диске
                // синхронный IO в UI ведёт к ANR. В UI только обновление состояния.
                Thread {
                    try {
                        java.io.File(filesDir, "epg.bin").delete()
                        java.io.File(filesDir, "epg.bin.tmp").delete()
                        java.io.File(filesDir, "epg.cache").delete()
                        java.io.File(filesDir, "epg.cache.tmp").delete()
                        // Новые файлы — по хэшу адреса (каждый плейлист со своим XMLTV).
                        filesDir.listFiles { _, n -> n.startsWith("epg_") && (n.endsWith(".bin") || n.endsWith(".cache") || n.endsWith(".tmp")) }
                            ?.forEach { it.delete() }
                        prefs.edit().remove("epgsrc").remove("epgtime").apply()
                        runOnUiThread {
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            epgUpdatedAt = 0L; epg = emptyMap(); Session.epg = emptyMap()
                            epgStatus = L.t("кэш сброшен — обновите программу")
                            refreshEpgStat()
                            toast(L.t("Кэш программы сброшен"))
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            toast(L.t("Не удалось сбросить кэш"))
                        }
                    }
                }.start()
            }
        }
        // Тип архива по умолчанию: кнопка живой во вкладке «Телепрограмма», под «Режимом загрузки»
        btType = small(tvButton("")).apply {
            setOnClickListener {
                showChoice(L.t("Тип архива по умолчанию"), types.map { L.t(typeNames[it].orEmpty()) }, types.indexOf(ctype)) {
                    ctype = types[it]; prefs.edit().putString("ct", ctype).apply(); text = typeLabel()
                }
            }
        }
        // «Программа передач»: пары «ссылка + пояс» для каждого плейлиста, затем общий адрес-запасной.
        // Поля создаются отдельной функцией: список плейлистов меняется во время работы приложения.
        epgBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Явный порядок фокуса пультом внутри вкладки «Телепрограмма»:
        // иначе стандартный focusSearch перескакивает field() с шести полей.
        etEpg.id = View.generateViewId()
        btEpgProfile.id = View.generateViewId(); btType.id = View.generateViewId()
        btEpg.id = View.generateViewId(); btEpgReset.id = View.generateViewId()
        btEpgProfile.nextFocusDownId = btType.id
        btType.nextFocusUpId = btEpgProfile.id
        btType.nextFocusDownId = btEpg.id
        btEpg.nextFocusUpId = btType.id
        btEpg.nextFocusDownId = btEpgReset.id
        btEpgReset.nextFocusUpId = btEpg.id
        // ----- Воспроизведение -----
        val btSound = small(tvButton(L.t("♫ Звук, субтитры, формат"))).apply { setOnClickListener { openPlayerOptions() } }
        btOk = small(tvButton("")).apply {
            setOnClickListener {
                val opts = listOf(L.t("список каналов"), L.t("инфобар канала (повторное OK — описание передачи)"))
                showChoice(L.t("OK при просмотре"), opts, if (okInfo()) 1 else 0) {
                    prefs.edit().putString("okact", if (it == 1) "info" else "list").apply(); text = okLabel()
                }
            }
        }
        btZap = small(tvButton("")).apply {
            setOnClickListener {
                val opts = listOf(L.t("по выбранному списку (группа, избранное)"), L.t("по всем каналам, по порядку номеров"))
                showChoice(L.t("Листать ↑/↓"), opts, if (zapByList()) 0 else 1) {
                    prefs.edit().putString("zapm", if (it == 0) "list" else "all").apply(); text = zapLabel()
                }
            }
        }

        btWrap = small(tvButton(wrapLabel())).apply {
            setOnClickListener {
                val opts = listOf(L.t("Нет"), L.t("Да"))
                showChoice(L.t("Прокрутка списка каналов"), opts, if (zapWrap()) 1 else 0) {
                    prefs.edit().putBoolean("zapwrap", it == 1).apply(); text = wrapLabel()
                }
            }
        }
        // ----- Список каналов -----
        btSort = small(tvButton("")).apply {
            setOnClickListener {
                val labels = sorts.map { L.f("Порядок каналов: {0}", L.t(sortNames[it].orEmpty())) }
                showChoice(L.t("Порядок каналов"), labels, sorts.indexOf(sortMode)) { setSort(sorts[it]) }
            }
        }
        btStart = small(tvButton("")).apply {
            setOnClickListener {
                val modes = listOf("fav", "all", "last")
                val labels = listOf(L.t("★ Избранное"), L.t("Все каналы"), L.t("последнюю группу"))
                val st = prefs.getString("start", "fav")
                showChoice(L.t("При запуске открывать"), labels, modes.indexOf(st)) {
                    prefs.edit().putString("start", modes[it]).apply(); text = startLabel()
                }
            }
        }
        btOpenMode = small(tvButton("")).apply {
            setOnClickListener {
                val opts = listOf(L.t("каналы"), L.t("группы"))
                showChoice(L.t("При открытии списка"), opts, if (openMode() == "groups") 1 else 0) {
                    prefs.edit().putString("openmode", if (it == 1) "groups" else "chan").apply(); text = openModeLabel()
                }
            }
        }

        // ----- Оформление: всё применяется сразу, перезагрузки нет -----
        btTheme = small(tvButton("")).apply { setOnClickListener { chooseTheme() } }
        btLang = small(tvButton("")).apply { setOnClickListener { chooseLang() } }
        // размер шрифта: окно выбора значения (70–160, шаг 10)
        btFont = small(tvButton("")).apply {
            setOnClickListener {
                val vals = (70..160 step 10).toList()
                val labels = vals.map { L.f("Размер шрифта: {0}%", it) }
                showChoice(L.t("Размер шрифта списков"), labels, vals.indexOf(fontPct).coerceAtLeast(0)) { setFont(vals[it]) }
            }
        }
        // затемнение подложки: окно выбора значения (30–100, шаг 5)
        btDim = small(tvButton("")).apply {
            setOnClickListener {
                val vals = (DIM_MIN..100 step 5).toList()
                val labels = vals.map { L.f("Затемнение: {0}%", it) }
                showChoice(L.t("Затемнение подложки списков"), labels, vals.indexOf(panelDim).coerceAtLeast(0)) { setDim(vals[it]) }
            }
        }
        // ----- Обновление (кнопка переносится в «О программе») -----
        btUpd = small(tvButton(L.t("Проверить обновления"))).apply { setOnClickListener { updates.check(true) } }
        tvUpdStat = TextView(this).apply { textSize = 13f; setTextColor(gray); setPadding(dp(2), dp(8), 0, 0) }

        // ----- Стекло: экран пересоздаётся, чтобы фоны и анимации перестроились -----
        btGlass = small(tvButton(glassLabel())).apply {
            setOnClickListener { chooseGlass() }
        }
        btTvos = small(tvButton(tvosLabel())).apply {
            setOnClickListener { chooseTvos() }
        }
        btClock = small(tvButton(clockLabel())).apply {
            setOnClickListener { chooseClock() }
        }

        // ----- Группы каналов: нажатие — показать / скрыть -----
        groupsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tvGroupsInfo = TextView(this).apply { textSize = 13f; setTextColor(gray); setPadding(dp(2), dp(8), 0, dp(2)) }
        btShowAllGroups = small(tvButton(L.t("Показать все группы"))).apply {
            gravity = Gravity.CENTER
            setOnClickListener {
                hiddenGroups.clear()
                onGroupsChanged()
                renderGroupsCard(if (groups.isEmpty()) -1 else 0)
            }
        }

        // ----- Кнопки пульта: OK / ► — следующее действие, ◄ — предыдущее -----
        val keyInfo = TextView(this).apply {
            text = L.t("Назначение кнопок при просмотре эфира. OK или ► — следующее действие, ◄ — предыдущее. ") +
                L.t("Стрелки джойстика переназначаются только при просмотре эфира. Короткое OK, «Назад» и цифры не меняются; в списках и меню кнопки работают как раньше.")
            textSize = 13f; setTextColor(gray); setPadding(dp(2), dp(4), 0, dp(4))
        }
        val allActions = KeyAction.values().map { L.t(it.label) }
        for (kb in KeyMap.buttons) {
            val b = small(tvButton(keyLabel(kb))).apply {
                setOnClickListener {
                    val cur = KeyAction.values().indexOf(keyAction(kb.code))
                    showChoice(L.t(kb.name), allActions, cur) { w ->
                        setKeyAction(kb, KeyAction.values()[w]); text = keyLabel(kb)
                    }
                }
            }
            keyBtns.add(b)
        }
        for (kb in KeyMap.longButtons) {
            val b = small(tvButton(longLabel(kb))).apply {
                setOnClickListener {
                    val cur = KeyAction.values().indexOf(longAction(kb.code))
                    showChoice(L.t(kb.name), allActions, cur) { w ->
                        setLongAction(kb, KeyAction.values()[w]); text = longLabel(kb)
                    }
                }
            }
            keyBtnsLong.add(b)
        }
        val btKeyReset = small(tvButton(L.t("Сбросить на стандартные"))).apply {
            gravity = Gravity.CENTER
            setOnClickListener {
                val ed = prefs.edit()
                for (kb in KeyMap.buttons) ed.remove(KeyMap.PREF + kb.code)
                for (kb in KeyMap.longButtons) ed.remove(KeyMap.LONG_PREF + kb.code)
                ed.apply()
                refreshKeyButtons()
                toast(L.t("Кнопки пульта сброшены"))
            }
        }

        // ----- Резервная копия: настройки в файл и обратно -----
        val btBackup = small(tvButton(L.t("⤓ Сохранить настройки в файл"))).apply { setOnClickListener { exportSettings() } }
        val btRestore = small(tvButton(L.t("⤒ Восстановить настройки из файла…"))).apply { setOnClickListener { importSettings() } }
        val tvBackupInfo = TextView(this).apply {
            text = L.t("В файл попадают применённые настройки: сервер и ссылки, оформление, порядок каналов, избранное, скрытые группы, ") +
                L.t("кнопки пульта, история. Плейлист из файла и servers.txt не входят. В ссылках бывают логины и ключи — не публикуйте файл.")
            textSize = 13f; setTextColor(gray); setPadding(dp(2), dp(8), 0, dp(2))
        }

        // ----- Облако: копия на сервере и восстановление по коду -----
        val btCloudSave = small(tvButton(L.t("☁ Сохранить в облако"))).apply { setOnClickListener { cloudSave() } }
        val btCloudRestore = small(tvButton(L.t("☁ Восстановить по коду…"))).apply { setOnClickListener { cloudRestore() } }
        val tvCloudInfo = TextView(this).apply {
            text = L.t("В облако уходят те же настройки, что и в файл. После сохранения покажется код из 6 символов — по нему настройки восстанавливаются на другом устройстве. Код сообщайте только тем, кому доверяете: в ссылках бывают логины и ключи.")
            textSize = 13f; setTextColor(gray); setPadding(dp(2), dp(8), 0, dp(2))
        }

        // ----- О программе: changelog (свёрнутый) + кнопка обновления + инфо -----
        val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        val build = try { Updater.installedCode(this) } catch (e: Exception) { 0L }
        val tvVersion = TextView(this).apply {
            text = getString(R.string.app_name) + " · v$ver · ${L.t("сборка")} $build"; textSize = 13f; setTextColor(gray); setPadding(dp(2), dp(4), 0, dp(4))
        }
        val tvChanges = TextView(this).apply {
            text = getString(R.string.about_changes); textSize = 13f; setTextColor(gray); setPadding(dp(2), dp(4), 0, dp(4)); visibility = View.GONE
        }
        val btChanges = small(tvButton(L.t("▸ Что нового в версии $ver"))).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setOnClickListener {
                val open = tvChanges.visibility != View.VISIBLE
                tvChanges.visibility = if (open) View.VISIBLE else View.GONE
                text = (if (open) "▾  " else "▸  ") + L.t("Что нового в версии $ver")
            }
        }

        // ===== Построение табового интерфейса (ELARA-style) =====
        setupTabs = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setupTabsContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setupTabButtons = mutableListOf()
        setupTabPanels = mutableListOf()

        fun tab(title: String, iconRes: Int, color: Int, buildPanel: LinearLayout.() -> Unit): Pair<Button, LinearLayout> {
            val idx = setupTabButtons.size
            val panel = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(12), dp(16), dp(12))
                visibility = if (idx == 0) View.VISIBLE else View.GONE
                buildPanel()
            }
            val btn = tvButton(title).apply {
                textSize = 16f; minHeight = dp(48); minimumHeight = dp(48)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                compoundDrawablePadding = dp(12)
                val icon = androidx.core.content.ContextCompat.getDrawable(this@MainActivity, iconRes)?.mutate()
                icon?.setBounds(0, 0, dp(24), dp(24))
                setCompoundDrawables(icon, null, null, null)
                tag = color   // цвет иконки читается в styleSetupTab()
                setOnClickListener { selectSetupTab(idx) }
                setOnKeyListener { _, k, e ->
                    if (e.action == KeyEvent.ACTION_DOWN && k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        panel.requestFocus(); true
                    } else false
                }
                onFocusChangeListener = View.OnFocusChangeListener { _, _ -> styleSetupTab(this, setupTabButtons.indexOf(this) == setupTabSelected) }
            }
            setupTabs.addView(btn, LinearLayout.LayoutParams(-1, -2))
            setupTabsContent.addView(panel, LinearLayout.LayoutParams(-1, -2))
            setupTabButtons.add(btn)
            setupTabPanels.add(panel)
            return btn to panel
        }

        // Tab 0: Источники
        tab(L.t("Источники"), R.drawable.ic_tab_sources, Theme.SetupTab.SOURCES) {
            addView(label(L.t("Текущий источник"))); addView(tvSrv)
            addView(label(L.t("Добавить источник")))
            addView(btOpenPlaylist)
            addView(btAddPlaylist)
            addView(btRefreshPlaylist)
            addView(btLinkSite)
            addView(tvLink)
        }
        // Tab 1: Телепрограмма (перенесено из Источников)
        tab(L.t("Телепрограмма"), R.drawable.ic_tab_epg, Theme.SetupTab.EPG) {
            addView(label(L.t("Программа передач")))
            addView(epgBox, LinearLayout.LayoutParams(-1, -2))
        }


        // Tab 2: Воспроизведение
        tab(L.t("Воспроизведение"), R.drawable.ic_tab_playback, Theme.SetupTab.PLAYBACK) {
            addView(btOk); addView(btZap); addView(btWrap); addView(btSound)
        }

        // Tab 3: Оформление
        tab(L.t("Оформление"), R.drawable.ic_tab_appearance, Theme.SetupTab.APPEARANCE) {
            addView(btLang); addView(btTheme); addView(btClock); addView(btFont); addView(btDim); addView(btGlass); addView(btTvos)
        }

        // Tab 4: Каналы (было «Список каналов» + «Группы каналов»)
        // groupsBox скрыт по умолчанию — раскрывается кнопкой
        val groupsSection = small(tvButton("")).apply {
            text = "▸  " + L.t("Группы каналов")
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setOnClickListener {
                val open = groupsBox.visibility != View.VISIBLE
                groupsBox.visibility = if (open) View.VISIBLE else View.GONE
                text = (if (open) "▾  " else "▸  ") + L.t("Группы каналов")
            }
            setOnKeyListener { _, k, e ->
                if (e.action == KeyEvent.ACTION_DOWN && k == KeyEvent.KEYCODE_DPAD_DOWN &&
                    groupsBox.visibility == View.VISIBLE) { groupsBox.requestFocus(); true } else false
            }
        }
        groupsBox.visibility = View.GONE
        tab(L.t("Каналы"), R.drawable.ic_tab_channels, Theme.SetupTab.CHANNELS) {
            addView(btSort); addView(btStart); addView(btOpenMode)
            addView(groupsSection); addView(tvGroupsInfo); addView(btShowAllGroups)
            addView(groupsBox, LinearLayout.LayoutParams(-1, -2))
        }

        // Tab 5: Кнопки пульта
        tab(L.t("Кнопки пульта"), R.drawable.ic_tab_keys, Theme.SetupTab.KEYS) {
            addView(keyInfo)
            for (b in keyBtns) addView(b)
            addView(TextView(this@MainActivity).apply {
                text = L.t("Долгое нажатие (≈0,5 с) при просмотре эфира. Если на кнопку назначено долгое действие, короткое выполняется при отпускании кнопки.")
                textSize = 13f; setTextColor(gray); setPadding(dp(2), dp(10), 0, dp(4))
            })
            for (b in keyBtnsLong) addView(b)
            addView(btKeyReset)
        }

        // Tab 6: Резервная копия
        tab(L.t("Резервная копия"), R.drawable.ic_tab_backup, Theme.SetupTab.BACKUP) {
            addView(btCloudSave); addView(btCloudRestore); addView(tvCloudInfo)
            addView(btBackup); addView(btRestore); addView(tvBackupInfo)
        }

        // Tab 7: О программе (включает проверку обновлений)
        tab(L.t("О программе"), R.drawable.ic_tab_about, Theme.SetupTab.ABOUT) {
            addView(logoView(160, 62), LinearLayout.LayoutParams(dp(160), dp(62)).apply { bottomMargin = dp(10) })
            addView(tvVersion)
            addView(btUpd); addView(tvUpdStat)
            addView(gap())
            addView(btChanges); addView(tvChanges)
        }

        // контейнер: табы слева + контент справа
        val tabsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            // левая колонка табов
            val left = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBg()
                setPadding(dp(8), dp(12), dp(8), dp(12))
                addView(setupTabs, LinearLayout.LayoutParams(-1, -2))
            }
            addView(left, LinearLayout.LayoutParams(dp(280), -1))
            // правая область контента
            val right = ScrollView(this@MainActivity).apply {
                background = cardBg()
                setPadding(dp(8), 0, dp(8), 0)
                addView(setupTabsContent, LinearLayout.LayoutParams(-1, -2))
            }
            addView(right, LinearLayout.LayoutParams(0, -1, 1f))
        }

        val btClose = tvButton(L.t("Закрыть")).apply { gravity = Gravity.CENTER; setOnClickListener { closeSetup() } }

        val header = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@MainActivity).apply { text = L.t("Настройки"); textSize = 24f; setTextColor(Color.WHITE) },
                LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.app_name) + " · v$ver · ${L.t("сборка")} $build"; textSize = 13f; setTextColor(gray)
            })
        }

        val col = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(32), dp(16), dp(32), dp(16))
            addView(header)
            addView(tabsContainer, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(10) })
            addView(btClose, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        setup = FrameLayout(this).apply { visibility = View.GONE; addView(col) }
        root.addView(setup, FrameLayout.LayoutParams(-1, -1))
        // инициализация подсветки первого таба
        selectSetupTab(0)
    }

    /** Выбор таба в настройках. */
    private fun selectSetupTab(idx: Int) {
        if (idx < 0 || idx >= setupTabPanels.size) return
        setupTabSelected = idx
        for (i in setupTabButtons.indices) {
            val btn = setupTabButtons[i]
            val panel = setupTabPanels[i]
            val selected = i == idx
            panel.visibility = if (selected) View.VISIBLE else View.GONE
            // стиль выбранного таба: акцентная кромка слева
            val normal = if (selected) Glass.overWhite(Theme.card, 0x30) else Theme.btn
            btn.background = Glass.bg(normal, focusFill(), 8f)
            val idle = if (selected) Theme.accent else Color.WHITE
            btn.setTextColor(ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
                intArrayOf(focusInk(), idle)))
            styleSetupTab(btn, selected)
        }
    }

    /** Иконка вкладки: белая в обычном состоянии, цветная только в фокусе (как в главном меню). */
    private fun styleSetupTab(btn: Button, selected: Boolean) {
        val color = btn.tag as? Int ?: Color.WHITE
        val iconColor = if (btn.isFocused) color else Color.WHITE
        btn.compoundDrawables[0]?.setColorFilter(iconColor, android.graphics.PorterDuff.Mode.SRC_IN)
    }

    /** Кнопка-«плитка» группы: ✓ показана, ✗ скрыта. */
    private fun groupChip(name: String, count: Int, hidden: Boolean): Button =
        tvButton((if (hidden) "✗  " else "✓  ") + groupName(name) + "  ($count)").apply {
            textSize = 15f; minHeight = dp(44); minimumHeight = dp(44)
            setPadding(dp(12), dp(4), dp(12), dp(4))
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            if (hidden) setTextColor(ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(focusInk(), Theme.gray)))
        }

    /** Перерисовывает карточку «Группы каналов» в настройках; [focusIdx] — плитка, на которую вернуть фокус. */
    private fun renderGroupsCard(focusIdx: Int = -1) {
        if (!::groupsBox.isInitialized) return
        groupsBox.removeAllViews()
        val hid = groups.count { it in hiddenGroups } + categories.names().count { it in hiddenGroups }
        val total = groups.size + categories.names().size
        tvGroupsInfo.text = if (total == 0) L.t("Групп пока нет — загрузите плейлист")
        else L.f("Всего: {0} · скрыто: {1} · OK — показать или скрыть группу", total, hid) +
            if (multiSrc) " · " + L.t("Долгое OK на плейлисте — свернуть или переименовать") else ""
        btShowAllGroups.visibility = if (hid > 0) View.VISIBLE else View.GONE
        val counts = chans.groupingBy { it.group }.eachCount()
        val perRow = 3
        val chips = ArrayList<Button>()
        val allNames = groups + categories.names()
        var i = 0
        while (i < allNames.size) {
            val line = LinearLayout(this)
            for (k in 0 until perRow) {
                val idx = i + k
                val lp = LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = dp(6); if (k > 0) leftMargin = dp(8) }
                if (idx < allNames.size) {
                    val g = allNames[idx]
                    val isCat = g in categories.names()
                    val count = if (isCat) categories.channels(g).size else counts[g] ?: 0
                    val b = groupChip(if (isCat) "▣ $g · пользовательская" else g, count, g in hiddenGroups)
                    b.setOnClickListener { toggleGroup(g); onGroupsChanged(); renderGroupsCard(idx) }
                    chips.add(b)
                    line.addView(b, lp)
                } else line.addView(View(this), lp)   // пустое место, чтобы плитки в последней строке не растягивались
            }
            groupsBox.addView(line)
            i += perRow
        }
        if (focusIdx >= 0) chips.getOrNull(focusIdx)?.requestFocus()
    }

    private fun showCategoryMenu(name: String) {
        val items = arrayOf("↑ Переместить выше", "↓ Переместить ниже", "Скрыть группу", "Удалить группу")
        android.app.AlertDialog.Builder(this, R.style.GlassDialog)
            .setTitle("▣ $name · пользовательская")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> categories.move(name, -1)
                    1 -> categories.move(name, 1)
                    2 -> hiddenGroups.toggle(name)
                    3 -> {
                        categories.remove(name)
                        // Раньше здесь дёргали hiddenGroups.toggle(name): если категория не была
                        // скрыта, её имя добавлялось в скрытые и пропадала одноимённая группа плейлиста.
                        if (grp == name) selectGroup(G_ALL)
                    }
                }
                onGroupsChanged()
            }.show()
    }

    private fun showPanel(p: View?) {
        frostFrame()
        // панель перекрывает инфобар: снимаем с него фокус и таймер скрытия
        ui.removeCallbacks(hideHud)
        ui.removeCallbacks(resetOsdRewind); osdRewindUntil = 0L
        releaseHudFocus()
        val wasVisible = p != null && p.visibility == View.VISIBLE
        chPanel.visibility = View.GONE; arPanel.visibility = View.GONE; setup.visibility = View.GONE
        hudBox.visibility = View.GONE
        seekBox.visibility = View.GONE
        p?.visibility = View.VISIBLE
        // пружина: панель выезжает от своего края (список каналов — слева, архив — справа, остальные — снизу)
        if (p != null && !wasVisible) when (p) {
            chPanel -> SpringAnim.appear(p, SpringAnim.LEFT)
            arPanel -> SpringAnim.appear(p, SpringAnim.RIGHT)
            else -> SpringAnim.appear(p, SpringAnim.CENTER)
        }
        // кружок буферизации не висит поверх панели; после её закрытия вернётся, если поток всё ещё думает
        if (::bufView.isInitialized) {
            ui.removeCallbacks(showBuf)
            bufView.visibility = View.GONE
            if (p == null && ::player.isInitialized && player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
                ui.postDelayed(showBuf, if (readyMode == null) bufDelayFresh else bufDelayStall)
        }
        updateClock()
    }
    private fun closePanels() { showPanel(null); updateClock() }
    private fun panelOpen() = chPanel.visibility == View.VISIBLE || arPanel.visibility == View.VISIBLE || setup.visibility == View.VISIBLE || epgAllOpen

    /** Показывает/скрывает часы: только если включены в настройках и нет открытых панелей/меню. */
    private fun updateClock() {
        updateOsdFrostLoop()
        if (::clockView.isInitialized) {
            val show = clockOn && !panelOpen() && !osdVisible() && cur != null
            clockView.visibility = if (show) View.VISIBLE else View.GONE
            if (show) {
                val corner = clockCorners[clockPos.coerceIn(0, 3)]
                (clockView.layoutParams as FrameLayout.LayoutParams).gravity = corner
                val m = dp(20)
                (clockView.layoutParams as FrameLayout.LayoutParams).setMargins(m, m, m, m)
                clockView.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
                ui.removeCallbacks(tickClock)
                ui.post(tickClock)
            } else {
                ui.removeCallbacks(tickClock)
            }
        }
    }

    private fun toast(t: String) {
        if (!isCurrent()) return   // сообщение от фонового потока уже заменённого экрана
        frostFrame()
        toastTv.text = t; toastTv.visibility = View.VISIBLE
        ui.removeCallbacks(hideToast); ui.postDelayed(hideToast, 3000)
    }

    /** «ещё 14 мин» / «ещё 1 ч 05 мин» */
    private fun leftLabel(sec: Long): String {
        val m = ((sec + 59) / 60).coerceAtLeast(1)
        return if (m >= 60) L.f("ещё {0} ч {1} мин", m / 60, String.format(Locale.US, "%02d", m % 60)) else L.f("ещё {0} мин", m)
    }

    /** Заполняет плашку данными текущего канала: название, передача, «далее», полоса прогресса. */
    private fun fillHud() {
        val c = cur ?: return
        val eid = c.eid   // eid может обновиться в фоне — фиксируем копию на время отрисовки
        val a = arch
        val p = a ?: nowProg(c)
        val num = numList().indexOfFirst { it === c }
        hudT.text = (if (num >= 0) "${num + 1}  " else "") + (if (isFav(c)) "★ " else "") + c.name + if (a != null) L.t("  ·  архив") else ""
        Logos.load(hudLogo, c.logo, true)
        hudP.text = if (p != null) "${hm(p.s)}–${hm(p.e)}  ${p.title}" else ""
        val nx = if (p != null) epg[eid]?.firstOrNull { it.s >= p.e } else null
        hudN.text = if (nx != null) L.f("Далее: {0}–{1}  {2}", hm(nx.s), hm(nx.e), nx.title) else ""
        hudN.visibility = if (nx != null) View.VISIBLE else View.GONE
        // полоса прогресса и «ещё N мин» — только для прямого эфира с известной передачей
        val t = now()
        if (a == null && p != null && p.e > p.s && t in p.s until p.e) {
            hudBar.progress = ((t - p.s) * 1000 / (p.e - p.s)).toInt(); hudBar.visibility = View.VISIBLE
            hudLeft.text = leftLabel(p.e - t); hudLeft.visibility = View.VISIBLE
        } else if (a != null) updateHudProgress()
        else { hudBar.visibility = View.GONE; hudLeft.visibility = View.GONE }
        updateStreamBadges()
        updateHudTrackButtons()
    }

    /** Подсветка полосы прогресса в фокусе: ярче, толще — видно, что ←/→ перематывают. */
    private fun styleHudBar(focused: Boolean) {
        if (!::hudBar.isInitialized) return
        hudBar.progressTintList = ColorStateList.valueOf(if (focused) Color.WHITE else Theme.accent)
        hudBar.progressBackgroundTintList = ColorStateList.valueOf(if (focused) 0x80FFFFFF.toInt() else Theme.stroke)
        hudBar.scaleY = if (focused) 2.2f else 1f
    }

    /** Продлевает показ инфобара (по умолчанию 8 с) — пока пользователь перематывает или ходит по кнопкам. */
    private fun keepHudAlive(ms: Long = 8000L) {
        if (!::hudBox.isInitialized || hudBox.visibility != View.VISIBLE) return
        ui.removeCallbacks(hideHud)
        ui.postDelayed(hideHud, ms)
    }

    /** Снимает фокус с полосы и кнопок OSD (не скрывая саму плашку). */
    private fun releaseHudFocus() {
        ui.removeCallbacks(osdOkHold)
        ui.removeCallbacks(osdLeftHold)
        osdOkDown = false; osdOkLongFired = false
        osdLeftDown = false; osdLeftLongFired = false
        unfocusHudBadges()
        if (::hudBar.isInitialized && hudBar.hasFocus()) hudBar.clearFocus()
    }

    /** Фокус на полосу прогресса OSD (по умолчанию — при каждом появлении плашки). */
    private fun focusHudBar() {
        if (!::hudBar.isInitialized || !::hudBox.isInitialized) return
        if (hudBox.visibility != View.VISIBLE || osdBig || panelOpen() || appDlg != null) return
        if (hudBar.visibility != View.VISIBLE) return
        hudBar.isFocusable = true
        hudBar.requestFocus()
        // после layout/отрисовки ListView/плашки фокус могли перехватить — повторяем, если он всё ещё свободен
        hudBar.post {
            if (hudBox.visibility == View.VISIBLE && !osdBig && !panelOpen() && appDlg == null &&
                hudBar.visibility == View.VISIBLE && !hudBar.hasFocus() && !hudBadgeFocused()) hudBar.requestFocus()
        }
    }

    /** Фокус на кнопки HUD (ⓘ Описание / ♫ / EPG). */
    private fun hudBadgeFocused(): Boolean =
        ::btHudDesc.isInitialized && (btHudDesc.hasFocus() || btHudAudio.hasFocus() || badgeEpg.hasFocus())

    /** Возврат с кнопок HUD на полосу прогресса (плашка остаётся на экране). */
    private fun backToHudBar() {
        keepHudAlive()
        unfocusHudBadges()
        if (::hudBar.isInitialized && hudBox.visibility == View.VISIBLE && !osdBig && hudBar.visibility == View.VISIBLE) {
            hudBar.requestFocus()
            hudBar.post {
                if (hudBox.visibility == View.VISIBLE && !osdBig && !panelOpen() && appDlg == null &&
                    hudBar.visibility == View.VISIBLE && !hudBar.hasFocus() && !hudBadgeFocused()) hudBar.requestFocus()
            }
        }
    }

    /** Фокус на «Описание» ставим по долгому OK или кнопке ♫/SOUND. */
    private fun focusHudDesc() {
        if (!::btHudDesc.isInitialized) return
        keepHudAlive()
        btHudDesc.isFocusable = true
        btHudDesc.requestFocus()
    }

    /** Фокус на ♫ ставим по кнопкам навигации HUD. */
    private fun focusHudAudio() {
        if (!::btHudAudio.isInitialized) return
        keepHudAlive()
        btHudAudio.isFocusable = true
        btHudAudio.requestFocus()
    }

    /** Фокус на EPG — при переходе с ♫ кнопкой ►. */
    private fun focusHudEpg() {
        if (!::badgeEpg.isInitialized) return
        keepHudAlive()
        badgeEpg.isFocusable = true
        badgeEpg.requestFocus()
    }

    /** Снимаем фокус с активных значков и снова делаем их нефокусируемыми. */
    private fun unfocusHudBadges() {
        if (!::btHudDesc.isInitialized) return
        if (btHudDesc.hasFocus() || btHudAudio.hasFocus() || badgeEpg.hasFocus()) currentFocus?.clearFocus()
        btHudDesc.isFocusable = false
        btHudAudio.isFocusable = false
        badgeEpg.isFocusable = false
    }

    /** Подпись активного значка ♫: выбранный язык звука. */
    private fun updateHudTrackButtons() {
        fun shortLang(lang: String?): String {
            if (lang.isNullOrEmpty() || lang == "und") return ""
            val nm = Locale.forLanguageTag(lang).getDisplayLanguage(Locale.getDefault())
            return if (nm.isEmpty() || nm.equals(lang, true)) lang.uppercase() else nm.take(3).uppercase()
        }
        var alang = ""
        for (grp in player.currentTracks.groups) {
            if (grp.type != C.TRACK_TYPE_AUDIO || !grp.isSelected || grp.length == 0) continue
            alang = shortLang(grp.getTrackFormat(0).language); break
        }
        btHudAudio.text = L.t("♫") + if (alang.isNotEmpty()) " $alang" else ""
    }

    /** Обновляет бейджи потока (разрешение, кодеки, битрейт, fps) по текущим трекам ExoPlayer. */
    private fun updateStreamBadges() {
        fun show(b: TextView, text: String) {
            if (text.isNotEmpty()) { b.text = text; b.visibility = View.VISIBLE } else b.visibility = View.GONE
        }
        var w = 0; var h = 0
        val vs = player.videoSize
        if (vs.width > 0 && vs.height > 0) { w = vs.width; h = vs.height }
        val res = when {
            h >= 2160 -> "4K"
            h >= 1440 -> "1440p"
            h >= 1080 -> "1080p"
            h >= 720 -> "720p"
            h >= 480 -> "480p"
            h > 0 -> "${h}p"
            else -> ""
        }
        show(badgeRes, res)

        var vCodec = ""; var aCodec = ""; var bitrate = 0; var fps = 0f
        for (g in player.currentTracks.groups) {
            if (!g.isSelected) continue
            val f = if (g.length > 0) g.getTrackFormat(0) else null
            if (f == null) continue
            when (g.type) {
                androidx.media3.common.C.TRACK_TYPE_VIDEO -> {
                    if (vCodec.isEmpty()) vCodec = codecName(f.sampleMimeType ?: f.codecs ?: "")
                    if (bitrate <= 0) bitrate = f.bitrate
                    if (fps <= 0f) fps = f.frameRate
                }
                androidx.media3.common.C.TRACK_TYPE_AUDIO -> {
                    if (aCodec.isEmpty()) aCodec = codecName(f.sampleMimeType ?: f.codecs ?: "")
                    if (bitrate <= 0) bitrate = f.bitrate
                }
            }
        }
        // если битрейт не нашли в треках — берём из videoSize? оставляем 0
        show(badgeVCodec, vCodec)
        show(badgeACodec, aCodec)
        show(badgeBitrate, if (bitrate > 0) String.format(java.util.Locale.US, "%.1f Мбит/с", bitrate / 1_000_000f) else "")
        show(badgeFps, if (fps > 0f) String.format(java.util.Locale.US, "%.0f fps", fps) else "")
        // если ни одного бейджа — скрываем контейнер
        hudBadges.visibility = if (badgeRes.visibility == View.VISIBLE || badgeVCodec.visibility == View.VISIBLE ||
            badgeACodec.visibility == View.VISIBLE || badgeBitrate.visibility == View.VISIBLE ||
            badgeFps.visibility == View.VISIBLE) View.VISIBLE else View.GONE
    }

    private fun codecName(mime: String): String {
        val m = mime.lowercase()
        return when {
            m.contains("avc") || m.contains("h264") -> "H.264"
            m.contains("hevc") || m.contains("h265") -> "H.265"
            m.contains("av01") || m.contains("av1") -> "AV1"
            m.contains("vp9") -> "VP9"
            m.contains("vp8") -> "VP8"
            m.contains("mp4a") || m.contains("aac") -> "AAC"
            m.contains("ac-3") || m.contains("ac3") -> "AC3"
            m.contains("eac-3") || m.contains("eac3") -> "EAC3"
            m.contains("opus") -> "Opus"
            m.contains("mp3") -> "MP3"
            mime.isNotEmpty() -> mime.substringAfterLast('/').uppercase()
            else -> ""
        }
    }

    private fun hud() {
        if (cur == null) return
        if (osdBig) collapseOsd()   // сменили канал при открытой панели описания — закрываем её
        releaseHudFocus()
        fillHud()
        frostFrame()
        hudBox.visibility = View.VISIBLE
        keepHudAlive(4500L)
        updateClock()
        ui.removeCallbacks(seekTick)
        if (arch != null) ui.postDelayed(seekTick, 500)
        focusHudBar()   // при появлении OSD фокус всегда на полосе воспроизведения
    }

    /* ---------- панели ---------- */
    /** Индекс текущего (играющего) канала в показанном списке или -1. */
    private fun curInShown(): Int {
        val c = cur ?: return -1
        return shown.indexOfFirst { it === c || it.okey == c.okey }
    }

    /** Ставит выделение списка каналов на текущий канал, если он есть в показанном списке. */
    private fun selectCurInChans(): Boolean {
        if (findActive || moving) return false
        val i = curInShown()
        if (i < 0) return false
        chList.setSelection(i)
        // после возврата фокуса ListView может переставить выделение на прежнюю строку — повторяем после отрисовки
        chList.post {
            if (!chList.hasFocus() || findActive || moving) return@post
            val j = curInShown()
            if (j >= 0 && chList.selectedItemPosition != j) chList.setSelection(j)
        }
        return true
    }

    private fun openChans(syncCur: Boolean = true) {
        renderChans()
        // играющего канала нет в выбранной категории — показываем «Все каналы», чтобы курсор был на нём
        // (при открытии поиска категорию не меняем: после закрытия поиска она должна вернуться прежней)
        if (syncCur && !findActive && cur != null && curInShown() < 0 && grp != G_ALL &&
            ordered().any { it === cur && !isHiddenChannel(it) }) {
            grp = G_ALL
            prefs.edit().putString("lgrp", G_ALL).apply()
            renderChans()
        }
        ad(grpList).active = grp
        val rows = groupRows()
        ad(grpList).set(rows)
        showPanel(chPanel)
        setRailHint(null)
        if (!findActive && openMode() == "groups") {
            // сразу панель групп и категорий: выбрали группу — показываются её каналы
            setGroupsOpen(true)
            grpList.setSelection(rows.indexOfFirst { it.key == grp }.coerceAtLeast(0))
            grpList.requestFocus()
            selectCurInChans()   // курсор в списке каналов (после сворачивания групп) — на текущем
        } else {
            setGroupsOpen(false)   // группы свёрнуты: разворачиваются значком ☰
            val i = curInShown()
            chList.setSelection(if (i >= 0) i else 0)
            chList.requestFocus()
        }
        refreshRail()
        updates.check(false)   // не чаще раза в 6 часов; найденное обновление покажет значок в левой полосе
    }

    /** Строки развёрнутого списка групп: «Все», история, свои группы, затем источники с их группами. */
    private fun groupRows(): List<Row> {
        val l = ArrayList<Row>()
        l.add(Row(G_ALL, tag = "all"))
        l.add(Row(G_HIST, tag = "hist"))
        for (name in categories.names()) if (name !in hiddenGroups) l.add(Row(name, "▣  " + L.t("пользовательская"), tag = "cat", key = name))
        if (multiSrc) {
            for (s in sources) {
                val key = SRC_PREFIX + s.key
                if (key in hiddenGroups) continue
                val open = s.key in srcOpen
                val count = chans.count { it.src == s.key }
                l.add(Row((if (open) "▾ " else "▸ ") + s.name, L.f("каналов: {0}", count), tag = "src", key = key))
                if (open) {
                    val gs = chans.filter { it.src == s.key }.map { it.group }.distinct()
                    for (g in gs) {
                        if (g in hiddenGroups || hideKey(s.key, g) in hiddenGroups) continue
                        l.add(Row("    " + g, "", tag = "g", key = key + SRC_SEP + g))
                    }
                }
            }
        } else {
            for (g in groups) if (g !in hiddenGroups) l.add(Row(g, tag = "g", key = g))
        }
        return l
    }

    /** Каналы в выбранном порядке (сортировка устойчивая: равные остаются в порядке плейлиста). */
    private fun ordered(): List<Channel> = when (sortMode) {
        "az" -> chans.sortedBy { it.name.lowercase() }
        "fav" -> chans.sortedBy { if (isFav(it)) 0 else 1 }
        "custom" -> {
            val pos = HashMap<String, Int>()
            customOrder.forEachIndexed { i, n -> if (!pos.containsKey(n)) pos[n] = i }
            chans.sortedBy { pos[it.okey] ?: Int.MAX_VALUE }
        }
        else -> chans
    }

    private fun setSort(m: String) {
        sortMode = m
        if (m == "custom" && customOrder.isEmpty()) { customOrder = chans.map { it.okey }.toMutableList(); saveOrder() }
        prefs.edit().putString("sort", m).apply()
        btSort.text = L.f("Порядок каналов: {0}", L.t(sortNames[m].orEmpty()))
    }

    private fun startLabel() = L.t("При запуске открывать: ") + when (prefs.getString("start", "fav")) {
        "all" -> L.t("Все каналы")
        "last" -> L.t("последнюю группу")
        else -> L.t("★ Избранное")
    }

    /** Что показывать при открытии списка каналов: «chan» — каналы (как раньше), «groups» — панель групп и категорий. */
    private fun openMode() = prefs.getString("openmode", "chan") ?: "chan"

    private fun openModeLabel() = L.t("При открытии списка: ") + if (openMode() == "groups") L.t("группы") else L.t("каналы")

    private fun saveOrder() = prefs.edit().putString("order", customOrder.joinToString("\n")).apply()

    /** Зелёная кнопка / «#»: включает режим перемещения выбранного канала (↑/↓ — двигать, OK — готово). */
    private fun startMove(pos: Int = chList.selectedItemPosition) {
        if (pos < 0 || pos >= shown.size) return
        if (sortMode != "custom") {
            customOrder = ordered().map { it.okey }.toMutableList(); saveOrder()
            setSort("custom")
        } else {
            // добавляем в свой порядок новые каналы, которых там ещё нет
            val known = customOrder.toHashSet(); chans.forEach { if (known.add(it.okey)) customOrder.add(it.okey) }
        }
        moving = true
        renderChans(); chList.setSelection(pos)
        toast(L.t("Перемещение: ↑/↓ — двигать, OK — готово"))
    }

    private fun moveBy(d: Int) {
        val pos = chList.selectedItemPosition; val t = pos + d
        if (pos < 0 || t < 0 || t >= shown.size) return
        val a = customOrder.indexOf(shown[pos].okey); val b = customOrder.indexOf(shown[t].okey)
        if (a < 0 || b < 0) return
        val x = customOrder[a]; customOrder[a] = customOrder[b]; customOrder[b] = x
        saveOrder()
        renderChans(); chList.setSelection(t)
    }

    private fun stopMove() { moving = false; renderChans(); toast(L.t("Порядок сохранён")) }

    private fun renderChans() {
        val all = ordered()
        val sk = srcSel(grp)
        shown = when {
            grp == G_FAV -> all.filter { isFav(it) }
            grp == G_HIST -> { val m = chans.associateBy { it.okey }; history.mapNotNull { m[it] } }
            grp == G_FIND -> if (query.isEmpty()) all else searchIn(all)
            sk != null -> all.filter { it.src == sk && (srcGrp(grp).isEmpty() || it.group == srcGrp(grp)) }
            grp == G_ALL -> all.filter { !isHiddenChannel(it) }
            grp in categories.names() -> all.filter { categories.contains(grp, it.okey) }
            else -> all.filter { it.group == grp }
        }
        val sel = if (moving) chList.selectedItemPosition else -1
        val t = now()
        ad(chList).set(shown.mapIndexed { i, it ->
            val p = nowProg(it)
            val mark = (if (i == sel) "⇅" else if (it === cur) "▶" else "") + (if (isFav(it)) (if (i == sel || it === cur) " ★" else "★") else "")
            Row(it.name, if (p != null) hm(p.s) + "–" + hm(p.e) + "  " + p.title else "", it, false, it.logo,
                prog = if (p != null && p.e > p.s) (t - p.s).toFloat() / (p.e - p.s) else -1f, mark = mark,
                source = it.srcName.ifEmpty { if (it.src.isNotEmpty()) sourceName(it.src) else "" },
                archive = hasChannelArchive(it))
        })
        refreshTitle()
    }

    /** Есть ли у канала архив по данным плейлиста (catchup-days / catchup / catchup-source). */
    private fun hasChannelArchive(c: Channel): Boolean = c.days > 0 || c.ctype.isNotEmpty() || c.csrc.isNotEmpty()

    /* ---------- избранное и скрытые группы ---------- */
    private fun isFav(c: Channel) = c.okey in favs

    private fun loadCategories(): Map<String, Set<String>> {
        val names = prefs.getStringSet("cats", emptySet()) ?: emptySet()
        return names.sorted().associateWith { prefs.getStringSet("cat:$it", emptySet()) ?: emptySet() }
    }

    private fun saveCategories(all: Map<String, Set<String>>) {
        val ed = prefs.edit().putStringSet("cats", all.keys.toHashSet())
        // Удаляем ключи удалённых/переименованных категорий, иначе их каналы «оживают» при импорте.
        prefs.all.keys.filter { it.startsWith("cat:") && it.removePrefix("cat:") !in all }
            .forEach { ed.remove(it) }
        all.forEach { (name, keys) -> ed.putStringSet("cat:$name", keys.toHashSet()) }
        ed.apply()
        if (::grpList.isInitialized) { ad(grpList).set(groupRows()); renderChans() }
        if (::rail.isInitialized) rebuildCategoryRail()
    }

    private fun showCategoryPicker(c: Channel) {
        val names = categories.names()
        if (names.isEmpty()) { showCreateCategory(c); return }
        val checked = names.map { categories.contains(it, c.okey) }.toBooleanArray()
        android.app.AlertDialog.Builder(this, R.style.GlassDialog)
            .setTitle(L.t("Категории: ") + c.name)
            .setMultiChoiceItems(names.toTypedArray(), checked) { _, which, _ -> categories.toggle(names[which], c.okey) }
            .setPositiveButton(L.t("Готово"), null)
            .setNeutralButton(L.t("Создать категорию")) { _, _ -> showCreateCategory(c) }.show()
    }

    private fun showCreateCategory(channel: Channel? = null) {
        val input = EditText(this).apply { hint = L.t("Название категории"); setSingleLine() }
        android.app.AlertDialog.Builder(this, R.style.GlassDialog).setTitle(L.t("Новая категория"))
            .setView(input).setPositiveButton(L.t("Создать")) { _, _ ->
                val name = input.text.toString().trim()
                if (!categories.create(name)) toast(L.t("Категория уже существует или имя пустое"))
                else { channel?.let { categories.toggle(name, it.okey) }; ad(grpList).set(groupRows()) }
            }.setNegativeButton(L.t("Отмена"), null).show()
    }

    private fun toggleFav(c: Channel) {
        favs.toggle(c.okey)
        toast(if (isFav(c)) L.f("★ В избранное: {0}", c.name) else L.f("Убрано из избранного: {0}", c.name))
    }

    /** Переключает избранное у канала с номером [pos] в текущем списке и сохраняет позицию в списке. */
    private fun favAt(pos: Int) {
        if (pos < 0 || pos >= shown.size) return
        toggleFav(shown[pos])
        renderChans()
        chList.setSelection(minOf(pos, maxOf(shown.size - 1, 0)))
    }

    private fun toggleGroup(g: String) {
        val hidden = hiddenGroups.toggle(hideKeyOf(g))
        if (hidden && grp == g) grp = G_ALL
        if (hidden && zapGrp == g) zapGrp = null
    }

    /** [keepChannels] — телепрограмма открывается справа от списка каналов, список остаётся на экране. */
    private fun openArch(ch: Channel? = cur, keepChannels: Boolean = false) {
        val c = ch ?: return
        guide = c
        arTitle.text = c.name
        Logos.load(arLogo, c.logo, true)
        arInfo.text = L.f("тип: {0}, дней: {1}", archType(c), if (c.days > 0) c.days else 7) + (if (c.days == 0 && c.ctype.isEmpty() && c.csrc.isEmpty()) L.t(", в плейлисте нет catchup") else "")
        if (keepChannels) {
            ui.removeCallbacks(hideHud); releaseHudFocus()
            setGroupsOpen(false); hudBox.visibility = View.GONE; seekBox.visibility = View.GONE; frostFrame(); fitArchPanel()
            val wasVisible = arPanel.visibility == View.VISIBLE
            arPanel.visibility = View.VISIBLE
            if (!wasVisible) SpringAnim.appear(arPanel, SpringAnim.RIGHT)
        }
        else { showPanel(arPanel); fitArchPanel() }
        renderProgs()
        progList.requestFocus()
    }

    /**
     * Передачи канала одним списком по возрастанию времени: сверху — архив (прошлые), в середине — текущая,
     * ниже — будущие. Колонки дней нет: дата стоит в начале каждой строки («сегодня», «вчера»,
     * «завтра» или «дд.мм») и рисуется цветом состояния.
     * [select] — какую передачу выделить после обновления списка (по умолчанию — текущую, по центру).
     */
    private fun renderProgs(select: Prog? = null) {
        val c = guide ?: cur ?: return
        val n = now()
        val days = minOf(if (c.days > 0) c.days else 7, 14)
        // граница архива — по календарю, а не по 86400 с: перевод часов не должен отрезать лишний час
        val lim = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -days) }.timeInMillis / 1000
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
        val dayStart = cal.timeInMillis / 1000
        val eid = c.eid   // eid может обновиться в фоне — берём копию перед чтением программы
        var l = (epg[eid] ?: emptyList())
            .filter { it.e > it.s && it.e > lim }
            .sortedBy { it.s }
        // программы передач нет совсем — почасовая сетка на сегодня
        if (l.isEmpty()) l = (0 until 24)
            .map { Prog(dayStart + it * 3600L, dayStart + (it + 1) * 3600L, L.t("Эфир ") + hm(dayStart + it * 3600L)) }
            .sortedBy { it.s }
        val today = dayOf(n)
        val yesterday = dayOf(Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }.timeInMillis / 1000)
        val tomorrow = dayOf(Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }.timeInMillis / 1000)
        val df = SimpleDateFormat("dd.MM", Locale.getDefault())
        fun dateLabel(t: Long): String = when (dayOf(t)) {
            today -> L.t("сегодня")
            yesterday -> L.t("вчера")
            tomorrow -> L.t("завтра")
            else -> df.format(Date(t * 1000))
        }
        ad(progList).set(l.map { p ->
            val fut = p.s > n; val live = p.s <= n && n < p.e
            Row(title = p.title,
                sub = hm(p.s) + "–" + hm(p.e) + when { live -> L.t(" · в эфире"); fut -> L.t(" · ещё не было"); else -> "" },
                tag = p, dim = fut, date = dateLabel(p.s),
                kind = when { live -> Row.KIND_LIVE; fut -> Row.KIND_FUTURE; else -> Row.KIND_ARCHIVE },
                mark = if (fut && hasReminder(c, p)) "⏰" else "")
        })
        var i = l.indexOfFirst { it.s <= n && n < it.e }
        if (i < 0) i = l.indexOfFirst { it.s > n }   // текущей нет — ближайшая будущая (список по возрастанию)
        if (i < 0) i = l.lastIndex                     // будущих нет — самая свежая прошедшая
        val sel = select?.let { s -> l.indexOfFirst { it === s } }?.takeIf { it >= 0 } ?: i
        val at = sel.coerceIn(0, (l.size - 1).coerceAtLeast(0))
        progList.setSelection(at)
        // при открытии архива текущая передача встаёт по центру списка
        if (select == null) centerProgRow(at)
    }

    /** Прокручивает список передач так, чтобы строка [at] встала по центру (у краёв список прижмётся сам). */
    private fun centerProgRow(at: Int, tries: Int = 3) {
        progList.post {
            val h = progList.height
            val rowH = progList.getChildAt(0)?.height ?: 0
            if ((h <= 0 || rowH <= 0) && tries > 0) { centerProgRow(at, tries - 1); return@post }
            if (h > 0 && rowH > 0) progList.setSelectionFromTop(at, ((h - rowH) / 2).coerceAtLeast(0))
        }
    }

    /**
     * Анимация установки напоминания: большой будильник вырастает в центре экрана, трясётся
     * и уменьшается, улетая в значок ⏰ строки [pos].
     */
    private fun flyAlarm(pos: Int) {
        val row = progList.getChildAt(pos - progList.firstVisiblePosition) ?: return
        // Строка списка может быть ещё не достроена адаптером: getChildAt(3) без проверки
        // числа детей бросает IndexOutOfBoundsException и роняет приложение.
        val layout = row as? LinearLayout ?: return
        if (layout.childCount <= 3) return
        val mark = layout.getChildAt(3) as? TextView ?: return
        if (mark.visibility != View.VISIBLE) return
        val markLoc = IntArray(2).also { mark.getLocationOnScreen(it) }
        val rootLoc = IntArray(2).also { root.getLocationOnScreen(it) }
        val tx = markLoc[0] - rootLoc[0] + mark.width / 2f
        val ty = markLoc[1] - rootLoc[1] + mark.height / 2f
        val cx = root.width / 2f
        val cy = root.height / 2f
        val side = dp(96)
        val bell = TextView(this).apply {
            text = "⏰"; textSize = 72f
            gravity = Gravity.CENTER
            isFocusable = false
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            alpha = 0f
        }
        root.addView(bell, FrameLayout.LayoutParams(side, side).apply {
            leftMargin = (cx - side / 2f).toInt()
            topMargin = (cy - side / 2f).toInt()
        })
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = 1250
        a.interpolator = LinearInterpolator()
        a.addUpdateListener { anim ->
            val t = anim.animatedValue as Float
            when {
                // 1) вырастает с лёгким замедлением
                t < 0.3f -> {
                    val k = t / 0.3f
                    val s = 0.35f + 1.5f * (1f - (1f - k) * (1f - k))
                    bell.scaleX = s; bell.scaleY = s
                    bell.alpha = (k * 3f).coerceAtMost(1f)
                }
                // 2) трясётся на пике
                t < 0.62f -> {
                    val k = (t - 0.3f) / 0.32f
                    val s = 1.85f - 0.08f * sin(k * PI).toFloat()
                    bell.scaleX = s; bell.scaleY = s
                    bell.rotation = (sin(k * PI * 5) * 13.0).toFloat()
                }
                // 3) уменьшается и влетает в значок строки
                else -> {
                    val k = (t - 0.62f) / 0.38f
                    val e = k * k * (3f - 2f * k)
                    val s = 1.77f + (0.45f - 1.77f) * e
                    bell.scaleX = s; bell.scaleY = s
                    bell.rotation = 0f
                    bell.translationX = (tx - cx) * e
                    bell.translationY = (ty - cy) * e
                    bell.alpha = 1f - 0.35f * e
                }
            }
        }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) { root.removeView(bell) }
        })
        a.start()
    }

    /** Номер дня в местном времени (yyyyMMdd) — чтобы «сегодня» и «вчера» не зависели от перехода через полночь. */
    private fun dayOf(t: Long): Int {
        val cal = Calendar.getInstance()
        cal.timeInMillis = t * 1000
        return cal.get(Calendar.YEAR) * 10000 + (cal.get(Calendar.MONTH) + 1) * 100 + cal.get(Calendar.DAY_OF_MONTH)
    }

    private fun typeLabel() = L.f("Тип архива по умолчанию: {0}", L.t(typeNames[ctype].orEmpty()))

    /** Название выбранных источников для экрана настроек. */
    private fun srvLabel(): String {
        val l = selectedList()
        val pl = prefs.getString("pl", "") ?: ""
        if (l.isEmpty()) return if (pl.isEmpty()) L.t("не выбран") else Iptv.hostOf(pl)
        if (l.size == 1) {
            val k = l[0]
            return if (k == "local" || k.startsWith("local:")) L.t("локальный файл") else sourceName(k)
        }
        val names = l.take(3).joinToString(", ") { sourceName(it) }
        return L.f("источников: {0} — {1}", l.size, if (l.size > 3) names + "…" else names)
    }

    /** Действие, назначенное на кнопку пульта [code]. */
    private fun keyAction(code: Int): KeyAction = KeyMap.resolve(code, prefs.getString(KeyMap.PREF + code, null))

    /** Действие, назначенное на долгое нажатие кнопки [code]. */
    private fun longAction(code: Int): KeyAction = KeyMap.resolveLong(code, prefs.getString(KeyMap.LONG_PREF + KeyMap.normLong(code), null))

    private fun setLongAction(b: KeyMap.Btn, a: KeyAction) {
        prefs.edit().putString(KeyMap.LONG_PREF + b.code, a.id).apply()
    }

    private fun longLabel(b: KeyMap.Btn) = L.t(b.name) + "  →  " + L.t(longAction(b.code).label)

    private fun setKeyAction(b: KeyMap.Btn, a: KeyAction) {
        prefs.edit().putString(KeyMap.PREF + b.code, a.id).apply()
    }

    private fun keyLabel(b: KeyMap.Btn) = L.t(b.name) + "  →  " + L.t(keyAction(b.code).label)

    private fun refreshKeyButtons() {
        for ((i, kb) in KeyMap.buttons.withIndex()) keyBtns.getOrNull(i)?.text = keyLabel(kb)
        for ((i, kb) in KeyMap.longButtons.withIndex()) keyBtnsLong.getOrNull(i)?.text = longLabel(kb)
    }

    /** Выполняет действие, назначенное на кнопку пульта (при просмотре эфира). */
    private fun runKeyAction(a: KeyAction) {
        when (a) {
            KeyAction.NONE -> {}
            KeyAction.FAV -> cur?.let { toggleFav(it); hud() }
            KeyAction.SOUND -> {
                // Когда инфобар на экране, SOUND переводит фокус на активный значок ♫;
                // повторное нажатие —► значок EPG, третье — старое меню «Плеер».
                if (::btHudAudio.isInitialized && hudBox.visibility == View.VISIBLE && !osdBig) {
                    when {
                        !btHudAudio.hasFocus() && !badgeEpg.hasFocus() -> {
                            ui.removeCallbacks(hideHud); ui.postDelayed(hideHud, 8000)
                            focusHudAudio()
                        }
                        btHudAudio.hasFocus() -> focusHudEpg()
                        else -> openPlayerOptions()
                    }
                } else openPlayerOptions()
            }
            KeyAction.ASPECT -> cycleAspect()
            KeyAction.SEARCH -> openSearch()
            KeyAction.SUBS -> showSubs()
            KeyAction.AUDIO -> showAudio()
            KeyAction.INFO -> hud()
            KeyAction.SETTINGS -> openSetup()
            KeyAction.CHANNELS -> openChans()
            KeyAction.ARCHIVE -> openArch()
            KeyAction.PLAYPAUSE -> { player.playWhenReady = !player.playWhenReady; showSeek() }
            KeyAction.FWD -> if (arch != null) seekArch(30000) else player.seekTo(player.currentPosition + 30000)
            KeyAction.BACK30 -> if (arch != null) seekArch(-30000) else player.seekTo(maxOf(0L, player.currentPosition - 30000))
            KeyAction.PREV -> step(-1)
            KeyAction.NEXT -> step(1)
            KeyAction.LAST_CHANNEL -> playPreviousChannel()
            KeyAction.ARCH_BACK -> if (arch != null) seekArch(-30000) else openArch()
            KeyAction.ARCH_FWD -> if (arch != null) seekArch(30000) else openArch()
            KeyAction.REWIND -> if (!rewindProg()) openArch()
        }
    }

    private fun openSetup() {
        val pl = (prefs.getString("pl", "") ?: "").ifEmpty { getString(R.string.default_playlist) }
        etPl.setText(pl)
        // Раньше поле EPG оставалось пустым после запуска (или подставлялось из плейлиста),
        // а закрытие настроек записывало его обратно — адрес программы терялся.
        rebuildEpgFields()
        // В поле — только общий запасной адрес (для плейлистов без встроенной программы).
        // Встроенные url-tvg из плейлистов показываются в подменю «Телепрограммы из плейлистов»
        // и сюда не подставляются, чтобы не превращаться в общий адрес.
        val savedEpg = (prefs.getString("epg", "") ?: "").trim()
        etEpg.setText(savedEpg)
        tvSrv.text = srvLabel()
        tvLink.text = if (prefs.getString("devlinked", "")?.isNotEmpty() == true)
            L.t("Подключено к сайту — плейлистами можно управлять в браузере")
        else L.t("Не подключено к сайту. «Привязать устройство к сайту» — один раз привязать устройство.")
        updateLinkButton()
        btType.text = typeLabel()
        btSort.text = L.f("Порядок каналов: {0}", L.t(sortNames[sortMode].orEmpty()))
        btStart.text = startLabel()
        btOpenMode.text = openModeLabel()
        btZap.text = zapLabel()
        btWrap.text = wrapLabel()
        btOk.text = okLabel()
        btDim.text = dimLabel()
        btFont.text = fontLabel()
        btTheme.text = themeLabel()
        btLang.text = langLabel()
        btGlass.text = glassLabel()
        btTvos.text = tvosLabel()
        btClock.text = clockLabel()
        btEpgProfile.text = epgProfileLabel()
        refreshEpgStat()
        // новое меню: табы, первый таб "Источники" открыт по умолчанию
        selectSetupTab(0)
        renderGroupsCard()
        refreshUpdateUi()
        showPanel(setup)
        setup.scrollTo(0, 0)
        // фокус: если плейлиста нет — на кнопку «Добавить открытый плейлист», иначе на первый таб
        if (pl.isEmpty()) btOpenPlaylist.requestFocus() else setupTabButtons[0].requestFocus()
    }

    /** Сохраняет поля настроек (без перезагрузки плейлиста). */
    private fun persistSetup() {
        val newPl = etPl.text.toString().trim()
        val oldPl = prefs.getString("pl", "") ?: ""
        val newEpg = etEpg.text.toString().trim()
        val ed = prefs.edit()
        if (newPl != oldPl) ed.remove("srvn")   // адрес изменили вручную — имя сервера уже не то
        ed.putString("pl", newPl).putInt("tzm", tzMin()).putString("ct", ctype)
        // Не трогаем epg, если пользователь его не менял: пустое поле после открытия настроек
        // перезаписывало сохранённый адрес и уходило на сайт.
        if (newEpg != (prefs.getString("epg", "") ?: "")) ed.putString("epg", newEpg)
        ed.apply()
        persistEpgFields()
    }

    private fun langPref() = prefs.getString("lang", "auto") ?: "auto"

    private fun langLabel() = L.f("Язык: {0}", when (langPref()) {
        "ru" -> "Русский"
        "en" -> "English"
        else -> L.t("Автоматически (язык системы)")
    })

    /** Выбор языка. Тексты задаются при построении интерфейса, поэтому экран пересоздаётся (как при смене цветовой схемы). */
    private fun chooseLang() {
        val codes = listOf("auto", "ru", "en")
        showChoice(L.t("Язык"), listOf(L.t("Автоматически (язык системы)"), "Русский", "English"), codes.indexOf(langPref()).coerceAtLeast(0)) { w ->
            if (codes[w] != langPref()) {
                persistSetup()
                prefs.edit().putString("lang", codes[w]).putBoolean("reopen", true).apply()
                Session.keep = true
                recreate()
            }
        }
    }

    private fun themeLabel() = L.f("Цветовая схема: {0}", L.t(Theme.current.name))

    private fun glassLabel() =
        if (Glass.on) L.t("Стеклянный интерфейс: вкл (полупрозрачные панели и блики)")
        else L.t("Стеклянный интерфейс: выкл (сплошные тёмные панели)")

    private fun tvosLabel() =
        if (LiquidGlass.enabled) L.t("Анимации iOS27 (Liquid Glass): вкл")
        else L.t("Анимации iOS27 (Liquid Glass): выкл")
    private fun clockLabel() =
        if (clockOn) L.t("Часы: вкл") + " — " + clockPosLabel()
        else L.t("Часы: выкл")

    private fun clockPosLabel() = when (clockPos) {
        0 -> L.t("верхний левый")
        1 -> L.t("верхний правый")
        2 -> L.t("нижний левый")
        else -> L.t("нижний правый")
    }

    /** Стекло включается/выключается при построении экрана — пересоздаём активность (список остаётся в [Session]). */
    private fun toggleGlass() {
        persistSetup()
        prefs.edit().putBoolean("glass", !Glass.on).putBoolean("reopen", true).apply()
        Session.keep = true
        recreate()
    }

    /** Анимации tvOS подключаются при создании окна — пересоздаём активность (список остаётся в [Session]). */
    private fun toggleTvos() {
        persistSetup()
        // commit(): recreate() читает настройки сразу — apply() мог не успеть записать новое значение.
        prefs.edit().putBoolean("tvos", !LiquidGlass.enabled).putBoolean("reopen", true).commit()
        LiquidGlass.enabled = !LiquidGlass.enabled
        Session.keep = true
        recreate()
    }

    /** Выбор стеклянного интерфейса: как у остальных пунктов — отдельное окно со списком. */
    private fun chooseGlass() {
        showChoice(L.t("Стеклянный интерфейс"), listOf(L.t("Вкл"), L.t("Выкл")), if (Glass.on) 0 else 1) { w ->
            val on = (w == 0)
            if (on != Glass.on) {
                persistSetup()
                prefs.edit().putBoolean("glass", on).apply()
                Glass.on = on && Theme.current.id != "contrast"
                Glass.frostVideo = Glass.on
                refreshOsdBackgrounds()
                updateOsdFrostLoop()
                btGlass.text = glassLabel()
                if (Glass.on) frostFrame()
            }
        }
    }

    /** Выбор анимаций tvOS: как у остальных пунктов — отдельное окно со списком. */
    private fun chooseTvos() {
        showChoice(L.t("Анимации iOS27 (Liquid Glass)"), listOf(L.t("Вкл"), L.t("Выкл")), if (LiquidGlass.enabled) 0 else 1) { w ->
            val on = (w == 0)
            if (on != LiquidGlass.enabled) {
                persistSetup()
                // commit(): recreate() читает настройки сразу — apply() мог не успеть записать новое значение.
                prefs.edit().putBoolean("tvos", on).putBoolean("reopen", true).commit()
                LiquidGlass.enabled = on
                Session.keep = true
                recreate()
            }
        }
    }

    private fun chooseClock() {
        val opts = listOf(L.t("Часы: выкл"), L.t("Часы: вкл"))
        showChoice(L.t("Часы"), opts, if (clockOn) 1 else 0) { w ->
            clockOn = w == 1
            prefs.edit().putBoolean("clockon", clockOn).apply()
            btClock.text = clockLabel()
            updateClock()
            if (clockOn) {
                val posNames = listOf(L.t("верхний левый"), L.t("верхний правый"), L.t("нижний левый"), L.t("нижний правый"))
                showChoice(L.t("Расположение часов"), posNames, clockPos) { p ->
                    clockPos = p
                    prefs.edit().putInt("clockpos", clockPos).apply()
                    btClock.text = clockLabel()
                    updateClock()
                }
            }
        }
    }
    /**
     * Выбор цветовой схемы. Цвета задаются при построении интерфейса, поэтому экран пересоздаётся;
     * плейлист и программа передач при этом остаются в [Session] и заново не загружаются (поток запускается снова).
     */
    private fun chooseTheme() {
        showChoice(L.t("Цветовая схема"), Theme.all.map { L.t(it.name) }, Theme.all.indexOf(Theme.current)) { w ->
            val t = Theme.all[w]
            if (t !== Theme.current) {
                persistSetup()
                prefs.edit().putString("theme", t.id).putBoolean("reopen", true).apply()
                Session.keep = true
                recreate()
            }
        }
    }

    /**
     * Применяет поля источника и перезагружает только то, что изменилось: другая ссылка плейлиста
     * (или [forcePlaylist], или список каналов пуст) — плейлист; другой адрес программы или часовой пояс — только программу.
     * Результат: 2 — запущена загрузка плейлиста, 1 — только программы передач, 0 — ничего не изменилось.
     * Остальные настройки (шрифт, тема, порядок, группы…) применяются сразу и сами ничего не перезагружают.
     */
    private fun applySource(forcePlaylist: Boolean = false): Int {
        val oldPl = prefs.getString("pl", "") ?: ""
        val oldEpg = prefs.getString("epg", "") ?: ""
        val oldTz = tzMin()
        val newPl = etPl.text.toString().trim()
        val newEpg = etEpg.text.toString().trim()
        val newTz = tzMin()
        val ed = prefs.edit()
        if (newPl != oldPl) ed.remove("srvn")   // адрес изменили вручную — имя сервера уже не то
        ed.putString("pl", newPl).putInt("tzm", newTz)
        // Пишем EPG только если пользователь изменил поле. Раньше открытие/закрытие настроек
        // стирало адрес, взятый из плейлиста, и рассылало это изменение на сайт.
        if (newEpg != oldEpg) { ed.putString("epg", newEpg); pushDeviceAsync() }
        ed.apply()
        val epgFieldsChanged = persistEpgFields()
        if (epgFieldsChanged) pushDeviceAsync()
        if (newPl.isNotEmpty() && (newPl != oldPl || forcePlaylist || chans.isEmpty())) { loadAll(false, announce = newPl != oldPl || forcePlaylist); return 2 }
        if (chans.isNotEmpty() && (newEpg != oldEpg || newTz != oldTz || epgFieldsChanged)) {
            toast(L.t("Загрузка программы передач…"))
            epgStatus = L.t("загрузка…")
                    refreshEpgStat()
            val cs = chans; val g = loadGen.get()
            Thread { loadEpgNow(cs, plEpgUrl, false, newTz, g, silent = false) }.start()
            return 1
        }
        return 0
    }

    /** Закрывает настройки; изменённые поля источника применяются. */
    private fun closeSetup() {
        if (chans.isEmpty() && etPl.text.toString().trim().isEmpty()) { toast(L.t("Выберите сервер или впишите ссылку на плейлист")); return }
        applySource()
        hideKeyboardFor(setup)
        closePanels()
    }

    /** Подпись кнопки обновления в настройках: найденная новая версия или обычная проверка. */
    private fun refreshUpdateUi() {
        if (!::btUpd.isInitialized || !::updates.isInitialized) return
        val i = updates.available
        if (::tvUpdStat.isInitialized) tvUpdStat.text = L.t("Обновление программы: ") + updates.status
        btUpd.text = if (i != null) L.f("⇧ Установить обновление (сборка {0})", i.code) else L.t("Проверить обновления")
    }

    /* ---------- размер шрифта ---------- */
    private fun fontLabel() = L.f("Размер шрифта списков: {0}%  (◄ ► ±10)", fontPct)

    private fun setFont(v: Int) {
        fontPct = v.coerceIn(70, 160)
        UiScale.f = fontPct / 100f
        prefs.edit().putInt("fs", fontPct).apply()
        applyFont()
        btFont.text = fontLabel()
    }

    /** Применяет масштаб шрифта к плашкам, сообщениям и всем спискам. */
    private fun applyFont() {
        val f = UiScale.f
        hudT.textSize = 26f * f; hudP.textSize = 18f * f; hudN.textSize = 16f * f; hudLeft.textSize = 16f * f
        seekT.textSize = 18f * f; seekL.textSize = 16f * f; seekR.textSize = 16f * f
        toastTv.textSize = 18f * f
        chTitle.textSize = 20f * f; arTitle.textSize = 24f * f; arPrefix.textSize = 24f * f; arInfo.textSize = 14f * f
        for (l in listOf(grpList, chList, progList)) ad(l).notifyDataSetChanged()
    }

    /* ---------- пропорции картинки ---------- */
    private val aspectKeys = listOf("fit", "zoom", "fill", "r169", "r43")
    private val aspectNames get() = listOf(
        L.t("По размеру (без искажений)"), L.t("Увеличить (края обрезаются)"), L.t("Растянуть на весь экран"),
        L.t("16:9 (растянуть по центру)"), L.t("4:3 (растянуть по центру)")
    )

    private fun applyAspect() {
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        var width = -1
        pv.resizeMode = when (aspect) {
            "zoom" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            "fill" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            "r169" -> { width = minOf(w, h * 16 / 9); AspectRatioFrameLayout.RESIZE_MODE_FILL }
            "r43" -> { width = minOf(w, h * 4 / 3); AspectRatioFrameLayout.RESIZE_MODE_FILL }
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        val lp = pv.layoutParams as FrameLayout.LayoutParams
        lp.width = width; lp.height = -1; lp.gravity = Gravity.CENTER
        pv.layoutParams = lp
    }

    private fun setAspect(key: String) {
        aspect = key
        prefs.edit().putString("aspect", key).apply()
        applyAspect()
        toast(L.t("Картинка: ") + aspectNames[aspectKeys.indexOf(key).coerceAtLeast(0)])
    }

    private fun cycleAspect() = setAspect(aspectKeys[(aspectKeys.indexOf(aspect) + 1) % aspectKeys.size])

    private fun showAspect() =
        showChoice(L.t("Пропорции картинки"), aspectNames, aspectKeys.indexOf(aspect)) { setAspect(aspectKeys[it]) }

    /* ---------- звуковые дорожки и субтитры ---------- */
    private fun showChoice(title: String, items: List<String>, checked: Int, pick: (Int) -> Unit) {
        android.app.AlertDialog.Builder(this, R.style.GlassDialog)
            .setTitle(title)
            .setSingleChoiceItems(items.toTypedArray(), checked) { d, w -> d.dismiss(); pick(w) }
            .setNegativeButton(L.t("Закрыть"), null)
            .show()
    }

    private fun openPlayerOptions() {
        val items = listOf(
            L.t("♫ Звуковая дорожка…"), L.t("≡ Субтитры…"),
            L.t("▭ Пропорции: ") + aspectNames[aspectKeys.indexOf(aspect).coerceAtLeast(0)], L.t("⌕ Поиск канала…")
        )
        showChoice(L.t("Плеер"), items, -1) { when (it) { 0 -> showAudio(); 1 -> showSubs(); 2 -> showAspect(); else -> openSearch() } }
    }

    private class TrackOpt(val label: String, val group: Tracks.Group, val idx: Int, val selected: Boolean, val supported: Boolean)

    private fun trackLabel(f: Format, n: Int): String {
        val lab = f.label?.takeIf { it.isNotEmpty() }
        val lang = f.language?.takeIf { it.isNotEmpty() && it != "und" }?.let {
            val nm = Locale.forLanguageTag(it).getDisplayLanguage(Locale.getDefault())
            if (nm.isEmpty() || nm.equals(it, true)) it.uppercase() else nm.replaceFirstChar { c -> c.uppercase() }
        }
        val extra = ArrayList<String>()
        if (lab != null && lang != null && !lab.contains(lang, true)) extra.add(lang)
        if (f.channelCount > 0) extra.add(when (f.channelCount) { 1 -> L.t("моно"); 2 -> L.t("стерео"); 6 -> "5.1"; else -> L.f("{0} кан.", f.channelCount) })
        val base = lab ?: lang ?: L.f("Дорожка {0}", n)
        return if (extra.isEmpty()) base else base + " · " + extra.joinToString(", ")
    }

    private fun trackOpts(type: Int): List<TrackOpt> {
        val l = ArrayList<TrackOpt>()
        for (g in player.currentTracks.groups) {
            if (g.type != type) continue
            for (i in 0 until g.length) {
                val sup = g.isTrackSupported(i)
                val lab = trackLabel(g.getTrackFormat(i), l.size + 1) + if (!sup) " · " + L.t("нет декодера") else ""
                l.add(TrackOpt(lab, g, i, g.isTrackSelected(i), sup))
            }
        }
        return l
    }

    private fun showAudio() {
        val o = trackOpts(C.TRACK_TYPE_AUDIO)
        if (o.isEmpty()) { toast(L.t("Звуковые дорожки не найдены (поток ещё не запущен?)")); return }
        showChoice(L.t("Звуковая дорожка"), o.map { it.label }, o.indexOfFirst { it.selected }) { w ->
            val t = o[w]
            if (!t.supported) { toast(L.t("Для этой дорожки нет декодера")); return@showChoice }
            val lang = t.group.getTrackFormat(t.idx).language?.takeIf { it.isNotEmpty() && it != "und" }
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(t.group.mediaTrackGroup, t.idx))
                .setPreferredAudioLanguage(lang)
                .build()
            prefs.edit().putString("alang", lang ?: "").apply()
            toast(L.t("Звук: ") + t.label)
        }
    }

    private fun showSubs() {
        val o = trackOpts(C.TRACK_TYPE_TEXT)
        val off = C.TRACK_TYPE_TEXT in player.trackSelectionParameters.disabledTrackTypes
        if (o.isEmpty() && off) { toast(L.t("Субтитры в этом потоке не найдены")); return }
        val items = listOf(L.t("Выключены")) + o.map { it.label }
        val checked = if (off) 0 else o.indexOfFirst { it.selected } + 1
        showChoice(L.t("Субтитры"), items, checked) { w ->
            val b = player.trackSelectionParameters.buildUpon()
            if (w == 0) {
                b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                prefs.edit().putString("sub", "off").apply()
                toast(L.t("Субтитры выключены"))
            } else {
                val t = o[w - 1]
                if (!t.supported) { toast(L.t("Для этой дорожки нет декодера")); return@showChoice }
                val lang = t.group.getTrackFormat(t.idx).language?.takeIf { it.isNotEmpty() && it != "und" }
                b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(t.group.mediaTrackGroup, t.idx))
                    .setPreferredTextLanguage(lang)
                prefs.edit().putString("sub", lang ?: "on").apply()
                toast(L.t("Субтитры: ") + t.label)
            }
            player.trackSelectionParameters = b.build()
        }
    }

    /** Запомненный язык звука и режим субтитров применяются ко всем следующим каналам. */
    private fun applyTrackPrefs() {
        val b = player.trackSelectionParameters.buildUpon()
        prefs.getString("alang", "")?.takeIf { it.isNotEmpty() }?.let { b.setPreferredAudioLanguage(it) }
        val sub = prefs.getString("sub", "off") ?: "off"
        if (sub == "off") b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        else { b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false); if (sub != "on") b.setPreferredTextLanguage(sub) }
        player.trackSelectionParameters = b.build()
    }

    /* ---------- поиск и номера каналов ---------- */
    /** Каналы с номерами: все нескрытые, в выбранном порядке. */
    private fun numList(): List<Channel> = ordered().filter { !isHiddenChannel(it) }

    private fun searchIn(all: List<Channel>): List<Channel> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val nq = Iptv.norm(q)
        val lq = q.lowercase()
        return all.filter { c ->
            (nq.isNotEmpty() && Iptv.norm(c.name).contains(nq)) || c.name.lowercase().contains(lq) ||
                (nq.isNotEmpty() && Iptv.norm(c.group).contains(nq)) || c.group.lowercase().contains(lq)
        }
    }

    /** Открывает поиск каналов: значок ⌕ в главном меню, кнопка «Поиск» на пульте или пункт в настройках. */
    private fun openSearch() = openFind()

    private fun openFind() {
        if (chans.isEmpty()) { toast(L.t("Сначала загрузите плейлист")); return }
        if (chPanel.visibility != View.VISIBLE) openChans(syncCur = false)
        if (!findActive) {
            findPrevGrp = grp
            findPrevGroups = groupsOpen
            findActive = true
            findBar.visibility = View.VISIBLE
            setGroupsOpen(false)
            grp = G_FIND
            query = ""
            etFind.setText("")
            renderChans()
            if (shown.isNotEmpty()) chList.setSelection(0)
        }
        setRailHint(null)
        refreshTitle()
        refreshRail()
        etFind.requestFocus()
        // системная клавиатура: на приставке без неё поле всё равно можно заполнить её экранной раскладкой
        etFind.postDelayed({
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(etFind, InputMethodManager.SHOW_IMPLICIT)
        }, 200)
    }

    /** Закрывает поиск и возвращает группу, которая была до него. */
    private fun closeFind() {
        if (!findActive) return
        finishFind()
        renderChans()
        setGroupsOpen(findPrevGroups)
        refreshTitle()
        if (findPrevGroups) grpList.requestFocus() else {
            val i = curInShown()
            chList.setSelection(if (i >= 0) i else 0)
            chList.requestFocus()
        }
    }

    /** Сбрасывает режим поиска, не трогая список: нужен после выбора канала, когда панель уже закрывается. */
    private fun finishFind() {
        if (!findActive) return
        findActive = false
        ui.removeCallbacks(findRun)
        hideKeyboard()
        findBar.visibility = View.GONE
        etFind.setText("")
        query = ""
        grp = findPrevGrp ?: G_ALL
        if (grp == G_FIND || (grp != G_ALL && grp != G_FAV && grp != G_HIST && !validGroup(grp))) grp = G_ALL
        setGroupsOpen(false)
        refreshRail()
    }

    private fun hideKeyboard() {
        if (!::etFind.isInitialized) return
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        imm.hideSoftInputFromWindow(etFind.windowToken, 0)
    }

    /** Показывает экранную клавиатуру для поля ввода: на ТВ по одному фокусу она не открывается. */
    private fun showKeyboard(v: View) {
        v.post {
            if (!v.hasFocus()) v.requestFocus()
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return@post
            imm.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    /** Прячет клавиатуру, когда фокус уходит с поля ввода на кнопку. */
    private fun hideKeyboardFor(v: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        imm.hideSoftInputFromWindow(v.windowToken, 0)
    }

    private val numRun = Runnable { commitNum() }

    private fun typeDigit(d: Int) {
        if (numBuf.length >= 4) numBuf.setLength(0)
        numBuf.append(d)
        numTv.text = numBuf.toString(); numTv.visibility = View.VISIBLE
        frostFrame()
        ui.removeCallbacks(numRun); ui.postDelayed(numRun, 1800)
    }

    private fun commitNum() {
        ui.removeCallbacks(numRun)
        val n = numBuf.toString().toIntOrNull()
        numBuf.setLength(0); numTv.visibility = View.GONE
        if (n == null) return
        val l = numList()
        if (n in 1..l.size) { zapGrp = null; playChan(l[n - 1]) } else toast(L.f("Нет канала №{0}", n))
    }

    /* ---------- история и запоминание позиции в архиве ---------- */
    private fun addHist(c: Channel) {
        history.remove(c.okey); history.add(0, c.okey)
        while (history.size > 30) history.removeAt(history.size - 1)
        prefs.edit().putString("hist", history.joinToString("\n")).apply()
    }

    /** Переключает на самый недавно просмотренный канал, отличный от текущего. */
    private fun playPreviousChannel() {
        val current = cur ?: return
        val key = history.firstOrNull { it != current.okey && chans.any { c -> c.okey == it } }
        val previous = key?.let { k -> chans.firstOrNull { it.okey == k } }
        if (previous == null) {
            toast(L.t("Нет предыдущего просмотренного канала"))
            return
        }
        playChan(previous)
    }

    private fun arcKey(c: Channel, p: Prog) = c.okey + "@" + p.s

    /** Запоминает, на каком месте остановились в архивной передаче (не больше 20 передач). Начало и конец (≈1 мин) не запоминаются. */
    private fun saveArcPos() {
        if (restoring) return
        val a = arch ?: return
        val c = arcOwner ?: return
        if (readyMode == null) return
        if (a.e > now()) return   // передача ещё идёт (перемотка прямого эфира): запоминать нечего
        val pos = player.currentPosition
        val total = (a.e - a.s) * 1000
        val k = arcKey(c, a)
        resume.remove(k)
        if (pos > 60000 && pos < total - 60000) resume[k] = pos
        while (resume.size > 20) resume.remove(resume.keys.first())
        prefs.edit().putString("resume", resume.entries.joinToString("\n") { "${it.value}|${it.key}" }).apply()
    }

    /* ---------- телепрограмма всех каналов (сетка) ---------- */

    /** Каналы текущей группы (то, что видно в списке слева); при пустой группе — все каналы. */
    private fun epgAllChannels(): List<Channel> {
        val base = ordered().filter { !isHiddenChannel(it) }
        val inGroup = when {
            grp == G_FAV -> base.filter { isFav(it) }
            grp == G_HIST -> { val m = base.associateBy { it.okey }; history.mapNotNull { m[it] } }
            grp == G_ALL -> base
            else -> base.filter { it.group == grp }
        }
        return if (inGroup.isEmpty()) base else inGroup
    }

    /** Доступен ли архив для передачи [p] канала [c] (глубина архива по умолчанию — 7 дней). */
    private fun epgArchiveAvailable(c: Channel, p: Prog): Boolean {
        val n = now()
        if (p.e > n) return false
        if (p.s < n - 8 * 86400L) return false   // запас: 8 дней, даже если канал без deep archive
        return Iptv.arcCandidates(c, p.s, p.e, ctype).isNotEmpty()
    }

    /**
     * Самая ранняя передача канала — нижняя граница окна сетки.
     * Список уже отсортирован по началу в [Iptv.parseEpg], поэтому берём первый элемент.
     * Раньше здесь было «сейчас − 4 часа», из-за чего архив листался только на 3 передачи.
     */
    private fun epgAllFloor(list: List<Prog>): Long = list.firstOrNull()?.s ?: 0L

    /** Перерисовывает сетку по текущим [epgAllRows]/[epgAllStart]. */
    private fun renderEpgAll() {
        val v = epgAll ?: return
        if (epgAllRows.isEmpty()) return
        if (epgAllRow !in epgAllRows.indices) epgAllRow = 0
        ensureEpgSelection()
        val rows = epgAllRows.map { c ->
            val list = epg[ c.eid ] ?: emptyList()
            AllEpgView.ChannelRow(c, list, favorite = isFav(c))
        }
        v.setData(rows, epgAllStart, epgAllSpan, epgAllRow, epgAllProg, epgAllKind,
            archiveMark = { c, p -> epgArchiveAvailable(c, p) },
            reminderMark = { c, p -> hasReminder(c, p) },
            dateLabel = { t -> dateLabel(t) })
    }

    /** Выбрана передача или нет — обновляем тип и держим её в окне. */
    private fun ensureEpgSelection() {
        val c = epgAllRows.getOrNull(epgAllRow) ?: return
        val l = epg[c.eid] ?: emptyList()
        if (l.isEmpty()) { epgAllProg = null; epgAllKind = AllEpgView.Kind.LIVE; return }
        // Если выбранной передачи нет в списке — берём текущую.
        if (epgAllProg == null || EpgAllLogic.indexOf(l, epgAllProg) < 0) {
            epgAllProg = l.getOrNull(EpgAllLogic.currentIndex(l, now()))
        }
        val p = epgAllProg ?: return
        val n = now()
        epgAllKind = when {
            p.s <= n && n < p.e -> AllEpgView.Kind.LIVE
            p.e <= n -> if (epgArchiveAvailable(c, p)) AllEpgView.Kind.ARCHIVE else AllEpgView.Kind.OLD
            else -> AllEpgView.Kind.FUTURE
        }
        val floor = epgAllFloor(l)
        // Текущая передача — «сейчас» строго по центру; архив/будущее — просто держим в окне.
        epgAllStart = if (epgAllKind == AllEpgView.Kind.LIVE)
            EpgAllLogic.centerOnTime(n, epgAllSpan, floor)
        else EpgAllLogic.reveal(p, epgAllStart, epgAllSpan, floor)
    }

    /** Ставит фокус на текущую передачу канала [c]. */
    private fun focusEpgCurrent(c: Channel) {
        val l = epg[c.eid] ?: emptyList()
        epgAllProg = l.getOrNull(EpgAllLogic.currentIndex(l, now()))
        epgAllKind = AllEpgView.Kind.LIVE
    }

    /** Открыть сетку телепрограммы: каналы текущей группы, окно вокруг текущего времени. */
    private fun openEpgAll() {
        if (chans.isEmpty()) { toast(L.t("Сначала загрузите плейлист")); return }
        if (epgAll == null) {
            epgAll = AllEpgView(this).apply {
                visibility = View.GONE
                alpha = 0f
                onRowClick = { row, p ->
                    epgAllRow = row
                    epgAllProg = p
                    ensureEpgSelection()
                    epgAllMenu()
                }
            }
            root.addView(epgAll, FrameLayout.LayoutParams(-1, -1))
        }
        epgAllRows = epgAllChannels()
        if (epgAllRows.isEmpty()) { toast(L.t("Нет каналов для показа")); return }
        epgAllRow = epgAllRows.indexOfFirst { it === cur }.takeIf { it >= 0 } ?: 0
        val n = now()
        // «Сейчас» — по центру правого блока передач.
        epgAllStart = EpgAllLogic.centerOnTime(n, epgAllSpan, 0L)
        focusEpgCurrent(epgAllRows[epgAllRow])
        renderEpgAll()
        epgAll?.visibility = View.VISIBLE
        SpringAnim.appear(epgAll!!, SpringAnim.CENTER)
        // Сетка сама рисует выделение — пластина iOS27 поверх неё только мешает.
        LiquidGlass.suppressed = true
        glassPlate?.reset()
        refreshRail()
    }

    private fun closeEpgAll() {
        epgAll?.visibility = View.GONE
        LiquidGlass.suppressed = false
        glassPlate?.reset()   // вернуть пластину без перелёта от старой позиции
        refreshRail()
    }

    /** OK в сетке: действие зависит от типа выбранной передачи. */
    private fun epgAllMenu() {
        val c = epgAllRows.getOrNull(epgAllRow) ?: return
        val p = epgAllProg
        if (p == null) { toast(L.t("Для этого канала нет программы передач")); return }
        when (epgAllKind) {
            // Из сетки всегда убираем и саму сетку, и список каналов: экран остаётся на эфире/архиве.
            AllEpgView.Kind.LIVE -> { setZap(); closePanels(); playChan(c); closeEpgAll() }
            // Архив запускаем сразу, без мигания прямым эфиром этого канала.
            AllEpgView.Kind.ARCHIVE -> {
                setZap(); closePanels(); playChan(c, start = false); closeEpgAll(); playArch(p)
            }
            AllEpgView.Kind.FUTURE -> futureProgDialog(c, p)
            AllEpgView.Kind.OLD -> showProgDescription(p)
        }
    }

    /**
     * Будущая передача — диалог без описания с двумя действиями:
     * «Напомнить» — в начале передачи окно с отменой и обратным отсчётом 10 секунд;
     * «Переключить автоматически» — в начале передачи сразу включить канал, без окна.
     */
    private fun futureProgDialog(c: Channel, p: Prog, fromGrid: Boolean = true) {
        val text = hm(p.s) + "–" + hm(p.e) + "\n" + L.f("{0} мин", EpgAllLogic.minutes(p))
        val existing = reminderItem(c, p)
        // Первая кнопка снимает уже установленное напоминание (обычное или авто).
        val remindLabel = if (existing != null) L.t("Снять напоминание") else L.t("Напомнить о передаче")
        val autoLabel = if (existing?.auto == true) L.t("Отменить автопереключение") else L.t("Переключить автоматически")
        // После выбора обновляем тот список, из которого открыли диалог.
        val refresh = {
            if (fromGrid) renderEpgAll() else renderProgs(p)
        }
        android.app.AlertDialog.Builder(this@MainActivity, R.style.GlassDialog)
            .setTitle(p.title)
            .setMessage(text)
            .setPositiveButton(remindLabel) { _, _ ->
                if (existing != null) removeReminder(c, p) else toggleReminder(c, p, auto = false)
                refresh()
            }
            .setNeutralButton(autoLabel) { _, _ ->
                if (existing?.auto == true) removeReminder(c, p) else toggleReminder(c, p, auto = true)
                refresh()
            }
            .setNegativeButton(L.t("Отмена"), null)
            .show()
    }

    /** Прошедшая передача без архива — только описание. */
    private fun showProgDescription(p: Prog) {
        val text = buildString {
            append(hm(p.s)).append("–").append(hm(p.e))
            if (p.description.isNotEmpty()) append("\n\n").append(p.description)
        }
        android.app.AlertDialog.Builder(this@MainActivity, R.style.GlassDialog)
            .setTitle(p.title)
            .setMessage(text)
            .setPositiveButton(L.t("OK"), null)
            .show()
    }

    /**
     * ◄/► с удержанием: первое нажатие срабатывает сразу, а повторы — не чаще раза в 120 мс,
     * чтобы стрелка не проскакивала десятки передач за секунду.
     */
    private fun moveEpgAllHeld(dr: Int, repeat: Int) {
        val t = SystemClock.uptimeMillis()
        if (repeat > 0 && t - lastEpgAllNav < 120L) return
        lastEpgAllNav = t
        moveEpgAll(dr, 0)
    }

    /** Перемещение фокуса в сетке: ↑/↓ — каналы, ←/→ — передачи этого канала. */
    private fun moveEpgAll(dr: Int, rowDelta: Int) {
        if (rowDelta != 0) {
            epgAllRow = (epgAllRow + rowDelta).coerceIn(0, epgAllRows.size - 1)
            focusEpgCurrent(epgAllRows[epgAllRow])
        } else if (dr != 0) {
            val c = epgAllRows[epgAllRow]
            val l = epg[c.eid] ?: emptyList()
            epgAllProg = EpgAllLogic.neighbor(l, epgAllProg, dr, now())
            epgAllProg?.let {
                epgAllStart = EpgAllLogic.reveal(it, epgAllStart, epgAllSpan, epgAllFloor(l))
            }
        }
        renderEpgAll()
    }

    /* ---------- воспроизведение ---------- */
    private fun playUrl(url: String, hls: Boolean = false) {
        archChecked = false; archPosFixed = false
        lastUrl = url; triedHls = hls
        val mi = MediaItem.Builder().setUri(url)
        // Явно помечаем HLS и по пути до '?' — иначе ссылка вида index.m3u8?token=… не распознаётся
        // как плейлист (расширение не в конце строки), и плеер висит в буферизации.
        val isHls = hls || url.substringBefore('?').substringBefore('#').endsWith(".m3u8", ignoreCase = true)
        if (isHls) mi.setMimeType(MimeTypes.APPLICATION_M3U8)
        // архив: начинаем с запомненной позиции (или с места обрыва при переподключении)
        if (arch != null && startPos > 0) player.setMediaItem(mi.build(), startPos) else player.setMediaItem(mi.build())
        player.prepare()
        player.playWhenReady = true
    }

    /** Новое воспроизведение: сбрасывает отложенные повторы и состояние восстановления. */
    private fun startUrl(url: String) {
        ui.removeCallbacks(retryRun)
        ui.removeCallbacks(stallRun)
        ui.removeCallbacks(showBuf); bufView.visibility = View.GONE
        retries = 0
        readyMode = null
        playUrl(url)
    }

    /** Планирует переподключение с нарастающей паузой (1, 2, 4, 8, 8 с). false — попытки исчерпаны. */
    private fun scheduleRetry(): Boolean {
        if (lastUrl.isEmpty() || retries >= maxRetries) return false
        retries++
        if (arch != null && readyMode != null && player.currentPosition >= 0) startPos = player.currentPosition
        retryHls = readyMode == true
        toast(L.f("Связь потеряна, повтор {0} из {1}…", retries, maxRetries))
        ui.removeCallbacks(retryRun)
        ui.postDelayed(retryRun, minOf(1000L shl (retries - 1), 8000L))
        return true
    }

    /** [start] —false, когда сразу после выбора канала включится архив: эфир на секунду не включаем. */
    private fun playChan(c: Channel, start: Boolean = true) {
        saveArcPos()
        cur = c; arch = null; arcCands = emptyList(); startPos = 0L
        hideSeek.run()
        val plKey = Integer.toHexString((prefs.getString("pl", "") ?: "").hashCode())
        prefs.edit().putInt("last", c.idx).putString("lastk", c.okey)
            .putString("lastk_$plKey", c.okey).apply()
        addHist(c)
        if (start) startUrl(c.url)
        hud()
    }

    /** Конечный адрес после редиректов для [u] (если плеер уже открывал его). */
    private fun resolvedUrl(u: String): String? {
        var x = urlRedirects[u] ?: return null
        repeat(4) {
            val n = urlRedirects[x] ?: return x
            if (n == x) return x
            x = n
        }
        return x
    }

    /** [from] — с какой позиции (мс) начать; null — с запомненной. [announce] — показывать сообщение «Архив: …». */
    private fun playArch(p: Prog, from: Long? = null, announce: Boolean = true) {
        val c = cur ?: return
        saveArcPos()
        arch = p; arcOwner = c
        val pref = prefs.getInt("arcv_" + Iptv.hostOf(c.url), -1)
        val cands = Iptv.arcCandidates(c, p.s, p.e, ctype, resolvedUrl(c.url))
        // Поток шёл через редирект: сначала пробуем архив на конечном сервере, а старую
        // запомненную цифру для исходного адреса не применяем — она от нерабочего формата.
        arcCands = if (cands.any { it.first >= 10 }) cands.sortedByDescending { it.first == pref && pref >= 10 }
        else cands.sortedByDescending { it.first == pref }
        arcIdx = 0
        startPos = from ?: (resume[arcKey(c, p)] ?: 0L)
        startUrl(arcCands[0].second)
        hud()
        if (announce) toast(if (startPos > 0) L.f("Архив: продолжаю с {0} · {1}", fmtT(startPos), p.title) else L.t("Архив: ") + hm(p.s) + " " + p.title)
    }

    /**
     * Проверка после READY в архиве: открылся ли действительно архив (VOD с перемоткой), а не прямой эфир,
     * и та ли позиция. Если вариант отдал эфир — пробуем следующий; рабочий формат запоминаем только после проверки.
     */
    private fun checkArchiveReady() {
        val a = arch ?: return
        val c = arcOwner ?: cur ?: return
        if (archChecked) return
        archChecked = true
        val live = player.isCurrentMediaItemLive
        val seekable = player.isCurrentMediaItemSeekable
        val dur = player.duration
        val pos = player.currentPosition
        val total = (a.e - a.s) * 1000
        val fmt = arcCands.getOrNull(arcIdx)?.first ?: -1
        // Live-плейлист (без ENDLIST) с коротким/неизвестным окном — это эфир, а не архив
        if (total > 60000 && live && (dur <= 0 || dur < 120000)) { archiveFallback(); return }
        if (total > 60000 && !seekable && dur <= 0) { archiveFallback(); return }
        // Позиция могла не примениться (сервер отдал окно с другим началом) — один раз пробуем seekTo
        if (startPos > 0 && pos >= 0 && kotlin.math.abs(pos - startPos) > 15000 && !archPosFixed) {
            archPosFixed = true
            player.seekTo(startPos)
        }
        prefs.edit().putInt("arcv_" + Iptv.hostOf(c.url), fmt).apply()
    }

    /**
     * Вариант архива не подошёл: пробуем следующий вариант ссылки, а если варианты кончились —
     * возвращаемся в прямой эфир с короткой подсказкой.
     */
    private fun archiveFallback() {
        if (arcIdx + 1 < arcCands.size) {
            arcIdx++
            ui.removeCallbacks(retryRun); retries = 0; readyMode = null
            toast(L.f("Архив: пробую другой формат ({0} из {1})…", arcIdx, arcCands.size - 1))
            playUrl(arcCands[arcIdx].second)
            return
        }
        val back = arcOwner ?: cur
        if (back != null) {
            playChan(back)
            toast(L.t("Архив этой передачи недоступен"))
        }
    }

    /** Листать ↑/↓ по списку, выбранному в панели (группа / избранное)? По умолчанию — да; иначе по всем каналам. */
    /** OK при просмотре: true — показать инфобар канала (повторное OK открывает список), false — сразу открыть список каналов. */
    private fun okInfo() = prefs.getString("okact", "info") != "list"

    private fun okLabel() = L.t("OK при просмотре: ") + if (okInfo()) L.t("инфобар канала (долгое OK — фокус на кнопки)") else L.t("список каналов")

    /** Инфобар канала виден (в архиве — панель перемотки). */
    private fun osdVisible() = hudBox.visibility == View.VISIBLE || seekBox.visibility == View.VISIBLE || osdPanel.visibility == View.VISIBLE

    /** Инфобар канала с полосой прогресса передачи; в архиве — панель перемотки с позицией воспроизведения. */
    private fun showOsd() { if (arch != null) showSeek() else hud() }

    /* ---------- панель описания передачи ---------- */

    /**
     * Показывает над плашкой канала панель с описанием передачи — почти на весь экран.
     * Плашка канала остаётся на месте. Открывается вторым OK в прямом эфире и долгим OK в архиве.
     */
    private fun expandOsd() {
        // Открываем панель — снимаем фокус с полосы и значков инфобара, чтобы пластина не висела под панелью.
        releaseHudFocus()
        val c = cur ?: return
        val p = arch ?: nowProg(c) ?: run {
            toast(L.t("Для текущего канала нет программы передач"))
            return
        }
        osdProg = p
        osdNoArchHint = false
        ui.removeCallbacks(hideHud)          // пока панель открыта, плашка сама не скрывается
        hudBox.visibility = View.VISIBLE     // плашка канала остаётся под панелью
        frostFrame()
        fillOsdBig(p)
        osdBig = true
        // панель стоит вплотную над плашкой: нижний отступ = отступ плашки + её высота
        val lp = osdPanel.layoutParams as FrameLayout.LayoutParams
        lp.bottomMargin = dp(28) + (if (hudBox.height > 0) hudBox.height else dp(96)) + dp(10)
        lp.height = 0
        osdPanel.layoutParams = lp
        osdPanel.visibility = View.VISIBLE
        updateClock()
        osdPanel.alpha = 0f
        osdPanel.animate().alpha(1f).setDuration(if (LiquidGlass.enabled) 220L else 0L).start()
        // с описанием — до самого верха экрана; без описания — только под содержимое, без пустоты
        val target = if (p.description.isNotEmpty()) osdFullHeight() else osdNaturalHeight()
        animateOsd(0, target, wrap = false, hideAtEnd = false)
    }

    /** Убирает панель описания — плашка остаётся, фокус возвращается на полосу прогресса. */
    private fun collapseOsd() {
        if (!osdBig) return
        osdBig = false
        osdProg = null
        osdPanel.animate().cancel()
        osdPanel.animate().alpha(0f).setDuration(if (LiquidGlass.enabled) 160L else 0L).start()
        // панель убирается сразу из обработки нажатий — отпускание кнопки уже до неё не дойдёт
        animateOsd(osdPanel.height, 0, wrap = false, hideAtEnd = true)
        keepHudAlive(4500L)
        updateClock()
        focusHudBar()
    }

    /** Мгновенно убирает панель описания без анимации. */
    private fun resetOsdBig() {
        osdAnim?.cancel(); osdAnim = null
        osdBig = false
        osdProg = null
        osdPanel.animate().cancel()
        osdPanel.visibility = View.GONE
        osdPanel.alpha = 1f
        updateOsdFrostLoop()
        updateClock()
        val lp = osdPanel.layoutParams as FrameLayout.LayoutParams
        lp.height = 0
        osdPanel.layoutParams = lp
    }

    /** Высота панели с описанием: от низа плашки до 28 dp от верхнего края экрана. */
    private fun osdFullHeight(): Int {
        val bottom = dp(28) + (if (hudBox.height > 0) hudBox.height else dp(96)) + dp(10)
        return resources.displayMetrics.heightPixels - dp(28) - bottom
    }

    /** Высота панели по содержимому — чтобы без описания она не растягивалась в пустоту. */
    private fun osdNaturalHeight(): Int {
        val w = resources.displayMetrics.widthPixels - dp(40)
        osdPanel.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        return osdPanel.measuredHeight
    }

    /** Плавно меняет высоту панели — пружиной, если включены «Анимации tvOS». */
    private fun animateOsd(from: Int, target: Int, wrap: Boolean, hideAtEnd: Boolean) {
        osdAnim?.cancel(); osdAnim = null
        val lp = osdPanel.layoutParams as FrameLayout.LayoutParams
        fun finish() {
            lp.height = if (wrap) FrameLayout.LayoutParams.WRAP_CONTENT else target
            osdPanel.layoutParams = lp
            if (hideAtEnd) { osdPanel.visibility = View.GONE; osdPanel.alpha = 1f }
            osdAnim = null
        }
        if (!LiquidGlass.enabled || from == target) { finish(); return }
        val lo = minOf(from, target); val hi = maxOf(from, target)
        lp.height = from            // стартуем с текущей высоты, без «прыжка» на первом кадре
        osdPanel.layoutParams = lp
        val a = android.animation.ValueAnimator.ofInt(from, target).apply {
            duration = 320
            interpolator = SpringAnim.interpolator
        }
        a.addUpdateListener {
            lp.height = (it.animatedValue as Int).coerceIn(lo, hi)
            osdPanel.layoutParams = lp
        }
        a.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) { finish() }
        })
        osdAnim = a
        a.start()
    }

    /** Заполняет панель описания данными передачи [p]; плашка канала не меняется. */
    private fun fillOsdBig(p: Prog) {
        val c = cur ?: return
        osdTitle.text = "${hm(p.s)}–${hm(p.e)}  ${p.title}"
        osdDesc.text = p.description
        osdScroll.visibility = if (p.description.isNotEmpty()) View.VISIBLE else View.GONE
        osdScroll.scrollTo(0, 0)
        val many = osdPrograms(c, p).size > 1
        val fut = p.s > now()
        val play = canPlayOsd(p)
        val ok = when {
            fut -> if (hasReminder(c, p)) L.t("OK — снять напоминание") else L.t("OK — напомнить")
            play -> "OK — " + L.t("Смотреть")
            else -> ""
        }
        osdHint.text = (if (many) "◄ ► — " + L.t("другие передачи") else "") +
            (if (ok.isNotEmpty()) (if (many) "   ·   " else "") + ok else "")
        osdHint.visibility = if (osdHint.text.isEmpty()) View.GONE else View.VISIBLE
    }

    /** Можно ли включить показанную передачу из архива (текущий прямой эфир и так играет). */
    private fun canPlayOsd(p: Prog): Boolean {
        val c = cur ?: return false
        val t = now()
        if (arch == null && t in p.s until p.e) return false
        return Iptv.arcCandidates(c, p.s, p.e, ctype).isNotEmpty()
    }

    /** OK в развёрнутой панели: на будущей передаче ставит/снимает напоминание, на прошедшей — включает архив. */
    private fun okOsd() {
        val p = osdProg ?: return
        val c = cur ?: return
        if (p.s > now()) {
            toggleReminder(c, p)
            fillOsdBig(p)
            return
        }
        if (canPlayOsd(p)) playArch(p) else collapseOsd()
    }

    /**
     * Передачи канала для панели описания: прошедшие, доступные в архиве, текущая и будущие.
     * Сортировка по времени — ◄ уводит в прошлое, ► — в будущее.
     */
    private fun osdPrograms(c: Channel, base: Prog): List<Prog> {
        val n = now()
        val eid = c.eid   // eid может обновиться в фоне — фиксируем копию
        val l = (epg[eid] ?: emptyList())
            .filter { it.e > n || Iptv.arcCandidates(c, it.s, it.e, ctype).isNotEmpty() }
            .sortedBy { it.s }
        return if (l.none { it.s == base.s && it.e == base.e }) (l + base).sortedBy { it.s } else l
    }

    /** ◄ ► в развёрнутой панели: предыдущая / следующая передача этого канала (архив — текущая — будущее). */
    private fun stepOsdArchive(dir: Int) {
        val c = cur ?: return
        val p = osdProg ?: return
        val l = osdPrograms(c, p)
        val i = l.indexOfFirst { it.s == p.s && it.e == p.e }
        if (l.size <= 1) {
            if (!osdNoArchHint) { osdNoArchHint = true; toast(L.t("Архив для этого канала недоступен")) }
            return
        }
        val j = i + dir
        if (i < 0 || j !in l.indices) {
            toast(if (dir < 0) L.t("Раньше передач нет") else L.t("Позже передач нет"))
            return
        }
        osdProg = l[j]
        fillOsdBig(l[j])
        // с описанием — почти весь экран; без описания — только под содержимое, без пустоты
        val target = if (l[j].description.isNotEmpty()) osdFullHeight() else osdNaturalHeight()
        animateOsd(osdPanel.height, target, wrap = false, hideAtEnd = false)
    }

    /** ▲▼ в развёрнутой панели: прокрутка длинного описания. */
    private fun scrollOsdDesc(dir: Int) {
        if (osdScroll.visibility != View.VISIBLE) return
        osdScroll.smoothScrollBy(0, dir * dp(72))
    }

    private fun zapByList() = prefs.getString("zapm", "list") != "all"

    private fun zapLabel() = L.t("Листать ↑/↓: ") + if (zapByList()) L.t("по выбранному списку (группа, избранное)") else L.t("по всем каналам, по порядку номеров")

    private fun zapWrap() = prefs.getBoolean("zapwrap", false)

    private fun wrapLabel() = L.t("Прокрутка списка каналов: ") + if (zapWrap()) L.t("да") else L.t("нет")
    /** Запоминает, из какого списка выбран канал: дальше ↑/↓ листают именно его. */
    private fun setZap() { zapGrp = grp; zapSnap = shown }

    /** Список для ↑/↓, каждый раз собирается заново: всегда совпадает с тем, что видно в панели (сортировка, избранное, свой порядок). */
    private fun zapList(): List<Channel> {
        val g = zapGrp ?: return emptyList()
        val sk = srcSel(g)
        return when {
            g == G_ALL -> emptyList()
            g == G_FAV -> ordered().filter { isFav(it) }
            g == G_HIST || g == G_FIND -> zapSnap
            sk != null -> ordered().filter { it.src == sk && (srcGrp(g).isEmpty() || it.group == srcGrp(g)) }
            g in categories.names() -> ordered().filter { categories.contains(g, it.okey) }
            else -> ordered().filter { it.group == g }
        }
    }

    /** ↑/↓: строго по порядку, на один канал за нажатие. */
    private fun step(d: Int) {
        // лишние события кнопки, пришедшие сразу следом за нажатием, игнорируем
        val t = android.os.SystemClock.uptimeMillis()
        if (t - lastStepAt < 250) return
        lastStepAt = t
        val all = ordered()
        var l = if (zapByList()) zapList() else emptyList()
        // своя группа или группа источника: не уходим в общий список, даже если канал в ней один
        val insideGroup = zapGrp?.let { srcSel(it) != null || it in categories.names() } == true
        if (l.isEmpty() && !insideGroup) l = numList()
        if (l.isEmpty() && !insideGroup) l = all
        if (l.isEmpty()) return
        val i = l.indexOfFirst { it === cur }
        val n: Channel
        if (i >= 0) {
            val ni = i + d
            n = if (ni in l.indices) l[ni]
                else if (zapWrap()) l[(ni + l.size) % l.size]
                else return   // без замыкания — стоим на краю списка
        }
        else {
            // текущего канала нет в списке (например, убран из избранного): берём ближайший канал списка в нужную сторону по общему порядку
            val inList = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Channel, Boolean>()).apply { addAll(l) }
            val ai = all.indexOfFirst { it === cur }
            if (ai < 0) n = if (d > 0) l[0] else l[l.size - 1]
            else {
                var found: Channel? = null
                for (k in 1..all.size) {
                    val c = all[((ai + (if (d > 0) k else -k)) % all.size + all.size) % all.size]
                    if (c in inList) { found = c; break }
                }
                n = found ?: l[0]
            }
        }
        playChan(n)
    }

    /* ---------- файлы ---------- */
    private fun archType(ch: Channel? = cur): String {
        val c = ch ?: return ctype
        return c.ctype.ifEmpty { if (c.csrc.isNotEmpty()) "default" else ctype }
    }

    /** Подключённые источники: адреса плейлистов и «local:метка» через перевод строки. Старая настройка «pl» тоже подходит. */
    private fun selectedList(): List<String> {
        val s = (prefs.getString("selected_playlists", "") ?: "").trim()
        val base = s.ifEmpty { prefs.getString("pl", "") ?: "" }
        return Sources.parse(base)
    }

    /** Сохраняет набор источников и делает его текущим ([pl] — тот же список через перевод строки). */
    private fun setSelected(list: List<String>) {
        val clean = Sources.parse(list.joinToString("\n"))
        val joined = clean.joinToString("\n")
        prefs.edit().putString("selected_playlists", joined).putString("pl", joined)
            .putString("srvn", clean.joinToString(", ") { sourceName(it) }).apply()
        etPl.setText(joined)
        tvSrv.text = srvLabel()
        pushDeviceAsync()
    }

    /**
     * Подпись источника: имя из «Плейлистов» (`saved_playlists`) главнее своего имени из `plnames`,
     * затем «Локальный файл» или адрес сервера.
     */
    private fun sourceName(key: String): String {
        val savedName = savedPlaylists().firstOrNull { it.pl == key }?.name
        PlNames.pick(savedName, customName(key))?.let { return it }
        if (key == "local" || key.startsWith("local:")) return L.t("Локальный файл")
        return Iptv.hostOf(key)
    }

    /**
     * Убирает адрес из «чёрного списка» удалённых плейлистов. Список нужен, чтобы удалённый
     * плейлист не «воскресал» из кэша/настроек, но раньше он был вечным: если пользователь
     * добавлял тот же адрес заново (или он приходил с сайта/из копии), название в «Текущем
     * источнике» показывалось, а в списке плейлистов его не было — адрес отфильтровывался.
     */
    private fun forgetRemoved(key: String) {
        if (key.isBlank() || key !in plRemoved) return
        plRemoved = plRemoved.filter { it != key }
        prefs.edit().putString("plremoved", plRemoved.joinToString("\n")).apply()
    }

    /** Добавляет источник к уже подключённым. false — уже есть или достигнут лимит. */
    private fun addSource(key: String): Boolean {
        val cur = selectedList()
        if (key in cur) { forgetRemoved(key); toast(L.t("Этот плейлист уже добавлен")); return false }
        if (cur.size >= MAX_SOURCES) { toast(L.t("Можно добавить не больше 10 источников")); return false }
        setSelected(Sources.add(cur, key) ?: return false)
        forgetRemoved(key)
        return true
    }

    /** «Добавить открытый плейлист»: подключает публичный список каналов и сразу его загружает. */
    private fun addOpenPlaylist() {
        if (!addSource(OPEN_PLAYLIST_URL)) return
        savePlaylist(L.t("Открытые каналы"), OPEN_PLAYLIST_URL, "")
        toast(L.t("Плейлист добавлен"))
        closePanels()
        loadAll(false)
    }

    /** «Выбрать из файла (M3U)»: системный выбор файла, затем файл копируется в память приложения. */
    private fun pickLocalPlaylist() {
        pendingLocalPlaylistName = ""
        pendingLocalPlaylistKey = "local:" + System.currentTimeMillis().toString(36)
        pickFile()
    }

    /** Форма «Новый плейлист»: ссылка, файл с устройства и программа передач в одном окне. */
    private fun showAddPlaylistDialog() {
        addFormFileKey = ""
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        fun label(t: String) = TextView(this).apply {
            text = t; textSize = 12f; setTextColor(Theme.gray); setPadding(dp(2), dp(8), 0, dp(3))
        }
        fun field(hint: String): EditText = EditText(this).apply {
            this.hint = hint; setSingleLine()
            // Без isFocusableInTouchMode: на ТВ ОК на поле открывает клавиатуру через click,
            // а стрелки спокойно переводят фокус на кнопки окна.
            isFocusable = true; isClickable = true
            minHeight = dp(44); minimumHeight = dp(44)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE; cornerRadius = dp(10).toFloat()
                setColor(Glass.overWhite(Theme.deep, 0x08)); setStroke(dp(1), Theme.cardStroke)
            }
            setTextColor(Color.WHITE)
            setOnClickListener { showKeyboard(it) }
        }

        val nameEt = field(L.t("Название"))
        val urlEt = field(L.t("Ссылка на плейлист (M3U, M3U8, XSPF)"))
        val epgEt = field(L.t("Программа передач (XMLTV или .gz, несколько — через запятую)"))
        val fileBtn = tvButton(L.t("Файл с устройства…")).apply {
            gravity = Gravity.CENTER
            minHeight = dp(44); minimumHeight = dp(44)
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        val fileHint = TextView(this).apply {
            text = L.t("или выберите файл M3U на телефоне, планшете, приставке")
            textSize = 12f; setTextColor(Theme.gray); setPadding(dp(2), dp(6), 0, dp(4))
        }
        addFormFileHint = fileHint

        box.addView(label(L.t("Название"))); box.addView(nameEt)
        box.addView(label(L.t("Ссылка на плейлист (M3U, M3U8, XSPF)"))); box.addView(urlEt)
        box.addView(fileBtn); box.addView(fileHint)
        box.addView(label(L.t("Программа передач (XMLTV или .gz, несколько — через запятую). Пусто — из плейлиста"))); box.addView(epgEt)

        fileBtn.setOnClickListener {
            pendingLocalPlaylistName = ""
            pendingLocalPlaylistKey = "local:" + System.currentTimeMillis().toString(36)
            addFormFileKey = pendingLocalPlaylistKey
            addFormFileName = nameEt
            pickFile()
        }

        // focusContent=false: фокус сразу на кнопке «Сохранить и открыть» — ОК работает с первого нажатия.
        showOverlayDialog(L.t("Новый плейлист"), box, 0, false, 620, false,
            L.t("Сохранить и открыть") to {
                val name = nameEt.text.toString().trim()
                val url = urlEt.text.toString().trim()
                val epg = epgEt.text.toString().trim()
                val local = addFormFileKey.isNotEmpty()
                if (!local && url.isEmpty()) {
                    toast(L.t("Укажите ссылку или выберите файл"))
                    urlEt.requestFocus()
                    return@to
                }
                if (!local && !DeviceLink.validUrl(url)) {
                    toast(L.t("Ссылка должна начинаться с http:// или https://"))
                    urlEt.requestFocus()
                    return@to
                }
                val key = if (local) addFormFileKey else url
                addFormFileKey = ""
                addFormFileName = null; addFormFileHint = null
                closeAppDlg()
                savePlaylist(name.ifEmpty { if (local) L.t("Локальный файл") else Iptv.hostOf(url) }, key, epg)
                if (addSource(key)) {
                    toast(L.t("Плейлист добавлен"))
                    closePanels(); loadAll(false)
                }
            },
            L.t("Отмена") to {
                addFormFileKey = ""; addFormFileName = null; addFormFileHint = null
                closeAppDlg()
            }
        )
    }

    /** Подменю «Текущий источник»: кнопки-плейлисты, обычный ОК — подробности, долгий ОК — сортировка. */
    private fun showPlaylistsDialog(focusIdx: Int = -1) {
        plOrder = allPlaylists().map { it.pl }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { isFocusable = false; addView(box) }
        var rows = listOf<Server>()
        val rowButtons = ArrayList<Button>()

        fun render(sel: Int) {
            box.removeAllViews()
            rowButtons.clear()
            rows = allPlaylists().sortedBy { plOrder.indexOf(it.pl).let { i -> if (i < 0) plOrder.size else i } }
            if (rows.isEmpty()) {
                box.addView(TextView(this).apply {
                    text = L.t("Плейлистов пока нет. Добавьте их кнопкой «Добавить плейлист».")
                    textSize = 14f; setTextColor(Theme.gray); setPadding(dp(4), dp(16), dp(4), dp(16))
                })
                appDlgNavRebuild?.invoke()
                return
            }
            rows.forEachIndexed { i, srv ->
                val b = tvButton(sourceName(srv.pl).ifBlank { srv.pl }).apply {
                    textSize = 15f
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    tag = i
                    setOnClickListener { showPlaylistInfo(srv, i) }
                    setOnLongClickListener {
                        showSortDialog(srv, i)
                        true
                    }
                }
                rowButtons.add(b)
                box.addView(b)
            }
            appDlgNavRebuild?.invoke()
            rowButtons.getOrNull(sel.coerceAtMost(rowButtons.size - 1))?.post {
                if (appDlg != null) rowButtons.getOrNull(sel.coerceAtMost(rowButtons.size - 1))?.requestFocus()
            }
        }

        render(focusIdx.coerceAtLeast(0))
        val dm = resources.displayMetrics
        val screenDp = dm.heightPixels / dm.density
        val listDp = (screenDp * 0.6).toInt().coerceIn(180, 520)
        showOverlayDialog(L.t("Плейлисты"), scroll, listDp, true, 640, false,
            L.t("Закрыть") to {
                prefs.edit().putString("plorder", plOrder.joinToString("\n")).apply()
                closeAppDlg()
            }
        )
    }

    /** Долгий ОК: переместить плейлист вверх/вниз. */
    private fun showSortDialog(srv: Server, idx: Int) {
        showOverlayDialog(L.t("Порядок плейлиста"), TextView(this).apply {
            text = sourceName(srv.pl).ifBlank { srv.pl }
            textSize = 15f; setTextColor(Color.WHITE); setPadding(dp(4), dp(8), dp(4), dp(4))
        }, 0, false, 520, false,
            L.t("Переместить вверх") to {
                if (idx > 0) {
                    plOrder = plOrder.toMutableList().apply {
                        val j = indexOf(srv.pl)
                        if (j > 0) { val t = this[j - 1]; this[j - 1] = this[j]; this[j] = t }
                    }
                    prefs.edit().putString("plorder", plOrder.joinToString("\n")).apply()
                }
                showPlaylistsDialog((idx - 1).coerceAtLeast(0))
            },
            L.t("Переместить вниз") to {
                val n = allPlaylists().size
                if (idx < n - 1) {
                    plOrder = plOrder.toMutableList().apply {
                        val j = indexOf(srv.pl)
                        if (j in 0 until size - 1) { val t = this[j + 1]; this[j + 1] = this[j]; this[j] = t }
                    }
                    prefs.edit().putString("plorder", plOrder.joinToString("\n")).apply()
                }
                showPlaylistsDialog((idx + 1).coerceAtMost(n - 1))
            },
            L.t("Назад") to { showPlaylistsDialog(idx) }
        )
    }

    /** Подробности плейлиста: открыть, переименовать, удалить. */
    private fun showPlaylistInfo(srv: Server, idx: Int) {
        val cur = selectedList()
        val isCurrent = srv.pl in cur
        val info = TextView(this).apply {
            text = L.f("Название: {0}\nСсылка: {1}\nПрограмма: {2}\nТекущий: {3}",
                sourceName(srv.pl).ifBlank { "—" }, srv.pl,
                srv.epg.ifBlank { L.t("из плейлиста") },
                if (isCurrent) L.t("да") else L.t("нет"))
            textSize = 14f; setTextColor(Color.WHITE)
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
        showOverlayDialog(L.t("Плейлист"), info, 0, false, 640, false,
            L.t("Изменить") to { showPlaylistEdit(srv, idx) },
            L.t("Удалить") to {
                // Своё окно подтверждения: системный AlertDialog на приставках часто не реагирует на пульт.
                val ask = TextView(this).apply {
                    text = L.f("«{0}» будет удалён из плеера полностью: список и сохранённая копия.", sourceName(srv.pl).ifBlank { srv.pl })
                    textSize = 14f; setTextColor(Color.WHITE); setPadding(dp(4), dp(8), dp(4), dp(8))
                }
                showOverlayDialog(L.t("Удалить плейлист?"), ask, 0, false, 640, false,
                    L.t("Удалить") to {
                        val keys = selectedList().filter { it != srv.pl }
                        val ed = prefs.edit()
                        ed.putString("selected_playlists", keys.joinToString("\n"))
                        ed.putString("pl", keys.joinToString("\n"))
                        plOrder = plOrder.filter { it != srv.pl }
                        ed.putString("plorder", plOrder.joinToString("\n"))
                        plRemoved = (plRemoved + srv.pl).distinct()
                        ed.putString("plremoved", plRemoved.joinToString("\n"))
                        val kept = savedPlaylists().filter { it.pl != srv.pl }
                        ed.putString("saved_playlists", kept.joinToString("\n") {
                            listOf(it.name, it.pl, it.epg).joinToString("\t").replace("\n", " ")
                        })
                        ed.apply()
                        // Удаляем кэш плейлиста, чтобы он не подхватился снова.
                        Repository.deletePlaylistCache(filesDir, srv.pl)
                        // И убираем источник из загруженных каналов — иначе allPlaylists вернёт его обратно.
                        chans = chans.filter { it.src != srv.pl }
                        sources = sources.filter { it.key != srv.pl }
                        Session.chans = chans; Session.pl = keys.joinToString("\n")
                        etPl.setText(keys.joinToString("\n"))
                        pushDeviceAsync()
                        closeAppDlg()
                        if (isCurrent && keys.isNotEmpty()) {
                            setSelected(listOf(keys[0]))
                            toast(L.t("Плейлист удалён. Открыт другой плейлист."))
                            closePanels(); loadAll(false)
                        } else if (isCurrent && keys.isEmpty()) {
                            // Удалён последний плейлист — очищаем каналы и экран,
                            // иначе старые каналы остаются в списке.
                            applyChannels(emptyList(), L.t("Плейлист удалён. Источников нет."))
                            Session.clear()
                            refreshRail()
                            toast(L.t("Плейлист удалён. Источников нет."))
                            closeAppDlg()
                            openSetup()
                        } else {
                            toast(L.t("Плейлист удалён"))
                            showPlaylistsDialog(idx.coerceAtMost(maxOf(kept.size - 1, 0)).coerceAtLeast(0))
                        }
                    },
                    L.t("Отмена") to { showPlaylistInfo(srv, idx) }
                )
            },
            L.t("Назад") to { showPlaylistsDialog(idx) }
        )
    }

    /** Форма редактирования плейлиста: название, ссылка и программа передач. */
    private fun showPlaylistEdit(srv: Server, idx: Int) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun label(t: String) = TextView(this).apply {
            text = t; textSize = 12f; setTextColor(Theme.gray); setPadding(dp(2), dp(8), 0, dp(3))
        }
        fun field(text: String, hint: String): EditText = EditText(this).apply {
            setText(text); this.hint = hint; setSingleLine(); isFocusable = true; isClickable = true
            minHeight = dp(44); minimumHeight = dp(44)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setOnClickListener { showKeyboard(it) }
        }
        val nameEt = field(srv.name.ifBlank { customName(srv.pl) ?: "" }, L.t("Название"))
        val urlEt = field(srv.pl, L.t("Ссылка на плейлист (M3U, M3U8, XSPF)"))
        val epgEt = field(srv.epg, L.t("Программа передач (XMLTV или .gz, несколько — через запятую)"))
        box.addView(label(L.t("Название"))); box.addView(nameEt)
        box.addView(label(L.t("Ссылка на плейлист (M3U, M3U8, XSPF)"))); box.addView(urlEt)
        box.addView(label(L.t("Программа передач (XMLTV или .gz, несколько — через запятую)"))); box.addView(epgEt)

        showOverlayDialog(L.t("Изменить плейлист"), box, 0, false, 640, false,
            L.t("Сохранить") to {
                val name = nameEt.text.toString().trim()
                val url = urlEt.text.toString().trim()
                val epg = epgEt.text.toString().trim()
                if (url.isEmpty() || !DeviceLink.validUrl(url) && !url.startsWith("local")) {
                    toast(L.t("Ссылка должна начинаться с http:// или https://"))
                    urlEt.requestFocus()
                    return@to
                }
                val oldUrl = srv.pl
                val wasCurrent = oldUrl in selectedList()
                val urlChanged = url != oldUrl
                if (urlChanged) {
                    // Меняем адрес построчно: String.replace по всей строке портил второй адрес,
                    // если он начинался так же (http://host/pl и http://host/pl2).
                    fun replaceKey(raw: String, sep: String): String = raw.split(sep).joinToString(sep) { if (it.trim() == oldUrl) url else it }
                    plOrder = plOrder.map { if (it == oldUrl) url else it }
                    prefs.edit()
                        .putString("selected_playlists", replaceKey(prefs.getString("selected_playlists", "") ?: "", "\n"))
                        .putString("pl", replaceKey(prefs.getString("pl", "") ?: "", "\n"))
                        .putString("plorder", plOrder.joinToString("\n"))
                        .apply()
                    Repository.deletePlaylistCache(filesDir, oldUrl)
                }
                // Карточка в saved_playlists: при смене адреса старую убираем (иначе дубль в «Плейлистах»).
                savePlaylist(name, url, epg, oldPl = if (urlChanged) oldUrl else "", push = false)
                // Имя — в оба хранилища и сразу на все экраны (включая список каналов и «Текущий источник»).
                renamePlaylist(url, name, removeKey = if (urlChanged) oldUrl else "")
                if (urlChanged && wasCurrent) {
                    // etPl — это список всех выбранных источников, а не один адрес.
                    etPl.setText(prefs.getString("pl", "") ?: "")
                    closePanels(); loadAll(false)
                }
                closeAppDlg()
                showPlaylistsDialog(idx.coerceAtMost(maxOf(allPlaylists().size - 1, 0)).coerceAtLeast(0))
            },
            L.t("Отмена") to { showPlaylistsDialog(idx) }
        )
    }

    /* ---------- собственные окна (источники) ---------- */

    /**
     * Системные AlertDialog на некоторых приставках открываются без фокуса и не реагируют на пульт,
     * поэтому все окна выбора источника рисуются внутри окна приложения — как окно таймера сна.
     * [content] — содержимое карточки; [contentHdp] — высота содержимого в dp (0 — по содержимому);
     * [focusContent] — фокус в начало содержимого, а не на первую кнопку; [buttons] — подписи и действия кнопок внизу.
     */
    private fun showOverlayDialog(title: String, content: View, contentHdp: Int = 0, focusContent: Boolean = false,
                                  vararg buttons: Pair<String, () -> Unit>) =
        showOverlayDialog(title, content, contentHdp, focusContent, 520, false, *buttons)

    /** Та же карточка, но с заданной шириной ([cardWdp] в dp) — например, для таблицы ссылок.
     *  [siteStyle] — оформление «как на сайте»: тёмный фиолетовый градиент и компактные кнопки. */
    private fun showOverlayDialog(title: String, content: View, contentHdp: Int, focusContent: Boolean,
                                  cardWdp: Int, siteStyle: Boolean = false,
                                  vararg buttons: Pair<String, () -> Unit>) {
        closeAppDlg()
        // Высота содержимого ограничена экраном: заголовок, отступы и кнопки внизу тоже занимают место.
        // Без ограничения на невысоких экранах нижние кнопки сплющиваются или уходят за край.
        val dm = resources.displayMetrics
        val screenDp = dm.heightPixels / dm.density
        val reserveDp = 84 + buttons.size * 58   // заголовок с отступами + каждая кнопка (52 dp) с зазором (6 dp)
        val maxContentDp = (screenDp - reserveDp).toInt().coerceAtLeast(120)
        val contentH = if (contentHdp > 0) contentHdp.coerceAtMost(maxContentDp) else 0
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(16), dp(24), dp(16))
            background = if (siteStyle) Glass.siteCard(Theme.panel or 0xFF000000.toInt()) else Glass.bg(Theme.deep, radiusDp = 14f)
            if (title.isNotEmpty()) addView(TextView(this@MainActivity).apply {
                text = title; textSize = 20f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
            addView(content, LinearLayout.LayoutParams(-1, if (contentH > 0) dp(contentH) else -2))
        }
        // порядок обхода пультом: пункты содержимого сверху вниз, затем кнопки внизу окна.
        // Обычный поиск фокуса находит кнопки меню, оставшиеся под окном, поэтому ↑/↓ ведём сами.
        // Содержимое может меняться после открытия (окно ссылок добавляет и удаляет строки) —
        // тогда порядок пересобирается, иначе пульт новую строку не видит.
        val nav = ArrayList<View>()
        val dlgBtns = ArrayList<View>()
        fun collect(v: View, into: MutableList<View>) {
            if (v.visibility != View.VISIBLE) return
            if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i), into)
            if (v.isFocusable && v !is ScrollView) into.add(v)
        }
        collect(content, nav)
        var firstBtn: Button? = null
        for ((label, act) in buttons) {
            val b = if (siteStyle) {
                // Компактная кнопка в стиле сайта.
                tvButton(label).apply {
                    textSize = 14f
                    minHeight = dp(40); minimumHeight = dp(40)
                    setPadding(dp(14), dp(4), dp(14), dp(4))
                    gravity = Gravity.CENTER
                    setTextColor(Theme.SITE_ON_ACCENT)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(9).toFloat()
                        setColor(Theme.SITE_ACCENT)
                        setStroke(dp(1), Glass.overWhite(Theme.SITE_ACCENT, 0x55))
                    }
                }
            } else {
                tvButton(label).apply { gravity = Gravity.CENTER }
            }
            b.setOnClickListener { act() }
            card.addView(b, if (siteStyle)
                // Одинаковая ширина: все кнопки сайт-стиля на всю карточку.
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
            else
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            nav.add(b)
            dlgBtns.add(b)
            if (firstBtn == null) firstBtn = b
        }
        appDlgNavRebuild = {
            val fresh = ArrayList<View>()
            collect(content, fresh)
            fresh.addAll(dlgBtns)
            nav.clear(); nav.addAll(fresh)
            appDlgItems.clear(); appDlgItems.addAll(fresh)
        }
        val overlay = FrameLayout(this).apply {
            Backdrop.capture(this@MainActivity)
            background = Backdrop.frostBg(resources, 0xDD000000.toInt()) ?: ColorDrawable(0xDD000000.toInt())
            val w = Math.min(dp(cardWdp), resources.displayMetrics.widthPixels - dp(32))
            addView(card, FrameLayout.LayoutParams(w, -2, Gravity.CENTER))
            setOnClickListener { }   // клик мимо карточки ничего не закрывает
        }
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        appDlg = overlay
        appDlgItems.clear(); appDlgItems.addAll(nav)
        val entry = if (focusContent) nav.firstOrNull() else firstBtn
        // Фокус просим после первого прохода разметки: окно ещё не измерено, а очистка фокуса
        // от только что закрытого окна может перекрыть просьбу, сделанную до разметки
        entry?.post { if (appDlg === overlay) entry.requestFocus() }
    }

    /** Закрыть собственное окно источников. Незавершённый код передачи тоже убираем. */
    private fun closeAppDlg() {
        val o = appDlg
        val code = codePollCode.get()
        stopCodePoll()
        codeStatus = null
        if (o != null) { appDlg = null; root.removeView(o); appDlgItems.clear(); appDlgNavRebuild = null; urlsDialogAsk = null; urlsDialogCancelAsk = null; urlsDialogNav = null; urlsDialogHideKeyboard = null }
        urlKbOpen = false
        if (code != null) Thread { DeviceLink.removePair(code) }.start()
    }

    /** «Ссылка на плейлист»: до 10 ссылок в одном окне. */
    private fun showUrlsDialog() {
        val localKeys = selectedList().filter { it == "local" || it.startsWith("local:") }
        val maxUrls = (MAX_SOURCES - localKeys.size).coerceAtLeast(1)
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { isFocusable = false; addView(rows) }

        // Состояние строки: поле названия, поле ссылки, кнопка («Сохранить» или ✕).
        class Row(val box: LinearLayout, val name: EditText, val ed: EditText, val btn: Button,
                  var saved: String, var savedName: String)

        fun validLink(raw: String): Boolean {
            val s = raw.trim()
            if (s.length < 8 || s.any { it.isWhitespace() }) return false
            val low = s.lowercase(Locale.getDefault())
            if (!low.startsWith("http://") && !low.startsWith("https://")) return false
            return DeviceLink.validUrl(s)
        }

        val rowList = ArrayList<Row>()
        val rowH = 56   // высота строки в dp: поле 44 + отступы 6+6
        // Окно показывает до 4 строк (на невысоких экранах — меньше), дальше включается прокрутка.
        val screenDp = resources.displayMetrics.heightPixels / resources.displayMetrics.density
        val visibleRows = (((screenDp - 84 - 70) / rowH).toInt()).coerceIn(1, 4)
        fun fitScroll() {
            val h = (rows.childCount * rowH).coerceIn(rowH, visibleRows * rowH)
            (scroll.layoutParams as? LinearLayout.LayoutParams)?.let {
                it.height = dp(h)
                scroll.layoutParams = it
            }
            scroll.requestLayout()
        }
        // Имя открытого плейлиста подставляется в поле «Название», только если своё имя не задано.
        fun defaultName(key: String): String =
            PlNames.pick(savedPlaylists().firstOrNull { it.pl == key }?.name, customName(key))
                ?: if (key == OPEN_PLAYLIST_URL) L.t("Открытый") else ""
        fun paint(r: Row) {
            val edited = r.ed.text.toString().trim() != r.saved ||
                r.name.text.toString().trim() != r.savedName
            // Пустая строка — это поле для ввода следующей ссылки: на ней всегда «Сохранить».
            r.btn.text = if (r.saved.isEmpty() || edited) L.t("Сохранить") else "✕"
        }
        // Пульт: ОК на поле открывает клавиатуру, ←/→ двигают курсор, ↑/↓ выходят из редактирования.
        fun wireField(v: EditText) {
            v.isFocusableInTouchMode = true
            v.onFocusChangeListener = View.OnFocusChangeListener { view, has ->
                if (!has) { hideKeyboardFor(view); urlKbOpen = false }
            }
            v.setOnClickListener { showKeyboard(it); urlKbOpen = true }
            v.setOnKeyListener { view, code, ev ->
                when {
                    ev.action == KeyEvent.ACTION_DOWN &&
                        (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER ||
                         code == KeyEvent.KEYCODE_NUMPAD_ENTER) -> {
                        showKeyboard(view); urlKbOpen = true; true
                    }
                    ev.action == KeyEvent.ACTION_DOWN &&
                        (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) -> {
                        hideKeyboardFor(view); urlKbOpen = false; false   // навигация по сетке обработает стрелку
                    }
                    else -> false
                }
            }
        }

        fun addRow(initial: String, initialName: String = "", focus: Boolean = false): Row {
            lateinit var row: Row
            val name = EditText(this).apply {
                setText(initialName)
                hint = L.t("Название")
                setSingleLine()
                isFocusable = true; isClickable = true
                inputType = InputType.TYPE_CLASS_TEXT
                minHeight = dp(44); minimumHeight = dp(44)  // пустое поле не схлопывается
            }
            wireField(name)
            val ed = EditText(this).apply {
                setText(initial)
                hint = "http://…/playlist.m3u"
                setSingleLine()
                isFocusable = true; isClickable = true   // сохранённую ссылку можно править курсором
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                minHeight = dp(44); minimumHeight = dp(44)
            }
            wireField(ed)
            val btn = tvButton("✕").apply {
                gravity = Gravity.CENTER
                minWidth = dp(130); minimumWidth = dp(130)
                minHeight = dp(44); minimumHeight = dp(44)   // одна строка, как у полей
                setPadding(dp(8), dp(4), dp(8), dp(4))
            }
            // Строка таблицы: название | ссылка | кнопка — всё в одну линию.
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(8), dp(6), dp(8), dp(6))
                addView(name, LinearLayout.LayoutParams(0, -2, 0.25f))   // уже примерно на 12 букв
                addView(ed, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
                addView(btn, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
            }
            row = Row(box, name, ed, btn, initial, initialName)
            rowList.add(row)
            rows.addView(box)
            paint(row)

            val watcher = object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) { paint(row) }
            }
            name.addTextChangedListener(watcher)
            ed.addTextChangedListener(watcher)

            fun rebuildAndFocus(target: View) {
                appDlgNavRebuild?.invoke()
                target.post { if (appDlg != null) target.requestFocus() }
            }

            btn.setOnClickListener {
                val text = ed.text.toString().trim()
                val label = name.text.toString().trim()
                if (text == row.saved && label == row.savedName && row.saved.isNotEmpty()) {
                    // уже сохранено и не менялось — кнопка ✕ удаляет ссылку
                    val at = rowList.indexOf(row)
                    rowList.remove(row); rows.removeView(box)
                    fitScroll()
                    rebuildAndFocus(rowList.getOrNull(at.coerceAtMost(rowList.size - 1))?.ed
                        ?: appDlgItems.lastOrNull() ?: btn)
                } else {
                    if (!validLink(text)) {
                        toast(L.t("Ссылка должна начинаться с http:// или https://"))
                        ed.requestFocus()
                    } else {
                        val others = rowList.filter { it !== row }.map { it.ed.text.toString().trim() }
                        if (text in others || text in localKeys) {
                            toast(L.t("Этот плейлист уже добавлен"))
                            ed.requestFocus()
                        } else {
                            row.saved = text
                            row.savedName = label
                            ed.setText(text)
                            name.setText(label)
                            // имя «Открытый» — подстановка окна, а не своё имя: "Текущий источник" не трогаем
                            if (label.isNotEmpty() && label != L.t("Открытый")) renamePlaylist(text, label)
                            paint(row)
                            rebuildAndFocus(btn)   // кнопка стала ✕, фокус остаётся на ней
                            if (rowList.size < maxUrls) {
                                val next = addRow("")
                                fitScroll()
                                appDlgNavRebuild?.invoke()
                                next.ed.post { if (appDlg != null) next.ed.requestFocus() }
                            }
                        }
                    }
                }
            }
            if (focus) ed.post { if (appDlg != null) ed.requestFocus() }
            return row
        }

        val closeHolder = arrayOf<Button?>(null)   //«Закрыть» создаётся ниже, ссылка нужна навигации
        val savedLinks = selectedList().filter { it !in localKeys }.take(maxUrls)
        savedLinks.forEach { addRow(it, defaultName(it)) }
        // После последней сохранённой ссылки всегда одно пустое поле для ввода следующей.
        if (savedLinks.size < maxUrls) addRow("")

        // Навигация по сетке: строки — плейлисты, столбцы — название (0), ссылка (1), кнопка (2).
        // ↑/↓ — в том же столбце (с последней кнопки ↓ ведёт на «Закрыть»), ←/→ — между
        // столбцами одной строки. С краёв сетки фокус не перескакивает на другую строку.
        urlsDialogNav = { key, ev ->
            var handled = false
            if (ev.action == KeyEvent.ACTION_DOWN && urlKbOpen) {
                // Клавиатура открыта: ←/→ двигают курсор в поле (отдаём событию дальше),
                // ↑/↓ работают в самой клавиатуре (на ТВ она часто отдельное окно).
                // Таблицу в это время не двигаем.
                if (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN) handled = true
            } else if (ev.action == KeyEvent.ACTION_DOWN) {
                val focus = currentFocus
                fun cellOf(v: View?): Pair<Int, Int>? {
                    if (v == null) return null
                    rowList.forEachIndexed { i, r ->
                        if (v === r.name) return i to 0
                        if (v === r.ed) return i to 1
                        if (v === r.btn) return i to 2
                    }
                    if (v === closeHolder[0]) return rowList.size to 2
                    return null
                }
                fun at(i: Int, col: Int): View? = when {
                    i < 0 || i >= rowList.size -> null
                    col == 0 -> rowList[i].name
                    col == 1 -> rowList[i].ed
                    else -> rowList[i].btn
                }
                val cell = cellOf(focus)
                if (cell != null) {
                    // Нашли ячейку сетки — событие наше. Даже если двигаться некуда, возвращаем
                    // true: иначе стандартный ↑/↓ перескочит на другую строку.
                    handled = true
                    val (i, col) = cell
                    if (i >= rowList.size) {
                        // «Закрыть»: ↑ — на кнопку последней строки, остальное остаётся здесь
                        if (key == KeyEvent.KEYCODE_DPAD_UP) at(rowList.size - 1, 2)?.requestFocus()
                    } else when (key) {
                        KeyEvent.KEYCODE_DPAD_UP -> if (i > 0) at(i - 1, col)?.requestFocus()
                        // с последней строки ↓ из любого столбца ведёт на «Закрыть»
                        KeyEvent.KEYCODE_DPAD_DOWN ->
                            if (i + 1 < rowList.size) at(i + 1, col)?.requestFocus()
                            else closeHolder[0]?.requestFocus()
                        KeyEvent.KEYCODE_DPAD_RIGHT -> if (col < 2) at(i, col + 1)?.requestFocus()
                        KeyEvent.KEYCODE_DPAD_LEFT -> if (col > 0) at(i, col - 1)?.requestFocus()
                    }
                }
            }
            handled
        }

        // Вопрос при закрытии с несохранённым текстом:不高 подменяем кнопки внизу окна.
        var askHost: LinearLayout? = null
        var askSave: Button? = null
        var askSkip: Button? = null
        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun confirmSave(): Boolean {
            val edited = rowList.filter {
                it.ed.text.toString().trim() != it.saved || it.name.text.toString().trim() != it.savedName
            }
            if (edited.isEmpty()) return true
            // если есть несохранённый текст — показываем вопрос вместо закрытия
            askHost?.visibility = View.VISIBLE
            appDlgNavRebuild?.invoke()
            askSave?.post { if (appDlg != null) askSave?.requestFocus() }
            return false
        }
        fun applyClose(dropUnsaved: Boolean) {
            if (dropUnsaved) rowList.removeAll { it.saved.isEmpty() }
            val urls = rowList.map { it.saved }.filter { it.isNotEmpty() }.distinct()
            val known = savedPlaylists().map { it.pl }.toHashSet()
            urls.forEach { if (it !in known) savePlaylist(Iptv.hostOf(it), it, "") }
            val final = urls + localKeys
            closeAppDlg()
            setSelected(final)
            closePanels()
            loadAll(false)
        }
        askHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE   // вопрос показываем только при попытке закрыть с несохранённым текстом
            addView(TextView(this@MainActivity).apply {
                text = L.t("Есть несохранённые ссылки. Сохранить?")
                textSize = 15f; setTextColor(Theme.accent); gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, dp(4))
            }, LinearLayout.LayoutParams(-1, -2))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                askSave = tvButton(L.t("Сохранить")).apply {
                    gravity = Gravity.CENTER
                    setOnClickListener {
                        // сохраняем все Field'ы, у которых есть текст
                        rowList.forEach {
                            val t = it.ed.text.toString().trim()
                            if (t.isNotEmpty() && t != it.saved) {
                                if (!validLink(t)) { toast(L.t("Ссылка должна начинаться с http:// или https://")); it.ed.requestFocus(); return@setOnClickListener }
                                if (t in rowList.filter { x -> x !== it }.map { x -> x.ed.text.toString().trim() } || t in localKeys) {
                                    toast(L.t("Этот плейлист уже добавлен")); it.ed.requestFocus(); return@setOnClickListener
                                }
                                it.saved = t
                                it.savedName = it.name.text.toString().trim()
                                if (it.savedName.isNotEmpty() && it.savedName != L.t("Открытый"))
                                    renamePlaylist(t, it.savedName)
                            }
                        }
                        applyClose(false)
                    }
                }
                askSkip = tvButton(L.t("Не сохранять")).apply {
                    gravity = Gravity.CENTER
                    setOnClickListener { applyClose(true) }
                }
                addView(askSave, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
                addView(askSkip, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
            }, LinearLayout.LayoutParams(-1, -2))
        }
        val close = tvButton(L.t("Закрыть")).apply {
            gravity = Gravity.CENTER
            setOnClickListener { if (confirmSave()) applyClose(false) }
        }
        closeHolder[0] = close
        bottom.addView(askHost)
        bottom.addView(close, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(scroll, LinearLayout.LayoutParams(-1, dp(visibleRows * rowH)))
            addView(bottom, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        fitScroll()
        showOverlayDialog(L.t("Ссылки на плейлисты (до 10 шт)"), content, 0, true, 760)
        urlsDialogAsk = { askHost?.visibility == View.VISIBLE }
        urlsDialogCancelAsk = {
            askHost?.visibility = View.GONE
            appDlgNavRebuild?.invoke()
            close.post { if (appDlg != null) close.requestFocus() }
            true
        }
        // «Назад» с открытой клавиатурой прячет её, но не закрывает окно.
        // Признак открытой клавиатуры ставим при нажатии ОК и снимаем при уходе фокуса или стрелке.
        urlsDialogHideKeyboard = {
            val focused = currentFocus as? EditText
            val inRow = focused != null && rowList.any { it.name === focused || it.ed === focused }
            if (inRow && urlKbOpen) {
                // клавиатура открыта — прячем её, окно оставляем открытым
                hideKeyboardFor(focused!!)
                urlKbOpen = false
                true
            } else {
                // клавиатуры нет — «Назад» закрывает окно
                urlKbOpen = false
                false
            }
        }
        appDlgNavRebuild?.invoke()
    }

    /* ---------- привязка устройства и синхронизация плейлистов с сайта ---------- */

    /** ID этого телевизора в облаке. Не входит в резервную копию настроек (иначе копируется на другой ТВ). */
    private fun deviceId(): String {
        // Если браузер уже привязан, работаем под его ID — так сайт и телевизор смотрят в одну ветку.
        val linked = prefs.getString("devlinked", "") ?: ""
        if (DeviceLink.validId(linked)) return linked

        var id = prefs.getString("devid", "") ?: ""
        if (!DeviceLink.validId(id)) {
            id = DeviceLink.newId()
            prefs.edit().putString("devid", id).apply()
        }
        return id
    }

    /**
     * Анонимный heartbeat об установке: раз в сутки пишем в /installs/<ID>.
     * Никаких личных данных: ID, версия, модель/Андроид и даты. Ошибки молча игнорируются.
     */
    private fun pingInstallStats() {
        val now = System.currentTimeMillis()
        val last = prefs.getLong("istat_last", 0L)
        if (now - last < InstallStats.INTERVAL_MS) return
        val id = deviceId()
        val first = prefs.getLong("istat_first", 0L).let { if (it > 0) it else now }
        val model = listOf(android.os.Build.MANUFACTURER, android.os.Build.MODEL)
            .filter { it.isNotBlank() }.joinToString(" ")
        val androidVer = "Android " + android.os.Build.VERSION.RELEASE +
            " (API " + android.os.Build.VERSION.SDK_INT + ")"
        val version = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "?" } catch (_: Exception) { "?" }
        prefs.edit().putLong("istat_last", now).putLong("istat_first", first).apply()
        Thread {
            try { InstallStats.send(id, version, model, androidVer, first, now) } catch (_: Exception) {}
        }.apply { isDaemon = true; name = "istat-ping" }.start()
    }

    /**
     * Текущие плейлисты для облака: только ссылки, локальные файлы остаются на телевизоре.
     * Имя берём через [sourceName], чтобы на сайт попадало и своё имя плейлиста.
     */
    private fun linkedItems(): List<DeviceLink.Item> {
        // На сайт отдаём только собственный (ручной) адрес плейлиста. Общий адрес сюда не подставляем:
        // иначе при возврате с сайта он оказывался в слоте плейлиста и перебивал встроенный url-tvg.
        return savedPlaylists().filter { DeviceLink.validUrl(it.pl) }.distinctBy { it.pl }
            .take(DeviceLink.MAX_ITEMS)
            .map { DeviceLink.Item(sourceName(it.pl), it.pl, it.epg.trim()) }
    }

    /** Имя телевизора на сайте: производитель и модель, например «Xiaomi Mi Box S». */
    private fun deviceName(): String {
        val maker = (android.os.Build.MANUFACTURER ?: "").trim()
            .takeIf { it.isNotEmpty() && !it.equals("unknown", true) } ?: ""
        val model = (android.os.Build.MODEL ?: "").trim()
            .takeIf { it.isNotEmpty() && !it.equals("unknown", true) } ?: ""
        val name = when {
            model.isEmpty() -> maker
            maker.isEmpty() || model.lowercase(Locale.ROOT).startsWith(maker.lowercase(Locale.ROOT)) -> model
            else -> "$maker $model"
        }.replace(Regex("\\s+"), " ").trim()
        return DeviceLink.cleanName(name.ifEmpty { L.t("Android TV") })
    }

    /**
     * Следующая ревизия для отправки: больше и локальной, и серверной.
     * Иначе телевизор может записать меньший rev и сайт/ТВ перестанут замечать изменения.
     */
    private fun nextDeviceRev(id: String, localRev: Int): Int {
        val remoteRev = try { DeviceLink.readDevice(id)?.rev ?: 0 } catch (e: Exception) { 0 }
        return (maxOf(localRev, remoteRev) + 1).coerceAtMost(Int.MAX_VALUE - 1)
    }

    /** Публикует плейлисты с телевизора. Вызывать из фонового потока. */
    private fun pushDevice() {
        if (prefs.getString("devlinked", "")?.isEmpty() != false) return
        val id = deviceId()
        try {
            val items = linkedItems()
            val sig = items.joinToString("\n") { it.name + "\t" + it.url + "\t" + it.epg }
            // pullDevice перед отправкой затирал только что сделанную локальную правку, если
            // с сайта успело прийти изменение. Теперь при локальной правке отправляем напрямую,
            // а rev всё равно берём больше серверного — конфликт разрешится новой ревизией.
            val localDirty = sig != (prefs.getString("devsig", "") ?: "")
            if (!localDirty) pullDevice()
            val rev = nextDeviceRev(id, prefs.getInt("devrev", 0))
            DeviceLink.saveDevice(id, rev, deviceName(), items)
            prefs.edit().putInt("devrev", rev).putString("devsig", sig).apply()
        } catch (e: Exception) {
            // нет связи — в следующий раз отправим этот же список с тем же номером
        }
    }

    /** Выгрузить изменения плейлистов на сайт (после локального редактирования). */
    @Volatile private var pushRunning = false
    private fun pushDeviceAsync() {
        if (prefs.getString("devlinked", "")?.isEmpty() != false) return
        // Раньше одно действие запускало два потока (savePlaylist + setSelected): они писали
        // разные rev и могли затереть друг друга. Теперь идёт только одна отправка за раз.
        synchronized(this) {
            if (pushRunning) return
            pushRunning = true
        }
        Thread {
            try { pushDevice() } finally {
                synchronized(this) { pushRunning = false }
            }
        }.start()
    }

    /** Забрать плейлисты с сайта; true — список изменился. Вызывать из фонового потока. */
    private fun pullDevice(force: Boolean = false): Boolean {
        if (prefs.getString("devlinked", "")?.isEmpty() != false) return false
        val dev = DeviceLink.readDevice(deviceId()) ?: return false
        val localRev = prefs.getInt("devrev", 0)
        // Сравниваем не только ревизию, но и само содержимое: сайт и телевизор могли записать
        // одинаковый rev с разными списками — тогда правки с сайта раньше терялись.
        val remoteSignature = dev.items.joinToString("\n") { it.name + "\t" + it.url + "\t" + it.epg }
        val localSignature = prefs.getString("devsig", "") ?: ""
        if (!force && dev.rev == localRev && remoteSignature == localSignature) return false

        val localKeys = selectedList().filter { it == "local" || it.startsWith("local:") }
        // Порядок и имена — как на сайте; локальные файлы остаются на телевизоре.
        val siteItems = dev.items
            .filter { DeviceLink.validUrl(it.url) }
            .distinctBy { it.url }
            .take((MAX_SOURCES - localKeys.size).coerceAtLeast(0))
        val siteNames = siteItems.map { it.name.ifBlank { Iptv.hostOf(it.url) } }
        val localItems = savedPlaylists().filter { it.pl in localKeys }
        val merged = siteItems.mapIndexed { i, it -> Server(siteNames[i], it.url, it.epg) } + localItems

        val saved = merged.joinToString("\n") {
            listOf(it.name, it.pl, it.epg).joinToString("\t").replace("\n", " ")
        }
        val selected = siteItems.map { it.url } + localKeys
        val names = siteItems.mapIndexedNotNull { i, it ->
            siteNames[i].trim().replace("\t", " ").replace("\n", " ")
                .takeIf { n -> n.isNotEmpty() }?.let { n -> it.url + "\t" + n.take(DeviceLink.NAME_MAX) }
        } + (prefs.getString("plnames", "") ?: "").split("\n")
            .filter { it.isNotEmpty() && it.substringBefore("\t") in localKeys }
        val srvn = siteNames + localKeys.map { sourceName(it) }
        // Адрес программы у каждого плейлиста свой (Server.epg), общий field — только запасной.
        // Раньше сюда писался первый попавшийся адрес с сайта и затирал пользовательский.

        val ed = prefs.edit()
            .putString("saved_playlists", saved)
            .putString("plnames", names.joinToString("\n"))
            .putString("selected_playlists", selected.joinToString("\n"))
            .putString("pl", selected.joinToString("\n"))
            .putString("srvn", srvn.joinToString(", "))
            .putString("devsig", remoteSignature)
            .putInt("devrev", dev.rev)
        ed.apply()
        // Сайт прислал плейлист — значит он снова актуальный, даже если раньше был удалён.
        siteItems.forEach { forgetRemoved(it.url) }
        return true
    }

    /** Периодическая тихая синхронизация: при запуске и раз в 5 минут. */
    private val deviceSyncTick = object : Runnable {
        override fun run() {
            if (prefs.getString("devlinked", "")?.isEmpty() != false) return
            Thread {
                // Один раз за запуск обновляем имя устройства (старые записи были «Noxis IPTV · …»).
                if (!nameSynced) {
                    nameSynced = true
                    try { DeviceLink.saveName(deviceId(), deviceName()) } catch (e: Exception) { }
                }
                val changed = try { pullDevice() } catch (e: Exception) { false }
                if (changed) ui.post {
                    if (isFinishing || isDestroyed || !isCurrent()) return@post
                    // Сайт отправил пустой список — очищаем каналы и экран, иначе старые каналы остаются.
                    if (selectedList().isEmpty()) {
                        applyChannels(emptyList(), L.t("Плейлисты обновлены с сайта. Источников нет."))
                        Session.clear()
                        refreshRail()
                    } else {
                        toast(L.t("Плейлисты обновлены с сайта"))
                        closePanels()
                        loadAll(false, announce = false)
                    }
                }
            }.start()
            ui.postDelayed(this, DeviceLink.SYNC_MS)
        }
    }

    /** «Добавить по коду»: компактное окно в стиле карточки «Связь с телевизором» на сайте. */
    private fun showCodeDialog() {
        val linked = prefs.getString("devlinked", "")?.isNotEmpty() == true
        if (linked) {
            // Уже привязано: код вводить не нужно — показываем состояние и кнопку отключения.
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            box.addView(TextView(this).apply {
                text = deviceName()
                textSize = 22f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            box.addView(TextView(this).apply {
                text = L.t("Подключено к сайту")
                textSize = 15f; setTextColor(Theme.LINK_OK)
                setPadding(0, dp(2), 0, dp(10))
            })
            box.addView(TextView(this).apply {
                text = L.t("Код вводить не нужно — плейлистами можно управлять в браузере.")
                textSize = 13f; setTextColor(Theme.sub)
                setPadding(0, 0, 0, dp(8))
            })
            box.addView(TextView(this).apply {
                text = "https://ronis759.github.io/Noxis-IPTV-WEB"
                textSize = 16f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Theme.SITE_ACCENT)
                setPadding(dp(2), dp(6), dp(2), dp(4))
                linksClickable = true
            })
            showOverlayDialog(L.t("Связь с сайтом"), box, 0, false, 500, true,
                L.t("Отключить от сайта") to { unlinkDevice() },
                L.t("Закрыть") to { closeAppDlg() })
            return
        }
        val code = DeviceLink.newCode()
        val deviceKey = deviceId()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), 0, dp(2), 0)
        }

        // Шапка: «Noxis Cloud» и плашка состояния — как на сайте.
        box.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = "NOXIS CLOUD"
                textSize = 11f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Theme.SITE_ACCENT)
                letterSpacing = 0.14f
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(this@MainActivity).apply {
                text = if (linked) L.t("Привязан") else L.t("Не привязан")
                textSize = 12f
                setTextColor(if (linked) Theme.SITE_ACCENT else Theme.sub)
                setPadding(dp(10), dp(2), dp(10), dp(3))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(20).toFloat()
                    setColor(Glass.overWhite(Theme.card, 0x2A))
                    setStroke(dp(1), if (linked) Theme.SITE_ACCENT else Theme.cardStroke)
                }
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })

        // Название: при привязке — имя устройства, до неё — документ. На сайте это заголовок карточки.
        box.addView(TextView(this).apply {
            text = if (linked) deviceName() else L.t("Связь с сайтом")
            textSize = 22f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(-1, -2))
        box.addView(TextView(this).apply {
            text = L.t("Свяжите ваше устройство с сайтом")
            textSize = 13f
            setTextColor(Theme.sub)
            setPadding(0, dp(2), 0, dp(10))
        }, LinearLayout.LayoutParams(-1, -2))

        // Код: подпись, крупный код и срок действия в одной строке — как плашка плейлиста на сайте.
        val codeBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(9))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Glass.overWhite(Theme.card, 0x22))
                setStroke(dp(1), Theme.SITE_ACCENT)
            }
        }
        codeBox.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = L.t("Код с телевизора")
                textSize = 12f
                setTextColor(Theme.gray)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            val timer = TextView(this@MainActivity).apply {
                text = L.f("Код действует: {0}:{1}", 10, "00")
                textSize = 12f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Theme.SITE_ACCENT)
            }
            codeTimer = timer
            addView(timer)
        }, LinearLayout.LayoutParams(-1, -2))
        boxCode = TextView(this).apply {
            text = code
            textSize = 30f
            setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
            setTextColor(Theme.SITE_ACCENT)
            letterSpacing = 0.16f
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(2))
        }
        codeBox.addView(boxCode, LinearLayout.LayoutParams(-1, -2))
        box.addView(codeBox, LinearLayout.LayoutParams(-1, -2))

        // Небольшая подсказка под кодом — как подвал карточки на сайте.
        box.addView(TextView(this).apply {
            text = L.t("Введите код на сайте один раз — дальше плейлистами можно управлять в браузере.")
            textSize = 12f
            setTextColor(Theme.gray)
            setPadding(dp(2), dp(10), 0, dp(2))
        }, LinearLayout.LayoutParams(-1, -2))

        // Крупная жёлтая ссылка на сайт — под окном кода.
        box.addView(TextView(this).apply {
            text = "https://ronis759.github.io/Noxis-IPTV-WEB"
            textSize = 16f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Theme.SITE_ACCENT)
            setPadding(dp(2), dp(4), dp(2), dp(4))
            linksClickable = true
        }, LinearLayout.LayoutParams(-1, -2))

        val status = TextView(this).apply {
            text = L.t("Создаю код…")
            textSize = 12f
            setTextColor(Theme.sub)
            setPadding(dp(2), dp(8), 0, 0)
        }
        box.addView(status, LinearLayout.LayoutParams(-1, -2))

        val scroll = ScrollView(this).apply { isFocusable = false; addView(box) }
        showOverlayDialog("", scroll, 0, false, 500, true,
            L.t("Закрыть") to { closeAppDlg() })
        codeStatus = status
        codePollCode.set(code)
        codePollStart = System.currentTimeMillis()
        ui.removeCallbacks(codeTick)
        ui.postDelayed(codeTick, 0)
        Thread {
            try {
                DeviceLink.createPair(code, deviceKey)
                // сразу публикуем текущие плейлисты, чтобы браузер увидел их после ввода кода
                val rev = nextDeviceRev(deviceKey, prefs.getInt("devrev", 0))
                val items = linkedItems()
                DeviceLink.saveDevice(deviceKey, rev, deviceName(), items)
                prefs.edit().putInt("devrev", rev)
                    .putString("devsig", items.joinToString("\n") { it.name + "\t" + it.url + "\t" + it.epg })
                    .apply()
                ui.post {
                    if (codePollCode.get() == code) {
                        codeStatus?.text = L.t("Жду привязки…")
                        ui.postDelayed(codePoll, 0)
                    } else Thread { DeviceLink.removePair(code) }.start()
                }
            } catch (e: Exception) {
                val why = e.message ?: L.t("Не удалось создать код. Проверьте интернет.")
                ui.post {
                    if (codePollCode.get() == code) {
                        stopCodePoll()
                        codeStatus?.text = why
                    }
                }
            }
        }.start()
    }

    /** Один шаг опроса: раз в 2 секунды ждём, пока браузер привяжется по коду. */
    private fun pollCode() {
        val code = codePollCode.get() ?: return
        if (isFinishing || isDestroyed || !isCurrent() || appDlg == null) {
            stopCodePoll()
            return
        }
        if (System.currentTimeMillis() - codePollStart > DeviceLink.TTL_MS) {
            codeStatus?.text = L.t("Код истёк. Закройте окно и попробуйте снова.")
            stopCodePoll()
            Thread { DeviceLink.removePair(code) }.start()
            return
        }
        Thread {
            var state: DeviceLink.PairState? = null
            var why: String? = null
            try {
                state = DeviceLink.readPair(code)
            } catch (e: Exception) {
                why = e.message
            }
            ui.post {
                if (codePollCode.get() != code) return@post
                when {
                    why != null -> codeStatus?.text = L.t("Нет связи с облаком. Проверяем ещё…")
                    state is DeviceLink.PairState.Ready -> {
                        val id = state.device
                        // Ключ и привязка — один ID: сайт и телевизор смотрят в одну ветку.
                        prefs.edit().putString("devid", id).putString("devlinked", id).apply()
                        stopCodePoll()
                        Thread { DeviceLink.removePair(code) }.start()
                        // Список с телевизора уже опубликован при создании кода. Не перезаписываем
                        // его здесь: пользователь мог изменить плейлисты в браузере за время ввода кода.
                        closeAppDlg()
                        ui.removeCallbacks(deviceSyncTick)
                        ui.postDelayed(deviceSyncTick, 0)
                        if (::tvLink.isInitialized) tvLink.text = L.t("Подключено к сайту — плейлистами можно управлять в браузере")
                        updateLinkButton()
                        toast(L.t("Телевизор привязан. Плейлистами можно управлять на сайте."))
                    }
                    state is DeviceLink.PairState.Missing -> {
                        codeStatus?.text = L.t("Код не найден. Закройте окно и попробуйте снова.")
                        stopCodePoll()
                    }
                    else -> codeStatus?.text = L.t("Жду привязки…")
                }
                if (codePollCode.get() == code) ui.postDelayed(codePoll, 2000)
            }
        }.start()
    }

    /**
     * Отключить телевизор от сайта: синхронизация выключается, но ветка устройства в облаке
     * (клиент, имя и плейлисты) остаётся — её удаление раньше теряло привязку и список с сайта.
     */
    private fun unlinkDevice() {
        prefs.edit().remove("devlinked").remove("devrev").remove("devsig").apply()
        ui.removeCallbacks(deviceSyncTick)
        closeAppDlg()
        if (::tvLink.isInitialized) tvLink.text = L.t("Не подключено к сайту. «Привязать устройство к сайту» — один раз привязать устройство.")
        updateLinkButton()
        toast(L.t("Телевизор отключён от сайта"))
    }

    /** Останавливает опрос и отсчёт. Временную ветку удаляет вызывающий код. */
    private fun stopCodePoll() {
        codePollCode.set(null)
        ui.removeCallbacks(codePoll)
        ui.removeCallbacks(codeTick)
        codeTimer = null
    }

    private fun savePlaylist(name: String, pl: String, epg: String, oldPl: String = "", push: Boolean = true) {
        val old = prefs.getString("saved_playlists", "") ?: ""
        // [oldPl] — прежний адрес при смене ссылки: старую карточку убираем, чтобы не было дубля.
        val lines = old.split("\n").filter {
            it.isNotEmpty() && it.split("\t").getOrNull(1) != pl && (oldPl.isEmpty() || it.split("\t").getOrNull(1) != oldPl)
        }.toMutableList()
        lines.add(listOf(name, pl, epg).joinToString("\t").replace("\n", " "))
        prefs.edit().putString("saved_playlists", lines.joinToString("\n")).apply()
        // Плейлист сохранён заново — он больше не удалённый, иначе не появится в списке источников.
        forgetRemoved(pl)
        // Любое изменение списка плейлистов сразу отправляется на сайт.
        if (push) pushDeviceAsync()
    }

    private fun savedPlaylists(): List<Server> =
        (prefs.getString("saved_playlists", "") ?: "").split("\n").mapNotNull {
            val p = it.split("\t")
            if (p.size >= 2 && p[1].isNotEmpty()) Server(p[0], p[1], p.getOrElse(2) { "" }) else null
        }

    /**
     * Все плейлисты для менеджера: сохранённые плюс те, что добавлены на телевизоре раньше
     * (они могут лежать только в `pl`/`selected_playlists`, без записи в `saved_playlists`).
     * Недостающие записи сразу дописываются в `saved_playlists`, чтобы ушли на сайт.
     */
    private fun allPlaylists(): List<Server> {
        val saved = savedPlaylists().filter { it.pl !in plRemoved }.toMutableList()
        val known = saved.map { it.pl }.toHashSet()
        // Плейлисты, реально загруженные на ТВ: даже если настройки пусты, каналы помнят свой источник.
        val loaded = (chans.map { it.src } + sources.map { it.key })
            .filter { it.isNotEmpty() && it != "local" && !it.startsWith("local:") && it !in plRemoved }
        // Плюс всё из pl / selected_playlists (в том числе введённое вручную).
        val keys = (selectedList() + loaded).distinct().filter { it.isNotEmpty() && it !in plRemoved }
        val extra = keys.filter { it !in known }
        if (extra.isNotEmpty()) {
            val lines = saved.map { listOf(it.name, it.pl, it.epg).joinToString("\t").replace("\n", " ") }.toMutableList()
            extra.forEach { key ->
                // Если своего имени нет — оставляем пустым: в таблице будет «—», а не адрес сервера.
                val n = customName(key) ?: ""
                lines.add(listOf(n, key, "").joinToString("\t").replace("\n", " "))
                saved.add(Server(n, key, ""))
            }
            // Сохраняем найденное, чтобы плейлисты не терялись и уходили на сайт.
            prefs.edit()
                .putString("saved_playlists", lines.joinToString("\n"))
                .putString("selected_playlists", keys.joinToString("\n"))
                .putString("pl", keys.joinToString("\n"))
                .apply()
        }
        return saved
    }

    /* ---------- своё имя плейлиста ---------- */

    /** Своё имя плейлиста из настроек (`plnames`, строки «ключ\tимя»). null — не задано. */
    private fun customName(key: String): String? =
        (prefs.getString("plnames", "") ?: "").split("\n").firstOrNull {
            it.split("\t").getOrNull(0) == key
        }?.split("\t")?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }

    /**
     * Единое переименование плейлиста: пишет имя в оба хранилища (`saved_playlists` — главное,
     * и `plnames` — синхронно), сразу обновляет все экраны и отправляет на сайт.
     * [removeKey] — прежний адрес при смене ссылки (его запись в `plnames` убирается).
     */
    private fun renamePlaylist(key: String, name: String, removeKey: String = "") {
        if (key.isBlank()) return
        prefs.edit()
            .putString("saved_playlists", PlNames.savedWithName(prefs.getString("saved_playlists", "") ?: "", key, name))
            .putString("plnames", PlNames.namesWithCustom(prefs.getString("plnames", "") ?: "", key, name, removeKey))
            .apply()
        refreshPlaylistNames()
        pushDeviceAsync()
    }

    /** Разносит актуальные имена плейлистов по открытым экранам и данным в памяти (после смены prefs). */
    private fun refreshPlaylistNames() {
        val cache = HashMap<String, String>()
        fun nameOf(k: String): String = cache.getOrPut(k) { sourceName(k) }
        sources = sources.map { Source(it.key, nameOf(it.key)) }
        chans.forEach { if (it.src.isNotEmpty()) it.srcName = nameOf(it.src) }
        Session.chans = chans
        prefs.edit().putString("srvn", selectedList().joinToString(", ") { nameOf(it) }).apply()
        if (::tvSrv.isInitialized) tvSrv.text = srvLabel()
        if (::grpList.isInitialized) {
            val sel = grpList.selectedItemPosition
            ad(grpList).set(groupRows())
            if (sel >= 0) grpList.setSelection(sel.coerceAtMost((ad(grpList).count - 1).coerceAtLeast(0)))
        }
        if (::chList.isInitialized) renderChans()
        refreshTitle()
    }

    /** Новое имя плейлиста из меню группы: сохраняет и обновляет всё, где оно показано. */
    private fun applyCustomName(key: String, name: String) {
        renamePlaylist(key, name)
        val n = sourceName(key)
        toast(L.f("Плейлист переименован: {0}", n))
        if (::grpList.isInitialized && grpList.visibility == View.VISIBLE) grpList.requestFocus()
    }

    /** Меню плейлиста в списке групп: свернуть/развернуть его группы и переименовать. */
    private fun showSourceMenu(g: String) {
        val key = srcSel(g) ?: return
        val s = sources.firstOrNull { it.key == key } ?: return
        val open = key in srcOpen
        val info = TextView(this).apply {
            text = L.f("каналов: {0}", chans.count { it.src == key })
            textSize = 14f; setTextColor(Theme.gray); setPadding(dp(2), 0, dp(2), dp(4))
        }
        showOverlayDialog(s.name, info, 0, false,
            (if (open) L.t("▾ Свернуть плейлист") else L.t("▸ Развернуть плейлист")) to {
                if (open) srcOpen.remove(key) else srcOpen.add(key)
                closeAppDlg()
                refreshSourceRows(g)
            },
            L.t("✎ Переименовать плейлист…") to { showRenamePlaylistDialog(key) },
            L.t("Отмена") to { closeAppDlg() })
    }

    /** Обновляет список групп и возвращает фокус на строку плейлиста [g]. */
    private fun refreshSourceRows(g: String) {
        val rows = groupRows()
        ad(grpList).set(rows)
        val pos = rows.indexOfFirst { it.tag == "src" && it.key == g }
        if (pos >= 0) { grpList.setSelection(pos); grpList.requestFocus() }
    }

    /** Окно ввода своего имени плейлиста. Пустое имя — снова автоматическое. */
    private fun showRenamePlaylistDialog(key: String) {
        val savedName = savedPlaylists().firstOrNull { it.pl == key }?.name?.trim().orEmpty()
        val current = savedName.ifEmpty { customName(key) ?: "" }
        val ed = EditText(this).apply {
            setText(current)
            hint = L.t("Новое имя плейлиста (пусто — автоматическое)")
            setSingleLine()
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = L.t("Сейчас: ") + sourceName(key)
                textSize = 13f; setTextColor(Theme.gray); setPadding(dp(2), 0, dp(2), dp(8))
            })
            addView(ed)
        }
        val actions = ArrayList<Pair<String, () -> Unit>>()
        actions.add(L.t("Сохранить") to {
            val v = ed.text.toString(); closeAppDlg(); applyCustomName(key, v)
        })
        if (current.isNotEmpty()) actions.add(L.t("Сбросить имя") to { closeAppDlg(); applyCustomName(key, "") })
        actions.add(L.t("Отмена") to { closeAppDlg() })
        showOverlayDialog(L.t("Переименовать плейлист"), box, 0, true, *actions.toTypedArray())
    }

    /* ---------- часовой пояс программы (в минутах) ---------- */

    /**
     * Пояса конкретных адресов XMLTV. Хранятся строкой «адрес<TAB>минуты\n…» в настройке `epgtz`,
     * чтобы у каждого плейлиста был свой пояс. Адрес без записи использует общий пояс.
     */
    private fun epgTzMap(): Map<String, Int> {
        val m = HashMap<String, Int>()
        (prefs.getString("epgtz", "") ?: "").split("\n").forEach { line ->
            val p = line.split("\t")
            if (p.size >= 2) p[0].trim().toIntOrNull()?.let { m[p[1].trim()] = it }
        }
        return m
    }

    /** Пояс для адреса: свой, если задан, иначе общий. */
    private fun epgTzFor(url: String): Int = epgTzMap()[url] ?: tzMin()

    /** Сохраняет пояса: [values] — пары «адрес → минуты». */
    private fun saveEpgTz(values: Map<String, Int>) {
        val ordered = LinkedHashMap(values)
        epgTzMap().forEach { (u, m) -> if (u !in ordered && u.isNotEmpty()) ordered[u] = m }
        prefs.edit().putString("epgtz", ordered.entries.joinToString("\n") { "${it.value}\t${it.key}" }).apply()
    }

    /**
     * Перестраивает вкладку «Телепрограмма»: сверху общая ссылка с поясом, затем кнопка
     * с переходом в подменю плейлистов, затем остальные кнопки и статистика.
     * Пары «адрес + пояс» плейлистов живут в отдельном окне и сюда не добавляются.
     */
    private fun rebuildEpgFields() {
        if (!::epgBox.isInitialized) return
        epgBox.removeAllViews()
        epgFields.clear()

        fun label(t: String) = TextView(this).apply {
            text = t; textSize = 12f; setTextColor(Theme.gray); setPadding(dp(2), dp(8), dp(2), dp(3))
        }

        // Общий адрес-запасной в том же поле etEpg, что использовалось раньше,
        // чтобы старые вызовы (applySource/persistSetup) продолжили работать без изменений.
        // У плейлистов со встроенной программой (url-tvg) используется она, а это поле — для остальных.
        epgBox.addView(label(L.t("Общий адрес XMLTV (для плейлистов без встроенного; пусто — epgx.net)")))
        epgBox.addView(etEpg)
        // Статус загрузки — сразу под полем адреса, чтобы он был виден без прокрутки.
        epgBox.addView(tvStat)
        updateEpgPlaylistsLabel()
        epgBox.addView(btEpgPlaylists)
        epgBox.addView(btEpgProfile)
        epgBox.addView(btType)
        epgBox.addView(btEpg)
        epgBox.addView(btEpgReset)

        // Фокус пультом: общая ссылка -> кнопка плейлистов -> остальные кнопки.
        val chain = listOf(etEpg, btEpgPlaylists, btEpgProfile, btType, btEpg, btEpgReset)
        chain.forEachIndexed { i, v ->
            if (i > 0) v.nextFocusUpId = chain[i - 1].id
            if (i < chain.size - 1) v.nextFocusDownId = chain[i + 1].id
        }
    }

    /** Сохранённые встроенные адреса программ (url-tvg) из плейлистов: строки «ключ<TAB>адрес». */
    private fun readPlEpgMap(): Map<String, String> {
        val m = HashMap<String, String>()
        (prefs.getString("plepg", "") ?: "").split("\n").forEach { line ->
            val p = line.split("\t")
            if (p.size >= 2 && p[0].isNotBlank() && p[1].isNotBlank()) m[p[0].trim()] = p[1].trim()
        }
        return m
    }

    /** Запоминает встроенные адреса программ по ключам плейлистов (в памяти и в настройках — переживают перезапуск). */
    private fun savePlEpgMap(m: Map<String, String>) {
        val clean = LinkedHashMap<String, String>()
        m.forEach { (k, v) ->
            val u = v.trim()
            if (k.isNotBlank() && u.isNotEmpty()) clean[k] = u
        }
        plEpgBySrc = clean
        val text = clean.entries.joinToString("\n") { (k, v) ->
            k.replace("\n", " ").replace("\t", " ") + "\t" + v.replace("\n", " ").replace("\t", " ")
        }
        prefs.edit().putString("plepg", text).apply()
    }

    /** Подпись кнопки подменю EPG плейлистов с текущим количеством плейлистов. */
    private fun updateEpgPlaylistsLabel() {
        if (!::btEpgPlaylists.isInitialized) return
        btEpgPlaylists.text = L.f("Телепрограммы из плейлистов ({0})", allPlaylists().size)
    }

    /**
     * Подменю «Телепрограммы из плейлистов»: по паре «ссылка XMLTV + часовой пояс» на каждый
     * плейлист. Окно с прокруткой, чтобы не растягивать вкладку на весь экран.
     * «Сохранить» записывает изменения и сразу перезагружает программу; «Отмена» ничего не трогает.
     */
    private fun showEpgPlaylistsDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { isFocusable = false; addView(box) }
        val fields = ArrayList<EpgField>()
        val tzs = epgTzMap()

        fun label(t: String) = TextView(this).apply {
            text = t; textSize = 12f; setTextColor(Theme.gray); setPadding(dp(2), dp(8), dp(2), dp(3))
        }
        fun epgField(text: String, hint: String, isTz: Boolean): EditText = EditText(this).apply {
            setText(text); this.hint = hint; setSingleLine()
            if (isTz) inputType = InputType.TYPE_CLASS_TEXT
            isFocusable = true; isClickable = true
            minHeight = dp(44); minimumHeight = dp(44)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE; cornerRadius = dp(10).toFloat()
                setColor(Glass.overWhite(Theme.deep, 0x08)); setStroke(dp(1), Theme.cardStroke)
            }
            setTextColor(Color.WHITE); setHintTextColor(0xFF667780.toInt()); textSize = 14f
            id = View.generateViewId()
            setOnClickListener { showKeyboard(this) }
        }

        val plist = allPlaylists()
        if (plist.isEmpty()) {
            box.addView(TextView(this).apply {
                text = L.t("Плейлистов пока нет. Добавьте их кнопкой «Добавить плейлист».")
                textSize = 14f; setTextColor(Theme.gray); setPadding(dp(4), dp(16), dp(4), dp(16))
            })
        }
        val builtIn = plEpgBySrc.ifEmpty { readPlEpgMap() }
        val globalEpg = (prefs.getString("epg", "") ?: "").trim()
        plist.forEach { srv ->
            box.addView(label(L.f("Плейлист: {0}", srv.name.ifBlank { sourceName(srv.pl) })))
            val built = EpgPlan.builtIn(builtIn[srv.pl])
            box.addView(TextView(this).apply {
                text = if (built.isNotEmpty()) L.f("Встроенная из плейлиста: {0}", built)
                       else L.t("Встроенной программы в плейлисте нет")
                textSize = 12f; setTextColor(Theme.accent); setPadding(dp(2), 0, dp(2), dp(4))
            })
            val urlHint = if (built.isNotEmpty()) L.t("не используется: встроенная из плейлиста главнее")
                         else L.t("свой адрес XMLTV (пусто = общая)")
            // Старый общий/встроенный адрес, случайно попавший в слот плейлиста, не показываем как ручной
            val old = srv.epg.trim()
            val fieldVal = if (built.isNotEmpty() && (old.isEmpty() || old == DEFAULT_EPG || old == EpgPlan.general(globalEpg))) "" else old
            val urlEt = epgField(fieldVal, urlHint, false)
            val tzEt = epgField(Tz.format(tzs[srv.pl] ?: tzMin()), L.t("0, 3, 5.5 или 5:30"), true)
            box.addView(label(L.t("Ссылка XMLTV"))); box.addView(urlEt)
            box.addView(label(L.t("Часовой пояс, часов от UTC"))); box.addView(tzEt)
            fields.add(EpgField(srv.pl, urlEt, tzEt))
        }

        // Фокус пультом: адрес -> его пояс -> следующий плейлист -> ...
        val chain = fields.flatMap { listOf(it.url, it.tz) }
        chain.forEachIndexed { i, v ->
            if (i > 0) v.nextFocusUpId = chain[i - 1].id
            if (i < chain.size - 1) v.nextFocusDownId = chain[i + 1].id
        }

        val dm = resources.displayMetrics
        val screenDp = dm.heightPixels / dm.density
        val listDp = (screenDp * 0.6).toInt().coerceIn(180, 520)
        showOverlayDialog(L.t("Телепрограммы из плейлистов"), scroll, listDp, true, 640, false,
            L.t("Сохранить") to {
                val changed = persistEpgFields(fields)
                updateEpgPlaylistsLabel()
                closeAppDlg()
                if (changed && chans.isNotEmpty()) {
                    toast(L.t("Загрузка программы передач…"))
                    epgStatus = L.t("загрузка…"); refreshEpgStat()
                    pushDeviceAsync()
                    val cs = chans; val g = loadGen.get(); val tz = tzMin()
                    Thread { loadEpgNow(cs, plEpgUrl, true, tz, g) }.start()
                }
            },
            L.t("Отмена") to { closeAppDlg() }
        )
    }

    /**
     * Сохраняет адреса и пояса из вкладки «Телепрограмма»: адрес плейлиста пишется в
     * `saved_playlists`, его пояс — в `epgtz`. Возвращает true, если что-то изменилось
     * (чтобы перезагрузить программу без перезагрузки плейлиста).
     */
    private fun persistEpgFields(fields: List<EpgField> = epgFields): Boolean {
        if (fields.isEmpty()) return false
        val saved = savedPlaylists().toMutableList()
        val tzChanges = LinkedHashMap<String, Int>()
        var plChanged = false
        var tzChanged = false
        val oldTzs = epgTzMap()
        for (f in fields) {
            val url = f.url.text.toString().trim()
            val tz = Tz.parse(f.tz.text.toString())
            val idx = saved.indexOfFirst { it.pl == f.key }
            if (idx >= 0) {
                if (saved[idx].epg.trim() != url) { saved[idx] = Server(saved[idx].name, saved[idx].pl, url); plChanged = true }
            } else if (url.isNotEmpty()) {
                saved.add(Server("", f.key, url)); plChanged = true
            }
            if (tz != (oldTzs[f.key] ?: tzMin())) { tzChanges[f.key] = tz; tzChanged = true }
        }
        if (plChanged) {
            prefs.edit().putString("saved_playlists", saved.joinToString("\n") {
                listOf(it.name, it.pl, it.epg).joinToString("\t").replace("\n", " ")
            }).apply()
        }
        if (tzChanged) {
            val all = LinkedHashMap(oldTzs)
            all.putAll(tzChanges)
            saveEpgTz(all)
        }
        return plChanged || tzChanged
    }

    /** Сохранённый общий пояс в минутах; старое значение в часах («tz») пересчитывается. */
    private fun tzMin(): Int = if (prefs.contains("tzm")) prefs.getInt("tzm", 0) else prefs.getInt("tz", 0) * 60

    /** Архивная передача закончилась: включаем следующую из программы, а если её нет (или она ещё не вышла) — прямой эфир. */
    private fun archEnded() {
        val a = arch ?: return
        val cam = arcOwner ?: cur ?: return
        val n = now()
        // Идущая передача: наше архивное окно заканчивается запасом до «сейчас», поэтому при достижении
        // конца перезапускаем его с новой (уже записанной) границей и продолжаем с того же места,
        // а не выбрасываем в эфир.
        if (a.e > n) {
            val playable = (Iptv.archiveEnd(a.s, a.e, n) - a.s) * 1000
            val pos = player.currentPosition
            val from = if (pos >= 0 && pos < playable - 500) pos else maxOf(0L, playable - 1000)
            playArch(a, from = from, announce = false)
            showSeek()
            return
        }
        val eid = cam.eid   // eid может обновиться в фоне — фиксируем копию
        val nx = epg[eid]?.firstOrNull { it.s >= a.e }
        if (nx != null && nx.s < n) playArch(nx)
        else { playChan(cam); toast(L.t("Архив закончился — прямой эфир")) }
    }

    /** «О программе»: версия, описание, изменения в текущей версии, разработчик. */
    private fun showAbout() {
        val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        val build = try { Updater.installedCode(this) } catch (e: Exception) { 0L }
        fun tx(t: String, size: Float, color: Int, top: Int = 0) = TextView(this).apply {
            text = t; textSize = size; setTextColor(color); setPadding(0, dp(top), 0, 0)
        }
        val gray = Theme.gray
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
            addView(tx(L.f("Версия {0} · сборка {1}", ver, build), 17f, Theme.accent))
            addView(tx(L.t("Разработчик: ") + getString(R.string.about_dev), 16f, Color.WHITE, 4))
            addView(tx(L.t("О ПРОГРАММЕ"), 12f, gray, 16))
            addView(tx(getString(R.string.about_desc), 16f, Color.WHITE, 3))
            addView(tx(L.f("ЧТО НОВОГО В ВЕРСИИ {0}", ver), 12f, gray, 16))
            addView(tx(getString(R.string.about_changes), 16f, Color.WHITE, 3))
        }
        // фокусируемый ScrollView: на пульте текст прокручивается стрелками
        val sv = ScrollView(this).apply { isFocusable = true; addView(col) }
        android.app.AlertDialog.Builder(this, R.style.GlassDialog)
            .setTitle(getString(R.string.app_name))
            .setView(sv)
            .setPositiveButton(L.t("Закрыть"), null)
            .show()
    }

    private fun pickFile() {
        try {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            i.addCategory(Intent.CATEGORY_OPENABLE)
            i.type = "*/*"
            if (!canHandle(i)) throw IOException(L.t("нет окна выбора файлов"))
            startActivityForResult(i, 7)
        } catch (e: Exception) {
            toast(L.t("Нет выбора файлов. Положите плейлист в ") + getExternalFilesDir(null)?.absolutePath)
        }
    }

    /* ---------- резервная копия настроек ---------- */
    private fun appVersion(): String = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "?" } catch (e: Exception) { "?" }

    /** Этот экран — текущий (не заменён пересозданием при смене темы или языка). */
    private fun isCurrent(): Boolean = currentActivity?.get() === this

    /** Есть ли в системе приложение, умеющее выполнить [i]. Без проверки на боксах без окна выбора файлов система сама пишет «Действие не поддерживается». */
    private fun canHandle(i: Intent): Boolean = try { i.resolveActivity(packageManager) != null } catch (e: Exception) { false }

    private fun backupName() = "noxis-settings-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".json"

    private fun hasStoragePerm(): Boolean =
        android.os.Build.VERSION.SDK_INT >= 29 || android.os.Build.VERSION.SDK_INT < 23 ||
            checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Сохранить настройки сразу, без окна выбора файлов: в «Загрузки» и в папку приложения. На Android 6–9 один раз спросит разрешение. */
    private fun exportSettings() {
        if (!hasStoragePerm() && !askedStorage) {
            askedStorage = true
            requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), RC_PERM)
            return
        }
        Thread { writeBackup(backupName()) }.start()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == RC_PERM) exportSettings()   // разрешили или нет — сохраняем: без разрешения копия попадёт в папку приложения
    }

    /** Показывает результат окном: путь к файлу должен быть виден, пока его не прочитают. Вызывать из потока интерфейса. */
    private fun showInfo(title: String, msg: String) {
        // экран пересоздан (смена темы или языка): фоновые потоки старого экрана его окна не показывают
        if (isFinishing || isDestroyed || !isCurrent()) return
        android.app.AlertDialog.Builder(this, R.style.GlassDialog)
            .setTitle(title).setMessage(msg).setPositiveButton("OK", null).show()
    }

    /** Кладёт копию в общую папку «Загрузки» (Android 10+, разрешения не нужны). false — не вышло или система старше. */
    private fun saveToDownloads(bytes: ByteArray, name: String): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 29) {
            if (!hasStoragePerm()) return false
            return try {
                @Suppress("DEPRECATION")
                val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                dir.mkdirs()
                File(dir, name).writeBytes(bytes)
                true
            } catch (e: Exception) { false }
        }
        return try {
            val cv = android.content.ContentValues()
            cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
            cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/json")
            cv.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
            val uri = contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return false
            (contentResolver.openOutputStream(uri) ?: return false).use { it.write(bytes) }
            true
        } catch (e: Exception) { false }
    }

    /** Последняя копия, которую это приложение само положило в «Загрузки» (чужие файлы без разрешения не видны). */
    private fun findDownloadsBackup(): Uri? {
        if (android.os.Build.VERSION.SDK_INT < 29) return null
        return try {
            val col = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
            contentResolver.query(col, arrayOf(android.provider.MediaStore.MediaColumns._ID),
                android.provider.MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?", arrayOf("noxis-settings%"),
                android.provider.MediaStore.MediaColumns.DATE_ADDED + " DESC")?.use { c ->
                if (c.moveToFirst()) android.content.ContentUris.withAppendedId(col, c.getLong(0)) else null
            }
        } catch (e: Exception) { null }
    }

    /** Копия в общей папке «Загрузки» на Android 6–9 (нужно разрешение на запись; на 10+ используется [findDownloadsBackup]). */
    private fun findLegacyBackup(): File? {
        if (android.os.Build.VERSION.SDK_INT >= 29 || !hasStoragePerm()) return null
        return try {
            @Suppress("DEPRECATION")
            val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
            dir.listFiles { x -> x.name.startsWith("noxis-settings") && x.name.endsWith(".json") }?.maxByOrNull { it.lastModified() }
        } catch (e: Exception) { null }
    }

    /**
     * Записывает настройки в папку приложения и дополнительно в «Загрузки». Вызывать из фонового потока.
     */
    private fun writeBackup(name: String) {
        try {
            val bytes = SettingsBackup.export(prefs.all, appVersion(), SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()))
                .toByteArray(Charsets.UTF_8)
            val lines = ArrayList<String>()
            var err = ""
            try {
                val dir = getExternalFilesDir(null) ?: throw IOException(L.t("нет папки приложения"))
                val f = File(dir, SettingsBackup.FILE_NAME)
                f.writeBytes(bytes)
                lines.add(L.t("Папка приложения:\n") + f.absolutePath)
            } catch (e: Exception) { err = e.javaClass.simpleName + ": " + e.message }
            if (saveToDownloads(bytes, name)) lines.add(0, L.f("Папка «Загрузки»:\n{0}", name))
            runOnUiThread {
                if (lines.isEmpty()) showInfo(L.t("Не удалось сохранить"), err.ifEmpty { L.t("некуда записать файл") })
                else showInfo(L.t("Настройки сохранены"), lines.joinToString("\n\n"))
            }
        } catch (e: Exception) {
            val why = e.javaClass.simpleName + ": " + e.message
            runOnUiThread { showInfo(L.t("Не удалось сохранить"), why) }
        }
    }

    /** Восстановить настройки из файла: системный выбор файла; на приставках без него — копия из папки приложения или «Загрузок». */
    private fun importSettings() {
        try {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            i.addCategory(Intent.CATEGORY_OPENABLE)
            i.type = "*/*"
            if (!canHandle(i)) throw IOException(L.t("нет окна выбора файлов"))
            startActivityForResult(i, RC_IMPORT)
        } catch (e: Exception) {
            Thread {
                val dir = getExternalFilesDir(null)
                val f = dir?.let { File(it, SettingsBackup.FILE_NAME) }
                val d = findDownloadsBackup()
                val lg = findLegacyBackup()
                when {
                    f != null && f.exists() -> readBackup(null, f)
                    d != null -> readBackup(d, null)
                    lg != null -> readBackup(null, lg)
                    else -> runOnUiThread {
                        toast(L.t("Нет выбора файлов. Положите ") + SettingsBackup.FILE_NAME + L.t(" в ") + dir?.absolutePath)
                    }
                }
            }.start()
        }
    }

    /** Общая часть чтения: получает байты, проверяет файл настроек и спрашивает подтверждение. Вызывать из фонового потока. */
    private fun runBackupRead(failMsg: String, load: () -> ByteArray) {
        try {
            val m = SettingsBackup.parse(Iptv.text(load()))
            runOnUiThread { confirmRestore(m) }
        } catch (e: SettingsBackup.BadBackup) {
            runOnUiThread { toast(e.message ?: L.t("Это не файл настроек")) }
        } catch (e: TooBigException) {
            runOnUiThread { toast(L.t("Файл слишком большой для файла настроек")) }
        } catch (e: CloudBackup.CloudError) {
            runOnUiThread { toast(e.message ?: failMsg) }
        } catch (e: Exception) {
            runOnUiThread { toast(failMsg) }
        }
    }

    private fun readBackup(u: Uri?, f: File?) = runBackupRead(L.t("Не удалось прочитать файл")) {
        val ins = (if (u != null) contentResolver.openInputStream(u) else f?.inputStream()) ?: throw IOException(L.t("нет доступа к файлу"))
        ins.use { Iptv.readLimited(it, SettingsBackup.MAX_BYTES) }
    }

    /** «Сохранить в облако»: тот же текст настроек, что и в файл, но на сервере; в ответ показываем код. */
    private fun cloudSave() {
        toast(L.t("Сохранение в облако…"))
        Thread {
            try {
                val json = SettingsBackup.export(prefs.all, appVersion(), SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()))
                val code = CloudBackup.save(json)
                runOnUiThread { showCloudCode(code) }
            } catch (e: Exception) {
                val why = e.message ?: e.javaClass.simpleName
                runOnUiThread { toast(why) }
            }
        }.start()
    }

    /** Окно с кодом: его переписывают на другое устройство, поэтому он крупный и копируется в буфер. */
    private fun showCloudCode(code: String) {
        if (isFinishing || isDestroyed || !isCurrent()) return
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = code
                textSize = 36f
                setTextColor(Theme.accent)
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(10))
                letterSpacing = 0.15f
            })
            addView(TextView(this@MainActivity).apply {
                text = L.t("Запишите код. На другом устройстве: «Резервная копия» → «Восстановить по коду».")
                textSize = 13f; setTextColor(Theme.gray); gravity = Gravity.CENTER
            })
        }
        showOverlayDialog(L.t("Настройки сохранены в облако"), box, 0, false,
            L.t("Скопировать код") to { copyCode(code); closeAppDlg(); toast(L.t("Код скопирован")) },
            L.t("Закрыть") to { closeAppDlg() })
    }

    private fun copyCode(code: String) {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Noxis IPTV", code))
        } catch (e: Exception) { }
    }

    /** «Восстановить по коду»: ввод 6 символов, загрузка из облака и обычное подтверждение замены настроек. */
    private fun cloudRestore() {
        val et = EditText(this).apply {
            hint = "XXXXXX"
            setSingleLine()
            textSize = 24f
            gravity = Gravity.CENTER
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            filters = arrayOf(android.text.InputFilter.LengthFilter(CloudBackup.CODE_LEN))
        }
        val pad = dp(20)
        val box = FrameLayout(this).apply { setPadding(pad, dp(8), pad, 0); addView(et, FrameLayout.LayoutParams(-1, -2)) }
        android.app.AlertDialog.Builder(this, R.style.GlassDialog)
            .setTitle(L.t("Восстановить по коду"))
            .setMessage(L.t("Код из 6 символов, который показало приложение при сохранении в облако."))
            .setView(box)
            .setPositiveButton(L.t("Загрузить")) { _, _ ->
                val code = CloudBackup.normalize(et.text.toString())
                if (code == null) toast(L.f("Код — {0} букв и цифр", CloudBackup.CODE_LEN))
                else {
                    toast(L.t("Загрузка…"))
                    Thread { runBackupRead(L.t("Не удалось загрузить настройки из облака")) { CloudBackup.load(code).toByteArray(Charsets.UTF_8) } }.start()
                }
            }
            .setNegativeButton(L.t("Отмена"), null)
            .show()
    }

    private fun confirmRestore(m: Map<String, Any>) {
        if (isFinishing || isDestroyed) return
        android.app.AlertDialog.Builder(this, R.style.GlassDialog)
            .setTitle(L.t("Восстановить настройки?"))
            .setMessage(L.f("Параметров в файле: {0}. Текущие настройки (сервер, оформление, избранное, кнопки пульта…) будут заменены, экран перезапустится.", m.size))
            .setPositiveButton(L.t("Восстановить")) { _, _ -> applyRestore(m) }
            .setNegativeButton(L.t("Отмена"), null)
            .show()
    }

    /** Заменяет все настройки из резервной копии значениями из файла и перезапускает экран: он заново читает всё из настроек. */
    private fun applyRestore(m: Map<String, Any>) {
        val vals = LinkedHashMap(m)
        // Локальные плейлисты в копию не входят: без файла ссылки бесполезны.
        // Раньше проверялся только точный "local", а "local:метка" оставался в списке.
        val localKeys = listOf("pl", "selected_playlists").flatMap { k ->
            (vals[k] as? String).orEmpty().split("\n").map { it.trim() }
        }.filter { it == "local" || it.startsWith("local:") }
        fun localFileExists(key: String): Boolean = if (key == "local")
            File(filesDir, "local.m3u").exists()
        else File(filesDir, "local_" + key.removePrefix("local:") + ".m3u").exists()
        if (localKeys.isNotEmpty() && localKeys.all { localFileExists(it) }) {
            // все локальные файлы на месте — оставляем как есть
        } else {
            val kept = localKeys.filter { localFileExists(it) }
            fun trimLocals(raw: String): String = raw.split("\n").map { it.trim() }
                .filter { it.isNotEmpty() && (!(it == "local" || it.startsWith("local:")) || it in kept) }
                .joinToString("\n")
            for (k in listOf("pl", "selected_playlists")) (vals[k] as? String)?.let { vals[k] = trimLocals(it) }
            if ((vals["pl"] as? String).isNullOrEmpty()) { vals.remove("srvn") }
        }
        restoring = true   // onStop старого экрана не должен записать поверх восстановленного свои данные
        val ed = prefs.edit()
        for (k in prefs.all.keys) if (SettingsBackup.isBackupKey(k)) ed.remove(k)
        for ((k, v) in vals) when (v) {
            is String -> ed.putString(k, v)
            is Int -> ed.putInt(k, v)
            is Set<*> -> ed.putStringSet(k, v.filterIsInstance<String>().toSet())
        }
        ed.putBoolean("reopen", true)
        ed.putBoolean("restoring", true)  // Сохраняем флаг для новой instance
        // Восстановленные плейлисты должны показаться в менеджере даже если когда-то были удалены.
        val restoredKeys = listOf("pl", "selected_playlists").flatMap { k ->
            (vals[k] as? String).orEmpty().split("\n").map { it.trim() }
        } + (vals["saved_playlists"] as? String).orEmpty().split("\n").mapNotNull {
            it.split("\t").getOrNull(1)?.trim()
        }
        ed.putString("plremoved", plRemoved.filter { it !in restoredKeys }.joinToString("\n"))
        ed.commit()
        plRemoved = plRemoved.filter { it !in restoredKeys }
        Session.clear()   // плейлист другого сервера: заново загрузить
        recreate()
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val u = data?.data
        // Пункт 7 аудита (File.writeBytes / чтение файла в главном потоке): всё чтение и запись
        // вынесено в фоновый поток — в UI остаются только обновление состояния и тосты.
        // readBackup() и writeBackup() тоже вызываются только из Thread, disk IO в UI отсутствует.
        if (requestCode == RC_IMPORT && resultCode == RESULT_OK && u != null) { Thread { readBackup(u, null) }.start(); return }
        if (requestCode == 7 && resultCode == RESULT_OK && u != null) {
            Thread {
                try {
                    // тот же лимит и та же кодировка (UTF-8 / windows-1251, gzip, BOM), что и у сетевого плейлиста
                    val bytes = (contentResolver.openInputStream(u) ?: throw IOException(L.t("нет доступа к файлу")))
                        .use { Iptv.readLimited(it, Iptv.MAX_PLAYLIST) }
                    val t = Iptv.text(bytes)
                    val key = pendingLocalPlaylistKey.ifEmpty { "local" }
                    pendingLocalPlaylistName = ""; pendingLocalPlaylistKey = ""
                    val isPlaylist = repo.importText(t, key)
                    val fromForm = key == addFormFileKey
                    val file = u.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')?.substringBeforeLast('.')
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (isPlaylist) {
                            if (fromForm) {
                                // Форма «Новый плейлист» сама сохранит файл по кнопке «Сохранить и открыть».
                                val shown = file?.takeIf { it.isNotBlank() } ?: L.t("Локальный файл")
                                addFormFileName?.let { if (it.text.toString().isBlank()) it.setText(shown) }
                                addFormFileHint?.text = L.f("Файл выбран: {0}", shown)
                                toast(L.t("Файл выбран. Нажмите «Сохранить и открыть»."))
                            } else {
                                savePlaylist(file?.takeIf { it.isNotBlank() } ?: L.t("Локальный файл"), key, "")
                                if (addSource(key)) { toast(L.t("Плейлист добавлен")); closePanels(); loadAll(false) }
                            }
                        } else {
                            toast(L.t("Файл не похож на плейлист M3U"))
                            if (fromForm) { addFormFileKey = ""; addFormFileName = null; addFormFileHint = null }
                        }
                    }
                } catch (e: TooBigException) {
                    runOnUiThread { toast(L.f("Файл слишком большой (лимит {0} МБ)", Iptv.MAX_PLAYLIST / 1048576)) }
                } catch (e: Exception) {
                    runOnUiThread { toast(L.t("Не удалось прочитать файл")) }
                }
            }.start()
        }
    }

    /* ---------- загрузка данных ---------- */
    /**
     * Переводит избранное, категории, свой порядок, историю, «продолжить» и последний канал
     * со старого формата ключей («название#номер в общем списке») на устойчивые ключи каналов.
     * Вызывается при каждой загрузке списка: ключи, которых сейчас нет, не трогаются и
     * подхватятся, когда канал появится снова.
     */
    private fun migrateSavedKeys(ch: List<Channel>) {
        if (ch.isEmpty()) return
        val old = LinkedHashSet<String>()
        prefs.getStringSet("fav", emptySet())?.let { old.addAll(it) }
        for (n in prefs.getStringSet("cats", emptySet()) ?: emptySet())
            prefs.getStringSet("cat:$n", emptySet())?.let { old.addAll(it) }
        old.addAll(customOrder)
        old.addAll(history)
        resume.keys.mapTo(old) { resumeKey(it) }
        for ((k, v) in prefs.all) {
            if ((k == "lastk" || k.startsWith("lastk_")) && v is String && v.isNotEmpty()) old.add(v)
        }
        val map = Iptv.migrateKeys(old, ch)
        if (map.isEmpty()) return

        val favNow = prefs.getStringSet("fav", emptySet()) ?: emptySet()
        val newFav = favNow.mapTo(LinkedHashSet()) { map[it] ?: it }
        if (newFav != favNow) favs.replace(newFav)
        categories.migrate(map)

        val newOrder = customOrder.map { map[it] ?: it }.distinct()
        if (newOrder != customOrder) { customOrder = newOrder.toMutableList(); saveOrder() }

        val newHist = history.map { map[it] ?: it }.distinct()
        if (newHist != history) {
            history.clear(); history.addAll(newHist)
            prefs.edit().putString("hist", history.joinToString("\n")).apply()
        }

        if (resume.isNotEmpty()) {
            val nr = LinkedHashMap<String, Long>()
            for ((k, v) in resume) {
                val ok = resumeKey(k)
                nr[(map[ok] ?: ok) + k.substring(ok.length)] = v
            }
            if (nr.keys != resume.keys) {
                resume.clear(); resume.putAll(nr)
                prefs.edit().putString("resume", resume.entries.joinToString("\n") { "${it.value}|${it.key}" }).apply()
            }
        }

        val ed = prefs.edit()
        var lastChanged = false
        for ((k, v) in prefs.all.toList()) {
            if ((k == "lastk" || k.startsWith("lastk_")) && v is String) {
                val nv = map[v]
                if (nv != null && nv != v) { ed.putString(k, nv); lastChanged = true }
            }
        }
        if (lastChanged) ed.apply()
    }

    /** Ключ канала из записи «продолжить просмотр»: «окей@начало» -> «окей». */
    private fun resumeKey(k: String): String {
        val i = k.lastIndexOf('@')
        return if (i > 0 && k.substring(i + 1).toLongOrNull() != null) k.substring(0, i) else k
    }

    /**
     * Показывает каналы: группа при запуске, текущий канал, значки меню. Вызывать из потока интерфейса.
     * [quiet] — канал уже играет: не перезапускать звук и не сбрасывать позицию в списке
     * (копия плейлиста показана сразу, а свежий список доехал секундой позже).
     */
    private fun applyChannels(ch: List<Channel>, msg: String, quiet: Boolean = false) {
        chans = ch
        migrateSavedKeys(ch)
        groups = ch.map { it.group }.distinct()
        // источники для списка групп: только те, у которых есть каналы
        val keys = ch.map { it.src }.filter { it.isNotEmpty() }.distinct()
            .sortedBy { plOrder.indexOf(it).let { i -> if (i < 0) plOrder.size else i } }
        // Каналы загрузились — фиксируем их источники в настройках, чтобы менеджер плейлистов
        // видел их даже если pl/selected_playlists оказались пусты.
        if (keys.isNotEmpty()) {
            val known = savedPlaylists().map { it.pl }.toHashSet()
            val lines = savedPlaylists().map {
                listOf(it.name, it.pl, it.epg).joinToString("\t").replace("\n", " ")
            }.toMutableList()
            keys.forEach { k ->
                if (k !in known) {
                    lines.add(listOf("", k, "").joinToString("\t"))
                    known.add(k)
                }
            }
            // Не трогаем pl/selected_playlists: их ведёт пользователь, только пополняем список.
            prefs.edit().putString("saved_playlists", lines.joinToString("\n")).apply()
            // Каналы реально загрузились с этого источника — он больше не «удалённый».
            keys.forEach { forgetRemoved(it) }
        }
        sources = keys.map { k ->
            val n = ch.firstOrNull { it.src == k }?.srcName?.takeIf { it.isNotBlank() } ?: sourceName(k)
            Source(k, n)
        }
        multiSrc = sources.size > 1
        if (!multiSrc) srcOpen.clear()
        val sm = prefs.getString("start", "fav")
        val lg = prefs.getString("lgrp", G_ALL) ?: G_ALL
        val startFav = sm == "fav" && ch.any { isFav(it) }
        // выбранная группа (категория или источник) сохраняется при обновлении списка, если она ещё существует
        val keepGrp = grp != G_ALL && grp != G_FAV && grp != G_HIST && grp != G_FIND && validGroup(grp)
        // поиск переживает обновление плейлиста; если каналов не осталось — выходим из него
        if (findActive && chans.isEmpty()) closeFind()
        if (!findActive && (!keepGrp || chans.isEmpty())) {
            grp = when {
                startFav -> G_FAV
                sm == "last" && (lg == G_FAV || lg == G_HIST || lg == G_ALL || validGroup(lg)) -> lg
                else -> G_ALL
            }
            zapGrp = if (startFav) G_FAV else null
        }
        if (msg.isNotEmpty()) toast(msg)
        val plKey = Integer.toHexString((prefs.getString("pl", "") ?: "").hashCode())
        val lk = prefs.getString("lastk_$plKey", prefs.getString("lastk", "")) ?: ""
        // Пустой список (последний плейлист удалён) — канала нет, ничего не запускаем.
        val first = if (ch.isEmpty()) null
        else ch.firstOrNull { lk.isNotEmpty() && it.okey == lk } ?: ch.getOrElse(prefs.getInt("last", 0)) { ch[0] }
        val playing = cur
        when {
            ch.isEmpty() -> {
                cur = null; arch = null
                if (::player.isInitialized) player.playWhenReady = false
            }
            // тот же канал уже в эфире — просто обновляем строки списка
            quiet && playing != null && ch.any { it === playing } -> Unit
            // канал сохранился по ключу, но объект новый: переносим воспроизведение на него, не перезапуская поток
            quiet && playing != null -> {
                val same = ch.firstOrNull { it.okey == playing.okey }
                if (same != null) cur = same else if (started && first != null) playChan(first) else cur = first
            }
            started && first != null -> playChan(first)
            // приложение свёрнуто — не запускаем звук в фоне, onStart сам включит выбранный канал
            else -> { cur = first; arch = null }
        }
        renderChans()   // заодно обновляет заголовок: «Загрузка каналов…» → «Все каналы»
        renderGroupsCard()
        refreshRail()
        if (reopenSetup) { reopenSetup = false; openSetup() }
    }

    /** Возврат к уже загруженным данным после recreate() (смена темы): без запросов к серверу и без разбора программы. */
    private fun restoreSession() {
        epg = Session.epg
        plEpgUrl = Session.plEpgUrl
        epgStatus = Session.epgStatus
        applyChannels(Session.chans, "")
        if (epg.isEmpty()) {
            // программа к моменту смены темы ещё не успела загрузиться — берём её из кэша (быстро, без скачивания)
            epgStatus = L.t("загрузка…")
                    refreshEpgStat()
            val cs = chans; val g = loadGen.get(); val tz = tzMin(); val pe = plEpgUrl
            Thread { loadEpgNow(cs, pe, false, tz, g) }.start()
        }
    }

    /**
     * Загрузка каналов: сначала сразу показывается сохранённая копия плейлиста (а стекло каналов и программа
     * появляются мгновенно), затем в фоне список обновляется с сервера и, если он изменился, заменяется.
     * [force] — обновить программу передач принудительно; [announce] — показывать «Загрузка плейлиста…»
     * и итоговое сообщение (ручное обновление). При запуске и возврате в приложение всё тихо.
     */
    /** Принудительно обновить текущий плейлист(ы) по ссылке: старый список заменяется свежим с сервера. */
    private fun refreshCurrentPlaylist() {
        val pl = prefs.getString("pl", "") ?: ""
        val keys = (prefs.getString("selected_playlists", null) ?: pl)
            .split("\n").map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf(pl) }
        val hasUrl = keys.any { !it.startsWith("local") && (it.startsWith("http://", true) || it.startsWith("https://", true)) }
        if (!hasUrl) {
            toast(L.t("Текущий плейлист — локальный файл, обновление по ссылке недоступно"))
            return
        }
        loadAll(false, announce = true)
    }

    private fun loadAll(force: Boolean = false, announce: Boolean = true) {
        val gen = loadGen.incrementAndGet()   // результаты более ранних загрузок будут отброшены
        val pl = prefs.getString("pl", "") ?: ""
        val tz = tzMin()
        // программа остаётся на экране, пока грузится плейлист; сбрасываем её только при переходе на другой плейлист
        if (pl != Session.pl) { epg = emptyMap(); Session.epg = emptyMap(); epgStatus = L.t("загрузка…") }
        if (announce) toast(L.t("Загрузка плейлиста…"))
        val srcKeys = (prefs.getString("selected_playlists", null) ?: pl).split("\n").map { it.trim() }
            .filter { it.isNotEmpty() }.ifEmpty { listOf(pl) }
        val haveChannels = chans.isNotEmpty()   // список уже на экране — кэш не подставляем
        Thread {
            try {
                // 1. Копия плейлиста с прошлого раза: показываем сразу, не дожидаясь сети
                var cachedChannels: List<Channel> = emptyList()
                if (!force && !haveChannels) {
                    val cached = srcKeys.mapNotNull { k -> repo.loadCachedPlaylist(k)?.let { k to it } }
                    if (cached.isNotEmpty()) {
                        cachedChannels = cached.flatMap { (k, ld) ->
                            ld.list.ch.map { c -> c.apply { src = k; srcName = sourceName(k) } }
                        }.let { Iptv.assignKeys(it) }
                        val cachedMap = cached.associate { it.first to it.second.list.epgUrl }
                        savePlEpgMap(cachedMap)
                        val cachedEpgUrl = cachedMap.values.firstOrNull { it.isNotEmpty() } ?: ""
                        runOnUiThread {
                            if (gen != loadGen.get() || isFinishing || isDestroyed || chans.isNotEmpty()) return@runOnUiThread
                            applyChannels(cachedChannels, "", quiet = true)
                            Session.chans = chans; Session.groups = groups; Session.pl = pl; Session.plEpgUrl = cachedEpgUrl
                        }
                        // программа передач — из кэша, параллельно с загрузкой плейлиста
                        loadEpgNow(cachedChannels, cachedEpgUrl, false, tz, gen, silent = true)
                    }
                }

                // 2. Свежий плейлист с сервера (недоступный источник пропускаем, остальные показываем)
                val loaded = srcKeys.mapNotNull { k ->
                    try { k to repo.loadPlaylist(k) }
                    catch (e: Exception) { Log.w("Noxis", L.f("источник {0}: {1}", k, Iptv.safeMsg(e))); null }
                }
                if (loaded.isEmpty()) throw IOException(L.t("не удалось загрузить плейлисты"))
                val channels = loaded.flatMap { (k, ld) ->
                    ld.list.ch.map { c -> c.apply { src = k; srcName = sourceName(k) } }
                }.let { Iptv.assignKeys(it) }
                val loadedMap = loaded.associate { it.first to it.second.list.epgUrl }
                savePlEpgMap(loadedMap)
                val epgUrl = loadedMap.values.firstOrNull { it.isNotEmpty() } ?: ""
                val fromCache = loaded.any { it.second.fromCache }
                val failed = srcKeys.size - loaded.size
                if (gen != loadGen.get()) return@Thread
                // тот же список, что уже показан из кэша, — не перерисовываем его и не перезапускаем канал
                val same = cachedChannels.isNotEmpty() && cachedChannels.size == channels.size &&
                    cachedChannels.indices.all { cachedChannels[it].name == channels[it].name && cachedChannels[it].url == channels[it].url }
                if (same) {
                    plEpgUrl = epgUrl
                    loadEpgNow(channels, epgUrl, force, tz, gen, silent = !announce)
                    return@Thread
                }
                val msg = when {
                    !announce -> ""
                    fromCache -> L.f("Сервер недоступен — показан сохранённый список: {0}", channels.size)
                    else -> L.f("Каналов: {0}", channels.size)
                } + if (failed > 0) L.f(" · не загружено источников: {0}", failed) else ""
                runOnUiThread {
                    if (gen != loadGen.get() || isFinishing || isDestroyed) return@runOnUiThread
                    applyChannels(channels, msg, quiet = cachedChannels.isNotEmpty())
                    Session.chans = chans; Session.groups = groups; Session.pl = pl; Session.plEpgUrl = epgUrl
                }
                if (gen != loadGen.get()) return@Thread
                plEpgUrl = epgUrl
                loadEpgNow(channels, epgUrl, force, tz, gen)
            } catch (e: Exception) {
                runOnUiThread {
                    if (gen != loadGen.get() || isFinishing || isDestroyed || !isCurrent() || chans.isNotEmpty()) return@runOnUiThread
                    toast(L.t("Ошибка: ") + Iptv.safeMsg(e)); openSetup()
                }
            }
        }.start()
    }

    /**
     * Загрузка программы передач (вызывать из фонового потока): работу делает [Repository], здесь только показ результата.
     * [silent] — без уведомлений и без сообщений об ошибке, если программа уже есть на экране (автоматические обновления).
     */
    /**
     * Источники программы — у каждого плейлиста свой (см. [EpgPlan.resolve]):
     * встроенный url-tvg из плейлиста; если его нет — ручной адрес плейлиста или общий из настроек
     * (по умолчанию встроенный https://epgx.net/epg.xml.gz). Адрес соседнего плейлиста не подставляется.
     */
    private fun epgSources(chs: List<Channel>, plEpg: String): List<EpgSource> {
        if (chs.isEmpty()) return emptyList()
        val global = (prefs.getString("epg", "") ?: "").trim()
        val byKey = savedPlaylists().associateBy({ it.pl }, { it.epg.trim() })
        // Если карту ещё не успели прочитать после перезапуска — берём сохранённую из настроек
        val builtIn = plEpgBySrc.ifEmpty { readPlEpgMap() }
        val fallback = EpgPlan.general(global)
        val tzs = epgTzMap()
        return chs.groupBy { it.src }.mapNotNull { (key, list) ->
            val url = EpgPlan.resolve(builtIn[key], byKey[key], global)
            if (url.isEmpty()) null else EpgSource(url, list, tzs[url] ?: tzMin())
        }.ifEmpty { listOf(EpgSource(fallback, chs, tzs[fallback] ?: tzMin())) }
    }

    private fun loadEpgNow(chs: List<Channel>, plEpg: String, force: Boolean, tz: Int, gen: Int = loadGen.get(), silent: Boolean = !force, haveData: Boolean = false) {
        val profile = EpgProfile.current(prefs)
        repo.loadEpg(epgSources(chs, plEpg), force, tz, object : EpgListener {
            override fun onNoUrl() {
                runOnUiThread {
                    if (isFinishing || isDestroyed || !isCurrent()) return@runOnUiThread
                    epgStatus = L.t("адрес не указан")
                    if (!silent) toast(L.t("В плейлисте нет адреса программы передач (url-tvg) — его можно указать в настройках"))
                }
            }

            override fun onEpg(eids: List<String>, map: Map<String, List<Prog>>, matched: Int) {
                val total = map.values.sumOf { it.size }
                runOnUiThread {
                    if (gen != loadGen.get() || isFinishing || isDestroyed || !isCurrent()) return@runOnUiThread
                    epg = map
                    Session.epg = map
                    epgUpdatedAt = System.currentTimeMillis() / 1000
                    prefs.edit().putLong("epgtime", epgUpdatedAt).apply()
                    epgStatus = L.f("передач {0}, каналов с программой {1} из {2}", total, matched, chs.size)
                    if (!silent) toast(L.f("Программа: {0}", L.t(epgStatus)))
                    if (chPanel.visibility == View.VISIBLE && !moving) { val sp = chList.selectedItemPosition; renderChans(); chList.setSelection(sp.coerceAtLeast(0)) }
                    refreshEpgStat()
                    hud()
                }
            }

            override fun onError(e: Throwable) {
                runOnUiThread {
                    if (gen != loadGen.get() || isFinishing || isDestroyed || !isCurrent()) return@runOnUiThread
                    // тихое обновление не трогает уже показанную программу и ничего не сообщает
                    if (silent && epg.isNotEmpty()) return@runOnUiThread
                    epgStatus = L.t("ошибка: ") + Iptv.safeMsg(e) + (if (e.message?.contains("403") == true) L.t(" — сервер отклонил запрос; проверьте ссылку в браузере или задайте User-Agent в настройках") else "")
                    if (!silent) toast(L.f("Программа передач: {0}", L.t(epgStatus)))
                    refreshEpgStat()
                }
            }
        }, haveData, profile)
    }

    /* ---------- напоминания о передачах ---------- */
    private var reminders: List<Reminders.Item> = emptyList()
    private val remQueue = java.util.ArrayDeque<Reminders.Item>()
    private var remDialogShowing = false
    private val remTick: Runnable = object : Runnable {
        override fun run() { checkReminders(); ui.postDelayed(this, 10_000L) }
    }

    /** Сохраняет напоминания сразу: при обновлении приложения процесс может быть убит до асинхронной записи. */
    private fun saveReminders() {
        prefs.edit().putString("rem", Reminders.encode(reminders)).commit()
    }

    /**
     * Проверяет напоминания: просроченные тихо удаляет, наступившие ставит в очередь на показ.
     * Вызывается при старте и раз в 10 секунд, пока приложение на экране.
     */
    private fun checkReminders() {
        val t = now()
        val alive = Reminders.alive(reminders, t)
        if (alive.size != reminders.size) { reminders = alive; saveReminders() }
        for (r in Reminders.due(reminders, t)) {
            if (remQueue.none { it.okey == r.okey && it.s == r.s }) remQueue.addLast(r)
        }
        showNextReminder()
    }

    private var remCountdown: Runnable? = null

    private fun cancelRemCountdown() {
        remCountdown?.let { ui.removeCallbacks(it) }
        remCountdown = null
    }

    /** Переключает на канал, о котором напомнили: закрывает панели и сетку, включает эфир. */
    private fun switchByReminder(ch: Channel, r: Reminders.Item) {
        closeEpgAll()
        closePanels()
        if (ch !== cur) { setZap(); playChan(ch) }
        toast("⏰ " + L.f("Переключаю на канал: {0}", ch.name))
    }

    /**
     * Показывает ближайшее напоминание с обратным отсчётом 10 секунд.
     * Если не нажать «Отмена» — приложение само переключается на канал.
     * Следующие напоминания — после закрытия текущего окна.
     */
    private fun showNextReminder() {
        if (remDialogShowing || remQueue.isEmpty()) return
        // Экран закрыт/пересоздан: .show() даст BadTokenException, а напоминание уже исчезло бы из настроек.
        if (isFinishing || isDestroyed) return
        val r = remQueue.removeFirst()
        if (r.e <= now()) { ui.post { showNextReminder() }; return }
        // Напоминание показываем один раз: из настроек убираем.
        reminders = Reminders.remove(reminders, r.okey, r.s)
        saveReminders()
        val ch = chans.firstOrNull { it.okey == r.okey }
        if (ch != null && r.auto) {
            // Автопереключение: без окна и без обратного отсчёта — сразу на передачу в эфире.
            switchByReminder(ch, r)
            ui.post { showNextReminder() }
            return
        }
        remDialogShowing = true
        val name = ch?.name ?: r.name
        val msg = L.f("Сейчас начинается: {0}", r.title) + "\n" +
            hm(r.s) + "–" + hm(r.e) + (if (name.isNotEmpty()) "\n" + name else "")
        var left = 10
        val b = android.app.AlertDialog.Builder(this, R.style.GlassDialog)
            .setTitle("⏰ " + L.t("Напоминание"))
            .setMessage(msg + "\n\n" + L.f("Переключение через {0} с…", left))
        if (ch != null) b.setPositiveButton(L.t("Переключить сейчас")) { _, _ ->
            cancelRemCountdown(); switchByReminder(ch, r)
        }
        b.setNegativeButton(L.t("Отмена"), null)
        val d = b.create()
        d.setOnDismissListener {
            cancelRemCountdown()
            remDialogShowing = false
            ui.post { showNextReminder() }
        }
        // Обратный отсчёт обновляет текст окна; по окончании переключаем канал.
        val tick = object : Runnable {
            override fun run() {
                if (!d.isShowing) return
                left--
                if (left <= 0) {
                    cancelRemCountdown()
                    if (ch != null) switchByReminder(ch, r)
                    d.dismiss()
                    return
                }
                (d.findViewById(android.R.id.message) as? android.widget.TextView)?.text =
                    msg + "\n\n" + L.f("Переключение через {0} с…", left)
                ui.postDelayed(this, 1000L)
            }
        }
        remCountdown = tick
        if (isFinishing || isDestroyed) {
            // Вернуть напоминание, чтобы оно не потерялось.
            reminders = Reminders.toggle(reminders, Reminders.Item(r.okey, r.s, r.e, r.name, r.title, r.auto))
            saveReminders()
            remQueue.addFirst(r)
            cancelRemCountdown()
            remDialogShowing = false
            return
        }
        ui.postDelayed(tick, 1000L)
        d.show()
    }

    /** Установлено ли напоминание на передачу [p] канала [c]. */
    private fun hasReminder(c: Channel, p: Prog): Boolean =
        Reminders.contains(reminders, c.okey, p.s)

    /** Установленное напоминание на передачу [p] канала [c], если есть. */
    private fun reminderItem(c: Channel, p: Prog): Reminders.Item? =
        reminders.firstOrNull { it.okey == c.okey && it.s == p.s }

    /** Ставит напоминание на будущую передачу. [auto] — переключиться сразу, без окна напоминания. */
    private fun toggleReminder(c: Channel, p: Prog, auto: Boolean = false): Boolean {
        if (p.s <= now()) return false
        if (hasReminder(c, p)) removeReminder(c, p)
        val item = Reminders.Item(c.okey, p.s, p.e, c.name, p.title, auto)
        reminders = Reminders.toggle(reminders, item)
        saveReminders()
        toast(if (auto) L.f("Автопереключение установлено: {0}", p.title)
              else L.f("Напоминание установлено: {0}", p.title))
        return true
    }

    /** Снимает напоминание с передачи [p] канала [c]. */
    private fun removeReminder(c: Channel, p: Prog) {
        reminders = Reminders.remove(reminders, c.okey, p.s)
        saveReminders()
        toast(L.f("Напоминание снято: {0}", p.title))
    }

    /* ---------- тихое автообновление программы ---------- */
    private val epgBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    private val epgTick: Runnable = object : Runnable {
        override fun run() { refreshEpgQuietly(); ui.postDelayed(this, EpgProfile.current(prefs).checkMs) }
    }

    /** Если файл программы устарел — скачивает и разбирает его в фоне; пользователь ничего не замечает. Если свежий — ничего не делает. */
    private fun refreshEpgQuietly() {
        val cs = chans
        if (cs.isEmpty() || !epgBusy.compareAndSet(false, true)) return
        val g = loadGen.get(); val tz = tzMin(); val pe = plEpgUrl; val have = epg.isNotEmpty()
        Thread {
            try { loadEpgNow(cs, pe, false, tz, g, silent = true, haveData = have) } finally { epgBusy.set(false) }
        }.start()
    }

    /** Обновление телепрограммы по нажатию значка EPG в инфобаре (в фоне, с сообщением о результате). */
    private fun refreshEpgNow() {
        if (epgBusy.get()) { toast(L.t("Программа уже обновляется")); return }
        val cs = chans
        if (cs.isEmpty()) { toast(L.t("Нет каналов — нечего обновлять")); return }
        epgStatus = L.t("загрузка…")
        epgBusy.set(true)
        val g = loadGen.incrementAndGet(); val tz = tzMin(); val pe = plEpgUrl
        Thread {
            try { loadEpgNow(cs, pe, true, tz, g, silent = false) } finally { epgBusy.set(false) }
        }.start()
    }

    /* ---------- пульт ---------- */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val k = e.keyCode
        // собственное окно источников: «Назад» закрывает его; ↑/↓ двигаем фокус сами по пунктам окна —
        // обычный поиск фокуса находит кнопки меню, оставшиеся под окном, и выделение «уходит» из окна
        if (appDlg != null) {
            when (k) {
                KeyEvent.KEYCODE_BACK -> {
                    if (e.action == KeyEvent.ACTION_UP) {
                        if (urlsDialogHideKeyboard?.invoke() == true) {
                            // клавиатура убрана, окно остаётся открытым
                        } else if (urlsDialogAsk?.invoke() == true && urlsDialogCancelAsk?.invoke() == true) {
                            // вопрос о несохранённых ссылках убран, окно остаётся открытым
                        } else closeAppDlg()
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (urlsDialogNav?.invoke(k, e) == true) return true
                    if (k != KeyEvent.KEYCODE_DPAD_UP && k != KeyEvent.KEYCODE_DPAD_DOWN) return super.dispatchKeyEvent(e)
                    if (e.action == KeyEvent.ACTION_DOWN && appDlgItems.isNotEmpty()) {
                        var i = appDlgItems.indexOfFirst { it.hasFocus() }
                        if (i < 0) i = appDlgItems.indexOfFirst { it === window.currentFocus }
                        val cur = if (i < 0) (if (k == KeyEvent.KEYCODE_DPAD_DOWN) -1 else appDlgItems.size) else i
                        val n = if (k == KeyEvent.KEYCODE_DPAD_DOWN) (cur + 1).coerceAtMost(appDlgItems.size - 1)
                        else (cur - 1).coerceAtLeast(0)
                        appDlgItems.getOrNull(n)?.takeIf { it.isShown }?.requestFocus()
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    // фокус оказался вне окна — OK сначала вернёт его в окно, а не нажмёт кнопку под окном
                    if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0 && appDlgItems.none { it.hasFocus() }) {
                        appDlgItems.firstOrNull { it.isShown }?.requestFocus()
                        return true
                    }
                    return super.dispatchKeyEvent(e)
                }
                else -> return super.dispatchKeyEvent(e)
            }
        }
        if (epgAllOpen) {
            when (k) {
                KeyEvent.KEYCODE_BACK -> { if (e.action == KeyEvent.ACTION_UP) closeEpgAll(); return true }
                KeyEvent.KEYCODE_DPAD_UP -> { if (e.action == KeyEvent.ACTION_DOWN) moveEpgAll(0, -1); return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { if (e.action == KeyEvent.ACTION_DOWN) moveEpgAll(0, 1); return true }
                KeyEvent.KEYCODE_PAGE_UP -> { if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) epgAll?.scrollDesc(-1); return true }
                KeyEvent.KEYCODE_PAGE_DOWN -> { if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) epgAll?.scrollDesc(1); return true }
                KeyEvent.KEYCODE_DPAD_LEFT -> { if (e.action == KeyEvent.ACTION_DOWN) moveEpgAllHeld(-1, e.repeatCount); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { if (e.action == KeyEvent.ACTION_DOWN) moveEpgAllHeld(1, e.repeatCount); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    // На отпускании: архив/диалог не перехватятся «хвостом» нажатия
                    // (иначе короткое OK в архиве сразу ставило бы его на паузу).
                    if (e.action == KeyEvent.ACTION_UP) epgAllMenu()
                    return true
                }
            }
            return true
        }
        if (panelOpen()) {
            // телепрограмма рядом со списком каналов: «←» из списка передач или «Назад» возвращает к выбору канала
            if (arPanel.visibility == View.VISIBLE && chPanel.visibility == View.VISIBLE &&
                (k == KeyEvent.KEYCODE_BACK || (k == KeyEvent.KEYCODE_DPAD_LEFT && progList.hasFocus()))) {
                // BACK обрабатываем только на отпускание (иначе ACTION_UP после скрытия панели закрыл бы и список каналов), ← — на нажатие
                val fire = if (k == KeyEvent.KEYCODE_BACK) e.action == KeyEvent.ACTION_UP
                else e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0
                if (fire) {
                    arPanel.visibility = View.GONE
                    selectCurInChans()
                    chList.requestFocus()
                }
                return true
            }
            if (moving) {
                if (chPanel.visibility != View.VISIBLE) moving = false
                else {
                    when (k) {
                        KeyEvent.KEYCODE_DPAD_UP -> { if (e.action == KeyEvent.ACTION_DOWN) moveBy(-1); return true }
                        KeyEvent.KEYCODE_DPAD_DOWN -> { if (e.action == KeyEvent.ACTION_DOWN) moveBy(1); return true }
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BACK,
                        KeyEvent.KEYCODE_PROG_GREEN, KeyEvent.KEYCODE_POUND -> { if (e.action == KeyEvent.ACTION_UP) stopMove(); return true }
                        else -> return true
                    }
                }
            }
            // режим поиска: «Назад» закрывает его, ↓/OK из поля — к результатам, ↑ с первого канала — обратно в поле
            if (findActive) {
                if (k == KeyEvent.KEYCODE_BACK) {
                    if (e.action == KeyEvent.ACTION_UP) closeFind()
                    return true
                }
                if (etFind.hasFocus()) {
                    when (k) {
                        KeyEvent.KEYCODE_DPAD_UP -> return true
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (e.action == KeyEvent.ACTION_DOWN && shown.isNotEmpty()) { hideKeyboard(); chList.requestFocus() }
                            return true
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            if (e.action == KeyEvent.ACTION_DOWN) { hideKeyboard(); if (shown.isNotEmpty()) chList.requestFocus() }
                            return true
                        }
                    }
                }
            }
            // ↑ на первом канале: не уводим фокус на левую полосу (настройки) — ничего не делаем
            if (chList.hasFocus() && k == KeyEvent.KEYCODE_DPAD_UP && chList.selectedItemPosition <= 0) {
                if (findActive) etFind.requestFocus()
                else if (zapWrap() && e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0 && shown.isNotEmpty()) {
                    chList.setSelection(shown.lastIndex)
                }
                return true
            }
            // ↓ на последнем канале списка: замыкаем на первый
            if (chList.hasFocus() && k == KeyEvent.KEYCODE_DPAD_DOWN && shown.isNotEmpty() && chList.selectedItemPosition >= shown.lastIndex) {
                if (zapWrap() && e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
                    chList.setSelection(0)
                }
                return true
            }
            if (k == KeyEvent.KEYCODE_BACK) {
                if (setup.visibility == View.VISIBLE && chans.isEmpty()) return super.dispatchKeyEvent(e)
                if (e.action == KeyEvent.ACTION_UP) {
                    when {
                        setup.visibility == View.VISIBLE -> closeSetup()
                        // первый «Назад» сворачивает список групп, второй закрывает панель
                        chPanel.visibility == View.VISIBLE && groupsOpen -> { setGroupsOpen(false); selectCurInChans(); chList.requestFocus() }
                        else -> closePanels()
                    }
                }
                return true
            }
            if (k == KeyEvent.KEYCODE_SEARCH) {
                if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) openSearch()
                return true
            }
            // запасные клавиши избранного в списке каналов: Меню, «*», жёлтая
            if (chPanel.visibility == View.VISIBLE && chList.hasFocus() &&
                (k == KeyEvent.KEYCODE_MENU || k == KeyEvent.KEYCODE_STAR || k == KeyEvent.KEYCODE_PROG_YELLOW)) {
                if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) favAt(chList.selectedItemPosition)
                return true
            }
            // → на выбранном канале в списке — телепрограмма и архив этого канала
            if (chPanel.visibility == View.VISIBLE && chList.hasFocus() && k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) shown.getOrNull(chList.selectedItemPosition)?.let { openArch(it, true) }
                return true
            }
            if (chPanel.visibility == View.VISIBLE && chList.hasFocus() && (k == KeyEvent.KEYCODE_PROG_GREEN || k == KeyEvent.KEYCODE_POUND)) {
                if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) startMove()
                return true
            }
            // Настройки: если открыта экранная клавиатура, ↑/↓ сначала прячут её и
            // двигают фокус по полям — иначе клавиатура съедает стрелки и поле «проскакивает».
            if (setup.visibility == View.VISIBLE && e.action == KeyEvent.ACTION_DOWN &&
                (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN)) {
                val f = currentFocus
                if (f is EditText) {
                    hideKeyboardFor(f)
                    val dir = if (k == KeyEvent.KEYCODE_DPAD_UP) View.FOCUS_UP else View.FOCUS_DOWN
                    f.focusSearch(dir)?.requestFocus()
                    return true
                }
            }
            return super.dispatchKeyEvent(e)
        }
        // цифры: набор номера канала (номер = позиция в списке всех нескрытых каналов, виден в плашке канала)
        val dg = when (k) {
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> k - KeyEvent.KEYCODE_0
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> k - KeyEvent.KEYCODE_NUMPAD_0
            else -> -1
        }
        if (dg >= 0) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) typeDigit(dg)
            return true
        }
        // OSD (инфобар): по умолчанию фокус на полосе воспроизведения.
        // На полосе: ◄/► — перемотка (короткое нажатие — шаг, удержание — с ускорением),
        // долгое OK — фокус на кнопки ⓘ Описание → ♫ → EPG, короткое OK — пауза только в архиве.
        val hudActive = ::hudBox.isInitialized && hudBox.visibility == View.VISIBLE && !osdBig && !panelOpen() && appDlg == null
        val osdOk = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER
        // Фокус на кнопках инфобара: ◄/► водят по цепочке, OK нажимает, ↓ или «Назад» возвращают на полосу.
        if (hudActive && hudBadgeFocused()) {
            when (k) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
                        when {
                            badgeEpg.hasFocus() -> focusHudAudio()
                            btHudAudio.hasFocus() -> focusHudDesc()
                        }
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
                        when {
                            btHudDesc.hasFocus() -> focusHudAudio()
                            btHudAudio.hasFocus() -> focusHudEpg()
                        }
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) backToHudBar()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
                        keepHudAlive()
                        (currentFocus as? android.widget.TextView)?.performClick()
                    }
                    return true
                }
                KeyEvent.KEYCODE_BACK -> {
                    if (e.action == KeyEvent.ACTION_UP) backToHudBar()
                    return true
                }
            }
        }
        // Фокус на полосе (или OSD виден, а полосы нет — нет программы передач): перемотка и долгое OK.
        if (hudActive && ::hudBar.isInitialized && !hudBadgeFocused()) {
            when {
                // В прямом эфире: короткое ← открывает список каналов, долгое ← (и 5 с после него)
                // мотает архив текущей передачи. В архиве ←/→ оставляем как есть.
                k == KeyEvent.KEYCODE_DPAD_LEFT && arch == null && (e.repeatCount == 0 || osdLeftDown) -> {
                    if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0 && !osdLeftDown) {
                        ui.removeCallbacks(osdLeftHold)
                        osdLeftDown = true; osdLeftLongFired = false
                        keepHudAlive()
                        ui.postDelayed(osdLeftHold, 500)
                        // повторы до 0,5 с игнорируем: ждём, пока станет ясно — короткое или долгое нажатие
                    } else if (e.action == KeyEvent.ACTION_UP) {
                        ui.removeCallbacks(osdLeftHold)
                        val wasDown = osdLeftDown; val long = osdLeftLongFired
                        osdLeftDown = false; osdLeftLongFired = false
                        // если архива нет при долгом нажатии — wasDown уже сброшен в osdLeftHold, ничего не делаем
                        if (wasDown && !long) {
                            if (android.os.SystemClock.uptimeMillis() < osdRewindUntil && rewindProg()) {
                                // после долгого ← короткие ← продолжают мотать архив назад
                                keepHudAlive()
                                ui.removeCallbacks(resetOsdRewind)
                                ui.postDelayed(resetOsdRewind, 5000L)
                            } else {
                                ui.removeCallbacks(resetOsdRewind); osdRewindUntil = 0L
                                openChans()
                            }
                        }
                    }
                    return true
                }
                k == KeyEvent.KEYCODE_DPAD_LEFT && arch != null && osdLeftLongFired && e.repeatCount > 0 -> {
                    // удержание ← после долгого нажатия в OSD: продолжаем мотать архив с ускорением
                    if (e.action == KeyEvent.ACTION_DOWN) {
                        val t = android.os.SystemClock.uptimeMillis()
                        if (t - lastOsdSeekAt >= 250) {
                            lastOsdSeekAt = t
                            val hold = e.eventTime - e.downTime
                            val sec = when {
                                hold < 1500 -> 30L
                                hold < 3500 -> 60L
                                else -> 120L
                            }
                            seekArch(-sec * 1000L)
                            keepHudAlive()
                        }
                    } else if (e.action == KeyEvent.ACTION_UP) osdLeftLongFired = false
                    return true
                }
                k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (e.action == KeyEvent.ACTION_DOWN) osdSeek(if (k == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1, e)
                    return true
                }
                osdOk -> {
                    if (e.action == KeyEvent.ACTION_DOWN) {
                        if (e.repeatCount == 0 && !osdOkDown) {
                            osdOkDown = true; osdOkLongFired = false
                            keepHudAlive()
                            ui.removeCallbacks(osdOkHold)
                            ui.postDelayed(osdOkHold, 500)
                        }
                    } else if (e.action == KeyEvent.ACTION_UP) {
                        ui.removeCallbacks(osdOkHold)
                        val wasDown = osdOkDown; val long = osdOkLongFired
                        osdOkDown = false; osdOkLongFired = false
                        // короткое OK на полосе: в архиве — пауза/продолжить, в эфире — ничего
                        if (wasDown && !long && arch != null) {
                            player.playWhenReady = !player.playWhenReady
                            showSeek()
                        }
                    }
                    return true
                }
                k == KeyEvent.KEYCODE_BACK -> {
                    if (e.action == KeyEvent.ACTION_UP) {
                        ui.removeCallbacks(hideHud)
                        hideHud.run()
                    }
                    return true
                }
            }
        }
        // открыта панель описания: ◄ ► листают архив, ▲▼ прокручивают описание, OK включает передачу, «Назад» закрывает
        if (osdBig) {
            val down = e.action == KeyEvent.ACTION_DOWN
            val okKey = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER
            when {
                k == KeyEvent.KEYCODE_BACK -> { if (e.action == KeyEvent.ACTION_UP) collapseOsd(); return true }
                okKey -> {
                    if (down) {
                        if (e.repeatCount == 0) okOsd()
                    }
                    return true
                }
                k == KeyEvent.KEYCODE_DPAD_LEFT -> { if (down && e.repeatCount == 0) stepOsdArchive(-1); return true }
                k == KeyEvent.KEYCODE_DPAD_RIGHT -> { if (down && e.repeatCount == 0) stepOsdArchive(1); return true }
                k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_PAGE_UP -> { if (down) scrollOsdDesc(-1); return true }
                k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_PAGE_DOWN -> { if (down) scrollOsdDesc(1); return true }
            }
            // остальные кнопки (Info, Меню, цифры…) работают как обычно; hud() при этом закроет панель
        }
        val live = setOf(
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN
        ) + KeyMap.buttons.map { it.code }   // переназначаемые кнопки (раздел настроек «Кнопки пульта»)
        // «Назад» в прямом эфире — подтверждение выхода
        if (k == KeyEvent.KEYCODE_BACK && arch == null) {
            if (e.action == KeyEvent.ACTION_UP) confirmExit()
            return true
        }
        // «Назад» во время архива — возврат в прямой эфир
        val live0 = cur
        if (k == KeyEvent.KEYCODE_BACK && arch != null && live0 != null) {
            if (e.action == KeyEvent.ACTION_UP) { playChan(live0); toast(L.t("Прямой эфир")) }
            return true
        }
        if (k !in live) return super.dispatchKeyEvent(e)
        // Долгое нажатие (OK, ↑, ↓, →, ←): если на кнопку назначено долгое действие, короткое выполняется при отпускании,
        // долгое — после ≈0,5 с удержания. Без назначенного долгого действия кнопка работает сразу, как раньше.
        val nk = KeyMap.normLong(k)
        if (longKey == nk && e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) longKey = 0   // потеряли отпускание — начинаем заново
        if (longKey == nk) {
            if (e.action == KeyEvent.ACTION_UP) {
                val st = longState
                longKey = 0; longState = 0
                if (st != 1) onLiveKey(k)
                return true
            }
            if (longState == 0 && e.eventTime - e.downTime >= 500) {
                longState = if (runLongAction(longAct)) 1 else 2
                return true
            }
            if (longState == 1) holdSeek(e, k)
            return true
        }
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
            val la = if (KeyMap.findLong(k) != null) longAction(k) else KeyAction.NONE
            // в архиве ←/→ — перемотка с удержанием, долгое нажатие им не нужно
            val seekHold = arch != null && (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) &&
                keyAction(k).let { it == KeyAction.ARCH_BACK || it == KeyAction.ARCH_FWD }
            if (la != KeyAction.NONE && !seekHold && numBuf.isEmpty()) {
                longKey = nk; longState = 0; longAct = la
                return true
            }
            onLiveKey(k)
        } else if (e.action == KeyEvent.ACTION_DOWN) holdSeek(e, k)
        return true
    }

    /** Долгое действие. false — выполнить нечего (например, нет программы для перемотки): тогда при отпускании сработает короткое. */
    private fun runLongAction(a: KeyAction): Boolean {
        if (a == KeyAction.REWIND) return rewindProg()
        runKeyAction(a)
        return true
    }

    /** Удержание ←/→ в архиве: непрерывная перемотка с ускорением (шаг растёт, пока кнопка зажата). */
    private fun holdSeek(e: KeyEvent, k: Int) {
        if (arch == null) return
        if (k != KeyEvent.KEYCODE_DPAD_LEFT && k != KeyEvent.KEYCODE_DPAD_RIGHT) return
        val dir = when {
            longAct == KeyAction.REWIND && longKey == KeyMap.normLong(k) -> -1
            keyAction(k) == KeyAction.ARCH_BACK -> -1
            keyAction(k) == KeyAction.ARCH_FWD -> 1
            else -> return
        }
        val t = android.os.SystemClock.uptimeMillis()
        if (t - lastHoldSeek < 250) return
        lastHoldSeek = t
        val hold = e.eventTime - e.downTime
        val step = when { hold < 1500 -> 30000L; hold < 3500 -> 60000L; else -> 120000L }
        seekArch(dir * step)
    }

    private var exitDlg: android.app.AlertDialog? = null
    private var lastStepAt = 0L

    private fun confirmExit() {
        if (exitDlg?.isShowing == true) return
        exitDlg = android.app.AlertDialog.Builder(this, R.style.GlassDialog)
            .setTitle(L.t("Выйти из программы?"))
            .setPositiveButton(L.t("Да")) { _, _ -> finish() }
            .setNegativeButton(L.t("Нет"), null)
            .create().also {
                it.show()
                it.getButton(android.app.AlertDialog.BUTTON_NEGATIVE)?.requestFocus()   // по умолчанию — «Нет»
            }
    }

    private fun onLiveKey(k: Int) {
        // переназначаемые кнопки: действие берётся из настроек (по умолчанию — прежнее поведение)
        if (KeyMap.find(k) != null) { runKeyAction(keyAction(k)); return }
        when (k) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> when {
                numBuf.isNotEmpty() -> commitNum()
                arch != null -> { player.playWhenReady = !player.playWhenReady; showSeek() }
                okInfo() && !osdVisible() -> showOsd()   // первое OK — инфобар канала (или перемотка в архиве)
                else -> openChans()
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (arch != null) seekArch(-30000) else openArch()
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (arch != null) seekArch(30000) else openArch()
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_PAGE_UP -> step(-1)
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> step(1)
        }
    }

    /* ---------- жизненный цикл ---------- */
    @Suppress("DEPRECATION")
    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        if (has) {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }
    override fun onStop() {
        super.onStop()
        started = false
        saveArcPos()
        // Удаляем ВСЕ отложенные задачи: Runnable'ы ссылаются на Activity, а между onStop и
        // onDestroy она может долго висеть в памяти (утечка). Список задач, которые должны
        // продолжиться (эпг, напоминания, синхронизация, повтор потока), onStart/onResume
        // перепланируют заново. Исключение — ввод кода привязки: пользователь уходит в браузер
        // вводить код, поэтому его опрос должен продолжиться и после сворачивания приложения.
        ui.removeCallbacksAndMessages(null)
        if (codePollCode.get() != null) ui.postDelayed(codeTick, 0)
        player.playWhenReady = false
    }
    override fun onStart() {
        super.onStart()
        started = true
        // вернулись в приложение (или запустили его): через пару секунд проверяем, не устарела ли программа, и дальше — раз в 30 минут
        ui.removeCallbacks(epgTick); ui.postDelayed(epgTick, 3000)
        // напоминания проверяем чаще: в момент начала передачи и на возврате в приложение
        ui.removeCallbacks(remTick); ui.postDelayed(remTick, 2500)
        pingInstallStats()
        val c = cur
        if (c != null) {
            if (arch == null) startUrl(c.url) else player.playWhenReady = true
        }
    }
    override fun onDestroy() {
        if (currentActivity?.get() === this) currentActivity = null
        super.onDestroy()
        ui.removeCallbacksAndMessages(null)  // Очистить ВСЕ callbacks Handler'а для предотвращения утечек
        glassPlate?.dispose(); glassPlate = null
        Iptv.onUa = null
        if (::player.isInitialized) {
            if (::playbackListener.isInitialized) player.removeListener(playbackListener)
            if (::tracksListener.isInitialized) player.removeListener(tracksListener)
            player.release()
        }
    }

}

/** Обёртка HTTP-источника: сообщает исходный адрес запроса и конечный адрес после редиректов. */
private class RedirectTrackingDataSource(
    private val up: DataSource,
    private val onResolved: (String, String?) -> Unit
) : DataSource {
    override fun addTransferListener(transferListener: TransferListener) = up.addTransferListener(transferListener)
    override fun open(dataSpec: DataSpec): Long {
        val len = up.open(dataSpec)
        val req = dataSpec.uri.toString()
        val fin = up.uri?.toString()
        if (fin != null && fin != req) onResolved(req, fin)
        return len
    }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = up.read(buffer, offset, length)
    override fun getUri(): Uri? = up.uri
    override fun getResponseHeaders(): Map<String, List<String>> = up.responseHeaders
    override fun close() = up.close()
}
