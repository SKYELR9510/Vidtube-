package com.silva.vidtube.player

import com.silva.vidtube.data.HomePrefs
import com.silva.vidtube.data.VideoItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Cola infinita: se arma sola con lo relacionado a lo que vas viendo o escuchando,
 * y nunca se acaba (cada video nuevo agrega más). Los que agregas con «Reproducir después»
 * van primero y se respetan aunque cambies de video.
 */
object AutoQueue {
    data class Entry(val video: VideoItem, val mine: Boolean)

    /** Cuántos videos se mantienen preparados por delante. */
    const val TARGET = 12
    /** Cuántos relacionados aporta cada video (así la cola mezcla, no se va por una sola rama). */
    private const val PER_VIDEO = 4

    private val _items = MutableStateFlow<List<Entry>>(emptyList())
    val items: StateFlow<List<Entry>> = _items.asStateFlow()

    fun next(): VideoItem? = _items.value.firstOrNull()?.video

    /**
     * Se abrió [video]. Si era el primero de la cola, se quita (la cola sigue);
     * si el usuario eligió otro, se descartan los automáticos y se conservan los suyos.
     */
    fun onOpened(video: VideoItem) {
        val list = _items.value
        _items.value = when {
            list.firstOrNull()?.video?.url == video.url -> list.drop(1)
            else -> list.filter { it.mine && it.video.url != video.url }
        }
    }

    /**
     * Rellena con los relacionados del video actual. [played] evita repetir lo ya visto.
     */
    fun refill(related: List<VideoItem>, played: Set<String>, current: String, currentTitle: String = "") {
        val list = _items.value
        if (list.size >= TARGET) return
        val inQueue = list.map { it.video.url }.toSet()
        // Variedad: nada de la misma canción en otra versión, y como mucho 2 del mismo canal
        val seenTitles = (list.map { words(it.video.title) } + listOf(words(currentTitle))).toMutableList()
        val perChannel = list.groupingBy { it.video.channelName }.eachCount().toMutableMap()
        val fresh = related.filter {
            !it.isLive && !it.isShort && it.durationSec > 0 &&
                it.url != current && it.url !in played && it.url !in inQueue && HomePrefs.allowed(it)
        }.filter { v ->
            val w = words(v.title)
            val dup = seenTitles.any { similar(it, w) }
            val many = (perChannel[v.channelName] ?: 0) >= 2
            if (!dup && !many) {
                seenTitles += w
                perChannel[v.channelName] = (perChannel[v.channelName] ?: 0) + 1
            }
            !dup && !many
        }
        val take = if (list.isEmpty()) TARGET else minOf(PER_VIDEO, TARGET - list.size).coerceAtLeast(1)
        val added = fresh.take(take)
        _items.value = list + added.map { Entry(it, mine = false) }
        // Los mixes y conciertos se revisan: si tienen partes silenciadas, salen de la cola
        com.silva.vidtube.data.AudioCheck.enqueue(added, first = true)
    }

    private val noise = setOf(
        "video", "oficial", "official", "videoclip", "clip", "audio", "lyrics", "letra", "hd", "4k", "en", "vivo",
        "live", "feat", "ft", "the", "de", "la", "el", "los", "las", "y", "con", "mv", "music",
    )

    /** Palabras que identifican un título (sin acentos, símbolos ni relleno como «video oficial»). */
    internal fun words(title: String): Set<String> =
        java.text.Normalizer.normalize(title.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .split(Regex("[^a-z0-9]+"))
            .map { it.trimEnd('e').ifEmpty { it } } // «rheneé»/«rhenné»/«rene» → misma raíz
            .map { it.replace(Regex("(.)\\1+"), "$1") }
            .filter { it.length >= 2 && it !in noise }
            .toSet()

    /** Mismo tema: comparten la mayoría de sus palabras clave. */
    internal fun similar(a: Set<String>, b: Set<String>): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        val common = a.intersect(b).size
        return common.toDouble() / minOf(a.size, b.size) >= 0.6
    }

    /** «Reproducir después»: va detrás de los demás que elegiste tú, antes que los automáticos. */
    fun playLater(video: VideoItem) {
        val list = _items.value.filter { it.video.url != video.url }
        val mineCount = list.takeWhile { it.mine }.size
        _items.value = list.take(mineCount) + Entry(video, mine = true) + list.drop(mineCount)
    }

    fun remove(url: String) {
        _items.value = _items.value.filter { it.video.url != url }
    }

    /** Sube un video al primer lugar (se reproduce a continuación). */
    fun moveToFront(url: String) {
        val e = _items.value.firstOrNull { it.video.url == url } ?: return
        _items.value = listOf(e.copy(mine = true)) + _items.value.filter { it.video.url != url }
    }

    /** Quita los automáticos con audio cortado (los que agregaste tú se respetan). */
    fun dropMuted(muted: Set<String>) {
        if (_items.value.any { !it.mine && it.video.url in muted }) {
            _items.value = _items.value.filter { it.mine || it.video.url !in muted }
        }
    }

    /** Quita los que YouTube no deja ver sin iniciar sesión (también los tuyos: no se pueden ver). */
    fun dropUnplayable(hidden: Set<String>) {
        if (_items.value.any { it.video.url in hidden }) {
            _items.value = _items.value.filter { it.video.url !in hidden }
        }
    }

    fun clearAuto() {
        _items.value = _items.value.filter { it.mine }
    }

    fun clear() { _items.value = emptyList() }
}
