package com.concept1.upscale10x

import android.os.Build

enum class SocVendor { SNAPDRAGON, EXYNOS, OTHER }

enum class ExynosChip { EXYNOS_2100, EXYNOS_2200, EXYNOS_2400, EXYNOS_OTHER, NONE }

/**
 * Per-SoC tuning. Exynos 2100 (Mali-G78 MP14, weak NPU) and Exynos 2400
 * (Xclipse 940 RDNA3 GPU, ~3.8x faster NPU) need opposite backend priorities.
 */
data class TuningProfile(
    val name: String,
    val backendOrder: List<String>, // backend ids, most-preferred first
    val tile: Int,                  // input tile fed to dynamic-shape SR models
    val cpuThreads: Int,
    val gpuAllowFp16: Boolean,      // GpuDelegate precision loss (fp16)
    val maxInputDim: Int,
    val maxIntermediateDim: Int,
    val maxOutputDim: Int
)

object SoC {
    private fun sysProp(name: String): String = try {
        val cls = Class.forName("android.os.SystemProperties")
        val m = cls.getMethod("get", String::class.java)
        (m.invoke(null, name) as? String).orEmpty()
    } catch (e: Throwable) {
        ""
    }

    private fun haystack(): String = listOf(
        Build.HARDWARE, Build.BOARD, Build.DEVICE, Build.PRODUCT, Build.MODEL,
        sysProp("ro.board.platform"), sysProp("ro.hardware"), sysProp("ro.chip.name"),
        sysProp("ro.chipname"), sysProp("ro.hardware.chipname"), sysProp("ro.board.chipname"),
        sysProp("ro.soc.model"), sysProp("ro.exynos.model")
    ).joinToString(" ").lowercase()

    val vendor: SocVendor by lazy {
        val hay = haystack()
        when {
            Regex("qcom|msm\\d|sdm\\d|sm\\d{4}|kalama|lahaina|pineapple|cliffs|hamoa|kodiak|monaco|qcs\\d|sun\\d")
                .containsMatchIn(hay) -> SocVendor.SNAPDRAGON
            Regex("exynos|s5e\\d|erd\\d|universal\\d").containsMatchIn(hay) -> SocVendor.EXYNOS
            else -> SocVendor.OTHER
        }
    }

    val exynosChip: ExynosChip by lazy {
        if (vendor != SocVendor.EXYNOS) return@lazy ExynosChip.NONE
        val hay = haystack()
        when {
            Regex("exynos2100|s5e9820").containsMatchIn(hay) -> ExynosChip.EXYNOS_2100
            Regex("exynos2200|s5e9840").containsMatchIn(hay) -> ExynosChip.EXYNOS_2200
            Regex("exynos2400|s5e9945|erd9945").containsMatchIn(hay) -> ExynosChip.EXYNOS_2400
            else -> ExynosChip.EXYNOS_OTHER
        }
    }

    val platform: String get() = sysProp("ro.board.platform").ifEmpty { Build.HARDWARE }
    val socName: String get() =
        sysProp("ro.soc.model").ifEmpty { sysProp("ro.chip.name").ifEmpty { Build.HARDWARE } }

    fun describe(): String =
        "vendor=$vendor exynosChip=$exynosChip platform=$platform soc=$socName model=${Build.MODEL} abis=${Build.SUPPORTED_ABIS.joinToString()}"

    fun tuningProfile(): TuningProfile = when {
        vendor == SocVendor.SNAPDRAGON -> TuningProfile(
            name = "Snapdragon: QNN/HTP NPU first, then Adreno GPU",
            backendOrder = listOf("qnn-htp", "nnapi", "gpu", "cpu"),
            tile = 64, cpuThreads = 4, gpuAllowFp16 = true,
            maxInputDim = 512, maxIntermediateDim = 4096, maxOutputDim = 8192
        )
        // Exynos 2400 (Galaxy S24): Xclipse 940 GPU has native fp16; NPU is strong -> NNAPI first.
        exynosChip == ExynosChip.EXYNOS_2400 -> TuningProfile(
            name = "Exynos 2400 (S5E9945): NPU first, Xclipse 940 GPU, fp16 allowed, big tiles",
            backendOrder = listOf("nnapi", "gpu", "cpu"),
            tile = 96, cpuThreads = 4, gpuAllowFp16 = true,
            maxInputDim = 512, maxIntermediateDim = 4096, maxOutputDim = 8192
        )
        // Exynos 2100 (Galaxy S21): Mali-G78 MP14, weak 2-core NPU -> GPU first, fp32 only,
        // small tiles and tighter memory caps to avoid OOM/slowdowns.
        exynosChip == ExynosChip.EXYNOS_2100 -> TuningProfile(
            name = "Exynos 2100 (S5E9820): Mali-G78 GPU first, fp32, small tiles, tight RAM caps",
            backendOrder = listOf("gpu", "nnapi", "cpu"),
            tile = 48, cpuThreads = 4, gpuAllowFp16 = false,
            maxInputDim = 384, maxIntermediateDim = 3072, maxOutputDim = 6144
        )
        exynosChip == ExynosChip.EXYNOS_2200 -> TuningProfile(
            name = "Exynos 2200 (S5E9840): Xclipse 920 GPU first",
            backendOrder = listOf("gpu", "nnapi", "cpu"),
            tile = 64, cpuThreads = 4, gpuAllowFp16 = true,
            maxInputDim = 448, maxIntermediateDim = 3584, maxOutputDim = 7168
        )
        vendor == SocVendor.EXYNOS -> TuningProfile(
            name = "Exynos (generic): NNAPI NPU first, Mali GPU",
            backendOrder = listOf("nnapi", "gpu", "cpu"),
            tile = 64, cpuThreads = 4, gpuAllowFp16 = true,
            maxInputDim = 448, maxIntermediateDim = 4096, maxOutputDim = 8192
        )
        else -> TuningProfile(
            name = "Generic: NNAPI first, GPU, CPU",
            backendOrder = listOf("nnapi", "gpu", "cpu"),
            tile = 64, cpuThreads = 4, gpuAllowFp16 = true,
            maxInputDim = 448, maxIntermediateDim = 4096, maxOutputDim = 8192
        )
    }
}
