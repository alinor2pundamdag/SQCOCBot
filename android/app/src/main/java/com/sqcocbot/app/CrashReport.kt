package com.sqcocbot.app

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/**
 * H3 (BLUEPRINT_V032 §3): crash-report export bridge — the evidence
 * path for a user WITHOUT logcat/adb.
 *
 * The snapshot files (files/crash-reports/crash-<ts>.txt) are written
 * by BotApp.writeCrashReportSnapshot on every crash (exception +
 * stack + crash.log tail + activity.log tail + device-info line).
 * This object is the read/share side:
 *  - [latestReport]: the newest snapshot (timestamp-sorted names).
 *  - [shareReport]: FileProvider URI + ACTION_SEND text/plain (the
 *    share sheet offers Save-to-Downloads / Notes / Files — one tap).
 *  - [shareLatest]: Settings entry shortcut (covers the case where
 *    the crash notification was swiped away).
 *
 * Never throws across call sites (a missing directory / unreadable
 * file degrades to false/null — the Settings button shows the
 * "no crash report yet" note instead).
 */
object CrashReport {

    /** crash-reports/ under filesDir (FileProvider path registered). */
    fun reportsDir(context: Context): File = File(context.filesDir, CRASH_REPORTS_DIR_G1)

    /** Newest snapshot file, or null when none exists yet. */
    fun latestReport(context: Context): File? = try {
        val dir = reportsDir(context)
        val names = dir.list()?.toList() ?: return null
        val latest = crashReportLatestNameG1(names) ?: return null
        val f = File(dir, latest)
        if (f.exists()) f else null
    } catch (t: Throwable) {
        null
    }

    /** Report body (empty string when unreadable). */
    fun readText(f: File): String = try {
        f.readText()
    } catch (t: Throwable) {
        ""
    }

    /** Share one report via the system share sheet (FileProvider URI,
     *  text/plain). Returns false when the share could not start. */
    fun shareReport(context: Context, f: File): Boolean = try {
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, context.getString(R.string.h3_share_crash))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
        true
    } catch (t: Throwable) {
        false
    }

    /** Settings entry: share the latest report (false = none yet). */
    fun shareLatest(context: Context): Boolean {
        val f = latestReport(context) ?: return false
        return shareReport(context, f)
    }
}