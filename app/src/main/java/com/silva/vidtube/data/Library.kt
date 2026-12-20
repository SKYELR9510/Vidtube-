package com.silva.vidtube.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Todo lo personal se guarda solo en el celular: suscripciones, historial, ver más tarde y ajustes. */
object Library {
    private lateinit var prefs: SharedPreferences
    /** Posiciones aparte: se guardan cada 10 s y así no se reescribe todo el historial cada vez. */
    private lateinit var posPrefs: SharedPreferences

    /**
     * Todo lo que se lee y escribe en disco pasa por un solo hilo de fondo, en orden:
     * la pantalla nunca espera a que se convierta el historial a JSON ni a que se escriba el archivo.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /** Se completa cuando terminó de leerse lo guardado (se lee en segundo plano al abrir la app). */
    private val loaded = CompletableDeferred<Unit>()

    /** Para cargas en segundo plano (Inicio, Suscripciones…): espera sin bloquear. */
    suspend fun awaitLoaded() = loaded.await()

    /**
     * Para las funciones normales: si alguien las usa en los primeros milisegundos (antes de
     * terminar de leer), espera a la lectura para no pisar lo guardado. Luego no cuesta nada.
     */
    private fun ensureLoaded() {
        if (!loaded.isCompleted) runBlocking { loaded.await() }
    }

    private val pending = java.util.concurrent.ConcurrentHashMap<String, Pair<SharedPreferences, () -> String>>()
    /** Hay una escritura programada (se apaga justo antes de escribir: lo que llegue después programa otra). */
    private val flushScheduled = java.util.concurrent.atomic.AtomicBoolean(false)

    private val _subscriptions = MutableStateFlow<List<ChannelItem>>(emptyList())
    val subscriptions: StateFlow<List<ChannelItem>> = _subscriptions.asStateFlow()

    private val _history = MutableStateFlow<List<VideoItem>>(emptyList())
    val history: StateFlow<List<VideoItem>> = _history.asStateFlow()

    private val _watchLater = MutableStateFlow<List<VideoItem>>(emptyList())
    val watchLater: StateFlow<List<VideoItem>> = _watchLater.asStateFlow()

    private val _liked = MutableStateFlow<List<VideoItem>>(emptyList())
    /** Videos que me gustan (botón 👍 del reproductor). */
    val liked: StateFlow<List<VideoItem>> = _liked.asStateFlow()

    private val _disliked = MutableStateFlow<Set<String>>(emptySet())
    /** Videos marcados con 👎 (solo se guarda el enlace, para que la marca siga al volver). */
    val disliked: StateFlow<Set<String>> = _disliked.asStateFlow()

    private val _settings = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private val _searches = MutableStateFlow<List<String>>(emptyList())
    val searches: StateFlow<List<String>> = _searches.asStateFlow()

    /** Se usa desde el hilo principal; la lectura inicial (en otro hilo) va sincronizada. */
    private val positions = LinkedHashMap<String, Long>()

    /** Grupos de videos relacionados a lo último que viste (para el Inicio "Para ti"). */
    private var recommendationBatches: List<List<VideoItem>> = emptyList()

    data class Settings(
        val quality: Int = 720,
        val backgroundPlay: Boolean = true,
        val pictureInPicture: Boolean = true,
        val saveHistory: Boolean = true,
        val autoplay: Boolean = true,
        /** Modo claro opcional (por defecto la app es oscura). */
        val lightMode: Boolean = false,
    )

    fun init(context: Context) {
        prefs = context.getSharedPreferences("vidtube_library", Context.MODE_PRIVATE)
        posPrefs = context.getSharedPreferences("vidtube_positions", Context.MODE_PRIVATE)
        // Solo los ajustes hacen falta antes del primer cuadro (tema claro/oscuro, calidad…)
        _settings.value = Settings(
            quality = prefs.getInt("quality", 720),
            backgroundPlay = prefs.getBoolean("background_play", true),
            pictureInPicture = prefs.getBoolean("pip", true),
            saveHistory = prefs.getBoolean("save_history", true),
            autoplay = prefs.getBoolean("autoplay", true),
            lightMode = prefs.getBoolean("light_mode", false),
        )
        // Listas e historial: se leen y convierten en segundo plano
        io.launch {
            try { loadAll() } finally { loaded.complete(Unit) }
        }
    }

    private fun loadAll() {
        _subscriptions.value = readArray("subscriptions").map { ChannelItem.fromJson(it) }
        _history.value = readArray("history").map { VideoItem.fromJson(it) }
        _watchLater.value = readArray("watch_later").map { VideoItem.fromJson(it) }
        _liked.value = readArray("liked").map { VideoItem.fromJson(it) }
        _disliked.value = runCatching {
            val arr = JSONArray(prefs.getString("disliked", "[]") ?: "[]")
            (0 until arr.length()).map { arr.getString(it) }.toSet()
        }.getOrDefault(emptySet())
        _searches.value = runCatching {
            val arr = JSONArray(prefs.getString("searches", "[]") ?: "[]")
            (0 until arr.length()).map { arr.getString(it) }
        }.getOrDefault(emptyList())
        recommendationBatches = runCatching {
            val arr = JSONArray(prefs.getString("recommendations", "[]") ?: "[]")
            (0 until arr.length()).map { i ->
                val b = arr.getJSONArray(i)
                (0 until b.length()).map { VideoItem.fromJson(b.getJSONObject(it)) }
            }
        }.getOrDefault(emptyList())
        // Versiones anteriores guardaban las posiciones junto al historial: se mudan una vez
        val legacy = prefs.getString("positions", null)
        val rawPositions = posPrefs.getString("positions", null) ?: legacy ?: "{}"
        runCatching {
            val o = JSONObject(rawPositions)
            synchronized(positions) { o.keys().forEach { positions[it] = o.getLong(it) } }
        }
        if (legacy != null) {
            posPrefs.edit().putString("positions", rawPositions).apply()
            prefs.edit().remove("positions").apply()
        }
    }

    /**
     * Guarda en segundo plano y agrupa: si la misma lista cambia varias veces seguidas,
     * se convierte y escribe una sola vez (como mucho cada 1,5 s).
     */
    private fun persist(p: SharedPreferences, key: String, produce: () -> String) {
        pending[key] = p to produce
        if (!flushScheduled.compareAndSet(false, true)) return
        io.launch {
            delay(1_500)
            flushScheduled.set(false)
            flushPending()
        }
    }

    private fun flushPending() {
        val byFile = HashMap<SharedPreferences, SharedPreferences.Editor>()
        pending.keys.toList().forEach { k ->
            val (p, produce) = pending.remove(k) ?: return@forEach
            val text = runCatching { produce() }.getOrNull() ?: return@forEach
            byFile.getOrPut(p) { p.edit() }.putString(k, text)
        }
        byFile.values.forEach { it.apply() }
    }

    /** Escribe ya lo pendiente (al salir de la app, para no perder lo último). */
    fun flushNow() {
        if (pending.isEmpty()) return
        io.launch { flushPending() }
    }

    // ---------- Suscripciones ----------
    fun isSubscribed(url: String?): Boolean {
        ensureLoaded()
        return url != null && _subscriptions.value.any { sameChannel(it.url, url) }
    }

    fun toggleSubscription(channel: ChannelItem) {
        ensureLoaded()
        val current = _subscriptions.value
        _subscriptions.value = if (current.any { sameChannel(it.url, channel.url) }) {
            current.filterNot { sameChannel(it.url, channel.url) }
        } else {
            (current + channel).sortedBy { it.name.lowercase() }
        }
        val list = _subscriptions.value
        persist(prefs, "subscriptions") { JSONArray().apply { list.forEach { put(it.toJson()) } }.toString() }
    }

    private fun sameChannel(a: String, b: String) =
        a.trimEnd('/').substringAfterLast('/') == b.trimEnd('/').substringAfterLast('/')

    // ---------- Historial ----------
    fun addToHistory(video: VideoItem) {
        if (!_settings.value.saveHistory) return
        ensureLoaded()
        _history.value = (listOf(video) + _history.value.filterNot { it.url == video.url }).take(300)
        writeVideos("history", _history.value)
    }

    fun removeFromHistory(url: String) {
        ensureLoaded()
        _history.value = _history.value.filterNot { it.url == url }
        writeVideos("history", _history.value)
    }

    fun clearHistory() {
        ensureLoaded()
        _history.value = emptyList()
        _searches.value = emptyList()
        recommendationBatches = emptyList()
        synchronized(positions) { positions.clear() }
        persist(prefs, "searches") { "[]" }
        persist(prefs, "recommendations") { "[]" }
        persist(posPrefs, "positions") { "{}" }
        writeVideos("history", emptyList())
    }

    // ---------- Recomendaciones "Para ti" ----------
    fun addRecommendations(related: List<VideoItem>) {
        if (!_settings.value.saveHistory) return
        val batch = related.filter { !it.isLive && !it.isShort && it.durationSec != 0L }.take(15)
        if (batch.isEmpty()) return
        ensureLoaded()
        recommendationBatches = (listOf(batch) + recommendationBatches).take(12)
        val snapshot = recommendationBatches
        persist(prefs, "recommendations") {
            val arr = JSONArray()
            snapshot.forEach { b ->
                val inner = JSONArray()
                b.forEach { inner.put(it.toJson()) }
                arr.put(inner)
            }
            arr.toString()
        }
    }

    /**
     * Mezcla las recomendaciones: toma por turnos de cada grupo (los más recientes primero)
     * y quita lo que ya viste.
     */
    fun forYou(seed: Long): List<VideoItem> {
        ensureLoaded()
        val watched = _history.value.map { it.url }.toHashSet()
        val random = java.util.Random(seed)
        val queues = recommendationBatches.map { b ->
            // Fuera lo de hace más de 2 años; lo más nuevo primero
            val fresh = b.filter { it.url !in watched && (it.ageDays ?: 0) <= 730 }
            ArrayDeque(fresh.shuffled(random).sortedBy { (it.ageDays ?: 365) / 90 })
        }
        val out = LinkedHashMap<String, VideoItem>()
        while (queues.any { it.isNotEmpty() } && out.size < 80) {
            queues.forEach { q -> q.removeFirstOrNull()?.let { out.putIfAbsent(it.url, it) } }
        }
        return out.values.toList()
    }

    // ---------- Intereses (para las categorías del Inicio y los Shorts) ----------
    data class Interest(val label: String, val query: String)

    /**
     * Lo que más te interesa según tus búsquedas recientes y los canales que más ves.
     * Ej.: buscaste "cumbia" → categoría "Cumbia"; ves mucho a "Orquesta La Bella Luz" → esa.
     */
    fun interests(max: Int = 5): List<Interest> {
        ensureLoaded()
        val out = LinkedHashMap<String, Interest>()
        _searches.value.take(8).forEach { q ->
            val clean = q.trim()
            if (clean.length >= 3) {
                val label = clean.replaceFirstChar { it.uppercase() }.take(24)
                out.putIfAbsent(clean.lowercase(), Interest(label, clean))
            }
        }
        _history.value.take(60)
            .filter { it.channelName.isNotBlank() }
            .groupingBy { it.channelName }
            .eachCount()
            .filter { it.value >= 2 }
            .entries.sortedByDescending { it.value }
            .take(3)
            .forEach { (name, _) -> out.putIfAbsent(name.lowercase(), Interest(name.take(24), name)) }
        return out.values.take(max)
    }

    // ---------- Búsquedas recientes ----------
    fun addSearch(query: String) {
        if (!_settings.value.saveHistory) return
        ensureLoaded()
        _searches.value = (listOf(query) + _searches.value.filterNot { it.equals(query, true) }).take(15)
        val list = _searches.value
        persist(prefs, "searches") { JSONArray().apply { list.forEach { put(it) } }.toString() }
    }

    /** Borra una sola búsqueda reciente (botón ✕ de la lista). */
    fun removeSearch(query: String) {
        ensureLoaded()
        _searches.value = _searches.value.filterNot { it.equals(query, true) }
        val list = _searches.value
        persist(prefs, "searches") { JSONArray().apply { list.forEach { put(it) } }.toString() }
    }

    // ---------- Ver más tarde ----------
    fun isInWatchLater(url: String): Boolean {
        ensureLoaded()
        return _watchLater.value.any { it.url == url }
    }

    fun toggleWatchLater(video: VideoItem): Boolean {
        ensureLoaded()
        val added = !isInWatchLater(video.url)
        _watchLater.value = if (added) listOf(video) + _watchLater.value
        else _watchLater.value.filterNot { it.url == video.url }
        writeVideos("watch_later", _watchLater.value)
        return added
    }

    fun isLiked(url: String): Boolean {
        ensureLoaded()
        return _liked.value.any { it.url == url }
    }

    fun toggleLike(video: VideoItem): Boolean {
        ensureLoaded()
        val added = !isLiked(video.url)
        _liked.value = if (added) listOf(video) + _liked.value else _liked.value.filterNot { it.url == video.url }
        writeVideos("liked", _liked.value)
        if (added && video.url in _disliked.value) {
            _disliked.value = _disliked.value - video.url
            val list = _disliked.value
            persist(prefs, "disliked") { JSONArray().apply { list.forEach { put(it) } }.toString() }
        }
        return added
    }

    /** Marca o quita 👎. Devuelve true si quedó marcado. Marcarlo quita el 👍. */
    fun toggleDislike(video: VideoItem): Boolean {
        ensureLoaded()
        val added = video.url !in _disliked.value
        _disliked.value = if (added) (_disliked.value + video.url).toList().takeLast(500).toSet()
        else _disliked.value - video.url
        if (added && isLiked(video.url)) toggleLike(video)
        val list = _disliked.value
        persist(prefs, "disliked") { JSONArray().apply { list.forEach { put(it) } }.toString() }
        return added
    }

    // ---------- Posición de reproducción (continuar donde te quedaste) ----------
    fun position(url: String): Long {
        ensureLoaded()
        return synchronized(positions) { positions[url] } ?: 0L
    }

    fun savePosition(url: String, positionMs: Long, durationMs: Long) {
        ensureLoaded()
        val snapshot = synchronized(positions) {
            // Si ya casi terminó, al volver empieza desde el inicio
            if (durationMs > 0 && positionMs > durationMs - 15_000) positions.remove(url)
            else if (positionMs > 5_000) positions[url] = positionMs
            while (positions.size > 400) positions.remove(positions.keys.first())
            LinkedHashMap(positions)
        }
        persist(posPrefs, "positions") {
            val o = JSONObject()
            snapshot.forEach { (k, v) -> o.put(k, v) }
            o.toString()
        }
    }

    // ---------- Ajustes ----------
    fun updateSettings(transform: (Settings) -> Settings) {
        val s = transform(_settings.value)
        _settings.value = s
        prefs.edit()
            .putInt("quality", s.quality)
            .putBoolean("background_play", s.backgroundPlay)
            .putBoolean("pip", s.pictureInPicture)
            .putBoolean("save_history", s.saveHistory)
            .putBoolean("autoplay", s.autoplay)
            .putBoolean("light_mode", s.lightMode)
            .apply()
    }

    // ---------- Sincronización de cuenta ----------

    /** Lo personal tal como está ahora (para compararlo con lo ya sincronizado). */
    suspend fun syncSnapshot(): SyncCore.Local {
        awaitLoaded()
        return SyncCore.Local(
            subs = _subscriptions.value, hist = _history.value, later = _watchLater.value, liked = _liked.value,
            disliked = _disliked.value, positions = synchronized(positions) { LinkedHashMap(positions) },
            searches = _searches.value, speeds = PlaybackPrefs.speeds.value,
        )
    }

    /** Pone lo mezclado de la sincronización (solo toca y guarda lo que cambió). */
    fun applySync(l: SyncCore.Local) {
        ensureLoaded()
        if (_subscriptions.value != l.subs) {
            _subscriptions.value = l.subs
            persist(prefs, "subscriptions") { JSONArray().apply { l.subs.forEach { put(it.toJson()) } }.toString() }
        }
        if (_history.value != l.hist) { _history.value = l.hist; writeVideos("history", l.hist) }
        if (_watchLater.value != l.later) { _watchLater.value = l.later; writeVideos("watch_later", l.later) }
        if (_liked.value != l.liked) { _liked.value = l.liked; writeVideos("liked", l.liked) }
        if (_disliked.value != l.disliked) {
            _disliked.value = l.disliked
            persist(prefs, "disliked") { JSONArray().apply { l.disliked.forEach { put(it) } }.toString() }
        }
        if (_searches.value != l.searches) {
            _searches.value = l.searches
            persist(prefs, "searches") { JSONArray().apply { l.searches.forEach { put(it) } }.toString() }
        }
        val posChanged = synchronized(positions) {
            if (positions == l.positions) false else { positions.clear(); positions.putAll(l.positions); true }
        }
        if (posChanged) {
            val snap = LinkedHashMap(l.positions)
            persist(posPrefs, "positions") { JSONObject().apply { snap.forEach { (k, v) -> put(k, v) } }.toString() }
        }
        PlaybackPrefs.replaceSpeeds(l.speeds)
    }

    /** Borra lo personal de este dispositivo (al cambiar de cuenta o cerrar sesión borrando datos). */
    fun clearLocal() {
        ensureLoaded()
        applySync(SyncCore.Local())
        recommendationBatches = emptyList()
        persist(prefs, "recommendations") { "[]" }
        flushNow()
    }

    private fun readArray(key: String): List<JSONObject> = runCatching {
        val arr = JSONArray(prefs.getString(key, "[]") ?: "[]")
        (0 until arr.length()).map { arr.getJSONObject(it) }
    }.getOrDefault(emptyList())

    /** La lista es inmutable: se puede convertir a JSON en el hilo de fondo sin copiarla. */
    private fun writeVideos(key: String, items: List<VideoItem>) =
        persist(prefs, key) { JSONArray().apply { items.forEach { put(it.toJson()) } }.toString() }
}
