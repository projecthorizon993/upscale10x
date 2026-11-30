package com.concept1.upscale10x

import android.content.Context
import android.util.Log
import java.io.File

/**
 * Persistent logging for bug tracking:
 *  - every line also goes to logcat (tag = per-caller tag, app tag "Upscale10x")
 *  - appended to filesDir/logs/upscale10x.log (truncated at ~2 MB)
 *  - uncaught exceptions are written to the same file before the process dies
 * Pull with:  adb pull /data/data/com.concept1.upscale10x/files/logs/upscale10x.log
 * or use the in-app "Save log" button (copies it to Documents/Upscale10x/).
 */
object Logger {

    const val APP_TAG = "Upscale10x"
    private const val MAX_BYTES = 2_000_000L

    private var file: File? = null
    @Volatile private var initialized = false

    @Synchronized
    fun init(ctx: Context) {
        if (initialized) return
        initialized = true
        val dir = File(ctx.filesDir, "logs").apply { mkdirs() }
        file = File(dir, "upscale10x.log")
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            write("E", APP_TAG, "FATAL on thread ${t.name}: ${e.message}", e)
        }
        i(APP_TAG, "logger initialized -> ${file!!.absolutePath}")
    }

    fun d(tag: String, msg: String) = write("D", tag, msg, null)
    fun i(tag: String, msg: String) = write("I", tag, msg, null)
    fun e(tag: String, msg: String, tr: Throwable? = null) = write("E", tag, msg, tr)

    fun logFile(ctx: Context): File {
        if (!initialized) init(ctx)
        return file!!
    }

    @Synchronized
    private fun write(level: String, tag: String, msg: String, tr: Throwable?) {
        when (level) {
            "E" -> Log.e(tag, msg, tr)
            "I" -> Log.i(tag, msg)
            else -> Log.d(tag, msg)
        }
        try {
            val f = file ?: return
            if (f.exists() && f.length() > MAX_BYTES) f.writeText("")
            f.appendText("${System.currentTimeMillis()} $level/$tag: $msg" +
                (tr?.let { "\n" + Log.getStackTraceString(it) } ?: "") + "\n")
        } catch (_: Throwable) {
        }
    }
}
