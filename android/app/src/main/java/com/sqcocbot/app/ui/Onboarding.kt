package com.sqcocbot.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.sqcocbot.app.BotAccessibilityService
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

        // G2 (BLUEPRINT_V031 §2c, REA #2 HIGH): multi-step OEM
        // keep-alive flow — DoZE + Honor App Launch + a11y monitor +
        // autostart, each with an honest state (ok/missing/unknown)
        // and a fix link. Replaces the old single "whitelisted" claim
        // (DoZE-only false reassurance while MagicOS still kills).
        section(R.string.oem_title)
        infoRes(R.string.oem_desc)
        OemSteps.render(ctx, currentParent() as android.widget.LinearLayout)

        // G5 (BLUEPRINT_V031 §3): optional Shizuku — pairing guide
        // TEXT only (no in-app download, honest), plain language,
        // Honor 200 Pro wireless-debugging steps. Shizuku stays
        // optional: everything works without it (progressive
        // enhancement); the guide explains what it adds.
        section(R.string.g5_shizuku_title)
        infoRes(R.string.g5_shizuku_desc)
        infoRes(R.string.g5_pair_title)
        infoRes(R.string.g5_pair_1)
        infoRes(R.string.g5_pair_2)
        infoRes(R.string.g5_pair_3)
        infoRes(R.string.g5_pair_4)
        infoRes(R.string.g5_pair_note)
        button(R.string.g5_fix_start) {
            val it = com.sqcocbot.app.ShizukuBridge.launchIntent(ctx)
            if (it != null) {
                startActivity(it)
            } else {
                info(getString(R.string.g5_install_note))
            }
        }

        // H1a (BLUEPRINT_V032 §4 H1a): notification state + one-tap
        // allow. A13+ hides EVERY notification (FGS, re-grant, crash,
        // a11y-off) when the runtime permission is denied — the whole
        // safety net is invisible without it. MainActivity.onCreate
        // already asked at first run; this is the visible manual step.
        run {
            val allowed = com.sqcocbot.app.Hardening.notificationsEnabled(ctx)
            info("${getString(R.string.set_notif)}: ${if (allowed) getString(R.string.em_ok) else getString(R.string.em_missing)}")
            button(R.string.h3_allow_notif) {
                (activity as? com.sqcocbot.app.MainActivity)
                    ?.requestNotificationPermission()
                // H5 (CHECKEREA note): some OEM builds omit the
                // notification-settings action -> guard, fall back to
                // the app-details page (never a silent crash).
                try {
                    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
                } catch (t: Throwable) {
                    try {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:${ctx.packageName}")))
                    } catch (t2: Throwable) {
                        info(getString(R.string.h3_allow_notif_manual))
                    }
                }
            }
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
                // H2 (REA #10): market:// throws ActivityNotFoundException
                // on devices without the Play Store app — degrade to the
                // Play website instead, never crash the setup screen.
                try {
                    startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("market://details?id=com.supercell.clashofclans")
                        )
                    )
                } catch (t: Throwable) {
                    try {
                        startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse(
                                    "https://play.google.com/store/details?id=com.supercell.clashofclans"
                                )
                            )
                        )
                    } catch (t2: Throwable) {
                        android.util.Log.w("Onboarding", "no store/browser: ${t2.message}")
                    }
                }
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
