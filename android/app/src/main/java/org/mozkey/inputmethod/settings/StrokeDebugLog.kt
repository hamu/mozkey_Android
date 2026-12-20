package org.mozkey.inputmethod.settings

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.mozkey.inputmethod.keyboard.StrokeLogFile
import org.mozkey.inputmethod.keyboard.StrokeRecord
import java.io.File
import java.util.concurrent.Executors

/**
 * なぞり入力のデバッグ記録 (design stroke-debug): the log file in the app's own
 * storage (filesDir; the app has no INTERNET permission and allowBackup is off, so it
 * never leaves the device), written and read on one background thread so the keyboard
 * never waits for the disk. The IME service and the viewer share it (same process).
 */
object StrokeDebugLog {

    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "stroke-debug-log").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())

    private fun file(context: Context) = StrokeLogFile(File(context.applicationContext.filesDir, StrokeLogFile.FILE_NAME))

    /** Adds [record] (the oldest beyond 200 go). Errors are dropped: the log is only a help. */
    fun append(context: Context, record: StrokeRecord) {
        val log = file(context)
        executor.execute { runCatching { log.append(record) } }
    }

    /** Reads every record (oldest first) and hands them over on the main thread. */
    fun load(context: Context, done: (List<StrokeRecord>) -> Unit) {
        val log = file(context)
        executor.execute {
            val records = runCatching { log.readAll() }.getOrDefault(emptyList())
            main.post { done(records) }
        }
    }

    /** Deletes every record, then calls [done] on the main thread. */
    fun clear(context: Context, done: () -> Unit) {
        val log = file(context)
        executor.execute {
            runCatching { log.clear() }
            main.post { done() }
        }
    }
}
