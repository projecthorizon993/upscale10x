package com.concept1.upscale10x

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.Image
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import kotlin.math.min
import kotlin.math.roundToInt

/** One back camera, labeled by its focal length relative to the main (shortest) lens. */
data class LensInfo(val cameraId: String, val label: String, val zoom: Float)

/** Enumerate back lenses via CameraManager: zoom = focalLength / mainFocalLength. */
fun enumerateBackLenses(ctx: Context): List<LensInfo> {
    val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    val backs = ArrayList<Pair<String, List<Float>>>()
    for (id in cm.cameraIdList) {
        val ch = cm.getCameraCharacteristics(id)
        if (ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK) {
            val focals: List<Float> =
                ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList()
                    ?: emptyList<Float>()
            backs.add(Pair(id, focals))
        }
    }
    if (backs.isEmpty()) return emptyList()
    var mainFocal = Float.MAX_VALUE
    for (entry in backs) {
        val m = entry.second.minOrNull()
        if (m != null && m < mainFocal) mainFocal = m
    }
    if (mainFocal == Float.MAX_VALUE) mainFocal = 1f
    return backs.map { entry ->
        val id = entry.first
        val focals = entry.second
        val f = focals.minOrNull() ?: mainFocal
        val z = if (mainFocal > 0) f / mainFocal else 1f
        LensInfo(id, formatZoom(z), z)
    }.sortedBy { it.zoom }
}

private fun formatZoom(z: Float): String {
    val tenths = (z * 10).roundToInt()
    return if (tenths < 10) "0.${tenths}x" else "${tenths / 10}x"
}

/** Full-screen camera UI: preview + lens chips + capture. */
@Composable
fun CameraScreen(
    lenses: List<LensInfo>,
    onCaptured: (Bitmap) -> Unit,
    onClose: () -> Unit
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var selected by remember { mutableStateOf(lenses.firstOrNull()?.cameraId) }
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { g ->
        hasPermission = g
    }
    val previewView = remember { PreviewView(ctx) }
    val imageCapture = remember {
        ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
    }
    val executor = remember { Executors.newSingleThreadExecutor() }
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }

    LaunchedEffect(Unit) { provider = ProcessCameraProvider.getInstance(ctx).get() }

    LaunchedEffect(provider, selected, hasPermission) {
        val p = provider ?: return@LaunchedEffect
        if (!hasPermission) return@LaunchedEffect
        p.unbindAll()
        val selector = CameraSelector.Builder().apply {
            if (selected != null) {
                addCameraFilter { infos ->
                    infos.filter { Camera2CameraInfo.from(it).cameraId == selected }
                }
            }
        }.build()
        val preview = Preview.Builder().build().apply {
            setSurfaceProvider(previewView.surfaceProvider)
        }
        try {
            p.bindToLifecycle(lifecycleOwner, selector, preview, imageCapture)
        } catch (_: Exception) {
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (!hasPermission) {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) {
                Button(onClick = { permLauncher.launch(Manifest.permission.CAMERA) }) {
                    Text("Grant camera permission")
                }
            }
        }
        AndroidView({ previewView }, Modifier.weight(1f).fillMaxWidth())
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            lenses.forEach { lens ->
                FilterChip(
                    selected = lens.cameraId == selected,
                    onClick = { selected = lens.cameraId },
                    label = { Text(lens.label) }
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            Button(onClick = onClose) { Text("Cancel") }
            Button(onClick = {
                imageCapture.takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val bmp = imageProxyToBitmap(image)
                        image.close()
                        onCaptured(bmp)
                    }

                    override fun onError(exception: ImageCaptureException) {
                    }
                })
            }) { Text("Capture") }
        }
    }
}

/** ImageProxy (YUV_420_888) -> rotated Bitmap via NV21 + YuvImage. */
fun imageProxyToBitmap(proxy: ImageProxy): Bitmap {
    val w = proxy.width
    val h = proxy.height
    val ySize = w * h
    val nv21 = ByteArray(ySize + ySize / 2)
    val yPlane = proxy.planes[0]
    val uPlane = proxy.planes[1]
    val vPlane = proxy.planes[2]

    if (yPlane.pixelStride == 1 && yPlane.rowStride == w) {
        yPlane.buffer.position(0)
        yPlane.buffer.get(nv21, 0, ySize)
    } else {
        var pos = 0
        for (row in 0 until h) {
            for (col in 0 until w) {
                nv21[pos++] = yPlane.buffer.get(row * yPlane.rowStride + col * yPlane.pixelStride)
            }
        }
    }
    var pos = ySize
    val cw = w / 2
    val ch = h / 2
    for (row in 0 until ch) {
        for (col in 0 until cw) {
            nv21[pos++] = vPlane.buffer.get(row * vPlane.rowStride + col * vPlane.pixelStride)
            nv21[pos++] = uPlane.buffer.get(row * uPlane.rowStride + col * uPlane.pixelStride)
        }
    }

    val yuv = YuvImage(nv21, ImageFormat.NV21, w, h, null)
    val out = ByteArrayOutputStream()
    yuv.compressToJpeg(Rect(0, 0, w, h), 95, out)
    val bmp = BitmapFactory.decodeByteArray(out.toByteArray(), 0, out.size())
    val m = Matrix().apply { postRotate(proxy.imageInfo.rotationDegrees.toFloat()) }
    val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    if (rotated !== bmp) bmp.recycle()
    return rotated
}
