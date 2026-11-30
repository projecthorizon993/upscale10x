#!/usr/bin/env python3
"""
Fetch / convert TFLite super-resolution models for the Upscale10x app.

Two ways:
  1) qai-hub (recommended): compiles optimized TFLite for Snapdragon (QNN) and
     Exynos targets. Needs `pip install qai-hub` and QAI_API_TOKEN env var.
       python tools/fetch_models.py --out app/src/main/assets/models --device "Samsung Galaxy S24"
  2) Direct download URLs in MODEL_URLS below (fill in real links, e.g. your own
     ONNX->TFLite conversions of Real-ESRGAN/EDSR/SRCNN/LapSRN/BSRGAN/SwinIR).

Convert your own model (example, Real-ESRGAN x4):
  python -m pip install onnx onnx2tf tensorflow
  # export PyTorch -> ONNX (dynamic batch), then:
  onnx2tf -i realesrgan-x4.onnx -o realesrgan-x4-tflite -ois input:1,None,None,3
  # -> produces .tflite float32 model with dynamic H/W (the app tiles these)

Output files must be named <model-id>.tflite, matching ModelCatalog.kt ids,
and pushed to the device via:  adb push <file> /data/data/com.concept1.upscale10x/files/models/
(or bundled into app/src/main/assets/models and copied by the app — see ModelStore).
"""
import argparse
import os
import sys
import urllib.request

MODEL_URLS = {
    # "realesrgan-x4": "https://your-host/realesrgan-x4.tflite",
    # "edsr-x4":       "https://your-host/edsr-x4.tflite",
    # "srcnn-x4":      "https://your-host/srcnn-x4.tflite",
    # "lapsrn-x8":     "https://your-host/lapsrn-x8.tflite",
    # "bsrgan-x4":     "https://your-host/bsrgan-x4.tflite",
    # "swinir-light-x4": "https://your-host/swinir-light-x4.tflite",
}

QAI_HUB_MODELS = {  # qai-hub model zoo names -> local file id
    # "real-esrgan": "realesrgan-x4",
}


def download(out_dir: str):
    os.makedirs(out_dir, exist_ok=True)
    for mid, url in MODEL_URLS.items():
        dst = os.path.join(out_dir, mid + ".tflite")
        print(f"downloading {mid} -> {dst}")
        urllib.request.urlretrieve(url, dst)


def via_qai_hub(out_dir: str, device: str):
    try:
        import qai_hub as hub
    except ImportError:
        sys.exit("pip install qai-hub  (and set QAI_API_TOKEN) to use this mode")
    os.makedirs(out_dir, exist_ok=True)
    for zoo_name, local_id in QAI_HUB_MODELS.items():
        print(f"compiling {zoo_name} for {device} -> {local_id}.tflite")
        model = hub.get_model(zoo_name)
        compile_job = hub.submit_compile_job(
            model, {"input": (1, 3, 64, 64)}, device=hub.Device(device)
        )
        target = compile_job.get_target_model()
        target.download(os.path.join(out_dir, local_id + ".tflite"))


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default="app/src/main/assets/models")
    ap.add_argument("--device", default="Samsung Galaxy S24",
                    help="qai-hub device name, e.g. 'Samsung Galaxy S24' or 'Snapdragon 8 Gen 3'")
    ap.add_argument("--mode", choices=["urls", "qai-hub"], default="urls")
    args = ap.parse_args()
    if args.mode == "qai-hub":
        via_qai_hub(args.out, args.device)
    else:
        download(args.out)
