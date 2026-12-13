package com.fnfio.bot

import android.content.Context
import android.content.SharedPreferences

/** Все настройки хранятся как Float (проценты экрана, мс и т.п.). */
class Config(ctx: Context) {
    private val p: SharedPreferences =
        ctx.applicationContext.getSharedPreferences("fnfio", Context.MODE_PRIVATE)

    fun get(key: String): Float = p.getFloat(key, DEFAULTS[key] ?: 0f)

    fun set(key: String, value: Float) {
        p.edit().putFloat(key, value).apply()
    }

    fun reset() {
        p.edit().clear().apply()
    }

    companion object {
        val DEFAULTS: Map<String, Float> = mapOf(
            // где на экране рецепторы (серые стрелки) игрока — по ним ищем ноты
            "laneX0" to 62.2f,    // X центра первой дорожки, % ширины
            "laneStep" to 8.75f,  // расстояние между дорожками, % ширины
            "recY" to 14.7f,      // Y рецепторов, % высоты
            "arrow" to 8.75f,     // размер стрелки, % ширины
            "down" to 0f,         // 1 = downscroll (ноты падают сверху вниз)
            // куда бот "тапает" (зоны управления игры)
            "tapX0" to 12.5f,     // X центра первой зоны, % ширины
            "tapStep" to 25f,     // шаг между зонами, % ширины
            "tapY" to 70f,        // Y тапа, % высоты
            // тонкая настройка
            "lat" to 70f,         // компенсация задержки системы, мс
            "match" to 30f,       // сколько точек пробы должно совпасть по цвету, %
            "sat" to 45f,         // минимальная насыщенность цвета ноты, %
            "vmin" to 50f         // минимальная яркость цвета ноты, %
        )
    }
}
