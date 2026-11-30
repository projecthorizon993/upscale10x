package com.concept1.upscale10x

import org.tensorflow.lite.Delegate
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.GpuDelegate
import org.tensorflow.lite.nnapi.NnApiDelegate

enum class BackendKind { NPU, GPU, CPU }

data class Backend(
    val id: String,
    val label: String,
    val kind: BackendKind,
    val configure: (Interpreter.Options, TuningProfile) -> Unit
)

/**
 * All accelerators the app can use, ordered by the detected SoC's tuning profile:
 *  - qnn-htp : Snapdragon Hexagon NPU via Qualcomm QNN TFLite delegate (reflective, optional)
 *  - nnapi   : Android NNAPI -> Exynos NPU on Exynos, Hexagon/vendor NPU elsewhere
 *  - gpu     : TFLite GPU delegate -> Adreno (Snapdragon) / Mali-Xclipse (Exynos)
 *  - cpu     : multi-threaded CPU fallback
 */
object Backends {

    fun all(profile: TuningProfile): List<Backend> {
        val candidates = listOfNotNull(qnn(), nnapi(), gpu(), cpu())
        val order = profile.backendOrder
        return candidates.sortedBy { b -> order.indexOf(b.id).let { if (it < 0) 99 else it } }
    }

    private fun qnn(): Backend? {
        val d = makeQnnDelegate() ?: return null
        return Backend(
            id = "qnn-htp",
            label = "Snapdragon Hexagon NPU (QNN/HTP)",
            kind = BackendKind.NPU
        ) { opts, p ->
            opts.addDelegate(d)
            opts.setNumThreads(p.cpuThreads)
        }
    }

    private fun nnapi(): Backend = Backend(
        id = "nnapi",
        label = if (SoC.vendor == SocVendor.EXYNOS)
            "Exynos NPU via NNAPI (${SoC.exynosChip})" else "NNAPI vendor accelerator",
        kind = BackendKind.NPU
    ) { opts, p ->
        opts.addDelegate(NnApiDelegate())
        opts.setNumThreads(p.cpuThreads)
    }

    private fun gpu(): Backend = Backend(
        id = "gpu",
        label = if (SoC.vendor == SocVendor.EXYNOS)
            "Mali/Xclipse GPU delegate (OpenGL)" else "Adreno GPU delegate (OpenGL/Vulkan)",
        kind = BackendKind.GPU
    ) { opts, p ->
        val o = GpuDelegate.Options()
        o.setPrecisionLossAllowed(p.gpuAllowFp16) // fp16 on Xclipse 940/Adreno; fp32 on Mali-G78
        o.setInferencePreference(GpuDelegate.Options.INFERENCE_PREFERENCE_FAST_SINGLE_ANSWER)
        opts.addDelegate(GpuDelegate(o))
        opts.setNumThreads(p.cpuThreads)
    }

    private fun cpu(): Backend = Backend(
        id = "cpu",
        label = "CPU fallback",
        kind = BackendKind.CPU
    ) { opts, p ->
        opts.setNumThreads(p.cpuThreads)
    }

    /**
     * The QNN TFLite delegate is loaded reflectively so the app builds and runs even
     * without the Qualcomm AI Engine (QNN) SDK on the classpath. If the SDK jars/libs
     * are present (see README), the delegate class is found here and HTP is enabled.
     */
    private fun makeQnnDelegate(): Delegate? {
        val names = listOf(
            "com.qualcomm.qti.qnn.tfLite.QnnTfLiteDelegate",
            "com.qualcomm.qti.qnn.tf.lite.QnnTfLiteDelegate",
            "com.qualcomm.qti.qnn.QnnTfLiteDelegate",
            "com.qualcomm.qti.qnn.TfLiteQnnDelegate"
        )
        for (n in names) {
            try {
                val cls = Class.forName(n)
                val optsCls = Class.forName(n + "\$Options")
                val opts = optsCls.getDeclaredConstructor().newInstance()
                for (m in listOf("setUseHTP", "setUseHtpc", "setUseHtp", "setEnableHtp")) {
                    try {
                        optsCls.getMethod(m, Boolean::class.javaPrimitiveType).invoke(opts, true)
                    } catch (_: Throwable) {
                    }
                }
                return cls.getConstructor(optsCls).newInstance(opts) as Delegate
            } catch (_: Throwable) {
            }
        }
        return null
    }
}
