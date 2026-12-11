package com.sqcocbot.app

import android.graphics.Bitmap
import org.json.JSONObject

/**
 * Kotlin mirror of core/features/ (ALL.py) + core/steps.py (Phase B).
 *
 * Same 13 RealSteps in the same turn order, same gates (dotted bot-settings
 * paths / app prefs), same template names. Each step: gate OFF -> no device
 * action; gate ON -> matcher-driven taps via [Device]. Settings are re-read
 * by BotLoop at every step start (SettingsStore.loadRaw + mergeSettings),
 * exactly like the Python TurnLoop.
 *
 * Device abstraction mirrors core/device.py: screenshot/tap/swipe/waitFor.
 * On device, [AndroidDevice] wraps CaptureService.latestFrame +
 * BotAccessibilityService; tests use a fake.
 */
interface Device {
    fun screenshot(): Bitmap?
    fun tap(x: Int, y: Int)
    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int = 300)
    fun waitFor(template: Bitmap, timeoutS: Float = 5f, threshold: Float = 0.8f): MatchResult
}

/** Production device: latest capture frame + accessibility gestures. */
class AndroidDevice(
    private val frame: () -> Bitmap?,
    private val tapper: (Float, Float) -> Boolean,
    private val swiper: (Float, Float, Float, Float, Long) -> Boolean,
    private val swiperVia: ((Int, Int, Int, Int, Int, Int, Int) -> Boolean)? = null
) : Device, SwipeViaDevice {
    override fun screenshot(): Bitmap? = frame()
    override fun tap(x: Int, y: Int) { tapper(x.toFloat(), y.toFloat()) }
    override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int) {
        swiper(x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat(), durationMs.toLong())
    }

    override fun swipeVia(x1: Int, y1: Int, mx: Int, my: Int, x2: Int, y2: Int, durationMs: Int) {
        val via = swiperVia
        if (via != null) via(x1, y1, mx, my, x2, y2, durationMs)
        else swiper(x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat(), durationMs.toLong())
    }
    override fun waitFor(template: Bitmap, timeoutS: Float, threshold: Float): MatchResult {
        val polls = (timeoutS / 0.5f).toInt().coerceIn(1, 20)
        repeat(polls) {
            val s = screenshot() ?: return MatchResult(false, -1, -1, -1f)
            val r = TemplateMatcher.findTemplate(s, template, threshold)
            if (r.found) return r
        }
        return MatchResult(false, -1, -1, -1f)
    }
}

data class StepResult(
    val step: String,
    val status: String = "done", // done | skipped | failed | not_found
    val actions: List<String> = emptyList(),
    val taps: Int = 0,
    val detail: String = ""
)

class StepContext(
    val device: Device,
    val settings: JSONObject,
    val templates: Map<String, Bitmap> = emptyMap(),
    val threshold: Float = 0.8f,
    val account: String? = null,
    val villageAccounts: List<String> = emptyList(),
    val stats: StatsBook? = null,
    // F3: calibrated per-template thresholds + OCR-second sensing.
    val thresholds: Map<String, Float> = emptyMap(),
    val ocrRects: Map<String, NormRect> = emptyMap(),
    val ocrEnabledFlag: Boolean = true
) {
    fun get(path: String, default: Any? = null): Any? {
        var cur: Any? = settings
        for (part in path.split(".")) {
            cur = (cur as? JSONObject)?.opt(part) ?: return default
        }
        return cur
    }

    fun pref(name: String, default: Boolean = false): Boolean =
        settings.optJSONObject("_prefs")?.optBoolean(name, default) ?: default

    /** (found, x, y, w, h) for template [name] on a fresh screenshot. */
    fun find(name: String): List<Any> {
        val tpl = templates[name] ?: return listOf(false, -1, -1, 0, 0)
        val screen = device.screenshot() ?: return listOf(false, -1, -1, 0, 0)
        // F3: calibrated per-template threshold wins over the global one.
        val r = TemplateMatcher.findTemplate(screen, tpl, thresholds[name] ?: threshold)
        return if (r.found) listOf(true, r.x, r.y, tpl.width, tpl.height)
        else listOf(false, -1, -1, 0, 0)
    }

    fun tapTemplate(name: String, maxTaps: Int = 1): Int {
        var n = 0
        while (n < maxTaps) {
            val f = find(name)
            if (f[0] != true) break
            device.tap((f[1] as Int) + (f[3] as Int) / 2, (f[2] as Int) + (f[4] as Int) / 2)
            n++
        }
        return n
    }

    fun tapIfPresent(name: String): Int = tapTemplate(name, 1)

    // -- F3 OCR-second sensing (template-first, OCR-second, guess-last) --
    fun ocrEnabled(): Boolean = ocrEnabledFlag && pref("ocrOn", true)

    fun ocrLines(region: String? = null): List<OcrReader.OcrLine> {
        if (!ocrEnabled()) return emptyList()
        val screen = device.screenshot() ?: return emptyList()
        return try {
            OcrReader.readLines(screen, region?.let { ocrRects[it] })
        } catch (t: Throwable) {
            android.util.Log.w("BotSteps", "ocr read failed ($region): ${t.message}")
            emptyList()
        }
    }

    fun ocrAmount(region: String? = null): Int? =
        OcrReader.firstAmount(ocrLines(region))

    fun ocrDuration(region: String? = null): Int? =
        OcrReader.firstDuration(ocrLines(region))

    fun ocrPercent(region: String? = null): Float? =
        OcrReader.firstPercent(ocrLines(region))

    fun ocrCountPair(region: String? = null): Pair<Int, Int>? =
        OcrReader.firstCountPair(ocrLines(region))
}

abstract class FeatureStep {
    abstract val name: String
    open val gatePath: String? = null

    open fun gate(ctx: StepContext): Boolean =
        gatePath?.let { ctx.get(it, false) == true } ?: true

    abstract fun run(ctx: StepContext): StepResult

    fun execute(ctx: StepContext): StepResult =
        if (!gate(ctx)) StepResult(name, "skipped", detail = "gate off: $gatePath")
        else run(ctx)
}

/** Home ready / travel / camera — always on (mirror of home_ready.py). */
class HomeReadyStep : FeatureStep() {
    override val name = "home_ready"
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>()
        var taps = 0
        if (ctx.find("home_village")[0] == true)
            return StepResult(name, "done", actions = listOf("already_home"))
        repeat(3) {
            val n = ctx.tapTemplate("popup_close", 1)
            if (n == 0) return@repeat
            taps += n; actions += "close_popup"
            if (ctx.find("home_village")[0] == true)
                return StepResult(name, "done", actions, taps, "home after closing popups")
        }
        ctx.device.swipe(400, 400, 800, 400, 300); actions += "camera_swipe"
        val found = ctx.find("home_village")[0] == true
        return StepResult(name, if (found) "done" else "not_found", actions, taps)
    }
}

/** Collect resources — gate collect.on (mirror of collect.py). */
class CollectStep : FeatureStep() {
    override val name = "collect"
    override val gatePath = "collect.on"
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>(); var taps = 0
        // F3 verify: OCR resource counters (recorded; taps template-driven).
        ctx.ocrAmount("resources")?.let { res ->
            actions += "ocr_resources=$res"
            ctx.stats?.record("resources_read", extra = JSONObject().put("amount", res))
        }
        for (tpl in listOf("collector_gold", "collector_elixir", "collector_dark", "loot_cart")) {
            if (tpl !in ctx.templates) continue
            val n = ctx.tapTemplate(tpl, 10)
            if (n > 0) { taps += n; actions += "collect:${tpl}x$n" }
        }
        return StepResult(name, "done", actions, taps)
    }
}

/** Magic Snacks — gate snacks.on + per-snack (mirror of snacks.py). */
class SnacksStep : FeatureStep() {
    override val name = "snacks"
    override val gatePath = "snacks.on"
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>(); var taps = 0
        for ((id, display, tpl) in SNACK_DEFS) {
            val enabled = ctx.get("snacks.settings.snacks.$display", null) as? Boolean ?: true
            if (!enabled || tpl !in ctx.templates) continue
            val n = ctx.tapTemplate(tpl, 1)
            if (n > 0) { taps += n; actions += "use_snack:$id" }
        }
        return StepResult(name, "done", actions, taps)
    }
    companion object {
        val SNACK_DEFS = listOf(
            Triple("bite", "Builder Bite", "snack_bite"),
            Triple("soup", "Study Soup", "snack_soup"),
            Triple("pancakes", "Power Pancakes", "snack_pancakes"),
            Triple("morsel", "Mighty Morsel", "snack_morsel"),
            Triple("treat", "Training Treat", "snack_treat"),
            Triple("cake", "Clan Castle Cake", "snack_cake"),
            Triple("slice", "Clan Castle Slice", "snack_slice"),
            Triple("bake2", "2x Battle Bake", "snack_bake2"),
            Triple("bake3", "3x Battle Bake", "snack_bake3"),
            Triple("bake4", "4x Battle Bake", "snack_bake4"),
            Triple("lolly", "Loot Cart Lolly", "snack_lolly"),
            Triple("star", "Star Bonus Snack", "snack_star"),
            Triple("contract", "Challenger Contract", "snack_contract")
        )
    }
}

/** Castle request — gate request.on + request.settings.enabled (request.py). */
class RequestStep : FeatureStep() {
    override val name = "request"
    override val gatePath = "request.on"
    override fun gate(ctx: StepContext): Boolean =
        ctx.get("request.on", false) == true &&
            (ctx.get("request.settings.enabled", true) as? Boolean ?: true)
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>(); var taps = 0
        val n0 = ctx.tapIfPresent("clan_castle")
        if (n0 > 0) { taps += n0; actions += "open_castle" }
        val cake = ctx.tapIfPresent("castle_cake")
        if (cake > 0) return StepResult(name, "done", actions + "use_castle_cake", taps + cake, "castle filled by cake")
        val n1 = ctx.tapIfPresent("request_button")
        if (n1 > 0) { taps += n1; actions += "open_request" }
        if (ctx.get("request.settings.remove", "unneeded") == "unneeded") {
            val n2 = ctx.tapIfPresent("remove_unneeded_button")
            if (n2 > 0) { taps += n2; actions += "remove_unneeded" }
        }
        if (ctx.pref("maxLvl", false)) actions += "max_level_filter"
        val n3 = ctx.tapIfPresent("request_send_button")
        if (n3 > 0) { taps += n3; actions += "send_request" }
        return StepResult(name, if (taps > 0) "done" else "not_found", actions, taps)
    }
}

/** Donations — gate donate.on, bounded by donate.max_taps (donate.py). */
class DonateStep : FeatureStep() {
    override val name = "donate"
    override val gatePath = "donate.on"
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>(); var taps = 0
        val maxTaps = (ctx.get("donate.max_taps", 120) as? Number)?.toInt() ?: 120
        val order = ctx.get("donate.order", "bottom_first") as? String ?: "bottom_first"
        val gem = ctx.get("donate.gem_donations", false) == true
        taps += ctx.tapIfPresent("clan_chat_button")
        var donated = 0
        while (donated < maxTaps) {
            var n = ctx.tapTemplate(if (gem) "gem_donate_button" else "donate_button", 1)
            if (n == 0 && gem) n = ctx.tapTemplate("donate_button", 1)
            if (n == 0) break
            donated += n; taps += n
            actions += if (gem) "gem_donate" else "donate"
            if (order == "bottom_first") ctx.device.swipe(400, 600, 400, 300, 250)
            else ctx.device.swipe(400, 300, 400, 600, 250)
        }
        return StepResult(name, "done", actions, taps, "donated=$donated")
    }
}

/** Home upgrades — gate upgrades.on, max_per_run bound (upgrades.py). */
class UpgradesStep : FeatureStep() {
    override val name = "upgrades"
    override val gatePath = "upgrades.on"
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>(); var taps = 0
        val maxPerRun = (ctx.get("upgrades.settings.max_per_run", 3) as? Number)?.toInt() ?: 3
        val n0 = ctx.tapIfPresent("build_menu_button")
        if (n0 > 0) { taps += n0; actions += "open_build_menu" }
        // F3 (OCR-second): builders-free count replaces the blind guess.
        ctx.ocrCountPair("builders")?.let { pair ->
            actions += "ocr_builders=${pair.first}/${pair.second}"
            if (pair.first <= 0)
                return StepResult(name, "done", actions, taps, "no free builder (ocr)")
        }
        ctx.ocrDuration("upgrade_timer")?.let { actions += "ocr_timer_s=$it" }
        var started = 0
        while (started < maxPerRun) {
            val n = ctx.tapTemplate("upgrade_button", 1)
            if (n == 0) break
            taps += n
            val c = ctx.tapIfPresent("upgrade_confirm_button"); taps += c
            started++; actions += "start_upgrade"
            if (c == 0) break // unconfirmed: never blind-repeat a spend
        }
        return StepResult(name, "done", actions, taps, "started=$started")
    }
}

/** Helper Hut — gate upgrades.helper_hut (helper_hut.py). */
class HelperHutStep : FeatureStep() {
    override val name = "helper_hut"
    override val gatePath = "upgrades.helper_hut"
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>(); var taps = 0
        val n0 = ctx.tapIfPresent("helper_hut_button")
        if (n0 > 0) { taps += n0; actions += "open_helper_hut" }
        if (ctx.pref("apprentice", true)) {
            val n = ctx.tapIfPresent("apprentice_start_button")
            if (n > 0) { taps += n; actions += "start_apprentice" }
        }
        if (ctx.pref("labAsst", true)) {
            val n = ctx.tapIfPresent("lab_assistant_start_button")
            if (n > 0) { taps += n; actions += "start_lab_assistant" }
        }
        return StepResult(name, "done", actions, taps)
    }
}

/** Hero equipment — gate upgrades.on (hero_gear.py). */
class HeroGearStep : FeatureStep() {
    override val name = "hero_gear"
    override val gatePath = "upgrades.on"
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>(); var taps = 0
        val n0 = ctx.tapIfPresent("hero_gear_button")
        if (n0 > 0) { taps += n0; actions += "open_hero_gear" }
        // F3 (OCR-second): ore balance read (logged; taps template-driven).
        ctx.ocrAmount("ore")?.let { ore ->
            actions += "ocr_ore=$ore"
            ctx.stats?.record("ore_read", extra = JSONObject().put("amount", ore))
        }
        val maxPerRun = (ctx.get("upgrades.settings.max_per_run", 3) as? Number)?.toInt() ?: 3
        var swapped = 0
        while (swapped < maxPerRun) {
            val n = ctx.tapTemplate("gear_swap_button", 1)
            if (n == 0) break
            taps += n
            val c = ctx.tapIfPresent("gear_confirm_button"); taps += c
            swapped++; actions += "swap_gear"
            if (c == 0) break
        }
        return StepResult(name, "done", actions, taps, "swapped=$swapped")
    }
}

/** Home attacks — gate attacks.on (home_attacks.py). Recorded replay uses
 *  AttackPlan (attack_record.py mirror below). */
class HomeAttacksStep : FeatureStep() {
    override val name = "attacks"
    override val gatePath = "attacks.on"
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>(); var taps = 0
        val perTurn = (ctx.get("attacks.per_turn", 1) as? Number)?.toInt() ?: 1
        val strategy = ctx.get("attacks.strategy", "drag") as? String ?: "drag"
        val n0 = ctx.tapIfPresent("battle_button")
        if (n0 > 0) { taps += n0; actions += "open_battle" }
        val n1 = ctx.tapIfPresent("find_match_button")
        if (n1 > 0) { taps += n1; actions += "find_match" }
        // F3 (OCR-second): search-screen loot vs attacks.min_loot.
        ctx.ocrAmount("loot")?.let { loot ->
            actions += "ocr_loot=$loot"
            ctx.stats?.record("loot_read", extra = JSONObject().put("amount", loot))
            val target = (ctx.get("attacks.min_loot", 0) as? Number)?.toInt() ?: 0
            if (target > 0 && loot < target) {
                actions += "skip_low_loot"
                return StepResult(name, "done", actions, taps,
                    "loot=$loot below min_loot=$target")
            }
        }
        var attacks = 0
        while (attacks < perTurn) {
            val n = ctx.tapIfPresent("attack_button")
            if (n == 0) break
            taps += n; actions += "start_attack"
            if (strategy == "recorded") {
                val plan = ctx.settings.opt("_attack_plan") as? AttackPlan
                if (plan != null) taps += plan.replay(ctx.device)
            } else {
                for (tpl in listOf("deploy_point_left", "deploy_point_right", "deploy_point_top"))
                    taps += ctx.tapTemplate(tpl, 3)
                taps += ctx.tapIfPresent("spell_button")
                taps += ctx.tapIfPresent("hero_ability_button")
            }
            attacks++
            taps += ctx.tapIfPresent("return_home_button")
        }
        return StepResult(name, "done", actions, taps, "attacks=$attacks strategy=$strategy")
    }
}

/** Ranked attacks — gate prefs.ranked/Ranked (ranked.py). */
class RankedStep : FeatureStep() {
    override val name = "ranked"
    override fun gate(ctx: StepContext): Boolean =
        ctx.pref("ranked", false) || ctx.pref("Ranked", false) || ctx.get("ranked.on", false) == true
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>(); var taps = 0
        if ("army_ready_marker" in ctx.templates && ctx.find("army_ready_marker")[0] != true)
            return StepResult(name, "skipped", detail = "army not ready")
        // F3 (OCR-second): daily-attack counter read.
        ctx.ocrCountPair("ranked_counter")?.let { actions += "ocr_ranked=${it.first}/${it.second}" }
        val n0 = ctx.tapIfPresent("ranked_button")
        if (n0 > 0) { taps += n0; actions += "open_ranked" }
        val n1 = ctx.tapIfPresent("ranked_attack_button")
        if (n1 > 0) { taps += n1; actions += "start_ranked_attack" }
        return StepResult(name, "done", actions, taps)
    }
}

/** Builder Base attacks — gate builder_base.on (bb_attacks.py). */
class BuilderBaseStep : FeatureStep() {
    override val name = "builder_base"
    override val gatePath = "builder_base.on"
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>(); var taps = 0
        val visit = ctx.get("builder_base.visit", "star_bonus") as? String ?: "star_bonus"
        val maxBattles = (ctx.get("builder_base.max_battles", 6) as? Number)?.toInt() ?: 6
        val n0 = ctx.tapIfPresent("builder_boat_button")
        if (n0 > 0) { taps += n0; actions += "travel_to_bb" }
        if (ctx.get("builder_base.clock", true) == true) {
            val n = ctx.tapIfPresent("clock_tower_button")
            if (n > 0) { taps += n; actions += "clock_tower_boost" }
        }
        var battles = 0
        if (visit != "collect_only") {
            while (battles < maxBattles) {
                if ("bb_army_ready_marker" in ctx.templates &&
                    ctx.find("bb_army_ready_marker")[0] != true) {
                    actions += "bb_army_not_ready"; break
                }
                val n = ctx.tapIfPresent("bb_attack_button")
                if (n == 0) break
                taps += n; actions += "bb_attack"
                taps += ctx.tapTemplate("bb_deploy_point", 4)
                taps += ctx.tapIfPresent("bb_hero_ability_button")
                battles++
                if (visit == "star_bonus" && ctx.find("star_bonus_claimed_marker")[0] == true) {
                    actions += "star_bonus_done"; break
                }
            }
        }
        val nh = ctx.tapIfPresent("return_home_button")
        if (nh > 0) { taps += nh; actions += "return_home" }
        return StepResult(name, "done", actions, taps, "battles=$battles visit=$visit")
    }
}

/** BB upgrades + walls — sub-gates (bb_upgrades.py). */
class BbUpgradesStep : FeatureStep() {
    override val name = "bb_upgrades"
    override fun gate(ctx: StepContext): Boolean =
        ctx.get("builder_base.upgrades", false) == true ||
            ctx.get("builder_base.walls.on", false) == true
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>(); var taps = 0
        if (ctx.get("builder_base.upgrades", false) == true) {
            taps += ctx.tapIfPresent("bb_build_menu_button")
            val n = ctx.tapIfPresent("bb_upgrade_button")
            if (n > 0) {
                taps += n
                taps += ctx.tapIfPresent("bb_upgrade_confirm_button")
                actions += "bb_start_upgrade"
            }
        }
        if (ctx.get("builder_base.walls.on", false) == true) {
            // F3 (OCR-second): wall level text when no profile read exists.
            ctx.ocrAmount("bb_wall_level")?.let { actions += "ocr_wall_level=$it" }
            val toLevel = (ctx.get("builder_base.walls.to_level", 5) as? Number)?.toInt() ?: 5
            val pay = ctx.get("builder_base.walls.pay", "elixir") as? String ?: "elixir"
            val n = ctx.tapIfPresent("bb_wall_button")
            if (n > 0) {
                taps += n
                val c = when (pay) {
                    "gold" -> ctx.tapIfPresent("bb_wall_pay_gold")
                    "both" -> ctx.tapIfPresent("bb_wall_pay_gold") + ctx.tapIfPresent("bb_wall_pay_elixir")
                    else -> ctx.tapIfPresent("bb_wall_pay_elixir")
                }
                taps += c
                actions += "bb_wall_upgrade:to=$toLevel:pay=$pay"
            }
        }
        return StepResult(name, "done", actions, taps)
    }
}

/** Clan Capital raids — gate prefs.capAuto (capital_raids.py). */
class CapitalRaidsStep : FeatureStep() {
    override val name = "capital"
    override fun gate(ctx: StepContext): Boolean =
        ctx.pref("capAuto", false) || ctx.get("capital.on", false) == true ||
            ctx.get("capital.auto", false) == true
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>(); var taps = 0
        val n0 = ctx.tapIfPresent("capital_button")
        if (n0 > 0) { taps += n0; actions += "open_capital" }
        var attacks = 0
        while (attacks < 50) {
            if ("capital_attacks_left_marker" in ctx.templates &&
                ctx.find("capital_attacks_left_marker")[0] != true) {
                actions += "no_attacks_left"; break
            }
            val n = ctx.tapIfPresent("capital_attack_button")
            if (n == 0) break
            taps += n; actions += "start_raid_attack"
            // F3 (OCR-second): district destroyed % (was a pure guess).
            ctx.ocrPercent("capital_district")?.let { actions += "ocr_district_pct=$it" }
            taps += ctx.tapTemplate("capital_deploy_point", 6)
            taps += ctx.tapIfPresent("capital_spell_button")
            attacks++
            if (ctx.get("capital.end_mode", "wait") == "fast_exit") {
                taps += ctx.tapIfPresent("capital_fast_exit_button")
                actions += "fast_exit"
            }
        }
        return StepResult(name, "done", actions, taps, "raids=$attacks")
    }
}

/** Capital Gold upgrades — gate capital_gold.on (capital_gold.py). */
class CapitalGoldStep : FeatureStep() {
    override val name = "capital_gold"
    override fun gate(ctx: StepContext): Boolean =
        ctx.get("capital_gold.on", false) == true ||
            ctx.get("capital_gold.upgrades", false) == true
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>(); var taps = 0
        // F3 (OCR-second): capital gold balance read before spending.
        ctx.ocrAmount("capital_gold")?.let { gold ->
            actions += "ocr_capital_gold=$gold"
            ctx.stats?.record("capital_gold_read", extra = JSONObject().put("amount", gold))
        }
        if (ctx.get("capital_gold.target", "hall_first") == "hall_first") {
            val n = ctx.tapIfPresent("capital_hall_upgrade_button")
            if (n > 0) { taps += n; actions += "capital_hall_first" }
        }
        val n = ctx.tapIfPresent("capital_upgrade_button")
        if (n > 0) {
            taps += n
            taps += ctx.tapIfPresent("capital_upgrade_confirm_button")
            actions += "capital_gold_upgrade"
        }
        return StepResult(name, "done", actions, taps)
    }
}

/** Forge claim/craft + give — prefs cpForgeClaim/cpForgeCraft/cpContrib (forge.py). */
class ForgeStep : FeatureStep() {
    override val name = "forge"
    override fun gate(ctx: StepContext): Boolean =
        ctx.pref("cpForgeClaim", false) || ctx.pref("cpForgeCraft", false) ||
            ctx.pref("cpContrib", false) || ctx.get("forge.on", false) == true
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>(); var taps = 0
        val n0 = ctx.tapIfPresent("forge_button")
        if (n0 > 0) { taps += n0; actions += "open_forge" }
        if (ctx.pref("cpForgeClaim", false)) {
            val n = ctx.tapTemplate("forge_claim_button", 5)
            if (n > 0) { taps += n; actions += "claim_forge" }
        }
        if (ctx.pref("cpForgeCraft", false)) {
            val full = ctx.find("storages_almost_full_marker")[0] == true ||
                "storages_almost_full_marker" !in ctx.templates
            if (full) {
                val n = ctx.tapIfPresent("forge_craft_button")
                if (n > 0) {
                    taps += n
                    taps += ctx.tapIfPresent("forge_craft_confirm_button")
                    actions += "craft_capital_gold"
                }
            }
        }
        if (ctx.pref("cpContrib", false)) {
            val n = ctx.tapIfPresent("capital_contribute_button")
            if (n > 0) {
                taps += n
                taps += ctx.tapIfPresent("capital_contribute_confirm_button")
                actions += "contribute_capital_gold"
            }
        }
        return StepResult(name, "done", actions, taps)
    }
}

/** Clan Games — gate prefs.gamesAuto (clan_games.py). */
class ClanGamesStep : FeatureStep() {
    override val name = "clan_games"
    override fun gate(ctx: StepContext): Boolean =
        ctx.pref("gamesAuto", false) || ctx.get("clan_games.on", false) == true ||
            ctx.get("clan_games.auto", false) == true
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>(); var taps = 0
        if ("clan_games_live_marker" in ctx.templates &&
            ctx.find("clan_games_live_marker")[0] != true)
            return StepResult(name, "skipped", detail = "clan games not live")
        val n0 = ctx.tapIfPresent("clan_games_button")
        if (n0 > 0) { taps += n0; actions += "open_clan_games" }
        // F3 (OCR-second): games progress % read.
        ctx.ocrPercent("clan_games")?.let { actions += "ocr_games_pct=$it" }
        var played = 0
        while (played < 20) {
            val n = ctx.tapIfPresent("clan_games_challenge_button")
            if (n == 0) break
            taps += n; actions += "start_challenge"
            taps += ctx.tapTemplate("clan_games_deploy_point", 4)
            played++
        }
        if (ctx.pref("gamesAuto", false) && ctx.get("clan_games.claim_rewards", true) == true) {
            val n = ctx.tapIfPresent("clan_games_claim_button")
            if (n > 0) { taps += n; actions += "claim_games_rewards" }
        }
        return StepResult(name, "done", actions, taps, "played=$played")
    }
}

/** Multi-village rotation — gate villages.on / prefs.mvOn (multi_village.py). */
class MultiVillageStep : FeatureStep() {
    override val name = "villages"
    override val gatePath = "villages.on"
    override fun gate(ctx: StepContext): Boolean =
        ctx.get("villages.on", false) == true || ctx.pref("mvOn", false)

    fun nextAccount(accounts: List<String>, order: List<Int>, current: String?): String? {
        if (accounts.isEmpty()) return null
        val ordered = rotationOrder(accounts, order.map { it.toString() })
        if (current == null || current !in ordered) return ordered.firstOrNull()
        return ordered[(ordered.indexOf(current) + 1) % ordered.size]
    }

    override fun run(ctx: StepContext): StepResult {
        val orderArr = ctx.settings.optJSONObject("villages")?.optJSONArray("order")
        val order = mutableListOf<String>()
        if (orderArr != null) for (i in 0 until orderArr.length()) order += orderArr.optString(i)
        val nxt = nextAccount(ctx.villageAccounts, order.map { it.toIntOrNull() ?: 0 }, ctx.account)
            ?: return StepResult(name, "not_found", detail = "no village profiles")
        ctx.stats?.record("village_switch", ctx.account,
            JSONObject().put("to_account", nxt))
        return StepResult(name, "done", actions = listOf("switch_to:$nxt"),
            detail = "next=$nxt turns=${ctx.get("villages.turns", 1)} rule=${ctx.get("villages.rule", "turns")}")
    }
}

/** Rewards — rw* prefs + extras.shop_free_gift (rewards.py). */
class RewardsStep : FeatureStep() {
    override val name = "rewards"
    override fun gate(ctx: StepContext): Boolean =
        ctx.pref("rwCollect", false) || ctx.pref("rwDaily", false) ||
            ctx.pref("rwFree", false) || ctx.pref("rwGraves", false) ||
            ctx.get("extras.shop_free_gift", false) == true ||
            ctx.get("rewards.on", false) == true
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>(); var taps = 0
        if (ctx.pref("rwDaily", false)) {
            val n = ctx.tapTemplate("daily_reward_button", 3)
            if (n > 0) { taps += n; actions += "claim_daily" }
        }
        if (ctx.pref("rwCollect", false)) {
            val n = ctx.tapIfPresent("star_bonus_button")
            if (n > 0) { taps += n; actions += "claim_star_bonus" }
            val n2 = ctx.tapTemplate("treasure_hunt_button", 4)
            if (n2 > 0) { taps += n2; actions += "treasure_hunt" }
        }
        if (ctx.pref("rwGraves", false)) {
            val n = ctx.tapTemplate("grave_button", 5)
            if (n > 0) { taps += n; actions += "clear_graves" }
        }
        if (ctx.pref("rwFree", false) || ctx.get("extras.shop_free_gift", false) == true) {
            val n = ctx.tapIfPresent("shop_free_gift_button")
            if (n > 0) { taps += n; actions += "claim_free_gift" }
        }
        val nr = ctx.tapIfPresent("rate_never_button")
        if (nr > 0) { taps += nr; actions += "rate_never" }
        val nc = ctx.tapTemplate("popup_close", 3)
        if (nc > 0) { taps += nc; actions += "close_leftover" }
        return StepResult(name, "done", actions, taps)
    }
}

/** Battle conditions / speed / end rules (battle_conditions.py). */
class BattleConditionsStep : FeatureStep() {
    override val name = "battle_conditions"
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>(); var taps = 0
        if (ctx.pref("bbFF", false) || ctx.get("attacks.fast_forward", false) == true) {
            val n = ctx.tapIfPresent("fast_forward_button")
            if (n > 0) { taps += n; actions += "fast_forward" }
        }
        var state = ctx.settings.optJSONObject("_battle_state") ?: JSONObject()
        if (state.length() == 0) {
            // F3 (OCR-second): battle timer read when no counters supplied.
            ctx.ocrDuration("battle_timer")?.let { secs ->
                actions += "ocr_battle_timer_s=$secs"
                state = JSONObject().put("loot_gained", 0).put("troops_left", 1)
                    .put("stars", 0).put("ranked", false)
            }
        }
        if (shouldEndBattle(ctx, state.optInt("loot_gained", 0), state.optInt("troops_left", 1),
                state.optInt("stars", 0), state.optBoolean("ranked", false))) {
            val n = ctx.tapIfPresent("end_battle_button")
            if (n > 0) { taps += n; actions += "end_battle_early" }
        }
        return StepResult(name, "done", actions, taps)
    }
    companion object {
        fun shouldEndBattle(ctx: StepContext, lootGained: Int, troopsLeft: Int,
                            stars: Int, ranked: Boolean): Boolean {
            if (ranked) return false
            val target = (ctx.get("attacks.end_loot_target", 0) as? Number)?.toInt() ?: 0
            if (target > 0 && lootGained >= target) return true
            if (ctx.get("attacks.end_when_no_troops", false) == true && troopsLeft <= 0) return true
            if (ctx.get("attacks.end_after_3stars", false) == true && stars >= 3) return true
            return false
        }
    }
}

/** Connection guard — always on (connection_guard.py). */
class ConnectionGuardStep : FeatureStep() {
    override val name = "connection_guard"
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>(); var taps = 0
        for (tpl in listOf("disconnect_dialog", "other_device_dialog", "connection_lost_dialog")) {
            if (tpl !in ctx.templates) continue
            if (ctx.find(tpl)[0] != true) continue
            val n = ctx.tapIfPresent("reconnect_button")
            if (n > 0) { taps += n; actions += "reconnect:$tpl" }
            else actions += "disconnect_seen:$tpl"
            break
        }
        return StepResult(name, "done", actions, taps)
    }
}

/** Emulator claims on-screen equivalent — prefs emClaim/emTake/emPrev
 *  (emulator_claims.py; the claim book itself is InstanceClaims below). */
class EmulatorClaimsStep : FeatureStep() {
    override val name = "emulator_claims"
    override fun gate(ctx: StepContext): Boolean =
        ctx.pref("emClaim", false) || ctx.pref("emTake", false) || ctx.pref("emPrev", false)
    override fun run(ctx: StepContext): StepResult {
        val actions = mutableListOf<String>(); var taps = 0
        if (ctx.pref("emClaim", false)) {
            val n = ctx.tapIfPresent("instance_claim_button")
            if (n > 0) { taps += n; actions += "claim_instance" }
        }
        if (ctx.pref("emTake", false)) {
            val n = ctx.tapIfPresent("instance_take_button")
            if (n > 0) { taps += n; actions += "take_instance" }
        }
        return StepResult(name, "done", actions, taps)
    }
}

/** Attack plan JSON in/out + replay (attack_record.py mirror). */
class AttackPlan(
    var name: String = "New attack",
    var townHall: Int = 0,
    val army: MutableMap<String, Int> = mutableMapOf(),
    val actions: MutableList<JSONObject> = mutableListOf(),
    var tested: Boolean = false,
    val lastResult: MutableMap<String, Any> = mutableMapOf()
) {
    fun toJson(): JSONObject = JSONObject()
        .put("name", name).put("town_hall", townHall)
        .put("army", JSONObject(army as Map<*, *>))
        .put("actions", org.json.JSONArray(actions))
        .put("tested", tested)
        .put("last_result", JSONObject(lastResult as Map<*, *>))

    fun replay(device: Device): Int {
        var n = 0
        for (a in actions) {
            if (a.optString("kind") == "swipe") {
                device.swipe(a.optInt("x1"), a.optInt("y1"), a.optInt("x2"), a.optInt("y2"),
                    a.optInt("duration_ms", 300))
            } else {
                device.tap(a.optInt("x"), a.optInt("y"))
            }
            n++
        }
        return n
    }

    fun health(): Map<String, Any> = mapOf(
        "tested" to tested, "actions" to actions.size,
        "shareable" to (tested && actions.isNotEmpty())
    )

    companion object {
        fun fromJson(data: JSONObject): AttackPlan {
            val p = AttackPlan(
                name = data.optString("name", "New attack"),
                townHall = data.optInt("town_hall", 0),
                tested = data.optBoolean("tested", false)
            )
            val arr = data.optJSONArray("actions") ?: org.json.JSONArray()
            for (i in 0 until arr.length()) p.actions += arr.optJSONObject(i) ?: JSONObject()
            return p
        }
    }
}

/** Recording wrapper (attack_record.py RecordingDevice mirror). */
class RecordingDevice(private val inner: Device, val plan: AttackPlan = AttackPlan()) : Device {
    override fun screenshot(): Bitmap? = inner.screenshot()
    override fun tap(x: Int, y: Int) {
        plan.actions += JSONObject().put("kind", "tap").put("x", x).put("y", y)
        inner.tap(x, y)
    }
    override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int) {
        plan.actions += JSONObject().put("kind", "swipe").put("x1", x1).put("y1", y1)
            .put("x2", x2).put("y2", y2).put("duration_ms", durationMs)
        inner.swipe(x1, y1, x2, y2, durationMs)
    }
    override fun waitFor(template: Bitmap, timeoutS: Float, threshold: Float): MatchResult =
        inner.waitFor(template, timeoutS, threshold)
}

/** Attack record step — replays settings._attack_plan (attack_record.py). */
class AttackRecordStep : FeatureStep() {
    override val name = "attack_record"
    override val gatePath = "attacks.on"
    override fun run(ctx: StepContext): StepResult {
        val plan = ctx.settings.opt("_attack_plan") as? AttackPlan
            ?: return StepResult(name, "not_found", detail = "no attack plan loaded")
        val n = plan.replay(ctx.device)
        return StepResult(name, "done", taps = n, detail = "replayed=$n")
    }
}

/** Watchdog policy (watchdog.py mirror): crash rules + resume guard. */
class Watchdog(
    var restartAfterCrash: Boolean = true,
    var maxCrashes: Int = 3,
    var windowS: Double = 900.0,
    var disableAfter: Int = 2
) {
    private val crashes = mutableListOf<Pair<String, Double>>()
    val disabledSteps = mutableSetOf<String>()

    fun recordCrash(step: String, now: Double = System.currentTimeMillis() / 1000.0): String {
        crashes += step to now
        val recent = crashes.filter { now - it.second <= windowS }
        val same = recent.count { it.first == step }
        return when {
            recent.size >= maxCrashes -> "loop_stop"
            same >= disableAfter -> { disabledSteps += step; "step_disabled" }
            !restartAfterCrash -> "stopped_off"
            else -> "recovered"
        }
    }

    fun isDisabled(step: String): Boolean = step in disabledSteps

    fun shouldResumeStep(step: String, checkpoint: JSONObject?): Boolean {
        if (checkpoint == null) return true
        if (checkpoint.optBoolean("in_battle", false)) return false
        if (step in SPENDING && checkpoint.optString("last_step") == step &&
            checkpoint.optString("last_status") == "started") return false
        return true
    }

    fun bootShouldStart(prefs: JSONObject, wasRunning: Boolean): Boolean =
        prefs.optBoolean("wdBoot", false) && wasRunning

    companion object {
        val SPENDING = setOf("donate", "upgrades", "hero_gear", "attacks", "request",
            "capital", "capital_gold", "forge", "bb_upgrades", "clan_games", "helper_hut")
    }
}

/** Watchdog step — policy evaluation only, no device action (watchdog.py). */
class WatchdogStep : FeatureStep() {
    override val name = "watchdog"
    override val gatePath = "watchdog.restart_after_crash"
    override fun run(ctx: StepContext): StepResult {
        val wd = ctx.settings.opt("_watchdog") as? Watchdog
            ?: return StepResult(name, "done", detail = "no watchdog state")
        val cp = ctx.settings.optJSONObject("_checkpoint")
        val last = cp?.optString("last_step", "") ?: ""
        val resume = if (last.isEmpty()) true else wd.shouldResumeStep(last, cp)
        return StepResult(name, "done", actions = listOf("resume:$last=$resume"),
            detail = "resume_last=$resume")
    }
}

/** Stats book (stats_book.py mirror): JSONL append + in-memory summary. */
class StatsBook(private val path: java.io.File? = null, var enabled: Boolean = true) {
    val counts = mutableMapOf<String, Int>()
    val loot = mutableMapOf<String, Int>()
    var events: Int = 0

    fun record(kind: String, account: String? = null, extra: JSONObject = JSONObject()) {
        if (!enabled) return
        val ev = JSONObject(extra.toString()).put("kind", kind).put("account", account ?: "")
        counts[kind] = (counts[kind] ?: 0) + 1
        events++
        for (res in listOf("gold", "elixir", "dark")) {
            if (extra.has(res)) loot[res] = (loot[res] ?: 0) + extra.optInt(res)
        }
        path?.let {
            it.parentFile?.mkdirs()
            it.appendText(ev.toString() + "\n")
        }
    }

    fun summary(): Map<String, Any> = mapOf("counts" to counts, "loot" to loot, "events" to events)

    fun reset() {
        counts.clear(); loot.clear(); events = 0
        path?.let { if (it.exists()) it.writeText("") }
    }
}

/** Stats step — gate prefs.statsOn (stats_book.py). */
class StatsBookStep : FeatureStep() {
    override val name = "stats_book"
    override fun gate(ctx: StepContext): Boolean = ctx.pref("statsOn", true)
    override fun run(ctx: StepContext): StepResult {
        val stats = ctx.stats
            ?: return StepResult(name, "not_found", detail = "no stats book bound")
        // F3 (OCR-second): result-screen loot read into the book.
        ctx.ocrAmount("result_loot")?.let { loot ->
            ctx.stats?.record("result_loot_read", extra = JSONObject().put("amount", loot))
        }
        val s = stats.summary()
        return StepResult(name, "done", actions = listOf("events=${s["events"]}"),
            detail = s["counts"].toString())
    }
}

/** Workers step — read -> plan (workers.py WorkersStep mirror). */
class WorkersStep : FeatureStep() {
    override val name = "workers"
    override fun run(ctx: StepContext): StepResult {
        val state = Workers.readState(ctx)
        val plan = Workers.plan(ctx.settings)
        ctx.stats?.record("worker_plan", ctx.account,
            JSONObject().put("steps", plan.size))
        return StepResult(name, "done", actions = listOf("plan:${plan.joinToString(",")}"),
            detail = "reads=${state.keys.sorted()}")
    }
}

/** License/integrity — SQCOCBot's OWN local check only (license_integrity.py).
 *  No server, no upstream endpoints, no third-party keys. */
object LicenseIntegrity {
    private val KEY_RE = Regex("^SQCOC-[A-Z0-9]{4}-[A-Z0-9]{4}-[A-Z0-9]{4}$")
    fun checkKeyFormat(key: String?): Boolean = key.isNullOrEmpty() || KEY_RE.matches(key.trim())

    fun verifyAssets(root: java.io.File): Map<String, Any> {
        val manifestFile = java.io.File(root, "MANIFEST.json")
        if (!manifestFile.exists()) return mapOf("ok" to false, "checked" to 0, "detail" to "no MANIFEST.json")
        val manifest = try { JSONObject(manifestFile.readText()) } catch (t: Throwable) {
            return mapOf("ok" to false, "checked" to 0, "detail" to "manifest unreadable")
        }
        val files = manifest.optJSONObject("files") ?: manifest
        var checked = 0
        val missing = mutableListOf<String>(); val mismatch = mutableListOf<String>()
        for (rel in files.keys()) {
            checked++
            val p = java.io.File(root, rel)
            if (!p.exists()) { missing += rel; continue }
            val want = files.opt(rel)
            val expected = if (want is JSONObject) want.optString("sha256") else want?.toString() ?: ""
            if (expected.isNotEmpty()) {
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(p.readBytes()).joinToString("") { "%02x".format(it) }
                if (digest != expected) mismatch += rel
            }
        }
        return mapOf("ok" to (missing.isEmpty() && mismatch.isEmpty()), "checked" to checked,
            "missing" to missing, "mismatch" to mismatch)
    }
}

/** License step — local check only (license_integrity.py). */
class LicenseIntegrityStep : FeatureStep() {
    override val name = "license_integrity"
    override fun run(ctx: StepContext): StepResult {
        val keyOk = LicenseIntegrity.checkKeyFormat(ctx.settings.optString("_license_key", "").ifEmpty { null })
        val root = ctx.settings.optString("_assets_root", "")
        val report = if (root.isNotEmpty()) LicenseIntegrity.verifyAssets(java.io.File(root))
            else mapOf("ok" to true, "checked" to 0)
        val ok = keyOk && report["ok"] == true
        return StepResult(name, if (ok) "done" else "failed",
            actions = listOf("key_format_ok=$keyOk", "assets_ok=${report["ok"]} checked=${report["checked"]}"),
            detail = "local integrity only; no server contacted")
    }
}

/** Instance claim book (emulator_claims.py InstanceClaims mirror). */
class InstanceClaims(private val path: java.io.File) {
    private fun load(): JSONObject =
        if (path.exists()) try { JSONObject(path.readText()) } catch (t: Throwable) { JSONObject() }
        else JSONObject()

    private fun save(data: JSONObject) {
        path.parentFile?.mkdirs()
        val tmp = java.io.File(path.parentFile, path.name + ".tmp")
        tmp.writeText(data.toString(2)); tmp.renameTo(path)
    }

    fun claim(slot: Int, bot: String, force: Boolean = false): Boolean {
        val data = load()
        val cur = data.optJSONObject(slot.toString())
        if (cur != null && cur.optString("bot") != bot && !force) return false
        data.put(slot.toString(), JSONObject().put("bot", bot)
            .put("claimed_at", System.currentTimeMillis() / 1000.0))
        save(data); return true
    }

    fun release(slot: Int, bot: String): Boolean {
        val data = load()
        val cur = data.optJSONObject(slot.toString()) ?: return false
        if (cur.optString("bot") != bot) return false
        data.remove(slot.toString()); save(data); return true
    }

    fun owner(slot: Int): String? = load().optJSONObject(slot.toString())?.optString("bot")

    fun freeSlots(total: Int = 4): List<Int> {
        val data = load()
        return (0 until total).filter { !data.has(it.toString()) }
    }
}

/** Workers equivalents (workers.py mirror): state reader, planner, actions,
 *  navigation — all driven through the injectable [Device]. */
object Workers {
    val MARKERS = listOf("builders_free_marker", "army_ready_marker",
        "storages_full_marker", "home_village")

    fun readState(ctx: StepContext): Map<String, Boolean> =
        MARKERS.filter { it in ctx.templates }
            .associateWith { ctx.find(it)[0] == true }

    fun plan(settings: JSONObject): List<String> {
        fun on(path: String) = settings.optPathBool(path)
        val prefs = settings.optJSONObject("_prefs") ?: JSONObject()
        val out = mutableListOf<String>()
        if (on("collect.on")) out += "collect"
        if (on("snacks.on")) out += "snacks"
        if (on("request.on")) out += "request"
        if (on("donate.on")) out += "donate"
        if (on("upgrades.on")) out += "upgrades"
        if (on("attacks.on")) out += "attacks"
        if (prefs.optBoolean("capAuto", false) || on("capital.on")) out += "capital"
        if (on("capital_gold.on")) out += "capital_gold"
        if (on("builder_base.on")) out += "builder_base"
        if (prefs.optBoolean("gamesAuto", false) || on("clan_games.on")) out += "clan_games"
        return out
    }

    fun executeActions(device: Device, actions: List<JSONObject>): Int {
        var n = 0
        for (a in actions) {
            if (a.optString("kind") == "swipe") {
                device.swipe(a.optInt("x1"), a.optInt("y1"), a.optInt("x2"), a.optInt("y2"),
                    a.optInt("duration_ms", 300))
            } else device.tap(a.optInt("x"), a.optInt("y"))
            n++
        }
        return n
    }

    fun goHome(ctx: StepContext): Boolean {
        repeat(3) {
            if (ctx.find("home_village")[0] == true) return true
            if (ctx.tapTemplate("popup_close", 1) == 0) return@repeat
        }
        return ctx.find("home_village")[0] == true
    }
}

fun JSONObject.optPathBool(path: String): Boolean {
    var cur: Any? = this
    for (part in path.split(".")) cur = (cur as? JSONObject)?.opt(part) ?: return false
    return cur == true
}

fun rotationOrder(accounts: List<String>, order: List<String>): List<String> {
    if (order.isEmpty()) return accounts
    val pos = accounts.withIndex().associate { it.value to it.index }
    return accounts.sortedWith(compareBy(
        { if (it in order) 0 else 1 },
        { order.indexOf(it).takeIf { i -> i >= 0 } ?: pos[it] ?: 0 }
    ))
}

/** The 13 RealSteps in turn order (checklist §4) + support steps. */
object BotSteps {
    val REAL_STEPS: List<FeatureStep> = listOf(
        HomeReadyStep(), CollectStep(), SnacksStep(), RequestStep(), DonateStep(),
        UpgradesStep(), HomeAttacksStep(), CapitalRaidsStep(), CapitalGoldStep(),
        BuilderBaseStep(), RankedStep(), MultiVillageStep(), ClanGamesStep()
    )
    val SUPPORT_STEPS: List<FeatureStep> = listOf(
        HelperHutStep(), HeroGearStep(), BattleConditionsStep(), BbUpgradesStep(),
        ForgeStep(), RewardsStep(), WatchdogStep(), ConnectionGuardStep(),
        EmulatorClaimsStep(), StatsBookStep(), LicenseIntegrityStep(), WorkersStep()
    )
    val STEP_NAMES: List<String> = REAL_STEPS.map { it.name }
    val SPENDING: Set<String> = setOf("request", "donate", "upgrades", "hero_gear",
        "attacks", "capital", "capital_gold", "forge", "bb_upgrades",
        "helper_hut", "clan_games")

    fun allSteps(): List<FeatureStep> = REAL_STEPS + SUPPORT_STEPS
}
