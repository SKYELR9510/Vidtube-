package com.silva.vidtube.data

import android.content.Context
import android.content.SharedPreferences
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Mixes y conciertos con el audio cortado por derechos de autor: YouTube deja esas partes en
 * silencio total y no avisa. Aquí se escuchan unos segundos en varios puntos del video
 * (inicio, medio y final); si alguno está en silencio absoluto, el video no se muestra en
 * ninguna lista ni entra en tu cola. En el Inicio y en «A continuación» un mix largo solo
 * aparece después de revisado ([ready]). El resultado se guarda para no repetir la revisión.
 */
object AudioCheck {
    private const val TAG = "VidtubeAudioCheck"
    /** Puntos que se escuchan, repartidos por todo el video. */
    private const val POINTS = 24
    /** Segundos que se escuchan en cada punto. */
    private const val WINDOW_US = 2_000_000L
    /** Por debajo de esto es silencio digital (lo que deja YouTube al silenciar). */
    private const val SILENT_PEAK = 0.004f
    private const val MIN_DURATION_SEC = 10 * 60L

    private val words = Regex(
        "\\b(mix|mixes|megamix|remix(es)? (en )?vivo|enganchados?|concierto|concert|en vivo|live|show completo|" +
            "full (show|concert|album|set)|álbum completo|album completo|set|sesi[oó]n|dj set|non ?stop|grandes [eé]xitos|" +
            "playlist|lo mejor de|[eé]xitos|hits|top \\d+|dj|cumbia|cumbias|salsa|bachata|merengue|reggaet[oó]n|perreo|" +
            "huaynos?|chicha|tropical|vallenato|baladas|rock|boleros?|rancheras?|cl[aá]sicos|canciones|m[uú]sica|music|karaoke|" +
            "orquesta|agrupaci[oó]n|grupo|banda)\\b",
        RegexOption.IGNORE_CASE,
    )

    private var prefs: SharedPreferences? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val pending = LinkedHashSet<String>()
    private var started = false

    private val _muted = MutableStateFlow<Set<String>>(emptySet())
    /** Videos con partes en silencio (no se muestran). */
    val muted: StateFlow<Set<String>> = _muted.asStateFlow()
    private val _cleared = MutableStateFlow<Set<String>>(emptySet())
    /**
     * Videos que ya se pueden mostrar: revisados sin silencios, o que no se pudieron escuchar
     * (estos últimos solo en esta sesión: se vuelven a intentar la próxima vez).
     */
    val cleared: StateFlow<Set<String>> = _cleared.asStateFlow()
    private val ok: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet<String>())

    fun init(context: Context) {
        val p = context.getSharedPreferences("vidtube_audiocheck", Context.MODE_PRIVATE)
        prefs = p
        val m = HashSet<String>()
        p.all.forEach { (k, v) -> if (v == "muted") m += k else if (v == "ok") ok += k }
        _muted.value = m
        _cleared.value = ok.toSet()
    }

    /**
     * ¿Se puede mostrar ya en el Inicio o en «A continuación»? Lo que no es un mix largo, sí;
     * un mix largo, solo cuando se revisó y no tiene partes en silencio.
     */
    fun ready(v: VideoItem, muted: Set<String> = _muted.value, cleared: Set<String> = _cleared.value): Boolean =
        v.url !in muted && (!isCandidate(v) || v.url in cleared)

    /** ¿Es un mix o concierto largo que conviene revisar? */
    fun isCandidate(v: VideoItem): Boolean =
        !v.isLive && v.durationSec >= MIN_DURATION_SEC && words.containsMatchIn(v.title)

    fun isMuted(url: String): Boolean = url in _muted.value

    /** Se detectó mientras sonaba: queda marcado para no volver a mostrarlo. */
    fun markMuted(url: String) {
        if (url in _muted.value) return
        ok.remove(url)
        _cleared.update { it - url }
        _muted.update { it + url }
        prefs?.edit()?.putString(url, "muted")?.apply()
    }

    /**
     * Pide revisar estos videos (los que ya se revisaron se saltan). Uno a la vez, en segundo
     * plano. Con [first] pasan delante (lo que está en pantalla o en tu cola).
     */
    fun enqueue(videos: List<VideoItem>, first: Boolean = false) {
        val add = videos.filter { isCandidate(it) && it.url !in _cleared.value && it.url !in _muted.value }.map { it.url }
        if (add.isEmpty()) return
        synchronized(pending) {
            if (first) {
                val rest = pending.filter { it !in add }
                pending.clear()
                pending.addAll(add)
                pending.addAll(rest)
            } else {
                pending.addAll(add)
            }
        }
        startWorker()
        wake.trySend(Unit)
    }

    private fun startWorker() {
        if (started) return
        started = true
        scope.launch {
            while (true) {
                // Solo cuando no suena nada y el celular está fresco: revisar audio decodifica y
                // descarga mucho, y hacerlo sin parar mientras ves un video calienta el celular
                while (!roomToWork()) delay(5_000)
                val next = synchronized(pending) { pending.firstOrNull()?.also { pending.remove(it) } }
                if (next == null) { wake.receive(); continue }
                if (next in _cleared.value || next in _muted.value) continue
                // No se toca el video que está sonando (dos lecturas a la vez del mismo enlace
                // pueden hacer que YouTube lo corte); lo revisa SilenceWatch mientras suena
                if (com.silva.vidtube.player.NowPlaying.state.value?.video?.url == next) continue
                val result = runCatching { hasSilence(next) }
                // Empezó un video o se calentó a media revisión: se deja para después
                if (result.exceptionOrNull() is Postponed) {
                    synchronized(pending) {
                        val rest = pending.toList()
                        pending.clear()
                        pending.add(next)
                        pending.addAll(rest)
                    }
                    continue
                }
                val verdict = result.onFailure { Log.w(TAG, "No se pudo revisar", it) }.getOrNull()
                when (verdict) {
                    true -> {
                        _muted.update { it + next }
                        prefs?.edit()?.putString(next, "muted")?.apply()
                        Log.i(TAG, "Audio cortado: $next")
                    }
                    false -> {
                        ok += next
                        _cleared.update { it + next }
                        prefs?.edit()?.putString(next, "ok")?.apply()
                    }
                    // No se pudo escuchar: se muestra igual (no se esconde lo que quizá está bien)
                    null -> _cleared.update { it + next }
                }
                // Respiro entre revisiones: el procesador y la red no quedan trabajando sin parar
                delay(3_000)
            }
        }
    }

    /**
     * Libre para revisar: la app está a la vista (no en segundo plano ni con la pantalla apagada),
     * no suena ningún video y el celular no está caliente ni ahorrando batería.
     */
    private suspend fun roomToWork(): Boolean {
        if (!DeviceLoad.appVisible()) return false
        if (DeviceLoad.busy()) return false
        return withContext(Dispatchers.Main) {
            val p = com.silva.vidtube.player.PlayerHolder.playerOrNull
            p == null || !p.isPlaying
        }
    }

    /** true si algún punto del video está en silencio absoluto. */
    private suspend fun hasSilence(url: String): Boolean? = withContext(Dispatchers.IO) {
        val info = Repository.stream(url)
        val audio = info.audioStreams
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && (it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL) }
            .minByOrNull { if (it.averageBitrate > 0) it.averageBitrate else Int.MAX_VALUE }
            ?: return@withContext null
        val durUs = info.duration * 1_000_000L
        if (durUs <= 0) return@withContext null
        val peaks = samplePeaks(audio.content, durUs) ?: return@withContext null
        isMutedPattern(peaks)
    }

    /** Puntos a escuchar: repartidos entre el 3 % y el 97 % (se evitan el silencio normal del arranque y del cierre). */
    internal fun points(durationUs: Long, n: Int = POINTS): List<Long> =
        (0 until n).map { i -> (durationUs * (0.03 + 0.94 * i / (n - 1))).toLong() }

    /** Decisión: un punto en silencio absoluto basta (la música en vivo nunca es silencio digital). */
    internal fun isMutedPattern(peaks: List<Float>): Boolean? {
        if (peaks.isEmpty()) return null
        return peaks.any { it < SILENT_PEAK }
    }

    /** Pico de volumen (0..1) en cada punto; null si no se pudo leer el audio. */
    private fun samplePeaks(url: String, durationUs: Long): List<Float>? {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(url, mapOf("User-Agent" to DownloaderImpl.USER_AGENT))
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            ex.selectTrack(track)
            val format = ex.getTrackFormat(track)
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()
            try {
                return points(durationUs).map { at ->
                    // Se corta en cuanto empieza a sonar un video, la app pasa a segundo plano o
                    // el celular se calienta (antes seguía hasta terminar los 24 puntos)
                    if (com.silva.vidtube.player.PlayerHolder.playingNow || !DeviceLoad.appVisible() || DeviceLoad.busy()) throw Postponed()
                    peakAt(ex, codec, at) ?: return null
                }
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
        } catch (e: Postponed) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo leer el audio", e)
            return null
        } finally {
            ex.release()
        }
    }

    private fun peakAt(ex: MediaExtractor, codec: MediaCodec, atUs: Long): Float? {
        ex.seekTo(atUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        codec.flush()
        val info = MediaCodec.BufferInfo()
        var peak = 0f
        var first = -1L
        var inputDone = false
        var guard = 0
        while (guard++ < 2_000) {
            if (!inputDone) {
                val inIdx = codec.dequeueInputBuffer(10_000)
                if (inIdx >= 0) {
                    val buf = codec.getInputBuffer(inIdx)!!
                    val size = ex.readSampleData(buf, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIdx, 0, size, ex.sampleTime, 0)
                        ex.advance()
                    }
                }
            }
            val outIdx = codec.dequeueOutputBuffer(info, 10_000)
            if (outIdx >= 0) {
                val out = codec.getOutputBuffer(outIdx)
                if (out != null && info.size > 0 && info.presentationTimeUs >= atUs) {
                    if (first < 0) first = info.presentationTimeUs
                    out.position(info.offset)
                    out.limit(info.offset + info.size)
                    val shorts = out.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    while (shorts.hasRemaining()) {
                        val v = abs(shorts.get().toInt()) / 32768f
                        if (v > peak) peak = v
                    }
                }
                val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                codec.releaseOutputBuffer(outIdx, false)
                if (end) break
                if (first >= 0 && info.presentationTimeUs - first >= WINDOW_US) break
                // Ya hay sonido claro: no hace falta escuchar más este punto
                if (peak > 0.05f && first >= 0 && info.presentationTimeUs - first >= 500_000) break
            }
        }
        return if (first < 0) null else peak
    }

    /** La revisión se interrumpió para no competir con el video ni calentar el celular. */
    private class Postponed : Exception()
}
