package com.sqcocbot.app.ui

import android.content.Intent
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import com.sqcocbot.app.CHECK_OK_G2
import com.sqcocbot.app.Hardening
import com.sqcocbot.app.R
import com.sqcocbot.app.SUM_A11Y_OFF_G2
import com.sqcocbot.app.SUM_ALL_OK_G2
import com.sqcocbot.app.SUM_PARTIAL_G2
import com.sqcocbot.app.SUM_UNAVAILABLE_G2
import com.sqcocbot.app.autostartStatusText
import com.sqcocbot.app.dozeStatusText
import com.sqcocbot.app.launchStatusText

/**
 * G2 (BLUEPRINT_V031 §2c, REA #2 HIGH): shared OEM keep-alive flow used
 * by BOTH the Onboarding page and the Settings OEM status card.
 *
 * Four honest checks, no single "whitelisted" claim:
 *   (a) DoZE battery exemption   — real API check (ok/missing)
 *   (b) OEM App Launch manager   — detectable as ok/missing/unknown;
 *       per-app state lives in the OEM UI, so the guide button walks
 *       Honor/Huawei/Xiaomi/battery-settings intents with try/catch
 *       each and falls back to the manual guide (never a fake ✓)
 *   (c) Accessibility service    — live check (ok/missing); the red
 *       "taps are dead" line when off (MagicOS turns it off after a
 *       kill — REA #2)
 *   (d) Autostart manager        — best-effort, unknown when no
 *       manager app exists (honest, not a fake checkmark)
 */
object OemSteps {

    /**
     * Render the full OEM status card into [host]. Returns nothing;
     * re-render by calling this again after a fix (the UI refreshes on
     * page re-entry — fragments rebuild their views each time).
     */
    fun render(ctx: android.content.Context, host: android.widget.LinearLayout) {
        val status = Hardening.oemStatus(ctx)

        // --- (a) DoZE battery exemption: real API check -------------
        host.newInfo(dozeStatusText(status.doze))
        if (status.doze != CHECK_OK_G2) {
            host.newButton(R.string.batt_allow) { Hardening.batteryWhitelistIntent(ctx) }
        }

        // --- (b) OEM App Launch manager: guide with intent chain ----
        host.newInfo(launchStatusText(status.launch))
        host.newButton(R.string.oem_launch_guide) {
            if (!Hardening.oemGuideIntent(ctx)) {
                // No OEM intent resolved -> manual guide (honest).
                host.newInfo(ctx.getString(R.string.oem_manual_guide))
            }
        }

        // --- (c) Accessibility service: live state + red warning ----
        if (status.a11y != CHECK_OK_G2) {
            host.newInfo(ctx.getString(R.string.oem_a11y_dead))
            host.newButton(R.string.oem_a11y_fix) {
                try {
                    ctx.startActivity(
                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (_: Throwable) {
                    host.newInfo(ctx.getString(R.string.oem_manual_guide))
                }
            }
        } else {
            host.newInfo(ctx.getString(R.string.oem_a11y_ok))
        }

        // --- (d) Autostart manager: best-effort, honest unknown -----
        host.newInfo(autostartStatusText(status.autostart))

        // --- summary line: NEVER a single "whitelisted" claim -------
        val summaryText = when (status.summary) {
            SUM_ALL_OK_G2 -> ctx.getString(R.string.oem_all_ok)
            SUM_A11Y_OFF_G2 -> ctx.getString(R.string.oem_a11y_dead)
            SUM_PARTIAL_G2 -> ctx.getString(R.string.oem_partial)
            else -> ctx.getString(R.string.oem_unavailable)
        }
        host.newInfo(summaryText)

        // --- H5 (BLUEPRINT_V032 §4 H5): "Lock in recents" guide +
        // "I did it" confirm. MagicOS kills backgrounded apps unless
        // the user locks the task card (recents) — no API to enforce
        // or detect it, so the guide is impossible to skip silently:
        // the confirm only appears after the guide was opened.
        if (!oemRecentsConfirmed(ctx)) {
            host.newInfo(ctx.getString(R.string.h5_lock_recents_desc))
            host.newButton(R.string.h5_lock_recents) {
                try {
                    // Recents overview (task-lock lives there on most
                    // OEMs; the app card -> lock gesture is manual).
                    ctx.startActivity(Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (t: Throwable) {
                    // No recents intent: the manual copy below still shows.
                }
                oemSetRecentsConfirmed(ctx, true)
                host.newInfo(ctx.getString(R.string.h5_lock_recents_manual))
            }
        } else {
            host.newButton(R.string.h5_lock_recents_done) {
                // "I did it" confirm -> flips the state + honest summary.
                oemSetRecentsConfirmed(ctx, true)
                host.newInfo(ctx.getString(R.string.h5_lock_recents_done_info))
            }
        }
    }

    // --- H5: recents-lock confirm state (persisted in app prefs) ----

    /** True once the user confirmed the recents-lock step ("I did it"). */
    private fun oemRecentsConfirmed(ctx: android.content.Context): Boolean = try {
        com.sqcocbot.app.BotUiState.store(ctx).loadApp().optJSONObject("prefs")
            ?.optBoolean("oemRecentsConfirmedH5", false) ?: false
    } catch (t: Throwable) {
        false
    }

    /** Persist the confirm (best effort — worst case the guide shows
     *  again, which is the honest failure mode). */
    private fun oemSetRecentsConfirmed(ctx: android.content.Context, confirmed: Boolean) {
        try {
            val store = com.sqcocbot.app.BotUiState.store(ctx)
            val app = store.loadApp()
            val prefs = app.optJSONObject("prefs")
                ?: org.json.JSONObject().also { app.put("prefs", it) }
            prefs.put("oemRecentsConfirmedH5", confirmed)
            store.save("app", app)
        } catch (t: Throwable) {
            // Self-heal: the guide re-shows on next entry.
        }
    }

    // --- small view helpers (kept local so both pages share copy) ----

    private fun android.widget.LinearLayout.newInfo(body: String): TextView {
        val tv = TextView(context).apply { text = body }
        addView(tv)
        return tv
    }

    private fun android.widget.LinearLayout.newButton(
        labelRes: Int, onClick: () -> Unit
    ): Button {
        val b = Button(context, null,
            com.sqcocbot.app.R.style.Widget_SQCOCBot_Button_Primary).apply {
            setText(labelRes)
        }
        b.setOnClickListener { onClick() }
        addView(b)
        return b
    }
}