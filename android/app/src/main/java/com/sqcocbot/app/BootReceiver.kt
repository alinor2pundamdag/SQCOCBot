package com.sqcocbot.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Boot receiver (Phase D wiring; checklist wdBoot): on BOOT_COMPLETED,
 * if prefs.wdBoot is on AND the bot was running when the device shut
 * down (persisted flag), re-arm the capture service. MediaProjection
 * consent does not survive reboot on Android 14+, so this posts a
 * notification prompting the user to re-grant capture (MainActivity
 * Start flow) instead of silently failing — the loop itself never
 * starts without consent.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        try {
            val store = BotUiState.store(context)
            val prefs = store.loadApp().optJSONObject("prefs") ?: return
            val wdBoot = prefs.optBoolean("wdBoot", false)
            val wasRunning = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_WAS_RUNNING, false)
            if (!wdBoot || !wasRunning) {
                Log.i(TAG, "boot: wdBoot=$wdBoot wasRunning=$wasRunning — not re-arming")
                return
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
            val notif = androidx.core.app.NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle("SQCOCBot")
                .setContentText("Bot was running before reboot — tap to re-grant capture and resume")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            nm.notify(NOTIF_ID, notif)
            Log.i(TAG, "boot: wdBoot on + wasRunning — posted re-arm notification")
        } catch (t: Throwable) {
            Log.w(TAG, "boot receiver failed: ${t.message}")
        }
    }

    companion object {
        private const val TAG = "BootReceiver"
        private const val PREFS = "sqcocbot_boot"
        private const val KEY_WAS_RUNNING = "was_running"
        private const val CHANNEL_ID = "sqcocbot_boot"
        private const val NOTIF_ID = 2

        /** Persist running state so the boot receiver can re-arm. */
        fun recordRunning(context: Context, running: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_WAS_RUNNING, running).apply()
        }
    }
}
