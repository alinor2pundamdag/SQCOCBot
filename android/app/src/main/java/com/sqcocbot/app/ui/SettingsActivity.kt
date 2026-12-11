package com.sqcocbot.app.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.sqcocbot.app.R

/**
 * Standalone Settings entry (manifest activity). The full Settings
 * page lives in the drawer host (MainActivity -> SettingsFragment);
 * this activity exists for deep links / shortcuts and shows the same
 * fragment.
 */
class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        com.sqcocbot.app.ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.settingsHost, SettingsFragment())
                .commit()
        }
    }
}
