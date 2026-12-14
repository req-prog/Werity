package com.fnfio.bot

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Служба доступа: рисует плавающую панель (СТАРТ/СТОП, настройки) и выполняет жесты.
 */
class BotAccessibilityService : AccessibilityService() {

    var engine: GestureEngine? = null
        private set

    private lateinit var wm: WindowManager
    private var panel: LinearLayout? = null
    private var toggle: TextView? = null
    private var markers: MarkerView? = null
    private var settings: View? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        engine = GestureEngine(this)
        addPanel()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        setBot(false)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        setBot(false)
        settings?.let { wm.removeView(it) }
        settings = null
        markers?.let { wm.removeView(it) }
        markers = null
        panel?.let { wm.removeView(it) }
        panel = null
        engine?.shutdown()
        engine = null
        instance = null
        return super.onUnbind(intent)
    }

    fun setBot(on: Boolean) {
        if (on) {
            if (CaptureService.instance == null) {
                Toast.makeText(this, "Сначала запусти захват экрана в приложении fnfio", Toast.LENGTH_LONG).show()
                return
            }
            if (settings != null) toggleSettings()
            CaptureService.instance?.reconfigure()
            engine?.start()
            Bot.enabled = true
        } else {
            Bot.enabled = false
            engine?.stop()
        }
        toggle?.text = if (Bot.enabled) "■ СТОП" else "▶ СТАРТ"
    }

    /** Автонастройка: 6 секунд смотрим на идущие ноты и по ним ставим дорожки, линию и кнопки. */
    fun startCalibration() {
        if (Bot.enabled) {
            Toast.makeText(this, "Сначала останови бота (■ СТОП)", Toast.LENGTH_SHORT).show()
            return
        }
        if (CaptureService.instance == null) {
            Toast.makeText(this, "Сначала запусти захват экрана в приложении fnfio", Toast.LENGTH_LONG).show()
            return
        }
        if (Bot.calibrator != null) return
        if (settings != null) toggleSettings() // метки не должны попасть в кадр
        val cfg = Config(this)
        CaptureService.instance?.reconfigure()
        Bot.calibrator = Calibrator(cfg.get("sat") / 100f, cfg.get("vmin") / 100f, cfg.get("down") > 0.5f)
        Toast.makeText(
            this,
            "Автонастройка 6 секунд. Должна идти песня с нотами; лучше играй сам — попадая в ноты.",
            Toast.LENGTH_LONG
        ).show()
    }

    /** Применяет результат автонастройки и открывает метки, чтобы можно было проверить глазами. */
    fun onCalibrated(r: Calibrator.Result) {
        if (r.values.isNotEmpty()) {
            val cfg = Config(this)
            for ((k, v) in r.values) cfg.set(k, v)
            Bot.configChanged()
        }
        Toast.makeText(this, r.message, Toast.LENGTH_LONG).show()
        if (settings == null) toggleSettings()
    }

    private fun addPanel() {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xDD000000.toInt())
        }

        fun tv(t: String): TextView = TextView(this).apply {
            text = t
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(28, 18, 28, 18)
        }

        val handle = tv("✥")
        val tg = tv("▶ СТАРТ")
        val cog = tv("⚙")
        val cal = tv("🎯")
        toggle = tg
        tg.setOnClickListener { setBot(!Bot.enabled) }
        cal.setOnClickListener { startCalibration() }
        cog.setOnClickListener { if (!Bot.enabled) toggleSettings() }
        row.addView(handle)
        row.addView(tg)
        row.addView(cal)
        row.addView(cog)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 16
            y = 16
        }

        handle.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0
            var sy = 0
            var tx = 0f
            var ty = 0f
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { sx = lp.x; sy = lp.y; tx = e.rawX; ty = e.rawY }
                    MotionEvent.ACTION_MOVE -> {
                        lp.x = sx + (e.rawX - tx).toInt()
                        lp.y = sy + (e.rawY - ty).toInt()
                        wm.updateViewLayout(row, lp)
                    }
                }
                return true
            }
        })

        wm.addView(row, lp)
        panel = row
    }

    /** Открывает/закрывает панель настройки вместе с метками на экране. */
    private fun toggleSettings() {
        val open = settings
        if (open != null) {
            wm.removeView(open)
            settings = null
            Bot.showMarkers = false
            updateMarkers()
            return
        }
        val s = Screen.real(this)
        val v = Ui.settingsView(this, Config(this))
        val lp = WindowManager.LayoutParams(
            (s.w * 0.42f).toInt(),
            (s.h * 0.62f).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = (s.h * 0.2f).toInt()
        }
        wm.addView(v, lp)
        settings = v
        Bot.showMarkers = true
        updateMarkers()
    }

    private fun updateMarkers() {
        if (Bot.showMarkers) {
            val m = markers
            if (m == null) {
                val v = MarkerView(this)
                val lp = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
                )
                wm.addView(v, lp)
                markers = v
            } else {
                m.invalidate()
            }
        } else {
            markers?.let { wm.removeView(it) }
            markers = null
        }
    }

    fun refreshMarkers() {
        markers?.invalidate()
    }

    /** Рисует, куда смотрит бот: рецепторы, пробы и точки касания. */
    private inner class MarkerView(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }

        override fun onDraw(c: Canvas) {
            val g = Geometry(Config(context), width, height)
            for (i in 0..3) {
                p.color = Color.WHITE
                c.drawCircle(g.recX[i], g.recY, g.size / 2f, p)
                p.color = Color.YELLOW
                c.drawCircle(g.recX[i], g.probeY(Geometry.DA), 10f, p)
                p.color = Color.MAGENTA
                c.drawCircle(g.recX[i], g.probeY(Geometry.DB), 10f, p)
                p.color = Color.CYAN
                for (t in Geometry.TAIL) c.drawCircle(g.recX[i], g.probeY(t), 6f, p)
                p.color = Color.RED
                c.drawCircle(g.tapX[i], g.tapY[i], 28f, p)
                c.drawLine(g.tapX[i] - 28f, g.tapY[i], g.tapX[i] + 28f, g.tapY[i], p)
                c.drawLine(g.tapX[i], g.tapY[i] - 28f, g.tapX[i], g.tapY[i] + 28f, p)
            }
        }
    }

    companion object {
        @Volatile var instance: BotAccessibilityService? = null
    }
}
