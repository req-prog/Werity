package com.fnfio.bot

import android.content.Context
import android.graphics.Color
import android.media.Image
import android.os.Handler
import android.os.Looper
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/**
 * Ищет ноты на кадрах экрана и говорит GestureEngine, когда и какую дорожку нажать.
 *
 * Для каждой дорожки две пробы вдоль направления полёта нот:
 *  A (далеко) — увидели голову ноты, смотрим есть ли за ней хвост (длинная нота);
 *  B (близко) — по времени между A и B считаем скорость, потом по B понимаем, что хвост закончился.
 * Дорожки независимы, поэтому одновременные ноты (2 клавиши) и две длинные ноты сразу работают сами.
 */
class Detector(ctx: Context) {
    private val cfg = Config(ctx)

    private class Pend(val tA: Long, val hold: Boolean) {
        var scheduled = false
    }

    private class Lane {
        var prevA = false
        var prevB = false
        val pend = ArrayDeque<Pend>()
        var holdAt = 0L
        var holding = false
        var holdStart = 0L
        var missB = 0
        var releaseAt = 0L
    }

    private var lanes = Array(4) { Lane() }
    private val hsv = FloatArray(3)

    // оттенки стрелок ванильного FNF: фиолетовая, голубая, зелёная, красная
    private val hueC = Hues.C
    private val hueT = Hues.T

    private var active = false
    private var cfgVer = -1
    private var fw = 0
    private var fh = 0
    private var sw = 0
    private var sh = 0
    private val px = Array(4) { FloatArray(7) }
    private val py = Array(4) { FloatArray(7) }
    private var step = 3f
    private var minCount = 8
    private var satMin = 0.45f
    private var valMin = 0.5f
    private var latNs = 70_000_000L
    private var sizePx = 100f
    private var vEst = 0f // скорость нот, пикселей экрана в секунду

    private fun rebuild(frameW: Int, frameH: Int, screenW: Int, screenH: Int) {
        fw = frameW; fh = frameH; sw = screenW; sh = screenH
        cfgVer = Bot.configVersion
        val g = Geometry(cfg, screenW, screenH)
        val k = frameW / screenW.toFloat()
        sizePx = g.size
        for (i in 0..3) {
            px[i][0] = g.recX[i] * k; py[i][0] = g.probeY(Geometry.DA) * k
            px[i][1] = g.recX[i] * k; py[i][1] = g.probeY(Geometry.DB) * k
            for (t in 0 until 5) {
                px[i][2 + t] = g.recX[i] * k
                py[i][2 + t] = g.probeY(Geometry.TAIL[t]) * k
            }
        }
        step = max(2f, g.size * k * 0.06f)
        minCount = ceil(25 * cfg.get("match") / 100f).toInt().coerceIn(1, 25)
        satMin = cfg.get("sat") / 100f
        valMin = cfg.get("vmin") / 100f
        latNs = (cfg.get("lat") * 1_000_000f).toLong()
    }

    private fun resetState() {
        lanes = Array(4) { Lane() }
        vEst = 0f
    }

    private fun isLane(lane: Int, r: Int, g: Int, b: Int, tail: Boolean): Boolean {
        Color.RGBToHSV(r, g, b, hsv)
        val sMin = if (tail) satMin * 0.75f else satMin
        val vMin = if (tail) valMin * 0.6f else valMin
        if (hsv[1] < sMin || hsv[2] < vMin) return false
        val d = abs((hsv[0] - hueC[lane] + 540f) % 360f - 180f)
        return d <= hueT[lane]
    }

    private fun probe(buf: ByteBuffer, rs: Int, ps: Int, lane: Int, k: Int): Boolean {
        val cx = px[lane][k]
        val cy = py[lane][k]
        val tail = k >= 2
        var cnt = 0
        for (dy in -2..2) {
            for (dx in -2..2) {
                val x = (cx + dx * step).toInt().coerceIn(0, fw - 1)
                val y = (cy + dy * step).toInt().coerceIn(0, fh - 1)
                val o = y * rs + x * ps
                val r = buf.get(o).toInt() and 0xFF
                val g = buf.get(o + 1).toInt() and 0xFF
                val b = buf.get(o + 2).toInt() and 0xFF
                if (isLane(lane, r, g, b, tail)) cnt++
            }
        }
        return cnt >= minCount
    }

    private fun press(engine: GestureEngine, lane: Int, etaNs: Long, hold: Boolean) {
        val at = max(etaNs - latNs, System.nanoTime())
        engine.press(lane, at, hold)
        if (hold) lanes[lane].holdAt = at
    }

    fun onFrame(img: Image, screenW: Int, screenH: Int) {
        // автонастройка: кадры идут в Calibrator, бот в это время не играет
        val cal = Bot.calibrator
        if (cal != null) {
            val pl = img.planes[0]
            val done = cal.addFrame(pl.buffer, pl.rowStride, pl.pixelStride, img.width, img.height, System.nanoTime())
            if (done) {
                Bot.calibrator = null
                val result = cal.finish()
                Handler(Looper.getMainLooper()).post { BotAccessibilityService.instance?.onCalibrated(result) }
            }
            return
        }
        val engine = BotAccessibilityService.instance?.engine
        if (!Bot.enabled || engine == null) {
            if (active) { active = false; resetState() }
            return
        }
        if (!active) { active = true; resetState() }
        if (cfgVer != Bot.configVersion || fw != img.width || fh != img.height ||
            sw != screenW || sh != screenH
        ) {
            rebuild(img.width, img.height, screenW, screenH)
        }

        val plane = img.planes[0]
        val buf = plane.buffer
        val rs = plane.rowStride
        val ps = plane.pixelStride
        val now = System.nanoTime()
        val defV = sh * 1.25f

        for (i in 0..3) {
            val lane = lanes[i]
            val a = probe(buf, rs, ps, i, 0)
            val b = probe(buf, rs, ps, i, 1)
            val rA = a && !lane.prevA
            val rB = b && !lane.prevB
            lane.prevA = a
            lane.prevB = b

            while (lane.pend.isNotEmpty() && now - lane.pend.first().tA > 1_500_000_000L) {
                lane.pend.removeFirst()
            }

            // 1) голова ноты вошла в дальнюю пробу
            if (rA) {
                var tail = true
                for (t in 2..6) {
                    if (!probe(buf, rs, ps, i, t)) { tail = false; break }
                }
                val p = Pend(now, tail)
                if (vEst > 0f) {
                    p.scheduled = true
                    val eta = now + ((Geometry.DA + 0.5f) * sizePx / vEst * 1e9f).toLong()
                    press(engine, i, eta, tail)
                }
                lane.pend.addLast(p)
            }

            // 2) голова дошла до ближней пробы: уточняем скорость
            if (rB) {
                val p = lane.pend.removeFirstOrNull()
                if (p != null) {
                    val dt = (now - p.tA) / 1e9f
                    if (dt in 0.01f..1.0f) {
                        val v = (Geometry.DA - Geometry.DB) * sizePx / dt
                        vEst = if (vEst == 0f) v else vEst * 0.7f + v * 0.3f
                    }
                    if (!p.scheduled) {
                        val v = if (vEst > 0f) vEst else defV
                        val eta = now + ((Geometry.DB + 0.5f) * sizePx / v * 1e9f).toLong()
                        press(engine, i, eta, p.hold)
                    }
                } else {
                    val v = if (vEst > 0f) vEst else defV
                    val eta = now + ((Geometry.DB + 0.5f) * sizePx / v * 1e9f).toLong()
                    press(engine, i, eta, false)
                }
            }

            // 3) удержание: держим, пока в ближней пробе виден хвост
            if (lane.holdAt != 0L && now >= lane.holdAt) {
                lane.holding = true
                lane.holdStart = lane.holdAt
                lane.holdAt = 0L
                lane.missB = 0
                lane.releaseAt = 0L
            }
            if (lane.holding) {
                if (lane.releaseAt == 0L) {
                    if (!b) lane.missB++ else lane.missB = 0
                    if (lane.missB >= 2 && now - lane.holdStart > 120_000_000L) {
                        // хвост прошёл ближнюю пробу — отпускаем, когда его конец дойдёт до рецептора
                        val v = if (vEst > 0f) vEst else defV
                        lane.releaseAt = now + (Geometry.DB * sizePx / v * 1e9f).toLong() - latNs + 60_000_000L
                    }
                }
                if ((lane.releaseAt != 0L && now >= lane.releaseAt) ||
                    now - lane.holdStart > 20_000_000_000L
                ) {
                    engine.release(i)
                    lane.holding = false
                    lane.releaseAt = 0L
                }
            }
        }
    }
}
