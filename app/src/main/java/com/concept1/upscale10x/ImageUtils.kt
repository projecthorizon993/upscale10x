package com.concept1.upscale10x

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.PI

object ImageUtils {

    fun limitMaxDim(src: Bitmap, maxDim: Int): Bitmap {
        val m = maxOf(src.width, src.height)
        if (m <= maxDim) return src
        val f = maxDim.toDouble() / m
        return resizeLanczos(src, (src.width * f).roundToInt(), (src.height * f).roundToInt())
    }

    /** Separable Lanczos-3 resize (CPU). Works for up- and downscale. */
    fun resizeLanczos(src: Bitmap, dstW: Int, dstH: Int): Bitmap {
        if (src.width == dstW && src.height == dstH) return src
        val a = 3.0
        val sw = src.width
        val sh = src.height

        // horizontal pass: src (sw x sh) -> tmp (dstW x sh)
        val srcPx = IntArray(sw * sh)
        src.getPixels(srcPx, 0, sw, 0, 0, sw, sh)
        val tmp = FloatArray(dstW * sh * 3)
        val xWeights = Array(dstW) { FloatArray(0) }
        val xIdx = Array(dstW) { IntArray(0) }
        buildWeights(sw, dstW, a) { d, idx, w -> xIdx[d] = idx; xWeights[d] = w }
        for (y in 0 until sh) {
            for (d in 0 until dstW) {
                var r = 0f; var g = 0f; var b = 0f; var ws = 0f
                for (k in xIdx[d].indices) {
                    val p = srcPx[y * sw + xIdx[d][k]]
                    val w = xWeights[d][k]
                    r += ((p shr 16) and 0xFF) * w
                    g += ((p shr 8) and 0xFF) * w
                    b += (p and 0xFF) * w
                    ws += w
                }
                val o = (y * dstW + d) * 3
                tmp[o] = r / ws; tmp[o + 1] = g / ws; tmp[o + 2] = b / ws
            }
        }

        // vertical pass: tmp (dstW x sh) -> out (dstW x dstH)
        val out = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
        val outPx = IntArray(dstW * dstH)
        val yWeights = Array(dstH) { FloatArray(0) }
        val yIdx = Array(dstH) { IntArray(0) }
        buildWeights(sh, dstH, a) { d, idx, w -> yIdx[d] = idx; yWeights[d] = w }
        for (d in 0 until dstH) {
            for (x in 0 until dstW) {
                var r = 0f; var g = 0f; var b = 0f; var ws = 0f
                for (k in yIdx[d].indices) {
                    val o = (yIdx[d][k] * dstW + x) * 3
                    val w = yWeights[d][k]
                    r += tmp[o] * w; g += tmp[o + 1] * w; b += tmp[o + 2] * w
                    ws += w
                }
                outPx[d * dstW + x] = (0xFF shl 24) or
                    (r / ws).toInt().coerceIn(0, 255) shl 16 or
                    (g / ws).toInt().coerceIn(0, 255) shl 8 or
                    (b / ws).toInt().coerceIn(0, 255)
            }
        }
        out.setPixels(outPx, 0, dstW, 0, 0, dstW, dstH)
        return out
    }

    private fun buildWeights(srcLen: Int, dstLen: Int, a: Double, emit: (Int, IntArray, FloatArray) -> Unit) {
        val s = srcLen.toDouble() / dstLen
        val radius = ceil(a * max(1.0, s)).toInt()
        for (d in 0 until dstLen) {
            val c = (d + 0.5) * s - 0.5
            val from = max(0, floor(c - radius).toInt())
            val to = min(srcLen - 1, ceil(c + radius).toInt())
            val idx = IntArray(to - from + 1)
            val w = FloatArray(to - from + 1)
            var ws = 0.0
            for (i in from..to) {
                val x = (i - c) / max(1.0, s)
                val lw = if (x == 0.0) 1.0 else if (x <= -a || x >= a) 0.0 else {
                    val px = PI * x
                    a * sin(px) * sin(px / a) / (px * px)
                }
                idx[i - from] = i
                w[i - from] = lw.toFloat()
                ws += lw
            }
            if (ws != 0.0) for (k in w.indices) w[k] = (w[k] / ws).toFloat()
            emit(d, idx, w)
        }
    }

    fun hConcat(bitmaps: List<Bitmap>): Bitmap {
        val h = bitmaps[0].height
        val w = bitmaps.sumOf { it.width }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        var x = 0
        for (b in bitmaps) {
            c.drawBitmap(b, x.toFloat(), 0f, null)
            x += b.width
        }
        return out
    }

    /** Synthetic test image: gradient + shapes + noise (fine detail). */
    fun testBitmap(size: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint()
        for (y in 0 until size) {
            p.color = Color.rgb((255.0 * y / size).toInt(), 128, (255 - 255.0 * y / size).toInt())
            c.drawLine(0f, y.toFloat(), size.toFloat(), y.toFloat(), p)
        }
        p.style = Paint.Style.FILL
        p.color = Color.RED
        c.drawCircle(size * 0.3f, size * 0.3f, size * 0.15f, p)
        p.color = Color.BLUE
        c.drawCircle(size * 0.7f, size * 0.7f, size * 0.2f, p)
        val rnd = java.util.Random(42)
        for (i in 0 until size * size / 10) {
            bmp.setPixel(rnd.nextInt(size), rnd.nextInt(size), Color.rgb(rnd.nextInt(256), rnd.nextInt(256), rnd.nextInt(256)))
        }
        return bmp
    }

    /** Save a text file (e.g. the log) to Documents/Upscale10x via MediaStore. */
    fun saveText(ctx: Context, text: String, name: String): Uri? {
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Files.FileColumns.DISPLAY_NAME, name)
                put(MediaStore.Files.FileColumns.MIME_TYPE, "text/plain")
                put(MediaStore.Files.FileColumns.RELATIVE_PATH, "Documents/Upscale10x")
                put(MediaStore.Files.FileColumns.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), cv) ?: return null
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
            cv.clear()
            cv.put(MediaStore.Files.FileColumns.IS_PENDING, 0)
            ctx.contentResolver.update(uri, cv, null, null)
            return uri
        }
        return null
    }

    fun saveToPictures(ctx: Context, bmp: Bitmap, baseName: String): Uri? {
        val name = baseName + ".jpg"
        return if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Upscale10x")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return null
            ctx.contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            cv.clear()
            cv.put(MediaStore.Images.Media.IS_PENDING, 0)
            ctx.contentResolver.update(uri, cv, null, null)
            uri
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Upscale10x").apply { mkdirs() }
            val f = File(dir, name)
            FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), null, null)
            Uri.fromFile(f)
        }
    }
}
