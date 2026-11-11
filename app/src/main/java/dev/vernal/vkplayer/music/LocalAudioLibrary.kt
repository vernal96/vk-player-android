package dev.vernal.vkplayer.music

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject

data class LocalTrack(val uri: String, val title: String)

class LocalAudioLibrary(private val context: Context) {
    private val prefs = context.getSharedPreferences("local_audio", Context.MODE_PRIVATE)

    fun list(): List<LocalTrack> {
        val saved = prefs.getString("tracks", "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(saved)
            (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                LocalTrack(item.getString("uri"), item.getString("title"))
            }
        }.getOrDefault(emptyList())
    }

    fun add(uris: List<Uri>): List<LocalTrack> {
        val entries = list().associateByTo(LinkedHashMap()) { it.uri }
        uris.forEach { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val title = context.contentResolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: "Аудиофайл"
            entries[uri.toString()] = LocalTrack(uri.toString(), title)
        }
        val result = entries.values.toList()
        val json = JSONArray().apply {
            result.forEach { put(JSONObject().put("uri", it.uri).put("title", it.title)) }
        }
        prefs.edit().putString("tracks", json.toString()).apply()
        return result
    }

    fun clear() {
        list().forEach {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    Uri.parse(it.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        prefs.edit().remove("tracks").apply()
    }
}
