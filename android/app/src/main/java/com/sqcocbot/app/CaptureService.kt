package com.sqcocbot.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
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
import android.util.Log
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import java.io.File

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
        when (intent?.action) {
            ACTION_STOP -> {
                // Request only (same contract as ACTION_END_BATTLE):
                // the loop exits after the current step / from the
                // pause-park, then stopSelf()s from its finally block.
                BotUiState.stop(this)
                return START_STICKY
            }
            ACTION_PAUSE -> {
                BotUiState.pause()
                return START_STICKY
            }
            ACTION_RESUME -> {
                BotUiState.resume()
                return START_STICKY
            }
            ACTION_END_BATTLE -> {
                // Request only: the loop thread consumes end-battle after
                // the current step, exits runLoop, and stopSelf()s from
                // its finally block. An immediate stopSelf() here would
                // race onDestroy against the running step (mid-deploy kill).
                BotUiState.endBattleNow(this)
                return START_STICKY
            }
        }
        startForegroundCompat()
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val data: Intent? = intent?.getParcelableExtra(EXTRA_DATA)
        if (data == null || resultCode == 0) {
            stopSelf()
            return START_NOT_STICKY
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        projection = mpm.getMediaProjection(resultCode, data)
        startCapture()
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
                val plane = image.planes[0]
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(plane.buffer)
                latestFrame = bmp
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
        val rawDevice = AndroidDevice(
            frame = { latestFrame },
            tapper = { x, y ->
                val svc = BotAccessibilityService.get()
                if (svc == null) {
                    Log.w(TAG, "tap($x,$y) dropped: accessibility service not connected")
                    false
                } else svc.tap(x, y)
            },
            swiper = { x1, y1, x2, y2, ms ->
                val svc = BotAccessibilityService.get()
                if (svc == null) {
                    Log.w(TAG, "swipe dropped: accessibility service not connected")
                    false
                } else svc.swipe(x1, y1, x2, y2, ms)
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
            val wakeEnabled = BotUiState.store(this).loadApp().optJSONObject("prefs")
                ?.optBoolean("wakeLock", true) ?: true
            val wakeLock = Hardening.acquireWakeLock(this, wakeEnabled)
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

    /** One JSON line per step result into the village activity.log. */
    private fun appendActivityLog(account: String?, result: StepResult?, note: String? = null) {
        if (account == null) return
        try {
            val dir = BotUiState.villages(this).dir(account)
            dir.mkdirs()
            val ev = JSONObject()
                .put("at", System.currentTimeMillis() / 1000.0)
                .put("level", if (result?.status == "failed") "warn" else "info")
                .put("category", result?.step ?: "system")
                .put("text", note ?: "${result?.step} ${result?.status} taps=${result?.taps} ${result?.detail}")
            File(dir, "activity.log").appendText(ev.toString() + "\n")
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
        virtualDisplay?.release()
        reader?.close()
        projection?.stop()
        captureThread?.quitSafely()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "CaptureService"

        /** Running service instance (F3 wizard reads latestFrame). */
        @Volatile
        private var instance: CaptureService? = null

        /** Latest captured frame for the calibration wizard, or null
         *  when capture is not running. */
        fun latestFrameForUi(): Bitmap? = instance?.latestFrame
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"
        const val ACTION_STOP = "com.sqcocbot.app.ACTION_STOP"
        const val ACTION_PAUSE = "com.sqcocbot.app.ACTION_PAUSE"
        const val ACTION_RESUME = "com.sqcocbot.app.ACTION_RESUME"
        const val ACTION_END_BATTLE = "com.sqcocbot.app.ACTION_END_BATTLE"
        private const val CHANNEL_ID = "sqcocbot"
        private const val NOTIF_ID = 1
    }
}
