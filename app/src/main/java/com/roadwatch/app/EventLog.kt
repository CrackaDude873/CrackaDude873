package com.roadwatch.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/** Thread-safe event log: keeps the latest lines in memory for the UI and appends everything to a file. */
class EventLog(context: Context) {
    private val file = File(context.filesDir, "events.log")
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
    private val main = Handler(Looper.getMainLooper())
    var listener: ((List<String>) -> Unit)? = null

    init {
        // Rotate once it gets big so a weeks-long deployment can't fill storage.
        if (file.length() > 2_000_000) file.renameTo(File(context.filesDir, "events.old.log"))
    }

    fun add(msg: String) {
        val line = "${fmt.format(Date())}  $msg"
        val snapshot: List<String>
        synchronized(lines) {
            lines.addFirst(line)
            while (lines.size > 100) lines.removeLast()
            snapshot = lines.toList()
        }
        runCatching { file.appendText(line + "\n") }
        main.post { listener?.invoke(snapshot) }
    }

    fun recent(): List<String> = synchronized(lines) { lines.toList() }
}
