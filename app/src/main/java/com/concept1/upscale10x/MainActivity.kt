package com.concept1.upscale10x

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Logger.init(this)
        Logger.i(Logger.APP_TAG, "onCreate ${SoC.describe()}")
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { MainScreen() }
            }
        }
    }
}

@Composable
fun MainScreen() {
    val ctx = LocalContext.current
    val profile = remember { SoC.tuningProfile() }
    val backends = remember { Backends.all(profile) }

    var src by remember { mutableStateOf<Bitmap?>(null) }
    var srcName by remember { mutableStateOf("none (use test image)") }
    var mode10x by remember { mutableStateOf(true) } // true = 10x, false = 3x telephoto -> 10x
    var running by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var showCamera by remember { mutableStateOf(false) }
    val lenses = remember { enumerateBackLenses(ctx) }
    val results = remember { mutableStateListOf<BenchResult>() }
    val logs = remember { mutableStateListOf<String>() }
    val scope = rememberCoroutineScope()

    // UI list + persistent file/logcat log
    fun uiLog(msg: String) {
        uiLog(msg)
        Logger.i("ui", msg)
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(16)
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val bmps = withContext(Dispatchers.IO) {
                    uris.mapNotNull { u ->
                        ctx.contentResolver.openInputStream(u)?.use { s -> BitmapFactory.decodeStream(s) }
                    }
                }
                if (bmps.isNotEmpty()) {
                    if (bmps.size > 1) {
                        uiLog("fusing ${bmps.size} burst frames (align + trimmed mean)...")
                        val fused = withContext(Dispatchers.IO) { FrameFusion.fuse(bmps) }
                        src = fused
                        srcName = "fused ${bmps.size} frames -> ${fused.width}x${fused.height} (noise ~sigma/sqrt(N))"
                        uiLog("fused: ${fused.width}x${fused.height}")
                    } else {
                        src = bmps[0]
                        srcName = "picked 1 photo (${bmps[0].width}x${bmps[0].height})"
                    }
                }
            }
        }
    }

    val target = if (mode10x) Pipeline.MODE_10X else Pipeline.MODE_TELE3X_TO_10X

    if (showCamera) {
        CameraScreen(
            lenses = lenses,
            onCaptured = { bmp ->
                src = bmp
                srcName = "camera ${bmp.width}x${bmp.height}"
                uiLog("captured ${bmp.width}x${bmp.height} from selected lens")
                showCamera = false
            },
            onClose = { showCamera = false }
        )
        return
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("10x Upscaler — NPU + GPU", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(4.dp))
        Text(SoC.describe(), style = MaterialTheme.typography.bodySmall)
        Text("Profile: ${profile.name}", style = MaterialTheme.typography.bodySmall)
        Text("Backend priority: ${backends.joinToString(" > ") { "${it.id}(${it.kind})" }}",
            style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { mode10x = true }) { Text("Mode: 10x") }
            Button(onClick = { mode10x = false }) { Text("Mode: 3x tele → 10x (×3.33)") }
        }
        Text(
            if (mode10x) "Target: ×10.0" else "Target: ×3.33 — upscale a 3x telephoto shot to 10x framing/detail",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(8.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                scope.launch {
                    src = withContext(Dispatchers.IO) { ImageUtils.testBitmap(256) }
                    srcName = "test 256x256"
                }
            }) { Text("Test image") }
            Button(onClick = {
                picker.launch(
                    androidx.activity.result.PickVisualMediaRequest(
                        ActivityResultContracts.PickVisualMedia.ImageOnly
                    )
                )
            }) { Text("Pick photo(s)") }
            Button(onClick = { showCamera = true }) {
                Text("Camera" + if (lenses.isNotEmpty()) " (${lenses.joinToString("/") { it.label }})" else "")
            }
        }
        Text("Input: $srcName", style = MaterialTheme.typography.bodySmall)
        Text(
            "Tip: select several burst shots of the same 3x telephoto frame — they are fused " +
                "(aligned + averaged, denoise) before upscaling, like Samsung's multi-frame Super Resolution.",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(8.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !downloading, onClick = {
                scope.launch {
                    downloading = true
                    uiLog("downloading models...")
                    for (m in ModelStore.discovered(ctx)) {
                        if (m.builtIn == null && !ModelStore.isReady(ctx, m)) {
                            val f = ModelStore.ensure(ctx, m)
                            uiLog(if (f != null) "got ${m.id}" else "skip ${m.id} (no url)")
                        }
                    }
                    downloading = false
                }
            }) { Text(if (downloading) "Downloading…" else "Download models") }

            Button(enabled = !running, onClick = {
                scope.launch {
                    running = true
                    results.clear()
                    uiLog("running ${ModelStore.discovered(ctx).size} models × ${backends.size} backends @ ×$target ...")
                    val s = src ?: ImageUtils.testBitmap(256)
                    try {
                        runBenchmark(ctx, s, target, profile) { r ->
                            uiLog(
                                (if (r.ok) "OK  " else "FAIL") + " ${r.modelId} / ${r.backendId} " +
                                    (if (r.ok) "${r.ms} ms -> ${r.outW}x${r.outH}" else r.error)
                            )
                        }
                    } catch (e: Throwable) {
                        Logger.e(Logger.APP_TAG, "benchmark crashed", e)
                        uiLog("benchmark crashed: ${e.message}")
                    }
                    running = false
                    uiLog("done. results saved to Pictures/Upscale10x")
                }
            }) { Text(if (running) "Running…" else "Run all models × backends") }

            Button(onClick = {
                scope.launch {
                    val f = Logger.logFile(ctx)
                    val uri = withContext(Dispatchers.IO) {
                        ImageUtils.saveText(ctx, f.readText(), "upscale10x-log.txt")
                    }
                    uiLog(if (uri != null) "log saved: $uri" else "log save failed (file: ${f.absolutePath})")
                }
            }) { Text("Save log") }
        }
        Spacer(Modifier.height(8.dp))

        Text("Results:", style = MaterialTheme.typography.titleMedium)
        LazyColumn(Modifier.weight(1f)) {
            items(results) { r ->
                Text(
                    (if (r.ok) "✔" else "✘") + " ${r.modelId} | ${r.backendId} | " +
                        if (r.ok) "${r.ms} ms, ${r.outW}x${r.outH}" else r.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                )
            }
            item { Spacer(Modifier.height(8.dp)) }
            item { Text("Log:", style = MaterialTheme.typography.titleMedium) }
            items(logs.takeLast(200)) { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
