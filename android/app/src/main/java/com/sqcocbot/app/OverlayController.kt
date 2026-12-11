package com.sqcocbot.app

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView

/**
 * Floating start/stop overlay (SYSTEM_ALERT_WINDOW). Phase D: every
 * button drives the SAME shared BotUiState.control as MainActivity and
 * the foreground notification. Start requires a MediaProjection result
 * (MainActivity owns that flow); the overlay toggles pause/stop/end.
 */
class OverlayController(private val context: Context) {

    private var wm: WindowManager? = null
    private var view: View? = null
    private var status: TextView? = null

    fun canDraw(): Boolean = Settings.canDrawOverlays(context)

    fun requestPermission() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun show() {
        if (view != null || !canDraw()) return
        wm = context.getSystemService(WindowManager::class.java)
        val root = LayoutInflater.from(context).inflate(R.layout.overlay_bot, null)
        status = root.findViewById(R.id.overlayStatus)
        root.findViewById<Button>(R.id.overlayToggle).setOnClickListener {
            status?.text = if (CaptureServiceRunning.toggle(context)) "Running" else "Stopped"
        }
        root.findViewById<Button>(R.id.overlayPause).setOnClickListener {
            if (BotUiState.control.state == ControlState.PAUSED) {
                BotUiState.resume()
                status?.text = "Running"
            } else {
                BotUiState.pause()
                status?.text = "Paused"
            }
        }
        root.findViewById<Button>(R.id.overlayStop).setOnClickListener {
            BotUiState.stop(context)
            status?.text = "Stopped"
        }
        root.findViewById<Button>(R.id.overlayEndBattle).setOnClickListener {
            BotUiState.endBattleNow(context)
            status?.text = "Stopped"
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 16; y = 120 }
        // H2 (REA #10): addView throws when the overlay permission was
        // revoked between the check and the call (or the window is
        // gone) — degrade to "no overlay", never crash the caller.
        try {
            wm?.addView(root, params)
            view = root
        } catch (t: Throwable) {
            android.util.Log.w("Overlay", "addView failed: ${t.message}")
            view = null
        }
    }

    fun hide() {
        view?.let { wm?.removeView(it) }
        view = null
    }

    fun setStatus(text: String) {
        status?.text = text
    }
}

/** Overlay toggle: drives the SAME shared control as every other path.
 *  Stopping only flags the control (loop exits after the current step
 *  and CaptureService stopSelf()s from its finally block) — never an
 *  immediate stopService, which would race onDestroy mid-step.
 *  Starting requires a MediaProjection result from MainActivity; the
 *  overlay only stops. Start path lives in MainActivity. */
object CaptureServiceRunning {
    @Volatile
    var isRunning: Boolean = false

    fun toggle(context: Context): Boolean {
        isRunning = !isRunning
        if (!isRunning) {
            BotUiState.stop(context)
        }
        return isRunning
    }
}
