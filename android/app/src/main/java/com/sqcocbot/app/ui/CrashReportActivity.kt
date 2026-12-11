package com.sqcocbot.app.ui

import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.sqcocbot.app.CrashReport
import com.sqcocbot.app.R
import com.sqcocbot.app.ThemeManager

/**
 * H3 (BLUEPRINT_V032 §3): the crash-report screen — ONE tap from the
 * crash notification (or any time from Settings -> "Share crash
 * report") for a non-technical user: shows the newest snapshot
 * (exception name + stack + log tails + device info) and a Share
 * button that opens the system share sheet (FileProvider URI,
 * text/plain — Save to Downloads / Notes / Files).
 *
 * Built programmatically (no layout XML -> no new R ids): same style
 * as every other screen in this codebase. When no report exists yet
 * (first run, nothing crashed), the screen says so honestly and the
 * Share button stays disabled.
 */
class CrashReportActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        val report = CrashReport.latestReport(this)
        val density = resources.displayMetrics.density
        val pad = (24 * density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val title = TextView(this).apply {
            text = getString(R.string.h3_crash_title)
            textSize = 24f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val body = TextView(this).apply {
            text = if (report != null) {
                CrashReport.readText(report)
            } else {
                getString(R.string.h3_no_crash)
            }
            textSize = 13f
            setTextIsSelectable(true)
        }
        val share = Button(this).apply {
            text = getString(R.string.rd_share)
            isEnabled = report != null
            setOnClickListener {
                if (report != null) {
                    CrashReport.shareReport(this@CrashReportActivity, report)
                }
            }
        }
        val scroll = ScrollView(this).apply { addView(body) }
        root.addView(title)
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(share)
        setContentView(root)
    }
}