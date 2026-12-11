package com.sqcocbot.app

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import rikka.shizuku.Shizuku

/**
 * G3 Shizuku S0 (BLUEPRINT_V031 §3): availability bridge — mirror of
 * core/shizuku.py (status constants + pure decision, one-for-one).
 *
 * Progressive enhancement rule: the app is 100% functional WITHOUT
 * Shizuku. Every rikka.shizuku call is wrapped — an absent app, a
 * dead binder (daemon killed / reboot) or a pre-v11 install yields a
 * non-ready status, never a crash. The master gate is
 * prefs.shizukuEnabled (default OFF; the Settings UI lands in G5 —
 * the pref is read from the raw store so it works before then).
 *
 * Binder lifecycle (process-death safe): [init] registers the sticky
 * received listener (fires immediately when the binder is already
 * alive — a process restart re-binds without extra wiring) plus the
 * dead listener; [release] unregisters in the service teardown. The
 * api 13.x artifact REMOVED Shizuku.newProcess — shell commands go
 * through a UserService (ShizukuScreencapService), and the provider
 * artifact's ShizukuProvider (manifest) is the callback host the
 * Shizuku app binds back to.
 */

// Status kinds (identical in core/shizuku.py).
const val ST_DISABLED_G3 = "disabled"
const val ST_NOT_INSTALLED_G3 = "not_installed"
const val ST_NOT_STARTED_G3 = "not_started"
const val ST_PERMISSION_G3 = "permission_denied"
const val ST_READY_G3 = "ready"

const val SHIZUKU_MIN_VERSION_G3 = 11
const val SHIZUKU_PKG_G3 = "moe.shizuku.manager"

// Binder lifecycle events handed to the init callback.
const val SH_EVENT_RECEIVED_G3 = "received"
const val SH_EVENT_DEAD_G3 = "dead"

/** Raw probe results (mirror of ShizukuProbe in core/shizuku.py). */
data class ShizukuProbe(
    val installed: Boolean,   // Shizuku app package present (<queries>)
    val binderAlive: Boolean, // Shizuku.pingBinder()
    val versionOk: Boolean,   // !isPreV11() (service version >= 11)
    val permission: Boolean,  // checkSelfPermission() == GRANTED
    val enabled: Boolean,     // prefs.shizukuEnabled master gate
)

/**
 * Pure S0 status decision (mirror of shizuku_status). Order: master
 * gate -> installed -> binder/version -> permission.
 */
fun shizukuStatus(p: ShizukuProbe): String = when {
    !p.enabled -> ST_DISABLED_G3
    !p.installed -> ST_NOT_INSTALLED_G3
    !p.binderAlive || !p.versionOk -> ST_NOT_STARTED_G3
    !p.permission -> ST_PERMISSION_G3
    else -> ST_READY_G3
}

/** Binder lifecycle decision (mirror of binder_received_decision). */
fun binderReceivedDecision(hadBinder: Boolean): String =
    if (hadBinder) "reprobe" else "first_bind"

/**
 * G5: badge tone for the Settings status card (mirror of
 * shizuku_status_tone in core/shizuku.py). Tones match the
 * design-system badge drawables (UiCommon.badge): ready=ok,
 * off=info, missing=bad, needs-action=warn. Unknown kinds degrade
 * to info (never crash the card).
 */
fun shizukuStatusToneG5(status: String): String = when (status) {
    ST_READY_G3 -> "ok"
    ST_DISABLED_G3 -> "info"
    ST_NOT_INSTALLED_G3 -> "bad"
    ST_NOT_STARTED_G3 -> "warn"
    ST_PERMISSION_G3 -> "warn"
    else -> "info"
}

object ShizukuBridge {

    private const val TAG = "ShizukuBridge"

    @Volatile
    private var receivedListener: Shizuku.OnBinderReceivedListener? = null

    @Volatile
    private var deadListener: Shizuku.OnBinderDeadListener? = null

    /** Live probe — every call wrapped (S0 rule: never crash when
     *  Shizuku is absent/dead). */
    fun probe(context: Context, enabled: Boolean): ShizukuProbe {
        var installed = false
        var binder = false
        var versionOk = false
        var permission = false
        try {
            installed = context.packageManager.getPackageInfo(SHIZUKU_PKG_G3, 0) != null
        } catch (t: Throwable) {
            installed = false
        }
        try {
            binder = Shizuku.pingBinder()
        } catch (t: Throwable) {
            binder = false
        }
        if (binder) {
            try {
                versionOk = !Shizuku.isPreV11()
            } catch (t: Throwable) {
                versionOk = false
            }
            try {
                permission = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            } catch (t: Throwable) {
                permission = false
            }
        }
        return ShizukuProbe(installed, binder, versionOk, permission, enabled)
    }

    /** Current status kind (UI-queryable; the G5 settings card renders
     *  the copy from these constants). */
    fun status(context: Context, enabled: Boolean): String =
        shizukuStatus(probe(context, enabled))

    /** True only when every gate passed (capture decisions use this). */
    fun isReady(context: Context, enabled: Boolean): Boolean =
        status(context, enabled) == ST_READY_G3

    /** G5: launch intent for the Shizuku app (Settings "Open Shizuku"
     *  fix link + boot-guide dialog). null when Shizuku is not
     *  installed — the caller then shows the GitHub-APK install note
     *  (there is NO in-app download; guidance text only). Never throws. */
    fun launchIntent(context: Context): android.content.Intent? = try {
        context.packageManager.getLaunchIntentForPackage(SHIZUKU_PKG_G3)
    } catch (t: Throwable) {
        Log.w(TAG, "shizuku launchIntent failed: ${t.message}")
        null
    }

    /** Request the Shizuku permission dialog (runtime-permission style;
     *  the result listener UI lands in G5). Never throws. */
    fun requestPermission(code: Int) {
        try {
            Shizuku.requestPermission(code)
        } catch (t: Throwable) {
            Log.w(TAG, "shizuku requestPermission failed: ${t.message}")
        }
    }

    /** Register binder lifecycle listeners (idempotent — previous ones
     *  are removed first; the sticky received listener fires right
     *  away when the binder is already alive, which makes a process
     *  restart re-bind without extra wiring). [onEvent] receives
     *  SH_EVENT_RECEIVED_G3 / SH_EVENT_DEAD_G3; the caller re-probes. */
    fun init(onEvent: (String) -> Unit) {
        release()
        val recv = Shizuku.OnBinderReceivedListener { onEvent(SH_EVENT_RECEIVED_G3) }
        val dead = Shizuku.OnBinderDeadListener { onEvent(SH_EVENT_DEAD_G3) }
        try {
            Shizuku.addBinderReceivedListenerSticky(recv)
            Shizuku.addBinderDeadListener(dead)
            receivedListener = recv
            deadListener = dead
        } catch (t: Throwable) {
            Log.w(TAG, "binder listener register failed: ${t.message}")
        }
    }

    /** Unregister listeners (service teardown). Never throws. */
    fun release() {
        try {
            receivedListener?.let { Shizuku.removeBinderReceivedListener(it) }
        } catch (t: Throwable) {
            Log.w(TAG, "remove received listener: ${t.message}")
        }
        try {
            deadListener?.let { Shizuku.removeBinderDeadListener(it) }
        } catch (t: Throwable) {
            Log.w(TAG, "remove dead listener: ${t.message}")
        }
        receivedListener = null
        deadListener = null
    }
}