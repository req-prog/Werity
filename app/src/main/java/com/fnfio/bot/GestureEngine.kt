package com.fnfio.bot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.graphics.Path
import android.os.Handler
import android.os.HandlerThread

/**
 * Превращает команды детектора в жесты. Все нужные пальцы собираются в ОДИН жест,
 * поэтому две клавиши одновременно и две длинные ноты работают как настоящий мультитач.
 *
 * Тап — один короткий штрих. Удержание — цепочка штрихов с willContinue=true,
 * каждый следующий жест продолжает предыдущий, пока не придёт release().
 */
class GestureEngine(private val svc: AccessibilityService) {

    private class Cmd {
        var pressAt = 0L
        var hold = false
        var holdWanted = false
        var releaseReq = false
        var stroke: StrokeDescription? = null
    }

    private val lock = Any()
    private val cmds = Array(4) { Cmd() }
    private val thread = HandlerThread("fnfio-gesture").apply { start() }
    private val handler = Handler(thread.looper)
    private val cfg = Config(svc)

    @Volatile private var running = false
    @Volatile private var inFlight = false
    private var tapX = FloatArray(4)
    private var tapY = FloatArray(4)
    private var cfgVer = -1

    private val tickRunnable = Runnable { tick() }

    private fun refreshGeometry() {
        val s = Screen.real(svc)
        val g = Geometry(cfg, s.w, s.h)
        tapX = g.tapX
        tapY = g.tapY
        cfgVer = Bot.configVersion
    }

    fun start() {
        if (running) return
        synchronized(lock) {
            for (c in cmds) { c.pressAt = 0; c.hold = false; c.holdWanted = false; c.releaseReq = false; c.stroke = null }
        }
        refreshGeometry()
        running = true
        handler.removeCallbacks(tickRunnable)
        handler.post(tickRunnable)
    }

    /** Останавливает работу и отпускает все удерживаемые пальцы. */
    fun stop() {
        running = false
        handler.removeCallbacks(tickRunnable)
        handler.post(tickRunnable)
    }

    fun shutdown() {
        running = false
        thread.quitSafely()
    }

    fun press(lane: Int, atNs: Long, hold: Boolean) {
        if (!running) return
        synchronized(lock) {
            val c = cmds[lane]
            c.pressAt = atNs
            c.hold = hold
        }
    }

    fun release(lane: Int) {
        synchronized(lock) {
            val c = cmds[lane]
            if (c.stroke != null) {
                c.releaseReq = true
            } else {
                c.holdWanted = false
                if (c.hold) c.pressAt = 0
            }
        }
    }

    private fun path(i: Int): Path = Path().apply { moveTo(tapX[i], tapY[i]) }

    private fun tick() {
        if (inFlight) return
        if (cfgVer != Bot.configVersion) refreshGeometry()
        val now = System.nanoTime()
        val strokes = ArrayList<StrokeDescription>(4)

        synchronized(lock) {
            for (i in 0 until 4) {
                val c = cmds[i]
                val st = c.stroke
                if (st != null) {
                    if (c.releaseReq || !running) {
                        strokes.add(st.continueStroke(path(i), 0L, RELEASE_MS, false))
                        c.stroke = null
                        c.holdWanted = false
                        c.releaseReq = false
                    } else {
                        val next = st.continueStroke(path(i), 0L, SEG_MS, true)
                        c.stroke = next
                        strokes.add(next)
                    }
                } else if (running) {
                    if (c.pressAt != 0L && c.pressAt <= now + LEAD_NS) {
                        c.pressAt = 0
                        if (c.hold) {
                            val s = StrokeDescription(path(i), 0L, SEG_MS, true)
                            c.stroke = s
                            c.holdWanted = true
                            strokes.add(s)
                        } else {
                            strokes.add(StrokeDescription(path(i), 0L, TAP_MS, false))
                        }
                    } else if (c.holdWanted) {
                        // жест отменили системой — берём палец заново
                        val s = StrokeDescription(path(i), 0L, SEG_MS, true)
                        c.stroke = s
                        strokes.add(s)
                    }
                }
            }
        }

        if (strokes.isEmpty()) {
            if (running) handler.postDelayed(tickRunnable, 2)
            return
        }

        val builder = GestureDescription.Builder()
        for (s in strokes) builder.addStroke(s)
        inFlight = true
        val ok = svc.dispatchGesture(builder.build(), object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                inFlight = false
                handler.post(tickRunnable)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                synchronized(lock) { for (c in cmds) c.stroke = null }
                inFlight = false
                handler.post(tickRunnable)
            }
        }, handler)
        if (!ok) {
            inFlight = false
            synchronized(lock) { for (c in cmds) c.stroke = null }
            handler.postDelayed(tickRunnable, 5)
        }
    }

    companion object {
        private const val TAP_MS = 35L
        private const val SEG_MS = 30L
        private const val RELEASE_MS = 8L
        private const val LEAD_NS = 12_000_000L
    }
}
