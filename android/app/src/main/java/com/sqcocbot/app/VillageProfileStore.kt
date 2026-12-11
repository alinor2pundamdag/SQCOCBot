package com.sqcocbot.app

import org.json.JSONObject
import java.io.File

/** Kotlin mirror of core/village_profiles.py: profiles/villages/<account>/. */
class VillageProfileStore(private val root: File, private val settings: SettingsStore) {

    private fun safe(account: String): String =
        account.replace(Regex("[^A-Za-z0-9_.-]+"), "_").trim('.', '_')
            .ifEmpty { throw IllegalArgumentException("empty account name") }

    fun dir(account: String): File = File(root, "profiles/villages/${safe(account)}")

    // Phase B gate fix: list the villages root directly. dir(".") went
    // through safe("."), which trims to empty and throws.
    fun listAccounts(): List<String> {
        val rootDir = File(root, "profiles/villages")
        return rootDir.listFiles()?.filter { it.isDirectory }?.map { it.name }?.sorted() ?: emptyList()
    }

    fun ensure(account: String, name: String = "", row: Int = 0, profile: Int = 1): File {
        val d = dir(account); d.mkdirs()
        fun writeIfMissing(fname: String, body: String) {
            val f = File(d, fname); if (!f.exists()) f.writeText(body)
        }
        writeIfMissing("settings.json", settings.botDefaults().toString(2))
        writeIfMissing("village.json", JSONObject()
            .put("name", name).put("row", row).put("profile", profile).put("account", safe(account)).toString(2))
        for (f in listOf("reads.json", "upgrades.json", "bb-upgrades.json",
                         "bb-status.json", "capital-status.json", "clan-games-status.json"))
            writeIfMissing(f, "{}")
        writeIfMissing("stats.jsonl", "")
        return d
    }

    fun loadSettings(account: String): JSONObject {
        val f = File(dir(account), "settings.json")
        if (!f.exists()) return settings.botDefaults()
        return SettingsStore.deepMerge(settings.botDefaults(), JSONObject(f.readText()))
    }

    /** Raw file content only (no defaults) — merge precedence needs this so
     *  a defaults-filled village file cannot stomp app prefs. */
    fun loadSettingsRaw(account: String): JSONObject {
        val f = File(dir(account), "settings.json")
        if (!f.exists()) return JSONObject()
        return try { JSONObject(f.readText()) } catch (t: Throwable) { JSONObject() }
    }

    fun saveSettings(account: String, data: JSONObject) {
        val d = dir(account); d.mkdirs()
        val tmp = File(d, "settings.json.tmp")
        tmp.writeText(data.toString(2)); tmp.renameTo(File(d, "settings.json"))
    }

    fun loadVillage(account: String): JSONObject {
        val f = File(dir(account), "village.json")
        val base = JSONObject().put("name", "").put("row", 0).put("profile", 1).put("account", safe(account))
        return if (f.exists()) SettingsStore.deepMerge(base, JSONObject(f.readText())) else base
    }

    fun saveVillage(account: String, data: JSONObject) {
        val d = dir(account); d.mkdirs()
        val tmp = File(d, "village.json.tmp")
        tmp.writeText(data.toString(2)); tmp.renameTo(File(d, "village.json"))
    }

    fun delete(account: String) { dir(account).deleteRecursively() }
}
