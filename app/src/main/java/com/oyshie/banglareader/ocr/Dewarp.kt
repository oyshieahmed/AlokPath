package com.oyshie.banglareader.ocr

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Straightens the curved lines of a photographed book page.
 *
 * Near the spine of an open book the page bends, so printed lines curve up or down.
 * The text reader then cuts lines into pieces and mixes words from different lines.
 *
 * How it works (the same idea as the "dewarp" tool of the Leptonica image library):
 * 1. On a small copy, ink is smeared sideways so each printed line becomes one long blob.
 * 2. A gentle curve (a parabola) is fitted through the middle of each long blob.
 * 3. For every column of the page, how far each line has moved up or down there is
 *    smoothed over the whole page height.
 * 4. Every pixel is moved back by that amount, so the lines become straight.
 *
 * If fewer than [MIN_LINES] lines are found, the page is returned unchanged.
 * Pure Kotlin (a brightness array in, a brightness array out), so it can be tested on a computer.
 */
object Dewarp {

    private const val SCALE = 4
    private const val MIN_LINES = 4
    private const val MANY_LINES = 10
    @Volatile var lastInfo = ""

    /** [gray]: one value 0..255 per pixel, white paper (background-normalised works best). */
    fun straighten(gray: IntArray, width: Int, height: Int): IntArray {
        val w = width / SCALE
        val h = height / SCALE
        if (w < 50 || h < 50) return gray

        // 1. Small copy, ink mask, smear sideways.
        val small = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var sum = 0
            for (dy in 0 until SCALE) {
                val row = (y * SCALE + dy) * width + x * SCALE
                for (dx in 0 until SCALE) sum += gray[row + dx]
            }
            small[y * w + x] = sum / (SCALE * SCALE)
        }
        var ink = BooleanArray(w * h) { small[it] < 150 }
        val k = max(3, w / 30)
        ink = erodeRows(dilateRows(ink, w, h, k), w, h, k) // close: join letters and words
        ink = dilateRows(erodeRows(ink, w, h, k), w, h, k) // open: drop specks

        // 2. Long blobs = printed lines; fit y = a*x^2 + b*x + c through each.
        val found = findLines(ink, w, h)
        val widest = found.maxOfOrNull { it.x1 - it.x0 } ?: 0
        // Only (nearly) whole lines: short pieces bend the model the wrong way.
        val lines = found.filter { it.x1 - it.x0 >= 0.5f * widest }
        if (lines.size < MIN_LINES) return gray
        // A straight, level page needs no change; moving pixels would only blur it a little.
        // Bend = how far the middle of a line's curve is from the straight line joining its ends.
        val bends = lines.map { abs(it.a) * (it.x1 - it.x0) * (it.x1 - it.x0) / 4f }.sorted()
        val lineHeight = lines.map { it.thickness }.sorted()[lines.size / 2]
        // How far each line climbs or falls from its start to its end. A phone that is not held
        // flat above the page makes the lines spread like a fan, and then the reader cuts them up.
        val rises = lines.map { abs(it.at(it.x1.toFloat()) - it.at(it.x0.toFloat())) }.sorted()
        lastInfo = "lines=${lines.size} bend=${bends[bends.size / 2]} rise=${rises[rises.size * 3 / 4]} lineHeight=$lineHeight"
        if (bends[bends.size / 2] < 0.15f * lineHeight && rises[rises.size * 3 / 4] < 0.4f * lineHeight) return gray
        // Every line is made straight at the height it has at the page's left text edge.
        val refX = lines.map { it.x0 }.sorted()[lines.size / 2].toFloat()

        // 3. Up/down shift for each column, smooth over the page height.
        val shift = FloatArray(w * h)
        val ys = FloatArray(lines.size)
        val ds = FloatArray(lines.size)
        for (c in 0 until w) {
            var n = 0
            for (line in lines) {
                val y = line.beyond(c.toFloat())
                ys[n] = y
                ds[n] = y - line.beyond(refX)
                n++
            }
            // With few lines a curve would swing wildly above and below them; a straight fit is safe.
            val q = if (n >= MANY_LINES) fit(ys, ds, n) else fitStraight(ys, ds, n)
            for (y in 0 until h) {
                val v = q[0] * y * y + q[1] * y + q[2]
                shift[y * w + c] = v.coerceIn(-0.1f * h, 0.1f * h)
            }
        }
        val smooth = blur(shift, w, h, 4f)

        // 4. Move every pixel back.
        val out = IntArray(width * height)
        for (y in 0 until height) {
            val sy = y.toFloat() / SCALE
            for (x in 0 until width) {
                val d = sample(smooth, w, h, x.toFloat() / SCALE, sy) * SCALE
                out[y * width + x] = sampleInt(gray, width, height, x, y + d)
            }
        }
        return out
    }

    private class Curve(val x0: Int, val x1: Int, val thickness: Int, val a: Float, val b: Float, val c: Float) {
        fun at(x: Float) = a * x * x + b * x + c

        /** Outside the printed part the line goes on straight, with the slope it has overall. */
        fun beyond(x: Float): Float {
            val end = x.coerceIn(x0.toFloat(), x1.toFloat())
            val slope = (at(x1.toFloat()) - at(x0.toFloat())) / max(1, x1 - x0)
            return at(end) + slope * (x - end)
        }
    }

    private fun findLines(ink: BooleanArray, w: Int, h: Int): List<Curve> {
        val label = IntArray(w * h)
        val stack = IntArray(w * h)
        val curves = mutableListOf<Curve>()
        var next = 0
        for (start in ink.indices) {
            if (!ink[start] || label[start] != 0) continue
            next++
            var top = 0
            stack[top++] = start
            label[start] = next
            var minX = w; var maxX = 0; var minY = h; var maxY = 0
            val pixels = ArrayList<Int>()
            while (top > 0) {
                val p = stack[--top]
                pixels += p
                val x = p % w
                val y = p / w
                minX = min(minX, x); maxX = max(maxX, x); minY = min(minY, y); maxY = max(maxY, y)
                if (x > 0 && ink[p - 1] && label[p - 1] == 0) { label[p - 1] = next; stack[top++] = p - 1 }
                if (x < w - 1 && ink[p + 1] && label[p + 1] == 0) { label[p + 1] = next; stack[top++] = p + 1 }
                if (y > 0 && ink[p - w] && label[p - w] == 0) { label[p - w] = next; stack[top++] = p - w }
                if (y < h - 1 && ink[p + w] && label[p + w] == 0) { label[p + w] = next; stack[top++] = p + w }
            }
            if (maxX - minX < 0.2f * w || maxY - minY > 0.08f * h) continue
            // Middle of the blob in each column.
            val bw = maxX - minX + 1
            val sumY = FloatArray(bw)
            val cnt = IntArray(bw)
            for (p in pixels) {
                val i = p % w - minX
                sumY[i] += (p / w).toFloat()
                cnt[i]++
            }
            val xs = FloatArray(bw)
            val my = FloatArray(bw)
            var n = 0
            for (i in 0 until bw) if (cnt[i] > 0) {
                xs[n] = (i + minX).toFloat()
                my[n] = sumY[i] / cnt[i]
                n++
            }
            if (n < 10) continue
            val q = fit(xs, my, n)
            curves += Curve(minX, maxX, max(1, (pixels.size / bw)), q[0], q[1], q[2])
        }
        return curves
    }

    /** Least-squares straight line, in the same form as [fit]. */
    private fun fitStraight(xs: FloatArray, ys: FloatArray, n: Int): FloatArray {
        val mx = xs.take(n).average().toFloat()
        val my = ys.take(n).average().toFloat()
        var sxy = 0f
        var sxx = 0f
        for (i in 0 until n) {
            sxy += (xs[i] - mx) * (ys[i] - my)
            sxx += (xs[i] - mx) * (xs[i] - mx)
        }
        val b = if (sxx > 0f) sxy / sxx else 0f
        return floatArrayOf(0f, b, my - b * mx)
    }

    /** Least-squares parabola through n points; returns a, b, c of a*x^2 + b*x + c. */
    private fun fit(xs: FloatArray, ys: FloatArray, n: Int): FloatArray {
        // Centre x for a well-behaved solve, then convert back.
        var mx = 0.0
        for (i in 0 until n) mx += xs[i]
        mx /= n
        var s0 = 0.0; var s1 = 0.0; var s2 = 0.0; var s3 = 0.0; var s4 = 0.0
        var t0 = 0.0; var t1 = 0.0; var t2 = 0.0
        for (i in 0 until n) {
            val x = xs[i] - mx
            val y = ys[i].toDouble()
            val x2 = x * x
            s0 += 1.0; s1 += x; s2 += x2; s3 += x2 * x; s4 += x2 * x2
            t0 += y; t1 += x * y; t2 += x2 * y
        }
        // Solve [s4 s3 s2; s3 s2 s1; s2 s1 s0] [A B C] = [t2 t1 t0]
        val m = arrayOf(
            doubleArrayOf(s4, s3, s2, t2),
            doubleArrayOf(s3, s2, s1, t1),
            doubleArrayOf(s2, s1, s0, t0),
        )
        for (col in 0 until 3) {
            var pivot = col
            for (r in col + 1 until 3) if (abs(m[r][col]) > abs(m[pivot][col])) pivot = r
            val tmp = m[col]; m[col] = m[pivot]; m[pivot] = tmp
            if (abs(m[col][col]) < 1e-12) return floatArrayOf(0f, 0f, (t0 / s0).toFloat())
            for (r in 0 until 3) if (r != col) {
                val f = m[r][col] / m[col][col]
                for (c in col until 4) m[r][c] -= f * m[col][c]
            }
        }
        val a = m[0][3] / m[0][0]
        val b = m[1][3] / m[1][1]
        val c = m[2][3] / m[2][2]
        // y = a(x-mx)^2 + b(x-mx) + c
        return floatArrayOf(a.toFloat(), (b - 2 * a * mx).toFloat(), (a * mx * mx - b * mx + c).toFloat())
    }

    private fun dilateRows(src: BooleanArray, w: Int, h: Int, k: Int) = runFilter(src, w, h, k, dilate = true)
    private fun erodeRows(src: BooleanArray, w: Int, h: Int, k: Int) = runFilter(src, w, h, k, dilate = false)

    /** Sideways dilate or erode with a window of k pixels. */
    private fun runFilter(src: BooleanArray, w: Int, h: Int, k: Int, dilate: Boolean): BooleanArray {
        val out = BooleanArray(src.size)
        val half = k / 2
        for (y in 0 until h) {
            val row = y * w
            var count = 0
            // window [x - half, x + half]
            for (x in 0 until min(half, w)) if (src[row + x]) count++
            for (x in 0 until w) {
                val add = x + half
                if (add < w && src[row + add]) count++
                val remove = x - half - 1
                if (remove >= 0 && src[row + remove]) count--
                val size = min(w - 1, x + half) - max(0, x - half) + 1
                out[row + x] = if (dilate) count > 0 else count == size
            }
        }
        return out
    }

    private fun blur(src: FloatArray, w: Int, h: Int, sigma: Float): FloatArray {
        val r = (sigma * 3).toInt()
        val kernel = FloatArray(2 * r + 1) { exp(-((it - r) * (it - r)) / (2 * sigma * sigma)) }
        val tmp = FloatArray(src.size)
        val out = FloatArray(src.size)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0f; var ws = 0f
            for (i in -r..r) {
                val xx = x + i
                if (xx < 0 || xx >= w) continue
                s += src[y * w + xx] * kernel[i + r]; ws += kernel[i + r]
            }
            tmp[y * w + x] = s / ws
        }
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0f; var ws = 0f
            for (i in -r..r) {
                val yy = y + i
                if (yy < 0 || yy >= h) continue
                s += tmp[yy * w + x] * kernel[i + r]; ws += kernel[i + r]
            }
            out[y * w + x] = s / ws
        }
        return out
    }

    private fun sample(a: FloatArray, w: Int, h: Int, x: Float, y: Float): Float {
        val x0 = x.toInt().coerceIn(0, w - 1)
        val y0 = y.toInt().coerceIn(0, h - 1)
        val x1 = min(x0 + 1, w - 1)
        val y1 = min(y0 + 1, h - 1)
        val fx = (x - x0).coerceIn(0f, 1f)
        val fy = (y - y0).coerceIn(0f, 1f)
        val top = a[y0 * w + x0] * (1 - fx) + a[y0 * w + x1] * fx
        val bottom = a[y1 * w + x0] * (1 - fx) + a[y1 * w + x1] * fx
        return top * (1 - fy) + bottom * fy
    }

    private fun sampleInt(a: IntArray, w: Int, h: Int, x: Int, y: Float): Int {
        val yc = y.coerceIn(0f, (h - 1).toFloat())
        val y0 = yc.toInt()
        val y1 = min(y0 + 1, h - 1)
        val f = yc - y0
        return (a[y0 * w + x] * (1 - f) + a[y1 * w + x] * f).toInt()
    }
}
