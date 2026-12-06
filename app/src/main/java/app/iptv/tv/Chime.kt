package app.iptv.tv

import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack

/**
 * Короткий «дзинь» для подтверждения действий (например, установки напоминания).
 * Звук синтезируется на месте — без файлов и зависимостей: два обертона с быстрым затуханием.
 */
object Chime {
    @Volatile private var last = 0L

    fun play() {
        val t = System.currentTimeMillis()
        if (t - last < 250) return          // защита от двойного запуска
        last = t
        Thread {
            try { tone() } catch (_: Exception) { }
        }.apply { isDaemon = true }.start()
    }

    private fun tone() {
        val rate = 44100
        val n = (rate * 0.42).toInt()
        val buf = ShortArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / rate
            val attack = (t / 0.004).coerceAtMost(1.0)   // 4 мс — без щелчка в начале
            val env = attack * Math.exp(-t * 10.0)       // быстрое затухание
            val s = 0.62 * Math.sin(2 * Math.PI * 1568 * t) +
                    0.30 * Math.sin(2 * Math.PI * 2093 * t) +
                    0.12 * Math.sin(2 * Math.PI * 3136 * t)
            buf[i] = (s * env * Short.MAX_VALUE * 0.55).toInt().toShort()
        }
        val tr = AudioTrack(
            AudioManager.STREAM_MUSIC, rate, AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT, n * 2, AudioTrack.MODE_STATIC
        )
        try {
            tr.write(buf, 0, n)
            tr.setVolume(0.9f)
            tr.play()
            Thread.sleep(500)
        } finally {
            try { tr.stop() } catch (_: Exception) { }
            tr.release()
        }
    }
}
