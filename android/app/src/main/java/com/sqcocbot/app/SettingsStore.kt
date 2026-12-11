package com.sqcocbot.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Kotlin mirror of core/settings_schema.py + core/settings_store.py.
 * Same files (filesDir/settings/), same keys/defaults, org.json only.
 * Defaults policy: docs/SETTINGS_DEFAULTS.md. Spending steps default OFF.
 */
class SettingsStore(private val dir: File) {

    fun botDefaults(): JSONObject = JSONObject().apply {
        put("_note", "Copy to settings/bot.json to change the real bot turn. Read again at every step. Spending steps are off until turned on here.")
        put("watchdog", JSONObject().put("restart_after_crash", true))
        put("collect", JSONObject().put("on", true))
        put("snacks", JSONObject().put("on", false).put("settings",
            JSONObject().put("snacks", JSONObject()
                .put("Builder Bite", true).put("Lab Licorice", true))))
        put("request", JSONObject().put("on", false).put("settings", JSONObject()
            .put("enabled", true).put("remove", "unneeded")
            .put("army", JSONObject()
                .put("troops", JSONObject().put("Dragon", 1).put("Balloon", 2).put("Electro Dragon", 1))
                .put("spells", JSONObject().put("Freeze", 1).put("Haste", 1).put("Ice Block", 1).put("Poison", 1))
                .put("siege", JSONObject().put("Log Launcher", 1).put("Flame Flinger", 1).put("Troop Launcher", 1)))))
        put("donate", JSONObject().put("on", false).put("reserve", 0)
            .put("order", "bottom_first").put("max_taps", 120).put("gem_donations", false))
        put("upgrades", JSONObject().put("on", false).put("helper_hut", false)
            .put("settings", JSONObject().put("max_per_run", 3))
            .put("helper_settings", JSONObject()))
        put("attacks", JSONObject().put("on", false).put("per_turn", 1).put("strategy", "drag"))
        put("builder_base", JSONObject().put("on", false).put("visit", "star_bonus")
            .put("plan", "the_night_witches").put("clock", true)
            .put("every_minutes", 240).put("max_battles", 6).put("upgrades", false)
            .put("walls", JSONObject().put("on", false).put("pay", "elixir").put("to_level", 5)))
        put("villages", JSONObject().put("on", false)
            .put("order", JSONArray().put(1).put(5)).put("rule", "turns").put("turns", 1))
    }

    fun prefsDefaults(): JSONObject = JSONObject().apply {
        put("lang", "en"); put("theme", "gold")
        put("motion", true); put("notif", true); put("crashAuto", true)
        put("swipeNav", true)
        // F3 (BLUEPRINT_V03 §6-§7): OCR reads + calibrated template packs.
        put("ocrOn", true); put("templatePack", "")
        // F5 (BLUEPRINT_V03 §9): risk-reduction — jitter/delays/anomaly.
        put("jitterPx", 6); put("swipeMinMs", 120); put("swipeMaxMs", 380)
        put("delayMinMs", 300); put("delayMaxMs", 900); put("anomalyK", 3)
        put("wakeLock", true) // F4 §8: partial WakeLock while running
        put("wdRestart", true); put("wdBoot", false)
        put("emPrev", true); put("emClaim", false); put("emTake", false)
        put("emTook", false); put("emDl", false)
        put("reload", false); put("restart", false)
        put("farmOn", false); put("ranked", false); put("request", false)
        put("castleReq", false); put("donate", false); put("gemDon", false)
        put("bbOn", false); put("mvOn", false)
        put("rwCollect", false); put("rwDaily", false); put("rwFree", false); put("rwGraves", false)
        put("snOn", false); put("statsOn", true); put("bbFF", false); put("beOn", false)
        put("capAuto", false); put("cpForgeClaim", false); put("cpForgeCraft", false); put("cpContrib", false)
        put("gamesAuto", false); put("apprentice", false); put("labAsst", false)
        put("donTroops", false); put("donSpells", false); put("donSiege", false); put("donSuper", false)
        put("bbWalls", false); put("clock", true); put("bbGems", false); put("bbColl", true)
        put("cart", false); put("maxLvl", false); put("removeU", true)
        put("upKeep", 0); put("bbEvery", 240); put("bbBusy", false)
        put("Farming", false); put("Ranked", false)
        // G5 (BLUEPRINT_V031 §3): Shizuku master gate (OFF until the
        // user pairs + enables) + capture/input method ("auto" =
        // Shizuku when ready, consent/a11y path otherwise).
        put("shizukuEnabled", false); put("captureMethod", "auto"); put("inputMethod", "auto")
    }

    fun appDefaults(): JSONObject = JSONObject()
        .put("prefs", prefsDefaults())
        .put("derived", JSONObject().put("villages", JSONArray()))

    fun extrasDefaults(): JSONObject = JSONObject().put("shop_free_gift", false)

    fun managerDefaults(): JSONObject = JSONObject()
        .put("frida_ports", JSONObject().put("0", 41403).put("1", 41413).put("2", 41367).put("3", 41433))
        .put("auto_fix_root", true).put("frida_port_base", 0).put("keep_performance", false)
        .put("memu_install_dir", "").put("adb_path", "")
        .put("scan_fixed_drives", true).put("scan_depth", 3)

    private fun file(kind: String) = File(dir, when (kind) {
        "bot" -> "bot.json"; "app" -> "app-settings.json"
        "extras" -> "extras.json"; else -> "manager.json"
    })

    private fun defaults(kind: String): JSONObject = when (kind) {
        "bot" -> botDefaults(); "app" -> appDefaults()
        "extras" -> extrasDefaults(); else -> managerDefaults()
    }

    /** H2 heal content: RAW-shaped defaults (what a fresh install's
     *  loadRaw would return), NOT the defaults-filled merge — writing
     *  defaults-filled prefs into app-settings.json would make
     *  loadRaw stomp bot.json at the next merge (Phase B gate fix). */
    private fun healContent(kind: String): JSONObject = when (kind) {
        "app" -> JSONObject()
            .put("prefs", JSONObject())
            .put("derived", JSONObject().put("villages", JSONArray()))
        else -> defaults(kind)
    }

    /**
     * H2 (BLUEPRINT_V032 §2): SELF-HEAL load — never throws.
     *
     * Corrupt/missing/partial JSON (power loss mid-write, OEM cleanup,
     * a hand-edited file) falls back to defaults AND the file is
     * rewritten so the heal is durable. Reached from 6+ main-thread
     * call sites (ThemeManager.applyTheme before super.onCreate,
     * consumeBootStart, swipeEnabled, screenReceiver, the screencap
     * binder callbacks, the wake ticker) — a throw here crashed the
     * app at open on EVERY launch (the v0.3.1 open-crash class).
     */
    fun load(kind: String): JSONObject {
        val f = file(kind)
        val d = defaults(kind)
        if (!f.exists()) return d
        return try {
            val raw = JSONObject(f.readText())
            deepMerge(d, raw)
        } catch (t: Throwable) {
            // Corrupt file: heal (rewrite raw-shaped defaults) and
            // return the defaults-filled version.
            try {
                save(kind, healContent(kind))
            } catch (t2: Throwable) {
                android.util.Log.w("SettingsStore", "self-heal rewrite failed: ${t2.message}")
            }
            d
        }
    }

    /** File content only, no defaults filled (Phase B gate fix): merge
     *  precedence must distinguish "unset" from "set to the default", or
     *  defaults-filled prefs stomp bot.json values. */
    fun loadRaw(kind: String): JSONObject {
        val f = file(kind)
        if (!f.exists()) return JSONObject()
        return try { JSONObject(f.readText()) } catch (t: Throwable) { JSONObject() }
    }

    /** prefs key -> bot.json dotted path (mirror of core/settings_map.py).
     *  NOTE: prefs.maxLvl (bool "max level only" filter) is deliberately NOT
     *  mapped to builder_base.walls.to_level (int) — see settings_map.py. */
    fun mergeSettings(bot: JSONObject, appRaw: JSONObject, villageRaw: JSONObject?): JSONObject {
        val eff = deepMerge(botDefaults(), bot)
        val prefs = appRaw.optJSONObject("prefs") ?: JSONObject()
        fun setPath(root: JSONObject, path: String, value: Any) {
            val parts = path.split(".")
            var cur = root
            for (p in parts.dropLast(1)) {
                val next = cur.optJSONObject(p) ?: JSONObject().also { cur.put(p, it) }
                cur = next
            }
            cur.put(parts.last(), value)
        }
        fun typeOk(path: String, v: Any): Boolean = when (path) {
            "builder_base.walls.to_level", "builder_base.every_minutes",
            "donate.max_taps", "donate.reserve", "upgrades.settings.max_per_run",
            "attacks.per_turn", "builder_base.max_battles", "villages.turns" ->
                v is Int || v is Long
            "attacks.on", "request.on", "donate.on", "donate.gem_donations",
            "builder_base.on", "builder_base.walls.on", "builder_base.upgrades",
            "builder_base.clock", "villages.on", "snacks.on", "collect.on",
            "upgrades.on", "upgrades.helper_hut", "watchdog.restart_after_crash" -> v is Boolean
            else -> true
        }
        val map = mapOf(
            "farmOn" to "attacks.on", "Farming" to "attacks.on",
            "ranked" to "attacks.on", "Ranked" to "attacks.on",
            "request" to "request.on", "castleReq" to "request.on",
            "donate" to "donate.on", "gemDon" to "donate.gem_donations",
            "bbOn" to "builder_base.on", "bbWalls" to "builder_base.walls.on",
            "clock" to "builder_base.clock", "bbEvery" to "builder_base.every_minutes",
            "mvOn" to "villages.on", "snOn" to "snacks.on",
            "wdRestart" to "watchdog.restart_after_crash",
            "removeU" to "request.settings.remove"
        )
        for ((pref, botPath) in map) {
            if (!prefs.has(pref)) continue
            var v: Any = prefs.get(pref)
            if (botPath == "request.settings.remove") {
                v = if (v == true) "unneeded" else "keep"
            }
            if (!typeOk(botPath, v)) continue
            setPath(eff, botPath, v)
        }
        val out = if (villageRaw != null) deepMerge(eff, villageRaw) else eff
        out.put("_prefs", JSONObject(prefs.toString()))
        out.put("_derived", appRaw.optJSONObject("derived") ?: JSONObject())
        return out
    }

    fun save(kind: String, data: JSONObject) {
        val f = file(kind)
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(data.toString(2))
        tmp.renameTo(f)
    }

    fun loadBot() = load("bot")
    fun loadApp() = load("app")
    fun loadExtras() = load("extras")
    fun loadManager() = load("manager")

    /** Fresh read of every file — called at every bot step start. */
    fun reloadAll(): Map<String, JSONObject> =
        listOf("bot", "app", "extras", "manager").associateWith { load(it) }

    companion object {
        fun deepMerge(base: JSONObject, overlay: JSONObject): JSONObject {
            val out = JSONObject(base.toString())
            for (k in overlay.keys()) {
                val v = overlay.get(k)
                val cur = out.opt(k)
                if (v is JSONObject && cur is JSONObject) out.put(k, deepMerge(cur, v))
                else out.put(k, v)
            }
            return out
        }
    }
}
