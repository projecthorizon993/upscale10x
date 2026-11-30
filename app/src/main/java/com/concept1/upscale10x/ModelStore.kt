package com.concept1.upscale10x

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Local storage + on-demand download of .tflite SR models. */
object ModelStore {

    fun dir(ctx: Context): File = File(ctx.filesDir, "models").apply { mkdirs() }

    fun fileFor(ctx: Context, id: String): File = File(dir(ctx), "$id.tflite")

    fun isReady(ctx: Context, m: SrModel): Boolean =
        m.builtIn != null || fileFor(ctx, m.id).let { it.exists() && it.length() > 100_000 }

    /** Catalog entries + any .tflite files already present in the models dir. */
    fun discovered(ctx: Context): List<SrModel> {
        val out = ModelCatalog.all.toMutableList()
        dir(ctx).listFiles { f -> f.extension == "tflite" }
            ?.map { it.nameWithoutExtension }
            ?.forEach { id ->
                if (out.none { it.id == id }) {
                    out += SrModel(id, "Custom model: $id", 4, note = "scale auto-detected from tensors")
                }
            }
        return out
    }

    /** Returns the local file for [m], downloading [SrModel.url] first if needed. */
    suspend fun ensure(ctx: Context, m: SrModel): File? = withContext(Dispatchers.IO) {
        if (m.builtIn != null) return@withContext null
        val f = fileFor(ctx, m.id)
        if (f.exists() && f.length() > 100_000) return@withContext f
        val url = m.url ?: return@withContext null
        if (url.contains("example.invalid")) return@withContext null // placeholder
        try {
            val tmp = File(f.parentFile, f.name + ".tmp")
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 30_000
            conn.readTimeout = 300_000
            conn.instanceFollowRedirects = true
            conn.inputStream.use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
            if (tmp.length() > 100_000) {
                if (f.exists()) f.delete()
                tmp.renameTo(f)
                f
            } else {
                tmp.delete()
                null
            }
        } catch (e: Exception) {
            null
        }
    }
}
