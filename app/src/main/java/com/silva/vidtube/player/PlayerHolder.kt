package com.silva.vidtube.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.audio.AudioAttributes
import com.google.android.exoplayer2.source.MediaSource
import com.google.android.exoplayer2.source.MergingMediaSource
import com.google.android.exoplayer2.source.ProgressiveMediaSource
import com.google.android.exoplayer2.source.dash.DashMediaSource
import com.google.android.exoplayer2.source.dash.DefaultDashChunkSource
import com.google.android.exoplayer2.source.dash.manifest.DashManifestParser
import com.google.android.exoplayer2.source.hls.HlsMediaSource
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeOtfDashManifestCreator
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeProgressiveDashManifestCreator
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.ByteArrayInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Un único reproductor para toda la app (pantalla de video, mini reproductor,
 * imagen en imagen y segundo plano comparten el mismo).
 */
object PlayerHolder {
    private const val TAG = "VidtubePlayer"

    private var _player: ExoPlayer? = null

    fun player(context: Context): ExoPlayer {
        _player?.let { return it }
        // El audio pasa por SilenceWatch (solo escucha): detecta partes silenciadas por derechos.
        // «Saltar silencios» usa un recorte suave propio (el de fábrica corta respiraciones y
        // notas suaves, y deja la reproducción entrecortada).
        val renderers = object : com.google.android.exoplayer2.DefaultRenderersFactory(context.applicationContext) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
                enableOffload: Boolean,
            ): com.google.android.exoplayer2.audio.AudioSink =
                com.google.android.exoplayer2.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessorChain(
                        com.google.android.exoplayer2.audio.DefaultAudioSink.DefaultAudioProcessorChain(
                            arrayOf<com.google.android.exoplayer2.audio.AudioProcessor>(
                                com.google.android.exoplayer2.audio.TeeAudioProcessor(SilenceWatch)
                            ),
                            gentleSilenceSkipper(),
                            com.google.android.exoplayer2.audio.SonicAudioProcessor(),
                        )
                    )
                    .build()
        }
        val p = ExoPlayer.Builder(context.applicationContext, renderers)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            // Arranca apenas hay 1 s cargado y sigue llenando el búfer. Si se queda cargando a
            // mitad del video, junta 5 s antes de seguir (con 2,5 s se volvía a parar enseguida
            // y la reproducción quedaba entrecortada).
            .setLoadControl(
                com.google.android.exoplayer2.DefaultLoadControl.Builder()
                    .setBufferDurationsMs(30_000, 60_000, 1_000, 5_000)
                    .build()
            )
            // Mantiene CPU y WiFi despiertos con la pantalla apagada mientras reproduce
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        // Si el servicio (notificación + sesión del carro) se cerró mientras estaba en pausa,
        // lo volvemos a levantar en cuanto se reanuda la reproducción con ▶.
        val appContext = context.applicationContext
        p.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playingNow = isPlaying
                if (isPlaying && !shortsMode && !PlaybackService.running) startService(appContext)
            }
        })
        p.addAnalyticsListener(object : com.google.android.exoplayer2.analytics.AnalyticsListener {
            override fun onLoadError(
                eventTime: com.google.android.exoplayer2.analytics.AnalyticsListener.EventTime,
                loadEventInfo: com.google.android.exoplayer2.source.LoadEventInfo,
                mediaLoadData: com.google.android.exoplayer2.source.MediaLoadData,
                error: java.io.IOException,
                wasCanceled: Boolean,
            ) {
                lastLoadError = describe(error)
                Log.w(TAG, "Error de carga: $lastLoadError", error)
            }
        })
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subtitlesOn.value)
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, videoHidden)
            .build()
        _player = p
        return p
    }

    val playerOrNull: ExoPlayer? get() = _player

    /** ¿Está sonando algo? (se puede leer desde cualquier hilo, a diferencia del reproductor) */
    @Volatile
    var playingNow = false
        private set

    /**
     * «Saltar silencios» suave: solo recorta pausas de 0,4 s o más que estén de verdad calladas
     * (por debajo de unos -42 dB) y deja 0,15 s a cada lado, así no se comen respiraciones,
     * finales de nota ni las transiciones de un mix. El silencio total que deja YouTube al
     * cortar canciones por derechos también cae aquí.
     */
    private fun gentleSilenceSkipper() = com.google.android.exoplayer2.audio.SilenceSkippingAudioProcessor(
        /* minimumSilenceDurationUs = */ 400_000L,
        /* paddingSilenceUs = */ 150_000L,
        /* silenceThresholdLevel = */ 256.toShort(),
    )

    // Fábricas de datos específicas de YouTube (evitan el estrangulamiento de velocidad)
    private val ytDash = YoutubeHttpDataSource.Factory()
        .setRangeParameterEnabled(true)
        .setRnParameterEnabled(true)
    private val ytProgressive = YoutubeHttpDataSource.Factory()
        .setRangeParameterEnabled(false)
        .setRnParameterEnabled(true)
    private val ytHls = YoutubeHttpDataSource.Factory()
        .setRangeParameterEnabled(false)
        .setRnParameterEnabled(false)

    /** Alturas disponibles para el menú de calidad. */
    fun availableQualities(info: StreamInfo): List<Int> {
        val heights = (info.videoOnlyStreams + info.videoStreams)
            .map { it.height }
            .filter { it > 0 }
        return heights.distinct().sortedDescending()
    }

    /**
     * Prepara y reproduce el video con la calidad pedida.
     * La fuente se arma en segundo plano porque algunos formatos necesitan consultar a YouTube.
     */
    /** true mientras se ven Shorts: sin notificación ni segundo plano, en bucle. */
    @Volatile
    var shortsMode = false

    /** Reproduce un Short: en bucle, sin servicio en segundo plano. */
    suspend fun playShort(context: Context, info: StreamInfo) {
        Chapters.set(emptyList())
        sourceMode = 0
        lastLoadError = null
        val source = withContext(Dispatchers.IO) { buildSource(info, 720) }
        val p = player(context)
        shortsMode = true
        _player?.let { it.setPlaybackSpeed(1f); it.skipSilenceEnabled = false }
        p.repeatMode = Player.REPEAT_MODE_ONE
        p.setMediaSource(source, 0L)
        p.prepare()
        p.playWhenReady = true
    }

    fun stopShorts(context: Context) {
        if (!shortsMode) return
        shortsMode = false
        _player?.let {
            it.repeatMode = Player.REPEAT_MODE_OFF
            it.stop()
            it.clearMediaItems()
        }
    }

    suspend fun play(context: Context, info: StreamInfo, quality: Int, startMs: Long) {
        Chapters.set(Chapters.from(info))
        sourceMode = 0
        lastLoadError = null
        val source = withContext(Dispatchers.IO) { buildSource(info, quality) }
        val p = player(context)
        shortsMode = false
        p.repeatMode = Player.REPEAT_MODE_OFF
        p.setMediaSource(source, startMs)
        p.prepare()
        p.playWhenReady = true
        startService(context)
    }

    /**
     * Reproduce un enlace propio (Drive, Dropbox, .mp4, .m3u8…) en el mismo reproductor.
     * Se usa un acceso HTTP normal (no el de YouTube) que sigue redirecciones.
     */
    /**
     * Identidades con las que se piden las señales directas. Muchos servidores IPTV rechazan
     * (403) a ciertos reproductores: si uno falla, se prueba el siguiente.
     */
    private val directAgents = listOf(
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36",
        "VLC/3.0.20 LibVLC/3.0.20",
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36",
        "okhttp/4.12.0",
    )
    val directAgentCount get() = directAgents.size

    /** Código HTTP de un error de reproducción (403, 404…), o null si no fue un error HTTP. */
    fun httpStatusOf(e: Throwable?): Int? {
        var c: Throwable? = e
        while (c != null) {
            if (c is com.google.android.exoplayer2.upstream.HttpDataSource.InvalidResponseCodeException) return c.responseCode
            c = c.cause
        }
        return null
    }

    /**
     * Reproduce un enlace propio o del panel (Drive, Dropbox, .mp4, .m3u8…) en el mismo reproductor.
     * Acepta cabeceras al estilo IPTV (`enlace|User-Agent=…&Referer=…`). [agent] elige la identidad
     * con que se pide (si el enlace no trae su propio User-Agent); la 2.ª y siguientes envían
     * también Referer y Origin del mismo sitio, que algunos servidores exigen.
     */
    fun playDirect(context: Context, rawUrl: String, startMs: Long, agent: Int = 0) {
        // Un enlace propio no hereda la velocidad guardada del canal anterior
        _player?.let { it.setPlaybackSpeed(1f); it.skipSilenceEnabled = false }
        Chapters.set(emptyList())
        subtitleLanguage.value = null
        sourceMode = 0
        lastLoadError = null
        val (url, linkHeaders) = com.silva.vidtube.data.UserLinks.splitHeaders(rawUrl)
        val headers = LinkedHashMap<String, String>()
        StreamSniffer.pendingHeaders[rawUrl]?.let { headers.putAll(it) }
        if (agent >= 2 && linkHeaders["Referer"] == null) {
            val u = Uri.parse(url)
            if (u.scheme != null && u.host != null) {
                val origin = "${u.scheme}://${u.host}" + (if (u.port > 0) ":${u.port}" else "")
                headers["Referer"] = "$origin/"
                headers["Origin"] = origin
            }
        }
        headers.putAll(linkHeaders.filterKeys { it != "User-Agent" })
        val http = com.google.android.exoplayer2.upstream.DefaultHttpDataSource.Factory()
            .setUserAgent(linkHeaders["User-Agent"] ?: directAgents[agent.coerceIn(0, directAgents.lastIndex)])
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
        if (headers.isNotEmpty()) http.setDefaultRequestProperties(headers)
        val item = MediaItem.fromUri(Uri.parse(url))
        val path = Uri.parse(url).path.orEmpty().lowercase()
        val source = when {
            path.endsWith(".m3u8") || path.endsWith(".m3u") || url.contains("m3u8", ignoreCase = true) ->
                HlsMediaSource.Factory(http).setAllowChunklessPreparation(true).createMediaSource(item)
            path.endsWith(".mpd") ->
                DashMediaSource.Factory(DefaultDashChunkSource.Factory(http), http).createMediaSource(item)
            // .mp4, .ts (canales IPTV en MPEG-TS), .mkv…
            else -> ProgressiveMediaSource.Factory(http).createMediaSource(item)
        }
        val p = player(context)
        shortsMode = false
        p.repeatMode = Player.REPEAT_MODE_OFF
        p.setMediaSource(source, startMs)
        p.prepare()
        p.playWhenReady = true
        startService(context)
    }

    /** Cambia la calidad manteniendo la posición. */
    suspend fun changeQuality(context: Context, info: StreamInfo, quality: Int) {
        val source = withContext(Dispatchers.IO) { buildSource(info, quality) }
        val p = player(context)
        val pos = p.currentPosition
        val wasPlaying = p.playWhenReady
        p.setMediaSource(source, pos)
        p.prepare()
        p.playWhenReady = wasPlaying
    }

    fun stop(context: Context) {
        _player?.let {
            it.stop()
            it.clearMediaItems()
        }
        context.stopService(Intent(context, PlaybackService::class.java))
    }

    private fun startService(context: Context) {
        runCatching {
            context.startService(Intent(context, PlaybackService::class.java))
        }.onFailure { Log.w(TAG, "No se pudo iniciar el servicio de reproducción", it) }
    }

    private fun describe(e: Throwable): String {
        var c: Throwable? = e
        while (c != null) {
            if (c is com.google.android.exoplayer2.upstream.HttpDataSource.InvalidResponseCodeException) {
                return "HTTP ${c.responseCode}"
            }
            c = c.cause
        }
        return "${e.javaClass.simpleName}: ${e.message ?: ""}".take(120)
    }

    // ------------------------------------------------------------------
    // Construcción de la fuente de medios (basado en el resolvedor de NewPipe)
    // ------------------------------------------------------------------

    /**
     * Modo de armado de la fuente:
     * 0 = normal (video + audio por separado, con manifiesto DASH)
     * 1 = video + audio por separado, como descarga directa (sin manifiesto)
     * 2 = solo el formato con audio incluido (360p, el más compatible)
     */
    @Volatile
    var sourceMode = 0
        private set

    /** Último error de red al cargar el video (para mostrarlo si no arranca). */
    @Volatile
    var lastLoadError: String? = null
        private set

    /** Prueba el siguiente modo de carga. Devuelve false si ya no quedan modos. */
    suspend fun retryWithFallback(context: Context, info: StreamInfo, quality: Int): Boolean {
        if (sourceMode >= 2) return false
        sourceMode++
        val source = withContext(Dispatchers.IO) { buildSource(info, quality) }
        val p = player(context)
        val pos = p.currentPosition
        p.setMediaSource(source, pos)
        p.prepare()
        p.playWhenReady = true
        return true
    }

    /**
     * Con la app en segundo plano o la pantalla apagada nadie ve la imagen: se apaga la pista de
     * video y solo se baja y decodifica el sonido (antes el celular seguía bajando y decodificando
     * el video completo sin mostrarlo, lo que calienta y gasta batería). Al volver a la app, la
     * imagen se recupera desde el punto donde va.
     */
    @Volatile
    var videoHidden = false
        private set

    fun setVideoHidden(hidden: Boolean) {
        if (videoHidden == hidden) return
        videoHidden = hidden
        _player?.let {
            it.trackSelectionParameters = it.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, hidden)
                .build()
        }
    }

    /** Subtítulos activados (el botón CC del reproductor). */
    val subtitlesOn = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** Idioma de los subtítulos del video actual, o null si no tiene. */
    val subtitleLanguage = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    fun setSubtitles(on: Boolean) {
        subtitlesOn.value = on
        _player?.let {
            it.trackSelectionParameters = it.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !on)
                .build()
        }
    }

    private fun buildSource(info: StreamInfo, quality: Int): MediaSource {
        val main = buildMainSource(info, quality)
        val sub = pickSubtitle(info)
        subtitleLanguage.value = sub?.displayLanguageName
        if (sub == null) return main
        return runCatching {
            val config = MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.content))
                .setMimeType(com.google.android.exoplayer2.util.MimeTypes.TEXT_VTT)
                .setLanguage(sub.languageTag)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            val text = com.google.android.exoplayer2.source.SingleSampleMediaSource.Factory(
                com.google.android.exoplayer2.upstream.DefaultHttpDataSource.Factory()
                    .setUserAgent(com.silva.vidtube.data.DownloaderImpl.USER_AGENT)
            ).createMediaSource(config, C.TIME_UNSET)
            MergingMediaSource(true, main, text) as MediaSource
        }.getOrDefault(main)
    }

    /** Subtítulos: primero en el idioma del celular, primero los escritos a mano, en formato VTT. */
    private fun pickSubtitle(info: StreamInfo): org.schabi.newpipe.extractor.stream.SubtitlesStream? {
        val type = info.streamType
        if (type == StreamType.LIVE_STREAM || type == StreamType.AUDIO_LIVE_STREAM) return null
        val vtt = runCatching { info.subtitles }.getOrNull().orEmpty()
            .filter { it.isUrl && it.format == MediaFormat.VTT }
        if (vtt.isEmpty()) return null
        val lang = java.util.Locale.getDefault().language
        return vtt.sortedWith(
            compareBy<org.schabi.newpipe.extractor.stream.SubtitlesStream>(
                { !it.languageTag.startsWith(lang) },
                { it.isAutoGenerated },
            )
        ).first()
    }

    private fun buildMainSource(info: StreamInfo, quality: Int): MediaSource {
        val type = info.streamType
        if (type == StreamType.LIVE_STREAM || type == StreamType.AUDIO_LIVE_STREAM) {
            if (info.hlsUrl.isNotEmpty()) {
                return HlsMediaSource.Factory(ytHls)
                    .createMediaSource(MediaItem.fromUri(info.hlsUrl))
            }
            if (info.dashMpdUrl.isNotEmpty()) {
                return DashMediaSource.Factory(DefaultDashChunkSource.Factory(ytDash), ytDash)
                    .createMediaSource(MediaItem.fromUri(info.dashMpdUrl))
            }
            throw IllegalStateException("Esta transmisión en vivo no se puede reproducir")
        }

        // Se prueban los formatos en orden; si uno falla al armarse (p. ej. el manifiesto
        // de un video "OTF" que YouTube rechaza), se pasa al siguiente en vez de rendirse.
        var firstError: Exception? = null
        fun attempt(build: () -> MediaSource?): MediaSource? = try {
            build()
        } catch (e: Exception) {
            Log.w(TAG, "Formato descartado, pruebo el siguiente", e)
            if (firstError == null) firstError = e
            null
        }

        val audio = pickAudio(info.audioStreams)
        if (sourceMode < 2 && audio != null) {
            // Primero formatos de descarga directa, después los OTF (más frágiles)
            val candidates = listOfNotNull(
                pickVideoOnly(info.videoOnlyStreams.filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }, quality),
                pickVideoOnly(info.videoOnlyStreams, quality),
            ).distinct()
            for (video in candidates) {
                attempt {
                    // clipDurations: si el sonido dura más que la imagen, se corta con ella
                    MergingMediaSource(true, true, youtubeSource(video, info), youtubeSource(audio, info))
                }?.let { return it }
            }
        }

        // Respaldo: video con audio incluido (normalmente 360p)
        val muxed = info.videoStreams
            .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .sortedByDescending { it.height }
            .let { list -> list.firstOrNull { it.height <= quality } ?: list.lastOrNull() }
        if (muxed != null) attempt { youtubeSource(muxed, info) }?.let { return it }

        if (info.hlsUrl.isNotEmpty()) {
            attempt { HlsMediaSource.Factory(ytHls).createMediaSource(MediaItem.fromUri(info.hlsUrl)) }
                ?.let { return it }
        }
        if (info.dashMpdUrl.isNotEmpty()) {
            attempt {
                DashMediaSource.Factory(DefaultDashChunkSource.Factory(ytDash), ytDash)
                    .createMediaSource(MediaItem.fromUri(info.dashMpdUrl))
            }?.let { return it }
        }
        for (other in info.videoStreams.filter { it != muxed }) {
            attempt { youtubeSource(other, info) }?.let { return it }
        }
        if (audio != null) attempt { youtubeSource(audio, info) }?.let { return it }

        firstError?.let { throw it }
        throw IllegalStateException("No se encontró un formato reproducible para este video")
    }

    /**
     * Fuente liviana para la vista previa del Inicio (sin sonido): el video más chico
     * (hasta 360p) en descarga directa, o el que ya trae audio. Null si es un directo.
     */
    fun previewSource(info: StreamInfo): MediaSource? {
        val type = info.streamType
        if (type == StreamType.LIVE_STREAM || type == StreamType.AUDIO_LIVE_STREAM) return null
        val videoOnly = pickVideoOnly(
            info.videoOnlyStreams.filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP },
            360,
        )
        val muxed = info.videoStreams
            .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .minByOrNull { it.height }
        // Con audio (el más liviano), para poder activar el sonido tocando la bocina
        val audio = info.audioStreams
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && (it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL) }
            .filter { it.format == MediaFormat.M4A }
            .minByOrNull { if (it.averageBitrate > 0) it.averageBitrate else Int.MAX_VALUE }
        if (videoOnly != null && audio != null) {
            runCatching { return MergingMediaSource(true, true, youtubeSource(videoOnly, info), youtubeSource(audio, info)) }
        }
        for (s in listOfNotNull(muxed, videoOnly)) {
            runCatching { return youtubeSource(s, info) }
        }
        return null
    }

    private fun pickVideoOnly(streams: List<VideoStream>, quality: Int): VideoStream? {
        val usable = streams.filter { it.height > 0 }
        if (usable.isEmpty()) return null
        // H.264 en MP4 funciona en todos los celulares; luego VP9/AV1 como respaldo
        val avc = usable.filter {
            it.format == MediaFormat.MPEG_4 && (it.codec?.startsWith("avc") ?: true)
        }
        val pool = avc.ifEmpty { usable.filter { it.format == MediaFormat.WEBM }.ifEmpty { usable } }
        // Celular caliente: como mucho 720p y 30 cuadros por segundo (decodificar 1080p a 60
        // cuadros calienta mucho más y en la pantalla de un celular casi no se nota)
        val hot = com.silva.vidtube.data.DeviceLoad.hot()
        val limit = if (hot) minOf(quality, 720) else quality
        val underLimit = pool.filter { it.height <= limit }
        val best = if (underLimit.isNotEmpty()) underLimit.maxOf { it.height } else pool.minOf { it.height }
        return pool.filter { it.height == best }
            .maxByOrNull { (if (hot) -it.fps else it.fps) * 10_000 + it.bitrate / 1000 }
    }

    private fun pickAudio(streams: List<AudioStream>): AudioStream? {
        if (streams.isEmpty()) return null
        // Prefiere la pista original (no dobladas) y M4A por compatibilidad
        val original = streams.filter {
            it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL
        }.ifEmpty { streams }
        val m4a = original.filter { it.format == MediaFormat.M4A }.ifEmpty { original }
        return m4a.maxByOrNull { it.averageBitrate }
    }

    private fun youtubeSource(stream: Stream, info: StreamInfo): MediaSource {
        val item = MediaItem.Builder()
            .setUri(Uri.parse(stream.content))
            .setCustomCacheKey(info.id + ":" + stream.id)
            .build()

        // Los videos de niños cargados como Smart TV van por el mismo camino que los demás:
        // por partes (YouTube frena las descargas del archivo entero). YoutubeHttpDataSource
        // reconoce sus enlaces y los pide con el navegador de la TV.

        val isAdaptive = (stream is VideoStream && stream.isVideoOnly) || stream is AudioStream
        val itag = stream.itagItem
        // Si YouTube deja de aceptar este enlace a mitad del video, se renueva solo (StreamRefresh)
        StreamRefresh.register(stream, info)

        return when (stream.deliveryMethod) {
            DeliveryMethod.PROGRESSIVE_HTTP -> {
                if (isAdaptive && itag != null && sourceMode == 0) {
                    try {
                        val manifest = YoutubeProgressiveDashManifestCreator
                            .fromProgressiveStreamingUrl(stream.content, itag, info.duration)
                        dashFromString(manifest, item)
                    } catch (e: Exception) {
                        Log.w(TAG, "Fallo el manifiesto DASH, uso progresivo", e)
                        ProgressiveMediaSource.Factory(ytProgressive).createMediaSource(item)
                    }
                } else {
                    ProgressiveMediaSource.Factory(ytProgressive).createMediaSource(item)
                }
            }
            DeliveryMethod.DASH -> {
                requireNotNull(itag) { "Falta información del formato" }
                val manifest = YoutubeOtfDashManifestCreator
                    .fromOtfStreamingUrl(stream.content, itag, info.duration)
                dashFromString(manifest, item)
            }
            DeliveryMethod.HLS -> HlsMediaSource.Factory(ytHls).createMediaSource(item)
            else -> throw IllegalStateException("Formato no soportado: ${stream.deliveryMethod}")
        }
    }

    private fun dashFromString(manifest: String, item: MediaItem): MediaSource {
        val uri = item.localConfiguration?.uri ?: Uri.EMPTY
        val parsed = DashManifestParser().parse(uri, ByteArrayInputStream(manifest.toByteArray()))
        return DashMediaSource.Factory(DefaultDashChunkSource.Factory(ytDash), ytDash)
            .createMediaSource(parsed, item)
    }
}
