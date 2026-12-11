package com.sqcocbot.app.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.sqcocbot.app.BotUiState
import com.sqcocbot.app.R
import org.json.JSONObject
import java.io.File

/**
 * Dashboard (nav_dash) — live status, quick actions, today's summary.
 * Read-only page: values come from the loaded village's stats.jsonl
 * and village.json; quick-action buttons jump to the owning page.
 */
class DashboardFragment : BasePageFragment() {

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        root = newRoot()
        val used = mutableSetOf<Int>()

        section(R.string.d_now)
        used += R.string.d_now
        toggle(R.string.q_collect, "bot.collect.on").also { used += R.string.q_collect }
        info(BotUiState.statusText).also { used += R.string.live }
        infoRes(R.string.live).also { used += R.string.live }
        infoRes(R.string.game_ready).also { used += R.string.game_ready }
        val acc = account
        if (acc != null) {
            val v = villages.loadVillage(acc)
            info("${v.optString("name", acc)} · ${getString(R.string.d_home)}")
            used += R.string.d_home
        }

        section(R.string.d_next)
        used += R.string.d_next
        infoRes(R.string.d_task).also { used += R.string.d_task }
        infoRes(R.string.q_collect).also { used += R.string.q_collect }
        infoRes(R.string.q_donate).also { used += R.string.q_donate }
        infoRes(R.string.q_upgrade).also { used += R.string.q_upgrade }
        infoRes(R.string.q_bb).also { used += R.string.q_bb }

        section(R.string.d_today)
        used += R.string.d_today
        // F2: StatTiles (icon + Lilita number + caption) for today.
        statTile(R.drawable.ic_i_sword, "${statsCounts(account)["home_attack"] ?: 0}", R.string.s_attacks)
        statTile(R.drawable.ic_i_star, "${statsCounts(account)["stars"] ?: 0}", R.string.s_stars)
        statTile(R.drawable.ic_i_gem, "${statsCounts(account)["loot_gold"] ?: 0}", R.string.s_loot)
        // F2: progress ring for today's attack target share.
        val ring = ProgressRing(requireContext()).apply {
            layoutParams = android.view.ViewGroup.MarginLayoutParams(dp(72), dp(72)).apply {
                setMargins(dp(8), dp(8), dp(8), dp(8))
            }
            val atk = statsCounts(account)["home_attack"] ?: 0
            progress = if (atk > 0) 100 else 0
        }
        currentParent().addView(ring)
        // Today's counts from stats.jsonl (kind counters).
        val counts = statsCounts(acc)
        info("${getString(R.string.s_attacks)}: ${counts["home_attack"] ?: 0}")
        used += R.string.s_attacks
        info("${getString(R.string.s_stars)}: ${counts["stars"] ?: 0}")
        used += R.string.s_stars
        info("${getString(R.string.s_loot)}: ${counts["loot_gold"] ?: 0}")
        used += R.string.s_loot
        info("${getString(R.string.s_ranked)}: ${counts["ranked"] ?: 0}")
        used += R.string.s_ranked
        info("${getString(R.string.d_played)}: ${villages.listAccounts().size}")
        used += R.string.d_played
        info("${getString(R.string.d_ores)}: ${counts["ores"] ?: 0}")
        used += R.string.d_ores

        section(R.string.d_log)
        used += R.string.d_log
        infoRes(R.string.view_all).also { used += R.string.view_all }
        infoRes(R.string.preview).also { used += R.string.preview }
        infoRes(R.string.ready).also { used += R.string.ready }
        infoRes(R.string.builders).also { used += R.string.builders }
        infoRes(R.string.army).also { used += R.string.army }
        infoRes(R.string.shield).also { used += R.string.shield }
        infoRes(R.string.gold).also { used += R.string.gold }
        infoRes(R.string.elixir).also { used += R.string.elixir }
        infoRes(R.string.dark).also { used += R.string.dark }

        addRemainingInfos(PageTexts.dashboard, used)
        return scrollWrap(root)
    }

    private fun statsCounts(acc: String?): Map<String, Int> {
        if (acc == null) return emptyMap()
        val f = File(villages.dir(acc), "stats.jsonl")
        if (!f.exists()) return emptyMap()
        val counts = mutableMapOf<String, Int>()
        f.readLines().forEach { line ->
            try {
                val ev = JSONObject(line)
                val kind = ev.optString("kind", "?")
                counts[kind] = (counts[kind] ?: 0) + 1
                if (ev.has("gold")) counts["loot_gold"] =
                    (counts["loot_gold"] ?: 0) + ev.optInt("gold")
                if (ev.has("stars")) counts["stars"] =
                    (counts["stars"] ?: 0) + ev.optInt("stars")
                if (ev.has("ores")) counts["ores"] =
                    (counts["ores"] ?: 0) + ev.optInt("ores")
            } catch (_: Exception) { /* skip malformed line */ }
        }
        return counts
    }
}

/**
 * Multi-Village (nav_vill) — account list, rotation rule, per-village
 * load/save/reset. Bound keys: prefs.mvOn, bot.villages.* (on/rule/
 * turns/order), village.json name/row/profile.
 */
class MultiVillageFragment : BasePageFragment() {

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        root = newRoot()
        val used = mutableSetOf<Int>()

        section(R.string.v_multi)
        used += R.string.v_multi
        toggle(R.string.mv_enable, "prefs.mvOn").also { used += R.string.mv_enable }
        toggle(R.string.mv_enable, "bot.villages.on").also { used += R.string.mv_enable }
        textInput(R.string.v_order, "bot.villages.order").also { used += R.string.v_order }
        toggle(R.string.v_claim_first, "prefs.mvOn").also { used += R.string.v_claim_first }

        section(R.string.v_when)
        used += R.string.v_when
        dropdown(
            R.string.v_rotation, "bot.villages.rule",
            listOf("turns", "timer"),
            listOf(R.string.v_timer, R.string.v_full)
        ).also { used += R.string.v_rotation }
        intInput(R.string.v_stay, "bot.villages.turns").also { used += R.string.v_stay }
        infoRes(R.string.v_order).also { used += R.string.v_order }
        infoRes(R.string.v_seq).also { used += R.string.v_seq }
        infoRes(R.string.v_ready).also { used += R.string.v_ready }
        infoRes(R.string.v_safety).also { used += R.string.v_safety }
        infoRes(R.string.v_switch_safe).also { used += R.string.v_switch_safe }
        infoRes(R.string.v_timer).also { used += R.string.v_timer }
        infoRes(R.string.v_full).also { used += R.string.v_full }
        infoRes(R.string.v_full_at).also { used += R.string.v_full_at }

        section(R.string.acc_title)
        used += R.string.acc_title
        infoRes(R.string.acc_all).also { used += R.string.acc_all }
        infoRes(R.string.acc_active).also { used += R.string.acc_active }
        infoRes(R.string.acc_need).also { used += R.string.acc_need }
        infoRes(R.string.acc_manage).also { used += R.string.acc_manage }
        infoRes(R.string.acc_village).also { used += R.string.acc_village }
        infoRes(R.string.acc_status).also { used += R.string.acc_status }
        infoRes(R.string.acc_next).also { used += R.string.acc_next }
        infoRes(R.string.st_play).also { used += R.string.st_play }
        infoRes(R.string.st_next).also { used += R.string.st_next }
        infoRes(R.string.st_wait).also { used += R.string.st_wait }
        infoRes(R.string.st_doneday).also { used += R.string.st_doneday }
        infoRes(R.string.st_need).also { used += R.string.st_need }
        infoRes(R.string.st_offv).also { used += R.string.st_offv }

        // Account rows: tap Load to edit that village's settings here.
        val accounts = villages.listAccounts()
        info("${accounts.size} ${getString(R.string.mv_slots)}")
        used += R.string.mv_slots
        for (acc in accounts) {
            val v = villages.loadVillage(acc)
            val row = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val label = TextView(requireContext()).apply {
                text = "${v.optString("name", acc)} (${getString(R.string.vd_profile)} ${v.optInt("profile", 1)})"
            }
            row.addView(label)
            val loadBtn = android.widget.Button(requireContext(), null, com.sqcocbot.app.R.style.Widget_SQCOCBot_Button_Ghost).apply {
                text = getString(R.string.vd_load)
                setOnClickListener {
                    BotUiState.loadedAccount = acc
                    account = acc
                    android.widget.Toast.makeText(
                        requireContext(),
                        getString(R.string.vd_activated, acc),
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }
            row.addView(loadBtn)
            root.addView(row)
        }
        used += R.string.vd_load
        used += R.string.vd_profile
        used += R.string.vd_activated

        button(R.string.v_add) {
            val name = "village${accounts.size + 1}"
            villages.ensure(name, name)
            android.widget.Toast.makeText(
                requireContext(), getString(R.string.v_add), android.widget.Toast.LENGTH_SHORT
            ).show()
        }.also { used += R.string.v_add }

        button(R.string.mv_delete) {
            accounts.forEach { villages.delete(it) }
            BotUiState.loadedAccount = null
            account = null
        }.also { used += R.string.mv_delete }

        // Loaded-village profile actions.
        val acc = account
        if (acc != null) {
            section(R.string.vd_profile)
            used += R.string.vd_profile
            button(R.string.vd_save) {
                // Settings save automatically on change; this re-writes
                // the current village file to flush pending edits.
                villages.saveSettings(acc, villages.loadSettings(acc))
            }.also { used += R.string.vd_save }
            button(R.string.vd_reset) {
                villages.saveSettings(acc, store.botDefaults())
            }.also { used += R.string.vd_reset }
            button(R.string.vd_play) {
                BotUiState.loadedAccount = acc
            }.also { used += R.string.vd_play }
            button(R.string.vd_turnoff) {
                val v = villages.loadVillage(acc)
                v.put("enabled", false)
                villages.saveVillage(acc, v)
            }.also { used += R.string.vd_turnoff }
            button(R.string.vd_turnon) {
                val v = villages.loadVillage(acc)
                v.put("enabled", true)
                villages.saveVillage(acc, v)
            }.also { used += R.string.vd_turnon }
            button(R.string.vd_activate) {
                BotUiState.loadedAccount = acc
            }.also { used += R.string.vd_activate }
        }

        addRemainingInfos(PageTexts.multivillage, used)
        return scrollWrap(root)
    }
}

/**
 * Home Base Attack (nav_attack) — strategy, loot filter, end rules,
 * castle request, ranked split. Bound keys: bot.attacks.*,
 * prefs.farmOn/ranked/Farming/Ranked/castleReq/removeU,
 * bot.request.settings.* (army composition counts).
 */
class HomeAttackFragment : BasePageFragment() {

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        root = newRoot()
        val used = mutableSetOf<Int>()

        section(R.string.t_attack)
        used += R.string.t_attack
        toggle(R.string.t_attack, "bot.attacks.on").also { used += R.string.t_attack }
        toggle(R.string.m_farm, "prefs.farmOn").also { used += R.string.m_farm }
        toggle(R.string.m_farm, "prefs.Farming").also { used += R.string.m_farm }
        infoRes(R.string.m_farm_d).also { used += R.string.m_farm_d }

        section(R.string.a_strategy)
        used += R.string.a_strategy
        dropdown(
            R.string.a_strategy, "bot.attacks.strategy",
            listOf("drag", "edrag", "recorded"),
            listOf(R.string.drag, R.string.edrag, R.string.recorded)
        ).also { used += R.string.a_strategy }
        infoRes(R.string.drag_d).also { used += R.string.drag_d }
        infoRes(R.string.edrag_d).also { used += R.string.edrag_d }
        infoRes(R.string.rec_d).also { used += R.string.rec_d }
        infoRes(R.string.gen_strat).also { used += R.string.gen_strat }
        infoRes(R.string.gen_strat_d).also { used += R.string.gen_strat_d }
        infoRes(R.string.any_th).also { used += R.string.any_th }
        infoRes(R.string.rec_strat).also { used += R.string.rec_strat }
        infoRes(R.string.rec_strat_d).also { used += R.string.rec_strat_d }

        section(R.string.a_search_battle)
        used += R.string.a_search_battle
        intInput(R.string.a_min_loot, "bot.attacks.min_loot").also { used += R.string.a_min_loot }
        intInput(R.string.a_max_search, "bot.attacks.max_searches").also { used += R.string.a_max_search }
        intInput(R.string.r_per_run, "bot.attacks.per_turn").also { used += R.string.r_per_run }

        section(R.string.a_end)
        used += R.string.a_end
        check(R.string.a_end1, "bot.attacks.end_loot_target_on").also { used += R.string.a_end1 }
        intInput(R.string.r_loottarget, "bot.attacks.end_loot_target").also { used += R.string.r_loottarget }
        check(R.string.a_end2, "bot.attacks.end_when_no_troops").also { used += R.string.a_end2 }
        check(R.string.a_end3, "bot.attacks.end_after_3stars").also { used += R.string.a_end3 }
        check(R.string.r_storfull, "bot.attacks.end_when_storages_full").also { used += R.string.r_storfull }
        check(R.string.r_destr, "bot.attacks.end_destruction_on").also { used += R.string.r_destr }
        intInput(R.string.r_destr, "bot.attacks.end_destruction").also { used += R.string.r_destr }
        intInput(R.string.r_noprog, "bot.attacks.end_no_progress_sec").also { used += R.string.r_noprog }
        intInput(R.string.r_spent, "bot.attacks.end_all_troops_sec").also { used += R.string.r_spent }
        intInput(R.string.r_maxsec, "bot.attacks.end_max_sec").also { used += R.string.r_maxsec }
        check(R.string.r_lootleft, "bot.attacks.end_loot_left_on").also { used += R.string.r_lootleft }
        intInput(R.string.r_lootleft, "bot.attacks.end_loot_left").also { used += R.string.r_lootleft }
        check(R.string.r_lootpct, "bot.attacks.end_loot_pct_on").also { used += R.string.r_lootpct }
        intInput(R.string.r_lootpct, "bot.attacks.end_loot_pct").also { used += R.string.r_lootpct }

        section(R.string.spd_title)
        used += R.string.spd_title
        check(R.string.spd_ff, "bot.attacks.fast_forward").also { used += R.string.spd_ff }
        infoRes(R.string.spd_ff_d).also { used += R.string.spd_ff_d }
        check(R.string.gd_hold, "bot.attacks.end_hold_on").also { used += R.string.gd_hold }
        intInput(R.string.gd_min, "bot.attacks.end_hold_sec").also { used += R.string.gd_min }
        check(R.string.gd_deployed, "bot.attacks.end_require_deployed").also { used += R.string.gd_deployed }
        check(R.string.gd_spells, "bot.attacks.end_require_spells").also { used += R.string.gd_spells }
        check(R.string.gd_abil, "bot.attacks.end_require_abilities").also { used += R.string.gd_abil }

        section(R.string.a_smart)
        used += R.string.a_smart
        infoRes(R.string.a_smart_d).also { used += R.string.a_smart_d }
        infoRes(R.string.always_on).also { used += R.string.always_on }
        infoRes(R.string.tr_title).also { used += R.string.tr_title }
        infoRes(R.string.tr_smart_d).also { used += R.string.tr_smart_d }
        infoRes(R.string.tr_quick).also { used += R.string.tr_quick }
        infoRes(R.string.tr_quick_d).also { used += R.string.tr_quick_d }
        intInput(R.string.tr_slot, "bot.attacks.quick_train_slot").also { used += R.string.tr_slot }
        infoRes(R.string.arm_for).also { used += R.string.arm_for }

        section(R.string.a_castle_req)
        used += R.string.a_castle_req
        toggle(R.string.a_castle_req, "prefs.castleReq").also { used += R.string.a_castle_req }
        infoRes(R.string.a_castle_req_d).also { used += R.string.a_castle_req_d }
        dropdown(
            R.string.a_carrier, "bot.request.settings.carrier",
            listOf("attack", "own", "strongest"),
            listOf(R.string.ch1, R.string.ch2, R.string.ch3)
        ).also { used += R.string.a_carrier }
        check(R.string.a_spells, "bot.request.settings.cast_spells").also { used += R.string.a_spells }
        infoRes(R.string.a_spells_d).also { used += R.string.a_spells_d }
        toggle(R.string.c_remove, "prefs.removeU").also { used += R.string.c_remove }

        // Castle army composition counts (bot.request.settings.army.*).
        section(R.string.pk_title)
        used += R.string.pk_title
        for ((group, units) in listOf(
            "troops" to listOf("Dragon", "Balloon", "Electro Dragon"),
            "spells" to listOf("Freeze", "Haste", "Ice Block", "Poison"),
            "siege" to listOf("Log Launcher", "Flame Flinger", "Troop Launcher")
        )) {
            for (unit in units) {
                intInput(R.string.pk_for, "bot.request.settings.army.$group.$unit")
                    .also { used += R.string.pk_for }
                info(unit)
            }
        }

        section(R.string.a_ranked)
        used += R.string.a_ranked
        toggle(R.string.a_ranked, "prefs.ranked").also { used += R.string.a_ranked }
        toggle(R.string.a_ranked, "prefs.Ranked").also { used += R.string.a_ranked }
        infoRes(R.string.m_rank_d).also { used += R.string.m_rank_d }
        infoRes(R.string.rk_title).also { used += R.string.rk_title }
        infoRes(R.string.rk_full).also { used += R.string.rk_full }
        intInput(R.string.rk_daily, "bot.attacks.ranked_per_day").also { used += R.string.rk_daily }
        intInput(R.string.r_keep, "bot.attacks.ranked_keep").also { used += R.string.r_keep }
        dropdown(
            R.string.r_side, "bot.attacks.side_by",
            listOf("stars", "loot"),
            listOf(R.string.r_stars, R.string.r_loot)
        ).also { used += R.string.r_side }
        dropdown(
            R.string.r_heroes, "bot.attacks.heroes_required",
            listOf("all", "any", "none"),
            listOf(R.string.r_all, R.string.r_stars, R.string.r_loot)
        ).also { used += R.string.r_heroes }

        section(R.string.rec_lib)
        used += R.string.rec_lib
        infoRes(R.string.rec_new).also { used += R.string.rec_new }
        infoRes(R.string.rec_new_d).also { used += R.string.rec_new_d }
        infoRes(R.string.rec_share).also { used += R.string.rec_share }
        infoRes(R.string.rec_health).also { used += R.string.rec_health }
        infoRes(R.string.rec_steps).also { used += R.string.rec_steps }
        infoRes(R.string.rec_actions).also { used += R.string.rec_actions }
        infoRes(R.string.rec_replay).also { used += R.string.rec_replay }
        infoRes(R.string.rec_import).also { used += R.string.rec_import }
        infoRes(R.string.rec_record).also { used += R.string.rec_record }

        addRemainingInfos(PageTexts.homeattack, used)
        return scrollWrap(root)
    }
}

/**
 * Builder Base (nav_bb) — visit mode, clock tower, camps, walls, hero
 * rules. Bound keys: prefs.bbOn/bbWalls/clock/bbGems/bbColl/cart/
 * bbEvery/bbBusy/bbFF/beOn, bot.builder_base.*.
 */
class BuilderBaseFragment : BasePageFragment() {

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        root = newRoot()
        val used = mutableSetOf<Int>()

        section(R.string.bb_use)
        used += R.string.bb_use
        toggle(R.string.bb_use, "prefs.bbOn").also { used += R.string.bb_use }
        toggle(R.string.bb_use, "bot.builder_base.on").also { used += R.string.bb_use }
        textInput(R.string.bb_army, "bot.builder_base.plan").also { used += R.string.bb_army }
        check(R.string.bb_clock, "bot.builder_base.clock").also { used += R.string.bb_clock }
        intInput(R.string.bb_go_every_n, "bot.builder_base.every_minutes").also { used += R.string.bb_go_every_n }
        infoRes(R.string.bb_off_line).also { used += R.string.bb_off_line }
        infoRes(R.string.bb_off_d).also { used += R.string.bb_off_d }

        section(R.string.bb_when)
        used += R.string.bb_when
        dropdown(
            R.string.bb_when, "bot.builder_base.visit",
            listOf("star_bonus", "collect_only", "set_time", "non_stop"),
            listOf(R.string.bbw_bonus, R.string.bbw_collect, R.string.bbw_time, R.string.bbw_nonstop)
        ).also { used += R.string.bb_when }
        infoRes(R.string.bbw_bonus_d).also { used += R.string.bbw_bonus_d }
        infoRes(R.string.bbw_collect_d).also { used += R.string.bbw_collect_d }
        infoRes(R.string.bbw_time_d).also { used += R.string.bbw_time_d }
        infoRes(R.string.bbw_nonstop_d).also { used += R.string.bbw_nonstop_d }
        intInput(R.string.bb_stay, "bot.builder_base.stay_minutes").also { used += R.string.bb_stay }
        intInput(R.string.bb_go_every_n, "prefs.bbEvery").also { used += R.string.bb_go_every_n }
        check(R.string.bb_go_busy, "prefs.bbBusy").also { used += R.string.bb_go_busy }
        infoRes(R.string.bb_go_busy_d).also { used += R.string.bb_go_busy_d }
        infoRes(R.string.bb_go_every_d).also { used += R.string.bb_go_every_d }
        infoRes(R.string.bb_go_also).also { used += R.string.bb_go_also }
        infoRes(R.string.bb_lv_always).also { used += R.string.bb_lv_always }
        infoRes(R.string.bb_lv_problem).also { used += R.string.bb_lv_problem }
        infoRes(R.string.bb_lv_home).also { used += R.string.bb_lv_home }

        section(R.string.bb_collect)
        used += R.string.bb_collect
        check(R.string.bb_gems, "prefs.bbGems").also { used += R.string.bb_gems }
        infoRes(R.string.bb_gems_d).also { used += R.string.bb_gems_d }
        check(R.string.bb_collectors, "prefs.bbColl").also { used += R.string.bb_collectors }
        infoRes(R.string.bb_collectors_d).also { used += R.string.bb_collectors_d }
        check(R.string.bb_cart, "prefs.cart").also { used += R.string.bb_cart }
        infoRes(R.string.bb_cart_d).also { used += R.string.bb_cart_d }
        check(R.string.bb_clock, "prefs.clock").also { used += R.string.bb_clock }
        infoRes(R.string.bb_clock_d).also { used += R.string.bb_clock_d }

        section(R.string.bb_attack)
        used += R.string.bb_attack
        infoRes(R.string.bb_attack_d).also { used += R.string.bb_attack_d }
        infoRes(R.string.bb_attacks).also { used += R.string.bb_attacks }
        infoRes(R.string.bb_army).also { used += R.string.bb_army }
        infoRes(R.string.bb_gen_d).also { used += R.string.bb_gen_d }
        infoRes(R.string.bb_rec_d).also { used += R.string.bb_rec_d }
        intInput(R.string.bb_td_battles, "bot.builder_base.max_battles").also { used += R.string.bb_td_battles }
        dropdown(
            R.string.bb_side, "bot.builder_base.drop_side",
            listOf("recorded", "most", "fewest", "hall"),
            listOf(R.string.bb_side_rec, R.string.bb_side_most, R.string.bb_side_fewest, R.string.bb_side_bh)
        ).also { used += R.string.bb_side }
        dropdown(
            R.string.bb_hab, "bot.builder_base.hero_ability",
            listOf("ready", "defenses"),
            listOf(R.string.bb_hab_ready, R.string.bb_tab_def)
        ).also { used += R.string.bb_hab }
        dropdown(
            R.string.bb_tab, "bot.builder_base.troop_abilities",
            listOf("ready", "defenses"),
            listOf(R.string.bb_tab_ready_d, R.string.bb_tab_def_d)
        ).also { used += R.string.bb_tab }
        check(R.string.spd_ff, "prefs.bbFF").also { used += R.string.spd_ff }
        infoRes(R.string.bb_ff_d).also { used += R.string.bb_ff_d }
        check(R.string.be_title, "prefs.beOn").also { used += R.string.be_title }
        infoRes(R.string.be_off_d).also { used += R.string.be_off_d }
        dropdown(
            R.string.bb_locked, "bot.builder_base.locked_troop",
            listOf("substitute", "skip"),
            listOf(R.string.bb_lock_sub, R.string.bb_lock_skip)
        ).also { used += R.string.bb_locked }
        dropdown(
            R.string.bb_hup, "bot.builder_base.hero_upgrading",
            listOf("other", "skip"),
            listOf(R.string.bb_hup_other, R.string.bb_hup_skip)
        ).also { used += R.string.bb_hup }
        check(R.string.bb_nohero_attack, "bot.builder_base.attack_without_hero").also { used += R.string.bb_nohero_attack }

        section(R.string.bb_camps_t)
        used += R.string.bb_camps_t
        infoRes(R.string.bb_camps_d).also { used += R.string.bb_camps_d }
        for (i in 0..3) {
            textInput(R.string.bb_camp, "bot.builder_base.camps.$i").also { used += R.string.bb_camp }
        }
        infoRes(R.string.bb_reinf).also { used += R.string.bb_reinf }
        infoRes(R.string.bb_reinf_one).also { used += R.string.bb_reinf_one }

        section(R.string.bb_walls)
        used += R.string.bb_walls
        toggle(R.string.bb_walls, "prefs.bbWalls").also { used += R.string.bb_walls }
        toggle(R.string.bb_walls, "bot.builder_base.walls.on").also { used += R.string.bb_walls }
        infoRes(R.string.bb_walls_d).also { used += R.string.bb_walls_d }
        intInput(R.string.bbw_upto, "bot.builder_base.walls.to_level").also { used += R.string.bbw_upto }
        dropdown(
            R.string.bbw_pay, "bot.builder_base.walls.pay",
            listOf("gold", "elixir", "both"),
            listOf(R.string.gold, R.string.elixir, R.string.bbw_both)
        ).also { used += R.string.bbw_pay }
        infoRes(R.string.bbw_pay_d).also { used += R.string.bbw_pay_d }
        infoRes(R.string.bbw_off_d).also { used += R.string.bbw_off_d }
        infoRes(R.string.bb_upg_link).also { used += R.string.bb_upg_link }
        infoRes(R.string.bb_upg_where).also { used += R.string.bb_upg_where }
        toggle(R.string.bb_upg, "bot.builder_base.upgrades").also { used += R.string.bb_upg }

        section(R.string.bb_check)
        used += R.string.bb_check
        infoRes(R.string.bb_check_d).also { used += R.string.bb_check_d }
        infoRes(R.string.bb_ready).also { used += R.string.bb_ready }
        infoRes(R.string.bb_not_ready).also { used += R.string.bb_not_ready }
        infoRes(R.string.bb_ck_troops).also { used += R.string.bb_ck_troops }
        infoRes(R.string.bb_ck_camps).also { used += R.string.bb_ck_camps }
        infoRes(R.string.bb_ck_hero).also { used += R.string.bb_ck_hero }
        infoRes(R.string.bb_ck_store).also { used += R.string.bb_ck_store }
        infoRes(R.string.bb_ck_builders).also { used += R.string.bb_ck_builders }

        addRemainingInfos(PageTexts.builderbase, used)
        return scrollWrap(root)
    }
}
