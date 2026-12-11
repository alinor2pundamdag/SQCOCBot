package com.sqcocbot.app

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Template loading from assets (Phase D wiring; mirror of
 * core/template_loader.py).
 *
 * Decodes .webp templates shipped in the APK assets tree
 * (assets/images/...) with BitmapFactory, caches by logical name, and
 * degrades gracefully: a missing or undecodable template is logged and
 * skipped (steps treat it as absent via StepContext.find), never a crash.
 *
 * Resolution: mapping-first. assets/templates/mapping.json (generated
 * by tools/gen_template_mapping.py) maps each logical name to a real
 * asset copy under templates/ or to null with a documented reason; a
 * mapped asset wins and an explicit null resolves to absent. Names
 * absent from the mapping fall back to an explicit templates/ override,
 * then the first images asset whose basename matches.
 * [assetRoot] is injectable so tests can point at a fixture directory.
 */
class TemplateLoader(
    private val assets: AssetManager? = null,
    private val assetRoot: File? = null
) {
    private val cache = ConcurrentHashMap<String, Bitmap>()
    private val missing = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var index: Map<String, String>? = null

    @Volatile
    private var mapping: Map<String, Pair<String?, String?>>? = null

    /** Logical name -> (asset path or null, source path or null) from
     *  templates/mapping.json; empty when the file is absent/unreadable. */
    private fun loadMapping(): Map<String, Pair<String?, String?>> {
        mapping?.let { return it }
        val out = mutableMapOf<String, Pair<String?, String?>>()
        try {
            val text = try {
                assets?.open("templates/mapping.json")?.bufferedReader()?.use { it.readText() }
            } catch (t: Throwable) {
                null
            } ?: assetRoot?.let { f ->
                val mf = File(f, "templates/mapping.json")
                if (mf.isFile) mf.readText() else null
            }
            if (text != null) {
                val m = JSONObject(text).optJSONObject("mapping")
                if (m != null) {
                    val keys = m.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val e = m.optJSONObject(k) ?: continue
                        val asset = if (e.isNull("asset")) null else e.optString("asset").ifEmpty { null }
                        val source = e.optString("source").ifEmpty { null }
                        out[k] = asset to source
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "templates/mapping.json unreadable: ${t.message}")
        }
        mapping = out
        return out
    }

    /** Logical name -> asset path (relative to assets root). Mapping
     *  first: a mapped asset wins; an explicit null (documented reason)
     *  resolves to null without a basename fallback. */
    fun pathFor(name: String): String? {
        val entry = loadMapping()[name]
        if (entry != null) {
            val (asset, source) = entry
            if (asset == null) return null
            if (assetExists(asset)) return asset
            if (source != null && assetExists(source)) return source
        }
        val idx = index ?: buildIndex().also { index = it }
        return idx[name]
    }

    private fun assetExists(rel: String): Boolean = try {
        if (assets != null) {
            assets.open(rel).close()
            true
        } else {
            File(assetRoot, rel).isFile
        }
    } catch (t: Throwable) {
        false
    }

    private fun buildIndex(): Map<String, String> {
        val idx = mutableMapOf<String, String>()
        fun walk(prefix: String) {
            val entries = try {
                assets?.list(prefix)?.toList() ?: assetRoot?.let { File(it, prefix).list() }?.toList()
            } catch (t: Throwable) {
                null
            } ?: return
            for (e in entries.sorted()) {
                val rel = if (prefix.isEmpty()) e else "$prefix/$e"
                val isDir = if (assets != null) {
                    val sub = assets.list(rel)
                    sub != null && sub.isNotEmpty()
                } else {
                    File(assetRoot, rel).isDirectory
                }
                if (isDir) walk(rel)
                else if (e.endsWith(".webp") || e.endsWith(".png"))
                    idx.putIfAbsent(e.substringBeforeLast("."), rel)
            }
        }
        walk("images")
        // Explicit overrides win over the images tree.
        val overrides = mutableMapOf<String, String>()
        fun walkOverrides(prefix: String) {
            val entries = try {
                assets?.list(prefix)?.toList() ?: assetRoot?.let { File(it, prefix).list() }?.toList()
            } catch (t: Throwable) {
                null
            } ?: return
            for (e in entries.sorted()) {
                val rel = if (prefix.isEmpty()) e else "$prefix/$e"
                val isDir = if (assets != null) {
                    val sub = assets.list(rel)
                    sub != null && sub.isNotEmpty()
                } else {
                    File(assetRoot, rel).isDirectory
                }
                if (isDir) walkOverrides(rel)
                else if (e.endsWith(".webp") || e.endsWith(".png"))
                    overrides[e.substringBeforeLast(".")] = rel
            }
        }
        walkOverrides("templates")
        idx.putAll(overrides)
        return idx
    }

    /** Decoded template for [name], or null (logged, cached as missing). */
    fun load(name: String): Bitmap? {
        cache[name]?.let { return it }
        if (name in missing) return null
        val rel = pathFor(name)
        if (rel == null) {
            val entry = loadMapping()[name]
            if (entry != null && entry.first == null) {
                Log.w(TAG, "template unmapped: $name (documented null in templates/mapping.json)")
            } else {
                Log.w(TAG, "template missing: $name (no asset under images/ or templates/)")
            }
            missing += name
            return null
        }
        val bmp = try {
            val stream = assets?.open(rel) ?: File(assetRoot, rel).inputStream()
            stream.use { BitmapFactory.decodeStream(it) }
        } catch (t: Throwable) {
            Log.w(TAG, "template undecodable: $name ($rel): ${t.message}")
            null
        }
        if (bmp == null) {
            Log.w(TAG, "template undecodable: $name ($rel)")
            missing += name
            return null
        }
        cache[name] = bmp
        return bmp
    }

    /** {name: template} for every name that resolves; missing skipped. */
    fun loadAll(names: Collection<String>): Map<String, Bitmap> {
        val out = mutableMapOf<String, Bitmap>()
        for (n in names) load(n)?.let { out[n] = it }
        return out
    }

    fun clear() {
        cache.clear()
        missing.clear()
        index = null
        mapping = null
    }

    val cached: Map<String, Bitmap> get() = cache.toMap()
    val missingNames: Set<String> get() = missing.toSet()

    companion object {
        private const val TAG = "TemplateLoader"

        /** Every logical template name the steps look up (BotSteps.kt): 97 names. */
        val TEMPLATE_NAMES: List<String> = listOf(
            "apprentice_start_button", "army_ready_marker", "attack_button",
            "battle_button", "bb_army_ready_marker", "bb_attack_button",
            "bb_build_menu_button", "bb_deploy_point", "bb_hero_ability_button",
            "bb_upgrade_button", "bb_upgrade_confirm_button", "bb_wall_button",
            "bb_wall_pay_elixir", "bb_wall_pay_gold", "build_menu_button",
            "builder_boat_button", "builders_free_marker", "capital_attack_button",
            "capital_attacks_left_marker", "capital_button",
            "capital_contribute_button", "capital_contribute_confirm_button",
            "capital_deploy_point", "capital_fast_exit_button",
            "capital_hall_upgrade_button", "capital_spell_button",
            "capital_upgrade_button", "capital_upgrade_confirm_button",
            "castle_cake", "clan_castle", "clan_chat_button", "clan_games_button",
            "clan_games_challenge_button", "clan_games_claim_button",
            "clan_games_deploy_point", "clan_games_live_marker",
            "clock_tower_button", "collector_dark", "collector_elixir",
            "collector_gold", "connection_lost_dialog", "daily_reward_button",
            "deploy_point_left", "deploy_point_right", "deploy_point_top",
            "disconnect_dialog", "donate_button", "end_battle_button",
            "fast_forward_button", "find_match_button", "forge_button",
            "forge_claim_button", "forge_craft_button", "forge_craft_confirm_button",
            "gear_confirm_button", "gear_swap_button", "grave_button",
            "helper_hut_button", "hero_ability_button", "hero_gear_button",
            "home_village", "instance_claim_button", "instance_take_button",
            "lab_assistant_start_button", "loot_cart", "other_device_dialog",
            "popup_close", "ranked_attack_button", "ranked_button",
            "rate_never_button", "reconnect_button", "remove_unneeded_button",
            "request_button", "request_send_button", "return_home_button",
            "shop_free_gift_button", "snack_bake2", "snack_bake3", "snack_bake4",
            "snack_bite", "snack_cake", "snack_contract", "snack_lolly",
            "snack_morsel", "snack_pancakes", "snack_slice", "snack_soup",
            "snack_star", "snack_treat", "spell_button", "star_bonus_button",
            "star_bonus_claimed_marker", "storages_almost_full_marker",
            "storages_full_marker", "treasure_hunt_button", "upgrade_button",
            "upgrade_confirm_button"
        )
    }
}
