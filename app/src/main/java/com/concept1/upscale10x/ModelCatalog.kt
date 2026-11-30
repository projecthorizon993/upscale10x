package com.concept1.upscale10x

enum class Norm { DIV255, RAW, MINUS1_1 }
enum class BuiltIn { LANCZOS_GPU, LANCZOS_CPU }

/**
 * One super-resolution model. TFLite SR models have a fixed integer upscale factor
 * (scale); the pipeline chains stages and finishes with a Lanczos resize to hit the
 * exact target (10x, or 10/3x for 3x-telephoto shots). [url] entries are downloaded
 * on demand by ModelStore / tools/fetch_models.py; files dropped into the app's
 * "models" dir (or fetched by the script onto the device) are auto-discovered.
 */
data class SrModel(
    val id: String,
    val name: String,
    val scale: Int,
    val norm: Norm = Norm.DIV255,
    val url: String? = null,
    val builtIn: BuiltIn? = null,
    val note: String = ""
)

object ModelCatalog {
    val all: List<SrModel> = listOf(
        // --- AI models (optional downloads, scale detected from tensor shapes if unknown) ---
        SrModel("realesrgan-x4", "Real-ESRGAN x4 (general photos)", 4,
            url = "https://example.invalid/realesrgan-x4.tflite",
            note = "get via tools/fetch_models.py (qai-hub or your own conversion)"),
        SrModel("realesrgan-anime-x4", "Real-ESRGAN-anime x4", 4,
            url = "https://example.invalid/realesrgan-anime-x4.tflite",
            note = "tools/fetch_models.py"),
        SrModel("esrgan-rrdb-x4", "ESRGAN-RRDB x4", 4,
            url = "https://example.invalid/esrgan-x4.tflite", note = "tools/fetch_models.py"),
        SrModel("edsr-x4", "EDSR x4", 4,
            url = "https://example.invalid/edsr-x4.tflite", note = "tools/fetch_models.py"),
        SrModel("srcnn-x4", "SRCNN x4", 4,
            url = "https://example.invalid/srcnn-x4.tflite", note = "tools/fetch_models.py"),
        SrModel("lapsrn-x8", "LapSRN x8", 8,
            url = "https://example.invalid/lapsrn-x8.tflite", note = "tools/fetch_models.py"),
        SrModel("bsrgan-x4", "BSRGAN x4", 4,
            url = "https://example.invalid/bsrgan-x4.tflite", note = "tools/fetch_models.py"),
        SrModel("swinir-light-x4", "SwinIR-light x4", 4,
            url = "https://example.invalid/swinir-light-x4.tflite", note = "tools/fetch_models.py"),
        SrModel("espcn-x4", "ESPCN x4", 4,
            url = "https://example.invalid/espcn-x4.tflite", note = "tools/fetch_models.py"),

        // --- Always-available built-ins (no download needed) ---
        SrModel("lanczos-gpu", "Lanczos-3 xN — GLES shader on Adreno/Mali/Xclipse GPU", 1,
            builtIn = BuiltIn.LANCZOS_GPU, note = "pure GPU path, always available"),
        SrModel("lanczos-cpu", "Lanczos-3 xN — CPU", 1,
            builtIn = BuiltIn.LANCZOS_CPU, note = "baseline")
    )
}
