package app.iptv.tv

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

/**
 * Экран «мультивью»: 2 окна (слева/справа) или 4 окна (2×2) с разными каналами.
 * Картинка идёт во всех окнах, звук — только в активном.
 */
@UnstableApi
class MultiViewActivity : Activity() {
    private data class Slot(
        val box: FrameLayout,
        val view: PlayerView,
        val player: ExoPlayer,
        val label: TextView,
        var channel: String?,
        var url: String?
    )

    private val all = ArrayList<String>()
    private val urls = HashMap<String, String>()
    private val slots = ArrayList<Slot>()
    private var count = 2
    private var active = 0
    private var grid: LinearLayout? = null

    private fun restore() {
        val a = intent.getStringArrayListExtra(EXTRA_CHANNELS).orEmpty()
        val u = intent.getStringArrayListExtra(EXTRA_URLS).orEmpty()
        all.clear(); all.addAll(a.take(MultiViewLogic.MAX_CHANNELS))
        urls.clear()
        for (i in all.indices) if (i < u.size) urls[all[i]] = u[i]
        count = intent.getIntExtra(EXTRA_COUNT, 2).coerceIn(2, 4)
        active = intent.getIntExtra(EXTRA_ACTIVE, 0).coerceIn(0, count - 1)
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (!isTaskRoot()) {
            startActivity(Intent(this, MultiViewActivity::class.java)
                .putExtras(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            finish(); return
        }
        Theme.use(getSharedPreferences("cfg", MODE_PRIVATE).getString("theme", "teal"))
        L.en = L.resolveEn(
            getSharedPreferences("cfg", MODE_PRIVATE).getString("lang", "auto"),
            resources.configuration.locales.get(0)?.language
        )
        restore()
        if (b != null) {
            count = b.getInt("count", count)
            active = b.getInt("active", active)
        }
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        setContentView(root)
        grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(grid, FrameLayout.LayoutParams(-1, -1))
        buildSlots()
        applyCount()
    }

    private fun buildSlots() {
        grid?.removeAllViews()
        slots.forEach { it.player.release() }
        slots.clear()
        for (i in 0 until 4) {
            val view = PlayerView(this).apply {
                useController = false
                isFocusable = false
                setBackgroundColor(Color.BLACK)
            }
            val label = TextView(this).apply {
                textSize = 15f
                setTextColor(Color.WHITE)
                setBackgroundColor(0xAA000000.toInt())
                setPadding(10, 6, 10, 6)
            }
            val box = FrameLayout(this).apply {
                setBackgroundColor(Color.BLACK)
                addView(view, FrameLayout.LayoutParams(-1, -1))
                addView(label, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
            }
            val http = DefaultHttpDataSource.Factory()
                .setUserAgent(Iptv.customUa.ifEmpty { Iptv.goodUa ?: Iptv.DEFAULT_UA })
                .setConnectTimeoutMs(15000).setReadTimeoutMs(20000)
            val player = ExoPlayer.Builder(this)
                .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, http)))
                .build()
            view.player = player
            player.addListener(object : Player.Listener {
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    label.text = L.t("Нет сигнала — OK повторить")
                }
            })
            slots.add(Slot(box, view, player, label, null, null))
        }
    }

    private fun applyCount() {
        val g = grid ?: return
        g.removeAllViews()
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; weightSum = 2f }
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; weightSum = 2f }
        for (i in 0 until 4) {
            slots[i].box.visibility = if (i < count) View.VISIBLE else View.GONE
            if (i < 2) row1.addView(slots[i].box, LinearLayout.LayoutParams(0, -1, 1f))
            else row2.addView(slots[i].box, LinearLayout.LayoutParams(0, -1, 1f))
        }
        g.addView(row1, LinearLayout.LayoutParams(-1, 0, 1f))
        if (count == 4) g.addView(row2, LinearLayout.LayoutParams(-1, 0, 1f))
        // Скрытые окна не должны держать поток.
        for (i in count until 4) slots[i].player.stop()
        playAll()
        highlight()
    }

    private fun playAll() {
        val windows = slots.take(count).map { it.channel }
        val filled = MultiViewLogic.fillWindows(windows, count, all)
        for (i in 0 until count) {
            val s = slots[i]
            val name = filled[i]
            if (name != null && name != s.channel) {
                s.channel = name
                s.url = urls[name]
                s.label.text = name
                s.url?.let { u ->
                    s.player.setMediaItem(MediaItem.fromUri(u))
                    s.player.prepare()
                    s.player.playWhenReady = true
                } ?: run { s.label.text = L.t("Нет сигнала"); s.player.stop() }
            }
        }
        applyVolumes()
    }

    private fun applyVolumes() {
        val v = MultiViewLogic.volumes(active, count)
        for (i in 0 until count) slots[i].player.volume = v[i]
    }

    private fun highlight() {
        for (i in 0 until count) {
            val c = if (i == active) Theme.accent else Color.DKGRAY
            slots[i].box.foreground = android.graphics.drawable.ColorDrawable(0x00000000)
            slots[i].label.setBackgroundColor(c)
        }
    }

    private fun move(key: Int) {
        val n = MultiViewLogic.neighbour(active, key, count) ?: return
        active = n
        applyVolumes()
        highlight()
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) {
            when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    move(e.keyCode); return true
                }
                KeyEvent.KEYCODE_MENU -> {
                    count = if (count == 2) 4 else 2
                    if (active >= count) active = count - 1
                    applyCount(); return true
                }
                KeyEvent.KEYCODE_BACK -> { finish(); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    val i = active
                    val s = slots[i]
                    if (s.label.text.toString().contains(L.t("Нет сигнала"))) {
                        s.url?.let { u ->
                            s.player.setMediaItem(MediaItem.fromUri(u)); s.player.prepare(); s.player.playWhenReady = true
                            s.label.text = s.channel.orEmpty()
                        }
                    }
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onSaveInstanceState(b: Bundle) {
        super.onSaveInstanceState(b)
        b.putInt("count", count); b.putInt("active", active)
    }

    override fun onDestroy() {
        slots.forEach { it.player.release() }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_CHANNELS = "mv_channels"
        const val EXTRA_URLS = "mv_urls"
        const val EXTRA_COUNT = "mv_count"
        const val EXTRA_ACTIVE = "mv_active"
    }
}
