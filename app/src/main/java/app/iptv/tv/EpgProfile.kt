package app.iptv.tv

import android.content.SharedPreferences

/**
 * Профиль загрузки телепрограммы: различаются окно передач, длина описаний
 * и частота тихого обновления. Выбирается в настройках «Телепрограмма».
 */
enum class EpgProfile(
    /** Сколько дней назад хранить передачи (0 — брать из канала/по умолчанию). */
    val daysBack: Int,
    /** Сколько дней вперёд хранить передачи. */
    val daysForward: Int,
    /** Предельная длина описания передачи. */
    val maxDesc: Int,
    /** Как часто тихо проверять обновление, мс. */
    val checkMs: Long
) {
    /** Экономный — для слабых боксов: мало дней, короткие описания, редкая проверка. */
    ECONOMY(daysBack = 1, daysForward = 2, maxDesc = 200, checkMs = 12 * 3600000L),
    /** Обычный — как было раньше. */
    NORMAL(daysBack = 7, daysForward = 3, maxDesc = 1000, checkMs = 30 * 60000L),
    /** Полный — для мощных боксов: больше дней вперёд и частая проверка. */
    FULL(daysBack = 7, daysForward = 5, maxDesc = 1000, checkMs = 3 * 3600000L);

    companion object {
        private const val KEY = "epgprofile"

        fun current(prefs: SharedPreferences): EpgProfile =
            try { valueOf(prefs.getString(KEY, NORMAL.name) ?: NORMAL.name) }
            catch (e: Exception) { NORMAL }

        fun save(prefs: SharedPreferences, p: EpgProfile) {
            prefs.edit().putString(KEY, p.name).apply()
        }
    }
}
