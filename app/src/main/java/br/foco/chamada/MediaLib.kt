package br.foco.chamada

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import org.json.JSONArray
import org.json.JSONObject

/** Biblioteca da aba Alta Performance. Guarda só o endereço do arquivo, sem copiar (vídeos podem ser grandes). */
object MediaLib {
    private fun prefs(c: Context) = c.getSharedPreferences("media", Context.MODE_PRIVATE)

    fun list(c: Context): JSONArray =
        try { JSONArray(prefs(c).getString("list", "[]") ?: "[]") } catch (e: Exception) { JSONArray() }

    private fun save(c: Context, arr: JSONArray) { prefs(c).edit().putString("list", arr.toString()).apply() }

    private fun entries(c: Context): List<JSONObject> {
        val a = list(c)
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }

    /** Adiciona um arquivo. Devolve null se deu certo, ou a mensagem de erro. */
    fun add(c: Context, uri: Uri): String? {
        val cr = c.contentResolver
        var name = "Sem nome"
        try {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cur ->
                if (cur.moveToFirst()) cur.getString(0)?.let { name = it }
            }
        } catch (e: Exception) { }
        val label = name.replace(Regex("\\.[^.]{1,5}$"), "").take(60)
        if (entries(c).any { it.optString("uri") == uri.toString() }) return "\"$label\" já está na biblioteca."
        try {
            cr.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: Exception) { }
        val mr = MediaMetadataRetriever()
        val ms: Long
        var kind = if ((cr.getType(uri) ?: "").startsWith("video")) "video" else "audio"
        try {
            mr.setDataSource(c, uri)
            ms = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes") kind = "video"
        } catch (e: Exception) {
            try { cr.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (x: Exception) { }
            return "\"$label\": não consegui abrir este arquivo. Se ele está só na nuvem, baixe para o celular antes."
        } finally {
            try { mr.release() } catch (x: Exception) { }
        }
        if (ms <= 0L) return "\"$label\": o celular não reconheceu este arquivo como áudio ou vídeo."
        val arr = list(c)
        arr.put(
            JSONObject().put("id", "m" + System.currentTimeMillis() + (100..999).random())
                .put("uri", uri.toString()).put("name", label).put("kind", kind).put("ms", ms)
        )
        save(c, arr)
        return null
    }

    fun remove(c: Context, id: String) {
        val out = JSONArray()
        for (e in entries(c)) {
            if (e.optString("id") == id) {
                try {
                    c.contentResolver.releasePersistableUriPermission(Uri.parse(e.optString("uri")), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (x: Exception) { }
            } else out.put(e)
        }
        save(c, out)
    }

    fun rename(c: Context, id: String, name: String) {
        val arr = list(c)
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            if (e.optString("id") == id) e.put("name", name.take(60))
        }
        save(c, arr)
    }

    fun mediaItems(c: Context): List<MediaItem> = entries(c).map { e ->
        MediaItem.Builder()
            .setMediaId(e.optString("id"))
            .setUri(Uri.parse(e.optString("uri")))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(e.optString("name"))
                    .setArtist("Alta Performance")
                    .build()
            )
            .build()
    }
}
