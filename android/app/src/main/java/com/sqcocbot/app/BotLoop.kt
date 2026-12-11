package com.sqcocbot.app

import android.graphics.Bitmap
import android.util.Log
import org.json.JSONObject
import java.io.File
import kotlin.random.Random

/**
 * Kotlin mirror of core/turn.py + core/checkpoint.py + core/control.py.
 *
 * Turn loop: wrap steps (connection guard, rewards) -> RealSteps in order ->
 * support steps. Settings are re-read at EVERY step start
 * (SettingsStore.loadRaw + mergeSettings with the loaded village's raw
 * settings.json on top) — no cross-step cache, mid-run edits apply.
 * Spending steps are checkpointed (checkpoint.json in the village folder)
 * and the watchdog resume guard prevents blind repeats after a crash.
 */
class Checkpoint(private val path: File) {
    var data: JSONObject = load()
        private set

    private fun load(): JSONObject {
        if (!path.exists()) return JSONObject()
        return try { JSONObject(path.readText()) } catch (t: Throwable) { JSONObject() }
    }

    fun save() {
        path.parentFile?.mkdirs()
        val tmp = File(path.parentFile, path.name + ".tmp")
        tmp.writeText(data.toString(2)); tmp.renameTo(path)
    }

    fun markStarted(step: String, inBattle: Boolean = false) {
        data = JSONObject().put("last_step", step).put("last_status", "started")
            .put("in_battle", inBattle).put("at", System.currentTimeMillis() / 1000.0)
        save()
    }

    fun markDone(step: String) {
        data = JSONObject().put("last_step", step).put("last_status", "done")
            .put("in_battle", false).put("at", System.currentTimeMillis() / 1000.0)
        save()
    }

    fun clear() {
        data = JSONObject()
        if (path.exists()) path.delete()
    }
}

enum class ControlState { STOPPED, RUNNING, PAUSED }

private const val TAG = "BotLoop"

/**
 * Pause/stop honored at step boundaries (mirror of core/control.py).
 * Flags are volatile: UI threads (MainActivity, overlay, notification)
 * set them while the loop thread reads them (Phase D threading model).
 */
class BotControl {
    @Volatile
    var state: ControlState = ControlState.STOPPED
        private set
    @Volatile
    private var stopRequested = false
    @Volatile
    private var pauseRequested = false
    @Volatile
    private var endBattleRequested = false

    fun start() {
        state = ControlState.RUNNING
        stopRequested = false; pauseRequested = false; endBattleRequested = false
    }

    fun requestPause() { pauseRequested = true }

    /** Peek without consuming: the driver loop parks on this before
     *  starting a turn (runTurn's start() would otherwise clear it). */
    fun isPauseRequested(): Boolean = pauseRequested

    fun requestStop() { stopRequested = true }

    /** Peek without consuming: the driver loop's pause-park polls this
     *  so Stop requested while paused still exits the loop. */
    fun isStopRequested(): Boolean = stopRequested

    /** Explicit End-battle (overlay/notification): stop after this step. */
    fun requestEndBattle() { endBattleRequested = true }

    fun consumeEndBattle(): Boolean {
        val v = endBattleRequested
        endBattleRequested = false
        return v
    }

    fun atStepBoundary(): Boolean {
        if (stopRequested) { state = ControlState.STOPPED; return false }
        if (pauseRequested) { state = ControlState.PAUSED; return false }
        return state == ControlState.RUNNING
    }

    fun resume() {
        pauseRequested = false
        if (!stopRequested) state = ControlState.RUNNING
    }

    fun stop() {
        state = ControlState.STOPPED
        stopRequested = true
    }
}

class BotLoop(
    private val device: Device,
    private val templates: Map<String, Bitmap> = emptyMap(),
    private val threshold: Float = 0.8f,
    private val settings: SettingsStore,
    private val villages: VillageProfileStore,
    var account: String? = null,
    val checkpoint: Checkpoint? = null,
    val control: BotControl = BotControl(),
    val watchdog: Watchdog = Watchdog(),
    val stats: StatsBook? = null,
    // F3: calibrated per-template thresholds from the active pack.
    val thresholds: Map<String, Float> = emptyMap(),
    // F4 (F3 MEDIUM): calibrated OCR regions from the active pack
    // (TemplateLoader.ocrRects()); empty = full-screen OCR fallback.
    val ocrRects: Map<String, NormRect> = emptyMap(),
    // F5: seeded RNG + injectable sleeper (tests never actually wait).
    val rng: Random = Random.Default,
    val sleeper: (Long) -> Unit = { ms -> try { Thread.sleep(ms) } catch (_: InterruptedException) {} },
    // F5 stop-on-anomaly notify path ("Needs you" pop-up); null = log only.
    val onAnomaly: ((String, Int) -> Unit)? = null,
    // F4: MediaProjection frame-null prompt (consent re-request); the
    // loop pauses instead of spinning when frames stop arriving.
    val onFrameMissing: (() -> Unit)? = null
) {
    private val anomaly = AnomalyTracker()
    val results = mutableListOf<StepResult>()
    var effectiveSettings: JSONObject = JSONObject()
        private set

    /** Re-read every settings file and merge for the loaded village. */
    fun loadSettings(): JSONObject {
        val bot = settings.load("bot")
        val rawApp = settings.loadRaw("app") // unset prefs don't stomp bot.json
        val villageRaw = account?.let { villages.loadSettingsRaw(it) }
        effectiveSettings = settings.mergeSettings(bot, rawApp, villageRaw)
        effectiveSettings.put("_watchdog", watchdog)
        checkpoint?.let { effectiveSettings.put("_checkpoint", it.data) }
        return effectiveSettings
    }

    private fun ctx(): StepContext {
        // F4 (F3 MEDIUM): ocrRects + ocrEnabledFlag were never populated
        // in production (calibrated-region OCR dead, always full-screen).
        // ocrEnabledFlag mirrors prefs.ocrOn; StepContext.ocrEnabled()
        // ANDs it with the live pref, so mid-run edits still apply.
        val prefs = effectiveSettings.optJSONObject("_prefs")
        val ocrOn = prefs?.optBoolean("ocrOn", true) ?: true
        return StepContext(device, effectiveSettings, templates, threshold, account,
            villageAccounts = villages.listAccounts(), stats = stats,
            thresholds = thresholds, ocrRects = ocrRects, ocrEnabledFlag = ocrOn)
    }

    private fun prefInt(name: String, default: Int): Int =
        effectiveSettings.optJSONObject("_prefs")?.optInt(name, default) ?: default

    /**
     * F4 crash guard: a step exception is logged + checkpointed and
     * reported as failed — it never kills the loop thread silently.
     * (Mirror of core/turn.py TurnLoop._execute_guarded.)
     */
    private fun executeGuarded(step: FeatureStep, c: StepContext): StepResult =
        try {
            step.execute(c)
        } catch (t: Throwable) {
            Log.e(TAG, "step ${step.name} crashed", t)
            try {
                val d = checkpoint?.data
                if (d != null) {
                    d.put("last_step", step.name).put("last_status", "crashed")
                        .put("error", t.message ?: t.javaClass.simpleName)
                    checkpoint.save()
                }
            } catch (_: Throwable) { /* checkpoint best-effort */ }
            StepResult(step.name, "failed", detail = "crash guard: ${t.message}")
        }

    /** F5: randomized inter-step delay from prefs range (seeded RNG). */
    private fun interStepDelay(stepName: String) {
        val lo = prefInt("delayMinMs", 300); val hi = prefInt("delayMaxMs", 900)
        val ms = Hardening.delayMs(rng, lo, hi).toLong()
        if (ms > 0) {
            Log.d(TAG, "inter-step delay ${ms}ms after $stepName")
            sleeper(ms)
        }
    }

    /**
     * F5 stop-on-anomaly: K consecutive not_found scans -> pause +
     * notify ("Needs you"), never blind-tap further steps.
     * Returns true when the turn should stop here.
     */
    private fun checkAnomaly(r: StepResult): Boolean {
        anomaly.k = prefInt("anomalyK", 3)
        if (!anomaly.observe(r.status)) return false
        Log.w(TAG, "anomaly: ${anomaly.k} consecutive unknown screens (last=${r.step}) — pausing")
        control.requestPause()
        try { onAnomaly?.invoke(r.step, anomaly.k) } catch (t: Throwable) {
            Log.w(TAG, "onAnomaly callback failed: ${t.message}")
        }
        return true
    }

    fun nextAccount(current: String?): String? {
        val accounts = villages.listAccounts()
        if (accounts.isEmpty()) return null
        val orderArr = effectiveSettings.optJSONObject("villages")?.optJSONArray("order")
        val order = mutableListOf<String>()
        if (orderArr != null) for (i in 0 until orderArr.length()) order += orderArr.optString(i)
        val ordered = rotationOrder(accounts, order)
        if (current == null || current !in ordered) return ordered.firstOrNull()
        return ordered[(ordered.indexOf(current) + 1) % ordered.size]
    }

    fun runTurn(): List<StepResult> {
        control.start()
        val out = mutableListOf<StepResult>()
        loadSettings()
        for (wrap in listOf<FeatureStep>(ConnectionGuardStep(), RewardsStep())) {
            val r = executeGuarded(wrap, ctx())
            out += r; results += r
        }
        for (step in BotSteps.allSteps()) {
            if (!control.atStepBoundary()) break
            loadSettings() // every step start: pick up mid-run edits
            val cp = checkpoint?.data
            if (cp != null && !watchdog.shouldResumeStep(step.name, cp)) {
                val r = StepResult(step.name, "skipped", detail = "watchdog: crash resume guard")
                out += r; results += r
                continue
            }
            val c = ctx()
            val willRun = step.name in BotSteps.SPENDING && step.gate(c)
            if (willRun) checkpoint?.markStarted(step.name)
            val r = executeGuarded(step, c)
            if (willRun) checkpoint?.markDone(step.name)
            out += r; results += r
            if (checkAnomaly(r)) break // F5: pause + notify, no blind taps
            interStepDelay(step.name)  // F5: randomized delay (prefs range)
        }
        return out
    }

    fun runTurns(turns: Int = 1): List<StepResult> {
        val out = mutableListOf<StepResult>()
        repeat(turns.coerceAtLeast(0)) {
            out += runTurn()
            if (control.state != ControlState.RUNNING) return out
        }
        return out
    }

    /**
     * Phase D driver loop (CaptureService loop thread): run turns until
     * stop/pause is honored at a step boundary. Pause parks the loop
     * (polls the shared control) instead of exiting, so Resume from any
     * control path (MainActivity, overlay, notification, Activity Log)
     * continues the SAME loop instance. End-battle stops after the
     * current step. [onStep] is invoked per step result (activity log,
     * status text); [sleepMs] is the inter-turn idle wait.
     */
    fun runLoop(
        maxTurns: Int = Int.MAX_VALUE,
        sleepMs: Long = 1000,
        onStep: ((StepResult) -> Unit)? = null
    ): List<StepResult> {
        val out = mutableListOf<StepResult>()
        var turns = 0
        while (turns < maxTurns) {
            if (control.consumeEndBattle()) break
            // Park while paused: resume() from any control path wakes us.
            // (state flips at a step boundary inside runTurn; the peek
            // covers pause requested before a turn starts.)
            while (control.state == ControlState.PAUSED || control.isPauseRequested()) {
                if (control.consumeEndBattle()) return out
                if (control.isStopRequested()) return out
                try { sleeper(200) } catch (e: Exception) { return out }
            }
            if (control.state != ControlState.RUNNING) break
            // F4: MediaProjection consent lost (frame null) -> prompt the
            // user to re-grant and park, never spin on empty frames.
            if (device.screenshot() == null) {
                Log.w(TAG, "no capture frame (consent lost?) — prompting re-grant, pausing")
                try { onFrameMissing?.invoke() } catch (t: Throwable) {
                    Log.w(TAG, "onFrameMissing callback failed: ${t.message}")
                }
                control.requestPause()
                continue // loop top parks until Resume/Stop
            }
            val before = results.size
            out += runTurn()
            for (i in before until results.size) onStep?.invoke(results[i])
            turns++
            if (control.consumeEndBattle()) break
            if (control.state != ControlState.RUNNING) continue // loop top parks/stops
            try { sleeper(sleepMs) } catch (e: Exception) { break }
        }
        return out
    }
}
