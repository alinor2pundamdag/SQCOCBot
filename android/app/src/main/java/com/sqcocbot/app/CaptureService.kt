package com.sqcocbot.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.io.File
import java.nio.ByteBuffer

/**
 * MediaProjection capture host + bot-loop driver (Phase D wiring).
 *
 * Threading model (three threads, one shared control):
 *  - capture thread (HandlerThread "capture"): ImageReader frames ->
 *    [latestFrame] (volatile Bitmap, latest wins).
 *  - loop thread ("botloop"): TemplateLoader templates -> BotLoop
 *    (per-step loadRaw+merge settings, checkpoint, pause/stop at step
 *    boundaries) -> AndroidDevice (latestFrame + accessibility gestures).
 *  - UI threads (MainActivity, overlay, notification actions): flip the
 *    SAME shared [BotUiState.control] instance; the loop thread honors
 *    pause/stop/end-battle at step boundaries. Closing the UI never
 *    stops the bot (foreground service).
 *
 * Missing templates degrade gracefully (TemplateLoader logs + skips);
 * a missing accessibility service makes taps no-ops (logged), the loop
 * keeps scanning. No placeholder code in this path.
 */
class CaptureService : Service() {

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    @Volatile
    private var loopThread: Thread? = null

    /** G2: a11y monitor ticker (2s poll while the service runs). */
    private var a11yMonitorThread: HandlerThread? = null
    private var a11yMonitorHandler: Handler? = null

    // ---- G3 Shizuku S1: screencap capture source (optional) ----

    /** Screen state for the screencap screen-off guard (screencap
     *  grabs the Keyguard when off — require screen on). Fed by the
     *  existing ACTION_SCREEN_ON/OFF receiver; seeded at start. */
    @Volatile
    private var screenOn: Boolean = true

    /** Binder to the Shizuku screencap UserService (null = not bound). */
    @Volatile
    private var screencapService: IShellScreencap? = null

    /** Consecutive screencap failures (fallback-chain threshold). */
    @Volatile
    private var screencapFails = 0

    /** Raw-format failures (2 -> stay on PNG: stride/rotation drift). */
    @Volatile
    private var screencapRawFails = 0

    /** True once the screencap loop ticked at least once. */
    @Volatile
    private var screencapLoopStarted = false

    /** Rolling screencap latency window (budget 200-400 ms/frame). */
    private val frameLatency = FrameLatency()
    private val shellScreencap = ShellScreencap()

    /** UserService args (tag+version: a version bump restarts the
     *  remote service with the new code). */
    private val screencapArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(this, ShizukuScreencapService::class.java)
        ).tag("sqcoc-screencap").version(2)
    }

    // ---- G4 Shizuku S2: shell input (optional, a11y fallback) ----

    /** Binder to the shell-input/watchdog methods of the same
     *  UserService (null = not bound / not ready). */
    @Volatile
    private var shellService: IShellScreencap? = null

    /** Saved animation scales (restored when input mode ends). */
    @Volatile
    private var savedAnimScales: List<String>? = null

    /** G4 S3: watchdog controller (arm/disarm paired with the loop). */
    private val watchdog = ShellWatchdog {
        postWatchdogFailedNotification(this@CaptureService)
    }

    /** G4 gate fix (#2 HIGH): the real poll driver — a HandlerThread
     *  ticker calling [WatchdogDriver.tick] every POLL_INTERVAL_MS_G4
     *  (pidof via the shell binder -> restartHeadless with backoff).
     *  Before this fix nothing polled: onPoll/pidAlive/restartHeadless
     *  had zero callers and the watchdog never fired.
     *  G5: upMs wires the REAL uptime (ms since armed) into the
     *  healthy-reset decision (stricter ladder reset — note (b)). */
    private var watchdogThread: HandlerThread? = null
    private var watchdogHandler: Handler? = null
    @Volatile
    private var watchdogArmedAtMs: Long = 0L
    private val watchdogDriver = WatchdogDriver(
        watchdog = watchdog,
        pollAlive = {
            val svc = shellService
                ?: throw IllegalStateException("shell binder not bound")
            svc.pidAlive(packageName)
        },
        restart = {
            val svc = shellService ?: return@WatchdogDriver false
            try {
                val r = svc.restartHeadless(packageName, ".CaptureService")
                appendActivityLog(BotUiState.loadedAccount, null,
                    "watchdog headless restart via am ($r)")
                r.isNotEmpty()
            } catch (t: Throwable) {
                Log.w(TAG, "watchdog restartHeadless failed: ${t.message}")
                false
            }
        },
        schedule = { delayMs, action ->
            watchdogHandler?.postDelayed({ action() }, delayMs)
                ?: run(action) // no handler yet: run immediately (defensive)
        },
        upMs = { SystemClock.uptimeMillis() - watchdogArmedAtMs },
    )

    /** UserService connection: binder in -> start the loop; binder
     *  dead -> fallback-chain decision (never spin on a dead source).
     *  H2 (BLUEPRINT_V032 §2): binder callbacks arrive on the MAIN
     *  thread — the whole connected body is wrapped (the loadApp()
     *  reads inside startShellInputIfEnabled/startWatchdogIfEnabled
     *  were the last unguarded main-thread throws). */
    private val screencapConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            screencapService = try {
                IShellScreencap.Stub.asInterface(binder)
            } catch (t: Throwable) {
                Log.w(TAG, "screencap asInterface failed: ${t.message}")
                null
            }
            // G4 S2/S3: the same binder carries the shell-input and
            // watchdog methods (one UserService process).
            shellService = screencapService
            if (screencapService == null) {
                switchToProjectionFallback("screencap binder unusable")
                return
            }
            try {
                startShellInputIfEnabled()
            } catch (t: Throwable) {
                Log.w(TAG, "startShellInputIfEnabled failed: ${t.message}")
            }
            try {
                startWatchdogIfEnabled()
            } catch (t: Throwable) {
                Log.w(TAG, "startWatchdogIfEnabled failed: ${t.message}")
            }
            try {
                startScreencapLoop()
            } catch (t: Throwable) {
                Log.w(TAG, "startScreencapLoop failed: ${t.message}")
                switchToProjectionFallback("screencap loop start failed")
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            screencapService = null
            shellService = null
            onScreencapSourceLost()
        }
    }

    /** G1 #6: frame pool (single-mutable-bitmap reuse, no per-frame churn). */
    private val framePool = FramePool()

    /** G1 #6: throttle capture to ~4fps so the bot loop's frame stays
     *  stable long enough for a template match (no mid-match overwrite). */
    @Volatile
    private var lastFrameMs = 0L

    @Volatile
    var latestFrame: Bitmap? = null
        private set

    @Volatile
    var running: Boolean = false
        private set

    /** The single loop instance driven by every control path. */
    @Volatile
    var botLoop: BotLoop? = null
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // G1 #1 (HIGH): null-Intent guard BEFORE any FGS promotion.
        // v0.3.0 ran startForegroundCompat() before the data==null
        // check, so a sticky re-creation (null Intent, no projection
        // grant) crashed with SecurityException -> "keeps stopping".
        // Now: null Intent -> re-grant prompt, no promotion, STOP_NOT_STICKY.
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val data: Intent? = intent?.getParcelableExtra(EXTRA_DATA)
        val alive = loopThread?.isAlive == true
        // G4 gate fix (#1 BLOCKER): detect the headless restart intent
        // BEFORE the consent guard and hand it to decideOnStart — the
        // headless intent carries no projection extras, so without this
        // the guard fired regrantAndStop() and startHeadless() was dead.
        val headless = intent?.getBooleanExtra(EXTRA_HEADLESS_G4, false) == true ||
            intent?.getStringExtra("action") == ACTION_HEADLESS_G4
        val d = decideOnStart(
            action = when (intent?.action) {
                ACTION_STOP -> ACTION_STOP_G1
                ACTION_PAUSE -> ACTION_PAUSE_G1
                ACTION_RESUME -> ACTION_RESUME_G1
                ACTION_END_BATTLE -> ACTION_END_BATTLE_G1
                else -> null
            },
            dataOk = data != null,
            resultCodeOk = resultCode != 0,
            alive = alive,
            headless = headless,
        )
        when (intent?.action) {
            ACTION_STOP -> {
                // Request only (same contract as ACTION_END_BATTLE):
                // the loop exits after the current step / from the
                // pause-park, then stopSelf()s from its finally block.
                BotUiState.stop(this)
                return START_STICKY
            }
            ACTION_PAUSE -> {
                if (d.stopSelf) return regrantAndStop() // #4 dead-service guard
                BotUiState.pause()
                return START_STICKY
            }
            ACTION_RESUME -> {
                if (d.stopSelf) return regrantAndStop()
                BotUiState.resume()
                return START_STICKY
            }
            ACTION_END_BATTLE -> {
                // Request only: the loop thread consumes end-battle after
                // the current step, exits runLoop, and stopSelf()s from
                // its finally block. An immediate stopSelf() here would
                // race onDestroy against the running step (mid-deploy kill).
                if (d.stopSelf) return regrantAndStop()
                BotUiState.endBattleNow(this)
                return START_STICKY
            }
        }
        // G1 #1: no tray action -> (re)start with projection extras.
        // The null-Intent guard is HERE, before any startForeground call.
        // The headless intent already passed the guard via
        // decideOnStart(headless=true) — needsConsent is false for it.
        if (d.needsConsent) return regrantAndStop()
        return try {
            // G4 S3: headless restart (watchdog `am start-...-service
            // --es action HEADLESS`): no projection extras, so the
            // service runs S1 screencap + S2 shell input with ZERO
            // consent. screencap requires Shizuku ready; without it
            // there is no capture source -> re-grant prompt (never
            // promote FGS without a grant — G1 #1 rule intact).
            if (headless) {
                val headlessPrefs = BotUiState.store(this).loadApp().optJSONObject("prefs")
                val shizukuReady = ShizukuBridge.isReady(
                    this, headlessPrefs?.optBoolean("shizukuEnabled", false) ?: false)
                if (!shizukuReady) {
                    Log.w(TAG, "headless start without Shizuku — re-grant prompt")
                    return regrantAndStop()
                }
                return startHeadless()
            }
            startForegroundCompat()
            val mpm = getSystemService(MediaProjectionManager::class.java)
            // H2 #7 (G3 leak): a second startForegroundService while a
            // projection already exists must stop the OLD projection
            // object first (orphaned grant/display leak).
            try {
                projection?.stop()
            } catch (t: Throwable) {
                Log.w(TAG, "stale projection stop failed: ${t.message}")
            }
            projection = mpm.getMediaProjection(resultCode, data!!)
            // G3 S1: capture-source decision (prefs.captureMethod,
            // default auto). The consent grant exists here (legal
            // start path), so screencap mode keeps the projection
            // object for the mid-run fallback but captures via the
            // Shizuku UserService instead of ImageReader.
            screenOn = getSystemService(PowerManager::class.java)?.isInteractive == true
            val startPrefs = BotUiState.store(this).loadApp().optJSONObject("prefs")
            val capDecision = captureDecision(
                startPrefs?.optString("captureMethod", CAP_AUTO_G3) ?: CAP_AUTO_G3,
                ShizukuBridge.isReady(this, startPrefs?.optBoolean("shizukuEnabled", false) ?: false),
                projection != null,
            )
            if (capDecision.pause) {
                // No usable source (defensive — consent exists here).
                return regrantAndStop()
            }
            if (capDecision.useScreencap) {
                // S0 lifecycle: binder events re-probe; dead binder ->
                // fallback-chain decision (projection or pause).
                ShizukuBridge.init { event ->
                    if (event == SH_EVENT_DEAD_G3) {
                        screencapService = null
                        onScreencapSourceLost()
                    } else {
                        val ready = ShizukuBridge.isReady(
                            this,
                            BotUiState.store(this).loadApp().optJSONObject("prefs")
                                ?.optBoolean("shizukuEnabled", false) ?: false
                        )
                        if (!ready) onScreencapSourceLost()
                    }
                }
                bindScreencapService()
            } else {
                startCapture()
            }
            running = true
            startLoopThread()
            START_STICKY
        } catch (t: Throwable) {
            Log.e(TAG, "capture start failed", t)
            regrantAndStop()
        }
    }

    /**
     * G1 #1/#4 + H1b (BLUEPRINT_V032 §4 H1b): sticky re-creation or
     * tray action on a dead service -> FGS-TIMEOUT FIX.
     *
     * When the service was started with startForegroundService()
     * (consent path, headless boot tap, old `am start-foreground-
     * service` watchdog), the platform demands promotion within ~5 s —
     * stopSelf() ALONE does NOT cancel it
     * (ForegroundServiceDidNotStartInTimeException, the v0.3.1
     * regression class). So: promote specialUse (manifest-declared,
     * needs NO projection grant, cannot fail for permission reasons)
     * WITH the re-grant notification BEFORE stopSelf. When promotion
     * is not owed (plain startService / sticky re-creation) or refused,
     * degrade gracefully (log + notify + stopSelf — worst case is the
     * old timeout behavior, never a new crash class).
     */
    private fun regrantAndStop(): Int {
        // The re-grant notification doubles as the user-facing prompt;
        // the promotion below uses the SAME content under NOTIF_ID.
        postRegrantNotification(this)
        // H1b: ALWAYS attempt the specialUse promotion before stopSelf
        // (the fgsRequired state of a sticky re-creation is unverifiable
        // on MagicOS — promoting is a no-op cost when not owed, and a
        // saved life when it is). specialUse is manifest-declared and
        // needs NO projection grant; a refusal degrades gracefully
        // (log + notify already done + stopSelf — worst case is the old
        // timeout behavior, never a new crash class).
        try {
            promoteRegrantFgs()
        } catch (t: Throwable) {
            Log.w(TAG, "regrant specialUse promotion refused: ${t.message}")
        }
        BootReceiver.recordRunning(this, false)
        stopSelf()
        return START_NOT_STICKY
    }

    /**
     * H1b: promote specialUse FGS with the re-grant notification as
     * content (same channel/ID as the running notification, so the
     * system FGS notification IS the re-grant prompt the user taps).
     * May throw (exotic OEM refusal) — caller catches and degrades.
     */
    private fun promoteRegrantFgs() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "SQCOCBot", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val notif = regrantNotificationForPromotion(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    /**
     * G4 S3: headless start (watchdog restart path). No MediaProjection
     * extras -> no consent, no projection object. Capture runs via the
     * Shizuku UserService (S1 screencap); input via shell `input`
     * (S2). The FGS promotion uses specialUse type (no grant needed —
     * the device-experiment matrix in ARCHITECTURE.md decides the
     * final type on Honor 200 Pro; specialUse has no time cap).
     * Returns START_STICKY so a later crash re-creates the service.
     */
    private fun startHeadless(): Int {
        screenOn = getSystemService(PowerManager::class.java)?.isInteractive == true
        ShizukuBridge.init { event ->
            if (event == SH_EVENT_DEAD_G3) {
                screencapService = null
                onScreencapSourceLost()
            } else {
                val ready = ShizukuBridge.isReady(
                    this,
                    BotUiState.store(this).loadApp().optJSONObject("prefs")
                        ?.optBoolean("shizukuEnabled", false) ?: false
                )
                if (!ready) onScreencapSourceLost()
            }
        }
        bindScreencapService()
        // FGS promotion: specialUse when no grant (headless), media-
        // Projection when the legal start path already promoted.
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "SQCOCBot", NotificationManager.IMPORTANCE_LOW)
            )
            val notif = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("SQCOCBot running (headless)")
                .setSmallIcon(R.drawable.ic_stat_logo)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (t: Throwable) {
            // H1b (BLUEPRINT_V032 §4 H1b): promotion refused (specialUse
            // experiment fails on this device). Under the FGS command
            // family (`am start-foreground-service`, fgsRequired) an
            // unpromoted service detonates ForegroundServiceDidNotStart
            // InTimeException ~5 s later — so STOP and re-prompt via
            // regrantAndStop (it promotes specialUse again with the
            // re-grant content before stopSelf; if THAT is also refused
            // we are no worse than v0.3.1). Under the plain
            // `am start-service` family (the H1b primary) there is no
            // deadline, but without a promotion the FGS notification
            // never shows either: same graceful stop + re-prompt.
            Log.w(TAG, "headless FGS promotion failed: ${t.message}")
            return regrantAndStop()
        }
        running = true
        startLoopThread()
        return START_STICKY
    }

    private fun startCapture() {
        val metrics = resources.displayMetrics
        val w = metrics.widthPixels
        val h = metrics.heightPixels
        val dpi = metrics.densityDpi

        captureThread = HandlerThread("capture").apply { start() }
        captureHandler = Handler(captureThread!!.looper)
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        reader?.setOnImageAvailableListener({ r ->
            val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                // G1 #6: throttle to ~4fps (FRAME_INTERVAL_MS) and reuse
                // pooled bitmaps — no per-frame 10 MB allocation churn.
                // The pool recycles the previous frame only after it
                // stopped being latestFrame, so the bot loop never reads
                // a bitmap that is being overwritten mid-match.
                val now = SystemClock.uptimeMillis()
                if (now - lastFrameMs < FRAME_INTERVAL_MS) return@setOnImageAvailableListener
                lastFrameMs = now
                val plane = image.planes[0]
                val bmp = framePool.acquire(w, h)
                bmp.copyPixelsFromBuffer(plane.buffer)
                val old = latestFrame
                latestFrame = bmp
                framePool.recycle(old)
            } catch (t: Throwable) {
                // G1 #3: a capture-thread crash must never take the
                // process down (that was the "keeps stopping" path).
                Log.e(TAG, "capture frame failed", t)
            } finally {
                image.close()
            }
        }, captureHandler)

        virtualDisplay = projection?.createVirtualDisplay(
            "SQCOCBotCapture", w, h, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader?.surface, null, captureHandler
        )
    }

    // ------------------------------------------------ G3 Shizuku S1

    /** Bind the screencap UserService; when the bind itself fails,
     *  fall back to the projection capture path (never pause while a
     *  source exists — the consent grant is already in hand). */
    private fun bindScreencapService() {
        val ok = try {
            Shizuku.bindUserService(screencapArgs, screencapConnection)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "screencap bind failed: ${t.message}")
            false
        }
        if (!ok) startCapture()
    }

    /** Screencap loop on its own HandlerThread: poll every
     *  [SCREENCAP_INTERVAL_MS_G3] (latency budget 0.2-0.4 s/frame —
     *  the scan loop polls 0.5-1 s, so this is comfortable). Same
     *  FramePool/latestFrame semantics as the ImageReader path. */
    private fun startScreencapLoop() {
        screencapLoopStarted = true
        screencapFails = 0
        // H2 #7 (G3 leak): quit a stale capture thread BEFORE creating
        // the new one — a rebind race must not orphan HandlerThreads.
        captureHandler?.removeCallbacksAndMessages(null)
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
        captureThread = HandlerThread("capture").apply { start() }
        captureHandler = Handler(captureThread!!.looper)
        val metrics = resources.displayMetrics
        val w = metrics.widthPixels
        val h = metrics.heightPixels
        val ticker = object : Runnable {
            override fun run() {
                // H2: capture-thread body wrapped — a settings/binder
                // failure degrades one frame, never the thread/process.
                try {
                    if (!running) {
                        captureHandler?.postDelayed(this, SCREENCAP_INTERVAL_MS_G3)
                        return
                    }
                    // Screen-off guard: skip (never capture the Keyguard).
                    if (!screenCaptureAllowed(screenOn)) {
                        captureHandler?.postDelayed(this, SCREENCAP_INTERVAL_MS_G3)
                        return
                    }
                    val svc = screencapService
                    if (svc == null || !ShizukuBridge.isReady(
                            this@CaptureService,
                            BotUiState.store(this@CaptureService).loadApp()
                                .optJSONObject("prefs")?.optBoolean("shizukuEnabled", false)
                                ?: false
                        )
                    ) {
                        screencapFails++
                        onScreencapSourceLost()
                        captureHandler?.postDelayed(this, SCREENCAP_INTERVAL_MS_G3)
                        return
                    }
                    val fmt = screencapFormatDecision(screencapRawFails)
                    var frame = shellScreencap.capture(svc, w, h, fmt)
                    if (frame == null && fmt == FMT_RAW_G3) {
                        // Raw payload unusable once (stride/rotation):
                        // retry this frame as PNG, then stay on PNG.
                        screencapRawFails++
                        frame = shellScreencap.capture(svc, w, h, FMT_PNG_G3)
                    }
                    if (frame == null) {
                        screencapFails++
                        onScreencapSourceLost()
                    } else {
                        screencapFails = 0
                        frameLatency.record(frame.latencyMs)
                        deliverScreencapFrame(frame, w, h)
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "screencap ticker failed: ${t.message}")
                    screencapFails++
                    onScreencapSourceLost()
                }
                captureHandler?.postDelayed(this, SCREENCAP_INTERVAL_MS_G3)
            }
        }
        captureHandler?.post(ticker)
    }

    /** Swap a screencap payload into [latestFrame] (FramePool reuse:
     *  raw pixels go straight into the pooled bitmap; PNG decodes to
     *  its own bitmap and the old frame returns to the pool). */
    private fun deliverScreencapFrame(frame: ScreencapFrame, w: Int, h: Int) {
        try {
            if (frame.format == FMT_RAW_G3) {
                val bmp = framePool.acquire(w, h)
                bmp.copyPixelsFromBuffer(ByteBuffer.wrap(frame.bytes))
                val old = latestFrame
                latestFrame = bmp
                framePool.recycle(old)
            } else {
                val bmp = BitmapFactory.decodeByteArray(frame.bytes, 0, frame.bytes.size)
                    ?: return
                val old = latestFrame
                latestFrame = bmp
                framePool.recycle(old)
            }
        } catch (t: Throwable) {
            // A capture-thread crash must never take the process down.
            Log.e(TAG, "screencap frame failed", t)
        }
    }

    /** Mid-run source health: binder dead / not ready / payload
     *  failures -> keep polling, switch to projection, or pause. */
    private fun onScreencapSourceLost() {
        if (!screencapLoopStarted) {
            // Binding died before the first frame -> projection path.
            switchToProjectionFallback("screencap never started")
            return
        }
        val d = screencapFailureDecision(
            screencapFails, SCREENCAP_FAIL_THRESHOLD_G3, projection != null
        )
        when (d) {
            SC_KEEP_G3 -> Unit // transient; the loop re-probes next tick
            SC_SWITCH_G3 -> switchToProjectionFallback("screencap failed repeatedly")
            SC_PAUSE_G3 -> {
                BotUiState.control.requestPause()
                BotUiState.statusText = "Needs you: capture source lost"
                appendActivityLog(BotUiState.loadedAccount, null,
                    "screencap source lost — paused (no projection grant)")
            }
        }
    }

    /** Stop the screencap loop and drive the EXISTING projection path
     *  (VirtualDisplay + ImageReader on the live grant; the grant is
     *  one-shot per session, so no new consent is needed here). */
    private fun switchToProjectionFallback(reason: String) {
        // Idempotent: when the projection path is already running
        // (captureThread set + screencap loop stopped), a late
        // binder-dead callback must not rebuild it a second time.
        if (captureThread != null && !screencapLoopStarted) return
        if (captureThread != null) {
            appendActivityLog(BotUiState.loadedAccount, null,
                "screencap -> MediaProjection fallback ($reason)")
        }
        stopScreencapLoop()
        screencapLoopStarted = false
        try {
            startCapture()
        } catch (t: Throwable) {
            Log.w(TAG, "projection fallback failed: ${t.message}")
            BotUiState.control.requestPause()
            BotUiState.statusText = "Needs you: capture source lost"
        }
    }

    /** Tear the screencap loop down (paired with startScreencapLoop). */
    private fun stopScreencapLoop() {
        captureHandler?.removeCallbacksAndMessages(null)
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
    }

    // ------------------------------------------------ G4 Shizuku S2

    /**
     * Shell input setup (BLUEPRINT §3 S2). When prefs.inputMethod
     * allows shell input AND Shizuku is ready: capture the current
     * animation scales (settings get global), set all three to 0
     * (taps land on the settled screen), and build a [ShellInput]
     * that execs `input tap/swipe` through the UserService binder.
     * Restores the saved scales in [restoreAnimations] (called from
     * onDestroy — disable/stop, paired with this).
     *
     * The a11y path stays the fallback: [startShellInputIfEnabled]
     * never disables the accessibility service; the input decision
     * (inputDecision) picks shell-first vs a11y per run.
     */
    private fun startShellInputIfEnabled() {
        val svc = shellService ?: return
        val prefs = BotUiState.store(this).loadApp().optJSONObject("prefs")
        val shizukuReady = ShizukuBridge.isReady(
            this, prefs?.optBoolean("shizukuEnabled", false) ?: false)
        val a11yOn = BotAccessibilityService.isEnabled(this)
        val method = prefs?.optString("inputMethod", IN_AUTO_G4) ?: IN_AUTO_G4
        val d = inputDecision(method, shizukuReady, a11yOn)
        if (!d.useShell) return
        // Capture the user's animation scales BEFORE disabling (the
        // restore returns THESE values, never a hard 1.0).
        // G4 gate fix (#5): a persisted "savedAnimScales" entry (written
        // by restoreAnimations when the binder was dead at a previous
        // stop) WINS over the live capture — the device may still hold
        // the stuck 0.0 scales from that session.
        val persisted = takePersistedAnimScales()
        val saved = persisted ?: try {
            parseSavedScales(ANIM_KEYS_G4.map { svc.exec(arrayOf("settings", "get", "global", it)) })
        } catch (t: Throwable) {
            listOf("1", "1", "1")
        }
        savedAnimScales = saved
        for (cmd in animationsOffCommands()) {
            try {
                svc.exec(cmd.toTypedArray())
            } catch (t: Throwable) {
                Log.w(TAG, "anim off failed: ${t.message}")
            }
        }
        appendActivityLog(BotUiState.loadedAccount, null,
            "shell input active (animations off, scales saved: ${saved.joinToString(",")})")
    }

    /** Restore the saved animation scales (paired with
     *  [startShellInputIfEnabled]; called from onDestroy).
     *
     *  G4 gate fix (#5 MEDIUM): the old code nulled savedAnimScales
     *  BEFORE the `shellService ?: return` — a dead binder at stop
     *  lost the user's scales forever (window/transition/animator
     *  stuck at 0). Now: restore-first-then-null when the binder is
     *  alive; when it is dead, PERSIST the saved scales to prefs
     *  (app.savedAnimScales) so the next shell-input start restores
     *  them instead of capturing the stuck 0.0 scales. */
    private fun restoreAnimations() {
        val saved = savedAnimScales ?: return
        val svc = shellService
        if (svc != null) {
            savedAnimScales = null
            for (cmd in animationsRestoreCommands(saved)) {
                try {
                    svc.exec(cmd.toTypedArray())
                } catch (t: Throwable) {
                    Log.w(TAG, "anim restore failed: ${t.message}")
                }
            }
            appendActivityLog(BotUiState.loadedAccount, null,
                "animations restored (${saved.joinToString(",")})")
        } else {
            // Binder dead: persist for the next start (never lose the
            // user's values), then clear the in-memory copy.
            savedAnimScales = null
            persistSavedAnimScales(saved)
            appendActivityLog(BotUiState.loadedAccount, null,
                "animations NOT restored (binder dead) — scales ${saved.joinToString(",")} persisted for next start")
        }
    }

    /** Consume a persisted "savedAnimScales" entry (written when the
     *  binder was dead at a previous stop); null when absent. The key
     *  is removed once read (single consumption). */
    private fun takePersistedAnimScales(): List<String>? {
        return try {
            val store = BotUiState.store(this)
            val app = store.loadApp()
            val prefs = app.optJSONObject("prefs") ?: return null
            val arr = prefs.optJSONArray("savedAnimScales") ?: return null
            val out = (0 until arr.length()).map { arr.optString(it, "1") }
            if (out.isEmpty()) return null
            prefs.remove("savedAnimScales")
            store.save("app", app)
            out
        } catch (t: Throwable) {
            Log.w(TAG, "anim scales read failed: ${t.message}")
            null
        }
    }

    /** Persist the saved animation scales into app-settings prefs
     *  (key "savedAnimScales": JSON array of strings). */
    private fun persistSavedAnimScales(saved: List<String>) {
        try {
            val store = BotUiState.store(this)
            val app = store.loadApp()
            val prefs = app.optJSONObject("prefs") ?: JSONObject().also { app.put("prefs", it) }
            prefs.put("savedAnimScales", JSONArray(saved))
            store.save("app", app)
        } catch (t: Throwable) {
            Log.w(TAG, "anim scales persist failed: ${t.message}")
        }
    }

    // ------------------------------------------------ G4 Shizuku S3

    /**
     * Watchdog setup (BLUEPRINT §3 S3 + G4 gate fix #2 + H4
     * BLUEPRINT_V032 §4). TWO layers:
     *  (a) H4 REAL: the SHELL-SIDE loop (armWatchdog on the UserService
     *      binder) — a shell process that SURVIVES an OEM kill of the
     *      app; it polls pidof every 10 s and restarts headlessly with
     *      the backoff ladder. The persisted disarm flag (checked every
     *      tick) is the user-stop kill-switch.
     *  (b) app-side WatchdogDriver ticker (HandlerThread, every
     *      POLL_INTERVAL_MS_G4) — DEMOTED to status mirror + the
     *      Shizuku-absent fallback (honest: its pidAlive poll targets
     *      its OWN process — REA #6 — so it cannot observe the app's
     *      death). Both are torn down in onDestroy (paired) — a
     *      user-stopped bot is never resurrected (kill-switch).
     */
    private fun startWatchdogIfEnabled() {
        val prefs = BotUiState.store(this).loadApp().optJSONObject("prefs")
        val shizukuReady = ShizukuBridge.isReady(
            this, prefs?.optBoolean("shizukuEnabled", false) ?: false)
        if (!shizukuReady) return
        // G6 LOW: uptime clock (not wall clock) so NTP/timezone jumps
        // cannot distort the healthy-reset uptime reading.
        watchdogArmedAtMs = SystemClock.uptimeMillis()
        watchdogDriver.start()
        BotApp.shizukuWatchdogActive = true
        // H4: arm the REAL shell-side loop (survives the app process
        // death — the app-side ticker cannot observe it). The binder
        // writes/clears the persisted disarm flag (user-stop kill-switch).
        try {
            shellService?.armWatchdog(packageName, ".CaptureService")
        } catch (t: Throwable) {
            Log.w(TAG, "shell watchdog arm failed: ${t.message}")
        }
        // Ticker thread (paired teardown in onDestroy). H2 #7: quit a
        // stale watchdog thread first (rebind race must not leak one).
        watchdogHandler?.removeCallbacksAndMessages(null)
        watchdogThread?.quitSafely()
        val wdThread = HandlerThread("watchdog").apply { start() }
        watchdogThread = wdThread
        val wdHandler = Handler(wdThread.looper)
        watchdogHandler = wdHandler
        val ticker = object : Runnable {
            override fun run() {
                if (watchdogThread == null) return
                watchdogDriver.tick()
                // G5: keep the Settings-card snapshot in sync (honest
                // display: armed/attempt/last-restart, not a second
                // source of truth).
                WatchdogStatus.sync(watchdog, watchdogDriver)
                watchdogHandler?.postDelayed(this, POLL_INTERVAL_MS_G4)
            }
        }
        watchdogHandler?.post(ticker)
        appendActivityLog(BotUiState.loadedAccount, null,
            "watchdog armed (poll ${POLL_INTERVAL_MS_G4}ms, backoff ${BACKOFF_BASE_MS_G4}ms->${BACKOFF_CAP_MS_G4}ms, max $MAX_RETRIES_G4)")
    }

    /**
     * Loop thread: templates (assets) -> BotLoop -> AndroidDevice.
     * AndroidDevice reads [latestFrame] for screenshots and dispatches
     * tap/swipe through BotAccessibilityService (null-safe: logged no-op
     * when the accessibility service is not connected).
     */
    private fun startLoopThread() {
        if (loopThread?.isAlive == true) return
        // F5: jitter/duration prefs read once at start (mid-run edits to
        // delay/anomaly ranges still apply per step via BotLoop prefs).
        val startPrefs = BotUiState.store(this).loadApp().optJSONObject("prefs")
        val jitterPx = startPrefs?.optInt("jitterPx", 6) ?: 6
        val swipeMin = startPrefs?.optInt("swipeMinMs", 120) ?: 120
        val swipeMax = startPrefs?.optInt("swipeMaxMs", 380) ?: 380
        // G4 S2: input-method decision (auto/input/accessibility).
        // Shell-first when Shizuku is ready (taps survive the OEM
        // a11y-off kill); a11y fallback always works.
        // G4 gate fix (#4 MEDIUM): the decision is re-evaluated PER
        // GESTURE (shellInputForGesture) — a mid-run Shizuku death or
        // a failed `input` exec degrades to a11y on the NEXT gesture,
        // never a silent drop (the old once-at-loop-start decision
        // fixed a dead shellInput for the whole run).
        val inputMethod = inputMethodPref(
            startPrefs?.optString("inputMethod", IN_AUTO_G4) ?: IN_AUTO_G4)
        val shizukuEnabledFlag =
            startPrefs?.optBoolean("shizukuEnabled", false) ?: false
        val metrics = resources.displayMetrics
        val shellInput = ShellInput(
            exec = { cmd ->
                val svc = shellService
                if (svc == null) {
                    false
                } else try {
                    // G4 gate fix (#3 MEDIUM): execChecked returns the
                    // real exit code (-1 = binder/call failed) — the
                    // old `exec(...) != null` was true for every live
                    // binder, so failed taps reported success.
                    // `input` success = exit 0 (stdout is empty).
                    svc.execChecked(cmd.toTypedArray()) == 0
                } catch (t: Throwable) {
                    false
                }
            },
            width = metrics.widthPixels,
            height = metrics.heightPixels,
            jitterPx = jitterPx,
            swipeMinMs = swipeMin.toLong(),
            swipeMaxMs = swipeMax.toLong(),
            screenOn = { screenOn },
        )

        /** Per-gesture shell-input resolution: null -> a11y path.
         *  Re-runs inputDecision every gesture (Shizuku readiness +
         *  a11y state are live), so a mid-run death falls back on the
         *  very next tap. Failed execs surface through ShellInput's
         *  false return -> the caller's a11y fallback. */
        fun shellInputForGesture(): ShellInput? {
            val ready = try {
                ShizukuBridge.isReady(this, shizukuEnabledFlag)
            } catch (t: Throwable) {
                false
            }
            val d = inputDecision(
                inputMethod, ready, BotAccessibilityService.isEnabled(this))
            return if (d.useShell) shellInput else null
        }
        val rawDevice = AndroidDevice(
            frame = { latestFrame },
            tapper = { x, y ->
                // G4 gate fix (#3/#4): shell input first WHEN the
                // per-gesture decision allows it; a failed exec OR a
                // dead/absent decision falls back to a11y on the SAME
                // gesture (never a silent drop).
                val sh = shellInputForGesture()
                val shellOk = sh != null && sh.tap(x.toInt(), y.toInt())
                if (sh != null && !shellOk) {
                    Log.w(TAG, "shell tap($x,$y) failed (${sh.lastReason}) — a11y fallback")
                }
                if (shellOk) {
                    true
                } else {
                    val svc = BotAccessibilityService.get()
                    if (svc == null) {
                        Log.w(TAG, "tap($x,$y) dropped: shell unavailable and a11y not connected")
                        false
                    } else svc.tap(x, y)
                }
            },
            swiper = { x1, y1, x2, y2, ms ->
                val sh = shellInputForGesture()
                val shellOk = sh != null &&
                    sh.swipe(x1.toInt(), y1.toInt(), x2.toInt(), y2.toInt(), ms)
                if (sh != null && !shellOk) {
                    Log.w(TAG, "shell swipe failed (${sh.lastReason}) — a11y fallback")
                }
                if (shellOk) {
                    true
                } else {
                    val svc = BotAccessibilityService.get()
                    if (svc == null) {
                        Log.w(TAG, "swipe dropped: shell unavailable and a11y not connected")
                        false
                    } else svc.swipe(x1, y1, x2, y2, ms)
                }
            },
            swiperVia = { x1, y1, mx, my, x2, y2, ms ->
                val svc = BotAccessibilityService.get()
                if (svc == null) {
                    Log.w(TAG, "swipe dropped: accessibility service not connected")
                    false
                } else svc.swipeVia(x1, y1, mx, my, x2, y2, ms)
            }
        )
        val device: Device = JitterDevice(rawDevice, jitterPx, swipeMin, swipeMax)
        val t = Thread({
            // F4 §8: partial WakeLock while running (prefs.wakeLock,
            // 4h timeout, released in finally — paired acquire/release).
            // G1 #5: keep-alive — a screen-on receiver + a 5-min ticker
            // re-acquire before the 4h timeout expires (no silent stall);
            // screen-off releases (paired), stop releases in finally.
            val wakeEnabled = BotUiState.store(this).loadApp().optJSONObject("prefs")
                ?.optBoolean("wakeLock", true) ?: true
            var wakeLock = Hardening.acquireWakeLock(this, wakeEnabled)
            var lastWakeRefreshMs = 0L
            val wakeThread = HandlerThread("wake").apply { start() }
            val wakeHandler = Handler(wakeThread.looper)
            val screenReceiver = object : BroadcastReceiver() {
                // H2 (BLUEPRINT_V032 §2): main-thread callback — the
                // whole body is wrapped; a settings/lock failure degrades
                // this one screen event, never the process (open-crash
                // doctrine: any single failure degrades a feature).
                override fun onReceive(c: Context?, i: Intent?) {
                    try {
                        if (!running) return
                        val enabled = BotUiState.store(this@CaptureService).loadApp()
                            .optJSONObject("prefs")?.optBoolean("wakeLock", true) ?: true
                        when (i?.action) {
                            Intent.ACTION_SCREEN_OFF -> {
                                // G3: screencap screen-off guard flag
                                // (the loop skips captures while off —
                                // screencap would grab the Keyguard).
                                screenOn = false
                                // Release on screen-off (paired with the
                                // screen-on re-acquire below).
                                Hardening.releaseWakeLock(wakeLock)
                                wakeLock = null
                            }
                            Intent.ACTION_SCREEN_ON -> {
                                // G3: screen back on -> screencap allowed.
                                screenOn = true
                                // Re-acquire if the loop still runs and the
                                // lock is gone/expired (fresh lock: no-op).
                                val held = wakeLock?.isHeld == true
                                val d = wakeRefreshDecision(held, true,
                                    SystemClock.uptimeMillis(), lastWakeRefreshMs, enabled)
                                if (d.reAcquired) {
                                    wakeLock = Hardening.acquireWakeLock(this@CaptureService, true)
                                    lastWakeRefreshMs = d.refreshedAtMs
                                }
                            }
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "screen receiver failed: ${t.message}")
                    }
                }
            }
            ContextCompat.registerReceiver(this, screenReceiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_SCREEN_OFF)
                }, ContextCompat.RECEIVER_NOT_EXPORTED)
            val wakeTicker = object : Runnable {
                override fun run() {
                    // H2: settings read wrapped — a corrupt file degrades
                    // one refresh tick, never the loop/process.
                    try {
                        if (!running) return
                        val enabled = BotUiState.store(this@CaptureService).loadApp()
                            .optJSONObject("prefs")?.optBoolean("wakeLock", true) ?: true
                        val held = wakeLock?.isHeld == true
                        val d = wakeRefreshDecision(held, true,
                            SystemClock.uptimeMillis(), lastWakeRefreshMs, enabled)
                        if (d.reAcquired) {
                            wakeLock = Hardening.acquireWakeLock(this@CaptureService, true)
                            lastWakeRefreshMs = d.refreshedAtMs
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "wake ticker failed: ${t.message}")
                    }
                    wakeHandler.postDelayed(this, WAKE_TICK_MS)
                }
            }
            wakeHandler.postDelayed(wakeTicker, WAKE_TICK_MS)
            // G2 (REA #2): a11y monitor — poll the accessibility service
            // state every 2s while running. MagicOS turns the service off
            // after a kill (taps become no-ops); on disable -> pause the
            // loop (never dead-tap) + re-enable prompt (reuse the
            // onAnomaly/needs-you path).
            val a11yThread = HandlerThread("a11y-monitor").apply { start() }
            a11yMonitorThread = a11yThread
            a11yMonitorHandler = Handler(a11yThread.looper)
            var prevA11yOn: Boolean? = null // null = first tick
            val a11yTicker = object : Runnable {
                override fun run() {
                    if (!running) return
                    val curOn = BotAccessibilityService.isEnabled(this@CaptureService)
                    // G4 S2: when shell input is active, a11y-off does
                    // NOT mean dead taps — `input` injects via the
                    // shell uid regardless (the whole point of S2).
                    // The monitor still warns (notify) but never
                    // pauses while shell input carries the taps.
                    // G4 gate fix (#4): re-evaluated per tick via
                    // shellInputForGesture (the decision is live —
                    // a dead Shizuku means a11y must carry the taps
                    // and the pause guard applies again).
                    val shellActive = shellInputForGesture() != null && screenOn
                    val d = a11yMonitorDecision(prevA11yOn, curOn)
                    prevA11yOn = curOn
                    if (d.notify && !shellActive) {
                        postA11yOffNotification(this@CaptureService)
                    }
                    if (d.pause && !shellActive) {
                        BotUiState.control.requestPause()
                        appendActivityLog(BotUiState.loadedAccount, null,
                            "accessibility off — loop paused (taps would be dead)")
                        BotUiState.statusText = d.statusText
                    }
                    a11yMonitorHandler?.postDelayed(this, A11Y_POLL_INTERVAL_MS_G2)
                }
            }
            a11yMonitorHandler?.postDelayed(a11yTicker, A11Y_POLL_INTERVAL_MS_G2)
            try {
                val store = BotUiState.store(this)
                val villages = BotUiState.villages(this)
                val account = BotUiState.loadedAccount
                // F3: active calibrated pack (prefs.templatePack) wins
                // over shipped defaults; thresholds flow into BotLoop.
                val packProfile = store.loadApp().optJSONObject("prefs")
                    ?.optString("templatePack", "")?.ifEmpty { null }
                val loader = TemplateLoader(
                    assets, packRoot = File(filesDir, "templates/packs"))
                loader.setActivePack(packProfile)
                val templates = loader.loadAll(TemplateLoader.TEMPLATE_NAMES)
                val packThresholds = TemplateLoader.TEMPLATE_NAMES.mapNotNull { n ->
                    loader.packEntry(n)?.let { n to it.threshold }
                }.toMap()
                // F4 (F3 MEDIUM): calibrated OCR regions from the pack.
                val packOcrRects = loader.ocrRects()
                Log.i(TAG, "templates loaded=${templates.size} missing=${loader.missingNames.size}")
                val checkpoint = account?.let {
                    Checkpoint(File(villages.dir(it), "checkpoint.json"))
                }
                val stats = account?.let {
                    StatsBook(File(villages.dir(it), "stats.jsonl"))
                }
                val loop = BotLoop(
                    device = device,
                    templates = templates,
                    settings = store,
                    villages = villages,
                    account = account,
                    checkpoint = checkpoint,
                    control = BotUiState.control, // SAME instance as every control path
                    stats = stats,
                    thresholds = packThresholds,
                    ocrRects = packOcrRects,
                    onAnomaly = { step, k ->
                        appendActivityLog(account, null,
                            "anomaly: $k unknown screens (last=$step) — paused, needs you")
                        BotUiState.statusText = "Needs you: unknown screen ($step)"
                    },
                    onFrameMissing = {
                        appendActivityLog(account, null,
                            "capture frame missing — re-grant screen capture to resume")
                        BotUiState.statusText = "Needs you: re-grant screen capture"
                    }
                )
                botLoop = loop
                loop.runLoop { result ->
                    appendActivityLog(account, result)
                    BotUiState.statusText = "${result.step}: ${result.status}"
                }
            } catch (t: Throwable) {
                Log.e(TAG, "bot loop crashed", t)
                appendActivityLog(BotUiState.loadedAccount, null, "loop crash: ${t.message}")
            } finally {
                // G1 #5: tear down the wake keep-alive, then release the
                // (possibly re-acquired) lock — paired acquire/release.
                try {
                    unregisterReceiver(screenReceiver)
                } catch (t: Throwable) {
                    Log.w(TAG, "screen receiver unregister: ${t.message}")
                }
                wakeHandler.removeCallbacksAndMessages(null)
                wakeThread.quitSafely()
                // G2: tear down the a11y monitor (paired with its start).
                a11yMonitorHandler?.removeCallbacksAndMessages(null)
                a11yMonitorThread?.quitSafely()
                a11yMonitorHandler = null
                a11yMonitorThread = null
                Hardening.releaseWakeLock(wakeLock)
                running = false
                BotUiState.control.stop()
                BotUiState.statusText = "Stopped"
                // Sole stopSelf for loop-driven exits (stop / end-battle /
                // crash): runs on the loop thread after runLoop returned,
                // i.e. after the current step finished — never mid-step.
                stopSelf()
            }
        }, "botloop")
        loopThread = t
        t.start()
    }

    /** One JSON line per step result into the village activity.log.
     *  G3 (G2 LOW): via the locked ActivityLogWriter — three threads
     *  (crash handler, botloop, UI clear) share this file. */
    private fun appendActivityLog(account: String?, result: StepResult?, note: String? = null) {
        if (account == null) return
        try {
            val dir = BotUiState.villages(this).dir(account)
            val ev = JSONObject()
                .put("at", System.currentTimeMillis() / 1000.0)
                .put("level", if (result?.status == "failed") "warn" else "info")
                .put("category", result?.step ?: "system")
                .put("text", note ?: "${result?.step} ${result?.status} taps=${result?.taps} ${result?.detail}")
            ActivityLogWriter.append(dir, "activity.log", ev.toString())
        } catch (t: Throwable) {
            Log.w(TAG, "activity log append failed: ${t.message}")
        }
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "SQCOCBot", NotificationManager.IMPORTANCE_LOW)
        )
        // Tray equivalent: foreground notification with Pause/Resume/Stop/
        // End-battle actions, all driving the SAME shared control.
        // Closing the UI never stops the bot.
        fun actionIntent(code: Int, action: String) = android.app.PendingIntent.getService(
            this, code,
            Intent(this, CaptureService::class.java).setAction(action),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("SQCOCBot running")
            .setSmallIcon(R.drawable.ic_stat_logo)
            .addAction(R.drawable.ic_c_pause, "Pause", actionIntent(1, ACTION_PAUSE))
            .addAction(R.drawable.ic_c_play, "Resume", actionIntent(2, ACTION_RESUME))
            .addAction(R.drawable.ic_c_stop, "Stop", actionIntent(0, ACTION_STOP))
            .addAction(R.drawable.ic_i_bolt, "End battle", actionIntent(3, ACTION_END_BATTLE))
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        running = false
        BotUiState.control.stop()
        loopThread?.interrupt()
        // G3: tear the screencap source down (paired with its start).
        stopScreencapLoop()
        // G4 S2: restore the user's animation scales (paired with
        // startShellInputIfEnabled — never clobber non-zero values).
        restoreAnimations()
        // G4 S3 + gate fix #2: KILL-SWITCH — disarm the driver and
        // tear the poll ticker down (paired with startWatchdogIfEnabled)
        // so a user-stopped bot is NEVER resurrected.
        watchdogDriver.stop()
        WatchdogStatus.disarm() // G5: Settings card shows disarmed (paired with the ticker)
        watchdogHandler?.removeCallbacksAndMessages(null)
        watchdogHandler = null
        watchdogThread?.quitSafely()
        watchdogThread = null
        BotApp.shizukuWatchdogActive = false
        // H4: the SHELL-side loop gets the persisted kill-switch too —
        // it outlives this process, so ONLY an explicit disarm here
        // (or Shizuku's own death) stops it. A user-stopped bot is
        // never resurrected by the shell-side watchdog either.
        try {
            shellService?.disarmWatchdog()
        } catch (t: Throwable) {
            Log.w(TAG, "shell watchdog disarm failed: ${t.message}")
        }
        try {
            if (screencapService != null) {
                Shizuku.unbindUserService(screencapArgs, screencapConnection, true)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "screencap unbind failed: ${t.message}")
        }
        screencapService = null
        shellService = null
        ShizukuBridge.release()
        virtualDisplay?.release()
        reader?.close()
        projection?.stop()
        captureThread?.quitSafely()
        framePool.releaseAll()
        // G1 #4: cancel the running notification when the service dies,
        // so a later tray tap can never find a zombie service (the
        // action guard in onStartCommand is the second layer).
        getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "CaptureService"

        /** G1 #6: throttle capture to ~4fps (frame stable for matching). */
        private const val FRAME_INTERVAL_MS = 250L

        /** G1 #5: wake keep-alive tick interval (5 min). */
        private const val WAKE_TICK_MS = 5 * 60 * 1000L

        /** Running service instance (F3 wizard reads latestFrame). */
        @Volatile
        private var instance: CaptureService? = null

        /** Latest captured frame for the calibration wizard, or null
         *  when capture is not running. */
        fun latestFrameForUi(): Bitmap? = instance?.latestFrame

        /**
         * G1 #1/#4: post the "re-grant capture" notification (tap ->
         * MainActivity MediaProjection flow). Used by the sticky
         * re-creation guard and the dead-service action guard.
         */
        fun postRegrantNotification(context: Context) {
            try {
                val nm = context.getSystemService(NotificationManager::class.java)
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "SQCOCBot", NotificationManager.IMPORTANCE_DEFAULT)
                )
                val launch = Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val pi = android.app.PendingIntent.getActivity(
                    context, 0, launch,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                        android.app.PendingIntent.FLAG_IMMUTABLE
                )
                val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                    .setContentTitle(REGRAIN_TITLE_G1)
                    .setContentText(REGRAIN_TEXT_G1)
                    .setSmallIcon(R.drawable.ic_stat_logo)
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build()
                nm.notify(NOTIF_REGRANT, notif)
            } catch (t: Throwable) {
                Log.w(TAG, "re-grant notification failed: ${t.message}")
            }
        }

        /**
         * H1b: the re-grant notification OBJECT for the specialUse FGS
         * promotion in regrantAndStop — same content as the posted
         * prompt (tap -> MainActivity consent flow). The promoted copy
         * lives under NOTIF_ID (sacrificial: onDestroy cancels it);
         * the durable prompt was already posted under NOTIF_REGRANT,
         * so the user always keeps a tappable re-grant notification.
         */
        fun regrantNotificationForPromotion(context: Context): Notification {
            val launch = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pi = android.app.PendingIntent.getActivity(
                context, 0, launch,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                    android.app.PendingIntent.FLAG_IMMUTABLE
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(REGRAIN_TITLE_G1)
                .setContentText(REGRAIN_TEXT_G1)
                .setSmallIcon(R.drawable.ic_stat_logo)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
        }

        /**
         * G2 (REA #2): post the "accessibility off — taps are dead"
         * notification (tap -> MainActivity where the user re-enables
         * the service). Posted by the 2s a11y monitor when the service
         * is disabled while the bot expects control.
         */
        fun postA11yOffNotification(context: Context) {
            try {
                val nm = context.getSystemService(NotificationManager::class.java)
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "SQCOCBot", NotificationManager.IMPORTANCE_DEFAULT)
                )
                val launch = Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val pi = android.app.PendingIntent.getActivity(
                    context, 0, launch,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                        android.app.PendingIntent.FLAG_IMMUTABLE
                )
                val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                    .setContentTitle(A11Y_NOTIF_TITLE_G2)
                    .setContentText(A11Y_NOTIF_TEXT_G2)
                    .setSmallIcon(R.drawable.ic_stat_logo)
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build()
                nm.notify(NOTIF_A11Y, notif)
            } catch (t: Throwable) {
                Log.w(TAG, "a11y-off notification failed: ${t.message}")
            }
        }

        /**
         * G4 S3: post the "watchdog gave up" notification (tap ->
         * MainActivity). Posted by the shell-side watchdog when the
         * restart attempts hit MAX_RETRIES (bounded, never infinite).
         */
        fun postWatchdogFailedNotification(context: Context) {
            try {
                val nm = context.getSystemService(NotificationManager::class.java)
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "SQCOCBot", NotificationManager.IMPORTANCE_DEFAULT)
                )
                val launch = Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val pi = android.app.PendingIntent.getActivity(
                    context, 0, launch,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                        android.app.PendingIntent.FLAG_IMMUTABLE
                )
                val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                    .setContentTitle(WD_FAILED_TITLE_G4)
                    .setContentText(WD_FAILED_TEXT_G4)
                    .setSmallIcon(R.drawable.ic_stat_logo)
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build()
                nm.notify(NOTIF_WD_FAILED, notif)
            } catch (t: Throwable) {
                Log.w(TAG, "watchdog-failed notification failed: ${t.message}")
            }
        }

        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"
        const val ACTION_STOP = "com.sqcocbot.app.ACTION_STOP"
        const val ACTION_PAUSE = "com.sqcocbot.app.ACTION_PAUSE"
        const val ACTION_RESUME = "com.sqcocbot.app.ACTION_RESUME"
        const val ACTION_END_BATTLE = "com.sqcocbot.app.ACTION_END_BATTLE"

        /** G4 S3: headless-restart flag (watchdog `am start-...`
         *  passes it as an extra AND as the "action" string extra). */
        const val EXTRA_HEADLESS_G4 = "headless"
        private const val CHANNEL_ID = "sqcocbot"
        private const val NOTIF_ID = 1
        private const val NOTIF_REGRANT = 4
        private const val NOTIF_A11Y = 5
        private const val NOTIF_WD_FAILED = 6
    }
}

/**
 * G1 #6: single-mutable-bitmap capture pool (mirror of core/crash.py
 * FramePool). The capture loop recycles the previous frame back into
 * the pool after it stopped being latestFrame; latestFrame always holds
 * a bitmap the bot loop may read safely. acquire() reuses a pooled
 * bitmap when available (no per-frame 10 MB allocation churn at 1080p).
 *
 * Note on semantics: a recycled bitmap is only ever handed back out by
 * a LATER acquire() call, so the frame the bot loop currently holds is
 * never overwritten underneath a match (the old frame is recycled only
 * after latestFrame was replaced).
 */
class FramePool {
    private var pooled: Bitmap? = null
    private var reuses = 0
    private var allocations = 0

    /** Reuse a pooled bitmap when available, else allocate a fresh one.
     *  The returned bitmap is NOT recycled while latestFrame references
     *  it — the caller recycles the previous frame via [recycle]. */
    fun acquire(w: Int, h: Int): Bitmap {
        val old = pooled
        pooled = null
        if (old != null) {
            reuses++
            return old
        }
        allocations++
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    }

    /** Return a frame that is no longer latestFrame to the pool. */
    fun recycle(bmp: Bitmap?) {
        if (bmp != null && pooled == null) pooled = bmp
    }

    /** Drop the pooled bitmap (service destroy). */
    fun releaseAll() {
        pooled?.recycle()
        pooled = null
    }

    fun reuseCount(): Int = reuses
    fun allocCount(): Int = allocations
}
