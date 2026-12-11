package com.sqcocbot.app.ui

import android.app.ActivityManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
 * Bot Manager screen (checklist sec.2 tail): lists every village bot
 * slot on this device with live status (2s poll), Add/Show/Stop per
 * slot, rename, move-village-here, device capability estimate and the
 * single-instance lock. Android semantics: slots are the device
 * instance slots 0..3 from manager.json; "bots" are village accounts.
 */
class BotManagerFragment : BasePageFragment() {

    private val handler = Handler(Looper.getMainLooper())
    private var polling = false
    private var listBox: LinearLayout? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        root = newRoot()
        section(R.string.nav_vill)
        infoRes(R.string.acc_title)
        infoRes(R.string.acc_status)
        infoRes(R.string.acc_village)

        // Device capability: cores/RAM -> about N bots comfortably.
        val ctx = requireContext()
        val cores = Runtime.getRuntime().availableProcessors()
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val totalGb = mem.totalMem / (1024.0 * 1024.0 * 1024.0)
        // Budget: 2 threads + 2.5 GB per bot after 2 threads + 4 GB system.
        val byRam = ((totalGb - 4.0) / 2.5).toInt().coerceAtLeast(0)
        val byCpu = ((cores - 2) / 3).coerceAtLeast(0)
        val comfortable = minOf(byRam, byCpu, 4)
        info("≈ $comfortable bots · ${cores} cores · ${"%.1f".format(totalGb)} GB RAM")
        infoRes(R.string.bm_s_ores)

        listBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listBox)

        button(R.string.v_add) {
            val accounts = villages.listAccounts()
            val name = "village${accounts.size + 1}"
            villages.ensure(name, name)
            refresh()
        }
        button(R.string.e_scan) { refresh() }

        // Single-instance lock file (manager.lock equivalent).
        // H2 (REA #10): the write must never crash the manager screen
        // (read-only filesDir edge / OEM storage hiccup).
        val lockFile = File(storeDir(ctx), "manager.lock")
        if (!lockFile.exists()) {
            try {
                lockFile.writeText("sqcocbot")
            } catch (t: Throwable) {
                android.util.Log.w("BotManager", "lock write failed: ${t.message}")
            }
        }
        info("${getString(R.string.em_locked_mine)}: manager.lock")

        refresh()
        startPolling()
        return scrollWrap(root)
    }

    override fun onDestroyView() {
        polling = false
        handler.removeCallbacksAndMessages(null)
        super.onDestroyView()
    }

    private fun storeDir(ctx: Context): File = File(ctx.filesDir, "settings")

    /**
     * Persist [acc] at the front of derived.villages (app-settings.json).
     * Rows keep their account + settings on reorder (settings_map
     * reorder_villages semantics); a missing row is created from
     * village.json so the order is durable.
     */
    private fun moveVillageToFront(ctx: Context, acc: String) {
        try {
            val app = store.loadApp()
            val derived = app.optJSONObject("derived") ?: JSONObject()
            val rows = derived.optJSONArray("villages") ?: org.json.JSONArray()
            val kept = mutableListOf<JSONObject>()
            var mine: JSONObject? = null
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                if (row.optString("account") == acc) mine = row else kept += row
            }
            if (mine == null) {
                val v = villages.loadVillage(acc)
                mine = JSONObject()
                    .put("account", acc)
                    .put("name", v.optString("name", acc))
                    .put("row", v.optInt("row", 0))
                    .put("profile", v.optInt("profile", 1))
            }
            val out = org.json.JSONArray().put(mine)
            for (r in kept) out.put(r)
            derived.put("villages", out)
            app.put("derived", derived)
            store.save("app", app)
        } catch (t: Throwable) {
            android.util.Log.w("BotManager", "move-to-front persist failed: ${t.message}")
        }
    }

    private fun startPolling() {
        polling = true
        val tick = object : Runnable {
            override fun run() {
                if (!polling) return
                refresh()
                handler.postDelayed(this, 2000)
            }
        }
        handler.postDelayed(tick, 2000)
    }

    private fun refresh() {
        val box = listBox ?: return
        val ctx = requireContext()
        box.removeAllViews()
        val accounts = villages.listAccounts()
        if (accounts.isEmpty()) {
            box.addView(TextView(ctx).apply { text = getString(R.string.lg_empty) })
            return
        }
        for (acc in accounts) {
            val v = villages.loadVillage(acc)
            val enabled = v.optBoolean("enabled", true)
            val isLoaded = BotUiState.loadedAccount == acc
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            row.addView(TextView(ctx).apply {
                text = "${v.optString("name", acc)} · " +
                    if (isLoaded) getString(R.string.st_play)
                    else if (enabled) getString(R.string.st_wait)
                    else getString(R.string.st_offv)
            })
            val btnRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            fun btn(label: String, action: () -> Unit) {
                btnRow.addView(android.widget.Button(ctx).apply {
                    text = label
                    setOnClickListener { action() }
                })
            }
            btn(getString(R.string.vd_load)) {
                BotUiState.loadedAccount = acc
                refresh()
            }
            btn(getString(R.string.stop)) {
                if (isLoaded) BotUiState.stop(ctx)
                v.put("enabled", false)
                villages.saveVillage(acc, v)
                refresh()
            }
            btn(getString(R.string.vd_turnon)) {
                v.put("enabled", true)
                villages.saveVillage(acc, v)
                refresh()
            }
            btn(getString(R.string.rc_rename)) {
                // Rename: prompt dialog for the new display name (no hack).
                val input = android.widget.EditText(ctx).apply {
                    setText(v.optString("name", acc))
                }
                android.app.AlertDialog.Builder(ctx)
                    .setTitle(R.string.rc_rename)
                    .setView(input)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        val newName = input.text.toString().trim()
                        if (newName.isNotEmpty()) {
                            val renamed = JSONObject(v.toString())
                            renamed.put("name", newName)
                            villages.saveVillage(acc, renamed)
                        }
                        refresh()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
            btn(getString(R.string.mv_edit_prio)) {
                // Move village here (differs from Load): switch the loaded
                // account AND persist the village order — this account
                // moves to the front of derived.villages in
                // app-settings.json, so rotation starts here and the
                // order survives restarts. Load only switches the
                // in-memory loaded account for this session.
                BotUiState.loadedAccount = acc
                moveVillageToFront(ctx, acc)
                refresh()
            }
            row.addView(btnRow)
            box.addView(row)
        }
        info("${accounts.size} ${getString(R.string.mv_slots)}")
    }
}
