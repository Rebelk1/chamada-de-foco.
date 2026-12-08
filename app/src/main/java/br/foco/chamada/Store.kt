package br.foco.chamada

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Dados salvos no aparelho: horários, repertório de áudios e histórico. */
object Store {
    private fun prefs(c: Context) = c.getSharedPreferences("foco", Context.MODE_PRIVATE)

    fun saveData(c: Context, json: String) {
        prefs(c).edit().putString("data", json).apply()
    }

    private fun data(c: Context): JSONObject =
        try { JSONObject(prefs(c).getString("data", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }

    fun items(c: Context): List<JSONObject> {
        val arr = data(c).optJSONArray("items") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    /** Toque escolhido na aba Toque (vale para todas as chamadas). */
    fun ring(c: Context): String = data(c).optString("ring", "")

    fun item(c: Context, id: String): JSONObject? = items(c).firstOrNull { it.optString("id") == id }

    /** Caminho do arquivo de um áudio do repertório, pelo id do áudio. */
    fun libFile(c: Context, libId: String): File? {
        if (libId.isBlank()) return null
        val arr = data(c).optJSONArray("lib") ?: return null
        for (i in 0 until arr.length()) {
            val a = arr.optJSONObject(i) ?: continue
            if (a.optString("id") == libId) {
                val f = audioFile(c, a.optString("key"))
                return if (f.exists() && f.length() > 0) f else null
            }
        }
        return null
    }

    fun audioFile(c: Context, key: String): File {
        val dir = File(c.filesDir, "audio")
        dir.mkdirs()
        return File(dir, key.replace(Regex("[^A-Za-z0-9_.-]"), "_"))
    }

    fun log(c: Context, label: String, result: String) {
        val arr = try { JSONArray(prefs(c).getString("log", "[]") ?: "[]") } catch (e: Exception) { JSONArray() }
        arr.put(JSONObject().put("t", System.currentTimeMillis()).put("l", label).put("r", result))
        val out = JSONArray()
        val start = maxOf(0, arr.length() - 200)
        for (i in start until arr.length()) out.put(arr.get(i))
        prefs(c).edit().putString("log", out.toString()).apply()
    }

    /** Troca o resultado da última chamada atendida (ex.: "voltei" ou "adiou"). */
    fun setLastResult(c: Context, result: String) {
        val arr = try { JSONArray(prefs(c).getString("log", "[]") ?: "[]") } catch (e: Exception) { return }
        if (arr.length() == 0) return
        val last = arr.optJSONObject(arr.length() - 1) ?: return
        if (last.optString("r") == "atendeu") {
            last.put("r", result)
            prefs(c).edit().putString("log", arr.toString()).apply()
        }
    }

    fun logJson(c: Context): String = prefs(c).getString("log", "[]") ?: "[]"

    fun codes(c: Context): Set<String> = prefs(c).getStringSet("codes", emptySet()) ?: emptySet()
    fun setCodes(c: Context, s: Set<String>) { prefs(c).edit().putStringSet("codes", s).apply() }
}
