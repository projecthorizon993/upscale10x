package com.concept1.upscale10x

import android.graphics.Bitmap
import android.graphics.Canvas
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Multi-frame fusion — the same trick behind Samsung's multi-frame Super Resolution:
 * burst frames of the same 3x telephoto shot are aligned to the first frame
 * (integer-shift SAD search on a downscaled grayscale copy) and merged with a
 * per-pixel trimmed mean, cutting noise to ~sigma/sqrt(N) *before* the SR upscale,
 * which noticeably improves the final 10x result.
 */
object FrameFusion {

    private class Gray(val w: Int, val h: Int, val px: FloatArray)

    fun fuse(frames: List<Bitmap>, maxFrames: Int = 12, workCap: Int = 1024, maxShift: Int = 8): Bitmap {
        require(frames.isNotEmpty()) { "no frames" }
        if (frames.size == 1) return frames[0]
        val picked = frames.take(maxFrames)

        // normalize all frames to a common working size
        val scaled = picked.map { ImageUtils.limitMaxDim(it, workCap) }
        val w = scaled.minOf { it.width }
        val h = scaled.minOf { it.height }
        val crop = scaled.map {
            Bitmap.createBitmap(it, (it.width - w) / 2, (it.height - h) / 2, w, h)
        }

        // align each frame to frame 0 via shift search on 1/4-scale grayscale
        val ref = gray(crop[0], 4)
        val aligned = ArrayList<Bitmap>(crop.size)
        aligned.add(crop[0])
        for (i in 1 until crop.size) {
            val g = gray(crop[i], 4)
            var best = Long.MAX_VALUE
            var bx = 0
            var by = 0
            val r = max(1, maxShift / 4)
            for (dy in -r..r) {
                for (dx in -r..r) {
                    val s = sad(ref, g, dx, dy)
                    if (s < best) {
                        best = s
                        bx = dx
                        by = dy
                    }
                }
            }
            val fx = bx * 4
            val fy = by * 4
            if (fx == 0 && fy == 0) {
                aligned.add(crop[i])
            } else {
                val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                Canvas(b).drawBitmap(crop[i], -fx.toFloat(), -fy.toFloat(), null)
                aligned.add(b)
            }
        }

        // per-pixel trimmed mean across frames (reject samples beyond 2 sigma)
        val n = aligned.size
        val pix = Array(n) { IntArray(w * h) }
        for (i in 0 until n) aligned[i].getPixels(pix[i], 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        for (i in 0 until w * h) {
            var sr = 0.0; var sg = 0.0; var sb = 0.0
            for (f in 0 until n) {
                val p = pix[f][i]
                sr += (p shr 16) and 0xFF
                sg += (p shr 8) and 0xFF
                sb += p and 0xFF
            }
            val mr = sr / n; val mg = sg / n; val mb = sb / n
            var vr = 0.0; var vg = 0.0; var vb = 0.0
            for (f in 0 until n) {
                val p = pix[f][i]
                val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
                vr += (r - mr) * (r - mr); vg += (g - mg) * (g - mg); vb += (b - mb) * (b - mb)
            }
            val tr = 2.0 * sqrt(vr / n) + 1.0
            val tg = 2.0 * sqrt(vg / n) + 1.0
            val tb = 2.0 * sqrt(vb / n) + 1.0
            var ar = 0.0; var ag = 0.0; var ab = 0.0; var cnt = 0.0
            for (f in 0 until n) {
                val p = pix[f][i]
                val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
                if (abs(r - mr) <= tr && abs(g - mg) <= tg && abs(b - mb) <= tb) {
                    ar += r; ag += g; ab += b; cnt += 1.0
                }
            }
            if (cnt == 0.0) {
                ar = mr; ag = mg; ab = mb; cnt = 1.0
            }
            out[i] = (0xFF shl 24) or
                ((ar / cnt).toInt().coerceIn(0, 255) shl 16) or
                ((ag / cnt).toInt().coerceIn(0, 255) shl 8) or
                (ab / cnt).toInt().coerceIn(0, 255)
        }
        val fused = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        fused.setPixels(out, 0, w, 0, 0, w, h)

        // trim the border where shifted frames had no data
        val m = maxShift + 2
        return if (w > 2 * m && h > 2 * m) Bitmap.createBitmap(fused, m, m, w - 2 * m, h - 2 * m) else fused
    }

    private fun gray(src: Bitmap, f: Int): Gray {
        val w = src.width / f
        val h = src.height / f
        val g = FloatArray(w * h)
        val px = IntArray(src.width * src.height)
        src.getPixels(px, 0, src.width, 0, 0, src.width, src.height)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val p = px[(y * f) * src.width + x * f]
                g[y * w + x] = 0.299f * ((p shr 16) and 0xFF) +
                    0.587f * ((p shr 8) and 0xFF) + 0.114f * (p and 0xFF)
            }
        }
        return Gray(w, h, g)
    }

    /** Sum of absolute differences: ref(x,y) vs shifted(x+dx, y+dy). */
    private fun sad(a: Gray, b: Gray, dx: Int, dy: Int): Long {
        var sum = 0L
        for (y in 0 until a.h) {
            val sy = y + dy
            if (sy < 0 || sy >= b.h) continue
            for (x in 0 until a.w) {
                val sx = x + dx
                if (sx < 0 || sx >= b.w) continue
                sum += abs(a.px[y * a.w + x] - b.px[sy * b.w + sx]).toLong()
            }
        }
        return sum
    }
}
