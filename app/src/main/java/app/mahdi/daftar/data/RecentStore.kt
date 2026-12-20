package app.mahdi.daftar.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

data class RecentDoc(val uri: String, val name: String, val ext: String, val openedAt: Long, val pinned: Boolean = false)

private val Context.store by preferencesDataStore("daftar")
private val KEY = stringPreferencesKey("recents")
private val THEME = stringPreferencesKey("theme")

class RecentStore(private val ctx: Context) {
    val recents: Flow<List<RecentDoc>> = ctx.store.data.map { decode(it[KEY]) }
    val theme: Flow<String> = ctx.store.data.map { it[THEME] ?: "system" }

    suspend fun setTheme(v: String) = ctx.store.edit { it[THEME] = v }

    suspend fun touch(doc: RecentDoc) = ctx.store.edit { p ->
        val list = decode(p[KEY]).filterNot { it.uri == doc.uri }
        val old = decode(p[KEY]).firstOrNull { it.uri == doc.uri }
        p[KEY] = encode((listOf(doc.copy(pinned = old?.pinned ?: false)) + list).take(60))
    }
    suspend fun remove(uri: String) = ctx.store.edit { p -> p[KEY] = encode(decode(p[KEY]).filterNot { it.uri == uri }) }
    suspend fun togglePin(uri: String) = ctx.store.edit { p ->
        p[KEY] = encode(decode(p[KEY]).map { if (it.uri == uri) it.copy(pinned = !it.pinned) else it })
    }

    private fun encode(l: List<RecentDoc>) = JSONArray().apply {
        l.forEach { put(JSONObject().put("u", it.uri).put("n", it.name).put("e", it.ext).put("t", it.openedAt).put("p", it.pinned)) }
    }.toString()

    private fun decode(s: String?): List<RecentDoc> = runCatching {
        val a = JSONArray(s ?: "[]")
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            RecentDoc(it.getString("u"), it.getString("n"), it.optString("e"), it.optLong("t"), it.optBoolean("p"))
        }
    }.getOrDefault(emptyList())
}
