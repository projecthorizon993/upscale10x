package com.concept1.upscale10x

import android.graphics.Bitmap
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Tiled TFLite inference for one SR model on one backend (NPU/GPU/CPU).
 * Tiles overlap and are blended with a linear ramp to hide seams.
 */
class TfliteRunner(
    file: File,
    private val model: SrModel,
    backend: Backend,
    profile: TuningProfile
) : Closeable {

    private val interpreter: org.tensorflow.lite.Interpreter
    private val tileIn: Int
    private val scale: Int

    init {
        val opts = org.tensorflow.lite.Interpreter.Options().apply { backend.configure(this, profile) }
        interpreter = org.tensorflow.lite.Interpreter(file, opts)
        val inShape = interpreter.getInputTensor(0).shape()
        val dynamic = inShape.size == 4 && inShape[1] <= 0
        tileIn = if (!dynamic) inShape[1] else profile.tile
        if (dynamic) {
            interpreter.resizeInput(0, intArrayOf(1, tileIn, tileIn, 3))
            interpreter.allocateTensors()
        }
        val outShape = interpreter.getOutputTensor(0).shape()
        scale = if (!dynamic && outShape.size == 4 && outShape[1] > 0) {
            outShape[1] / inShape[1]
        } else {
            model.scale
        }
        Logger.i("tflite", "model=${model.id} backend=${backend.id} in=$inShape out=$outShape tile=$tileIn scale=$scale norm=${model.norm}")
    }

    override fun close() = interpreter.close()

    fun upscale(src: Bitmap): Bitmap {
        // Model needs at least tileIn x tileIn input; pre-scale tiny images up.
        val pre = if (src.width < tileIn || src.height < tileIn) {
            ImageUtils.resizeLanczos(src, maxOf(src.width, tileIn), maxOf(src.height, tileIn))
        } else src

        val outW = pre.width * scale
        val outH = pre.height * scale
        val accum = FloatArray(outW * outH * 3)
        val wsum = FloatArray(outW * outH)

        val overlap = (tileIn / 8).coerceAtLeast(4)
        val step = (tileIn - 2 * overlap).coerceAtLeast(1)
        val xs = tileStarts(pre.width, tileIn, step)
        val ys = tileStarts(pre.height, tileIn, step)

        val oTile = tileIn * scale
        val ovOut = overlap * scale
        val inBuf = ByteBuffer.allocateDirect(tileIn * tileIn * 3 * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        val outBuf = ByteBuffer.allocateDirect(oTile * oTile * 3 * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        val inFloats = FloatArray(tileIn * tileIn * 3)
        val outFloats = FloatArray(oTile * oTile * 3)
        val tilePixels = IntArray(tileIn * tileIn)

        for (y0 in ys) {
            for (x0 in xs) {
                pre.getPixels(tilePixels, 0, tileIn, x0, y0, tileIn, tileIn)
                var k = 0
                for (p in tilePixels) {
                    val r = (p shr 16) and 0xFF
                    val g = (p shr 8) and 0xFF
                    val b = p and 0xFF
                    when (model.norm) {
                        Norm.DIV255 -> {
                            inFloats[k++] = r / 255f; inFloats[k++] = g / 255f; inFloats[k++] = b / 255f
                        }
                        Norm.RAW -> {
                            inFloats[k++] = r.toFloat(); inFloats[k++] = g.toFloat(); inFloats[k++] = b.toFloat()
                        }
                        Norm.MINUS1_1 -> {
                            inFloats[k++] = r / 127.5f - 1f
                            inFloats[k++] = g / 127.5f - 1f
                            inFloats[k++] = b / 127.5f - 1f
                        }
                    }
                }
                inBuf.position(0); inBuf.limit(inBuf.capacity()); inBuf.put(inFloats)
                outBuf.position(0); outBuf.limit(outBuf.capacity())
                interpreter.run(inBuf, outBuf)
                outBuf.position(0); outBuf.get(outFloats)

                for (ty in 0 until oTile) {
                    val gy = y0 * scale + ty
                    if (gy >= outH) continue
                    val wy = weight(ty, oTile, ovOut)
                    for (tx in 0 until oTile) {
                        val gx = x0 * scale + tx
                        if (gx >= outW) continue
                        val w = wy * weight(tx, oTile, ovOut)
                        val si = (ty * oTile + tx) * 3
                        val di = (gy * outW + gx) * 3
                        accum[di] += to255(outFloats[si]) * w
                        accum[di + 1] += to255(outFloats[si + 1]) * w
                        accum[di + 2] += to255(outFloats[si + 2]) * w
                        wsum[gy * outW + gx] += w
                    }
                }
            }
        }

        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val px = IntArray(outW * outH)
        for (i in px.indices) {
            val w = wsum[i].let { if (it <= 0f) 1f else it }
            val r = (accum[i * 3] / w).toInt().coerceIn(0, 255)
            val g = (accum[i * 3 + 1] / w).toInt().coerceIn(0, 255)
            val b = (accum[i * 3 + 2] / w).toInt().coerceIn(0, 255)
            px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        out.setPixels(px, 0, outW, 0, 0, outW, outH)
        if (pre !== src) pre.recycle()
        return out
    }

    private fun to255(v: Float): Float = when (model.norm) {
        Norm.DIV255 -> v * 255f
        Norm.RAW -> v
        Norm.MINUS1_1 -> (v + 1f) * 127.5f
    }

    private fun weight(i: Int, len: Int, ov: Int): Float {
        val d = minOf(i, len - 1 - i)
        return if (d >= ov) 1f else (d + 1).toFloat() / (ov + 1)
    }

    private fun tileStarts(size: Int, tile: Int, step: Int): List<Int> {
        if (size <= tile) return listOf(0)
        val r = ArrayList<Int>()
        var s = 0
        while (s + tile < size) {
            r.add(s)
            s += step
        }
        r.add(size - tile)
        return r.distinct()
    }
}
