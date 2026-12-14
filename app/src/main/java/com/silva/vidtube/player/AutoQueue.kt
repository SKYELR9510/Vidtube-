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
    fun refill(related: List<VideoItem>, played: Set<String>, current: String) {
        val list = _items.value
        if (list.size >= TARGET) return
        val inQueue = list.map { it.video.url }.toSet()
        val fresh = related.filter {
            !it.isLive && !it.isShort && it.durationSec > 0 &&
                it.url != current && it.url !in played && it.url !in inQueue && HomePrefs.allowed(it)
        }
        val take = if (list.isEmpty()) TARGET else minOf(PER_VIDEO, TARGET - list.size).coerceAtLeast(1)
        val added = fresh.take(take)
        _items.value = list + added.map { Entry(it, mine = false) }
        // Los mixes y conciertos se revisan: si tienen partes silenciadas, salen de la cola
        com.silva.vidtube.data.AudioCheck.enqueue(added)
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

    fun clearAuto() {
        _items.value = _items.value.filter { it.mine }
    }

    fun clear() { _items.value = emptyList() }
}
