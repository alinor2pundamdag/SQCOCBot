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