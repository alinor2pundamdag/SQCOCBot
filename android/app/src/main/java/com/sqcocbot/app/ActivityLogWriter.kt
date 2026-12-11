package com.sqcocbot.app

import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * G3 (G2 LOW fix): serialized writer for the village activity.log.
 *
 * Three threads append to the same file: the crash-handler thread
 * (BotApp), the botloop thread (CaptureService.appendActivityLog) and
 * the UI thread (Activity Log page "clear"). File.appendText is not
 * atomic across threads — interleaved writes can split a JSON line in
 * half (the reader then drops it as unparseable). One global
 * ReentrantLock serializes every append/clear; the bot is a
 * single-device loop, so contention is negligible and there is no
 * lock nesting (no deadlock path).
 *
 * Mirror of core/logwriter.py (same lock-then-append ordering).
 */
object ActivityLogWriter {

    private val lock = ReentrantLock()

    /** Append one line (mkdirs when the village dir is new). Never throws. */
    fun append(dir: File, fileName: String, line: String) {
        try {
            lock.withLock {
                if (!dir.exists()) dir.mkdirs()
                File(dir, fileName).appendText(line + "\n")
            }
        } catch (_: Throwable) {
            // Logging must never take the bot down (same policy as the
            // per-call try/catch it replaces).
        }
    }

    /** Truncate the log (Activity Log page "clear" button). Never throws. */
    fun clear(dir: File, fileName: String) {
        try {
            lock.withLock {
                val f = File(dir, fileName)
                if (f.exists()) f.writeText("")
            }
        } catch (_: Throwable) {
        }
    }
}