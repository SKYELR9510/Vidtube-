package com.silva.vidtube.ui

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.silva.vidtube.data.AudioCheck
import com.silva.vidtube.data.FeedEntry
import com.silva.vidtube.data.HomeMix
import com.silva.vidtube.data.HomePrefs
import com.silva.vidtube.data.Library
import com.silva.vidtube.data.PagedResult
import com.silva.vidtube.data.Repository
import com.silva.vidtube.data.ShortsSearch
import com.silva.vidtube.data.VideoItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Carrusel «Para ti»: no se acaba y se arma con lo que vas escuchando.
 *
 * 1. Primero, lo relacionado a lo último que escuchaste (está guardado: sale al instante).
 * 2. Luego lo nuevo de tus temas y de tus suscripciones.
 * 3. Al acercarte al final se piden más: búsquedas de los canales y temas que más escuchas,
 *    y cuando se agotan, tendencias y temas generales para descubrir (sin fin).
 *
 * Cada vez que escuchas algo nuevo, lo relacionado entra justo después de la tarjeta que
 * estás viendo. Los mixes largos esperan a que se revise el audio (partes calladas por
 * derechos de autor) y los que tienen silencios no aparecen nunca.
 */
class ForYouFeed(private val scope: CoroutineScope) {
    var items by mutableStateOf<List<HomeMix.Pick>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var loaded by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** Tarjeta que está al centro del carrusel (lo nuevo entra justo después). */
    var position = 0

    /** Una fuente de videos con páginas (se le piden más cuando hace falta). */
    private class Source(val reason: String, val first: suspend () -> PagedResult) {
        var next: (suspend () -> PagedResult)? = null
        var started = false
        val done get() = started && next == null
    }

    private val sources = ArrayDeque<Source>()
    /** Mixes largos que esperan la revisión de audio antes de mostrarse. */
    private val waiting = LinkedHashMap<String, HomeMix.Pick>()
    private var job: Job? = null
    private var watchers: Job? = null
    private var discoverRound = 0

    fun loadIfNeeded() {
        if (!loaded && job?.isActive != true) start()
        if (watchers == null) watch()
    }

    fun refresh() {
        job?.cancel()
        sources.clear()
        waiting.clear()
        discoverRound = 0
        loaded = false
        start(keepShown = true)
    }

    private fun start(keepShown: Boolean = false) {
        loading = true
        error = null
        job = scope.launch {
            try {
                Library.awaitLoaded()
                val watched = watchedNow()
                // Lo guardado de la vez anterior se ve al instante mientras llega lo nuevo
                if (items.isEmpty()) {
                    com.silva.vidtube.data.FeedCache.load(CACHE)?.let { cached ->
                        items = cached.filterIsInstance<FeedEntry.Video>()
                            .filter { allowedNow(it.video, watched) }
                            .map { HomeMix.Pick(it.video, it.reason ?: "Para ti") }
                    }
                }
                // 1. Lo que acabas de escuchar (sin internet: ya está guardado)
                val listening = HomeMix.listeningOrder(Library.listening(), watched, max = 40)
                val fresh = ArrayList<HomeMix.Pick>()
                // 2. Lo nuevo de tus temas y de tus suscripciones (cada parte con tiempo máximo)
                coroutineScope {
                    val subsJob = async {
                        withTimeoutOrNull(7_000) {
                            runCatching { Repository.subscriptionFeed(Library.subscriptions.value.take(40)) }.getOrNull()
                        }.orEmpty().take(30).map { HomeMix.Pick(it, "De tus suscripciones") }
                    }
                    val topicJobs = Library.interests(2).map { interest ->
                        async {
                            withTimeoutOrNull(7_000) {
                                runCatching { Repository.freshSearch(interest.query, maxAgeDays = 120).items }.getOrNull()
                            }.orEmpty().filterIsInstance<FeedEntry.Video>()
                                .map { HomeMix.Pick(it.video, "Porque te interesa «${interest.label}»") }
                        }
                    }
                    val topics = topicJobs.map { it.await() }.reduceOrNull { a, b -> HomeMix.interleave(a, b) }.orEmpty()
                    fresh += HomeMix.interleave(topics, subsJob.await())
                }
                // Lo que escuchas manda: 2 de lo escuchado por cada 1 de temas y suscripciones
                val first = HomeMix.interleave(listening, fresh, everyA = 2)
                buildSources()
                // Lo que ya pasaste o estás viendo se queda; lo que viene se renueva
                items = if (keepShown || position > 0) items.take(position + 2) else emptyList()
                add(first)
                if (items.size < 8) pullMore(minNew = 8)
                loaded = true
                com.silva.vidtube.data.FeedCache.save(CACHE, items.take(30).map { FeedEntry.Video(it.video, it.reason) })
                if (items.isEmpty()) error = "No se pudo cargar «Para ti»."
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e("Vidtube", "Para ti", e)
                if (items.isEmpty()) error = Paged.friendly(e)
            } finally {
                loading = false
            }
        }
    }

    /** Se acerca el final del carrusel: llegan más videos. */
    fun loadMore() {
        if (loading || !loaded) return
        loading = true
        job = scope.launch {
            try {
                pullMore(minNew = 6)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w("Vidtube", "Para ti: más", e)
            } finally {
                loading = false
            }
        }
    }

    /** Pide a las fuentes, por turnos, hasta juntar [minNew] videos nuevos (o probar 4 fuentes). */
    private suspend fun pullMore(minNew: Int) {
        var added = 0
        var tries = 0
        while (added < minNew && tries < 4) {
            tries++
            if (sources.isEmpty()) addDiscoverSources()
            val s = sources.removeFirst()
            val result = runCatching {
                val call = if (!s.started) s.first else s.next ?: return@runCatching null
                withTimeoutOrNull(10_000) { call() }
            }.getOrNull()
            s.started = true
            s.next = result?.loadMore
            val videos = result?.items.orEmpty().filterIsInstance<FeedEntry.Video>()
                .map { HomeMix.Pick(it.video, s.reason) }
            added += add(videos)
            // La fuente vuelve a la fila si todavía tiene páginas
            if (!s.done && result != null) sources.addLast(s)
        }
    }

    /** Fuentes según lo que escuchas: los canales que más suenan y tus temas. */
    private fun buildSources() {
        sources.clear()
        val channels = Library.history.value.take(40)
            .filter { !it.isShort && it.channelName.isNotBlank() }
            .map { it.channelName }
            .distinct()
            .take(4)
        val topics = Library.interests(5)
        val byChannel = channels.map { ch ->
            Source("Porque escuchas a «${HomeMix.short(ch, 24)}»") { Repository.freshSearch(ch, maxAgeDays = 365) }
        }
        val byTopic = topics.map { t ->
            Source("Porque te interesa «${t.label}»") { Repository.search(t.query) }
        }
        HomeMix.interleave(byChannel, byTopic).forEach { sources.addLast(it) }
    }

    /** Sin fin: tendencias y temas generales para descubrir, por rondas. */
    private fun addDiscoverSources() {
        if (discoverRound == 0) sources.addLast(Source("Tendencia") { loadAllTrending() })
        val start = (discoverRound * 3) % DISCOVER.size
        (0 until 3).map { DISCOVER[(start + it) % DISCOVER.size] }.forEach { q ->
            sources.addLast(Source("Para descubrir") { Repository.search(q) })
        }
        discoverRound++
    }

    /** Agrega al final lo que se puede mostrar; devuelve cuántos entraron. */
    private fun add(picks: List<HomeMix.Pick>): Int {
        if (picks.isEmpty()) return 0
        val watched = watchedNow()
        val have = items.map { it.video.url }.toHashSet().also { it.addAll(waiting.keys) }
        val show = ArrayList<HomeMix.Pick>()
        val check = ArrayList<VideoItem>()
        for (p in picks) {
            if (!have.add(p.video.url) || !allowedNow(p.video, watched)) continue
            if (AudioCheck.ready(p.video)) show += p
            else { waiting[p.video.url] = p; check += p.video }
        }
        if (check.isNotEmpty()) AudioCheck.enqueue(check, first = true)
        if (show.isNotEmpty()) items = items + show
        return show.size
    }

    /** Lo que escuchas, la revisión de audio y «No me interesa» mantienen el carrusel al día. */
    private fun watch() {
        watchers = scope.launch {
            launch {
                var last = Library.listeningTick.value
                Library.listeningTick.collect { tick ->
                    if (tick == last) return@collect
                    last = tick
                    if (!loaded) return@collect
                    val newest = Library.listening().firstOrNull() ?: return@collect
                    val watched = watchedNow()
                    val picks = HomeMix.listeningOrder(listOf(newest), watched, max = 10)
                        .filter { allowedNow(it.video, watched) && AudioCheck.ready(it.video) }
                    items = HomeMix.insertAfter(items, position, picks) { it.video.url }
                }
            }
            launch {
                combine(AudioCheck.muted, AudioCheck.cleared) { m, c -> m to c }.collect { (muted, cleared) ->
                    if (items.any { it.video.url in muted }) items = items.filter { it.video.url !in muted }
                    val ready = waiting.values.filter { it.video.url in cleared && it.video.url !in muted }
                    waiting.keys.removeAll { it in muted }
                    if (ready.isNotEmpty()) {
                        ready.forEach { waiting.remove(it.video.url) }
                        items = items + ready
                    }
                }
            }
            launch {
                combine(HomePrefs.hidden, HomePrefs.blocked) { h, b -> h to b }.collect { (hidden, blocked) ->
                    val keep = items.filter { HomePrefs.allowed(it.video, hidden, blocked) }
                    if (keep.size != items.size) items = keep
                }
            }
        }
    }

    private fun watchedNow(): Set<String> = Library.history.value.map { it.url }.toHashSet()

    private fun allowedNow(v: VideoItem, watched: Set<String>) =
        HomeMix.fitsForYou(v, watched) && HomePrefs.allowed(v)

    companion object {
        private const val CACHE = "home:parati"
        /** Temas generales para seguir descubriendo cuando se acaba lo tuyo. */
        private val DISCOVER = listOf(
            "música nueva 2026", "videos virales", "documentales", "comedia", "cocina fácil",
            "fútbol mejores jugadas", "viajes", "tecnología novedades", "curiosidades del mundo",
            "conciertos en vivo", "historia", "naturaleza",
        )
    }
}

// ---------- Secciones del Inicio (Tendencias, Populares, Nuevos lanzamientos) ----------

/** Populares: lo más visto del último mes (tendencias y búsquedas generales, por vistas). */
suspend fun loadPopular(): PagedResult = coroutineScope {
    val trend = async { runCatching { loadAllTrending().items }.getOrDefault(emptyList()) }
    val searches = listOf("lo más visto", "video viral").map { q ->
        async { runCatching { Repository.freshSearch(q, maxAgeDays = 30).items }.getOrDefault(emptyList()) }
    }
    val pool = (trend.await() + searches.flatMap { it.await() })
        .filterIsInstance<FeedEntry.Video>().map { it.video }
    val list = HomeMix.popularOrder(pool)
    if (list.isEmpty()) throw Exception("Sin populares")
    PagedResult(list.map { FeedEntry.Video(it) }, null)
}

/** Nuevos lanzamientos: estrenos de los últimos 14 días, lo más nuevo primero. */
suspend fun loadNewReleases(): PagedResult = coroutineScope {
    val searches = listOf("estreno video oficial", "nuevo video oficial", "lanzamiento oficial").map { q ->
        async { runCatching { Repository.freshSearch(q, maxAgeDays = 14).items }.getOrDefault(emptyList()) }
    }
    val pool = searches.flatMap { it.await() }.filterIsInstance<FeedEntry.Video>().map { it.video }
    val list = HomeMix.newestOrder(pool)
    if (list.isEmpty()) throw Exception("Sin estrenos")
    PagedResult(list.map { FeedEntry.Video(it) }, null)
}

/** Filas de Shorts de cada sección. */
enum class ShortsKind(val query: String, val params: String) {
    TRENDING("tendencias", ShortsSearch.THIS_WEEK),
    POPULAR("viral", ShortsSearch.MOST_VIEWED),
    NEW("nuevo", ShortsSearch.TODAY),
}

suspend fun loadShortsRow(kind: ShortsKind): PagedResult {
    val list = Repository.shortsSearch(kind.query, kind.params).distinctBy { it.url }
    if (list.isEmpty()) throw Exception("Sin Shorts")
    return PagedResult(list.map { FeedEntry.Video(it) }, null)
}
