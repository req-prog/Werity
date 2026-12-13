package com.fnfio.bot

import android.content.Context
import android.content.SharedPreferences

/** Все настройки хранятся как Float (проценты экрана, мс и т.п.). */
class Config(ctx: Context) {
    private val p: SharedPreferences =
        ctx.applicationContext.getSharedPreferences("fnfio2", Context.MODE_PRIVATE)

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
            // куда бот "тапает" для каждой из 4 кнопок (лево, низ, верх, право)
            "tapX0" to 12.5f, "tapX1" to 37.5f, "tapX2" to 62.5f, "tapX3" to 87.5f,
            "tapY0" to 70f, "tapY1" to 70f, "tapY2" to 70f, "tapY3" to 70f,
            // тонкая настройка
            "lat" to 70f,         // компенсация задержки системы, мс
            "match" to 30f,       // сколько точек пробы должно совпасть по цвету, %
            "sat" to 45f,         // минимальная насыщенность цвета ноты, %
            "vmin" to 50f         // минимальная яркость цвета ноты, %
        )
    }
}
