package com.silva.vidtube.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lo que personaliza el Inicio:
 * - Tus feeds: temas que escribes y quedan como chips propios.
 * - «No me interesa» (videos) y «No recomendar este canal».
 * - Vista previa al desplazarte.
 */
object HomePrefs {
    data class Feed(val id: String, val name: String, val query: String) {
        val chipId get() = "f:$id"
    }

    data class Preview(val enabled: Boolean = true, val wifiOnly: Boolean = true)

    private var prefs: SharedPreferences? = null

    private val _feeds = MutableStateFlow<List<Feed>>(emptyList())
    val feeds: StateFlow<List<Feed>> = _feeds.asStateFlow()

    private val _hidden = MutableStateFlow<Set<String>>(emptySet())
    /** Videos marcados con «No me interesa». */
    val hidden: StateFlow<Set<String>> = _hidden.asStateFlow()

    private val _blocked = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Canales con «No recomendar este canal» (url → nombre). */
    val blocked: StateFlow<Map<String, String>> = _blocked.asStateFlow()

    private val _preview = MutableStateFlow(Preview())
    val preview: StateFlow<Preview> = _preview.asStateFlow()

    const val MAX_FEEDS = 12
    private const val MAX_HIDDEN = 600

    fun init(context: Context) {
        val p = context.getSharedPreferences("vidtube_home", Context.MODE_PRIVATE)
        prefs = p
        _feeds.value = runCatching { parseFeeds(p.getString("feeds", "[]") ?: "[]") }.getOrDefault(emptyList())
        _hidden.value = runCatching {
            val a = JSONArray(p.getString("hidden", "[]") ?: "[]")
            (0 until a.length()).map { a.getString(it) }.toCollection(LinkedHashSet())
        }.getOrDefault(emptySet())
        _blocked.value = runCatching {
            val o = JSONObject(p.getString("blocked", "{}") ?: "{}")
            o.keys().asSequence().associateWith { o.getString(it) }
        }.getOrDefault(emptyMap())
        _preview.value = Preview(p.getBoolean("preview", true), p.getBoolean("preview_wifi", true))
    }

    // ---------- Tus feeds ----------

    /** Nombre corto para el chip a partir de lo que escribió el usuario. */
    fun nameFor(query: String): String {
        val clean = query.trim().replace(Regex("\\s+"), " ")
        val short = if (clean.length <= 22) clean else clean.take(21).trimEnd() + "…"
        return short.replaceFirstChar { it.uppercase() }
    }

    fun addFeed(query: String, name: String = nameFor(query)): Feed? {
        val q = query.trim()
        if (q.isEmpty() || _feeds.value.size >= MAX_FEEDS) return null
        val f = Feed(System.currentTimeMillis().toString(36), name.trim().ifEmpty { nameFor(q) }, q)
        _feeds.value = _feeds.value + f
        saveFeeds()
        return f
    }

    fun editFeed(id: String, query: String, name: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        _feeds.value = _feeds.value.map { if (it.id == id) it.copy(query = q, name = name.trim().ifEmpty { nameFor(q) }) else it }
        saveFeeds()
    }

    fun removeFeed(id: String) {
        _feeds.value = _feeds.value.filterNot { it.id == id }
        saveFeeds()
    }

    fun feedByChip(chipId: String): Feed? = _feeds.value.firstOrNull { it.chipId == chipId }

    private fun saveFeeds() {
        prefs?.edit()?.putString("feeds", feedsJson(_feeds.value))?.apply()
    }

    internal fun feedsJson(list: List<Feed>): String = JSONArray().apply {
        list.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("q", it.query)) }
    }.toString()

    internal fun parseFeeds(raw: String): List<Feed> {
        val a = JSONArray(raw)
        return (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            val q = o.optString("q").trim()
            if (q.isEmpty()) null else Feed(o.optString("id").ifEmpty { "f$i" }, o.optString("name").ifEmpty { nameFor(q) }, q)
        }
    }

    // ---------- No me interesa / No recomendar este canal ----------

    fun hideVideo(url: String) {
        val s = LinkedHashSet(_hidden.value)
        s.remove(url); s.add(url)
        while (s.size > MAX_HIDDEN) s.remove(s.first())
        _hidden.value = s
        prefs?.edit()?.putString("hidden", JSONArray(s.toList()).toString())?.apply()
    }

    fun unhideVideo(url: String) {
        _hidden.value = _hidden.value - url
        prefs?.edit()?.putString("hidden", JSONArray(_hidden.value.toList()).toString())?.apply()
    }

    fun blockChannel(url: String, name: String) {
        _blocked.value = _blocked.value + (url to name)
        saveBlocked()
    }

    fun unblockChannel(url: String) {
        _blocked.value = _blocked.value - url
        saveBlocked()
    }

    private fun saveBlocked() {
        val o = JSONObject()
        _blocked.value.forEach { (k, v) -> o.put(k, v) }
        prefs?.edit()?.putString("blocked", o.toString())?.apply()
    }

    /** ¿Se puede mostrar este video en el Inicio? */
    fun allowed(video: VideoItem, hidden: Set<String> = _hidden.value, blocked: Map<String, String> = _blocked.value): Boolean =
        video.url !in hidden && (video.channelUrl == null || video.channelUrl !in blocked) &&
            !AudioCheck.isMuted(video.url) && // mixes y conciertos con partes silenciadas por derechos
            !Unplayable.has(video.url) // restricción de edad (YouTube pide iniciar sesión)

    // ---------- Vista previa ----------

    fun setPreview(p: Preview) {
        _preview.value = p
        prefs?.edit()?.putBoolean("preview", p.enabled)?.putBoolean("preview_wifi", p.wifiOnly)?.apply()
    }
}
