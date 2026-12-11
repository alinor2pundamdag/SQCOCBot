package com.sqcocbot.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.util.Log
import androidx.core.app.NotificationCompat

import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * G1 #3 + H1c/H3 (BLUEPRINT_V031 §2b, BLUEPRINT_V032 §3-§4).
 *
 * setDefaultUncaughtExceptionHandler replaces the system "keeps
 * stopping" dialog path with: log (filesDir/crash.log + the village
 * activity.log when an account is loaded) + a shareable crash-report
 * snapshot (files/crash-reports/crash-<ts>.txt) + a tap-to-report
 * notification + SILENT process exit.
 *
 * DIALOG SUPPRESSION (H1c, research-verified SO 46070393): the
 * handler does NOT chain to the previous handler (KillApplicationHandler
 * -> AMS crash-report path -> "keeps stopping" dialog). It calls
 * Process.killProcess(myPid()) directly: abnormal death shows no
 * framework dialog on AOSP; MagicOS behaviour is device-verified
 * after H1 (blueprint §6 risk — if MagicOS still shows its own UI,
 * crash.log + the report screen remain the safety net).
 *
 * EVIDENCE WITHOUT LOGBAT (H3): every crash writes a shareable report
 * (exception + stack + crash.log tail + activity.log tail + device
 * info) and the notification taps the crash-report screen with a
 * Share button — one tap sends the exact exception NAME to the
 * developer (FileProvider share sheet: save to Downloads / Notes).
 *
 * RESTART POLICY (honest, documented): the process restarts ONLY on
 * user tap (this notification) or next boot — never an auto-restart
 * loop, by design. A crash LOOP (sticky re-creation crashing again)
 * is burst-guarded: at most CRASH_BURST_MAX notifications per
 * CRASH_BURST_WINDOW_S; the reports keep being written regardless.
 * The bot-loop thread additionally has an in-thread guard (BotLoop's
 * per-step crash guard + CaptureService's loop catch) so loop crashes
 * never reach this process handler at all.
 */
class BotApp : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                handleCrash(t, e, prev)
            } catch (inner: Throwable) {
                // The handler itself must never re-crash the process.
                Log.e(TAG, "crash handler failed: ${inner.message}")
            }
        }
    }

    private fun handleCrash(t: Thread, e: Throwable, prev: Thread.UncaughtExceptionHandler?) {
        val thread = t.name
        val msg = (e.message ?: e.javaClass.simpleName).take(500)
        notified.set(false)
        // 1) Log: crash.log (process-wide) + village activity.log.
        val at = System.currentTimeMillis() / 1000.0
        val line = org.json.JSONObject()
            .put("at", at)
            .put("level", "error")
            .put("category", "crash")
            .put("thread", thread)
            .put("exception", e.javaClass.simpleName)
            .put("text", msg)
            .toString()
        try {
            ActivityLogWriter.append(filesDir, "crash.log", line)
        } catch (t: Throwable) {
            Log.w(TAG, "crash.log append failed: ${t.message}")
        }
        try {
            val account = BotUiState.loadedAccount
            if (account != null) {
                val dir = BotUiState.villages(this).dir(account)
                // G3 (G2 LOW): locked writer — crash thread vs botloop
                // thread vs UI clear all append the same file.
                ActivityLogWriter.append(dir, "activity.log", line)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "activity.log append failed: ${t.message}")
        }
        Log.e(TAG, "uncaught on $thread: $msg", e)
        // 2) H3: write the shareable crash-report snapshot BEFORE any
        //    exit (the process is about to die; this is the evidence
        //    file the user shares — one tap, no logcat).
        try {
            writeCrashReportSnapshot(e, msg, thread)
        } catch (t: Throwable) {
            Log.w(TAG, "crash report snapshot failed: ${t.message}")
        }
        // 3) Notify (prefs.notif gate + H1c burst guard: in a crash
        //    loop the notification fires at most CRASH_BURST_MAX times
        //    per CRASH_BURST_WINDOW_S — the reports keep being
        //    written, the user is not spammed).
        val decision = decideCrash(shizukuWatchdogActive)
        if (decision.logAndNotify && notifEnabled() &&
            crashBurstNotify(recentCrashCount())) {
            try {
                postCrashNotification(msg)
            } catch (t: Throwable) {
                Log.w(TAG, "crash notification failed: ${t.message}")
            }
        }
        // 4) H1c (BLUEPRINT_V032 §4 H1c): process-exit WITHOUT chaining
        //    to the previous handler. prev = KillApplicationHandler ->
        //    chaining provoked the framework "keeps stopping" dialog
        //    (SO 46070393-verified fix: Process.killProcess = abnormal
        //    death = no AMS crash-report dialog). Log + notify + report
        //    above already happened; the guarantee is no dialog +
        //    evidence on disk + tap-to-relaunch notification.
        //    No restart loop: the relaunch is the user's tap only.
        try {
            Process.killProcess(Process.myPid())
        } catch (t2: Throwable) {
            Log.w(TAG, "killProcess failed: ${t2.message}")
            // Last resort: the legacy chain (better a dialog than a
            // frozen half-dead process).
            if (prev != null) {
                try {
                    prev.uncaughtException(t, e)
                } catch (t3: Throwable) {
                    Log.w(TAG, "previous handler failed: ${t3.message}")
                }
            }
        }
    }

    /**
     * H3 (BLUEPRINT_V032 §3): the shareable crash-report snapshot.
     *
     * Writes files/crash-reports/crash-<ts>.txt with: the exception
     * (+ its Java stack trace), the last 50 crash.log lines, the last
     * 50 village activity.log lines (when an account is loaded), and
     * the device-info line (model, Android + MagicOS version, app
     * version, notification / a11y / Shizuku states — states only, no
     * secrets). Old reports are pruned to the newest
     * CRASH_REPORT_MAX_REPORTS so the folder cannot grow unbounded.
     * Never throws (called from the crash handler itself).
     */
    private fun writeCrashReportSnapshot(e: Throwable, msg: String, thread: String) {
        val dir = File(filesDir, CRASH_REPORTS_DIR_G1)
        dir.mkdirs()
        val ts = System.currentTimeMillis()
        val f = File(dir, crashReportFileNameG1(ts))
        // Exception block: name + message + the first stack frames
        // (the exact exception NAME decides path-2 vs path-3 vs
        // unknown — the whole point of the export).
        val exc = StringBuilder()
        exc.append(e.javaClass.name).append(": ").append(msg)
        exc.append(" (thread: ").append(thread).append(")")
        for (frame in e.stackTrace.take(30)) {
            exc.append("\n\tat ").append(frame.toString())
        }
        // crash.log tail (process-wide evidence, survives across
        // launches — read through the locked writer's file).
        val crashTail = tailLines(File(filesDir, "crash.log"), CRASH_REPORT_LOG_TAIL_G1)
        // activity.log tail (village context when an account loaded).
        val actTail = try {
            val account = BotUiState.loadedAccount
            if (account != null) {
                tailLines(File(BotUiState.villages(this).dir(account), "activity.log"),
                    CRASH_REPORT_ACTIVITY_TAIL_G1)
            } else {
                emptyList()
            }
        } catch (t: Throwable) {
            emptyList()
        }
        // Device info (states only — no user data beyond local logs).
        val deviceLine = crashReportDeviceLineG1(
            Build.MODEL, Build.VERSION.RELEASE ?: "?",
            magicOsVersion(), appVersionName(),
            Hardening.notificationsEnabled(this),
            BotAccessibilityService.isEnabled(this),
            try {
                val enabled = BotUiState.store(this).loadApp().optJSONObject("prefs")
                    ?.optBoolean("shizukuEnabled", false) ?: false
                ShizukuBridge.status(this, enabled)
            } catch (t: Throwable) {
                "unknown"
            },
        )
        f.writeText(crashReportTextG1(deviceLine, exc.toString(), crashTail, actTail))
        // Prune: keep the newest N reports only.
        try {
            val names = dir.list()?.toList() ?: emptyList()
            val dated = names.mapNotNull { n ->
                n.removePrefix("crash-").removeSuffix(".txt").toLongOrNull()?.let { it to n }
            }.sortedByDescending { it.first }
            for ((_, n) in dated.drop(CRASH_REPORT_MAX_REPORTS_G1)) {
                File(dir, n).delete()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "report prune failed: ${t.message}")
        }
    }

    /** MagicOS / OEM display version (honest "unknown" when the OEM
     *  exposes nothing — never a fake value). */
    private fun magicOsVersion(): String = try {
        val miui = Build.DISPLAY.orEmpty()
        // HONOR/MagicOS builds carry MagicOS in DISPLAY or have a
        // ro.build.version.magicos-like key on some OEMs; fall back to
        // the raw DISPLAY string (real, if unlabelled).
        if (miui.contains("MagicOS", ignoreCase = true)) "MagicOS" else miui
    } catch (t: Throwable) {
        "unknown"
    }

    private fun appVersionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (t: Throwable) {
        "?"
    }

    /** Last [n] lines of a log file (never throws; missing file =
     *  empty). */
    private fun tailLines(f: File, n: Int): List<String> = try {
        if (!f.exists()) emptyList() else f.readLines().takeLast(n)
    } catch (t: Throwable) {
        emptyList()
    }

    /** H1c: crash count inside the burst window (crash.log lines in
     *  the last CRASH_BURST_WINDOW_S seconds — read from disk so the
     *  counter survives the process death that ends each burst). */
    private fun recentCrashCount(): Int = try {
        val f = File(filesDir, "crash.log")
        if (!f.exists()) 0 else {
            val cutoff = System.currentTimeMillis() / 1000.0 - CRASH_BURST_WINDOW_S_G1
            f.readLines().count { line ->
                val at = org.json.JSONObject(line).optDouble("at", 0.0)
                at >= cutoff
            }
        }
    } catch (t: Throwable) {
        0
    }

    private fun notifEnabled(): Boolean = try {
        BotUiState.store(this).loadApp().optJSONObject("prefs")
            ?.optBoolean("notif", true) ?: true
    } catch (t: Throwable) {
        true
    }

    private fun postCrashNotification(msg: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "SQCOCBot", NotificationManager.IMPORTANCE_DEFAULT)
        )
        // H3 (BLUEPRINT_V032 §3): the tap opens the CRASH REPORT screen
        // (exception + Share button), not the plain app — one tap gets
        // the evidence to the developer without logcat/adb.
        val launch = Intent(this, com.sqcocbot.app.ui.CrashReportActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = android.app.PendingIntent.getActivity(
            this, 0, launch,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(CRASH_TITLE_G1)
            .setContentText("SQCOCBot crashed — tap to reopen. Last: $msg")
            .setSmallIcon(R.drawable.ic_stat_logo)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_CRASH, notif)
        notified.set(true)
    }

    companion object {
        private const val TAG = "BotApp"
        private const val CHANNEL_ID = "sqcocbot_crash"
        private const val NOTIF_CRASH = 3

        @Volatile
        var instance: BotApp? = null
            private set

        /** G4 hook: true while the Shizuku watchdog can restart headlessly.
         *  False today (G1) — documented honest policy until G4 ships. */
        @Volatile
        var shizukuWatchdogActive: Boolean = false

        /** Set once the crash notification was posted (test/probe hook). */
        val notified = AtomicBoolean(false)

        /** Pure testable formatting: crash notification body. */
        fun crashNotifyText(excMsg: String): String =
            "SQCOCBot crashed — tap to reopen. Last: $excMsg"

        /** Pure testable formatting: one crash.log line. */
        fun crashLogLine(thread: String, excName: String, excMsg: String, at: Double): String =
            org.json.JSONObject()
                .put("at", at)
                .put("level", "error")
                .put("category", "crash")
                .put("thread", thread)
                .put("exception", excName)
                .put("text", excMsg)
                .toString()
    }
}