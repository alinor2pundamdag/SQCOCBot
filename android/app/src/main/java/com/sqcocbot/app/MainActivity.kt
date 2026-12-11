package com.sqcocbot.app

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import android.view.GestureDetector
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import com.google.android.material.navigation.NavigationView
import com.sqcocbot.app.ui.ActivityLogFragment
import com.sqcocbot.app.ui.BotManagerFragment
import com.sqcocbot.app.ui.BuilderBaseFragment
import com.sqcocbot.app.ui.CapitalFragment
import com.sqcocbot.app.ui.ClanFragment
import com.sqcocbot.app.ui.CreateAttackFragment
import com.sqcocbot.app.ui.DashboardFragment
import com.sqcocbot.app.ui.EmulatorFragment
import com.sqcocbot.app.ui.HomeAttackFragment
import com.sqcocbot.app.ui.MultiVillageFragment
import com.sqcocbot.app.ui.OnboardingFragment
import com.sqcocbot.app.ui.ReportDialogs
import com.sqcocbot.app.ui.RewardsFragment
import com.sqcocbot.app.ui.SettingsFragment
import com.sqcocbot.app.ui.StatisticsFragment
import com.sqcocbot.app.ui.UpgradesFragment
import org.json.JSONObject
import kotlin.math.abs

/**
 * Main host: drawer navigation over the 13 parity pages + Bot Manager
 * + setup screen. Top bar carries the current page title (Lilita 28sp),
 * page dots, Start/Pause/Resume/Stop/End-battle (tray equivalent:
 * closing this UI never stops the bot — the foreground service +
 * notification keep it running).
 *
 * F2 swipe (BLUEPRINT_V03 §3): GestureDetector fed from
 * [dispatchTouchEvent] — horizontal swipe switches pages in drawer
 * order. ViewPager2 was explicitly rejected in the blueprint (avoids
 * fragment-refactor risk: pages are programmatic fragments and
 * Statistics re-enters via [showStatistics]). Dispatch-level feeding
 * is required because every page root is a NestedScrollView that
 * consumes ACTION_DOWN, so a listener on the page host would never
 * see flings over real content. The detector only observes: events
 * are never consumed or cancelled, so vertical scrolling in the
 * page content is untouched; the fling decision happens on UP.
 * Guards (see [shouldSwipeNext]): |dx| >= 120dp, velocity >= 200dp/s,
 * horizontal-dominant (|dx| >= 2*|dy|), left-edge 24dp reserved for
 * DrawerLayout edge-open, fling must start inside the page host,
 * disabled while the drawer is open, while an EditText is focused
 * or a SeekBar/HorizontalScrollView is being dragged, while
 * currentPage == -1 (Bot Manager / Setup), and when prefs.swipeNav
 * (default ON) is off. Navigation is always allowed while the bot
 * runs (pages lock controls, not navigation). Drawer selection and
 * swipe stay in sync via [showPageAt] (single entry point).
 *
 * NOTE: touch dispatch cannot be exercised off-device; the guard
 * decision is factored into the pure [shouldSwipeNext] and mirrored
 * in tests/test_navigation.py. On-device swipe smoke test is still
 * required (F6).
 */
class MainActivity : AppCompatActivity(), NavigationView.OnNavigationItemSelectedListener {

    private lateinit var drawer: DrawerLayout
    private lateinit var navView: NavigationView
    private lateinit var statusText: TextView
    private lateinit var pageTitle: TextView
    private lateinit var pageDots: TextView
    private lateinit var startBtn: Button
    private lateinit var pauseBtn: Button
    private lateinit var stopBtn: Button
    private lateinit var endBtn: Button

    /** Current index into [PAGES] (0..12); -1 = Bot Manager / Setup. */
    private var currentPage = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        // F1: design-system theme (prefs.theme gold|blue|red) before super.
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        // H1a (BLUEPRINT_V032 §4 H1a): request POST_NOTIFICATIONS at
        // first run (A13+ runtime permission). Without it EVERY app
        // notification is hidden (FGS, re-grant, crash, a11y-off) and
        // the whole safety net is invisible. One-shot: never nag after
        // a decline (prefs.notifAskedH1a), and the Onboarding screen
        // carries a manual "Allow notifications" button as well.
        requestNotificationPermission()
        setContentView(R.layout.activity_main)
        drawer = findViewById(R.id.drawerLayout)
        // Themed scrim (DrawerLayout 1.2.0 has no scrimColor XML attr):
        // sqBg2 at 60% alpha, resolved from the active theme.
        val scrimTyped = obtainStyledAttributes(intArrayOf(R.attr.sqBg2))
        val scrimBase = scrimTyped.getColor(0, 0x99000000.toInt())
        scrimTyped.recycle()
        drawer.setScrimColor((0x99 shl 24) or (scrimBase and 0xFFFFFF))
        navView = findViewById<NavigationView>(R.id.navView)
        navView.setNavigationItemSelectedListener(this)
        val toggle = ActionBarDrawerToggle(
            this, drawer, R.string.nav_dash, R.string.nav_set
        )
        drawer.addDrawerListener(toggle)
        toggle.syncState()
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        statusText = findViewById(R.id.statusText)
        pageTitle = findViewById(R.id.pageTitle)
        pageDots = findViewById(R.id.pageDots)
        startBtn = findViewById(R.id.startButton)
        pauseBtn = findViewById(R.id.pauseButton)
        stopBtn = findViewById(R.id.stopButton)
        endBtn = findViewById(R.id.endBattleButton)
        val updBtn = findViewById<Button>(R.id.updaterButton)
        val reportBtn = findViewById<Button>(R.id.reportButton)
        val managerBtn = findViewById<Button>(R.id.managerButton)
        val setupBtn = findViewById<Button>(R.id.setupButton)

        startBtn.setOnClickListener { requestStart() }
        pauseBtn.setOnClickListener {
            if (BotUiState.control.state == ControlState.PAUSED) {
                BotUiState.resume()
                Toast.makeText(this, R.string.rt_resumed, Toast.LENGTH_SHORT).show()
            } else {
                BotUiState.pause()
                Toast.makeText(this, R.string.rt_paused, Toast.LENGTH_SHORT).show()
            }
            refreshStatus()
        }
        stopBtn.setOnClickListener {
            BotUiState.stop(this)
            Toast.makeText(this, R.string.rt_stopped, Toast.LENGTH_SHORT).show()
            refreshStatus()
        }
        endBtn.setOnClickListener {
            BotUiState.endBattleNow(this)
            Toast.makeText(this, R.string.rt_ended, Toast.LENGTH_SHORT).show()
            refreshStatus()
        }
        updBtn.setOnClickListener { ReportDialogs.showUpdaterPanel(this) }
        reportBtn.setOnClickListener {
            ReportDialogs.showReport(this, BotUiState.store(this), BotUiState.loadedAccount, manual = true)
        }
        managerBtn.setOnClickListener { showExtra(BotManagerFragment(), R.id.nav_botmanager) }
        setupBtn.setOnClickListener { showExtra(OnboardingFragment(), R.id.nav_setup) }

        installSwipe()
        if (savedInstanceState == null) showPageAt(0, animate = false)
        refreshStatus()
        if (!BotAccessibilityService.isEnabled(this)) {
            statusText.text = getString(R.string.pf_coc_t)
        }
        // G5 S4: consume the pending_boot_start flag set by
        // BootReceiver (boot while the bot was running + Shizuku gate
        // ON). Offers the headless start (Shizuku ready) or the
        // start-Shizuku guide (off) — an explicit user action, never
        // an auto-start (honest: no capture without consent).
        consumeBootStart()
    }

    /**
     * G5 S4: consume the pending_boot_start flag (BootReceiver set it
     * at boot; the notification tapped here). Freshness rules are the
     * G1 #7 ones (timestamp + version; stale -> cleared silently).
     * Shizuku is RE-PROBED here — it may have come up between the boot
     * notification and the tap (trusted-Wi-Fi auto-start on A13+).
     * Ready -> headless-offer dialog (Start -> CaptureService HEADLESS,
     * no MediaProjection consent needed); off -> guide dialog with an
     * Open-Shizuku link; gate OFF at consume time -> nothing.
     */
    private fun consumeBootStart() {
        // H2 (BLUEPRINT_V032 §2): main-thread callback reached from
        // onCreate — the whole body is wrapped (loadApp inside was the
        // unguarded read); a failure degrades the boot offer, never
        // the app open.
        try {
        val sp = getSharedPreferences(BootReceiver.PREFS, MODE_PRIVATE)
        val pending = sp.getBoolean(BootReceiver.KEY_PENDING_BOOT, false)
        val at = sp.getLong(BootReceiver.KEY_PENDING_AT, 0L)
        val ver = sp.getString(BootReceiver.KEY_PENDING_VER, null)
        val curVer = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (t: Throwable) {
            null
        }
        val state = bootFlagStateG5(pending, at, ver, System.currentTimeMillis(), curVer)
        if (state != "fresh") {
            if (pending) {
                // Stale (or never set): clear so a later launch never
                // offers from a dead state (G1 #7 rule).
                sp.edit().remove(BootReceiver.KEY_PENDING_BOOT).apply()
            }
            return
        }
        // Consume: the flag fires once (a second launch sees it gone).
        sp.edit().remove(BootReceiver.KEY_PENDING_BOOT).apply()
        val prefs = BotUiState.store(this).loadApp().optJSONObject("prefs")
        val enabled = prefs?.optBoolean("shizukuEnabled", false) ?: false
        val ready = try {
            ShizukuBridge.isReady(this, enabled)
        } catch (t: Throwable) {
            false
        }
        when (bootConsumeDecisionG5(state, enabled, ready)) {
            CONSUME_HEADLESS_G5 -> android.app.AlertDialog.Builder(this)
                .setTitle(R.string.g5_boot_headless_title)
                .setMessage(R.string.g5_boot_headless_msg)
                .setPositiveButton(R.string.g5_boot_headless_go) { _, _ -> startHeadlessBoot() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            CONSUME_GUIDE_G5 -> android.app.AlertDialog.Builder(this)
                .setTitle(R.string.g5_boot_guide_title)
                .setMessage(R.string.g5_boot_guide_msg)
                .setPositiveButton(R.string.g5_boot_open_shizuku) { _, _ ->
                    val it = ShizukuBridge.launchIntent(this)
                    if (it != null) {
                        startActivity(it)
                    } else {
                        // Not installed: the Settings/Onboarding pairing
                        // guide carries the GitHub-APK note (no in-app
                        // download — honest).
                        Toast.makeText(this, R.string.g5_install_note, Toast.LENGTH_LONG).show()
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            else -> Unit
        }
        } catch (t: Throwable) {
            android.util.Log.w("MainActivity", "consumeBootStart failed: ${t.message}")
        }
    }

    /** G5 S4 + H1b: headless start after the boot offer — the SAME
     *  service path the watchdog restart uses (EXTRA_HEADLESS: no
     *  projection extras, screencap via Shizuku, specialUse FGS
     *  promotion). The user tapped Start in the dialog: this is the
     *  explicit consent action, never an auto-start.
     *  H1b: started with plain startService (the activity is in the
     *  foreground — legal) instead of startForegroundService: the
     *  service self-promotes specialUse; a plain start carries NO
     *  ~5s promotion deadline, so a refused promotion can never
     *  detonate ForegroundServiceDidNotStartInTimeException. */
    private fun startHeadlessBoot() {
        BotUiState.control.start()
        BootReceiver.recordRunning(this, true)
        val intent = Intent(this, CaptureService::class.java)
            .putExtra(CaptureService.EXTRA_HEADLESS_G4, true)
        // Plain startService: the activity is in the foreground (the
        // user just tapped the dialog) -> legal on O+; the service
        // self-promotes specialUse. startForegroundService would add
        // the ~5s promotion deadline (the H1b timeout class).
        startService(intent)
        Toast.makeText(this, R.string.g5_boot_headless_started, Toast.LENGTH_SHORT).show()
        refreshStatus()
    }

    // ---- page registry (drawer order == swipe order) ---------------------

    private data class Page(val menuId: Int, val titleRes: Int, val make: () -> Fragment)

    private val PAGES: List<Page> = listOf(
        Page(R.id.nav_dashboard, R.string.nav_dash) { DashboardFragment() },
        Page(R.id.nav_multivillage, R.string.nav_vill) { MultiVillageFragment() },
        Page(R.id.nav_homeattack, R.string.nav_attack) { HomeAttackFragment() },
        Page(R.id.nav_builderbase, R.string.nav_bb) { BuilderBaseFragment() },
        Page(R.id.nav_clan, R.string.nav_clan2) { ClanFragment() },
        Page(R.id.nav_capital, R.string.nav_cap) { CapitalFragment() },
        Page(R.id.nav_upgrades, R.string.nav_upg) { UpgradesFragment() },
        Page(R.id.nav_rewards, R.string.nav_rew2) { RewardsFragment() },
        Page(R.id.nav_createattack, R.string.nav_rec) { CreateAttackFragment() },
        Page(R.id.nav_statistics, R.string.nav_stats) { StatisticsFragment() },
        Page(R.id.nav_emulator, R.string.nav_emu) { EmulatorFragment() },
        Page(R.id.nav_activitylog, R.string.nav_logs) { ActivityLogFragment() },
        Page(R.id.nav_settings, R.string.nav_set) { SettingsFragment() },
    )

    /** Single entry point: drawer, swipe, and TopBar buttons all land
     *  here so checked item, title, and dots never drift apart.
     *  [fragment] lets a page re-enter with its own instance (Statistics
     *  period change) without losing the sync below. */
    private fun showPageAt(index: Int, animate: Boolean = true, fragment: Fragment? = null) {
        val page = PAGES[index.coerceIn(0, PAGES.lastIndex)]
        val prev = currentPage
        currentPage = index.coerceIn(0, PAGES.lastIndex)
        val tx = supportFragmentManager.beginTransaction()
        if (animate && prev >= 0 && prev != currentPage) {
            // 150ms slide in swipe direction (BLUEPRINT §3): custom
            // res/anim resources (framework anims have no 150ms duration).
            if (currentPage > prev) {
                tx.setCustomAnimations(
                    R.anim.page_slide_in_left, R.anim.page_slide_out_left,
                    R.anim.page_slide_in_left, R.anim.page_slide_out_left
                )
            } else {
                tx.setCustomAnimations(
                    R.anim.page_slide_in_right, R.anim.page_slide_out_right,
                    R.anim.page_slide_in_right, R.anim.page_slide_out_right
                )
            }
        }
        tx.replace(R.id.pageHost, fragment ?: page.make()).commit()
        navView.setCheckedItem(page.menuId)
        pageTitle.text = getString(page.titleRes)
        pageDots.text = dots()
    }

    /** Statistics period change re-enters through the single sync point
     *  instead of a bare self-replace (which could drift title/dots). */
    fun showStatistics(fragment: StatisticsFragment) {
        showPageAt(PAGES.indexOfFirst { it.menuId == R.id.nav_statistics }, animate = false, fragment = fragment)
    }

    private fun showExtra(fragment: Fragment, menuId: Int) {
        currentPage = -1
        supportFragmentManager.beginTransaction()
            .replace(R.id.pageHost, fragment)
            .commit()
        navView.setCheckedItem(menuId)
        pageTitle.text = getString(
            if (menuId == R.id.nav_botmanager) R.string.nav_manager else R.string.em_s4
        )
        pageDots.text = dots()
    }

    private fun dots(): String = PAGES.indices.joinToString("") { i ->
        if (i == currentPage) "●" else "○"
    }

    // ---- swipe -----------------------------------------------------------

    private fun swipeEnabled(): Boolean {
        // H2 (BLUEPRINT_V032 §2): every fling reads settings on the main
        // thread — a corrupt file must degrade to "swipe on" (the
        // default), never crash the process.
        return try {
            val app = BotUiState.store(this).loadApp()
            val prefs = app.optJSONObject("prefs") ?: return true
            prefs.optBoolean("swipeNav", true)
        } catch (t: Throwable) {
            true
        }
    }

    // ---- H1a: POST_NOTIFICATIONS runtime gate (A13+) --------------------

    /** True once the app asked for the runtime permission (any answer).
     *  Stored in app-settings prefs so the request fires at most once
     *  per install (never nags after a decline; the Onboarding screen
     *  carries the manual re-ask button). */
    private fun notifAskedBefore(): Boolean = try {
        BotUiState.store(this).loadApp().optJSONObject("prefs")
            ?.optBoolean("notifAskedH1a", false) ?: false
    } catch (t: Throwable) {
        false
    }

    private fun markNotifAsked() {
        try {
            val store = BotUiState.store(this)
            val app = store.loadApp()
            val prefs = app.optJSONObject("prefs") ?: JSONObject().also { app.put("prefs", it) }
            prefs.put("notifAskedH1a", true)
            store.save("app", app)
        } catch (t: Throwable) {
            // Self-heal store: worst case we ask again next launch.
        }
    }

    /** H1a: fire the runtime request when the pure decision says "ask"
     *  (A13+ AND not granted AND never asked). Never throws. */
    fun requestNotificationPermission() {
        try {
            val granted = Hardening.notificationsEnabled(this)
            val asked = notifAskedBefore()
            val d = Hardening.notifPermissionDecision(
                android.os.Build.VERSION.SDK_INT, granted, asked)
            if (d == Hardening.NOTIF_ASK_G1H) {
                markNotifAsked()
                Hardening.requestNotifications(this)
            }
        } catch (t: Throwable) {
            // Open-crash doctrine: permission flow is an enhancement.
        }
    }

    /** H1a re-check helper (public: Onboarding + report flows). True
     *  when the system will actually SHOW notifications. */
    fun notificationsAllowed(): Boolean = Hardening.notificationsEnabled(this)

    private var swipeDetector: GestureDetector? = null

    private fun installSwipe() {
        val density = resources.displayMetrics.density
        swipeDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(
                e1: MotionEvent?, e2: MotionEvent,
                velocityX: Float, velocityY: Float
            ): Boolean {
                if (e1 == null) return false
                // Don't fight text fields, sliders, or horizontal scrollers.
                // F3: also blocked while the calibration crop drag is active.
                // F5 (F2 tracked): hit-test the TOUCH TARGET at the fling
                // start point, not currentFocus — an unfocused slider under
                // the finger must block the page swipe too.
                val target = hitTestTarget(e1.x, e1.y)
                val blockedTarget = target is EditText || target is SeekBar ||
                    isHorizontalDragTarget(target) || CropTouchState.active
                val next = shouldSwipeNext(
                    startX = e1.x, startY = e1.y, endX = e2.x, endY = e2.y,
                    velocityX = velocityX, density = density,
                    currentPage = currentPage, pageCount = PAGES.size,
                    swipeEnabled = swipeEnabled(),
                    drawerOpen = drawer.isDrawerOpen(GravityCompat.START),
                    blockedTarget = blockedTarget
                ) ?: return false
                showPageAt(next)
                return true
            }
        })
    }

    /** Activity-level dispatch: the detector observes every event before
     *  children (NestedScrollView page roots) consume it. Events are
     *  never consumed here, so vertical page scroll is unaffected. */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        swipeDetector?.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    private fun isHorizontalDragTarget(v: View?): Boolean {
        var cur: View? = v
        while (cur != null) {
            if (cur is HorizontalScrollView || cur is SeekBar) return true
            cur = cur.parent as? View
        }
        return false
    }

    /**
     * F5 (F2 tracked): deepest visible view under (x, y) in window
     * coords — the actual touch target. Falls back to currentFocus when
     * the decor hierarchy has no hit (e.g. coordinates outside content).
     * Pure walk logic is mirrored in tests/test_hardening.py
     * (hit_test_blocked) so the guard is testable without a device.
     */
    private fun hitTestTarget(x: Float, y: Float): View? {
        val decor = window.decorView as? ViewGroup ?: return currentFocus
        fun deepest(parent: ViewGroup, px: Float, py: Float): View? {
            var best: View? = null
            for (i in parent.childCount - 1 downTo 0) {
                val child = parent.getChildAt(i)
                if (child.visibility != View.VISIBLE) continue
                val lx = px - child.left; val ly = py - child.top
                if (lx < 0f || ly < 0f || lx >= child.width || ly >= child.height) continue
                best = if (child is ViewGroup) deepest(child, lx, ly) ?: child else child
                break // topmost hit wins (children are z-ordered last-on-top)
            }
            return best
        }
        return deepest(decor, x, y) ?: currentFocus
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            drawer.openDrawer(GravityCompat.START)
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onNavigationItemSelected(item: MenuItem): Boolean {
        val idx = PAGES.indexOfFirst { it.menuId == item.itemId }
        when {
            idx >= 0 -> showPageAt(idx)
            item.itemId == R.id.nav_botmanager -> showExtra(BotManagerFragment(), R.id.nav_botmanager)
            item.itemId == R.id.nav_setup -> showExtra(OnboardingFragment(), R.id.nav_setup)
            else -> showPageAt(0)
        }
        drawer.closeDrawer(GravityCompat.START)
        return true
    }

    private fun refreshStatus() {
        statusText.text = BotUiState.statusText
        val running = BotUiState.control.state == ControlState.RUNNING
        val paused = BotUiState.control.state == ControlState.PAUSED
        startBtn.isEnabled = !running
        pauseBtn.isEnabled = running || paused
        pauseBtn.text = getString(if (paused) R.string.resume else R.string.pause)
        stopBtn.isEnabled = running || paused
        endBtn.isEnabled = running
    }

    private fun requestStart() {
        ReportDialogs.preStartCheck(this) {
            if (!BotAccessibilityService.isEnabled(this)) {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return@preStartCheck
            }
            val mpm = getSystemService(MediaProjectionManager::class.java)
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAPTURE && resultCode == Activity.RESULT_OK && data != null) {
            BotUiState.startService(this, resultCode, data)
            Toast.makeText(this, R.string.rt_started, Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, R.string.rt_cancelled, Toast.LENGTH_SHORT).show()
        }
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    companion object {
        private const val REQ_CAPTURE = 1001

        /**
         * Pure swipe-guard decision (mirrored in tests/test_navigation.py
         * `should_swipe_next`): returns the target page index, or null to
         * ignore the fling. Guards: page active (currentPage >= 0), pref
         * on, drawer closed, fling not starting in the 24dp left-edge
         * drawer reserve, |dx| >= 120dp, |velocityX| >= 200dp/s,
         * horizontal-dominant (|dx| >= 2*|dy|), no blocked target
         * (EditText/SeekBar/HorizontalScrollView under the touch point,
         * F5 hit-test), target in range.
         *
         * Threshold wording (F5, F2 tracked): the code rejects when the
         * value is STRICTLY below the bound (`<`), so a fling exactly at
         * 120dp / 200dp/s / 2x PASSES — i.e. the effective rule is `>=`,
         * matching TemplateMatcher's `score >= threshold` convention.
         */
        fun shouldSwipeNext(
            startX: Float, startY: Float, endX: Float, endY: Float,
            velocityX: Float, density: Float,
            currentPage: Int, pageCount: Int,
            swipeEnabled: Boolean, drawerOpen: Boolean, blockedTarget: Boolean
        ): Int? {
            if (currentPage < 0 || !swipeEnabled || drawerOpen || blockedTarget) return null
            // Left-edge 24dp reserved for DrawerLayout edge-open.
            if (startX < 24f * density) return null
            val dx = endX - startX
            val dy = endY - startY
            if (abs(dx) < 120f * density) return null
            if (abs(velocityX) < 200f * density) return null
            if (abs(dx) < 2f * abs(dy)) return null
            val next = if (dx < 0) currentPage + 1 else currentPage - 1
            return next.takeIf { it in 0 until pageCount }
        }
    }
}
