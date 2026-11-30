# Upscale10x — on-device 10x photo upscaler (Snapdragon NPU + Exynos NPU + GPU)

[![Build APK](https://github.com/projecthorizon993/upscale10x/actions/workflows/build-apk.yml/badge.svg)](https://github.com/projecthorizon993/upscale10x/actions/workflows/build-apk.yml)

> Latest APKs: see [Releases](https://github.com/projecthorizon993/upscale10x/releases) (built by GitHub Actions on every `v*` tag).

Android app that upscales photos **×10** — or **×3.33 to turn a 3x telephoto shot into
10x framing/detail** — using *every* accelerator available on the phone, and benchmarks
**all models × all backends** so you can see what wins on your device.

## Accelerators used (auto-detected, tried in SoC-specific priority order)

| Backend id | What it is | Devices |
|---|---|---|
| `qnn-htp` | Qualcomm **QNN TFLite delegate**, Hexagon **HTP NPU** (loaded reflectively; needs QNN SDK, see below) | Snapdragon |
| `nnapi` | Android **NNAPI** → maps to the vendor **NPU** (Exynos NPU on Samsung) | Exynos 2100/2400, Snapdragon fallback |
| `gpu` | **TFLite GPU delegate** (OpenGL/Vulkan) → **Adreno** (Snapdragon) / **Mali-G78 / Xclipse 940** (Exynos) | all |
| `builtin-gpu` | Custom **GLES2 Lanczos-3 shader** (own EGL context) — guaranteed GPU path | all (Adreno/Mali/Xclipse) |
| `cpu` | multi-threaded CPU baseline | all |

## SoC-specific optimization

Detected via `ro.board.platform` / chip props (`SoC.kt`):

- **Exynos 2100** (S5E9820, Galaxy S21): Mali-G78 MP14 + weak NPU → **GPU delegate first,
  fp32 only** (`precisionLossAllowed=false`), small 48px tiles, tight RAM caps
  (input ≤384, intermediate ≤3072²) to avoid OOM on the G78.
- **Exynos 2400** (S5E9945, Galaxy S24): **NPU first via NNAPI** (2400's NPU is ~3.8× the
  2100's), **Xclipse 940 GPU** with **fp16 allowed**, 96px tiles, larger caps.
- **Snapdragon**: QNN/HTP NPU first, then NNAPI, Adreno GPU, CPU.

## Models

`ModelCatalog.kt` lists optional TFLite SR models (Real-ESRGAN x4, EDSR, SRCNN, LapSRN x8,
BSRGAN, SwinIR-light, ESPCN…). TFLite models have fixed integer scale, so the pipeline
(`Pipeline.planFor`) chains them and finishes with a Lanczos resize to the exact target —
e.g. x4 model → two stages = ×16 → Lanczos down to ×10; ×8 model → ×8 then ×1.25 Lanczos.
Built-in Lanczos GPU/CPU always run even with zero downloaded models.

Get models: `python tools/fetch_models.py` (qai-hub compile for your device, or direct URLs),
then `adb push <file>.tflite /data/data/com.concept1.upscale10x/files/models/` — any
`.tflite` in that dir is auto-discovered and benchmarked.

## 3x telephoto → 10x mode

Samsung's 3x–10x range is bridged by sensor crop + AI. This app replicates that post-capture:
pick **"Mode: 3x tele → 10x (×3.33)"** and a 3x telephoto photo is upscaled by 10/3.

## Shooting from a chosen lens (Samsung multi-camera)

The **Camera** button opens a CameraX view. The app enumerates all **back lenses** via
`CameraManager` and labels each by focal length relative to the main lens — on a Galaxy
you'll see chips like `0.6x / 1x / 3x / 5x` (S24 Ultra: also `10x` if a second periscope
exists). Pick a chip, capture, and the frame goes straight into the ×10 / ×3.33 pipeline.
So: shoot the **3x telephoto**, then use **Mode: 3x tele → 10x** on it.

## Multi-frame fusion (better upscale from burst shots)

**Pick photo(s)** accepts multiple images. If you select several burst shots of the same
3x telephoto frame, `FrameFusion`:

1. normalizes them to a common size,
2. aligns each frame to the first via an integer-shift SAD search on ¼-scale grayscale,
3. merges them with a per-pixel **trimmed mean** (rejects >2σ outliers),

cutting noise to ~σ/√N *before* the SR upscale — the same multi-frame Super Resolution
idea Samsung uses at high zoom, and it visibly improves the final ×10 / ×3.33 result.
Up to 12 frames are fused.

## Build locally

JDK 17 + Android Studio (or `gradle :app:assembleDebug` with the Android SDK installed).

### Optional: enable the Snapdragon QNN/HTP NPU delegate

1. Install the **Qualcomm AI Engine (QNN) SDK**.
2. In `settings.gradle.kts` add its local maven, e.g.
   `maven { url = uri("C:/Qualcomm/AIStack/QNN/2.30/lib/android/maven") }`
3. In `app/build.gradle.kts` add `implementation("com.qualcomm.qti:qnn-tflite-delegate:2.30.0")`
   and package the native libs (see commented block in that file).

The app works without it — the delegate is found via reflection at runtime.

## Build on GitHub Actions (no local SDK needed)

`.github/workflows/build-apk.yml` builds debug + release APKs on `ubuntu-latest`
(JDK 17 + Android SDK + Gradle 8.10.2) on every push and uploads them as the
**`upscale10x-apks` artifact** (Actions tab → run → Artifacts). Release APK is unsigned;
add a signing config to publish.

## Output

Every successful run is saved to **Pictures/Upscale10x/\<model\>__\<backend\>__\<target\>x.jpg**,
and the UI shows a per-combination table (ms, output size, errors).

## Logs / bug tracking

`Logger.kt` mirrors everything to **logcat** and appends to a persistent file:

```
/data/data/com.concept1.upscale10x/files/logs/upscale10x.log   (adb pull ...)
```

- every benchmark result: `OK/FAIL <model> / <backend> <ms>ms WxH` (+ stack trace on failure)
- every TFLite interpreter creation: model shapes, detected scale, backend, norm
- **uncaught exceptions** are captured by a default exception handler into the same file
- in-app **Save log** button copies the log to `Documents/Upscale10x/upscale10x-log.txt`

## About APK/model size

The ~50 MB APK is **not** models — it's the TFLite native runtime (~35–40 MB incl. the GPU
delegate) + CameraX + Compose. Models are **not bundled**; they download on demand.
Typical TFLite SR model sizes: ESRGAN/Real-ESRGAN x4 fp32 ≈ **65–70 MB** (fp16 ≈ 33 MB,
int8 ≈ 17 MB), EDSR x4 ≈ 170 MB fp32, while tiny nets like SRCNN/ESPCN are **< 1 MB**.
Use `tools/fetch_models.py --mode qai-hub` to compile fp16/int8 variants for your device.
