package com.sqcocbot.app

import android.app.Activity
import android.content.Context
import org.json.JSONObject

/**
 * F1 design-system theme wiring (BLUEPRINT_V03 §2 / DESIGN_AUDIT §1.1).
 *
 * Source of truth for the active theme is prefs.theme in
 * app-settings.json (SettingsStore "app"), values gold|blue|red
 * (default gold). Call [applyTheme] BEFORE super.onCreate in every
 * activity; when the Settings dropdown changes prefs.theme, call
 * [recreateIfChanged] so the host activity rebuilds with the new
 * Theme.SQCOCBot.* style (3 themes x 14 sq* attrs, see res/values).
 */
object ThemeManager {

    const val GOLD = "gold"
    const val BLUE = "blue"
    const val RED = "red"

    /** Theme name currently applied to this process (null = not yet read). */
    @Volatile
    var currentTheme: String? = null
        private set

    fun themeResId(name: String?): Int = when (name) {
        BLUE -> R.style.Theme_SQCOCBot_Blue
        RED -> R.style.Theme_SQCOCBot_Red
        else -> R.style.Theme_SQCOCBot_Gold
    }

    /** Read prefs.theme (defaults-filled) without writing anything.
     *  H2 (BLUEPRINT_V032 §2): never throws — a corrupt settings file
     *  (self-healed in SettingsStore.load) or any probe failure falls
     *  back to the default theme. */
    fun readThemeName(context: Context): String {
        return try {
            val prefs = BotUiState.store(context).loadApp().optJSONObject("prefs")
                ?: JSONObject()
            val raw = prefs.optString("theme", GOLD)
            when (raw) {
                BLUE, RED -> raw
                else -> GOLD
            }
        } catch (t: Throwable) {
            GOLD
        }
    }

    /** Apply the saved theme. Must run before super.onCreate.
     *  H2: WRAPPED — this runs before super.onCreate in every
     *  activity; a throw here crashed the app at open on every
     *  launch. Degrade to the default theme, never the process. */
    fun applyTheme(activity: Activity) {
        try {
            val name = readThemeName(activity)
            currentTheme = name
            activity.setTheme(themeResId(name))
        } catch (t: Throwable) {
            currentTheme = GOLD
            try {
                activity.setTheme(themeResId(GOLD))
            } catch (t2: Throwable) {
                // Even setTheme failed (exotic OEM state): the manifest
                // default theme stays; do not rethrow.
            }
        }
    }

    /**
     * After a prefs.theme write: if it differs from the applied theme,
     * recreate [activity] so setTheme takes effect. Returns true when a
     * recreate was requested.
     */
    fun recreateIfChanged(activity: Activity): Boolean {
        val name = readThemeName(activity)
        if (name == currentTheme) return false
        currentTheme = name
        activity.recreate()
        return true
    }
}
