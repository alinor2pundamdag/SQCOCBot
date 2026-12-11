package com.sqcocbot.app

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import kotlin.random.Random

/**
 * Anti-forced-stop + risk-reduction (BLUEPRINT_V03 §8-§9, Phases F4+F5;
 * mirror of core/device.py JitterDevice/AnomalyTracker + core/turn.py).
 *
 * Honest scope: jitter/delays reduce the timing/position fingerprint
 * only — they are NOT evasion and cannot guarantee no-ban (CoC ToS
 * risk remains, blueprint §9/§13). No root/Frida/injection/spoofing.
 */
object Hardening {

    private const val TAG = "Hardening"

    // ---- H1a (BLUEPRINT_V032 §4 H1a): POST_NOTIFICATIONS runtime gate

    /** Notification permission request code (MainActivity). */
    const val REQ_NOTIF_H1A = 1002

    /** A13+ (API 33) gates notifications behind a runtime permission;
     *  an unrequested permission is DENIED by default and every app
     *  notification is hidden (FGS, re-grant, crash, a11y-off). This
     *  decision makes the request once-per-fresh-install; existing
     *  installs that already allowed notifications are never nagged.
     *  Mirrored in core/device.py notifPermissionDecision. */
    const val NOTIF_ASK_G1H = "ask"
    const val NOTIF_GRANTED_G1H = "granted"
    const val NOTIF_OFF_G1H = "off"

    /** Pure decision: request now / do nothing (granted) / do nothing
     *  (A12- or older — no runtime permission exists there). */
    fun notifPermissionDecision(apiLevel: Int, granted: Boolean, askedBefore: Boolean): String {
        if (apiLevel < 33) return NOTIF_GRANTED_G1H // no runtime gate pre-A13
        if (granted) return NOTIF_GRANTED_G1H
        if (askedBefore) return NOTIF_OFF_G1H       // denied after ask: never nag
        return NOTIF_ASK_G1H
    }

    /** Live system state (never throws — API < 33 reports granted). */
    fun notificationsEnabled(context: Context): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm?.areNotificationsEnabled() ?: false
        } else {
            true
        }
    } catch (t: Throwable) {
        true
    }

    /** Fire the runtime request (no-op when already granted / pre-A13).
     *  Called from MainActivity.onCreate + the Onboarding button. */
    fun requestNotifications(context: Context, askIfDeniedBefore: Boolean = true) {
        try {
            val d = notifPermissionDecision(
                Build.VERSION.SDK_INT,
                notificationsEnabled(context),
                !askIfDeniedBefore
            )
            if (d == NOTIF_ASK_G1H &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            ) {
                val activity = context as? android.app.Activity ?: return
                androidx.core.app.ActivityCompat.requestPermissions(
                    activity,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    REQ_NOTIF_H1A
                )
            }
        } catch (t: Throwable) {
            Log.w(TAG, "notification request failed: ${t.message}")
        }
    }

    /** F4 §8: partial WakeLock timeout while running (never indefinite). */
    const val WAKELOCK_TIMEOUT_MS: Long = 4L * 60 * 60 * 1000 // 4h max

    /** Inclusive (lo, hi) with lo<=hi; negatives clamp to 0. */
    fun clampRange(lo: Int, hi: Int): Pair<Int, Int> {
        val a = lo.coerceAtLeast(0); val b = hi.coerceAtLeast(0)
        return if (a <= b) a to b else b to a
    }

    /** Uniform offset in [-jitterPx, +jitterPx] per axis; 0 = off. */
    fun jitterOffset(rng: Random, jitterPx: Int): Pair<Int, Int> {
        val j = jitterPx.coerceAtLeast(0)
        if (j == 0) return 0 to 0
        return rng.nextInt(-j, j + 1) to rng.nextInt(-j, j + 1)
    }

    /** Randomized swipe stroke duration in [lo, hi] (inclusive). */
    fun swipeDurationMs(rng: Random, loMs: Int, hiMs: Int): Int {
        val (lo, hi) = clampRange(loMs, hiMs)
        return if (hi <= lo) lo else rng.nextInt(lo, hi + 1)
    }

    /** Randomized inter-step delay in [lo, hi] (inclusive). */
    fun delayMs(rng: Random, loMs: Int, hiMs: Int): Int {
        val (lo, hi) = clampRange(loMs, hiMs)
        return if (hi <= lo) lo else rng.nextInt(lo, hi + 1)
    }

    /**
     * F4 §8: partial WakeLock with timeout, acquire/release paired.
     * Returns the lock (or null when prefs.wakeLock is off / unavailable).
     * Caller MUST release in a finally block (CaptureService does).
     */
    fun acquireWakeLock(context: Context, enabled: Boolean): PowerManager.WakeLock? {
        if (!enabled) return null
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SQCOCBot:loop").apply {
                setReferenceCounted(false)
                acquire(WAKELOCK_TIMEOUT_MS)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "wake lock unavailable: ${t.message}")
            null
        }
    }

    fun releaseWakeLock(lock: PowerManager.WakeLock?) {
        try {
            if (lock != null && lock.isHeld) lock.release()
        } catch (t: Throwable) {
            Log.w(TAG, "wake lock release failed: ${t.message}")
        }
    }

    /**
     * F4 §8: battery-whitelist onboarding intent. Prefers the direct
     * ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS prompt (package-scoped);
     * falls back to the battery settings list when the direct prompt is
     * unavailable (some OEMs block it). Returns true when an intent fired.
     */
    fun batteryWhitelistIntent(context: Context): Boolean {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(Uri.parse("package:${context.packageName}"))
        if (context.packageManager.resolveActivity(direct, 0) != null) {
            return try {
                context.startActivity(direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            } catch (t: Throwable) {
                Log.w(TAG, "battery prompt failed, falling back: ${t.message}")
                false
            }
        }
        return try {
            context.startActivity(
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        } catch (t: Throwable) {
            Log.w(TAG, "battery settings unavailable: ${t.message}")
            false
        }
    }

    /**
     * F4 §8 / G2 task 2: battery-optimization (DoZE) state — one of the
     * FOUR honest OEM checks. This is the ONLY check this function makes
     * (PowerManager.isIgnoringBatteryOptimizations): it does NOT cover
     * the OEM App Launch manager (Honor/MagicOS kills apps regardless —
     * REA #2). Callers must present it as "DoZE only" (never a single
     * "whitelisted" claim); use [Hardening.oemStatus] for the full
     * per-check state.
     */
    @Deprecated(
        "DoZE-only check — false reassurance when shown as 'whitelisted'. " +
            "Use oemStatus() for the honest per-check view (G2 task 2).",
        ReplaceWith("oemStatus(context).doze")
    )
    fun isBatteryWhitelisted(context: Context): Boolean = dozeCheck(context) == CHECK_OK_G2

    /** DoZE check returning the honest 3-state string (ok/missing). */
    fun dozeCheck(context: Context): String = try {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(context.packageName)) CHECK_OK_G2
        else CHECK_MISSING_G2
    } catch (t: Throwable) {
        CHECK_UNKNOWN_G2
    }

    /**
     * G2 task 1b: app-launch check (Honor/Huawei/Xiaomi managers).
     * No public API exposes the per-app launch state, so the result is
     * always unknown — but the check is honest about it: the UI shows
     * "cannot detect — follow the manual guide" instead of a fake ✓.
     * (Manager presence only decides WHICH guide text to show.)
     */
    fun launchCheck(context: Context): String = CHECK_UNKNOWN_G2

    /**
     * G2 task 1d: best-effort autostart-manager check (Xiaomi/Huawei/
     * Honor variants). No public API exposes the autostart state, so
     * the result is always unknown — the UI says so honestly instead
     * of faking a ✓ (manager presence decides the guide text).
     */
    fun autostartCheck(context: Context): String = CHECK_UNKNOWN_G2

    /**
     * G2 task 2: honest multi-check OEM status (DoZE / app launch /
     * a11y live / autostart). No single "whitelisted" claim — every
     * check reports ok / missing / unknown with its own fix link.
     */
    fun oemStatus(context: Context): OemStatus = oemStatusRaw(
        doze = dozeCheck(context),
        launch = launchCheck(context),
        a11y = if (BotAccessibilityService.isEnabled(context)) CHECK_OK_G2
        else CHECK_MISSING_G2,
        autostart = autostartCheck(context),
    )

    /**
     * G2 task 1b: open the best available OEM guide screen. Walks
     * [oemIntents] (Honor launch manager, Xiaomi autostart, Huawei
     * launch manager, battery-optimization settings) and starts the
     * first that resolves; when none resolve returns false and the
     * caller shows the manual guide text (never a fake success).
     */
    fun oemGuideIntent(context: Context): Boolean {
        val launched = firstResolvable(oemIntents()) { spec ->
            val intent = when (spec.kind) {
                "pkg" -> context.packageManager
                    .getLaunchIntentForPackage(spec.target)
                "cmp" -> Intent().setClassName(
                    spec.target.substringBefore('/'),
                    spec.target.substringAfter('/')
                )
                else -> Intent(spec.target)
            } ?: return@firstResolvable false
            if (context.packageManager.resolveActivity(intent, 0) == null)
                return@firstResolvable false
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            } catch (t: Throwable) {
                Log.w(TAG, "oem guide ${spec.name} failed: ${t.message}")
                false
            }
        }
        return launched != null
    }
}

/**
 * F5 stop-on-anomaly (mirror of core/device.py AnomalyTracker):
 * K consecutive "not_found" scans -> pause + notify, never blind-tap.
 * Any other status resets the streak. K=0 disables.
 */
class AnomalyTracker(var k: Int = 3) {
    var streak: Int = 0
        private set

    fun observe(status: String): Boolean {
        if (k <= 0) return false
        if (status == "not_found") streak++ else streak = 0
        return streak >= k
    }

    fun reset() { streak = 0 }
}

/**
 * F5 device wrapper (mirror of core/device.py JitterDevice):
 * tap offsets ±jitterPx (0 = exact center); swipe midpoint jittered
 * (endpoints untouched) with duration randomized in [swipeMinMs,
 * swipeMaxMs] when the caller passes durationMs=null; an explicit
 * duration is honored as-is.
 *
 * F6 parity fix: the [Device] interface swipe takes a non-null
 * durationMs (default 300), so the interface override below cannot
 * distinguish "caller omitted duration" from "caller passed 300".
 * The nullable overload [swipe] mirrors the Python
 * JitterDevice.swipe(duration_ms=None) exactly: null -> randomized
 * in [swipeMinMs, swipeMaxMs], explicit -> honored verbatim. The
 * interface override delegates to the explicit path (honored), so
 * existing BotSteps call sites that pass 250/300 keep their exact
 * durations through the jitter wrapper instead of being randomized.
 * Callers that want randomization pass null to the overload.
 */
class JitterDevice(
    private val inner: Device,
    private val jitterPx: Int = 6,
    swipeMinMs: Int = 120,
    swipeMaxMs: Int = 380,
    private val rng: Random = Random.Default
) : Device {
    private val swipeRange: Pair<Int, Int> = Hardening.clampRange(swipeMinMs, swipeMaxMs)

    override fun screenshot() = inner.screenshot()

    override fun tap(x: Int, y: Int) {
        val (dx, dy) = Hardening.jitterOffset(rng, jitterPx)
        inner.tap(x + dx, y + dy)
    }

    /**
     * Nullable-duration swipe (mirror of Python
     * JitterDevice.swipe(duration_ms=None)): null randomizes in
     * [swipeMinMs, swipeMaxMs]; an explicit value is honored as-is.
     */
    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int?) {
        val ms = durationMs
            ?: Hardening.swipeDurationMs(rng, swipeRange.first, swipeRange.second)
        val (dx, dy) = Hardening.jitterOffset(rng, jitterPx)
        val mx = (x1 + x2) / 2 + dx
        val my = (y1 + y2) / 2 + dy
        // Two-segment path via the jittered midpoint when the inner
        // device supports it; else a single straight swipe.
        val via = inner as? SwipeViaDevice
        if (via != null) via.swipeVia(x1, y1, mx, my, x2, y2, ms)
        else inner.swipe(x1, y1, x2, y2, ms)
    }

    override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int) {
        // Interface path: duration is explicit (non-null) -> honored.
        swipe(x1, y1, x2, y2, durationMs as Int?)
    }

    override fun waitFor(template: android.graphics.Bitmap, timeoutS: Float, threshold: Float) =
        inner.waitFor(template, timeoutS, threshold)
}

/** Optional two-segment swipe support (BotAccessibilityService path). */
interface SwipeViaDevice {
    fun swipeVia(x1: Int, y1: Int, mx: Int, my: Int, x2: Int, y2: Int, durationMs: Int)
}
