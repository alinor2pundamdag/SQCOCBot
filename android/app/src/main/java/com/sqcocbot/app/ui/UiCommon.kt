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
            // F1/F2: page background = theme bg (sqBg attr, DESIGN_AUDIT §1.1).
            setBackgroundColor(resolveAttr(R.attr.sqBg))
        }
    }

    /** F2: wrap the page root in a vertical NestedScrollView (QScrollArea
     *  analog, BLUEPRINT §3). Horizontal scrolling stays off; vertical
     *  scroll keeps working inside the swipe host. */
    protected fun scrollWrap(content: LinearLayout): androidx.core.widget.NestedScrollView {
        val ctx = requireContext()
        return androidx.core.widget.NestedScrollView(ctx).apply {
            isFillViewport = true
            setBackgroundColor(resolveAttr(R.attr.sqBg))
            addView(content, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    protected fun resolveAttr(attr: Int): Int {
        val tv = android.util.TypedValue()
        requireContext().theme.resolveAttribute(attr, tv, true)
        return tv.data
    }

    /** F2: open a Card container (bg_card, tone ok/warn/bad/accent) and
     *  redirect subsequent controls into it until [closeCard]. */
    private var cardStack: MutableList<LinearLayout> = mutableListOf()

    protected fun openCard(tone: String = ""): LinearLayout {
        val ctx = requireContext()
        val bg = when (tone) {
            "ok" -> R.drawable.bg_card_ok
            "warn" -> R.drawable.bg_card_warn
            "bad" -> R.drawable.bg_card_bad
            "accent" -> R.drawable.bg_card_accent
            else -> R.drawable.bg_card
        }
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(bg)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, dp(6), 0, dp(6))
            }
        }
        currentParent().addView(card)
        cardStack.add(card)
        return card
    }

    protected fun closeCard() {
        if (cardStack.isNotEmpty()) cardStack.removeAt(cardStack.lastIndex)
    }

    /** F2: inset row container (bg_inset / warn / bad tones). */
    protected fun openInset(tone: String = ""): LinearLayout {
        val ctx = requireContext()
        val bg = when (tone) {
            "warn" -> R.drawable.bg_inset_warn
            "bad" -> R.drawable.bg_inset_bad
            else -> R.drawable.bg_inset
        }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(bg)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, dp(4), 0, dp(4))
            }
        }
        currentParent().addView(box)
        cardStack.add(box)
        return box
    }

    protected fun currentParent(): ViewGroup =
        if (cardStack.isEmpty()) root else cardStack.last()

    /** F2: StatTile row (icon + big Lilita number + caption) on Dashboard /
     *  Statistics. [iconRes] is a generated ic_* vector. */
    protected fun statTile(iconRes: Int, value: String, captionRes: Int) {
        val ctx = requireContext()
        val tile = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundResource(R.drawable.bg_stat_tile)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, dp(4), 0, dp(4))
            }
        }
        val iv = android.widget.ImageView(ctx).apply {
            setImageResource(iconRes)
            setColorFilter(resolveAttr(R.attr.sqAccent))
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
        }
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val num = TextView(ctx).apply {
            text = value
            setTextAppearance(R.style.TextAppearance_SQCOCBot_NumSm)
        }
        val cap = TextView(ctx).apply {
            text = getString(captionRes)
            setTextAppearance(R.style.TextAppearance_SQCOCBot_Small)
            setTextColor(resolveAttr(R.attr.sqMuted))
        }
        col.addView(num); col.addView(cap)
        tile.addView(iv); tile.addView(col)
        currentParent().addView(tile)
    }

    /** F2: status badge line (tone ok/warn/bad/info/accent). */
    protected fun badge(text: String, tone: String = "info") {
        val ctx = requireContext()
        val bg = when (tone) {
            "ok" -> R.drawable.bg_badge_ok
            "warn" -> R.drawable.bg_badge_warn
            "bad" -> R.drawable.bg_badge_bad
            "accent" -> R.drawable.bg_badge_accent
            else -> R.drawable.bg_badge_info
        }
        val tv = TextView(ctx).apply {
            this.text = text
            setBackgroundResource(bg)
            setTextAppearance(R.style.TextAppearance_SQCOCBot_Tiny)
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }
        currentParent().addView(tv)
    }

    protected fun dp(v: Int): Int =
        (v * resources.displayMetrics.density).toInt()

    protected fun section(titleRes: Int): TextView {
        // F2: each section opens a Card (DESIGN_AUDIT §1.3) so controls
        // group visually; the heading stays Lilita One (h = 19sp).
        closeCard()
        openCard()
        val tv = TextView(requireContext()).apply {
            text = getString(titleRes)
            setTextAppearance(R.style.TextAppearance_SQCOCBot_H)
            setPadding(0, dp(4), 0, dp(4))
        }
        currentParent().addView(tv)
        return tv
    }

    protected fun info(body: String): TextView {
        val tv = TextView(requireContext()).apply {
            text = body
            // F2: body text = Nunito base style, theme text color (no grey).
            setTextAppearance(R.style.TextAppearance_SQCOCBot_Body)
            setPadding(0, dp(2), 0, dp(2))
        }
        currentParent().addView(tv)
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
        val sw = Switch(requireContext(), null, R.style.Widget_SQCOCBot_Toggle).apply {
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
        currentParent().addView(sw)
        return sw
    }

    /** Integer slider bound to an int settings key. */
    protected fun slider(labelRes: Int, key: String, min: Int, max: Int): SeekBar {
        infoRes(labelRes)
        val bar = SeekBar(requireContext(), null, R.style.Widget_SQCOCBot_ProgressBar).apply {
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
        currentParent().addView(bar)
        return bar
    }

    /** Integer text input bound to an int settings key (saves on focus loss). */
    protected fun intInput(labelRes: Int, key: String): EditText {
        infoRes(labelRes)
        val et = EditText(requireContext(), null, R.style.Widget_SQCOCBot_Input).apply {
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
        currentParent().addView(et)
        return et
    }

    /** Text input bound to a string settings key. */
    protected fun textInput(labelRes: Int, key: String, hintRes: Int? = null): EditText {
        infoRes(labelRes)
        val et = EditText(requireContext(), null, R.style.Widget_SQCOCBot_Input).apply {
            setText(readValue(key)?.toString() ?: "")
            if (hintRes != null) hint = getString(hintRes)
            setOnFocusChangeListener { _, hasFocus ->
                if (!hasFocus && !loading) {
                    if (guardLocked(this)) return@setOnFocusChangeListener
                    writeValue(key, text.toString())
                }
            }
        }
        currentParent().addView(et)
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
                // F1: prefs.theme change -> recreate host with new sq* theme.
                if (key == "prefs.theme") {
                    (requireContext() as? android.app.Activity)?.let {
                        com.sqcocbot.app.ThemeManager.recreateIfChanged(it)
                    }
                }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }
        currentParent().addView(sp)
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
        currentParent().addView(cb)
        return cb
    }

    protected fun button(labelRes: Int, onClick: () -> Unit): android.widget.Button {
        val b = android.widget.Button(requireContext(), null, R.style.Widget_SQCOCBot_Button_Primary).apply {
            text = getString(labelRes)
            setOnClickListener { onClick() }
        }
        currentParent().addView(b)
        return b
    }

    protected fun wrapParams(): ViewGroup.LayoutParams =
        ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
}
