package com.sqcocbot.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log

/**
 * Boot receiver (Phase D wiring; checklist wdBoot): on BOOT_COMPLETED,
 * if prefs.wdBoot is on AND the bot was running when the device shut
 * down (persisted flag), re-arm the capture service. MediaProjection
 * consent does not survive reboot on Android 14+, so this posts a
 * notification prompting the user to re-grant capture (MainActivity
 * Start flow) instead of silently failing — the loop itself never
 * starts without consent.
 *
 * G1 #7: the wasRunning flag now carries a timestamp + app version.
 * A flag older than 1h or written by a different app version is
 * STALE: it is cleared (no phantom "bot was running" after a
 * force-stop from Settings) and the re-arm stays notify-only — never
 * an auto-start without consent.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        try {
            val store = BotUiState.store(context)
            val prefs = store.loadApp().optJSONObject("prefs") ?: return
            val wdBoot = prefs.optBoolean("wdBoot", false)
            val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val wasRunning = sp.getBoolean(KEY_WAS_RUNNING, false)
            val atMs = sp.getLong(KEY_WAS_AT, 0L).takeIf { it > 0L }
            val ver = sp.getString(KEY_WAS_VERSION, null)
            val curVer = try {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            } catch (t: Throwable) {
                null
            }
            val versionChanged = curVer != null && ver != null && ver != curVer
            val ageMs = atMs?.let { System.currentTimeMillis() - it }
            val d = bootDecision(wasRunning, ageMs, versionChanged, wdBoot)
            if (!d.reArm) {
                Log.i(TAG, "boot: wdBoot=$wdBoot wasRunning=$wasRunning — not re-arming")
                return
            }
            if (d.clearFlag) {
                // G1 #7: stale/phantom flag — clear it so a later boot
                // does not re-prompt from a dead state.
                sp.edit().putBoolean(KEY_WAS_RUNNING, false).apply()
            }
            // Re-arm: prompt for fresh MediaProjection consent. The bot
            // loop starts only after MainActivity obtains it (Start flow).
            val launch = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pi = android.app.PendingIntent.getActivity(
                context, 0, launch,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                    android.app.PendingIntent.FLAG_IMMUTABLE
            )
            val nm = context.getSystemService(android.app.NotificationManager::class.java)
            nm.createNotificationChannel(
                android.app.NotificationChannel(
                    CHANNEL_ID, "SQCOCBot", android.app.NotificationManager.IMPORTANCE_DEFAULT
                )
            )
            val text = if (d.stale) {
                "Bot was running a while ago — tap to re-grant capture and resume"
            } else {
                "Bot was running before reboot — tap to re-grant capture and resume"
            }
            val notif = androidx.core.app.NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle("SQCOCBot")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            nm.notify(NOTIF_ID, notif)
            Log.i(TAG, "boot: wdBoot on + wasRunning (stale=${d.stale}) — posted re-arm notification")
        } catch (t: Throwable) {
            Log.w(TAG, "boot receiver failed: ${t.message}")
        }
    }

    companion object {
        private const val TAG = "BootReceiver"
        private const val PREFS = "sqcocbot_boot"
        private const val KEY_WAS_RUNNING = "was_running"
        private const val KEY_WAS_AT = "was_running_at"
        private const val KEY_WAS_VERSION = "was_running_version"
        private const val CHANNEL_ID = "sqcocbot_boot"
        private const val NOTIF_ID = 2

        /** Persist running state + timestamp + version so the boot
         *  receiver can re-arm (and detect a stale/phantom flag). */
        fun recordRunning(context: Context, running: Boolean) {
            val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val editor = sp.edit().putBoolean(KEY_WAS_RUNNING, running)
            if (running) {
                editor.putLong(KEY_WAS_AT, System.currentTimeMillis())
                val ver = try {
                    context.packageManager.getPackageInfo(context.packageName, 0).versionName
                } catch (t: Throwable) {
                    null
                }
                editor.putString(KEY_WAS_VERSION, ver)
            } else {
                editor.remove(KEY_WAS_AT).remove(KEY_WAS_VERSION)
            }
            editor.apply()
        }
    }
}