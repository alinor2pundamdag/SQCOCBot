package com.sqcocbot.app.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.sqcocbot.app.R

/**
 * Clan — Donations & Clan Games (nav_clan / nav_clan2).
 * Bound keys: prefs.donate/gemDon/donTroops/donSpells/donSiege/donSuper/
 * maxLvl/removeU/gamesAuto, bot.donate.* (on/order/reserve/max_taps/
 * gem_donations), bot.request.settings.*.
 */
class ClanFragment : BasePageFragment() {

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        root = newRoot()
        val used = mutableSetOf<Int>()

        section(R.string.c_donate)
        used += R.string.c_donate
        toggle(R.string.c_donate, "prefs.donate").also { used += R.string.c_donate }
        toggle(R.string.c_donate, "bot.donate.on").also { used += R.string.c_donate }
        infoRes(R.string.don_off_d).also { used += R.string.don_off_d }
        infoRes(R.string.cl_auto_don).also { used += R.string.cl_auto_don }

        section(R.string.don_what)
        used += R.string.don_what
        check(R.string.cl_troops_d, "prefs.donTroops").also { used += R.string.cl_troops_d }
        check(R.string.cl_spells_d, "prefs.donSpells").also { used += R.string.cl_spells_d }
        check(R.string.cl_siege_d, "prefs.donSiege").also { used += R.string.cl_siege_d }
        check(R.string.don_super, "prefs.donSuper").also { used += R.string.don_super }
        infoRes(R.string.don_super_d).also { used += R.string.don_super_d }
        infoRes(R.string.don_super2).also { used += R.string.don_super2 }

        section(R.string.c_order)
        used += R.string.c_order
        dropdown(
            R.string.c_order, "bot.donate.order",
            listOf("bottom_first", "top_first"),
            listOf(R.string.c_bottom, R.string.c_top)
        ).also { used += R.string.c_order }
        infoRes(R.string.cl_order).also { used += R.string.cl_order }
        infoRes(R.string.cl_bottom).also { used += R.string.cl_bottom }
        infoRes(R.string.cl_top).also { used += R.string.cl_top }
        infoRes(R.string.cl_bottom_d).also { used += R.string.cl_bottom_d }
        infoRes(R.string.cl_top_d).also { used += R.string.cl_top_d }
        infoRes(R.string.don_order_note).also { used += R.string.don_order_note }
        intInput(R.string.c_donate, "bot.donate.reserve").also { used += R.string.c_donate }
        intInput(R.string.c_donate, "bot.donate.max_taps").also { used += R.string.c_donate }

        section(R.string.c_gems)
        used += R.string.c_gems
        toggle(R.string.c_gems, "prefs.gemDon").also { used += R.string.c_gems }
        toggle(R.string.c_gems, "bot.donate.gem_donations").also { used += R.string.c_gems }
        infoRes(R.string.c_gems_d).also { used += R.string.c_gems_d }
        infoRes(R.string.don_gem).also { used += R.string.don_gem }
        infoRes(R.string.don_gem_d).also { used += R.string.don_gem_d }

        section(R.string.c_request)
        used += R.string.c_request
        toggle(R.string.c_request, "prefs.request").also { used += R.string.c_request }
        toggle(R.string.c_request, "bot.request.on").also { used += R.string.c_request }
        check(R.string.c_request, "bot.request.settings.enabled").also { used += R.string.c_request }
        dropdown(
            R.string.c_remove, "bot.request.settings.remove",
            listOf("unneeded", "keep"),
            listOf(R.string.c_remove, R.string.c_remove)
        ).also { used += R.string.c_remove }
        check(R.string.c_maxlvl, "prefs.maxLvl").also { used += R.string.c_maxlvl }
        toggle(R.string.c_remove, "prefs.removeU").also { used += R.string.c_remove }
        dropdown(
            R.string.rq_attack, "bot.request.settings.mode",
            listOf("attack", "any", "mine"),
            listOf(R.string.rq_attack, R.string.rq_any, R.string.rq_mine)
        ).also { used += R.string.rq_attack }
        infoRes(R.string.rq_attack_d).also { used += R.string.rq_attack_d }
        infoRes(R.string.rq_any_d).also { used += R.string.rq_any_d }
        infoRes(R.string.rq_mine_d).also { used += R.string.rq_mine_d }
        infoRes(R.string.rq_choose).also { used += R.string.rq_choose }
        textInput(R.string.rq_msg, "bot.request.settings.message", R.string.rq_msg_def)
            .also { used += R.string.rq_msg }
        infoRes(R.string.rq_msg_def).also { used += R.string.rq_msg_def }
        infoRes(R.string.rq_opts).also { used += R.string.rq_opts }
        infoRes(R.string.rq_attack_s).also { used += R.string.rq_attack_s }
        check(R.string.rq_cake, "bot.request.settings.use_cake").also { used += R.string.rq_cake }
        infoRes(R.string.rq_cake_d).also { used += R.string.rq_cake_d }
        infoRes(R.string.no_clan).also { used += R.string.no_clan }
        infoRes(R.string.no_clan_rq).also { used += R.string.no_clan_rq }

        section(R.string.c_games)
        used += R.string.c_games
        toggle(R.string.g_auto, "prefs.gamesAuto").also { used += R.string.g_auto }
        infoRes(R.string.cl_auto_games).also { used += R.string.cl_auto_games }
        infoRes(R.string.c_games_d).also { used += R.string.c_games_d }
        infoRes(R.string.g_pick).also { used += R.string.g_pick }
        check(R.string.g_c_home, "bot.clan_games.home_attacks").also { used += R.string.g_c_home }
        check(R.string.g_c_destroy, "bot.clan_games.destroy").also { used += R.string.g_c_destroy }
        check(R.string.g_c_spell, "bot.clan_games.spells_sieges").also { used += R.string.g_c_spell }
        check(R.string.g_c_loot, "bot.clan_games.loot").also { used += R.string.g_c_loot }
        check(R.string.g_super, "bot.clan_games.super_squads").also { used += R.string.g_super }
        infoRes(R.string.g_super_d).also { used += R.string.g_super_d }
        dropdown(
            R.string.g_prefer, "bot.clan_games.prefer",
            listOf("points", "quickest"),
            listOf(R.string.g_most, R.string.g_quick)
        ).also { used += R.string.g_prefer }
        intInput(R.string.g_goal, "bot.clan_games.stop_at").also { used += R.string.g_goal }
        check(R.string.g_trash, "bot.clan_games.skip_unplayable").also { used += R.string.g_trash }
        check(R.string.g_claim, "bot.clan_games.claim_rewards").also { used += R.string.g_claim }
        infoRes(R.string.g_current).also { used += R.string.g_current }
        infoRes(R.string.g_mine).also { used += R.string.g_mine }
        infoRes(R.string.g_build).also { used += R.string.g_build }
        infoRes(R.string.g_traps).also { used += R.string.g_traps }
        infoRes(R.string.g_walls).also { used += R.string.g_walls }
        infoRes(R.string.g_heroes).also { used += R.string.g_heroes }
        infoRes(R.string.g_lab).also { used += R.string.g_lab }
        infoRes(R.string.g_pets).also { used += R.string.g_pets }
        infoRes(R.string.g_equip).also { used += R.string.g_equip }
        infoRes(R.string.c_capital).also { used += R.string.c_capital }
        infoRes(R.string.c_capital_d).also { used += R.string.c_capital_d }

        section(R.string.ds_title)
        used += R.string.ds_title
        infoRes(R.string.ds_season).also { used += R.string.ds_season }
        infoRes(R.string.ds_donated).also { used += R.string.ds_donated }
        infoRes(R.string.ds_received).also { used += R.string.ds_received }
        infoRes(R.string.ds_ratio).also { used += R.string.ds_ratio }
        infoRes(R.string.ds_week).also { used += R.string.ds_week }
        infoRes(R.string.ds_top).also { used += R.string.ds_top }
        infoRes(R.string.ds_units).also { used += R.string.ds_units }
        infoRes(R.string.cl_donated).also { used += R.string.cl_donated }
        infoRes(R.string.cl_received).also { used += R.string.cl_received }
        infoRes(R.string.cl_games_pts).also { used += R.string.cl_games_pts }
        infoRes(R.string.cl_sub).also { used += R.string.cl_sub }

        addRemainingInfos(PageTexts.clan, used)
        return scrollWrap(root)
    }
}

/**
 * Clan Capital (nav_cap) — raid weekend, army, deploy order, forge.
 * Bound keys: prefs.capAuto/cpForgeClaim/cpForgeCraft/cpContrib,
 * bot.capital keys (on/auto/end_mode/limit/peak_last/district_order/
 * drop_point/when/wait_mode/forge/give).
 */
class CapitalFragment : BasePageFragment() {

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        root = newRoot()
        val used = mutableSetOf<Int>()

        section(R.string.cap_raid)
        used += R.string.cap_raid
        toggle(R.string.cap_auto, "prefs.capAuto").also { used += R.string.cap_auto }
        toggle(R.string.cap_auto, "bot.capital.auto").also { used += R.string.cap_auto }
        infoRes(R.string.cap_off_d).also { used += R.string.cap_off_d }
        infoRes(R.string.cap_ends).also { used += R.string.cap_ends }
        infoRes(R.string.cap_left).also { used += R.string.cap_left }
        infoRes(R.string.cap_bonus).also { used += R.string.cap_bonus }
        infoRes(R.string.cap_safe).also { used += R.string.cap_safe }
        infoRes(R.string.cap_recover).also { used += R.string.cap_recover }

        section(R.string.cap_set)
        used += R.string.cap_set
        intInput(R.string.cap_limit, "bot.capital.limit").also { used += R.string.cap_limit }
        dropdown(
            R.string.cap_end, "bot.capital.end_mode",
            listOf("wait", "fast"),
            listOf(R.string.cap_wait, R.string.cap_fast)
        ).also { used += R.string.cap_end }
        check(R.string.cap_peak, "bot.capital.peak_last").also { used += R.string.cap_peak }
        infoRes(R.string.cp_peak).also { used += R.string.cp_peak }
        dropdown(
            R.string.cp_when, "bot.capital.when",
            listOf("start", "last"),
            listOf(R.string.cp_w_start, R.string.cp_w_last)
        ).also { used += R.string.cp_when }
        infoRes(R.string.cp_w_start_d).also { used += R.string.cp_w_start_d }
        infoRes(R.string.cp_w_last_d).also { used += R.string.cp_w_last_d }
        intInput(R.string.cp_last_n, "bot.capital.last_hours").also { used += R.string.cp_last_n }
        infoRes(R.string.cp_al_week).also { used += R.string.cp_al_week }
        infoRes(R.string.cp_al_left).also { used += R.string.cp_al_left }
        infoRes(R.string.cp_al_home).also { used += R.string.cp_al_home }
        dropdown(
            R.string.capb_wait, "bot.capital.between_mode",
            listOf("wait", "restart"),
            listOf(R.string.capb_wait, R.string.capb_restart)
        ).also { used += R.string.capb_wait }
        infoRes(R.string.capb_wait_d).also { used += R.string.capb_wait_d }
        infoRes(R.string.capb_restart_d).also { used += R.string.capb_restart_d }

        section(R.string.cap_districts)
        used += R.string.cap_districts
        dropdown(
            R.string.cap_order, "bot.capital.district_order",
            listOf("order", "smart"),
            listOf(R.string.cp_tg_order, R.string.cp_tg_smart)
        ).also { used += R.string.cap_order }
        infoRes(R.string.cap_order_d).also { used += R.string.cap_order_d }
        infoRes(R.string.cp_tg_smart_d).also { used += R.string.cp_tg_smart_d }
        infoRes(R.string.cp_tg_order_d).also { used += R.string.cp_tg_order_d }
        infoRes(R.string.cp_targets).also { used += R.string.cp_targets }
        infoRes(R.string.cp_next).also { used += R.string.cp_next }
        infoRes(R.string.cp_up).also { used += R.string.cp_up }
        infoRes(R.string.cp_down).also { used += R.string.cp_down }
        infoRes(R.string.cap_done).also { used += R.string.cap_done }
        infoRes(R.string.cap_last).also { used += R.string.cap_last }

        section(R.string.cap_army)
        used += R.string.cap_army
        infoRes(R.string.cap_choose).also { used += R.string.cap_choose }
        infoRes(R.string.cap_pick_title).also { used += R.string.cap_pick_title }
        infoRes(R.string.cap_auto_note).also { used += R.string.cap_auto_note }
        infoRes(R.string.cap_troops).also { used += R.string.cap_troops }
        infoRes(R.string.cap_spells).also { used += R.string.cap_spells }
        infoRes(R.string.cp_army2).also { used += R.string.cp_army2 }
        infoRes(R.string.cp_from_game).also { used += R.string.cp_from_game }
        infoRes(R.string.cp_from_game2).also { used += R.string.cp_from_game2 }
        infoRes(R.string.cp_read).also { used += R.string.cp_read }
        infoRes(R.string.cp_reset).also { used += R.string.cp_reset }
        infoRes(R.string.cp_reset2).also { used += R.string.cp_reset2 }
        infoRes(R.string.cp_edited).also { used += R.string.cp_edited }
        dropdown(
            R.string.cp_follow, "bot.capital.follow_game",
            listOf("keep", "game"),
            listOf(R.string.cp_f_keep, R.string.cp_f_game)
        ).also { used += R.string.cp_follow }
        infoRes(R.string.cp_f_keep_d).also { used += R.string.cp_f_keep_d }
        infoRes(R.string.cp_f_game_d).also { used += R.string.cp_f_game_d }
        infoRes(R.string.cp_follow2).also { used += R.string.cp_follow2 }
        infoRes(R.string.cp_f_game2).also { used += R.string.cp_f_game2 }
        infoRes(R.string.cp_f_keep_d2).also { used += R.string.cp_f_keep_d2 }
        infoRes(R.string.cp_f_game_d2).also { used += R.string.cp_f_game_d2 }
        infoRes(R.string.cp_note_read).also { used += R.string.cp_note_read }
        infoRes(R.string.cp_note_edit).also { used += R.string.cp_note_edit }
        infoRes(R.string.cp_note_edit2).also { used += R.string.cp_note_edit2 }
        infoRes(R.string.cp_f_edit).also { used += R.string.cp_f_edit }
        infoRes(R.string.cp_ck_match2).also { used += R.string.cp_ck_match2 }
        infoRes(R.string.cp_ck_fix2).also { used += R.string.cp_ck_fix2 }

        section(R.string.cap_drop)
        used += R.string.cap_drop
        dropdown(
            R.string.cap_drop, "bot.capital.drop_point",
            listOf("one", "nearest", "spread"),
            listOf(R.string.capd_one, R.string.capd_near, R.string.capd_spread)
        ).also { used += R.string.cap_drop }
        infoRes(R.string.capd_one_d).also { used += R.string.capd_one_d }
        infoRes(R.string.capd_near_d).also { used += R.string.capd_near_d }
        infoRes(R.string.capd_spread_d).also { used += R.string.capd_spread_d }
        infoRes(R.string.cp_deploy).also { used += R.string.cp_deploy }
        infoRes(R.string.cp_drop_near).also { used += R.string.cp_drop_near }

        section(R.string.cp_order_t)
        used += R.string.cp_order_t
        infoRes(R.string.cp_order_d).also { used += R.string.cp_order_d }
        infoRes(R.string.cp_r_tank).also { used += R.string.cp_r_tank }
        infoRes(R.string.cp_r_wall).also { used += R.string.cp_r_wall }
        infoRes(R.string.cp_r_hunter).also { used += R.string.cp_r_hunter }
        infoRes(R.string.cp_r_heavy).also { used += R.string.cp_r_heavy }
        infoRes(R.string.cp_r_ranged).also { used += R.string.cp_r_ranged }
        infoRes(R.string.cp_r_cleanup).also { used += R.string.cp_r_cleanup }
        dropdown(
            R.string.cp_end, "bot.capital.after_deploy",
            listOf("wait", "fast"),
            listOf(R.string.cp_end_wait, R.string.cp_end_fast)
        ).also { used += R.string.cp_end }
        infoRes(R.string.cp_end_wait_d).also { used += R.string.cp_end_wait_d }
        infoRes(R.string.cp_end_fast_d).also { used += R.string.cp_end_fast_d }
        infoRes(R.string.cp_spells).also { used += R.string.cp_spells }
        infoRes(R.string.cp_spells_d).also { used += R.string.cp_spells_d }
        infoRes(R.string.cp_not_in).also { used += R.string.cp_not_in }
        infoRes(R.string.cps_lightning).also { used += R.string.cps_lightning }
        infoRes(R.string.cps_heal).also { used += R.string.cps_heal }
        infoRes(R.string.cps_rage).also { used += R.string.cps_rage }
        infoRes(R.string.cps_jump).also { used += R.string.cps_jump }
        infoRes(R.string.cps_frost).also { used += R.string.cps_frost }
        infoRes(R.string.cps_graveyard).also { used += R.string.cps_graveyard }
        infoRes(R.string.cps_haste).also { used += R.string.cps_haste }

        section(R.string.cp_forge_claim)
        used += R.string.cp_forge_claim
        check(R.string.cp_forge_claim, "prefs.cpForgeClaim").also { used += R.string.cp_forge_claim }
        infoRes(R.string.cp_forge_claim_d).also { used += R.string.cp_forge_claim_d }
        check(R.string.cp_forge_craft, "prefs.cpForgeCraft").also { used += R.string.cp_forge_craft }
        infoRes(R.string.cp_forge_craft_d).also { used += R.string.cp_forge_craft_d }
        check(R.string.cp_give, "prefs.cpContrib").also { used += R.string.cp_give }
        infoRes(R.string.cp_give_d).also { used += R.string.cp_give_d }
        dropdown(
            R.string.cp_give_to, "bot.capital.give_to",
            listOf("clan", "hall"),
            listOf(R.string.cp_give_clan, R.string.cp_give_hall)
        ).also { used += R.string.cp_give_to }

        section(R.string.cp_check)
        used += R.string.cp_check
        infoRes(R.string.cp_check_d).also { used += R.string.cp_check_d }
        infoRes(R.string.cp_ck_clan).also { used += R.string.cp_ck_clan }
        infoRes(R.string.cp_ck_week).also { used += R.string.cp_ck_week }
        infoRes(R.string.cp_ck_week_d).also { used += R.string.cp_ck_week_d }
        infoRes(R.string.cp_ck_left).also { used += R.string.cp_ck_left }
        infoRes(R.string.cp_ck_left_d).also { used += R.string.cp_ck_left_d }
        infoRes(R.string.cp_ck_full).also { used += R.string.cp_ck_full }
        infoRes(R.string.cp_ck_free).also { used += R.string.cp_ck_free }
        infoRes(R.string.cp_ck_match).also { used += R.string.cp_ck_match }
        infoRes(R.string.cp_ck_fix).also { used += R.string.cp_ck_fix }
        infoRes(R.string.cp_this_raid).also { used += R.string.cp_this_raid }
        infoRes(R.string.cp_looted).also { used += R.string.cp_looted }
        infoRes(R.string.cp_medals).also { used += R.string.cp_medals }
        infoRes(R.string.cp_destroyed).also { used += R.string.cp_destroyed }
        infoRes(R.string.cp_bonus_got).also { used += R.string.cp_bonus_got }
        infoRes(R.string.cp_bonus_none).also { used += R.string.cp_bonus_none }
        infoRes(R.string.cp_bonus_badge).also { used += R.string.cp_bonus_badge }
        infoRes(R.string.cp_line).also { used += R.string.cp_line }
        infoRes(R.string.cp_line_noclan).also { used += R.string.cp_line_noclan }
        infoRes(R.string.cp_line_th).also { used += R.string.cp_line_th }
        infoRes(R.string.cp_th_d).also { used += R.string.cp_th_d }
        infoRes(R.string.cp_tab_raid).also { used += R.string.cp_tab_raid }
        infoRes(R.string.cp_tab_army).also { used += R.string.cp_tab_army }
        infoRes(R.string.cp_tab_battle).also { used += R.string.cp_tab_battle }
        infoRes(R.string.cp_tg_d).also { used += R.string.cp_tg_d }
        infoRes(R.string.cp_tg_d2).also { used += R.string.cp_tg_d2 }
        infoRes(R.string.cp_needs_ch).also { used += R.string.cp_needs_ch }
        infoRes(R.string.cp_locked_t).also { used += R.string.cp_locked_t }
        infoRes(R.string.cp_log).also { used += R.string.cp_log }
        infoRes(R.string.cp_log_none).also { used += R.string.cp_log_none }
        infoRes(R.string.cp_log_sum).also { used += R.string.cp_log_sum }

        addRemainingInfos(PageTexts.capital, used)
        return scrollWrap(root)
    }
}

/**
 * Upgrades (nav_upg) — groups, order rules, walls, heroes/gear/pets.
 * Bound keys: bot.upgrades.* (on/helper_hut/settings.max_per_run/
 * order/reserve/wall_pay/wall_max/keep_builder/th_last/bh_last/
 * equip_stop/ore_keep), prefs.apprentice/labAsst/upKeep.
 */
class UpgradesFragment : BasePageFragment() {

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        root = newRoot()
        val used = mutableSetOf<Int>()

        section(R.string.u_groups)
        used += R.string.u_groups
        toggle(R.string.u_groups, "bot.upgrades.on").also { used += R.string.u_groups }
        check(R.string.bm_build, "bot.upgrades.buildings").also { used += R.string.bm_build }
        check(R.string.bm_lab, "bot.upgrades.lab").also { used += R.string.bm_lab }
        check(R.string.bm_equip, "bot.upgrades.equipment").also { used += R.string.bm_equip }
        check(R.string.bm_pets, "bot.upgrades.pets").also { used += R.string.bm_pets }
        check(R.string.u_heroes, "bot.upgrades.heroes").also { used += R.string.u_heroes }
        check(R.string.u_troops, "bot.upgrades.troops").also { used += R.string.u_troops }
        check(R.string.u_spells, "bot.upgrades.spells").also { used += R.string.u_spells }
        check(R.string.u_siege, "bot.upgrades.siege").also { used += R.string.u_siege }
        check(R.string.u_squads, "bot.upgrades.squads").also { used += R.string.u_squads }
        intInput(R.string.u_groups, "bot.upgrades.settings.max_per_run")
            .also { used += R.string.u_groups }

        section(R.string.u_order)
        used += R.string.u_order
        dropdown(
            R.string.u_order, "bot.upgrades.order",
            listOf("suggested", "cheapest", "fastest", "fullest"),
            listOf(R.string.o_sugg, R.string.o_cheap, R.string.o_fast, R.string.uqs_by_full)
        ).also { used += R.string.u_order }
        check(R.string.uqo_sugg, "bot.upgrades.order_suggested").also { used += R.string.uqo_sugg }
        check(R.string.uqo_cheap, "bot.upgrades.order_cheapest").also { used += R.string.uqo_cheap }
        check(R.string.uqo_fast, "bot.upgrades.order_fastest").also { used += R.string.uqo_fast }
        check(R.string.uqo_full, "bot.upgrades.order_fullest").also { used += R.string.uqo_full }
        check(R.string.uqo_nohero, "bot.upgrades.avoid_heroes").also { used += R.string.uqo_nohero }
        check(R.string.uqo_th, "bot.upgrades.th_last_on").also { used += R.string.uqo_th }
        check(R.string.uqo_bh, "bot.upgrades.bh_last_on").also { used += R.string.uqo_bh }
        check(R.string.uqo_mine, "bot.upgrades.mine_first").also { used += R.string.uqo_mine }
        check(R.string.uqo_pmine, "bot.upgrades.pets_first").also { used += R.string.uqo_pmine }
        check(R.string.uqo_equipped, "bot.upgrades.equipped_first").also { used += R.string.uqo_equipped }
        check(R.string.uqo_epic, "bot.upgrades.epic_first").also { used += R.string.uqo_epic }
        check(R.string.uqo_walls1, "bot.upgrades.keep_builder_walls").also { used += R.string.uqo_walls1 }
        infoRes(R.string.uqo_walls1_d).also { used += R.string.uqo_walls1_d }
        infoRes(R.string.uqo_walls1_d2).also { used += R.string.uqo_walls1_d2 }
        infoRes(R.string.uqo_walls1_d3).also { used += R.string.uqo_walls1_d3 }

        section(R.string.u_reserve)
        used += R.string.u_reserve
        intInput(R.string.u_reserve, "prefs.upKeep").also { used += R.string.u_reserve }
        intInput(R.string.uq_ore_keep, "bot.upgrades.ore_keep").also { used += R.string.uq_ore_keep }
        infoRes(R.string.uq_keep_d).also { used += R.string.uq_keep_d }
        infoRes(R.string.uq_keep_ore_d).also { used += R.string.uq_keep_ore_d }
        infoRes(R.string.uq_keep_none).also { used += R.string.uq_keep_none }

        section(R.string.helper)
        used += R.string.helper
        toggle(R.string.helper, "bot.upgrades.helper_hut").also { used += R.string.helper }
        check(R.string.apprentice, "prefs.apprentice").also { used += R.string.apprentice }
        check(R.string.lab_asst, "prefs.labAsst").also { used += R.string.lab_asst }
        infoRes(R.string.closest).also { used += R.string.closest }
        infoRes(R.string.no_helper).also { used += R.string.no_helper }

        section(R.string.w_upto)
        used += R.string.w_upto
        dropdown(
            R.string.u_wall_pay, "bot.upgrades.wall_pay",
            listOf("gold", "elixir", "both"),
            listOf(R.string.gold, R.string.elixir, R.string.u_both)
        ).also { used += R.string.u_wall_pay }
        intInput(R.string.u_wall_max, "bot.upgrades.wall_max").also { used += R.string.u_wall_max }
        intInput(R.string.w_tgt, "bot.upgrades.wall_target").also { used += R.string.w_tgt }
        intInput(R.string.w_thr_l, "bot.upgrades.wall_threshold").also { used += R.string.w_thr_l }
        infoRes(R.string.w_thr_q).also { used += R.string.w_thr_q }
        infoRes(R.string.w_thr_d).also { used += R.string.w_thr_d }
        infoRes(R.string.w_stats).also { used += R.string.w_stats }
        infoRes(R.string.w_today).also { used += R.string.w_today }
        infoRes(R.string.w_week).also { used += R.string.w_week }
        infoRes(R.string.w_season).also { used += R.string.w_season }
        infoRes(R.string.w_gold_spent).also { used += R.string.w_gold_spent }
        infoRes(R.string.w_elixir_spent).also { used += R.string.w_elixir_spent }
        infoRes(R.string.w_left).also { used += R.string.w_left }
        infoRes(R.string.w_pace).also { used += R.string.w_pace }
        infoRes(R.string.w_pace_done).also { used += R.string.w_pace_done }
        infoRes(R.string.w_levels).also { used += R.string.w_levels }
        infoRes(R.string.w_total).also { used += R.string.w_total }
        infoRes(R.string.w_next).also { used += R.string.w_next }
        infoRes(R.string.w_done).also { used += R.string.w_done }
        infoRes(R.string.w_done_raise).also { used += R.string.w_done_raise }
        infoRes(R.string.w_done_max).also { used += R.string.w_done_max }
        infoRes(R.string.w_each).also { used += R.string.w_each }
        infoRes(R.string.w_goal).also { used += R.string.w_goal }
        infoRes(R.string.w_max).also { used += R.string.w_max }
        infoRes(R.string.w_lv).also { used += R.string.w_lv }
        infoRes(R.string.w_card).also { used += R.string.w_card }
        infoRes(R.string.w_card2).also { used += R.string.w_card2 }
        infoRes(R.string.w_next_d).also { used += R.string.w_next_d }
        infoRes(R.string.w_next_d2).also { used += R.string.w_next_d2 }
        infoRes(R.string.w_st_ready).also { used += R.string.w_st_ready }
        infoRes(R.string.w_st_ready1).also { used += R.string.w_st_ready1 }
        infoRes(R.string.w_st_loot).also { used += R.string.w_st_loot }
        infoRes(R.string.w_st_loot2).also { used += R.string.w_st_loot2 }
        infoRes(R.string.w_st_builder).also { used += R.string.w_st_builder }
        infoRes(R.string.w_st_done).also { used += R.string.w_st_done }
        infoRes(R.string.w_st_max).also { used += R.string.w_st_max }
        infoRes(R.string.w_st_allmax).also { used += R.string.w_st_allmax }
        infoRes(R.string.w_left_now).also { used += R.string.w_left_now }
        infoRes(R.string.w_left2).also { used += R.string.w_left2 }
        infoRes(R.string.w_left_max).also { used += R.string.w_left_max }
        infoRes(R.string.w_pace2).also { used += R.string.w_pace2 }
        infoRes(R.string.w_pace_done2).also { used += R.string.w_pace_done2 }
        infoRes(R.string.w_pace_max).also { used += R.string.w_pace_max }
        infoRes(R.string.w_pace_lim).also { used += R.string.w_pace_lim }
        infoRes(R.string.w_lim_info).also { used += R.string.w_lim_info }
        infoRes(R.string.w_lim_info2).also { used += R.string.w_lim_info2 }
        infoRes(R.string.w_lim_split).also { used += R.string.w_lim_split }
        infoRes(R.string.w_lim_card).also { used += R.string.w_lim_card }
        infoRes(R.string.w_lim_tag).also { used += R.string.w_lim_tag }
        infoRes(R.string.w_lim_wait).also { used += R.string.w_lim_wait }
        infoRes(R.string.w_auto_lim).also { used += R.string.w_auto_lim }
        infoRes(R.string.w_auto_info).also { used += R.string.w_auto_info }
        infoRes(R.string.w_auto_info2).also { used += R.string.w_auto_info2 }
        infoRes(R.string.w_auto_bb).also { used += R.string.w_auto_bb }
        infoRes(R.string.w_auto_bb2).also { used += R.string.w_auto_bb2 }
        infoRes(R.string.w_auto_d).also { used += R.string.w_auto_d }
        infoRes(R.string.w_manual_d).also { used += R.string.w_manual_d }
        infoRes(R.string.w_tgt_max).also { used += R.string.w_tgt_max }
        infoRes(R.string.w_tgt_max2).also { used += R.string.w_tgt_max2 }
        infoRes(R.string.w_tgt_tag).also { used += R.string.w_tgt_tag }
        infoRes(R.string.w_both).also { used += R.string.w_both }
        infoRes(R.string.w_both_r).also { used += R.string.w_both_r }
        infoRes(R.string.w_e_from).also { used += R.string.w_e_from }
        infoRes(R.string.w_or).also { used += R.string.w_or }
        infoRes(R.string.w_r_met).also { used += R.string.w_r_met }
        infoRes(R.string.w_r_short).also { used += R.string.w_r_short }
        infoRes(R.string.w_reach).also { used += R.string.w_reach }
        infoRes(R.string.w_st_lim).also { used += R.string.w_st_lim }
        infoRes(R.string.w_next_lim).also { used += R.string.w_next_lim }

        section(R.string.uq_auto)
        used += R.string.uq_auto
        dropdown(
            R.string.uq_auto, "bot.upgrades.mode",
            listOf("auto", "manual", "off"),
            listOf(R.string.uq_auto, R.string.uq_manual, R.string.uq_off_d)
        ).also { used += R.string.uq_auto }
        infoRes(R.string.uq_auto_d).also { used += R.string.uq_auto_d }
        infoRes(R.string.uq_manual_d).also { used += R.string.uq_manual_d }
        infoRes(R.string.uq_auto_eq_d).also { used += R.string.uq_auto_eq_d }
        infoRes(R.string.uq_manual_eq_d).also { used += R.string.uq_manual_eq_d }
        infoRes(R.string.uq_off_d).also { used += R.string.uq_off_d }
        infoRes(R.string.uq_off_d2).also { used += R.string.uq_off_d2 }
        infoRes(R.string.uq_auto_d2).also { used += R.string.uq_auto_d2 }
        dropdown(
            R.string.uq_f_q_build, "bot.upgrades.fill_builders",
            listOf("auto", "free"),
            listOf(R.string.uq_f_auto, R.string.uq_f_free)
        ).also { used += R.string.uq_f_q_build }
        dropdown(
            R.string.uq_f_q_lab, "bot.upgrades.fill_lab",
            listOf("auto", "free"),
            listOf(R.string.uq_f_auto, R.string.uq_f_free)
        ).also { used += R.string.uq_f_q_lab }
        dropdown(
            R.string.uq_f_q_pets, "bot.upgrades.fill_pets",
            listOf("auto", "free"),
            listOf(R.string.uq_f_auto, R.string.uq_f_free)
        ).also { used += R.string.uq_f_q_pets }
        infoRes(R.string.uq_f_auto_d).also { used += R.string.uq_f_auto_d }
        infoRes(R.string.uq_f_free_d).also { used += R.string.uq_f_free_d }
        infoRes(R.string.uq_fill_head).also { used += R.string.uq_fill_head }
        infoRes(R.string.uq_fill_next).also { used += R.string.uq_fill_next }
        infoRes(R.string.uq_autopick).also { used += R.string.uq_autopick }
        infoRes(R.string.uq_autopick_wait).also { used += R.string.uq_autopick_wait }
        dropdown(
            R.string.uq_m_q, "bot.upgrades.unpaid_next",
            listOf("wait", "skip"),
            listOf(R.string.uq_m_wait, R.string.uq_m_skip)
        ).also { used += R.string.uq_m_q }
        infoRes(R.string.uq_m_wait_d).also { used += R.string.uq_m_wait_d }
        infoRes(R.string.uq_m_skip_d).also { used += R.string.uq_m_skip_d }
        dropdown(
            R.string.uq_e_q, "bot.upgrades.empty_list",
            listOf("stop", "auto"),
            listOf(R.string.uq_e_stop, R.string.uq_e_auto)
        ).also { used += R.string.uq_e_q }
        infoRes(R.string.uq_empty_manual).also { used += R.string.uq_empty_manual }
        infoRes(R.string.uq_empty_auto).also { used += R.string.uq_empty_auto }
        infoRes(R.string.uq_count).also { used += R.string.uq_count }
        infoRes(R.string.uq_maxed).also { used += R.string.uq_maxed }
        infoRes(R.string.uq_add).also { used += R.string.uq_add }
        infoRes(R.string.uq_add_one).also { used += R.string.uq_add_one }
        infoRes(R.string.uq_pick_t).also { used += R.string.uq_pick_t }
        infoRes(R.string.uq_pick_d).also { used += R.string.uq_pick_d }
        infoRes(R.string.uq_pick_none).also { used += R.string.uq_pick_none }
        infoRes(R.string.uq_sugg).also { used += R.string.uq_sugg }
        infoRes(R.string.uq_how).also { used += R.string.uq_how }
        infoRes(R.string.uq_opt_note).also { used += R.string.uq_opt_note }
        infoRes(R.string.uq_alw_n).also { used += R.string.uq_alw_n }
        infoRes(R.string.uq_show).also { used += R.string.uq_show }
        infoRes(R.string.uq_hide).also { used += R.string.uq_hide }
        infoRes(R.string.uq_none_now).also { used += R.string.uq_none_now }
        infoRes(R.string.uq_stop_at).also { used += R.string.uq_stop_at }
        infoRes(R.string.uq_eq_max).also { used += R.string.uq_eq_max }
        infoRes(R.string.uq_stop).also { used += R.string.uq_stop }
        infoRes(R.string.uq_remove).also { used += R.string.uq_remove }
        infoRes(R.string.uq_reset).also { used += R.string.uq_reset }
        infoRes(R.string.uq_hint_auto).also { used += R.string.uq_hint_auto }
        infoRes(R.string.uq_hint_auto2).also { used += R.string.uq_hint_auto2 }
        infoRes(R.string.uq_hint_auto3).also { used += R.string.uq_hint_auto3 }
        infoRes(R.string.uq_hint_manual).also { used += R.string.uq_hint_manual }
        infoRes(R.string.uq_hint_manual2).also { used += R.string.uq_hint_manual2 }
        infoRes(R.string.uq_prio_d).also { used += R.string.uq_prio_d }
        infoRes(R.string.uq_prio_done).also { used += R.string.uq_prio_done }
        infoRes(R.string.uq_col_up).also { used += R.string.uq_col_up }
        infoRes(R.string.uq_col_cost).also { used += R.string.uq_col_cost }
        infoRes(R.string.uq_col_time).also { used += R.string.uq_col_time }
        infoRes(R.string.uq_now).also { used += R.string.uq_now }
        infoRes(R.string.uq_next).also { used += R.string.uq_next }
        infoRes(R.string.uq_wait_builder).also { used += R.string.uq_wait_builder }
        infoRes(R.string.uq_wait_lab).also { used += R.string.uq_wait_lab }
        infoRes(R.string.uq_wait_pet).also { used += R.string.uq_wait_pet }
        infoRes(R.string.uq_waits_for).also { used += R.string.uq_waits_for }
        infoRes(R.string.uq_hero_note).also { used += R.string.uq_hero_note }
        infoRes(R.string.uq_th_note).also { used += R.string.uq_th_note }
        infoRes(R.string.uq_bh_note).also { used += R.string.uq_bh_note }
        infoRes(R.string.uq_eq_lv).also { used += R.string.uq_eq_lv }
        infoRes(R.string.uq_epic).also { used += R.string.uq_epic }
        infoRes(R.string.uq_common).also { used += R.string.uq_common }
        infoRes(R.string.uq_card).also { used += R.string.uq_card }
        infoRes(R.string.uq_card_walls).also { used += R.string.uq_card_walls }
        infoRes(R.string.uq_card_off).also { used += R.string.uq_card_off }
        infoRes(R.string.uq_on1).also { used += R.string.uq_on1 }
        infoRes(R.string.uqo_full2).also { used += R.string.uqo_full2 }
        infoRes(R.string.uqo_full_d).also { used += R.string.uqo_full_d }
        infoRes(R.string.uqo_full_d2).also { used += R.string.uqo_full_d2 }
        infoRes(R.string.uqo_sugg_d).also { used += R.string.uqo_sugg_d }
        infoRes(R.string.uqo_sugg_lab_d).also { used += R.string.uqo_sugg_lab_d }
        infoRes(R.string.uqo_cheap_d).also { used += R.string.uqo_cheap_d }
        infoRes(R.string.uqo_fast_d).also { used += R.string.uqo_fast_d }
        infoRes(R.string.uqo_nohero_d).also { used += R.string.uqo_nohero_d }
        infoRes(R.string.uqo_nohero_bb_d).also { used += R.string.uqo_nohero_bb_d }
        infoRes(R.string.uqo_th_d).also { used += R.string.uqo_th_d }
        infoRes(R.string.uqo_th_d2).also { used += R.string.uqo_th_d2 }
        infoRes(R.string.uqo_bh_d).also { used += R.string.uqo_bh_d }
        infoRes(R.string.uqo_bh_d2).also { used += R.string.uqo_bh_d2 }
        infoRes(R.string.uqo_mine_d).also { used += R.string.uqo_mine_d }
        infoRes(R.string.uqo_pmine_d).also { used += R.string.uqo_pmine_d }
        infoRes(R.string.uqo_equipped_d).also { used += R.string.uqo_equipped_d }
        infoRes(R.string.uqo_epic_d).also { used += R.string.uqo_epic_d }
        infoRes(R.string.uqo_cheap_eq_d).also { used += R.string.uqo_cheap_eq_d }
        infoRes(R.string.uq_th_last).also { used += R.string.uq_th_last }
        infoRes(R.string.uq_bh_last).also { used += R.string.uq_bh_last }
        infoRes(R.string.uqs_by).also { used += R.string.uqs_by }
        infoRes(R.string.uqs_by_full).also { used += R.string.uqs_by_full }
        infoRes(R.string.uqs_by_cheap).also { used += R.string.uqs_by_cheap }
        infoRes(R.string.uqs_by_fast).also { used += R.string.uqs_by_fast }
        infoRes(R.string.uqs_by_big).also { used += R.string.uqs_by_big }
        infoRes(R.string.uqs_by_big_d).also { used += R.string.uqs_by_big_d }
        infoRes(R.string.uq_custom).also { used += R.string.uq_custom }
        infoRes(R.string.uq_custom_note).also { used += R.string.uq_custom_note }
        infoRes(R.string.uqs_req).also { used += R.string.uqs_req }
        infoRes(R.string.uq_needs).also { used += R.string.uq_needs }
        infoRes(R.string.uq_unlocks).also { used += R.string.uq_unlocks }
        infoRes(R.string.uq_f_busy_l).also { used += R.string.uq_f_busy_l }
        infoRes(R.string.uq_f_busy_p).also { used += R.string.uq_f_busy_p }
        infoRes(R.string.uq_fs_now).also { used += R.string.uq_fs_now }
        infoRes(R.string.uq_fs_busy_b).also { used += R.string.uq_fs_busy_b }
        infoRes(R.string.uq_fs_used_l).also { used += R.string.uq_fs_used_l }
        infoRes(R.string.uq_fs_used_p).also { used += R.string.uq_fs_used_p }
        infoRes(R.string.uq_fs_used_b).also { used += R.string.uq_fs_used_b }
        infoRes(R.string.uq_fs_none).also { used += R.string.uq_fs_none }
        infoRes(R.string.uq_busy_n).also { used += R.string.uq_busy_n }
        infoRes(R.string.uq_slot_free_b).also { used += R.string.uq_slot_free_b }
        infoRes(R.string.uq_slot_free_l).also { used += R.string.uq_slot_free_l }
        infoRes(R.string.uq_slot_free_p).also { used += R.string.uq_slot_free_p }
        infoRes(R.string.uq_slot_next).also { used += R.string.uq_slot_next }
        infoRes(R.string.uq_slot_idle).also { used += R.string.uq_slot_idle }
        infoRes(R.string.uq_slot_walls).also { used += R.string.uq_slot_walls }
        infoRes(R.string.uqs_busy_build).also { used += R.string.uqs_busy_build }
        infoRes(R.string.uqs_busy_lab).also { used += R.string.uqs_busy_lab }
        infoRes(R.string.uqs_busy_pets).also { used += R.string.uqs_busy_pets }
        infoRes(R.string.uqs_none).also { used += R.string.uqs_none }
        infoRes(R.string.uqs_none_th).also { used += R.string.uqs_none_th }
        infoRes(R.string.uqs_start).also { used += R.string.uqs_start }
        infoRes(R.string.uqs_wait).also { used += R.string.uqs_wait }
        infoRes(R.string.uqs_walls).also { used += R.string.uqs_walls }
        infoRes(R.string.uqa_busy).also { used += R.string.uqa_busy }
        infoRes(R.string.uqa_busy_lab).also { used += R.string.uqa_busy_lab }
        infoRes(R.string.uqa_busy_pet).also { used += R.string.uqa_busy_pet }
        infoRes(R.string.uqa_th_last).also { used += R.string.uqa_th_last }
        infoRes(R.string.uqa_bh_last).also { used += R.string.uqa_bh_last }
        infoRes(R.string.uqa_gems).also { used += R.string.uqa_gems }
        infoRes(R.string.uqa_keep).also { used += R.string.uqa_keep }
        infoRes(R.string.uqa_builder).also { used += R.string.uqa_builder }
        infoRes(R.string.uqa_max).also { used += R.string.uqa_max }
        infoRes(R.string.uqa_max_bb).also { used += R.string.uqa_max_bb }
        infoRes(R.string.uqa_check).also { used += R.string.uqa_check }
        infoRes(R.string.uqa_hero).also { used += R.string.uqa_hero }
        infoRes(R.string.uqa_lab).also { used += R.string.uqa_lab }
        infoRes(R.string.uqa_lab_bb).also { used += R.string.uqa_lab_bb }
        infoRes(R.string.uqa_locked).also { used += R.string.uqa_locked }
        infoRes(R.string.uqa_pet).also { used += R.string.uqa_pet }
        infoRes(R.string.uqa_pet_lock).also { used += R.string.uqa_pet_lock }
        infoRes(R.string.uqa_eq_own).also { used += R.string.uqa_eq_own }
        infoRes(R.string.uqa_eq_max).also { used += R.string.uqa_eq_max }
        infoRes(R.string.uqa_eq_keep).also { used += R.string.uqa_eq_keep }
        infoRes(R.string.uqa_eq_starry).also { used += R.string.uqa_eq_starry }
        infoRes(R.string.uqa_walls_last).also { used += R.string.uqa_walls_last }
        infoRes(R.string.bm_builders).also { used += R.string.bm_builders }
        infoRes(R.string.bm_free).also { used += R.string.bm_free }
        infoRes(R.string.bm_busy).also { used += R.string.bm_busy }
        infoRes(R.string.bm_ores).also { used += R.string.bm_ores }
        infoRes(R.string.bm_s_builders).also { used += R.string.bm_s_builders }
        infoRes(R.string.bm_s_ores).also { used += R.string.bm_s_ores }
        infoRes(R.string.bm_lv1).also { used += R.string.bm_lv1 }
        infoRes(R.string.bm_title_d).also { used += R.string.bm_title_d }
        infoRes(R.string.bm_settings).also { used += R.string.bm_settings }
        infoRes(R.string.bm_sec_prog).also { used += R.string.bm_sec_prog }
        infoRes(R.string.bm_sec_sugg).also { used += R.string.bm_sec_sugg }
        infoRes(R.string.bm_sec_other).also { used += R.string.bm_sec_other }
        infoRes(R.string.bm_lv).also { used += R.string.bm_lv }
        infoRes(R.string.bm_new).also { used += R.string.bm_new }
        infoRes(R.string.bm_instant).also { used += R.string.bm_instant }
        infoRes(R.string.bm_prog).also { used += R.string.bm_prog }
        infoRes(R.string.bm_locked).also { used += R.string.bm_locked }
        infoRes(R.string.bm_off).also { used += R.string.bm_off }
        infoRes(R.string.bm_walls_off).also { used += R.string.bm_walls_off }
        infoRes(R.string.bm_skipped).also { used += R.string.bm_skipped }
        infoRes(R.string.bm_next).also { used += R.string.bm_next }
        infoRes(R.string.bm_herolimit).also { used += R.string.bm_herolimit }
        infoRes(R.string.bm_need).also { used += R.string.bm_need }
        infoRes(R.string.bm_wait).also { used += R.string.bm_wait }
        infoRes(R.string.bm_first).also { used += R.string.bm_first }
        infoRes(R.string.bm_skip).also { used += R.string.bm_skip }
        infoRes(R.string.bm_legend).also { used += R.string.bm_legend }
        infoRes(R.string.bm_empty).also { used += R.string.bm_empty }
        infoRes(R.string.bm_off_d).also { used += R.string.bm_off_d }
        infoRes(R.string.bm_walls_off_d).also { used += R.string.bm_walls_off_d }
        infoRes(R.string.bm_walls_d).also { used += R.string.bm_walls_d }
        infoRes(R.string.bm_wall_one).also { used += R.string.bm_wall_one }
        infoRes(R.string.bm_equip_d).also { used += R.string.bm_equip_d }
        infoRes(R.string.bm_equip_note).also { used += R.string.bm_equip_note }
        infoRes(R.string.needs_th).also { used += R.string.needs_th }
        infoRes(R.string.needs_bh).also { used += R.string.needs_bh }
        infoRes(R.string.not_for_th).also { used += R.string.not_for_th }
        infoRes(R.string.not_for_bh).also { used += R.string.not_for_bh }
        infoRes(R.string.hr_none).also { used += R.string.hr_none }
        infoRes(R.string.gs_noeq).also { used += R.string.gs_noeq }
        infoRes(R.string.gs_nopets).also { used += R.string.gs_nopets }
        infoRes(R.string.gs_ready).also { used += R.string.gs_ready }
        infoRes(R.string.gs_low).also { used += R.string.gs_low }
        infoRes(R.string.gs_none).also { used += R.string.gs_none }
        infoRes(R.string.gs_off).also { used += R.string.gs_off }
        infoRes(R.string.gs_cur).also { used += R.string.gs_cur }
        infoRes(R.string.gs_clash).also { used += R.string.gs_clash }
        infoRes(R.string.gs_nopet).also { used += R.string.gs_nopet }
        infoRes(R.string.gs_nopet_d).also { used += R.string.gs_nopet_d }
        infoRes(R.string.gs_will).also { used += R.string.gs_will }
        infoRes(R.string.gs_cur_d).also { used += R.string.gs_cur_d }
        infoRes(R.string.gs_wait).also { used += R.string.gs_wait }
        infoRes(R.string.gs_low_d).also { used += R.string.gs_low_d }
        infoRes(R.string.gs_subnote).also { used += R.string.gs_subnote }
        infoRes(R.string.gs_outnote).also { used += R.string.gs_outnote }
        infoRes(R.string.hr_when_all).also { used += R.string.hr_when_all }
        infoRes(R.string.hr_q_hero).also { used += R.string.hr_q_hero }
        infoRes(R.string.hr_q_gear).also { used += R.string.hr_q_gear }
        infoRes(R.string.hr_miss_lead).also { used += R.string.hr_miss_lead }
        infoRes(R.string.gm_swap).also { used += R.string.gm_swap }
        infoRes(R.string.gm_cur).also { used += R.string.gm_cur }
        infoRes(R.string.gm_skip).also { used += R.string.gm_skip }
        infoRes(R.string.gm_ok).also { used += R.string.gm_ok }
        infoRes(R.string.gm_swap_d).also { used += R.string.gm_swap_d }
        infoRes(R.string.gm_for).also { used += R.string.gm_for }
        infoRes(R.string.gm_swap_none).also { used += R.string.gm_swap_none }
        infoRes(R.string.gm_cur_d).also { used += R.string.gm_cur_d }
        infoRes(R.string.gm_skip_d).also { used += R.string.gm_skip_d }
        infoRes(R.string.gm_skip_ok).also { used += R.string.gm_skip_ok }
        infoRes(R.string.gp_eq1).also { used += R.string.gp_eq1 }
        infoRes(R.string.gp_eq).also { used += R.string.gp_eq }
        infoRes(R.string.gp_pet).also { used += R.string.gp_pet }
        infoRes(R.string.hr_title).also { used += R.string.hr_title }
        infoRes(R.string.hr_live).also { used += R.string.hr_live }
        infoRes(R.string.hr_count).also { used += R.string.hr_count }
        infoRes(R.string.hr_ready).also { used += R.string.hr_ready }
        infoRes(R.string.hr_up).also { used += R.string.hr_up }
        infoRes(R.string.hr_locked).also { used += R.string.hr_locked }
        infoRes(R.string.hr_miss).also { used += R.string.hr_miss }
        infoRes(R.string.hr_when).also { used += R.string.hr_when }
        infoRes(R.string.hr_auto).also { used += R.string.hr_auto }
        infoRes(R.string.hr_pick).also { used += R.string.hr_pick }
        infoRes(R.string.hr_avail).also { used += R.string.hr_avail }
        infoRes(R.string.hr_auto_d).also { used += R.string.hr_auto_d }
        infoRes(R.string.hr_auto_ok).also { used += R.string.hr_auto_ok }
        infoRes(R.string.hr_auto_none).also { used += R.string.hr_auto_none }
        infoRes(R.string.hr_pick_d).also { used += R.string.hr_pick_d }
        infoRes(R.string.hr_avail_d).also { used += R.string.hr_avail_d }
        infoRes(R.string.hr_farm).also { used += R.string.hr_farm }
        infoRes(R.string.hr_farm_d).also { used += R.string.hr_farm_d }
        dropdown(
            R.string.hr_when, "bot.upgrades.hero_missing",
            listOf("auto", "pick", "available"),
            listOf(R.string.hr_auto, R.string.hr_pick, R.string.hr_avail)
        ).also { used += R.string.hr_when }
        dropdown(
            R.string.gm_swap, "bot.upgrades.gear_missing",
            listOf("swap", "current", "skip"),
            listOf(R.string.gm_swap, R.string.gm_cur, R.string.gm_skip)
        ).also { used += R.string.gm_swap }

        addRemainingInfos(PageTexts.upgrades, used)
        return scrollWrap(root)
    }
}

/**
 * Rewards / Extras (nav_rew / nav_rew2) — claims + Magic Snacks.
 * Bound keys: prefs.rwCollect/rwDaily/rwFree/rwGraves/snOn,
 * extras.shop_free_gift, bot.snacks.on + per-snack toggles.
 */
class RewardsFragment : BasePageFragment() {

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        root = newRoot()
        val used = mutableSetOf<Int>()

        section(R.string.rw_sub)
        used += R.string.rw_sub
        check(R.string.rw_collect, "prefs.rwCollect").also { used += R.string.rw_collect }
        infoRes(R.string.rw_collect_d).also { used += R.string.rw_collect_d }
        check(R.string.rw_daily, "prefs.rwDaily").also { used += R.string.rw_daily }
        infoRes(R.string.rw_daily_d).also { used += R.string.rw_daily_d }
        check(R.string.rw_star, "bot.rewards.star_bonus").also { used += R.string.rw_star }
        infoRes(R.string.rw_star_d).also { used += R.string.rw_star_d }
        check(R.string.rw_th, "bot.rewards.treasure_hunt").also { used += R.string.rw_th }
        infoRes(R.string.rw_th_d).also { used += R.string.rw_th_d }
        check(R.string.rw_free, "prefs.rwFree").also { used += R.string.rw_free }
        check(R.string.rw_free, "extras.shop_free_gift").also { used += R.string.rw_free }
        infoRes(R.string.rw_free_d).also { used += R.string.rw_free_d }
        infoRes(R.string.rw_free_d2).also { used += R.string.rw_free_d2 }
        infoRes(R.string.rw_free_d3).also { used += R.string.rw_free_d3 }
        infoRes(R.string.rw_free_none).also { used += R.string.rw_free_none }
        check(R.string.rw_graves, "prefs.rwGraves").also { used += R.string.rw_graves }
        infoRes(R.string.rw_graves_d).also { used += R.string.rw_graves_d }
        check(R.string.rw_menus, "bot.rewards.close_menus").also { used += R.string.rw_menus }
        infoRes(R.string.rw_menus_d).also { used += R.string.rw_menus_d }
        check(R.string.rw_rate, "bot.rewards.rate_prompt").also { used += R.string.rw_rate }
        infoRes(R.string.rw_rate_d).also { used += R.string.rw_rate_d }
        infoRes(R.string.soon).also { used += R.string.soon }
        infoRes(R.string.beta).also { used += R.string.beta }
        infoRes(R.string.st_claimed).also { used += R.string.st_claimed }
        infoRes(R.string.st_done).also { used += R.string.st_done }
        infoRes(R.string.st_auto).also { used += R.string.st_auto }
        infoRes(R.string.st_off).also { used += R.string.st_off }

        section(R.string.sn_use)
        used += R.string.sn_use
        toggle(R.string.sn_use, "prefs.snOn").also { used += R.string.sn_use }
        toggle(R.string.sn_use, "bot.snacks.on").also { used += R.string.sn_use }
        infoRes(R.string.sn_off_d).also { used += R.string.sn_off_d }
        infoRes(R.string.sn_note).also { used += R.string.sn_note }
        infoRes(R.string.sn_mine).also { used += R.string.sn_mine }
        infoRes(R.string.sn_mine_none).also { used += R.string.sn_mine_none }
        infoRes(R.string.sn_unav).also { used += R.string.sn_unav }
        infoRes(R.string.sn_unav_d).also { used += R.string.sn_unav_d }
        infoRes(R.string.sn_notbot).also { used += R.string.sn_notbot }
        infoRes(R.string.sn_notbot2).also { used += R.string.sn_notbot2 }
        infoRes(R.string.sn_h_snack).also { used += R.string.sn_h_snack }
        infoRes(R.string.sn_h_when).also { used += R.string.sn_h_when }
        infoRes(R.string.sn_h_now).also { used += R.string.sn_h_now }
        infoRes(R.string.sn_active).also { used += R.string.sn_active }
        infoRes(R.string.sn_left).also { used += R.string.sn_left }
        infoRes(R.string.sn_ready).also { used += R.string.sn_ready }
        infoRes(R.string.sn_none).also { used += R.string.sn_none }
        infoRes(R.string.sn_s_active).also { used += R.string.sn_s_active }
        infoRes(R.string.sn_s_ready).also { used += R.string.sn_s_ready }
        infoRes(R.string.sn_s_week).also { used += R.string.sn_s_week }

        // Per-snack toggles (bot.snacks.settings.snacks.<name>).
        val snacks = listOf(
            "Builder Bite" to R.string.sn_bite,
            "Study Soup" to R.string.sn_soup,
            "Power Pancakes" to R.string.sn_pan,
            "Mighty Morsel" to R.string.sn_mor,
            "Training Treat" to R.string.sn_treat,
            "Clan Castle Cake" to R.string.sn_cake,
            "Clan Castle Slice" to R.string.sn_slice,
            "2x Battle Bake" to R.string.sn_bake2,
            "3x Battle Bake" to R.string.sn_bake3,
            "4x Battle Bake" to R.string.sn_bake4,
            "Loot Cart Lolly" to R.string.sn_lolly,
            "Star Bonus Snack" to R.string.sn_star,
            "Challenger Contract" to R.string.sn_contract,
            "Lab Licorice" to R.string.sn_bite
        )
        for ((name, labelRes) in snacks) {
            check(labelRes, "bot.snacks.settings.snacks.$name").also { used += labelRes }
            info(name)
        }
        infoRes(R.string.sn_bite_d).also { used += R.string.sn_bite_d }
        infoRes(R.string.sn_bite_w).also { used += R.string.sn_bite_w }
        infoRes(R.string.sn_soup_d).also { used += R.string.sn_soup_d }
        infoRes(R.string.sn_soup_w).also { used += R.string.sn_soup_w }
        infoRes(R.string.sn_pan_d).also { used += R.string.sn_pan_d }
        infoRes(R.string.sn_pan_w).also { used += R.string.sn_pan_w }
        infoRes(R.string.sn_mor_d).also { used += R.string.sn_mor_d }
        infoRes(R.string.sn_mor_w).also { used += R.string.sn_mor_w }
        infoRes(R.string.sn_treat_d).also { used += R.string.sn_treat_d }
        infoRes(R.string.sn_treat_w).also { used += R.string.sn_treat_w }
        infoRes(R.string.sn_cake_d).also { used += R.string.sn_cake_d }
        infoRes(R.string.sn_cake_w).also { used += R.string.sn_cake_w }
        infoRes(R.string.sn_slice_d).also { used += R.string.sn_slice_d }
        infoRes(R.string.sn_slice_w).also { used += R.string.sn_slice_w }
        infoRes(R.string.sn_bake2_d).also { used += R.string.sn_bake2_d }
        infoRes(R.string.sn_bake3_d).also { used += R.string.sn_bake3_d }
        infoRes(R.string.sn_bake4_d).also { used += R.string.sn_bake4_d }
        infoRes(R.string.sn_bake_w).also { used += R.string.sn_bake_w }
        infoRes(R.string.sn_lolly_d).also { used += R.string.sn_lolly_d }
        infoRes(R.string.sn_lolly_w).also { used += R.string.sn_lolly_w }
        infoRes(R.string.sn_star_d).also { used += R.string.sn_star_d }
        infoRes(R.string.sn_star_w).also { used += R.string.sn_star_w }
        infoRes(R.string.sn_contract_d).also { used += R.string.sn_contract_d }

        addRemainingInfos(PageTexts.rewards, used)
        return scrollWrap(root)
    }
}
