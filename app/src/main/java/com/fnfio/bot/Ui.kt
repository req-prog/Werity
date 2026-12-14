package com.fnfio.bot

import android.content.Context
import android.graphics.Color
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

/** Панель настройки, которая показывается поверх игры. */
object Ui {
    private class S(val title: String, val key: String, val min: Float, val max: Float, val step: Float)

    private val NAMES = listOf("лево", "низ", "верх", "право")

    private val SLIDERS: List<S> = listOf(
        S("Рецепторы: X первой дорожки, % ширины", "laneX0", 0f, 100f, 0.1f),
        S("Рецепторы: шаг между дорожками, %", "laneStep", 2f, 30f, 0.05f),
        S("Рецепторы: Y, % высоты", "recY", 0f, 100f, 0.1f),
        S("Размер стрелки, % ширины", "arrow", 2f, 30f, 0.05f)
    ) + (0..3).map { S("Касание «${NAMES[it]}»: X, %", "tapX$it", 0f, 100f, 0.25f) } +
        (0..3).map { S("Касание «${NAMES[it]}»: Y, %", "tapY$it", 0f, 100f, 0.25f) } + listOf(
        S("Компенсация задержки, мс", "lat", 0f, 300f, 5f),
        S("Порог совпадения цвета, %", "match", 5f, 100f, 5f),
        S("Мин. насыщенность цвета, %", "sat", 0f, 100f, 5f),
        S("Мин. яркость цвета, %", "vmin", 0f, 100f, 5f)
    )

    private fun label(ctx: Context, t: String): TextView = TextView(ctx).apply {
        text = t
        setTextColor(Color.WHITE)
        textSize = 13f
    }

    fun settingsView(ctx: Context, cfg: Config): View {
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 16, 24, 16)
        }
        col.addView(label(ctx, "Проверь результат автонастройки (🎯): белые кружки должны стоять на серых стрелках-рецепторах, красные кресты — на кнопках управления. Если что-то сдвинуто, поправь ползунками."))

        val down = CheckBox(ctx).apply {
            text = "Downscroll (ноты падают вниз)"
            setTextColor(Color.WHITE)
            isChecked = cfg.get("down") > 0.5f
            setOnCheckedChangeListener { _, checked ->
                cfg.set("down", if (checked) 1f else 0f)
                Bot.configChanged()
            }
        }
        col.addView(down)

        for (s in SLIDERS) {
            val tv = label(ctx, "")
            val bar = SeekBar(ctx)
            val n = ((s.max - s.min) / s.step).toInt()
            bar.max = n
            bar.progress = ((cfg.get(s.key) - s.min) / s.step).toInt().coerceIn(0, n)
            tv.text = s.title + ": " + "%.2f".format(cfg.get(s.key))
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val v = s.min + progress * s.step
                    tv.text = s.title + ": " + "%.2f".format(v)
                    if (fromUser) {
                        cfg.set(s.key, v)
                        Bot.configChanged()
                    }
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
            col.addView(tv)
            col.addView(bar)
        }

        return ScrollView(ctx).apply {
            setBackgroundColor(0xE6202020.toInt())
            addView(col)
        }
    }
}
