package com.sqcocbot.app

import java.io.File

/**
 * G3 Shizuku S1 + G4 Shizuku S2/S3 (BLUEPRINT_V031 §3): the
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
 * G4 S3: [pidAlive] + [restartHeadless] — the shell side survives
 * OEM app-kills (it is a shell process, not an app), so it can
 * detect the bot's death and recreate the service headlessly
 * (`am start-foreground-service`, fallback `am start-service`).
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

    private fun runOk(cmd: List<String>): Boolean = try {
        val proc = ProcessBuilder(cmd).start()
        proc.waitFor() == 0
    } catch (t: Throwable) {
        false
    }

    companion object {
        /** Shell-owned scratch prefix (world-traversable, 0644 files).
         *  Renamed from TMP_DIR_G3 (G3 gate note: it is a file-prefix,
         *  not a directory — /data/local/tmp always exists, no mkdir). */
        const val TMP_PREFIX_G3 = "/data/local/tmp/sqcocbot_screencap"
    }
}