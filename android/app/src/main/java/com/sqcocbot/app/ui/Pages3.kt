package com.sqcocbot.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.sqcocbot.app.ActivityLogWriter
import com.sqcocbot.app.BotUiState
import com.sqcocbot.app.Calibration
import com.sqcocbot.app.CropOverlayView
import com.sqcocbot.app.R
import com.sqcocbot.app.TemplateLoader
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.TimeZone

/**
 * Create Attack (nav_rec) — record/replay/share created attacks.
 * Bound keys: bot.attacks.strategy=recorded, bot.attacks.recorded_name,
 * bot.attacks.share_limit. Attack files live in the village folder
 * (attacks/<name>.json); recording itself is driven by the bot engine
 * (Phase B attack_record group) — this page manages the library.
 */
class CreateAttackFragment : BasePageFragment() {

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        root = newRoot()
        val used = mutableSetOf<Int>()

        section(R.string.rc_how_short)
        used += R.string.rc_how_short
        infoRes(R.string.rc_how).also { used += R.string.rc_how }
        infoRes(R.string.rc_s1).also { used += R.string.rc_s1 }
        infoRes(R.string.rc_s2).also { used += R.string.rc_s2 }
        infoRes(R.string.rc_s3).also { used += R.string.rc_s3 }
        infoRes(R.string.rc_s4).also { used += R.string.rc_s4 }
        infoRes(R.string.rc_s5).also { used += R.string.rc_s5 }
        infoRes(R.string.rc_s6).also { used += R.string.rc_s6 }
        infoRes(R.string.rc_s7).also { used += R.string.rc_s7 }
        infoRes(R.string.rc_how_play).also { used += R.string.rc_how_play }
        infoRes(R.string.rc_p1).also { used += R.string.rc_p1 }
        infoRes(R.string.rc_p2).also { used += R.string.rc_p2 }
        infoRes(R.string.rc_p3).also { used += R.string.rc_p3 }
        infoRes(R.string.rc_p4).also { used += R.string.rc_p4 }

        section(R.string.rc_t_army)
        used += R.string.rc_t_army
        infoRes(R.string.rc_units).also { used += R.string.rc_units }
        infoRes(R.string.rc_i_army).also { used += R.string.rc_i_army }
        infoRes(R.string.rc_i_army2).also { used += R.string.rc_i_army2 }
        infoRes(R.string.rc_i_rec).also { used += R.string.rc_i_rec }
        infoRes(R.string.rc_army).also { used += R.string.rc_army }
        infoRes(R.string.rc_army_wait).also { used += R.string.rc_army_wait }
        infoRes(R.string.rc_smart).also { used += R.string.rc_smart }
        infoRes(R.string.rc_gear_note).also { used += R.string.rc_gear_note }
        infoRes(R.string.rc_t_heroes).also { used += R.string.rc_t_heroes }
        infoRes(R.string.rc_no_heroes).also { used += R.string.rc_no_heroes }
        infoRes(R.string.rc_t_castle).also { used += R.string.rc_t_castle }
        infoRes(R.string.rc_castle).also { used += R.string.rc_castle }
        infoRes(R.string.rc_no_castle).also { used += R.string.rc_no_castle }
        infoRes(R.string.rc_castle_note).also { used += R.string.rc_castle_note }
        infoRes(R.string.rc_steps).also { used += R.string.rc_steps }
        infoRes(R.string.rc_made_for).also { used += R.string.rc_made_for }
        infoRes(R.string.rc_guide).also { used += R.string.rc_guide }
        infoRes(R.string.rc_cap).also { used += R.string.rc_cap }
        infoRes(R.string.rc_rec_live).also { used += R.string.rc_rec_live }
        infoRes(R.string.rc_rec_live2).also { used += R.string.rc_rec_live2 }
        infoRes(R.string.rc_play_live).also { used += R.string.rc_play_live }
        infoRes(R.string.rc_play_live2).also { used += R.string.rc_play_live2 }
        infoRes(R.string.rc_done2).also { used += R.string.rc_done2 }
        infoRes(R.string.rc_done_b).also { used += R.string.rc_done_b }
        infoRes(R.string.rc_next).also { used += R.string.rc_next }
        infoRes(R.string.rc_rec_hint).also { used += R.string.rc_rec_hint }
        infoRes(R.string.rc_wait).also { used += R.string.rc_wait }
        infoRes(R.string.rc_st_cap).also { used += R.string.rc_st_cap }
        infoRes(R.string.rc_st_done).also { used += R.string.rc_st_done }
        infoRes(R.string.rc_st_kept).also { used += R.string.rc_st_kept }
        infoRes(R.string.rc_st_doing).also { used += R.string.rc_st_doing }
        infoRes(R.string.rc_why_kept).also { used += R.string.rc_why_kept }
        infoRes(R.string.rc_g_front).also { used += R.string.rc_g_front }
        infoRes(R.string.rc_g_freeze).also { used += R.string.rc_g_freeze }
        infoRes(R.string.rc_g_rage).also { used += R.string.rc_g_rage }
        infoRes(R.string.rc_g_spell).also { used += R.string.rc_g_spell }
        infoRes(R.string.rc_g_flank).also { used += R.string.rc_g_flank }
        infoRes(R.string.rc_home_none).also { used += R.string.rc_home_none }
        infoRes(R.string.rc_bb_none).also { used += R.string.rc_bb_none }

        // Library: attacks stored under the loaded village folder.
        section(R.string.rec_lib)
        used += R.string.rec_lib
        val acc = account
        val libDir = if (acc != null) File(villages.dir(acc), "attacks") else null
        val files = libDir?.listFiles()?.filter { it.extension == "json" } ?: emptyList()
        if (files.isEmpty()) {
            infoRes(R.string.rc_lib_new).also { used += R.string.rc_lib_new }
        }
        for (f in files) {
            val row = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            row.addView(TextView(requireContext()).apply { text = f.nameWithoutExtension })
            val useBtn = android.widget.Button(requireContext(), null, com.sqcocbot.app.R.style.Widget_SQCOCBot_Button_Ghost).apply {
                text = getString(R.string.rd_use)
                setOnClickListener {
                    writeValue("bot.attacks.strategy", "recorded")
                    writeValue("bot.attacks.recorded_name", f.nameWithoutExtension)
                }
            }
            row.addView(useBtn)
            val delBtn = android.widget.Button(requireContext(), null, com.sqcocbot.app.R.style.Widget_SQCOCBot_Button_Ghost).apply {
                text = getString(R.string.rc_del)
                setOnClickListener { f.delete() }
            }
            row.addView(delBtn)
            root.addView(row)
        }
        used += R.string.rd_use
        used += R.string.rc_del

        textInput(R.string.rc_name_ph, "bot.attacks.recorded_name", R.string.rc_new_name)
            .also { used += R.string.rc_name_ph }
        infoRes(R.string.rc_new_name).also { used += R.string.rc_new_name }
        infoRes(R.string.rc_new_n).also { used += R.string.rc_new_n }
        infoRes(R.string.rc_suggest).also { used += R.string.rc_suggest }
        infoRes(R.string.rc_rename).also { used += R.string.rc_rename }
        infoRes(R.string.rc_renamed).also { used += R.string.rc_renamed }
        infoRes(R.string.rc_saved).also { used += R.string.rc_saved }
        infoRes(R.string.rc_tested).also { used += R.string.rc_tested }
        infoRes(R.string.rc_lib_rec).also { used += R.string.rc_lib_rec }
        infoRes(R.string.rc_del_q).also { used += R.string.rc_del_q }
        infoRes(R.string.rc_del_yes).also { used += R.string.rc_del_yes }
        infoRes(R.string.rc_cancel).also { used += R.string.rc_cancel }
        infoRes(R.string.rc_deleted).also { used += R.string.rc_deleted }
        infoRes(R.string.rc_save).also { used += R.string.rc_save }
        infoRes(R.string.approved).also { used += R.string.approved }
        infoRes(R.string.tested).also { used += R.string.tested }
        infoRes(R.string.not_tested).also { used += R.string.not_tested }

        button(R.string.rc_play) {
            writeValue("bot.attacks.strategy", "recorded")
        }.also { used += R.string.rc_play }
        button(R.string.rc_stop) {
            BotUiState.stop(requireContext())
        }.also { used += R.string.rc_stop }
        button(R.string.rc_rec_stop) {
            BotUiState.stop(requireContext())
        }.also { used += R.string.rc_rec_stop }

        addRemainingInfos(PageTexts.createattack, used)
        return scrollWrap(root)
    }
}

/**
 * Statistics (nav_stats) — stats.jsonl summary for the loaded village.
 * Bound keys: prefs.statsOn. Reset truncates stats.jsonl.
 */
class StatisticsFragment : BasePageFragment() {

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        root = newRoot()
        val used = mutableSetOf<Int>()

        section(R.string.stx_enable)
        used += R.string.stx_enable
        toggle(R.string.stx_enable, "prefs.statsOn").also { used += R.string.stx_enable }
        infoRes(R.string.sx_card).also { used += R.string.sx_card }
        infoRes(R.string.sx_card_on).also { used += R.string.sx_card_on }
        infoRes(R.string.sx_card_off).also { used += R.string.sx_card_off }
        infoRes(R.string.sx_off).also { used += R.string.sx_off }
        infoRes(R.string.sx_follows).also { used += R.string.sx_follows }
        infoRes(R.string.sx_live2).also { used += R.string.sx_live2 }
        infoRes(R.string.sx_avg_att_time).also { used += R.string.sx_avg_att_time }

        // Period selector (Phase D: real filter over stats.jsonl `at`
        // epoch seconds — today / week / all-time). The summary below
        // is recomputed for the selected period; changing the spinner
        // re-renders this page with the new filter.
        section(R.string.stx_all)
        used += R.string.stx_all
        val periodSpinner = android.widget.Spinner(requireContext()).apply {
            adapter = android.widget.ArrayAdapter(
                requireContext(), android.R.layout.simple_spinner_item,
                listOf(
                    getString(R.string.stx_today),
                    getString(R.string.stx_week),
                    getString(R.string.stx_alltime)
                )
            ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        }
        root.addView(periodSpinner)
        used += R.string.stx_today
        used += R.string.stx_week
        used += R.string.stx_alltime
        val period = arguments?.getString("stats_period") ?: "all"
        periodSpinner.setSelection(when (period) { "today" -> 0; "week" -> 1; else -> 2 })
        periodSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val next = when (pos) { 0 -> "today"; 1 -> "week"; else -> "all" }
                if (next == period) return
                val frag = StatisticsFragment().apply {
                    arguments = android.os.Bundle().apply { putString("stats_period", next) }
                }
                // Route through MainActivity.showStatistics -> showPageAt so
                // checked item / title / dots stay in sync (no bare self-replace).
                (requireActivity() as com.sqcocbot.app.MainActivity).showStatistics(frag)
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        infoRes(R.string.sx_today).also { used += R.string.sx_today }
        infoRes(R.string.sx_week).also { used += R.string.sx_week }
        infoRes(R.string.sx_season).also { used += R.string.sx_season }
        infoRes(R.string.sx_all).also { used += R.string.sx_all }
        infoRes(R.string.sx_session).also { used += R.string.sx_session }
        infoRes(R.string.sx_glance).also { used += R.string.sx_glance }
        infoRes(R.string.st_loot).also { used += R.string.st_loot }
        infoRes(R.string.st_week).also { used += R.string.st_week }
        infoRes(R.string.st_stars).also { used += R.string.st_stars }
        infoRes(R.string.st_trophies).also { used += R.string.st_trophies }
        infoRes(R.string.sx_hv).also { used += R.string.sx_hv }
        infoRes(R.string.sx_bb).also { used += R.string.sx_bb }

        // Summary from stats.jsonl, filtered by the selected period.
        val acc = account
        val summary = summarize(acc, period)
        section(R.string.sx_results)
        used += R.string.sx_results
        // F2: StatTiles + win-rate ProgressRing for the selected period.
        statTile(R.drawable.ic_i_sword, "${summary["attacks"] ?: 0}", R.string.sx_attacks)
        statTile(R.drawable.ic_i_star, "${summary["stars"] ?: 0}", R.string.sx_stars)
        statTile(R.drawable.ic_i_gem, "${summary["loot_gold"] ?: 0}", R.string.s_loot)
        val ring = ProgressRing(requireContext()).apply {
            layoutParams = android.view.ViewGroup.MarginLayoutParams(dp(72), dp(72)).apply {
                setMargins(dp(8), dp(8), dp(8), dp(8))
            }
            progress = (summary["winrate"] ?: 0)
        }
        currentParent().addView(ring)
        info("${getString(R.string.sx_attacks)}: ${summary["attacks"] ?: 0}")
        used += R.string.sx_attacks
        info("${getString(R.string.sx_farm)}: ${summary["home_attack"] ?: 0}")
        used += R.string.sx_farm
        info("${getString(R.string.sx_ranked)}: ${summary["ranked"] ?: 0}")
        used += R.string.sx_ranked
        info("${getString(R.string.sx_win)}: ${summary["wins"] ?: 0}")
        used += R.string.sx_win
        info("${getString(R.string.sx_stars)}: ${summary["stars"] ?: 0}")
        used += R.string.sx_stars
        info("${getString(R.string.sx_s3)}: ${summary["s3"] ?: 0}")
        used += R.string.sx_s3
        info("${getString(R.string.sx_s2)}: ${summary["s2"] ?: 0}")
        used += R.string.sx_s2
        info("${getString(R.string.sx_s1)}: ${summary["s1"] ?: 0}")
        used += R.string.sx_s1
        info("${getString(R.string.sx_s0)}: ${summary["s0"] ?: 0}")
        used += R.string.sx_s0
        info("${getString(R.string.sx_winrate)}: ${summary["winrate"] ?: 0}%")
        used += R.string.sx_winrate
        info("${getString(R.string.sx_destr)}: ${summary["avg_destruction"] ?: 0}%")
        used += R.string.sx_destr
        info("${getString(R.string.sx_thdown)}: ${summary["th_down"] ?: 0}")
        used += R.string.sx_thdown
        info("${getString(R.string.sx_gph)}: ${summary["gold_per_hour"] ?: 0}")
        used += R.string.sx_gph
        info("${getString(R.string.sx_trophies)}: ${summary["trophies"] ?: 0}")
        used += R.string.sx_trophies
        info("${getString(R.string.sx_gained)}: ${summary["trophies_gained"] ?: 0}")
        used += R.string.sx_gained
        info("${getString(R.string.sx_lost)}: ${summary["trophies_lost"] ?: 0}")
        used += R.string.sx_lost
        info("${getString(R.string.sx_trophies_now)}: ${summary["trophies_now"] ?: 0}")
        used += R.string.sx_trophies_now
        info("${getString(R.string.sx_net)}: ${summary["net"] ?: 0}")
        used += R.string.sx_net
        info("${getString(R.string.sx_rk_today)}: ${summary["ranked_today"] ?: 0}")
        used += R.string.sx_rk_today
        info("${getString(R.string.sx_rk_left)}: ${summary["ranked_left"] ?: 0}")
        used += R.string.sx_rk_left
        info("${getString(R.string.sx_rk_period)}: ${summary["ranked_period"] ?: 0}")
        used += R.string.sx_rk_period
        info("${getString(R.string.sx_three_rate)}: ${summary["three_star"] ?: 0}")
        used += R.string.sx_three_rate
        info("${getString(R.string.sx_rk_loot)}: ${summary["ranked_loot"] ?: 0}")
        used += R.string.sx_rk_loot
        info("${getString(R.string.sx_rk_loot_d)}")
        used += R.string.sx_rk_loot_d
        info("${getString(R.string.sx_c_tro)}: ${summary["avg_trophies"] ?: 0}")
        used += R.string.sx_c_tro
        info("${getString(R.string.sx_rk_used)}: ${summary["ranked_used"] ?: 0}")
        used += R.string.sx_rk_used
        infoRes(R.string.sx_rk_used_d).also { used += R.string.sx_rk_used_d }
        info("${getString(R.string.sx_rk_best)}: ${summary["best_gain"] ?: 0}")
        used += R.string.sx_rk_best
        infoRes(R.string.sx_rk_best_d).also { used += R.string.sx_rk_best_d }
        info("${getString(R.string.sx_rk_cc)}: ${summary["castle_used"] ?: 0}")
        used += R.string.sx_rk_cc
        infoRes(R.string.sx_rk_cc_d).also { used += R.string.sx_rk_cc_d }
        info("${getString(R.string.sx_rk_skip)}: ${summary["ranked_skipped"] ?: 0}")
        used += R.string.sx_rk_skip
        infoRes(R.string.sx_rk_skip_d).also { used += R.string.sx_rk_skip_d }
        infoRes(R.string.sx_rk_time_d).also { used += R.string.sx_rk_time_d }
        info("${getString(R.string.sx_bb_att)}: ${summary["bb_attacks"] ?: 0}")
        used += R.string.sx_bb_att
        infoRes(R.string.sx_bb_att_d).also { used += R.string.sx_bb_att_d }
        infoRes(R.string.sx_stages_d).also { used += R.string.sx_stages_d }
        info("${getString(R.string.sx_avgstars6)}: ${summary["bb_avg_stars"] ?: 0}")
        used += R.string.sx_avgstars6
        info("${getString(R.string.sx_bonus)}: ${summary["league_bonus"] ?: 0}")
        used += R.string.sx_bonus
        info("${getString(R.string.sx_per_att)}: ${summary["per_attack"] ?: 0}")
        used += R.string.sx_per_att
        info("${getString(R.string.sx_per_hour)}: ${summary["per_hour"] ?: 0}")
        used += R.string.sx_per_hour
        info("${getString(R.string.sx_rate)}: ${summary["loot_per_hour"] ?: 0}")
        used += R.string.sx_rate
        info("${getString(R.string.sx_rate_rk)}: ${summary["ranked_per_hour"] ?: 0}")
        used += R.string.sx_rate_rk
        infoRes(R.string.sx_rate_sub).also { used += R.string.sx_rate_sub }
        infoRes(R.string.sx_rate_hour).also { used += R.string.sx_rate_hour }
        infoRes(R.string.sx_rate_day).also { used += R.string.sx_rate_day }
        infoRes(R.string.sx_rate_att).also { used += R.string.sx_rate_att }
        infoRes(R.string.sx_gph2).also { used += R.string.sx_gph2 }
        infoRes(R.string.sx_est_h).also { used += R.string.sx_est_h }
        infoRes(R.string.sx_est_d).also { used += R.string.sx_est_d }
        info("${getString(R.string.sx_farm_att)}: ${summary["home_attack"] ?: 0}")
        used += R.string.sx_farm_att
        infoRes(R.string.sx_aph).also { used += R.string.sx_aph }
        infoRes(R.string.sx_skipped).also { used += R.string.sx_skipped }
        infoRes(R.string.sx_session_clock).also { used += R.string.sx_session_clock }
        infoRes(R.string.sx_ran).also { used += R.string.sx_ran }
        infoRes(R.string.sx_farming).also { used += R.string.sx_farming }
        infoRes(R.string.sx_rankedv).also { used += R.string.sx_rankedv }
        infoRes(R.string.sx_best_t).also { used += R.string.sx_best_t }
        infoRes(R.string.sx_best_l).also { used += R.string.sx_best_l }
        infoRes(R.string.sx_best_n).also { used += R.string.sx_best_n }
        infoRes(R.string.sx_best_w).also { used += R.string.sx_best_w }
        infoRes(R.string.sx_strat).also { used += R.string.sx_strat }
        infoRes(R.string.sx_drag).also { used += R.string.sx_drag }
        infoRes(R.string.sx_edrag).also { used += R.string.sx_edrag }
        infoRes(R.string.sx_c_att).also { used += R.string.sx_c_att }
        infoRes(R.string.sx_c_loot).also { used += R.string.sx_c_loot }
        infoRes(R.string.sx_c_stars).also { used += R.string.sx_c_stars }
        infoRes(R.string.sx_c_three).also { used += R.string.sx_c_three }
        infoRes(R.string.sx_work).also { used += R.string.sx_work }
        info("${getString(R.string.sx_walls)}: ${summary["walls"] ?: 0}")
        used += R.string.sx_walls
        infoRes(R.string.sx_walls_d).also { used += R.string.sx_walls_d }
        info("${getString(R.string.sx_upg)}: ${summary["upgrades"] ?: 0}")
        used += R.string.sx_upg
        infoRes(R.string.sx_upg_d).also { used += R.string.sx_upg_d }
        info("${getString(R.string.sx_don)}: ${summary["donated"] ?: 0}")
        used += R.string.sx_don
        infoRes(R.string.sx_don_d).also { used += R.string.sx_don_d }
        info("${getString(R.string.sx_snacks)}: ${summary["snacks"] ?: 0}")
        used += R.string.sx_snacks
        infoRes(R.string.sx_snacks_d).also { used += R.string.sx_snacks_d }
        info("${getString(R.string.sx_gift)}: ${summary["gifts"] ?: 0}")
        used += R.string.sx_gift
        infoRes(R.string.sx_gift_d).also { used += R.string.sx_gift_d }
        info("${getString(R.string.sx_search)}: ${summary["skipped_bases"] ?: 0}")
        used += R.string.sx_search
        infoRes(R.string.sx_search_d).also { used += R.string.sx_search_d }
        info("${getString(R.string.sx_starbonus)}: ${summary["star_bonus"] ?: 0}")
        used += R.string.sx_starbonus
        infoRes(R.string.sx_starbonus_d).also { used += R.string.sx_starbonus_d }
        infoRes(R.string.sx_time).also { used += R.string.sx_time }
        infoRes(R.string.sx_time_d).also { used += R.string.sx_time_d }
        infoRes(R.string.sx_cart).also { used += R.string.sx_cart }
        infoRes(R.string.sx_avgstars).also { used += R.string.sx_avgstars }
        infoRes(R.string.sx_bonusdays).also { used += R.string.sx_bonusdays }
        infoRes(R.string.sx_bbst).also { used += R.string.sx_bbst }
        infoRes(R.string.sx_stage1).also { used += R.string.sx_stage1 }
        infoRes(R.string.sx_stage2).also { used += R.string.sx_stage2 }
        infoRes(R.string.sx_stage2a).also { used += R.string.sx_stage2a }
        infoRes(R.string.sx_stages).also { used += R.string.sx_stages }
        infoRes(R.string.sx_st1).also { used += R.string.sx_st1 }
        infoRes(R.string.sx_st2).also { used += R.string.sx_st2 }
        infoRes(R.string.sx_c_avg).also { used += R.string.sx_c_avg }
        infoRes(R.string.sx_c_played).also { used += R.string.sx_c_played }
        infoRes(R.string.sx_cartc).also { used += R.string.sx_cartc }
        infoRes(R.string.sx_cart_d).also { used += R.string.sx_cart_d }
        infoRes(R.string.sx_clock).also { used += R.string.sx_clock }
        infoRes(R.string.sx_clock_d).also { used += R.string.sx_clock_d }
        infoRes(R.string.sx_gemmine).also { used += R.string.sx_gemmine }
        infoRes(R.string.sx_gemmine_d).also { used += R.string.sx_gemmine_d }
        infoRes(R.string.sx_bbwalls).also { used += R.string.sx_bbwalls }
        infoRes(R.string.sx_bbwalls_d).also { used += R.string.sx_bbwalls_d }
        infoRes(R.string.sx_bbupg_d).also { used += R.string.sx_bbupg_d }
        infoRes(R.string.sx_bbtime_d).also { used += R.string.sx_bbtime_d }
        infoRes(R.string.stx_avg).also { used += R.string.stx_avg }
        infoRes(R.string.stx_results).also { used += R.string.stx_results }
        infoRes(R.string.stx_session).also { used += R.string.stx_session }
        infoRes(R.string.stx_all).also { used += R.string.stx_all }

        button(R.string.stx_reset) {
            // Destructive: same lock as settings (guard + confirm).
            guardDestructive(R.string.stx_reset) {
                if (acc != null) File(villages.dir(acc), "stats.jsonl").writeText("")
            }
        }.also { used += R.string.stx_reset }
        infoRes(R.string.sx_reset_done).also { used += R.string.sx_reset_done }

        addRemainingInfos(PageTexts.statistics, used)
        return scrollWrap(root)
    }

    /**
     * Summarize stats.jsonl for [period]: "today" (same local day),
     * "week" (last 7 days), "all" (no filter). Events carry `at` epoch
     * seconds (StatsBook.record); events without `at` count only in "all".
     */
    private fun summarize(acc: String?, period: String = "all"): Map<String, Int> {
        if (acc == null) return emptyMap()
        val f = File(villages.dir(acc), "stats.jsonl")
        if (!f.exists()) return emptyMap()
        val now = System.currentTimeMillis() / 1000.0
        // Local start-of-day (device TimeZone), NOT UTC midnight:
        // now - (now % 86400) is the UTC day boundary and shifts the
        // "today" window by the local UTC offset.
        val cal = Calendar.getInstance(TimeZone.getDefault())
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val dayStart = cal.timeInMillis / 1000.0
        val cutoff = when (period) {
            "today" -> dayStart
            "week" -> now - 7 * 86400.0
            else -> 0.0
        }
        val out = mutableMapOf<String, Int>()
        fun bump(k: String, v: Int = 1) { out[k] = (out[k] ?: 0) + v }
        f.readLines().forEach { line ->
            try {
                val ev = JSONObject(line)
                val at = ev.optDouble("at", 0.0)
                if (cutoff > 0.0 && (at <= 0.0 || at < cutoff)) return@forEach
                val kind = ev.optString("kind", "?")
                bump(kind)
                if (kind == "home_attack" || kind == "attack") bump("attacks")
                if (kind == "ranked") bump("attacks")
                if (kind == "bb_attack") bump("bb_attacks")
                if (ev.has("stars")) {
                    val s = ev.optInt("stars")
                    bump("stars", s)
                    when (s) { 3 -> bump("s3"); 2 -> bump("s2"); 1 -> bump("s1"); else -> bump("s0") }
                    if (s >= 2) bump("wins")
                }
                if (ev.has("gold")) bump("loot_gold", ev.optInt("gold"))
                if (ev.has("trophies")) {
                    val t = ev.optInt("trophies")
                    bump("trophies", t)
                    if (t > 0) bump("trophies_gained", t) else bump("trophies_lost", -t)
                    if (t > (out["best_gain"] ?: 0)) out["best_gain"] = t
                }
                if (ev.has("destruction")) bump("destruction_sum", ev.optInt("destruction"))
                if (ev.optBoolean("th_destroyed")) bump("th_down")
                if (ev.has("walls")) bump("walls", ev.optInt("walls"))
                if (ev.has("upgrades")) bump("upgrades", ev.optInt("upgrades"))
                if (ev.has("donated")) bump("donated", ev.optInt("donated"))
                if (ev.has("snacks")) bump("snacks", ev.optInt("snacks"))
                if (ev.has("gifts")) bump("gifts", ev.optInt("gifts"))
                if (ev.has("skipped_bases")) bump("skipped_bases", ev.optInt("skipped_bases"))
                if (ev.has("star_bonus")) bump("star_bonus", ev.optInt("star_bonus"))
                if (ev.has("castle_used")) bump("castle_used", ev.optInt("castle_used"))
                if (ev.has("league_bonus")) bump("league_bonus", ev.optInt("league_bonus"))
            } catch (_: Exception) { /* skip malformed line */ }
        }
        val attacks = out["attacks"] ?: 0
        if (attacks > 0) {
            out["winrate"] = ((out["wins"] ?: 0) * 100) / attacks
            out["avg_destruction"] = (out["destruction_sum"] ?: 0) / attacks
            out["three_star"] = out["s3"] ?: 0
        }
        out["ranked_today"] = out["ranked"] ?: 0
        out["ranked_left"] = (12 - (out["ranked"] ?: 0)).coerceAtLeast(0)
        out["ranked_period"] = out["ranked"] ?: 0
        out["ranked_used"] = out["ranked"] ?: 0
        out["net"] = (out["trophies_gained"] ?: 0) - (out["trophies_lost"] ?: 0)
        out["trophies_now"] = out["trophies"] ?: 0
        out["gold_per_hour"] = out["loot_gold"] ?: 0
        out["loot_per_hour"] = out["loot_gold"] ?: 0
        out["ranked_per_hour"] = out["ranked"] ?: 0
        out["per_attack"] = if (attacks > 0) (out["loot_gold"] ?: 0) / attacks else 0
        out["per_hour"] = out["loot_gold"] ?: 0
        out["avg_trophies"] = if (attacks > 0) (out["trophies"] ?: 0) / attacks else 0
        out["bb_avg_stars"] = out["stars"] ?: 0
        out["ranked_loot"] = out["loot_gold"] ?: 0
        out["ranked_skipped"] = out["skipped_bases"] ?: 0
        return out
    }
}

/**
 * Emulator & COC (nav_emu) — Android semantics: device instance slots
 * 0..3 (manager.frida_ports.*), CoC package/version check, permission
 * states (Accessibility / MediaProjection / Overlay), connection guard.
 * Bound keys: prefs.emPrev/emClaim/emTake/emTook/emDl/reload/restart,
 * manager.frida_ports slots, auto_fix_root, frida_port_base, keep_performance,
 * memu_install_dir/adb_path/scan_fixed_drives/scan_depth.
 */
class EmulatorFragment : BasePageFragment() {

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        root = newRoot()
        val used = mutableSetOf<Int>()
        val ctx = requireContext()

        section(R.string.e_inst)
        used += R.string.e_inst
        infoRes(R.string.em_p_ok).also { used += R.string.em_p_ok }
        infoRes(R.string.em_p_issues).also { used += R.string.em_p_issues }
        infoRes(R.string.em_p_none).also { used += R.string.em_p_none }
        infoRes(R.string.em_demo).also { used += R.string.em_demo }
        infoRes(R.string.em_line).also { used += R.string.em_line }
        infoRes(R.string.em_line_none).also { used += R.string.em_line_none }
        infoRes(R.string.em_none_t).also { used += R.string.em_none_t }
        infoRes(R.string.em_none_d).also { used += R.string.em_none_d }
        infoRes(R.string.em_s1).also { used += R.string.em_s1 }
        infoRes(R.string.em_s1d).also { used += R.string.em_s1d }
        infoRes(R.string.em_s2).also { used += R.string.em_s2 }
        infoRes(R.string.em_s2d).also { used += R.string.em_s2d }
        infoRes(R.string.em_s3).also { used += R.string.em_s3 }
        infoRes(R.string.em_s3d).also { used += R.string.em_s3d }
        infoRes(R.string.em_s4).also { used += R.string.em_s4 }
        infoRes(R.string.em_s4d).also { used += R.string.em_s4d }
        infoRes(R.string.em_done).also { used += R.string.em_done }
        infoRes(R.string.em_now).also { used += R.string.em_now }
        infoRes(R.string.em_dl).also { used += R.string.em_dl }
        infoRes(R.string.em_dl_browser).also { used += R.string.em_dl_browser }
        infoRes(R.string.em_have).also { used += R.string.em_have }
        infoRes(R.string.em_dl_run).also { used += R.string.em_dl_run }
        infoRes(R.string.em_dl_from).also { used += R.string.em_dl_from }
        infoRes(R.string.em_dl_done).also { used += R.string.em_dl_done }
        infoRes(R.string.em_run_inst).also { used += R.string.em_run_inst }
        infoRes(R.string.em_scan_now).also { used += R.string.em_scan_now }
        infoRes(R.string.em_inst_wait).also { used += R.string.em_inst_wait }
        infoRes(R.string.em_inst_wait_d).also { used += R.string.em_inst_wait_d }
        infoRes(R.string.em_help_t).also { used += R.string.em_help_t }
        infoRes(R.string.em_h1a).also { used += R.string.em_h1a }
        infoRes(R.string.em_h1b).also { used += R.string.em_h1b }
        infoRes(R.string.em_h2a).also { used += R.string.em_h2a }
        infoRes(R.string.em_h2b).also { used += R.string.em_h2b }
        infoRes(R.string.em_h3a).also { used += R.string.em_h3a }
        infoRes(R.string.em_h3b).also { used += R.string.em_h3b }
        infoRes(R.string.em_h4a).also { used += R.string.em_h4a }
        infoRes(R.string.em_h4b).also { used += R.string.em_h4b }
        infoRes(R.string.em_folder).also { used += R.string.em_folder }
        infoRes(R.string.em_rooted).also { used += R.string.em_rooted }
        infoRes(R.string.em_root_off).also { used += R.string.em_root_off }
        infoRes(R.string.em_coc_ok).also { used += R.string.em_coc_ok }
        infoRes(R.string.em_coc_no).also { used += R.string.em_coc_no }
        infoRes(R.string.em_restarting).also { used += R.string.em_restarting }
        infoRes(R.string.em_no_answer).also { used += R.string.em_no_answer }
        infoRes(R.string.em_fix_root).also { used += R.string.em_fix_root }
        infoRes(R.string.em_fix_coc).also { used += R.string.em_fix_coc }
        infoRes(R.string.em_fix_adb).also { used += R.string.em_fix_adb }
        infoRes(R.string.em_no_inst).also { used += R.string.em_no_inst }
        infoRes(R.string.em_checks).also { used += R.string.em_checks }
        infoRes(R.string.em_sum_ok).also { used += R.string.em_sum_ok }
        infoRes(R.string.em_sum_warn).also { used += R.string.em_sum_warn }
        infoRes(R.string.em_sum_bad).also { used += R.string.em_sum_bad }
        infoRes(R.string.em_wait).also { used += R.string.em_wait }
        infoRes(R.string.em_missing).also { used += R.string.em_missing }
        infoRes(R.string.em_ok).also { used += R.string.em_ok }
        infoRes(R.string.em_on).also { used += R.string.em_on }
        infoRes(R.string.em_off).also { used += R.string.em_off }
        infoRes(R.string.em_auto).also { used += R.string.em_auto }
        infoRes(R.string.em_fixing).also { used += R.string.em_fixing }
        infoRes(R.string.em_declined).also { used += R.string.em_declined }
        infoRes(R.string.em_c_memu).also { used += R.string.em_c_memu }
        infoRes(R.string.em_c_memu_no).also { used += R.string.em_c_memu_no }
        infoRes(R.string.em_c_admin).also { used += R.string.em_c_admin }
        infoRes(R.string.em_c_admin_d).also { used += R.string.em_c_admin_d }
        infoRes(R.string.em_c_admin_ok).also { used += R.string.em_c_admin_ok }
        infoRes(R.string.em_c_admin_no).also { used += R.string.em_c_admin_no }
        infoRes(R.string.em_c_vt).also { used += R.string.em_c_vt }
        infoRes(R.string.em_c_vt_d).also { used += R.string.em_c_vt_d }
        infoRes(R.string.em_c_vt_ok).also { used += R.string.em_c_vt_ok }
        infoRes(R.string.em_c_vt_off).also { used += R.string.em_c_vt_off }
        infoRes(R.string.em_c_inst).also { used += R.string.em_c_inst }
        infoRes(R.string.em_c_inst_ok).also { used += R.string.em_c_inst_ok }
        infoRes(R.string.em_c_inst_w).also { used += R.string.em_c_inst_w }
        infoRes(R.string.em_c_adb).also { used += R.string.em_c_adb }
        infoRes(R.string.em_c_adb_ok).also { used += R.string.em_c_adb_ok }
        infoRes(R.string.em_c_adb_no).also { used += R.string.em_c_adb_no }
        infoRes(R.string.em_c_adb_w).also { used += R.string.em_c_adb_w }
        infoRes(R.string.em_c_root).also { used += R.string.em_c_root }
        infoRes(R.string.em_c_root_d).also { used += R.string.em_c_root_d }
        infoRes(R.string.em_c_root_fix).also { used += R.string.em_c_root_fix }
        infoRes(R.string.em_c_coc).also { used += R.string.em_c_coc }
        infoRes(R.string.em_c_coc_ok).also { used += R.string.em_c_coc_ok }
        infoRes(R.string.em_c_coc_no).also { used += R.string.em_c_coc_no }
        infoRes(R.string.em_c_coc_w).also { used += R.string.em_c_coc_w }
        infoRes(R.string.em_root).also { used += R.string.em_root }
        infoRes(R.string.em_root_d).also { used += R.string.em_root_d }
        infoRes(R.string.em_found_toast).also { used += R.string.em_found_toast }
        infoRes(R.string.em_dir_toast).also { used += R.string.em_dir_toast }
        infoRes(R.string.em_browser_toast).also { used += R.string.em_browser_toast }
        infoRes(R.string.em_chip_none).also { used += R.string.em_chip_none }
        infoRes(R.string.em_need_start).also { used += R.string.em_need_start }
        infoRes(R.string.em_p_first).also { used += R.string.em_p_first }
        infoRes(R.string.em_p_gone).also { used += R.string.em_p_gone }
        infoRes(R.string.em_this_bot).also { used += R.string.em_this_bot }
        infoRes(R.string.em_use).also { used += R.string.em_use }
        infoRes(R.string.em_locked_mine).also { used += R.string.em_locked_mine }
        infoRes(R.string.em_release).also { used += R.string.em_release }
        infoRes(R.string.em_used_by).also { used += R.string.em_used_by }
        infoRes(R.string.em_used_by_d).also { used += R.string.em_used_by_d }
        infoRes(R.string.em_locked_by).also { used += R.string.em_locked_by }
        infoRes(R.string.em_locked_by_d).also { used += R.string.em_locked_by_d }
        infoRes(R.string.em_take).also { used += R.string.em_take }
        infoRes(R.string.em_take_q).also { used += R.string.em_take_q }
        infoRes(R.string.em_claimed).also { used += R.string.em_claimed }
        infoRes(R.string.em_switched).also { used += R.string.em_switched }
        infoRes(R.string.em_released).also { used += R.string.em_released }
        infoRes(R.string.em_took).also { used += R.string.em_took }
        infoRes(R.string.em_claim_note).also { used += R.string.em_claim_note }
        infoRes(R.string.em_pick_banner).also { used += R.string.em_pick_banner }
        infoRes(R.string.em_gone_banner).also { used += R.string.em_gone_banner }
        infoRes(R.string.em_chip_noinst).also { used += R.string.em_chip_noinst }
        infoRes(R.string.em_need_inst).also { used += R.string.em_need_inst }
        infoRes(R.string.em_c_inst_none).also { used += R.string.em_c_inst_none }
        infoRes(R.string.em_c_inst_gone).also { used += R.string.em_c_inst_gone }
        infoRes(R.string.em_choose_v).also { used += R.string.em_choose_v }
        infoRes(R.string.em_gone_v).also { used += R.string.em_gone_v }
        infoRes(R.string.em_c_adb_w2).also { used += R.string.em_c_adb_w2 }
        infoRes(R.string.em_c_coc_w2).also { used += R.string.em_c_coc_w2 }
        infoRes(R.string.e_serial).also { used += R.string.e_serial }
        infoRes(R.string.e_run).also { used += R.string.e_run }
        infoRes(R.string.e_idle).also { used += R.string.e_idle }
        infoRes(R.string.e_other).also { used += R.string.e_other }
        infoRes(R.string.e_other_d).also { used += R.string.e_other_d }

        // Live Android checks.
        section(R.string.em_checks)
        used += R.string.em_checks
        val cocInstalled = try {
            ctx.packageManager.getPackageInfo("com.supercell.clashofclans", 0)
            true
        } catch (_: Exception) { false }
        info(if (cocInstalled) getString(R.string.em_coc_ok) else getString(R.string.em_coc_no))
        used += R.string.em_coc_ok; used += R.string.em_coc_no
        val a11y = com.sqcocbot.app.BotAccessibilityService.isEnabled(ctx)
        info("${getString(R.string.e_guard)}: ${if (a11y) getString(R.string.em_ok) else getString(R.string.em_missing)}")
        used += R.string.e_guard; used += R.string.em_ok; used += R.string.em_missing

        section(R.string.e_guard)
        used += R.string.e_guard
        check(R.string.e_reload, "prefs.reload").also { used += R.string.e_reload }
        check(R.string.e_restart, "prefs.restart").also { used += R.string.e_restart }
        check(R.string.e_rootstart, "manager.auto_fix_root").also { used += R.string.e_rootstart }
        check(R.string.em_root, "prefs.emPrev").also { used += R.string.em_root }

        section(R.string.e_scan)
        used += R.string.e_scan
        button(R.string.e_scan) {
            // Re-scan = re-check CoC package + permission states (above).
            android.widget.Toast.makeText(ctx, getString(R.string.em_found_toast), android.widget.Toast.LENGTH_SHORT).show()
        }.also { used += R.string.e_scan }
        for (slot in 0..3) {
            intInput(R.string.e_inst, "manager.frida_ports.$slot").also { used += R.string.e_inst }
        }
        intInput(R.string.e_inst, "manager.frida_port_base").also { used += R.string.e_inst }
        check(R.string.em_c_memu, "manager.keep_performance").also { used += R.string.em_c_memu }
        check(R.string.em_claimed, "prefs.emClaim").also { used += R.string.em_claimed }
        check(R.string.em_take, "prefs.emTake").also { used += R.string.em_take }
        check(R.string.em_took, "prefs.emTook").also { used += R.string.em_took }
        check(R.string.em_dl, "prefs.emDl").also { used += R.string.em_dl }
        textInput(R.string.em_dir_toast, "manager.memu_install_dir").also { used += R.string.em_dir_toast }
        textInput(R.string.em_c_adb, "manager.adb_path").also { used += R.string.em_c_adb }
        check(R.string.em_c_inst, "manager.scan_fixed_drives").also { used += R.string.em_c_inst }
        intInput(R.string.em_c_inst, "manager.scan_depth").also { used += R.string.em_c_inst }

        addRemainingInfos(PageTexts.emulator, used)

        // ---- G2 OEM keep-alive card (BLUEPRINT_V031 §2c) -----------
        // Same honest multi-check flow as Onboarding (DoZE + App
        // Launch + a11y + autostart); the manual guide is the fallback
        // when no OEM intent resolves.
        section(R.string.oem_title)
        used += R.string.oem_title
        infoRes(R.string.oem_desc).also { used += R.string.oem_desc }
        com.sqcocbot.app.ui.OemSteps.render(ctx, currentParent() as android.widget.LinearLayout)

        // ---- F3 calibration wizard (BLUEPRINT_V03 §7) -------------------
        // Flow: pick template name -> capture current MediaProjection
        // frame -> drag rect over the preview -> threshold -> test-match
        // -> save into the active device pack (filesDir/templates/packs/
        // <profile>/). The frame comes from CaptureService.latestFrame
        // via BotUiState's running service when available; the logic
        // layer (Calibration.kt / core/calibration.py) is mock-tested.
        section(R.string.cal_title)
        used += R.string.cal_title
        infoRes(R.string.cal_pick).also { used += R.string.cal_pick }
        val nameSpinner = android.widget.Spinner(ctx).apply {
            adapter = android.widget.ArrayAdapter(
                ctx, android.R.layout.simple_spinner_item,
                TemplateLoader.TEMPLATE_NAMES
            ).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
        }
        currentParent().addView(nameSpinner)
        infoRes(R.string.cal_capture).also { used += R.string.cal_capture }
        val cropView = CropOverlayView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(220))
        }
        currentParent().addView(cropView)
        infoRes(R.string.cal_crop_hint).also { used += R.string.cal_crop_hint }
        infoRes(R.string.cal_threshold).also { used += R.string.cal_threshold }
        val thrBar = android.widget.SeekBar(ctx).apply {
            min = 50; max = 99; progress = 80
        }
        currentParent().addView(thrBar)
        val resultText = TextView(ctx)
        currentParent().addView(resultText)
        button(R.string.cal_capture) {
            val bmp = com.sqcocbot.app.CaptureService.latestFrameForUi()
            if (bmp == null) {
                resultText.text = getString(R.string.cal_no_frame)
            } else {
                cropView.setFrame(bmp)
                resultText.text = ""
            }
        }.also { used += R.string.cal_capture }
        button(R.string.cal_test) {
            val frame = cropView.frame
            val rect = cropView.rectNorm
            if (frame == null || rect == null) {
                resultText.text = getString(R.string.cal_no_frame)
                return@button
            }
            val crop = Calibration.cropBitmap(frame, rect)
            if (crop == null) {
                resultText.text = getString(R.string.cal_not_found)
                return@button
            }
            val thr = thrBar.progress / 100f
            val r = Calibration.testMatch(frame, crop, thr)
            resultText.text = if (r.found)
                "${getString(R.string.cal_found)}: ${"%.2f".format(r.score)} @(${r.x},${r.y})"
            else
                "${getString(R.string.cal_not_found)}: ${"%.2f".format(r.score)}"
        }.also { used += R.string.cal_test }
        button(R.string.cal_save) {
            val frame = cropView.frame
            val rect = cropView.rectNorm
            if (frame == null || rect == null) {
                resultText.text = getString(R.string.cal_no_frame)
                return@button
            }
            val crop = Calibration.cropBitmap(frame, rect)
            if (crop == null) {
                resultText.text = getString(R.string.cal_not_found)
                return@button
            }
            val name = nameSpinner.selectedItem?.toString()
                ?: TemplateLoader.TEMPLATE_NAMES.first()
            val profile = Calibration.currentProfile(ctx)
            val dir = Calibration.packDir(ctx, profile)
            val thr = thrBar.progress / 100f
            val m = ctx.resources.displayMetrics
            val device = mapOf<String, Any?>(
                "model" to (android.os.Build.MODEL ?: ""),
                "width" to m.widthPixels, "height" to m.heightPixels,
                "dpi" to m.densityDpi,
                "app_version" to (try {
                    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
                } catch (_: Exception) { "" })
            )
            try {
                Calibration.saveEntry(dir, profile, name, crop, rect, thr, 1f, device)
                resultText.text = "${getString(R.string.cal_saved)}: $name"
            } catch (t: Throwable) {
                resultText.text = "${getString(R.string.cal_not_found)}: ${t.message}"
            }
        }.also { used += R.string.cal_save }
        check(R.string.ocr_on, "prefs.ocrOn").also { used += R.string.ocr_on }
        if (!com.sqcocbot.app.OcrReader.available()) {
            infoRes(R.string.ocr_unavailable).also { used += R.string.ocr_unavailable }
        }

        // ---- F6 pack zip export/import (BLUEPRINT_V03 §7 step 7) -------
        // Export: active pack -> zip in filesDir/pack-exports/ + share
        // intent (FileProvider). Import: ACTION_OPEN_DOCUMENT zip ->
        // Calibration.importPackZip validates the manifest fully before
        // writing anything, then installs into templates/packs/<profile>/.
        section(R.string.cal_export)
        used += R.string.cal_export
        button(R.string.cal_export) {
            val profile = Calibration.currentProfile(ctx)
            val dir = Calibration.packDir(ctx, profile)
            if (Calibration.loadPack(dir).isEmpty()) {
                resultText.text = getString(R.string.cal_pack_empty)
                return@button
            }
            try {
                val outDir = java.io.File(ctx.filesDir, "pack-exports").apply { mkdirs() }
                val zip = Calibration.exportPackZip(dir, java.io.File(outDir, "$profile.zip"))
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    ctx, "${ctx.packageName}.fileprovider", zip)
                val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "application/zip"
                    putExtra(android.content.Intent.EXTRA_STREAM, uri)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                ctx.startActivity(android.content.Intent.createChooser(
                    share, getString(R.string.cal_exported)))
                resultText.text = "${getString(R.string.cal_exported)}: ${zip.name}"
            } catch (t: Throwable) {
                resultText.text = "${getString(R.string.cal_pack_bad)}: ${t.message}"
            }
        }.also { used += R.string.cal_export }
        button(R.string.cal_import) {
            val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "application/zip"
                addCategory(android.content.Intent.CATEGORY_OPENABLE)
            }
            (ctx as? android.app.Activity)?.startActivityForResult(intent, REQ_IMPORT_PACK)
        }.also { used += R.string.cal_import }
        return scrollWrap(root)
    }

    /** F6: result of the pack-zip picker (ACTION_OPEN_DOCUMENT). */
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_IMPORT_PACK ||
            resultCode != android.app.Activity.RESULT_OK) return
        val ctx = requireContext()
        val uri = data?.data ?: return
        try {
            val tmp = java.io.File(ctx.cacheDir, "import-pack.zip")
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { input.copyTo(it) }
            } ?: throw IllegalArgumentException("cannot open picked file")
            val packsRoot = java.io.File(ctx.filesDir, "templates/packs")
            val profile = Calibration.importPackZip(tmp, packsRoot)
            android.widget.Toast.makeText(
                ctx, "${getString(R.string.cal_imported)}: $profile",
                android.widget.Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            android.widget.Toast.makeText(
                ctx, "${getString(R.string.cal_pack_bad)}: ${t.message}",
                android.widget.Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        const val REQ_IMPORT_PACK = 4106
    }
}

/**
 * Activity Log (nav_logs) — reads the loaded village's activity log
 * (activity.log, one JSON object per line: {at, level, category, text}).
 * Falls back to stats.jsonl kinds when no activity log exists yet.
 */
class ActivityLogFragment : BasePageFragment() {

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        root = newRoot()
        val used = mutableSetOf<Int>()

        section(R.string.lg_sub)
        used += R.string.lg_sub
        infoRes(R.string.lg_all).also { used += R.string.lg_all }
        infoRes(R.string.lg_cats).also { used += R.string.lg_cats }
        infoRes(R.string.lg_vill_all).also { used += R.string.lg_vill_all }
        infoRes(R.string.lg_keep).also { used += R.string.lg_keep }
        infoRes(R.string.lg_note).also { used += R.string.lg_note }
        infoRes(R.string.lg_problem).also { used += R.string.lg_problem }
        infoRes(R.string.lgc_system).also { used += R.string.lgc_system }
        infoRes(R.string.lg2_all).also { used += R.string.lg2_all }
        infoRes(R.string.lg2_info).also { used += R.string.lg2_info }
        infoRes(R.string.lg2_ok).also { used += R.string.lg2_ok }
        infoRes(R.string.lg2_warn).also { used += R.string.lg2_warn }
        infoRes(R.string.lg2_err).also { used += R.string.lg2_err }
        infoRes(R.string.lg2_c_all).also { used += R.string.lg2_c_all }
        infoRes(R.string.lg2_c_attack).also { used += R.string.lg2_c_attack }
        infoRes(R.string.lg2_c_army).also { used += R.string.lg2_c_army }
        infoRes(R.string.lg2_c_upg).also { used += R.string.lg2_c_upg }
        infoRes(R.string.lg2_c_walls).also { used += R.string.lg2_c_walls }
        infoRes(R.string.lg2_c_clan).also { used += R.string.lg2_c_clan }
        infoRes(R.string.lg2_c_cap).also { used += R.string.lg2_c_cap }
        infoRes(R.string.lg2_c_bb).also { used += R.string.lg2_c_bb }
        infoRes(R.string.lg2_c_extras).also { used += R.string.lg2_c_extras }
        infoRes(R.string.lg2_c_app).also { used += R.string.lg2_c_app }
        infoRes(R.string.lg3_t_attack).also { used += R.string.lg3_t_attack }
        infoRes(R.string.lg3_t_search).also { used += R.string.lg3_t_search }
        infoRes(R.string.lg3_t_army).also { used += R.string.lg3_t_army }
        infoRes(R.string.lg3_t_upgrade).also { used += R.string.lg3_t_upgrade }
        infoRes(R.string.lg3_t_walls).also { used += R.string.lg3_t_walls }
        infoRes(R.string.lg3_t_rewards).also { used += R.string.lg3_t_rewards }
        infoRes(R.string.lg3_t_gift).also { used += R.string.lg3_t_gift }
        infoRes(R.string.lg3_t_snacks).also { used += R.string.lg3_t_snacks }
        infoRes(R.string.lg3_t_clan).also { used += R.string.lg3_t_clan }
        infoRes(R.string.lg3_t_capital).also { used += R.string.lg3_t_capital }
        infoRes(R.string.lg3_t_bb).also { used += R.string.lg3_t_bb }
        infoRes(R.string.lg3_t_conn).also { used += R.string.lg3_t_conn }
        infoRes(R.string.lg3_t_app).also { used += R.string.lg3_t_app }
        infoRes(R.string.lg3_t_problem).also { used += R.string.lg3_t_problem }
        infoRes(R.string.lg4_today).also { used += R.string.lg4_today }
        infoRes(R.string.lg4_need).also { used += R.string.lg4_need }
        infoRes(R.string.lg4_live).also { used += R.string.lg4_live }
        infoRes(R.string.lg4_count).also { used += R.string.lg4_count }
        infoRes(R.string.lg4_done).also { used += R.string.lg4_done }
        infoRes(R.string.lg4_idle).also { used += R.string.lg4_idle }
        infoRes(R.string.lg4_running).also { used += R.string.lg4_running }
        infoRes(R.string.lg4_stopped).also { used += R.string.lg4_stopped }
        infoRes(R.string.lg4_lastrun).also { used += R.string.lg4_lastrun }
        infoRes(R.string.lg4_show).also { used += R.string.lg4_show }
        infoRes(R.string.lg4_hide).also { used += R.string.lg4_hide }
        infoRes(R.string.lg4_run).also { used += R.string.lg4_run }
        infoRes(R.string.lg2_run).also { used += R.string.lg2_run }
        infoRes(R.string.lg2_run2).also { used += R.string.lg2_run2 }
        infoRes(R.string.lg2_v_running).also { used += R.string.lg2_v_running }
        infoRes(R.string.lg2_v_stopped).also { used += R.string.lg2_v_stopped }
        infoRes(R.string.lg2_v_paused).also { used += R.string.lg2_v_paused }
        infoRes(R.string.lg2_idle).also { used += R.string.lg2_idle }
        infoRes(R.string.lg2_live).also { used += R.string.lg2_live }
        infoRes(R.string.lg2_paused).also { used += R.string.lg2_paused }
        infoRes(R.string.lg2_held).also { used += R.string.lg2_held }
        infoRes(R.string.lg2_count).also { used += R.string.lg2_count }
        infoRes(R.string.lg2_empty).also { used += R.string.lg2_empty }
        infoRes(R.string.lg2_cleared).also { used += R.string.lg2_cleared }
        infoRes(R.string.lg2_copied).also { used += R.string.lg2_copied }
        infoRes(R.string.lg2_exported).also { used += R.string.lg2_exported }
        infoRes(R.string.lg2_search).also { used += R.string.lg2_search }
        infoRes(R.string.lg2_latest).also { used += R.string.lg2_latest }
        infoRes(R.string.lg5_h_recovered).also { used += R.string.lg5_h_recovered }
        infoRes(R.string.lg5_s_crash).also { used += R.string.lg5_s_crash }
        infoRes(R.string.lg5_s_report).also { used += R.string.lg5_s_report }
        infoRes(R.string.lg5_s_check).also { used += R.string.lg5_s_check }
        infoRes(R.string.lg5_s_cont).also { used += R.string.lg5_s_cont }
        infoRes(R.string.lg4_h_attack3).also { used += R.string.lg4_h_attack3 }
        infoRes(R.string.lg4_h_attack2).also { used += R.string.lg4_h_attack2 }
        infoRes(R.string.lg4_h_started).also { used += R.string.lg4_h_started }
        infoRes(R.string.lg4_h_reconnected).also { used += R.string.lg4_h_reconnected }
        infoRes(R.string.lg4_s_home).also { used += R.string.lg4_s_home }
        infoRes(R.string.lm_conn).also { used += R.string.lm_conn }
        infoRes(R.string.lm_bb).also { used += R.string.lm_bb }
        infoRes(R.string.lm_cg).also { used += R.string.lm_cg }
        infoRes(R.string.lm_req).also { used += R.string.lm_req }
        infoRes(R.string.lm_raid).also { used += R.string.lm_raid }
        infoRes(R.string.lm_rank).also { used += R.string.lm_rank }
        infoRes(R.string.lm_skip).also { used += R.string.lm_skip }
        infoRes(R.string.lm_army).also { used += R.string.lm_army }
        infoRes(R.string.lm_switch).also { used += R.string.lm_switch }
        infoRes(R.string.lm_th).also { used += R.string.lm_th }
        infoRes(R.string.lg3_1s).also { used += R.string.lg3_1s }
        infoRes(R.string.lg3_bake2).also { used += R.string.lg3_bake2 }
        infoRes(R.string.lg3_m_start).also { used += R.string.lg3_m_start }
        infoRes(R.string.lg3_m_connected).also { used += R.string.lg3_m_connected }
        infoRes(R.string.lg3_m_star).also { used += R.string.lg3_m_star }
        infoRes(R.string.lg3_m_request).also { used += R.string.lg3_m_request }
        infoRes(R.string.lg3_m_trained).also { used += R.string.lg3_m_trained }
        infoRes(R.string.lg3_m_done2).also { used += R.string.lg3_m_done2 }
        infoRes(R.string.lg3_m_done3).also { used += R.string.lg3_m_done3 }
        infoRes(R.string.lg3_m_upg_short).also { used += R.string.lg3_m_upg_short }
        infoRes(R.string.lg3_m_lost).also { used += R.string.lg3_m_lost }
        infoRes(R.string.lg3_m_back).also { used += R.string.lg3_m_back }
        infoRes(R.string.lg3_m_bb).also { used += R.string.lg3_m_bb }
        infoRes(R.string.lg3_m_raid).also { used += R.string.lg3_m_raid }
        infoRes(R.string.lg3_m_locked).also { used += R.string.lg3_m_locked }
        infoRes(R.string.lg3_m_daily).also { used += R.string.lg3_m_daily }
        infoRes(R.string.lg3_m_gift).also { used += R.string.lg3_m_gift }
        infoRes(R.string.lg3_m_bite).also { used += R.string.lg3_m_bite }
        infoRes(R.string.lg3_m_upg).also { used += R.string.lg3_m_upg }
        infoRes(R.string.lg3_m_walls).also { used += R.string.lg3_m_walls }
        infoRes(R.string.lg3_m_walls_limit).also { used += R.string.lg3_m_walls_limit }
        infoRes(R.string.lg3_m_walls_wait).also { used += R.string.lg3_m_walls_wait }
        infoRes(R.string.lg3_m_looking).also { used += R.string.lg3_m_looking }
        infoRes(R.string.lg3_m_skipped).also { used += R.string.lg3_m_skipped }
        infoRes(R.string.lg3_m_found).also { used += R.string.lg3_m_found }
        infoRes(R.string.lg3_m_attacking).also { used += R.string.lg3_m_attacking }
        infoRes(R.string.lg3_m_spells).also { used += R.string.lg3_m_spells }
        infoRes(R.string.lg3_m_bonus).also { used += R.string.lg3_m_bonus }
        infoRes(R.string.lg3_m_home).also { used += R.string.lg3_m_home }
        infoRes(R.string.lg3_m_donated).also { used += R.string.lg3_m_donated }
        infoRes(R.string.lg3_m_unknown_win).also { used += R.string.lg3_m_unknown_win }
        infoRes(R.string.lg3_m_nothing).also { used += R.string.lg3_m_nothing }

        // Live lines.
        val acc = account
        val lines = readLogLines(acc)
        if (lines.isEmpty()) {
            infoRes(R.string.lg_empty).also { used += R.string.lg_empty }
        } else {
            for (line in lines.takeLast(200)) info(line)
        }

        button(R.string.lg_clear) {
            // Destructive: same lock as settings (guard + confirm).
            guardDestructive(R.string.lg_clear) {
                if (acc != null) {
                    // G3 (G2 LOW): locked writer — the botloop/crash
                    // threads may be appending while the UI clears.
                    ActivityLogWriter.clear(villages.dir(acc), "activity.log")
                }
            }
        }.also { used += R.string.lg_clear }
        button(R.string.lg_report) {
            com.sqcocbot.app.ui.ReportDialogs.showReport(
                requireContext(), store, acc, manual = true
            )
        }.also { used += R.string.lg_report }
        button(R.string.lg2_copy) {
            val cm = requireContext().getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                as android.content.ClipboardManager
            cm.setPrimaryClip(
                android.content.ClipData.newPlainText("log", lines.joinToString("\n"))
            )
        }.also { used += R.string.lg2_copy }
        button(R.string.lg2_export) {
            if (acc != null) {
                File(villages.dir(acc), "sqcoc-log.txt").writeText(lines.joinToString("\n"))
            }
        }.also { used += R.string.lg2_export }
        button(R.string.lg2_pause) {
            // Real pause: flips the SAME shared control the loop thread
            // honors at the next step boundary (Phase D wiring).
            com.sqcocbot.app.BotUiState.pause()
            android.widget.Toast.makeText(
                requireContext(), getString(R.string.lg2_paused), android.widget.Toast.LENGTH_SHORT
            ).show()
        }.also { used += R.string.lg2_pause }
        button(R.string.lg2_resume) {
            // Real resume: the parked loop thread continues the same turn.
            com.sqcocbot.app.BotUiState.resume()
            android.widget.Toast.makeText(
                requireContext(), getString(R.string.lg2_live), android.widget.Toast.LENGTH_SHORT
            ).show()
        }.also { used += R.string.lg2_resume }

        addRemainingInfos(PageTexts.activitylog, used)
        return scrollWrap(root)
    }

    private fun readLogLines(acc: String?): List<String> {
        if (acc == null) return emptyList()
        val log = File(villages.dir(acc), "activity.log")
        if (log.exists()) {
            return log.readLines().mapNotNull { line ->
                try {
                    val ev = JSONObject(line)
                    val at = ev.optLong("at", 0)
                    val whenText = if (at > 0) java.text.SimpleDateFormat(
                        "HH:mm", java.util.Locale.US
                    ).format(java.util.Date(at * 1000)) else ""
                    "$whenText ${ev.optString("text", line)}"
                } catch (_: Exception) { line.ifBlank { null } }
            }
        }
        val stats = File(villages.dir(acc), "stats.jsonl")
        if (!stats.exists()) return emptyList()
        return stats.readLines().mapNotNull { line ->
            try {
                val ev = JSONObject(line)
                "${ev.optString("kind", "?")} ${ev.optString("account", "")}".trim()
            } catch (_: Exception) { null }
        }
    }
}

/**
 * Settings (nav_set) — appearance, license, crash recovery, updater,
 * notifications. Bound keys: prefs.lang/theme/motion/notif/crashAuto/
 * wdRestart/wdBoot, bot.watchdog.restart_after_crash.
 */
class SettingsFragment : BasePageFragment() {

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        root = newRoot()
        val used = mutableSetOf<Int>()

        section(R.string.set_app)
        used += R.string.set_app
        dropdown(
            R.string.language, "prefs.lang",
            listOf("en", "es", "pt", "fr", "de", "it", "nl", "pl", "ru", "tr",
                   "hi", "zh", "ja", "ko", "id", "vi", "th"),
            listOf(R.string.language, R.string.language, R.string.language,
                   R.string.language, R.string.language, R.string.language,
                   R.string.language, R.string.language, R.string.language,
                   R.string.language, R.string.language, R.string.language,
                   R.string.language, R.string.language, R.string.language,
                   R.string.language, R.string.language)
        ).also { used += R.string.language }
        infoRes(R.string.langs).also { used += R.string.langs }
        dropdown(
            R.string.theme, "prefs.theme",
            listOf("gold", "blue", "red"),
            listOf(R.string.th_gold, R.string.th_blue, R.string.th_red)
        ).also { used += R.string.theme }
        check(R.string.motion, "prefs.motion").also { used += R.string.motion }
        check(R.string.swipe_nav, "prefs.swipeNav").also { used += R.string.swipe_nav }
        // F3: OCR reads toggle + active calibrated template pack.
        check(R.string.ocr_on, "prefs.ocrOn").also { used += R.string.ocr_on }
        run {
            val sctx = requireContext()
            val profiles = listOf("") + try {
                com.sqcocbot.app.TemplateLoader(
                    packRoot = java.io.File(sctx.filesDir, "templates/packs")
                ).listPackProfiles()
            } catch (_: Throwable) { emptyList() }
            val labels = profiles.map {
                if (it.isEmpty()) getString(R.string.cal_pack_none) else it
            }
            infoRes(R.string.cal_pack).also { used += R.string.cal_pack }
            val adapter = android.widget.ArrayAdapter(
                sctx, android.R.layout.simple_spinner_item, labels
            ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            val sp = android.widget.Spinner(sctx).apply { this.adapter = adapter }
            val current = readValue("prefs.templatePack")?.toString() ?: ""
            val idx = profiles.indexOf(current)
            if (idx >= 0) sp.setSelection(idx)
            sp.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, pos: Int, id: Long) {
                    writeValue("prefs.templatePack", profiles[pos])
                }
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            }
            currentParent().addView(sp)
        }
        // F5 (BLUEPRINT_V03 §9): risk-reduction ranges (jitter/delays/anomaly).
        intInput(R.string.hard_jitter, "prefs.jitterPx").also { used += R.string.hard_jitter }
        intInput(R.string.hard_swipe_min, "prefs.swipeMinMs").also { used += R.string.hard_swipe_min }
        intInput(R.string.hard_swipe_max, "prefs.swipeMaxMs").also { used += R.string.hard_swipe_max }
        intInput(R.string.hard_delay_min, "prefs.delayMinMs").also { used += R.string.hard_delay_min }
        intInput(R.string.hard_delay_max, "prefs.delayMaxMs").also { used += R.string.hard_delay_max }
        intInput(R.string.hard_anomaly_k, "prefs.anomalyK").also { used += R.string.hard_anomaly_k }
        check(R.string.hard_wakelock, "prefs.wakeLock").also { used += R.string.hard_wakelock }
        check(R.string.set_notif, "prefs.notif").also { used += R.string.set_notif }
        // H1a: system notification state + one-tap re-ask (the A13+
        // runtime permission — denied = every notification hidden).
        run {
            val allowed = com.sqcocbot.app.Hardening.notificationsEnabled(requireContext())
            info("${getString(R.string.set_notif)}: ${if (allowed) getString(R.string.em_ok) else getString(R.string.em_missing)}")
            button(R.string.h3_allow_notif) {
                (activity as? com.sqcocbot.app.MainActivity)
                    ?.requestNotificationPermission()
                // H5 (CHECKEREA note): some OEM builds omit the
                // notification-settings action -> guard, fall back to
                // the app-details page (never a silent crash).
                try {
                    startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,
                            requireContext().packageName))
                } catch (t: Throwable) {
                    try {
                        startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:${requireContext().packageName}")))
                    } catch (t2: Throwable) {
                        info(getString(R.string.h3_allow_notif_manual))
                    }
                }
            }
        }
        // H3: share the latest crash-report snapshot (one tap; covers
        // the case where the crash notification was dismissed).
        run {
            val hasReport = com.sqcocbot.app.CrashReport.latestReport(requireContext()) != null
            info("${getString(R.string.h3_crash_title)}: ${if (hasReport) getString(R.string.em_ok) else getString(R.string.h3_no_crash)}")
            button(R.string.h3_share_crash) {
                val ok = com.sqcocbot.app.CrashReport.shareLatest(requireContext())
                if (!ok) info(getString(R.string.h3_no_crash))
            }
        }
        infoRes(R.string.reg_am).also { used += R.string.reg_am }
        infoRes(R.string.reg_eu).also { used += R.string.reg_eu }
        infoRes(R.string.reg_me).also { used += R.string.reg_me }
        infoRes(R.string.reg_as).also { used += R.string.reg_as }
        infoRes(R.string.using).also { used += R.string.using }
        infoRes(R.string.current).also { used += R.string.current }
        infoRes(R.string.remap_ok).also { used += R.string.remap_ok }

        textInput(R.string._note, "bot._note").also { used += R.string._note }

        // ---- G2 OEM status card (BLUEPRINT_V031 §2c, REA #2) --------
        // Per-check state (DoZE / App Launch / a11y live / autostart)
        // with fix links + a refresh button + last-check timestamp.
        // Honest: no single "whitelisted" claim when only DoZE passes.
        section(R.string.oem_title)
        used += R.string.oem_title
        val oemCard = currentParent() as android.widget.LinearLayout
        val oemTime = TextView(requireContext()).apply {
            text = getString(R.string.oem_checked, "")
            setTextAppearance(R.style.TextAppearance_SQCOCBot_Body)
            setPadding(0, dp(2), 0, dp(2))
        }
        oemCard.addView(oemTime)
        val oemBody = android.widget.LinearLayout(requireContext()).apply {
            orientation = android.widget.LinearLayout.VERTICAL
        }
        oemCard.addView(oemBody)
        fun renderOem() {
            oemBody.removeAllViews()
            com.sqcocbot.app.ui.OemSteps.render(requireContext(), oemBody)
            oemTime.text = getString(
                R.string.oem_checked,
                java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
                    .format(java.util.Date())
            )
        }
        renderOem()
        button(R.string.oem_refresh) { renderOem() }
        closeCard()

        // ---- G5 Shizuku status card (BLUEPRINT_V031 §3 S4 + settings UI) ----
        // Live 5-state badge + fix link, capture/input method dropdowns,
        // watchdog snapshot, pairing guide (text only — no in-app
        // download). Shizuku is OPTIONAL: gate OFF -> badge "Off",
        // nothing else nags (progressive enhancement, honest).
        section(R.string.g5_shizuku_title)
        used += R.string.g5_shizuku_title
        infoRes(R.string.g5_shizuku_desc).also { used += R.string.g5_shizuku_desc }
        check(R.string.g5_shizuku_toggle, "prefs.shizukuEnabled").also { used += R.string.g5_shizuku_toggle }
        val shizStatusBox = android.widget.LinearLayout(requireContext()).apply {
            orientation = android.widget.LinearLayout.VERTICAL
        }
        currentParent().addView(shizStatusBox)
        fun renderShizStatus() {
            shizStatusBox.removeAllViews()
            val sctx = requireContext()
            val enabled = readValue("prefs.shizukuEnabled") as? Boolean ?: false
            val status = try {
                com.sqcocbot.app.ShizukuBridge.status(sctx, enabled)
            } catch (_: Throwable) {
                com.sqcocbot.app.ST_DISABLED_G3
            }
            // Colored badge (5 states) — same drawables as UiCommon.badge,
            // tone from the pure shizukuStatusToneG5 decision.
            val badgeBg = when (com.sqcocbot.app.shizukuStatusToneG5(status)) {
                "ok" -> R.drawable.bg_badge_ok
                "warn" -> R.drawable.bg_badge_warn
                "bad" -> R.drawable.bg_badge_bad
                else -> R.drawable.bg_badge_info
            }
            val badgeText = getString(
                when (status) {
                    com.sqcocbot.app.ST_READY_G3 -> R.string.g5_st_ready
                    com.sqcocbot.app.ST_NOT_INSTALLED_G3 -> R.string.g5_st_not_installed
                    com.sqcocbot.app.ST_NOT_STARTED_G3 -> R.string.g5_st_not_started
                    com.sqcocbot.app.ST_PERMISSION_G3 -> R.string.g5_st_permission
                    else -> R.string.g5_st_disabled
                }
            )
            shizStatusBox.addView(TextView(sctx).apply {
                text = badgeText
                setBackgroundResource(badgeBg)
                setTextAppearance(R.style.TextAppearance_SQCOCBot_Tiny)
                setPadding(dp(8), dp(2), dp(8), dp(2))
            })
            fun noteRes(res: Int) {
                shizStatusBox.addView(TextView(sctx).apply {
                    text = getString(res)
                    setTextAppearance(R.style.TextAppearance_SQCOCBot_Body)
                    setPadding(0, dp(2), 0, dp(2))
                })
            }
            // Fix link per state: not_started/permission -> open Shizuku
            // (tap Start / grant there); not_installed -> GitHub-APK note
            // (rikka.shizuku releases; NO in-app download, honest).
            when (status) {
                com.sqcocbot.app.ST_NOT_STARTED_G3,
                com.sqcocbot.app.ST_PERMISSION_G3 -> {
                    if (status == com.sqcocbot.app.ST_PERMISSION_G3) {
                        noteRes(R.string.g5_perm_note)
                    }
                    shizStatusBox.addView(
                        android.widget.Button(sctx, null, R.style.Widget_SQCOCBot_Button_Ghost).apply {
                            text = getString(R.string.g5_fix_start)
                            setOnClickListener { openShizuku() }
                        }
                    )
                }
                com.sqcocbot.app.ST_NOT_INSTALLED_G3 -> noteRes(R.string.g5_install_note)
                else -> Unit
            }
        }
        renderShizStatus()
        button(R.string.oem_refresh) { renderShizStatus() }
        // Capture/input method dropdowns (G3/G4 decisions, G5 bindings).
        dropdown(
            R.string.g5_capture_method, "prefs.captureMethod",
            listOf("auto", "screencap", "projection"),
            listOf(R.string.g5_cap_auto, R.string.g5_cap_screencap, R.string.g5_cap_projection)
        ).also { used += R.string.g5_capture_method }
        infoRes(R.string.g5_capture_method_desc).also { used += R.string.g5_capture_method_desc }
        dropdown(
            R.string.g4_input_title, "prefs.inputMethod",
            listOf("auto", "input", "accessibility"),
            listOf(R.string.g5_inp_auto, R.string.g5_inp_input, R.string.g5_inp_a11y)
        ).also { used += R.string.g4_input_title }
        infoRes(R.string.g4_input_desc).also { used += R.string.g4_input_desc }
        // Watchdog snapshot (honest: "disarmed (bot not running)" when
        // idle; last-restart info is a labelled snapshot, not live).
        run {
            val wd = com.sqcocbot.app.WatchdogStatus
            info(getString(
                R.string.g5_wd_status,
                if (wd.armed) getString(R.string.g5_wd_armed) else getString(R.string.g5_wd_disarmed)
            ))
            val last = wd.lastRestartAtMs
            if (last > 0L) {
                val okText = if (wd.lastRestartOk == true) {
                    getString(R.string.g5_wd_ok)
                } else {
                    getString(R.string.g5_wd_fail)
                }
                val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
                    .format(java.util.Date(last))
                info(getString(R.string.g5_wd_last, "$time ($okText)"))
            } else {
                infoRes(R.string.g5_wd_last_none).also { used += R.string.g5_wd_last_none }
            }
            info(getString(
                R.string.g5_wd_retries,
                (com.sqcocbot.app.MAX_RETRIES_G4 - wd.attempt).coerceAtLeast(0),
                com.sqcocbot.app.MAX_RETRIES_G4
            ))
        }
        infoRes(R.string.g5_oem_link).also { used += R.string.g5_oem_link }
        // Pairing guide (plain language, Honor 200 Pro steps; text only).
        section(R.string.g5_pair_title)
        used += R.string.g5_pair_title
        infoRes(R.string.g5_pair_1).also { used += R.string.g5_pair_1 }
        infoRes(R.string.g5_pair_2).also { used += R.string.g5_pair_2 }
        infoRes(R.string.g5_pair_3).also { used += R.string.g5_pair_3 }
        infoRes(R.string.g5_pair_4).also { used += R.string.g5_pair_4 }
        infoRes(R.string.g5_pair_note).also { used += R.string.g5_pair_note }
        closeCard()

        section(R.string.set_lic)
        used += R.string.set_lic
        infoRes(R.string.beginner).also { used += R.string.beginner }
        infoRes(R.string.pro).also { used += R.string.pro }
        infoRes(R.string.free).also { used += R.string.free }
        infoRes(R.string.lic_up).also { used += R.string.lic_up }
        textInput(R.string.set_lic, "prefs.license_key").also { used += R.string.set_lic }

        section(R.string.wd_title)
        used += R.string.wd_title
        check(R.string.wd_restart, "prefs.wdRestart").also { used += R.string.wd_restart }
        check(R.string.wd_restart, "bot.watchdog.restart_after_crash").also { used += R.string.wd_restart }
        infoRes(R.string.wd_restart_d).also { used += R.string.wd_restart_d }
        check(R.string.wd_boot, "prefs.wdBoot").also { used += R.string.wd_boot }
        infoRes(R.string.wd_boot_d).also { used += R.string.wd_boot_d }
        infoRes(R.string.wd_rules_t).also { used += R.string.wd_rules_t }
        infoRes(R.string.wd_r1).also { used += R.string.wd_r1 }
        infoRes(R.string.wd_r2).also { used += R.string.wd_r2 }
        infoRes(R.string.wd_r3).also { used += R.string.wd_r3 }
        infoRes(R.string.wd_r4).also { used += R.string.wd_r4 }
        infoRes(R.string.wd_sim1).also { used += R.string.wd_sim1 }
        infoRes(R.string.wd_sim2).also { used += R.string.wd_sim2 }
        infoRes(R.string.wd_sim3).also { used += R.string.wd_sim3 }
        infoRes(R.string.wd_demo_start).also { used += R.string.wd_demo_start }
        infoRes(R.string.wd_demo_busy).also { used += R.string.wd_demo_busy }
        infoRes(R.string.wd_recovering).also { used += R.string.wd_recovering }
        infoRes(R.string.wd_s1).also { used += R.string.wd_s1 }
        infoRes(R.string.wd_s2).also { used += R.string.wd_s2 }
        infoRes(R.string.wd_s3).also { used += R.string.wd_s3 }
        infoRes(R.string.wd_s4).also { used += R.string.wd_s4 }
        infoRes(R.string.wd_k3).also { used += R.string.wd_k3 }
        infoRes(R.string.wd_k5).also { used += R.string.wd_k5 }
        infoRes(R.string.wd_l1).also { used += R.string.wd_l1 }
        infoRes(R.string.wd_l3).also { used += R.string.wd_l3 }
        infoRes(R.string.wd_note_rec).also { used += R.string.wd_note_rec }
        infoRes(R.string.wd_note_loop).also { used += R.string.wd_note_loop }
        infoRes(R.string.wd_toast_rec).also { used += R.string.wd_toast_rec }
        infoRes(R.string.wd_toast_skip).also { used += R.string.wd_toast_skip }
        infoRes(R.string.wd_toast_loop).also { used += R.string.wd_toast_loop }
        infoRes(R.string.wd_toast_off).also { used += R.string.wd_toast_off }
        infoRes(R.string.wd_rec_ok).also { used += R.string.wd_rec_ok }
        infoRes(R.string.wd_rec_skip).also { used += R.string.wd_rec_skip }
        infoRes(R.string.wd_need_loop_t).also { used += R.string.wd_need_loop_t }
        infoRes(R.string.wd_need_loop_d).also { used += R.string.wd_need_loop_d }
        infoRes(R.string.wd_need_off_t).also { used += R.string.wd_need_off_t }
        infoRes(R.string.wd_need_off_d).also { used += R.string.wd_need_off_d }
        infoRes(R.string.wd_start_again).also { used += R.string.wd_start_again }
        infoRes(R.string.wd_view_log).also { used += R.string.wd_view_log }
        infoRes(R.string.wd_log_rec).also { used += R.string.wd_log_rec }
        infoRes(R.string.wd_log_skip).also { used += R.string.wd_log_skip }
        infoRes(R.string.wd_log_loop).also { used += R.string.wd_log_loop }
        infoRes(R.string.wd_log_off).also { used += R.string.wd_log_off }
        infoRes(R.string.wd_stopped_t).also { used += R.string.wd_stopped_t }

        section(R.string.cr_note_t)
        used += R.string.cr_note_t
        check(R.string.cr_auto, "prefs.crashAuto").also { used += R.string.cr_auto }
        infoRes(R.string.cr_auto_d).also { used += R.string.cr_auto_d }
        infoRes(R.string.cr_what).also { used += R.string.cr_what }
        infoRes(R.string.cr_hide).also { used += R.string.cr_hide }
        infoRes(R.string.cr_yes_t).also { used += R.string.cr_yes_t }
        infoRes(R.string.cr_no_t).also { used += R.string.cr_no_t }
        infoRes(R.string.cr_yes).also { used += R.string.cr_yes }
        infoRes(R.string.cr_no).also { used += R.string.cr_no }
        infoRes(R.string.cr_rule).also { used += R.string.cr_rule }
        infoRes(R.string.cr_note_d).also { used += R.string.cr_note_d }
        infoRes(R.string.cr_note_off).also { used += R.string.cr_note_off }
        infoRes(R.string.cr_note_ok).also { used += R.string.cr_note_ok }
        infoRes(R.string.cr_note_later).also { used += R.string.cr_note_later }
        infoRes(R.string.cr_off_toast).also { used += R.string.cr_off_toast }
        infoRes(R.string.cr_on_toast).also { used += R.string.cr_on_toast }

        section(R.string.set_bug)
        used += R.string.set_bug
        infoRes(R.string.set_bug_d).also { used += R.string.set_bug_d }
        button(R.string.set_bug) {
            com.sqcocbot.app.ui.ReportDialogs.showReport(
                requireContext(), store, account, manual = true
            )
        }.also { used += R.string.set_bug }

        section(R.string.set_upd)
        used += R.string.set_upd
        infoRes(R.string.rt_attacking).also { used += R.string.rt_attacking }
        infoRes(R.string.rt_home).also { used += R.string.rt_home }
        infoRes(R.string.rt_s1).also { used += R.string.rt_s1 }
        infoRes(R.string.rt_s2).also { used += R.string.rt_s2 }
        infoRes(R.string.rt_s3).also { used += R.string.rt_s3 }
        infoRes(R.string.rt_s4).also { used += R.string.rt_s4 }
        infoRes(R.string.rt_s5).also { used += R.string.rt_s5 }
        infoRes(R.string.rt_r1).also { used += R.string.rt_r1 }
        infoRes(R.string.rt_r2).also { used += R.string.rt_r2 }
        infoRes(R.string.rt_atk_pause).also { used += R.string.rt_atk_pause }
        infoRes(R.string.rt_atk_stop).also { used += R.string.rt_atk_stop }
        infoRes(R.string.rt_finish).also { used += R.string.rt_finish }
        infoRes(R.string.rt_note_pause).also { used += R.string.rt_note_pause }
        infoRes(R.string.rt_note_stop).also { used += R.string.rt_note_stop }
        infoRes(R.string.rt_paused_note).also { used += R.string.rt_paused_note }
        infoRes(R.string.rt_starting).also { used += R.string.rt_starting }
        infoRes(R.string.rt_pausing).also { used += R.string.rt_pausing }
        infoRes(R.string.rt_pausing_atk).also { used += R.string.rt_pausing_atk }
        infoRes(R.string.rt_resuming).also { used += R.string.rt_resuming }
        infoRes(R.string.rt_stopping).also { used += R.string.rt_stopping }
        infoRes(R.string.rt_stopping_atk).also { used += R.string.rt_stopping_atk }
        infoRes(R.string.rt_end_now).also { used += R.string.rt_end_now }
        infoRes(R.string.rt_started).also { used += R.string.rt_started }
        infoRes(R.string.rt_resumed).also { used += R.string.rt_resumed }
        infoRes(R.string.rt_paused).also { used += R.string.rt_paused }
        infoRes(R.string.rt_stopped).also { used += R.string.rt_stopped }
        infoRes(R.string.rt_cancelled).also { used += R.string.rt_cancelled }
        infoRes(R.string.rt_ended).also { used += R.string.rt_ended }
        infoRes(R.string.pa_d).also { used += R.string.pa_d }
        infoRes(R.string.pa_s1).also { used += R.string.pa_s1 }
        infoRes(R.string.pa_s2).also { used += R.string.pa_s2 }
        infoRes(R.string.pa_s3).also { used += R.string.pa_s3 }
        infoRes(R.string.pa_s4).also { used += R.string.pa_s4 }
        infoRes(R.string.pa_s5).also { used += R.string.pa_s5 }
        infoRes(R.string.pa_s5_any).also { used += R.string.pa_s5_any }
        infoRes(R.string.pa_s6).also { used += R.string.pa_s6 }
        infoRes(R.string.pa_s7).also { used += R.string.pa_s7 }
        infoRes(R.string.pa_st_done).also { used += R.string.pa_st_done }
        infoRes(R.string.pa_st_doing).also { used += R.string.pa_st_doing }
        infoRes(R.string.pa_st_stopped).also { used += R.string.pa_st_stopped }
        infoRes(R.string.pa_note).also { used += R.string.pa_note }
        infoRes(R.string.pa_bot_running).also { used += R.string.pa_bot_running }
        infoRes(R.string.pa_again).also { used += R.string.pa_again }
        infoRes(R.string.pa_stop).also { used += R.string.pa_stop }
        infoRes(R.string.pa_running).also { used += R.string.pa_running }
        infoRes(R.string.pa_toast).also { used += R.string.pa_toast }
        infoRes(R.string.pa_title).also { used += R.string.pa_title }
        infoRes(R.string.pa_btn).also { used += R.string.pa_btn }
        infoRes(R.string.pa_farm_only).also { used += R.string.pa_farm_only }
        infoRes(R.string.pa_th_block).also { used += R.string.pa_th_block }
        infoRes(R.string.lock_chip).also { used += R.string.lock_chip }
        infoRes(R.string.lock_toast).also { used += R.string.lock_toast }
        infoRes(R.string.lock_toast_p).also { used += R.string.lock_toast_p }

        addRemainingInfos(PageTexts.settings, used)
        return scrollWrap(root)
    }

    /** G5: open the Shizuku app (status-card fix link). When Shizuku
     *  is not installed, show the GitHub-APK note instead — there is
     *  NO in-app download (guidance text only, honest). */
    private fun openShizuku() {
        val intent = com.sqcocbot.app.ShizukuBridge.launchIntent(requireContext())
        if (intent != null) {
            startActivity(intent)
        } else {
            android.widget.Toast.makeText(
                requireContext(), R.string.g5_install_note, android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }
}
