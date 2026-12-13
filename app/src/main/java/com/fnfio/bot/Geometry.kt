package com.fnfio.bot

import android.content.Context
import android.util.DisplayMetrics
import android.view.WindowManager

object Screen {
    data class Info(val w: Int, val h: Int, val dpi: Int)

    @Suppress("DEPRECATION")
    fun real(ctx: Context): Info {
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = DisplayMetrics()
        wm.defaultDisplay.getRealMetrics(dm)
        return Info(dm.widthPixels, dm.heightPixels, dm.densityDpi)
    }
}

/**
 * Расположение точек на экране. Расстояния проб измеряются в "размерах стрелки"
 * от центра рецептора в сторону, откуда летят ноты.
 */
class Geometry(cfg: Config, val sw: Int, val sh: Int) {
    val size: Float = cfg.get("arrow") / 100f * sw
    val recY: Float = cfg.get("recY") / 100f * sh
    private val dir: Float = if (cfg.get("down") > 0.5f) -1f else 1f
    val recX = FloatArray(4) { (cfg.get("laneX0") + it * cfg.get("laneStep")) / 100f * sw }
    val tapX = FloatArray(4) { (cfg.get("tapX0") + it * cfg.get("tapStep")) / 100f * sw }
    val tapY: Float = cfg.get("tapY") / 100f * sh

    fun probeY(d: Float): Float = (recY + dir * d * size).coerceIn(0f, sh - 1f)

    companion object {
        const val DA = 2.4f   // дальняя проба: здесь замечаем ноту заранее
        const val DB = 0.8f   // ближняя проба: измерение скорости и конец хвоста
        // точки вдоль дорожки за головой ноты: если все закрашены — это длинная нота
        val TAIL = floatArrayOf(3.4f, 3.7f, 4.0f, 4.3f, 4.6f)
    }
}
