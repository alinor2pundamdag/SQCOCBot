package com.sqcocbot.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat

import java.util.concurrent.atomic.AtomicBoolean

/**
 * G1 #3: global crash handler (BLUEPRINT_V031 §2b).
 *
 * setDefaultUncaughtExceptionHandler replaces the system "keeps
 * stopping" dialog path with: log (filesDir/crash.log + the village
 * activity.log when an account is loaded) + a tap-to-relaunch
 * notification + graceful process exit.
 *
 * RESTART POLICY (honest, documented): the process restarts ONLY on
 * user tap (this notification) or next boot — never an auto-restart
 * loop, by design. While a Shizuku watchdog is active (G4) the shell
 * side restarts the service headlessly; without it the user simply
 * re-opens the app. The system dialog cannot be suppressed 100% when
 * the main thread dies (the framework shows it after the handler
 * chain), so the guarantee is: logged, notified, no crash-loop.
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
        // 2) Notify (prefs.notif gate, same as every other notification).
        val decision = decideCrash(shizukuWatchdogActive)
        if (decision.logAndNotify && notifEnabled()) {
            try {
                postCrashNotification(msg)
            } catch (t: Throwable) {
                Log.w(TAG, "crash notification failed: ${t.message}")
            }
        }
        // 3) Policy: no auto-restart; process dies naturally (framework
        //    may still show its dialog — honest limit, see KDoc).
        if (prev != null && !decision.autoRestart) {
            try {
                prev.uncaughtException(t, e)
            } catch (t2: Throwable) {
                Log.w(TAG, "previous handler failed: ${t2.message}")
            }
        }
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
        val launch = Intent(this, MainActivity::class.java)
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