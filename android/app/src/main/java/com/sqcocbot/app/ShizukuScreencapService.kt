package com.sqcocbot.app

import java.io.File

/**
 * G3 Shizuku S1 + G4 Shizuku S2/S3 + H4 (BLUEPRINT_V032 §4): the
 * screencap + input + watchdog UserService.
 *
 * This class runs in the SHIZUKU SERVER PROCESS as shell (uid 2000)
 * or root (uid 0) — NOT in the app process. Quirks (REA §B.1/B.6):
 * no registerReceiver/getContentResolver here, plain Java only, and
 * the api 13.x artifact removed Shizuku.newProcess so a UserService
 * is the canonical way to run shell commands.
 *
 * G3 S1: executes `screencap` and writes the payload to
 * /data/local/tmp; the app process reads the file back (data path =
 * device-experiment item: SELinux read of the shell-written file
 * from untrusted_app — when blocked, the capture loop's fallback
 * chain covers it, no crash).
 *
 * G4 S2: [exec] runs one shell command argv (the `input tap/swipe`
 * + `settings put/get global` families) and returns stdout.
 *
 * G4 S3 + H4: the REAL watchdog. The app-side WatchdogDriver polls
 * its OWN process via pidAlive — REA #6: always true, the restart
 * branch unreachable. The shell-side loop below runs in THIS process
 * (a shell process, not the app), so it SURVIVES an OEM kill of the
 * app: while armed it polls pidof every 10 s and restarts the bot
 * headlessly (`am start-service` family) with the 1s→60s backoff
 * ladder. KILL-SWITCH: the user-stop disarm flag is PERSISTED to a
 * shell-owned file (checked every tick, survives app restarts) — a
 * user-stopped bot is NEVER resurrected. Teardown: the loop exits on
 * disarm/flag/budget; a fresh arm starts a fresh loop.
 *
 * Returns "" / false on any failure (never throws across the binder).
 */
class ShizukuScreencapService : IShellScreencap.Stub() {

    override fun capture(format: Int, width: Int, height: Int): String {
        val png = format == 1
        val path = TMP_PREFIX_G3 + if (png) ".png" else ".raw"
        val cmd = if (png) {
            listOf("screencap", "-p", path)
        } else {
            listOf("screencap", path)
        }
        return try {
            val proc = ProcessBuilder(cmd).start()
            val code = proc.waitFor()
            val f = File(path)
            if (code == 0 && f.length() > 0) path else ""
        } catch (t: Throwable) {
            ""
        }
    }

    override fun exec(argv: Array<String>): String {
        if (argv.isEmpty()) return ""
        return try {
            val proc = ProcessBuilder(argv.toList()).start()
            val out = proc.inputStream.bufferedReader().use { it.readText() }
            val code = proc.waitFor()
            if (code == 0) out.trim() else ""
        } catch (t: Throwable) {
            ""
        }
    }

    override fun execChecked(argv: Array<String>): Int {
        if (argv.isEmpty()) return -1
        return try {
            val proc = ProcessBuilder(argv.toList()).start()
            // Drain stdout so the process cannot block on a full pipe.
            proc.inputStream.bufferedReader().use { it.readText() }
            proc.waitFor()
        } catch (t: Throwable) {
            -1
        }
    }

    override fun pidAlive(pkg: String): Boolean {
        return try {
            val proc = ProcessBuilder(listOf("pidof", pkg)).start()
            val out = proc.inputStream.bufferedReader().use { it.readText() }
            val code = proc.waitFor()
            code == 0 && out.isNotBlank()
        } catch (t: Throwable) {
            false
        }
    }

    override fun restartHeadless(pkg: String, service: String): String {
        // H1b (BLUEPRINT_V032 §4): PRIMARY is plain `am start-service`
        // (NO fgsRequired). The service self-promotes specialUse inside
        // onStartCommand; a plain start carries no ~5s promotion
        // deadline, so a refused promotion can never detonate the
        // ForegroundServiceDidNotStartInTimeException timeout class.
        val primary = listOf(
            "am", "start-service", "-n",
            "$pkg/$service", "--es", "action", "HEADLESS"
        )
        if (runOk(primary)) return "service"
        // Last resort: FGS-family start (fgsRequired, shell uid is
        // normally exempt from the background-FGS-start restriction).
        val fallback = listOf(
            "am", "start-foreground-service", "-n",
            "$pkg/$service", "--es", "action", "HEADLESS"
        )
        return if (runOk(fallback)) "fgs" else ""
    }

    // ------------------------------------------------ H4 shell-side watchdog

    override fun armWatchdog(pkg: String, service: String) {
        try {
            // Clear the persisted user-stop flag (a fresh arm always
            // supersedes a previous stop), then (re)start the loop.
            wdDisarmFile?.delete()
            val old = wdLoopThread
            if (old != null && old.isAlive) {
                wdLoopStop = true
                try {
                    old.interrupt()
                } catch (t: Throwable) {
                    // Best effort; the loop checks the flag each tick.
                }
            }
            wdLoopStop = false
            val loop = ShellWatchLoop(
                pkg = pkg,
                service = service,
                stopFlag = { wdLoopStop },
                pidAlive = { p -> pidOf(p) },
                restart = { p, s -> restartCmd(p, s).isNotEmpty() },
                disarmFlag = { wdDisarmFile?.exists() == true },
            )
            wdLoopThread = Thread(loop, "sqcoc-shell-watchdog")
            wdLoopThread?.start()
        } catch (t: Throwable) {
            // Never throw across the binder.
        }
    }

    override fun disarmWatchdog() {
        try {
            wdLoopStop = true
            // Persist the kill-switch: the file survives app restarts,
            // so a stopped bot is NEVER resurrected (checked each tick).
            val f = wdDisarmFile ?: return
            try {
                f.writeText("disarmed")
            } catch (t: Throwable) {
                // File layer hiccup: the in-memory flag still stops
                // the live loop; next arm clears the file anyway.
            }
        } catch (t: Throwable) {
            // Never throw across the binder.
        }
    }

    private fun runOk(cmd: List<String>): Boolean = try {
        val proc = ProcessBuilder(cmd).start()
        proc.waitFor() == 0
    } catch (t: Throwable) {
        false
    }

    /** Pure shell-side watchdog loop (mirror of ShellWatchLoop in
     *  core/watchdog_restart.py). Runs on the armWatchdog thread:
     *  while armed -> pidof -> if dead -> headless restart with the
     *  backoff ladder; the persisted disarm flag is checked EVERY
     *  tick (user stop is honored mid-loop); bounded by maxRetries
     *  then the loop exits (the app-side notification covers user
     *  feedback — a shell process cannot post notifications).
     *
     *  The app-side WatchdogDriver stays the Shizuku-absent fallback
     *  (honest: it cannot observe its own process death — REA #6). */
    internal class ShellWatchLoop(
        private val pkg: String,
        private val service: String,
        private val stopFlag: () -> Boolean,
        private val pidAlive: (String) -> Boolean,
        private val restart: (String, String) -> Boolean,
        private val disarmFlag: () -> Boolean,
        private val sleep: (Long) -> Unit = { ms ->
            try {
                Thread.sleep(ms)
            } catch (t: Throwable) {
                // Interrupted: the loop checks stopFlag and exits.
            }
        },
        private val intervalMs: Long = POLL_INTERVAL_MS_G4,
        private val maxRetries: Int = MAX_RETRIES_G4,
    ) : Runnable {

        override fun run() {
            var state = WdStateG4()
            var aliveStreakMs = 0L
            while (!stopFlag()) {
                try {
                    if (disarmFlag()) return // user stop: never resurrect
                    val alive = pidAlive(pkg)
                    aliveStreakMs = if (alive) aliveStreakMs + intervalMs else 0L
                    // Healthy-reset (G5 note b): a service that is back
                    // but not yet continuously healthy keeps the ladder.
                    if (alive && state.attempt > 0 &&
                        !healthyResetDecisionG4(aliveStreakMs, attempt = state.attempt)
                    ) {
                        sleep(intervalMs)
                        continue
                    }
                    val tick = watchdogTickG4(alive, true, state, maxRetries)
                    when (tick.action) {
                        "restart" -> {
                            sleep(tick.delayMs)
                            restart(pkg, service) // budget: dead polls, not success
                        }
                        // The shell side cannot notify; FAILED/DISARMED
                        // state + loop exit. App-side notif covers feedback.
                        "notify_fail", "disarm" -> return
                        else -> Unit
                    }
                    sleep(intervalMs)
                } catch (t: Throwable) {
                    // Unobservable shell state: keep polling, burn nothing.
                    sleep(intervalMs)
                }
            }
        }
    }

    /** pidof probe (companion-level helper; the loop calls it via the
     *  injected lambda — keeps ShellWatchLoop free of ProcessBuilder). */
    private fun pidOf(pkg: String): Boolean = try {
        val proc = ProcessBuilder(listOf("pidof", pkg)).start()
        val out = proc.inputStream.bufferedReader().use { it.readText() }
        proc.waitFor() == 0 && out.isNotBlank()
    } catch (t: Throwable) {
        false
    }

    /** Headless restart command (H1b primary first; "service" | "fgs"). */
    private fun restartCmd(pkg: String, service: String): String = try {
        val primary = listOf(
            "am", "start-service", "-n",
            "$pkg/$service", "--es", "action", "HEADLESS"
        )
        val p = ProcessBuilder(primary).start()
        if (p.waitFor() == 0) {
            "service"
        } else {
            val fallback = listOf(
                "am", "start-foreground-service", "-n",
                "$pkg/$service", "--es", "action", "HEADLESS"
            )
            val f = ProcessBuilder(fallback).start()
            if (f.waitFor() == 0) "fgs" else ""
        }
    } catch (t: Throwable) {
        ""
    }

    companion object {
        /** Shell-owned scratch prefix (world-traversable, 0644 files).
         *  Renamed from TMP_DIR_G3 (G3 gate note: it is a file-prefix,
         *  not a directory — /data/local/tmp always exists, no mkdir). */
        const val TMP_PREFIX_G3 = "/data/local/tmp/sqcocbot_screencap"

        /** H4: persisted user-stop kill-switch flag (shell-owned,
         *  checked every loop tick; survives app restarts). */
        const val DISARM_FILE_G4 = "/data/local/tmp/sqcocbot_watchdog_disarm"

        // Test seams (binder methods stay instance-level; the loop
        // state lives per armWatchdog call — a fresh arm = fresh loop).
        @Volatile
        internal var wdLoopThread: Thread? = null
        @Volatile
        internal var wdLoopStop: Boolean = false
        @Volatile
        internal var wdDisarmFile: File? = File(DISARM_FILE_G4)

        /** Test seam: disarm-file path override (set before armWatchdog). */
        fun setDisarmFileForTest(f: File?) {
            wdDisarmFile = f
        }
    }
}