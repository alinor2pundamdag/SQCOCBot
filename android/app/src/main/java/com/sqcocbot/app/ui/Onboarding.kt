package com.sqcocbot.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.sqcocbot.app.BotAccessibilityService
import com.sqcocbot.app.Hardening
import com.sqcocbot.app.R

/**
 * Setup / installers screen (checklist sec.2 tail, Android semantics):
 *  - Accessibility permission (tap/swipe injection)
 *  - MediaProjection consent (screen capture, per session)
 *  - Overlay permission (floating controls)
 *  - Clash of Clans package + version check (never downgrade: the
 *    installed version is reported, updates happen in Play Store)
 *  - Device instance slot scan (manager slots 0..3)
 */
class OnboardingFragment : BasePageFragment() {

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        root = newRoot()
        val ctx = requireContext()

        section(R.string.em_s4)
        infoRes(R.string.em_s4d)
        infoRes(R.string.em_checks)

        // F5 (BLUEPRINT_V03 §9): plain-language ToS / ban-risk warning.
        // Present since F4/F5 — automating CoC violates Supercell ToS;
        // the risk is the user's and no setting removes it.
        section(R.string.tos_warn_title)
        infoRes(R.string.tos_warn)
        infoRes(R.string.tos_accept)

        // F4 (BLUEPRINT_V03 §8): battery-whitelist onboarding step.
        // Honor/Xiaomi/Oppo/Vivo kill background apps aggressively;
        // unrestricted battery + autostart allowed keeps the FGS alive.
        section(R.string.batt_title)
        infoRes(R.string.batt_desc)
        val battOn = Hardening.isBatteryWhitelisted(ctx)
        info(getString(if (battOn) R.string.batt_allowed else R.string.batt_missing))
        button(R.string.batt_allow) {
            Hardening.batteryWhitelistIntent(ctx)
        }

        // Accessibility.
        val a11yOn = BotAccessibilityService.isEnabled(ctx)
        info("${getString(R.string.e_guard)}: ${if (a11yOn) getString(R.string.em_ok) else getString(R.string.em_missing)}")
        button(R.string.e_guard) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        // Overlay.
        val overlayOn = Settings.canDrawOverlays(ctx)
        info("${getString(R.string.em_c_admin)}: ${if (overlayOn) getString(R.string.em_ok) else getString(R.string.em_missing)}")
        button(R.string.em_c_admin) {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${ctx.packageName}")
                )
            )
        }

        // MediaProjection is requested at Start time (per session).
        infoRes(R.string.rt_s3)
        infoRes(R.string.rt_s4)

        // CoC package + version (never downgrade).
        section(R.string.em_c_coc)
        try {
            val info = ctx.packageManager.getPackageInfo("com.supercell.clashofclans", 0)
            info("${getString(R.string.em_coc_ok)} · ${info.versionName}")
        } catch (_: Exception) {
            infoRes(R.string.em_coc_no)
            infoRes(R.string.em_fix_coc)
            button(R.string.em_dl_browser) {
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("market://details?id=com.supercell.clashofclans")
                    )
                )
            }
        }

        // Slot scan.
        section(R.string.e_scan)
        val mgr = store.loadManager()
        val ports = mgr.optJSONObject("frida_ports")
        for (slot in 0..3) {
            val port = ports?.optInt(slot.toString(), 0) ?: 0
            info("${getString(R.string.e_inst)} $slot · port $port")
        }
        infoRes(R.string.em_c_inst_ok)
        infoRes(R.string.em_need_inst)
        infoRes(R.string.em_claim_note)

        addRemainingInfos(PageTexts.emulator)
        return scrollWrap(root)
    }
}
