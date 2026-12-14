package com.fnfio.bot

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Оттенки стрелок ванильного FNF слева направо: фиолетовая, голубая, зелёная, красная. */
object Hues {
    val C = floatArrayOf(320f, 180f, 117f, 358f)
    val T = floatArrayOf(24f, 20f, 24f, 18f)
}

/**
 * Автонастройка. Несколько секунд смотрит на кадры игры и по ним находит:
 *  - 4 дорожки игрока (X первой дорожки, шаг, размер стрелки);
 *  - направление нот (вверх или вниз);
 *  - линию рецепторов (где ноты исчезают, когда их нажимают);
 *  - кнопки управления на экране (статичные цветные стрелки).
 *
 * Не зависит от Android: на вход идёт буфер RGBA, поэтому можно проверять на обычной JVM.
 */
class Calibrator(
    private val satMin: Float,
    private val valMin: Float,
    private val currentDown: Boolean
) {
    class Result(val ok: Boolean, val message: String, val values: Map<String, Float>)

    private var fw = 0
    private var fh = 0
    private var cw = 0
    private var ch = 0
    private var cntS = Array(4) { IntArray(0) } // сколько кадров клетка была цвета дорожки (строго)
    private var cntL = Array(4) { IntArray(0) } // то же, но мягкие пороги (для полупрозрачных кнопок)
    private val masks = ArrayList<ByteArray>()  // по кадру: класс (1..4) цвета в каждой клетке
    private var startNs = 0L
    private var lastNs = 0L
    private val hsv = FloatArray(3)
    private var strictFlag = false

    val framesCollected: Int get() = masks.size

    private fun init(w: Int, h: Int, now: Long) {
        fw = w
        fh = h
        cw = (w + CELL - 1) / CELL
        ch = (h + CELL - 1) / CELL
        cntS = Array(4) { IntArray(cw * ch) }
        cntL = Array(4) { IntArray(cw * ch) }
        masks.clear()
        startNs = now
        lastNs = now - MIN_GAP_NS
    }

    private fun toHsv(r: Int, g: Int, b: Int) {
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val mx = max(rf, max(gf, bf))
        val mn = min(rf, min(gf, bf))
        val d = mx - mn
        var h = 0f
        if (d > 0f) {
            h = when (mx) {
                rf -> ((gf - bf) / d) % 6f
                gf -> (bf - rf) / d + 2f
                else -> (rf - gf) / d + 4f
            } * 60f
            if (h < 0f) h += 360f
        }
        hsv[0] = h
        hsv[1] = if (mx <= 0f) 0f else d / mx
        hsv[2] = mx
    }

    /** Класс цвета 0..3 или -1. Выставляет strictFlag. */
    private fun classify(r: Int, g: Int, b: Int): Int {
        toHsv(r, g, b)
        if (hsv[1] < LOOSE_S || hsv[2] < LOOSE_V) return -1
        for (c in 0..3) {
            val d = abs((hsv[0] - Hues.C[c] + 540f) % 360f - 180f)
            if (d <= Hues.T[c]) {
                strictFlag = hsv[1] >= satMin && hsv[2] >= valMin
                return c
            }
        }
        return -1
    }

    /** Добавляет кадр. Возвращает true, когда сбор закончен и можно звать finish(). */
    fun addFrame(buf: ByteBuffer, rowStride: Int, pixelStride: Int, w: Int, h: Int, nowNs: Long): Boolean {
        if (w != fw || h != fh) init(w, h, nowNs)
        if (nowNs - startNs >= DURATION_NS || masks.size >= MAX_FRAMES) return true
        if (nowNs - lastNs < MIN_GAP_NS) return false
        lastNs = nowNs

        val mask = ByteArray(cw * ch)
        val sc = IntArray(4)
        val lc = IntArray(4)
        for (cy in 0 until ch) {
            for (cx in 0 until cw) {
                sc.fill(0)
                lc.fill(0)
                for (oy in OFFS) {
                    val y = cy * CELL + oy
                    if (y >= h) continue
                    for (ox in OFFS) {
                        val x = cx * CELL + ox
                        if (x >= w) continue
                        val o = y * rowStride + x * pixelStride
                        val c = classify(
                            buf.get(o).toInt() and 0xFF,
                            buf.get(o + 1).toInt() and 0xFF,
                            buf.get(o + 2).toInt() and 0xFF
                        )
                        if (c >= 0) {
                            lc[c]++
                            if (strictFlag) sc[c]++
                        }
                    }
                }
                val idx = cy * cw + cx
                for (c in 0..3) {
                    if (lc[c] >= 2) cntL[c][idx]++
                    if (sc[c] >= 2) {
                        cntS[c][idx]++
                        mask[idx] = (c + 1).toByte()
                    }
                }
            }
        }
        masks.add(mask)
        return false
    }

    private fun fail(m: String) = Result(false, m, emptyMap())

    private class Peak(val x: Float, val w: Float)

    /** Пики по X для цвета c среди "движущихся" клеток (статичные не считаем: это кнопки и фон). */
    private fun findPeaks(c: Int, staticLimit: Float, excl: BooleanArray): List<Peak> {
        val col = FloatArray(cw)
        for (cy in 0 until ch) {
            for (cx in 0 until cw) {
                val idx = cy * cw + cx
                val v = cntS[c][idx]
                if (v > 0 && v < staticLimit && !excl[idx]) col[cx] += v.toFloat()
            }
        }
        val s = FloatArray(cw) { x ->
            (if (x > 0) col[x - 1] else 0f) + 2f * col[x] + (if (x < cw - 1) col[x + 1] else 0f)
        }
        var mx = 0f
        for (v in s) if (v > mx) mx = v
        if (mx <= 0f) return emptyList()
        val cand = ArrayList<Peak>()
        for (x in 0 until cw) {
            if (s[x] < 0.08f * mx) continue
            val l = if (x > 0) s[x - 1] else 0f
            val r = if (x < cw - 1) s[x + 1] else 0f
            if (s[x] >= l && s[x] > r) {
                // центр считаем по всей "полке" пика (до половины высоты), а не по её краю
                var lo = x
                var hi = x
                while (lo > 0 && s[lo - 1] >= 0.5f * s[x]) lo--
                while (hi < cw - 1 && s[hi + 1] >= 0.5f * s[x]) hi++
                var sw = 0f
                var sx = 0f
                for (i in lo..hi) {
                    sw += col[i]
                    sx += col[i] * (i + 0.5f)
                }
                // настоящая дорожка: ноты пролетают почти по всей высоте экрана,
                // а персонаж или фон ходят по ограниченному участку
                val rows = FloatArray(ch)
                var rowMax = 0f
                for (cy in 0 until ch) {
                    var rs = 0f
                    for (i in lo..hi) {
                        val idx = cy * cw + i
                        val v = cntS[c][idx]
                        if (v > 0 && v < staticLimit && !excl[idx]) rs += v.toFloat()
                    }
                    rows[cy] = rs
                    if (rs > rowMax) rowMax = rs
                }
                var covered = 0
                for (cy in 0 until ch) if (rows[cy] >= 0.1f * rowMax) covered++
                if (sw > 0f && covered >= MIN_COVER * ch) cand.add(Peak(sx / sw, s[x]))
            }
        }
        cand.sortByDescending { it.w }
        val kept = ArrayList<Peak>()
        for (p in cand) {
            if (kept.size >= 6) break
            if (kept.none { abs(it.x - p.x) < 3f }) kept.add(p)
        }
        return kept
    }

    private class Fit(val xs: FloatArray, val score: Float, val found: Int, val step: Float) {
        /** X центра всего ряда из четырёх дорожек (в клетках). */
        val center: Float
            get() {
                var cm = 0f
                var xm = 0f
                var k = 0
                for (c in 0..3) if (!xs[c].isNaN()) { cm += c; xm += xs[c]; k++ }
                return xm / k - (cm / k - 1.5f) * step
            }
    }

    fun finish(): Result {
        val n = masks.size
        if (n < 40) return fail("Мало кадров ($n). Запусти песню и повтори автонастройку.")
        val staticLimit = n * 0.85f
        val msg = StringBuilder()
        val vals = HashMap<String, Float>()

        // ---------- 1. дорожки ----------
        // статичные цветные области (кнопки управления и т.п.) исключаем из поиска дорожек:
        // под ними пролетают ноты, и клетки с "провалами" иначе набирают слишком большой вес
        val excl = BooleanArray(cw * ch)
        val staticAny = BooleanArray(cw * ch)
        for (idx in 0 until cw * ch) {
            for (c in 0..3) if (cntL[c][idx] >= n * 0.55f) { staticAny[idx] = true; break }
        }
        for (cy in 0 until ch) for (cx in 0 until cw) {
            if (!staticAny[cy * cw + cx]) continue
            for (dy in -1..1) for (dx in -1..1) {
                val x = cx + dx
                val y = cy + dy
                if (x in 0 until cw && y in 0 until ch) excl[y * cw + x] = true
            }
        }
        val peaks = Array(4) { findPeaks(it, staticLimit, excl) }
        val names = arrayOf("фиолетовых (лево)", "голубых (низ)", "зелёных (верх)", "красных (право)")
        val present = (0..3).filter { peaks[it].isNotEmpty() }
        if (present.size < 3) {
            val missing = (0..3).filter { peaks[it].isEmpty() }
            return fail(
                "Не увидел нот: " + missing.joinToString(", ") { names[it] } +
                    ". Запускай автонастройку, когда по экрану идут ноты разных цветов, и играй хотя бы несколько секунд."
            )
        }
        val maxW = FloatArray(4) { c -> if (peaks[c].isEmpty()) 1f else peaks[c].maxOf { it.w } }

        // Ищем ряд из 4 дорожек с равным шагом. Допускаем, что одну дорожку за 6 секунд
        // могли не показать вообще: тогда её положение достраиваем по остальным трём.
        val fits = ArrayList<Fit>()
        for (ci in 0..2) for (cj in ci + 1..3) {
            for (pa in peaks[ci]) for (pd in peaks[cj]) {
                val step = (pd.x - pa.x) / (cj - ci)
                if (step < 0.03f * cw || step > 0.2f * cw) continue
                val tol = max(2f, 0.3f * step)
                val xs = FloatArray(4) { Float.NaN }
                xs[ci] = pa.x
                xs[cj] = pd.x
                var score = sqrt(pa.w / maxW[ci]) + sqrt(pd.w / maxW[cj])
                var found = 2
                for (c in 0..3) {
                    if (c == ci || c == cj) continue
                    val pred = pa.x + step * (c - ci)
                    var best: Peak? = null
                    for (p in peaks[c]) {
                        if (abs(p.x - pred) <= tol && (best == null || p.w > best.w)) best = p
                    }
                    if (best != null) {
                        xs[c] = best.x
                        score += sqrt(best.w / maxW[c])
                        found++
                    }
                }
                if (found >= 3) fits.add(Fit(xs, score, found, step))
            }
        }
        if (fits.isEmpty()) {
            return fail("Не нашёл дорожки в ряд. Проверь, что на экране видны ноты, и повтори.")
        }
        val bestScore = fits.maxOf { it.score }
        // игрок обычно справа: из хороших вариантов берём самый правый
        val fit = fits.filter { it.score >= 0.6f * bestScore }.maxByOrNull { it.center }!!

        // линейная регрессия x(c) = a + b*c по найденным дорожкам
        var cm = 0f
        var xm = 0f
        var k = 0
        for (c in 0..3) if (!fit.xs[c].isNaN()) { cm += c; xm += fit.xs[c]; k++ }
        cm /= k
        xm /= k
        var num = 0f
        var den = 0f
        for (c in 0..3) if (!fit.xs[c].isNaN()) { num += (c - cm) * (fit.xs[c] - xm); den += (c - cm) * (c - cm) }
        val b = num / den
        val a = xm - b * cm
        val laneCx = FloatArray(4) { a + b * it }
        val half = max(1f, 0.4f * b)
        val stepPx = b * CELL
        val x0Px = a * CELL
        vals["laneX0"] = pct(x0Px, fw)
        vals["laneStep"] = pct(stepPx, fw).coerceIn(2f, 30f)
        vals["arrow"] = pct(stepPx, fw).coerceIn(2f, 30f)
        val sideX = (a + 1.5f * b) / cw
        val side = if (sideX > 0.6f) "справа" else if (sideX < 0.4f) "слева" else "по центру"
        msg.append("Дорожки найдены ($side")
        msg.append(if (fit.found < 4) ", одну достроил по остальным)." else ").")

        // ---------- 2. профили по Y для каждой дорожки ----------
        val prof = Array(n) { Array(4) { IntArray(ch) } }
        for (i in 0 until n) {
            val m = masks[i]
            for (l in 0..3) {
                val lo = max(0, (laneCx[l] - half).toInt())
                val hi = min(cw - 1, (laneCx[l] + half).toInt() + 1)
                val out = prof[i][l]
                for (cx in lo..hi) {
                    if (abs(cx + 0.5f - laneCx[l]) > half) continue
                    for (cy in 0 until ch) {
                        val idx = cy * cw + cx
                        if (m[idx].toInt() == l + 1 && cntS[l][idx] < staticLimit) out[cy]++
                    }
                }
            }
        }

        // ---------- 3. направление нот ----------
        var votes = 0L
        var mag = 0L
        for (i in LAG until n) {
            for (l in 0..3) {
                val p = prof[i - LAG][l]
                val q = prof[i][l]
                var sp = 0
                var sq = 0
                for (y in 0 until ch) { sp += p[y]; sq += q[y] }
                if (sp == 0 || sq == 0) continue
                var bestPos = 0L
                var bestNeg = 0L
                for (s in 1..MAX_SHIFT) {
                    var pos = 0L
                    var neg = 0L
                    for (y in 0 until ch) {
                        val py = p[y]
                        if (py == 0) continue
                        if (y + s < ch) pos += (py * q[y + s]).toLong()
                        if (y - s >= 0) neg += (py * q[y - s]).toLong()
                    }
                    if (pos > bestPos) bestPos = pos
                    if (neg > bestNeg) bestNeg = neg
                }
                votes += bestPos - bestNeg
                mag += bestPos + bestNeg
            }
        }
        val conf = if (mag > 0L) abs(votes).toFloat() / mag else 0f
        val down: Boolean
        if (conf >= 0.1f) {
            down = votes > 0L
            msg.append(if (down) " Ноты летят вниз." else " Ноты летят вверх.")
        } else {
            down = currentDown
            msg.append(" Направление нот не определил, оставил прежнее.")
        }
        vals["down"] = if (down) 1f else 0f

        // ---------- 4. линия рецепторов ----------
        // Сбитые ноты исчезают у рецептора, поэтому плотность вдоль пути нот падает вдвое
        // ровно на линии рецепторов (голова ноты в среднем попадает в центр).
        // Считаем по каждой дорожке отдельно: если кнопка перекрыла одну из них, остальные выручат.
        val recs = ArrayList<Float>()
        for (l in 0..3) {
            val yh = FloatArray(ch)
            for (i in 0 until n) for (y in 0 until ch) yh[y] += prof[i][l][y].toFloat()
            val sm = FloatArray(ch) { y ->
                (if (y > 0) yh[y - 1] else 0f) + 2f * yh[y] + (if (y < ch - 1) yh[y + 1] else 0f)
            }
            var smax = 0f
            for (v in sm) if (v > smax) smax = v
            if (smax <= 0f) continue
            var bodySum = 0f
            var bodyCnt = 0
            for (v in sm) if (v >= 0.5f * smax) { bodySum += v; bodyCnt++ }
            val thr = 0.5f * (bodySum / max(1, bodyCnt))
            var yIn = -1
            if (down) {
                for (y in ch - 1 downTo 0) if (sm[y] >= thr) { yIn = y; break }
            } else {
                for (y in 0 until ch) if (sm[y] >= thr) { yIn = y; break }
            }
            val yOut = if (down) yIn + 1 else yIn - 1
            if (yIn < 0 || yOut < 0 || yOut >= ch) continue
            if ((down && yIn >= ch - 3) || (!down && yIn <= 2)) continue // ноты уходят за край
            val frac = (sm[yIn] - thr) / max(1e-6f, sm[yIn] - sm[yOut])
            recs.add((yIn + 0.5f) + frac * (yOut - yIn))
        }
        if (recs.isEmpty()) {
            msg.append(" Линию рецепторов не нашёл: ноты уходят за край. Сыграй несколько нот сам (попадая в такт) и повтори, либо поставь её вручную.")
        } else {
            // перекрытая дорожка даёт слишком "ранний" результат: берём вторую по продвинутости
            recs.sortBy { if (down) it else -it }
            val pick = when (recs.size) { 1 -> 0; 2 -> 1; else -> recs.size - 2 }
            vals["recY"] = pct(recs[pick] * CELL, fh)
            msg.append(" Линия рецепторов найдена.")
        }

        // ---------- 5. кнопки управления (статичные цветные стрелки) ----------
        val thrL = n * 0.4f // ноты пролетают под кнопками, поэтому порог ниже
        val maxArea = (0.06f * cw * ch).toInt()
        val bx = FloatArray(4)
        val by = FloatArray(4)
        val found = BooleanArray(4)
        val stack = IntArray(cw * ch)
        val comp = IntArray(cw * ch)
        for (c in 0..3) {
            val seen = BooleanArray(cw * ch)
            var bestArea = 0
            for (start in 0 until cw * ch) {
                if (seen[start] || cntL[c][start] < thrL) continue
                var sp = 0
                stack[sp++] = start
                seen[start] = true
                var area = 0
                var maxCnt = 0
                var cells = 0
                while (sp > 0) {
                    val cur = stack[--sp]
                    val x = cur % cw
                    val y = cur / cw
                    area++
                    comp[cells++] = cur
                    if (cntL[c][cur] > maxCnt) maxCnt = cntL[c][cur]
                    if (x > 0) { val nb = cur - 1; if (!seen[nb] && cntL[c][nb] >= thrL) { seen[nb] = true; stack[sp++] = nb } }
                    if (x < cw - 1) { val nb = cur + 1; if (!seen[nb] && cntL[c][nb] >= thrL) { seen[nb] = true; stack[sp++] = nb } }
                    if (y > 0) { val nb = cur - cw; if (!seen[nb] && cntL[c][nb] >= thrL) { seen[nb] = true; stack[sp++] = nb } }
                    if (y < ch - 1) { val nb = cur + cw; if (!seen[nb] && cntL[c][nb] >= thrL) { seen[nb] = true; stack[sp++] = nb } }
                }
                // рамка только по клеткам, где цвет стоит почти всегда: пролетающие рядом ноты её не растягивают
                var minX = cw
                var maxX = 0
                var minY = ch
                var maxY = 0
                for (i in 0 until cells) {
                    val cur = comp[i]
                    if (cntL[c][cur] < 0.5f * maxCnt) continue
                    val x = cur % cw
                    val y = cur / cw
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
                if (area in 6..maxArea && area > bestArea) {
                    bestArea = area
                    // центр по рамке, а не по центроиду: дыры от пролетающих нот его не сдвигают
                    bx[c] = (minX + maxX + 1) / 2f
                    by[c] = (minY + maxY + 1) / 2f
                    found[c] = true
                }
            }
        }
        var tapsOk = found.all { it }
        if (tapsOk) {
            for (c in 1..3) if (bx[c] < bx[c - 1] + 2f) tapsOk = false
            val my = by.average().toFloat()
            for (c in 0..3) if (abs(by[c] - my) > 0.15f * ch) tapsOk = false
        }
        if (tapsOk) {
            for (c in 0..3) {
                vals["tapX$c"] = pct(bx[c] * CELL, fw)
                vals["tapY$c"] = pct(by[c] * CELL, fh)
            }
            msg.append(" Кнопки управления найдены.")
        } else {
            msg.append(" Кнопки управления не нашёл (оставил как было): поставь красные кресты на них вручную.")
        }

        return Result(true, msg.toString(), vals)
    }

    private fun pct(v: Float, total: Int): Float = (v / total * 100f).coerceIn(0f, 100f)

    companion object {
        const val CELL = 8
        const val DURATION_NS = 6_000_000_000L
        const val MIN_GAP_NS = 30_000_000L
        const val MAX_FRAMES = 190
        private const val MIN_COVER = 0.45f
        private const val LAG = 3
        private const val MAX_SHIFT = 16
        private const val LOOSE_S = 0.25f
        private const val LOOSE_V = 0.35f
        private val OFFS = intArrayOf(2, 5)
    }
}
