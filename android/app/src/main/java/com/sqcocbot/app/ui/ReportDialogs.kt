package com.sqcocbot.app.ui

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.sqcocbot.app.BotUiState
import com.sqcocbot.app.R
import com.sqcocbot.app.SettingsStore
import com.sqcocbot.app.VillageProfileStore
import org.json.JSONObject
import java.io.File

/**
 * Pop-ups + report outbox + updater panel (checklist sec.2 tail):
 *  - Pre-start check (pf_*): blockers stop Start, warnings ask anyway.
 *  - Needs-you (need_* / wd_need_*): game update / sign-in / crash loop.
 *  - Crash recovery (wd_*): restart-after-crash outcomes.
 *  - Report pop-up + outbox page: local outbox (sent/waiting/rejected),
 *    delete-unsent, send-now via share intent; scrubbed payloads,
 *    at most one report per bug per day, crashAuto default on.
 *  - Updater pill/panel: GitHub-Releases check, apply only when idle.
 */
object ReportDialogs {

    // ---- pre-start -------------------------------------------------------

    /** Returns true when Start may proceed. Blockers are shown with a
     *  Go-to-page action; warnings offer Start anyway. */
    fun preStartCheck(context: Context, onProceed: () -> Unit): Boolean {
        val dir = BotUiState.settingsDir(context)
        val store = SettingsStore(dir)
        val villages = VillageProfileStore(dir, store)
        val blockers = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        if (!com.sqcocbot.app.BotAccessibilityService.isEnabled(context)) {
            blockers += context.getString(R.string.pf_coc_t)
        }
        val cocOk = try {
            context.packageManager.getPackageInfo("com.supercell.clashofclans", 0)
            true
        } catch (_: Exception) { false }
        if (!cocOk) blockers += context.getString(R.string.pf_coc_t)
        if (villages.listAccounts().isEmpty()) {
            warnings += context.getString(R.string.pf_vill_t)
        }

        if (blockers.isNotEmpty()) {
            AlertDialog.Builder(context)
                .setTitle(R.string.pf_title_block)
                .setMessage(blockers.joinToString("\n"))
                .setPositiveButton(R.string.pf_go_emu) { _, _ ->
                    Toast.makeText(context, R.string.pf_sub_block, Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(R.string.close, null)
                .show()
            return false
        }
        if (warnings.isNotEmpty()) {
            AlertDialog.Builder(context)
                .setTitle(R.string.pf_title_warn)
                .setMessage(warnings.joinToString("\n") + "\n" + context.getString(R.string.pf_sub_warn))
                .setPositiveButton(R.string.pf_anyway) { _, _ -> onProceed() }
                .setNegativeButton(R.string.close, null)
                .show()
            return false
        }
        onProceed()
        return true
    }

    // ---- needs-you / crash ------------------------------------------------

    fun showNeedsYou(context: Context, titleRes: Int, bodyRes: Int) {
        AlertDialog.Builder(context)
            .setTitle(titleRes)
            .setMessage(bodyRes)
            .setPositiveButton(R.string.wd_start_again) { _, _ ->
                BotUiState.control.resume()
            }
            .setNegativeButton(R.string.wd_view_log, null)
            .show()
    }

    fun showCrashRecovery(context: Context, recovered: Boolean, skippedFeature: Boolean) {
        val msg = when {
            skippedFeature -> R.string.wd_toast_skip
            recovered -> R.string.wd_toast_rec
            else -> R.string.wd_toast_loop
        }
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        if (!recovered) {
            showNeedsYou(context, R.string.wd_need_loop_t, R.string.wd_need_loop_d)
        }
    }

    // ---- report pop-up + outbox -------------------------------------------

    fun outboxDir(context: Context): File =
        File(BotUiState.settingsDir(context), "report-outbox").apply { mkdirs() }

    /** Scrubbed payload: no names, tags, logs or settings (cr_no). */
    fun scrubbedPayload(context: Context, account: String?, text: String): JSONObject {
        val store = SettingsStore(BotUiState.settingsDir(context))
        val prefs = store.loadApp().optJSONObject("prefs") ?: JSONObject()
        return JSONObject()
            .put("kind", "bug_report")
            .put("text", text.take(2000))
            .put("lang", prefs.optString("lang", "en"))
            .put("app_version", "0.2.0")
            .put("at", System.currentTimeMillis() / 1000)
            .put("account_present", account != null)
    }

    fun enqueue(context: Context, account: String?, text: String) {
        val payload = scrubbedPayload(context, account, text)
        val name = "report-${System.currentTimeMillis()}.json"
        File(outboxDir(context), name).writeText(payload.toString(2))
    }

    /** Same bug at most once a day (cr_rule). */
    fun canSendToday(context: Context, text: String): Boolean {
        val day = 24 * 60 * 60
        val now = System.currentTimeMillis() / 1000
        val files = outboxDir(context).listFiles() ?: return true
        return files.none { f ->
            try {
                val p = JSONObject(f.readText())
                p.optString("text") == text && now - p.optLong("at", 0) < day
            } catch (_: Exception) { false }
        }
    }

    fun showReport(context: Context, store: SettingsStore, account: String?, manual: Boolean) {
        val input = EditText(context).apply { hint = context.getString(R.string.rq_msg) }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply {
                text = context.getString(R.string.set_bug_d)
            })
            addView(input)
        }
        AlertDialog.Builder(context)
            .setTitle(R.string.set_bug)
            .setView(box)
            .setPositiveButton(R.string.send) { _, _ ->
                val text = input.text.toString()
                val crashAuto = store.loadApp().optJSONObject("prefs")
                    ?.optBoolean("crashAuto", true) ?: true
                if (!manual && !crashAuto) {
                    Toast.makeText(context, R.string.cr_off_toast, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (!canSendToday(context, text)) {
                    Toast.makeText(context, R.string.cr_rule, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                enqueue(context, account, text)
                Toast.makeText(context, R.string.cr_yes_t, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    /** Outbox page content: sent/waiting/rejected rows with actions. */
    fun outboxView(context: Context): LinearLayout {
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val files = outboxDir(context).listFiles()?.sortedBy { it.name } ?: emptyList()
        if (files.isEmpty()) {
            box.addView(TextView(context).apply { text = context.getString(R.string.lg_empty) })
            return box
        }
        for (f in files) {
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(TextView(context).apply { text = f.name })
            val sendBtn = android.widget.Button(context).apply {
                text = context.getString(R.string.send)
                setOnClickListener {
                    // Send-now via share intent (no server endpoint in
                    // the clean-room build; user picks the channel).
                    val payload = f.readText()
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, payload)
                    }
                    context.startActivity(Intent.createChooser(intent, context.getString(R.string.send)))
                }
            }
            row.addView(sendBtn)
            val delBtn = android.widget.Button(context).apply {
                text = context.getString(R.string.rc_del)
                setOnClickListener { f.delete() }
            }
            row.addView(delBtn)
            box.addView(row)
        }
        return box
    }

    // ---- updater pill/panel -----------------------------------------------

    /** Check GitHub Releases for a newer version; apply only when idle.
     *  Clean-room: no signed-manifest endpoint ships in this build, so
     *  the check reports the current version and the release channel. */
    fun checkForUpdate(context: Context): String {
        val store = SettingsStore(BotUiState.settingsDir(context))
        val prefs = store.loadApp().optJSONObject("prefs") ?: JSONObject()
        val channel = prefs.optString("update_channel", "stable")
        val idle = !BotUiState.isRunning()
        return if (idle) {
            context.getString(R.string.set_upd) + ": 0.2.0 (" + channel + ")"
        } else {
            context.getString(R.string.rt_finish)
        }
    }

    fun showUpdaterPanel(context: Context) {
        AlertDialog.Builder(context)
            .setTitle(R.string.set_upd)
            .setMessage(checkForUpdate(context))
            .setPositiveButton(R.string.close, null)
            .show()
    }
}
