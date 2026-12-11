package com.sqcocbot.app

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import android.view.MenuItem
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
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

/**
 * Main host: drawer navigation over the 13 parity pages + Bot Manager
 * + setup screen. Top bar carries Start/Pause/Resume/Stop/End-battle
 * (tray equivalent: closing this UI never stops the bot — the
 * foreground service + notification keep it running).
 */
class MainActivity : AppCompatActivity(), NavigationView.OnNavigationItemSelectedListener {

    private lateinit var drawer: DrawerLayout
    private lateinit var statusText: TextView
    private lateinit var startBtn: Button
    private lateinit var pauseBtn: Button
    private lateinit var stopBtn: Button
    private lateinit var endBtn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        drawer = findViewById(R.id.drawerLayout)
        val nav = findViewById<NavigationView>(R.id.navView)
        nav.setNavigationItemSelectedListener(this)
        val toggle = ActionBarDrawerToggle(
            this, drawer, R.string.nav_dash, R.string.nav_set
        )
        drawer.addDrawerListener(toggle)
        toggle.syncState()
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        statusText = findViewById(R.id.statusText)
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
        managerBtn.setOnClickListener { showPage(BotManagerFragment()) }
        setupBtn.setOnClickListener { showPage(OnboardingFragment()) }

        if (savedInstanceState == null) showPage(DashboardFragment())
        refreshStatus()
        if (!BotAccessibilityService.isEnabled(this)) {
            statusText.text = getString(R.string.pf_coc_t)
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            drawer.openDrawer(GravityCompat.START)
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onNavigationItemSelected(item: MenuItem): Boolean {
        val fragment = when (item.itemId) {
            R.id.nav_dashboard -> DashboardFragment()
            R.id.nav_multivillage -> MultiVillageFragment()
            R.id.nav_homeattack -> HomeAttackFragment()
            R.id.nav_builderbase -> BuilderBaseFragment()
            R.id.nav_clan -> ClanFragment()
            R.id.nav_capital -> CapitalFragment()
            R.id.nav_upgrades -> UpgradesFragment()
            R.id.nav_rewards -> RewardsFragment()
            R.id.nav_createattack -> CreateAttackFragment()
            R.id.nav_statistics -> StatisticsFragment()
            R.id.nav_emulator -> EmulatorFragment()
            R.id.nav_activitylog -> ActivityLogFragment()
            R.id.nav_settings -> SettingsFragment()
            R.id.nav_botmanager -> BotManagerFragment()
            R.id.nav_setup -> OnboardingFragment()
            else -> DashboardFragment()
        }
        showPage(fragment)
        drawer.closeDrawer(GravityCompat.START)
        return true
    }

    private fun showPage(fragment: androidx.fragment.app.Fragment) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.pageHost, fragment)
            .commit()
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
    }
}
