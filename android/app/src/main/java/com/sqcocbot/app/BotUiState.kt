package com.sqcocbot.app

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import java.io.File

/**
 * Bridge between the parity UI (ui/ fragments) and the bot engine.
 *
 * Holds the single [BotControl] shared by MainActivity, the overlay and
 * the foreground notification, plus the loaded village account. The
 * capture service owns the actual BotLoop thread (Phase D wiring);
 * start/stop/pause here flip the shared control and the service state,
 * and BotLoop re-reads settings at every step start so UI edits apply
 * on the next step (or on resume while paused).
 *
 * Tray equivalent (checklist sec.2): closing the UI never stops the
 * bot — CaptureService runs as a foreground service whose notification
 * carries Stop/Pause actions (see CaptureService).
 */
object BotUiState {

    val control = BotControl()

    /** Village whose per-village settings.json the UI edits. */
    @Volatile
    var loadedAccount: String? = null

    @Volatile
    var statusText: String = "Stopped"

    fun settingsDir(context: Context): File = File(context.filesDir, "settings")

    fun store(context: Context): SettingsStore = SettingsStore(settingsDir(context))

    fun villages(context: Context): VillageProfileStore {
        val dir = settingsDir(context)
        return VillageProfileStore(dir, SettingsStore(dir))
    }

    /** Start the capture service (caller already holds projection consent
     *  via MainActivity's MediaProjection flow). */
    fun startService(context: Context, resultCode: Int, data: Intent?) {
        control.start()
        BootReceiver.recordRunning(context, true)
        statusText = "Running"
        val intent = Intent(context, CaptureService::class.java).apply {
            putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
            if (data != null) putExtra(CaptureService.EXTRA_DATA, data)
        }
        ContextCompat.startForegroundService(context, intent)
    }

    fun pause() {
        control.requestPause()
        statusText = "Paused"
    }

    fun resume() {
        control.resume()
        statusText = "Running"
    }

    /**
     * Stop (MainActivity / overlay / notification): flags the shared
     * control ONLY, same contract as endBattleNow — the loop exits
     * after the current step (or immediately from the pause-park) and
     * CaptureService stopSelf()s from the loop thread's finally block.
     * No stopService here: that would destroy the service (onDestroy
     * interrupts the loop thread) while a step is still executing.
     */
    fun stop(context: Context) {
        control.stop()
        BootReceiver.recordRunning(context, false)
        statusText = "Stopped"
    }

    /**
     * End the current battle now (overlay / notification action): flags
     * the shared control ONLY. The loop thread consumes the request
     * after the current step (never mid-deploy), exits runLoop, and
     * CaptureService stops itself from the loop thread's finally block.
     * No stopService here: that would destroy the service (onDestroy
     * interrupts the loop thread) while a step is still executing.
     */
    fun endBattleNow(context: Context) {
        control.requestEndBattle()
        BootReceiver.recordRunning(context, false)
        statusText = "Stopped"
    }

    fun isRunning(): Boolean = control.state == ControlState.RUNNING
}
