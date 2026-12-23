package com.silva.vidtube.player

import android.util.Log
import com.silva.vidtube.data.Repository
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Enlaces de YouTube que dejan de servir a mitad del video (YouTube responde 403/410).
 *
 * Antes eso llegaba al reproductor como «Error de reproducción (ERROR_CODE_IO_BAD_HTTP_STATUS)»:
 * el reproductor se detenía y la recuperación armaba todo de nuevo. Con la pantalla bloqueada
 * se quedaba ahí, porque al detenerse el reproductor Android le quita internet a la app.
 *
 * Ahora la descarga misma ([YoutubeHttpDataSource]) pide enlaces nuevos del mismo formato y
 * sigue con ellos: el reproductor solo ve una carga un poco más lenta, sin error.
 */
object StreamRefresh {
    private const val TAG = "VidtubeRefresh"
    /** Entre una renovación y otra del mismo video (si vuelve a fallar enseguida, no se insiste). */
    private const val MIN_GAP_MS = 15_000L
    /** Renovaciones como máximo por video (para no pedirle a YouTube sin fin). */
    private const val MAX_PER_VIDEO = 6
    private const val TIMEOUT_MS = 25_000L

    private data class Source(val videoUrl: String, val itag: Int, val audioTrackId: String?)

    /** Enlace (el original o uno ya renovado) → de qué video y formato es. */
    private val sources = ConcurrentHashMap<String, Source>()
    /** Enlace viejo → enlace nuevo del mismo formato. */
    private val renewed = ConcurrentHashMap<String, String>()
    private val lastRenew = ConcurrentHashMap<String, Long>()
    private val count = ConcurrentHashMap<String, Int>()
    private val locks = ConcurrentHashMap<String, Any>()

    /** Se anota cada formato que se va a reproducir (al armar la fuente). */
    fun register(stream: Stream, info: StreamInfo) {
        val itag = itagOf(stream) ?: return
        if (!stream.isUrl) return
        // Lo de videos anteriores se descarta cuando se acumula (la vista previa del Inicio
        // también anota los suyos: no deben borrar los del video que estás viendo)
        if (sources.size > 60) {
            val others = sources.filterValues { it.videoUrl != info.url }.keys
            sources.keys.removeAll(others)
            renewed.keys.removeAll(others)
        }
        sources[stream.content] = Source(info.url, itag, (stream as? AudioStream)?.audioTrackId)
    }

    /** Enlace a usar: si este ya se renovó, el nuevo (los OTF llevan «&sq=…» al final). */
    @JvmStatic
    fun current(url: String): String {
        if (renewed.isEmpty()) return url
        var u = url
        // Si se renovó más de una vez, se sigue la cadena hasta el más nuevo
        repeat(MAX_PER_VIDEO + 1) {
            val next = renewed[u] ?: renewed.entries.firstOrNull { u.startsWith(it.key) }
                ?.let { (old, new) -> new + u.substring(old.length) }
                ?: return u
            u = next
        }
        return u
    }

    /**
     * YouTube rechazó [url]: pide enlaces nuevos del video y devuelve el del mismo formato,
     * o null si no es un enlace conocido o no se pudo. Se llama desde el hilo de descarga
     * (nunca desde el principal) y espera la respuesta.
     */
    @JvmStatic
    fun renew(url: String): String? {
        val key = sources.keys.firstOrNull { url == it || url.startsWith(it) } ?: return null
        val src = sources[key] ?: return null
        val lock = locks.getOrPut(src.videoUrl) { Any() }
        synchronized(lock) {
            // Otra descarga (el audio o el video) ya lo renovó mientras esperábamos
            val already = current(url)
            if (already != url) return already
            val now = System.currentTimeMillis()
            if (now - (lastRenew[src.videoUrl] ?: 0L) < MIN_GAP_MS) return null
            if ((count[src.videoUrl] ?: 0) >= MAX_PER_VIDEO) return null
            lastRenew[src.videoUrl] = now
            count[src.videoUrl] = (count[src.videoUrl] ?: 0) + 1
            val fresh = try {
                runBlocking { withTimeout(TIMEOUT_MS) { Repository.stream(src.videoUrl, fresh = true) } }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return null
            } catch (e: Exception) {
                Log.w(TAG, "No se pudieron pedir enlaces nuevos", e)
                return null
            }
            // De una vez se renuevan todos los formatos de este video (audio y video)
            for ((oldUrl, s) in sources.entries.toList()) {
                if (s.videoUrl != src.videoUrl || renewed.containsKey(oldUrl)) continue
                val match = find(fresh, s) ?: continue
                if (match.content == oldUrl) continue
                renewed[oldUrl] = match.content
                sources[match.content] = s
            }
            val result = current(url)
            Log.i(TAG, "Enlaces renovados (formato ${src.itag}): ${if (result != url) "ok" else "sin el mismo formato"}")
            return result.takeIf { it != url }
        }
    }

    private fun find(info: StreamInfo, s: Source): Stream? {
        val all: List<Stream> = info.videoOnlyStreams + info.audioStreams + info.videoStreams
        val same = all.filter { it.isUrl && itagOf(it) == s.itag }
        return same.firstOrNull { (it as? AudioStream)?.audioTrackId == s.audioTrackId } ?: same.firstOrNull()
    }

    private fun itagOf(stream: Stream): Int? = when (stream) {
        is VideoStream -> stream.itag
        is AudioStream -> stream.itag
        else -> null
    }?.takeIf { it > 0 }
}
