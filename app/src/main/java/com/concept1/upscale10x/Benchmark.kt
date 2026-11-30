package com.concept1.upscale10x

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class BenchResult(
    val modelId: String,
    val backendId: String,
    val ok: Boolean,
    val ms: Long,
    val outW: Int = 0,
    val outH: Int = 0,
    val error: String? = null
)

/**
 * Runs EVERY discovered model on EVERY available backend (Snapdragon: QNN NPU /
 * NNAPI / Adreno GPU / CPU; Exynos 2100/2400: Mali-Xclipse GPU / NNAPI NPU / CPU),
 * ordered by the SoC tuning profile. Each successful result is saved to
 * Pictures/Upscale10x/<model>__<backend>__<target>x.jpg
 */
suspend fun runBenchmark(
    ctx: Context,
    src: Bitmap,
    target: Double,
    profile: TuningProfile,
    onResult: (BenchResult) -> Unit
): List<BenchResult> = withContext(Dispatchers.IO) {
    val results = mutableListOf<BenchResult>()
    val backends = Backends.all(profile)
    val models = ModelStore.discovered(ctx)

    for (model in models) {
        if (model.builtIn != null) {
            val r = runBuiltIn(ctx, model, src, target)
            results += r
            onResult(r)
            continue
        }
        val file = ModelStore.ensure(ctx, model)
        if (file == null) {
            for (b in backends) {
                val r = BenchResult(model.id, b.id, false, 0, 0, 0, "model file missing — use 'Download models'")
                results += r
                onResult(r)
            }
            continue
        }
        for (b in backends) {
            val t0 = SystemClock.elapsedRealtime()
            try {
                val out = Pipeline.run(file, src, model, b, profile, target)
                val ms = SystemClock.elapsedRealtime() - t0
                ImageUtils.saveToPictures(ctx, out, "${model.id}__${b.id}__${target}x")
                val r = BenchResult(model.id, b.id, true, ms, out.width, out.height, null)
                Logger.i("bench", "OK ${model.id} / ${b.id} ${ms}ms ${out.width}x${out.height}")
                results += r
                onResult(r)
            } catch (e: Throwable) {
                Logger.e("bench", "FAIL ${model.id} / ${b.id}", e)
                val r = BenchResult(
                    model.id, b.id, false,
                    SystemClock.elapsedRealtime() - t0, 0, 0,
                    (e.message ?: e.javaClass.simpleName).take(160)
                )
                results += r
                onResult(r)
            }
        }
    }
    results
}

private fun runBuiltIn(ctx: Context, model: SrModel, src: Bitmap, target: Double): BenchResult {
    val t0 = SystemClock.elapsedRealtime()
    return try {
        val w = (src.width * target).toInt()
        val h = (src.height * target).toInt()
        val out = when (model.builtIn) {
            BuiltIn.LANCZOS_GPU -> GpuLanczos.upscale(src, w, h)
            BuiltIn.LANCZOS_CPU -> ImageUtils.resizeLanczos(src, w, h)
            null -> throw IllegalStateException("not built-in")
        }
        val ms = SystemClock.elapsedRealtime() - t0
        ImageUtils.saveToPictures(ctx, out, "${model.id}__builtin__${target}x")
        BenchResult(model.id, "builtin-${model.builtIn}", true, ms, out.width, out.height, null)
    } catch (e: Throwable) {
        BenchResult(model.id, "builtin-${model.builtIn}", false, SystemClock.elapsedRealtime() - t0, 0, 0,
            (e.message ?: e.javaClass.simpleName).take(160))
    }
}
