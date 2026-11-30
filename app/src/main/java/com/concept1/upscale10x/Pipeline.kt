package com.concept1.upscale10x

import android.graphics.Bitmap
import java.io.File
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

sealed interface Step
data object ModelStep : Step
data class ResizeStep(val factor: Double) : Step

/**
 * Builds and runs the upscale pipeline.
 *
 * Two target modes:
 *  - MODE_10X            = 10.0      (full 10x upscale)
 *  - MODE_TELE3X_TO_10X  = 10/3      (a 3x telephoto shot upscaled to 10x framing/detail)
 *
 * TFLite SR models only do fixed integer scales, so a model is chained
 * floor(log_scale(target)) times and the remainder is a Lanczos resize.
 */
object Pipeline {

    const val MODE_10X = 10.0
    val MODE_TELE3X_TO_10X: Double = 10.0 / 3.0

    fun planFor(scale: Int, target: Double, maxChainScale: Double = 16.0): List<Step> {
        if (scale.toDouble() >= target) return listOf(ModelStep) // one SR pass overshoots, then resize down
        val full = floor(ln(target) / ln(scale.toDouble())).toInt().coerceAtLeast(1)
        val steps = mutableListOf<Step>()
        repeat(full) { steps.add(ModelStep) }
        val produced = scale.toDouble().pow(full)
        val rem = target / produced
        if (rem > 1.0001) {
            // a second SR stage only pays off when the remainder is big; small remainders
            // (<=1.5x) are cheaper and sharper as a Lanczos resize than a full extra pass
            if (produced * scale <= maxChainScale && rem >= 1.5) steps.add(ModelStep)
            else steps.add(ResizeStep(rem))
        }
        return steps
    }

    fun run(
        file: File,
        src: Bitmap,
        model: SrModel,
        backend: Backend,
        profile: TuningProfile,
        target: Double
    ): Bitmap {
        var cur = ImageUtils.limitMaxDim(src, profile.maxInputDim)
        val outW = (src.width * target).roundToInt().coerceAtMost(profile.maxOutputDim)
        val outH = (src.height * target).roundToInt().coerceAtMost(profile.maxOutputDim)

        for (step in planFor(model.scale, target)) {
            cur = when (step) {
                ModelStep -> applyModelStage(file, model, backend, profile, cur)
                is ResizeStep -> ImageUtils.resizeLanczos(
                    cur,
                    (cur.width * step.factor).roundToInt(),
                    (cur.height * step.factor).roundToInt()
                )
            }
        }
        if (cur.width != outW || cur.height != outH) {
            cur = ImageUtils.resizeLanczos(cur, outW, outH)
        }
        return cur
    }

    /** One SR stage, split into vertical strips so intermediates never exceed the profile cap. */
    private fun applyModelStage(
        file: File,
        model: SrModel,
        backend: Backend,
        profile: TuningProfile,
        src: Bitmap
    ): Bitmap {
        val scale = model.scale
        val maxStripIn = (profile.maxIntermediateDim / scale).coerceAtLeast(64)
        if (src.width <= maxStripIn) {
            return TfliteRunner(file, model, backend, profile).use { it.upscale(src) }
        }
        val strips = ArrayList<Bitmap>()
        TfliteRunner(file, model, backend, profile).use { r ->
            var x = 0
            while (x < src.width) {
                val w = minOf(maxStripIn, src.width - x)
                strips += r.upscale(Bitmap.createBitmap(src, x, 0, w, src.height))
                x += w
            }
        }
        return ImageUtils.hConcat(strips)
    }
}
