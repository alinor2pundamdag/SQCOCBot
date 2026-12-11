package com.sqcocbot.app.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.sqcocbot.app.BotUiState
import com.sqcocbot.app.R
import com.sqcocbot.app.SettingsStore
import com.sqcocbot.app.VillageProfileStore
import org.json.JSONObject
import java.io.File

/**
 * Shared UI plumbing for the 13 parity pages.
 *
 * Every control binds to a Phase A settings key and saves on change:
 *  - prefs.*        -> app-settings.json (SettingsStore "app")
 *  - bot.*          -> bot.json (SettingsStore "bot")
 *  - extras.*       -> extras.json (SettingsStore "extras")
 *  - manager.*      -> manager.json (SettingsStore "manager")
 *  - village.*      -> profiles/villages/<account>/settings.json
 *    (VillageProfileStore; only when a village is loaded)
 *
 * Settings are locked while the bot runs (checklist lock_toast /
 * lock_toast_p): controls stay enabled, but a change attempt while
 * RUNNING is reverted (toggle/checkbox flip back) or ignored
 * (slider/text/dropdown) and a toast explains why — the guardLocked
 * revert+toast behavior, NOT a disabled-state lock. Pause unlocks
 * editing; changes apply on resume because BotLoop re-reads the files
 * at every step start. Destructive buttons (Statistics Reset,
 * Activity Log Clear) use the same guard via [guardDestructive].
 */
abstract class BasePageFragment : Fragment() {

    protected lateinit var store: SettingsStore
    protected lateinit var villages: VillageProfileStore
    protected lateinit var root: LinearLayout

    /** Loaded village account (null = bot.json / app prefs only). */
    protected var account: String? = null

    private var loading = false

    override fun onAttach(context: Context) {
        super.onAttach(context)
        val dir = File(context.filesDir, "settings")
        store = SettingsStore(dir)
        villages = VillageProfileStore(dir, store)
        account = BotUiState.loadedAccount
    }

    protected fun newRoot(): LinearLayout {
        val ctx = requireContext()
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
    }

    protected fun dp(v: Int): Int =
        (v * resources.displayMetrics.density).toInt()

    protected fun section(titleRes: Int): TextView {
        val tv = TextView(requireContext()).apply {
            text = getString(titleRes)
            textSize = 18f
            setPadding(0, dp(12), 0, dp(4))
        }
        root.addView(tv)
        return tv
    }

    protected fun info(body: String): TextView {
        val tv = TextView(requireContext()).apply {
            text = body
            textSize = 14f
            setPadding(0, dp(2), 0, dp(2))
        }
        root.addView(tv)
        return tv
    }

    protected fun infoRes(resId: Int): TextView = info(getString(resId))

    /** Render every remaining text key of this page as an info line, so
     *  all section-2 strings appear on their page. Keys already used by
     *  a bound control are skipped (pass their res ids in [used]). */
    protected fun addRemainingInfos(all: List<Int>, used: Set<Int> = emptySet()) {
        for (resId in all) {
            if (resId in used) continue
            infoRes(resId)
        }
    }

    // ---- settings access -------------------------------------------------

    private fun kindOf(key: String): String = when {
        key.startsWith("prefs.") -> "app"
        key.startsWith("extras.") -> "extras"
        key.startsWith("manager.") -> "manager"
        key.startsWith("village.") -> "village"
        else -> "bot"
    }

    private fun leaf(key: String): String = key.substringAfter(".")

    /** Read the current value for a bound key (defaults filled). */
    protected fun readValue(key: String): Any? {
        return when (kindOf(key)) {
            "app" -> store.loadApp().optJSONObject("prefs")?.opt(leaf(key))
            "extras" -> store.loadExtras().opt(leaf(key))
            "manager" -> store.loadManager().opt(leaf(key))
            "village" -> account?.let {
                villages.loadSettings(it).opt(leaf(key))
            }
            else -> nestedGet(store.loadBot(), leaf(key))
        }
    }

    protected fun writeValue(key: String, value: Any) {
        when (kindOf(key)) {
            "app" -> {
                val app = store.loadApp()
                val prefs = app.optJSONObject("prefs") ?: JSONObject()
                prefs.put(leaf(key), value)
                app.put("prefs", prefs)
                store.save("app", app)
            }
            "extras" -> {
                val extras = store.loadExtras()
                extras.put(leaf(key), value)
                store.save("extras", extras)
            }
            "manager" -> {
                val mgr = store.loadManager()
                mgr.put(leaf(key), value)
                store.save("manager", mgr)
            }
            "village" -> {
                val acc = account ?: return
                val data = villages.loadSettings(acc)
                data.put(leaf(key), value)
                villages.saveSettings(acc, data)
            }
            else -> {
                val bot = store.loadBot()
                nestedPut(bot, leaf(key), value)
                store.save("bot", bot)
            }
        }
    }

    private fun nestedGet(obj: JSONObject, path: String): Any? {
        var cur: Any = obj
        for (part in path.split(".")) {
            cur = (cur as? JSONObject)?.opt(part) ?: return null
        }
        return cur
    }

    private fun nestedPut(obj: JSONObject, path: String, value: Any) {
        val parts = path.split(".")
        var cur = obj
        for (part in parts.dropLast(1)) {
            val next = cur.optJSONObject(part) ?: JSONObject().also { cur.put(part, it) }
            cur = next
        }
        cur.put(parts.last(), value)
    }

    // ---- lock handling ---------------------------------------------------

    protected fun settingsLocked(): Boolean =
        BotUiState.control.state == com.sqcocbot.app.ControlState.RUNNING

    protected fun lockToast() {
        val res = if (BotUiState.control.state == com.sqcocbot.app.ControlState.PAUSED)
            R.string.lock_toast_p else R.string.lock_toast
        android.widget.Toast.makeText(requireContext(), res, android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun guardLocked(view: View): Boolean {
        if (settingsLocked()) {
            lockToast()
            return true
        }
        return false
    }

    /**
     * Guard for destructive buttons (Statistics Reset, Activity Log
     * Clear): while the bot RUNS, show the lock toast and refuse;
     * otherwise confirm first, then run [action]. Returns true when
     * the action was allowed to proceed to the confirm dialog.
     */
    protected fun guardDestructive(titleRes: Int, action: () -> Unit): Boolean {
        if (settingsLocked()) {
            lockToast()
            return false
        }
        android.app.AlertDialog.Builder(requireContext())
            .setMessage(titleRes)
            .setPositiveButton(android.R.string.ok) { _, _ -> action() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        return true
    }

    // ---- bound controls --------------------------------------------------

    /** Toggle bound to a bool settings key. */
    protected fun toggle(labelRes: Int, key: String): Switch {
        val sw = Switch(requireContext()).apply {
            text = getString(labelRes)
            isChecked = (readValue(key) as? Boolean) ?: false
            setOnCheckedChangeListener { _, checked ->
                if (loading) return@setOnCheckedChangeListener
                if (guardLocked(this)) {
                    loading = true; isChecked = !checked; loading = false
                    return@setOnCheckedChangeListener
                }
                writeValue(key, checked)
            }
        }
        root.addView(sw)
        return sw
    }

    /** Integer slider bound to an int settings key. */
    protected fun slider(labelRes: Int, key: String, min: Int, max: Int): SeekBar {
        infoRes(labelRes)
        val bar = SeekBar(requireContext()).apply {
            this.min = min
            progress = ((readValue(key) as? Number)?.toInt() ?: min).coerceIn(min, max)
            this.max = max
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) = Unit
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    if (loading) return
                    if (guardLocked(sb ?: this@apply)) return
                    writeValue(key, sb?.progress ?: min)
                }
            })
        }
        root.addView(bar)
        return bar
    }

    /** Integer text input bound to an int settings key (saves on focus loss). */
    protected fun intInput(labelRes: Int, key: String): EditText {
        infoRes(labelRes)
        val et = EditText(requireContext()).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(((readValue(key) as? Number)?.toInt() ?: 0).toString())
            setOnFocusChangeListener { _, hasFocus ->
                if (!hasFocus && !loading) {
                    if (guardLocked(this)) return@setOnFocusChangeListener
                    val v = text.toString().toIntOrNull() ?: 0
                    writeValue(key, v)
                }
            }
        }
        root.addView(et)
        return et
    }

    /** Text input bound to a string settings key. */
    protected fun textInput(labelRes: Int, key: String, hintRes: Int? = null): EditText {
        infoRes(labelRes)
        val et = EditText(requireContext()).apply {
            setText(readValue(key)?.toString() ?: "")
            if (hintRes != null) hint = getString(hintRes)
            setOnFocusChangeListener { _, hasFocus ->
                if (!hasFocus && !loading) {
                    if (guardLocked(this)) return@setOnFocusChangeListener
                    writeValue(key, text.toString())
                }
            }
        }
        root.addView(et)
        return et
    }

    /** Dropdown bound to a string settings key. [options] are stored values;
     *  [labels] are the displayed string resources (same length). */
    protected fun dropdown(
        labelRes: Int,
        key: String,
        options: List<String>,
        labels: List<Int>
    ): Spinner {
        infoRes(labelRes)
        val ctx = requireContext()
        val adapter = ArrayAdapter(
            ctx, android.R.layout.simple_spinner_item,
            labels.map { getString(it) }
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        val sp = Spinner(ctx).apply {
            this.adapter = adapter
            val current = readValue(key)?.toString()
            val idx = options.indexOf(current)
            if (idx >= 0) setSelection(idx)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                    if (loading) return
                    if (guardLocked(parent ?: this@apply)) return
                    writeValue(key, options[pos])
                }
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }
        root.addView(sp)
        return sp
    }

    /** Checkbox bound to a bool key (used inside dense option lists). */
    protected fun check(labelRes: Int, key: String): CheckBox {
        val cb = CheckBox(requireContext()).apply {
            text = getString(labelRes)
            isChecked = (readValue(key) as? Boolean) ?: false
            setOnCheckedChangeListener { _, checked ->
                if (loading) return@setOnCheckedChangeListener
                if (guardLocked(this)) {
                    loading = true; isChecked = !checked; loading = false
                    return@setOnCheckedChangeListener
                }
                writeValue(key, checked)
            }
        }
        root.addView(cb)
        return cb
    }

    protected fun button(labelRes: Int, onClick: () -> Unit): android.widget.Button {
        val b = android.widget.Button(requireContext()).apply {
            text = getString(labelRes)
            setOnClickListener { onClick() }
        }
        root.addView(b)
        return b
    }

    protected fun wrapParams(): ViewGroup.LayoutParams =
        ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
}
