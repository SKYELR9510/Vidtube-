package com.silva.vidtube.player

import android.content.Context
import android.os.PowerManager
import android.util.Log
import com.silva.vidtube.data.Library
import com.silva.vidtube.data.Repository
import com.silva.vidtube.data.VideoItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.Timeline
import java.io.IOException

/** Qué se está viendo ahora y si la pantalla del video está abierta o minimizada. */
object NowPlaying {

    data class State(
        val video: VideoItem,
        val info: StreamInfo? = null,
        val loading: Boolean = true,
        val error: String? = null,
        val quality: Int = 720,
        val qualities: List<Int> = emptyList(),
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loadJob: Job? = null
    private var saveJob: Job? = null

    private val _state = MutableStateFlow<State?>(null)
    val state: StateFlow<State?> = _state.asStateFlow()

    private val _expanded = MutableStateFlow(false)
    val expanded: StateFlow<Boolean> = _expanded.asStateFlow()

    /** Videos ya reproducidos en esta sesión, para que la reproducción automática no repita. */
    private val played = LinkedHashSet<String>()
    private var listenerAttached = false

    private val _upNext = MutableStateFlow<VideoItem?>(null)
    /** Video que sonará a continuación (reproducción automática). */
    val upNext: StateFlow<VideoItem?> = _upNext.asStateFlow()

    /** Info del siguiente video ya cargada por adelantado, para que el cambio sea inmediato. */
    private var prefetched: Pair<String, StreamInfo>? = null
    private var prefetchJob: Job? = null
    private var lastInfo: StreamInfo? = null
    private var autoFailures = 0

    /** Pedido de abrir el siguiente video directo en pantalla completa («Ver película»). */
    val wantFullscreen = MutableStateFlow(false)

    /** Enlaces de respaldo de un enlace principal (canales y títulos del panel). */
    val alternates = java.util.concurrent.ConcurrentHashMap<String, List<String>>()
    private val directQueue = ArrayDeque<String>()
    private var directJob: Job? = null
    /** Enlace directo que suena ahora e identidad con que se pidió (ver PlayerHolder.playDirect). */
    private var directCurrent: String? = null
    private var directAgent = 0

    /** Mensaje claro según el error HTTP del servidor del canal. */
    private fun directError(code: Int?): String = when (code) {
        401 -> "Esta señal pide usuario y contraseña (error 401). Revisa el enlace en el panel."
        403 -> "El servidor de esta señal rechazó la conexión (error 403). Suele pasar cuando el enlace venció " +
            "(los que llevan ?token=… caducan) o el servidor solo acepta ciertos reproductores. Actualiza el enlace en el panel."
        404, 410 -> "El enlace de esta señal ya no existe (error $code). Actualiza el enlace en el panel."
        429 -> "El servidor de esta señal está recibiendo demasiadas conexiones (error 429). Intenta en unos minutos."
        in 500..599 -> "El servidor de esta señal tiene problemas (error $code). Intenta más tarde."
        null -> "No se pudo conectar con esta señal. Revisa tu internet o intenta más tarde."
        else -> "La señal respondió con un error (HTTP $code). Revisa el enlace en el panel."
    }

    /** Pasa al siguiente enlace de respaldo. false si ya no quedan. */
    private fun nextDirect(context: Context): Boolean {
        val next = directQueue.removeFirstOrNull() ?: return false
        val s = _state.value ?: return false
        val pos = if (s.video.isLive) 0L else (PlayerHolder.playerOrNull?.currentPosition ?: 0L)
        Log.w("Vidtube", "Enlace sin respuesta; uso el de respaldo")
        android.widget.Toast.makeText(context, "Cambiando a otra señal…", android.widget.Toast.LENGTH_SHORT).show()
        directCurrent = next
        directAgent = 0
        runCatching { PlayerHolder.playDirect(context, com.silva.vidtube.data.UserLinks.directUrl(next), pos) }
        return true
    }

    /** Si un enlace directo se queda cargando 15 s, se prueba el siguiente de respaldo. */
    private fun startDirectWatch(context: Context, video: VideoItem) {
        directJob?.cancel()
        directJob = scope.launch {
            var stuck = 0
            var lastPos = -1L
            while (isActive) {
                delay(1_000)
                val p = PlayerHolder.playerOrNull ?: break
                if (_state.value?.video?.url != video.url) break
                val pos = p.currentPosition
                val waiting = p.playWhenReady && (p.playbackState == Player.STATE_BUFFERING || p.playbackState == Player.STATE_IDLE)
                if (waiting && pos == lastPos) stuck++ else stuck = 0
                lastPos = pos
                if (stuck >= 15) {
                    stuck = 0
                    if (!nextDirect(context)) {
                        _state.value = _state.value?.copy(error = "Esta señal no está disponible ahora. Intenta más tarde.")
                        break
                    }
                }
            }
        }
    }

    fun open(context: Context, video: VideoItem, expand: Boolean = true, auto: Boolean = false) {
        val appContext = context.applicationContext
        attachListener(appContext)
        watchQueue()
        val current = _state.value
        if (expand) _expanded.value = true
        if (current != null && current.video.url == video.url && current.error == null) return

        saveCurrentPosition()
        // Recordamos el video anterior para el botón ⏮
        if (current != null && current.video.url != video.url && current.video.title.isNotBlank()) {
            if (backStack.lastOrNull()?.url != current.video.url) backStack.addLast(current.video)
            while (backStack.size > 30) backStack.removeFirst()
        }
        PlayerHolder.playerOrNull?.stop()
        sponsorJob?.cancel()
        _skipNotice.value = null
        _mutedNotice.value = null
        SilenceWatch.reset()
        deadAirSkipping = false
        ytRecoveries = 0
        recoverJob?.cancel()
        _recovering.value = false
        val quality = Library.settings.value.quality
        _state.value = State(video = video, quality = quality)
        // La cola sigue si este era el siguiente; si elegiste otro, se rehace con lo nuevo
        AutoQueue.onOpened(video)

        loadJob?.cancel()
        // Enlaces propios (Drive, Dropbox, archivos de video): se reproducen directo, sin YouTube
        if (!com.silva.vidtube.data.UserLinks.isYoutube(video.url)) {
            _state.value = State(video = video, loading = false, quality = quality)
            directQueue.clear()
            directQueue.addAll(alternates[video.url].orEmpty())
            directCurrent = video.url
            directAgent = 0
            runCatching {
                PlayerHolder.playDirect(appContext, com.silva.vidtube.data.UserLinks.directUrl(video.url), Library.position(video.url))
            }.onFailure { e ->
                _state.value = _state.value?.copy(error = "No se pudo abrir este enlace: ${e.message ?: e.javaClass.simpleName}")
            }
            Library.addToHistory(video)
            releaseWakeLock()
            startPositionSaver()
            startDirectWatch(appContext, video)
            return
        }
        loadJob = scope.launch {
            try {
                val cached = prefetched?.takeIf { it.first == video.url }?.second
                prefetched = null
                val info = cached ?: Repository.stream(video.url)
                val fromInfo = VideoItem.from(info)
                // Si la respuesta trae pocos datos, completamos con lo que ya mostraba la lista
                val full = fromInfo.copy(
                    title = fromInfo.title.ifBlank { video.title },
                    thumbnail = fromInfo.thumbnail ?: video.thumbnail,
                    channelName = fromInfo.channelName.ifBlank { video.channelName },
                    channelUrl = fromInfo.channelUrl ?: video.channelUrl,
                    channelAvatar = fromInfo.channelAvatar ?: video.channelAvatar,
                    views = if (fromInfo.views >= 0) fromInfo.views else video.views,
                    uploaded = fromInfo.uploaded ?: video.uploaded,
                )
                _state.value = State(
                    video = full,
                    info = info,
                    loading = false,
                    quality = quality,
                    qualities = PlayerHolder.availableQualities(info),
                )
                Library.addToHistory(full)
                played.remove(full.url)
                played.add(full.url)
                while (played.size > 100) played.remove(played.first())
                lastInfo = info
                Library.addRecommendations(
                    info.relatedItems.filterIsInstance<StreamInfoItem>().map { VideoItem.from(it) },
                    from = full,
                )
                // Cola infinita: se rellena con lo relacionado a lo que estás viendo
                AutoQueue.refill(
                    info.relatedItems.filterIsInstance<StreamInfoItem>().map { VideoItem.from(it) },
                    played.toSet(), full.url, full.title,
                )
                if (AutoQueue.next() == null) AutoQueue.refill(listOfNotNull(pickNext(info)), emptySet(), full.url)
                val next = AutoQueue.next()
                PlayerHolder.play(appContext, info, quality, Library.position(full.url))
                applyTweaks(full.channelUrl)
                startSponsor(full.url)
                startStallWatch(appContext, info, quality)
                autoFailures = 0
                com.silva.vidtube.update.Updater.reportPlaybackResult(success = true, networkError = false)
                releaseWakeLock()
                startPositionSaver()
                prefetch(next)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e("Vidtube", "No se pudo cargar el video", e)
                _state.value = _state.value?.copy(loading = false, error = friendlyError(e))
                com.silva.vidtube.update.Updater.reportPlaybackResult(
                    success = false,
                    // «Confirma que no eres un bot» depende de la red (VPN, datos), no de un cambio de YouTube
                    networkError = e is IOException || e is ReCaptchaException || e is SignInConfirmNotBotException ||
                        e is AgeRestrictedContentException || e is GeographicRestrictionException,
                )
                // En reproducción automática, si un video falla probamos con el siguiente
                if (auto && autoFailures < 3) {
                    autoFailures++
                    played.add(video.url)
                    val fallback = AutoQueue.next() ?: lastInfo?.let { pickNext(it) }
                    if (fallback != null) open(appContext, fallback, expand = false, auto = true)
                    else releaseWakeLock()
                } else {
                    releaseWakeLock()
                }
            }
        }
    }

    private fun attachListener(context: Context) {
        if (listenerAttached) return
        listenerAttached = true
        PlayerHolder.player(context).addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && !PlayerHolder.shortsMode) onEnded(context)
            }

            // Enlace propio o del panel que falla: se pasa solo al de respaldo
            override fun onPlayerError(error: com.google.android.exoplayer2.PlaybackException) {
                val s = _state.value ?: return
                if (com.silva.vidtube.data.UserLinks.isYoutube(s.video.url)) {
                    recoverYoutube(context, s, error)
                    return
                }
                val code = PlayerHolder.httpStatusOf(error)
                val current = directCurrent
                // 1º: el servidor rechazó la petición (403, 401…): se reintenta presentándose como
                //     otro reproductor (VLC, navegador de PC…), salvo que el enlace traiga su propio User-Agent
                if (current != null && code != null && code in 400..499 && code != 404 && code != 410 &&
                    directAgent < PlayerHolder.directAgentCount - 1 &&
                    com.silva.vidtube.data.UserLinks.splitHeaders(current).second["User-Agent"] == null
                ) {
                    directAgent++
                    Log.w("Vidtube", "Señal rechazada (HTTP $code); reintento con otra identidad ($directAgent)")
                    val pos = if (s.video.isLive) 0L else (PlayerHolder.playerOrNull?.currentPosition ?: 0L)
                    runCatching { PlayerHolder.playDirect(context, com.silva.vidtube.data.UserLinks.directUrl(current), pos, directAgent) }
                    return
                }
                // 2º: el enlace de respaldo; 3º: explicar el problema
                if (!nextDirect(context)) {
                    _state.value = _state.value?.copy(error = directError(code))
                }
            }

            // El botón ■ de la notificación vacía el reproductor: cerramos el video
            // para no dejar una pantalla de reproductor sin nada que reproducir.
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (PlayerHolder.shortsMode) return
                val s = _state.value ?: return
                if (timeline.isEmpty && !s.loading && (s.info != null || !com.silva.vidtube.data.UserLinks.isYoutube(s.video.url))) close(context)
            }
        })
    }

    private var transitionLock: PowerManager.WakeLock? = null

    /** Con la pantalla bloqueada, evita que el celular se duerma mientras carga el siguiente video. */
    private fun holdWakeLock(context: Context) {
        val lock = transitionLock ?: context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Vidtube:autoplay")
            .also { it.setReferenceCounted(false); transitionLock = it }
        lock.acquire(90_000)
    }

    private fun releaseWakeLock() {
        transitionLock?.let { if (it.isHeld) it.release() }
    }

    private fun onEnded(context: Context) {
        val url = _state.value?.video?.url
        if (url != null) Library.savePosition(url, Long.MAX_VALUE, Long.MAX_VALUE)
        if (!Library.settings.value.autoplay) return
        val next = _upNext.value ?: return
        holdWakeLock(context)
        open(context, next, expand = false, auto = true)
    }

    private var stallJob: Job? = null

    /** Intentos de recuperación del video actual (se reinicia al abrir otro). */
    private var ytRecoveries = 0
    private var recoverJob: Job? = null

    private val _recovering = MutableStateFlow(false)
    /** true mientras se recupera solo un video que YouTube cortó: no se muestra el error. */
    val recovering: StateFlow<Boolean> = _recovering.asStateFlow()

    /**
     * YouTube cortó la descarga a mitad del video (403, 410, 5xx…; sus enlaces caducan o se
     * invalidan). En vez de rendirse, sigue desde el mismo segundo:
     * 1º enlaces nuevos · 2º y 3º otros formatos de carga · 4º la vía de TV.
     */
    private fun recoverYoutube(context: Context, s: State, error: com.google.android.exoplayer2.PlaybackException) {
        if (s.info == null || recoverJob?.isActive == true) return
        val code = PlayerHolder.httpStatusOf(error)
        val io = error.errorCode in 2000..2999 // errores de red / HTTP
        if (!io) return
        if (ytRecoveries > 3) return // ya se probó todo: queda el aviso con «Toca para reintentar»
        val at = PlayerHolder.playerOrNull?.currentPosition ?: 0L
        val url = s.video.url
        Log.w("Vidtube", "YouTube cortó la descarga (HTTP $code, ${error.errorCodeName}); recupero desde el paso ${ytRecoveries + 1}")
        _recovering.value = true
        // Con la pantalla bloqueada el celular se dormiría a mitad de la recuperación
        holdWakeLock(context)
        recoverJob = scope.launch {
          try {
            while (ytRecoveries <= 3) {
                val step = ytRecoveries++
                val ok = runCatching {
                    when (step) {
                        0 -> {
                            val fresh = Repository.stream(url, fresh = true)
                            if (_state.value?.video?.url != url) return@launch
                            PlayerHolder.play(context, fresh, s.quality, at)
                            _state.value = _state.value?.copy(info = fresh)
                            startStallWatch(context, fresh, s.quality, allowRefresh = false)
                            true
                        }
                        1, 2 -> {
                            val fresh = Repository.stream(url, fresh = true)
                            if (_state.value?.video?.url != url) return@launch
                            _state.value = _state.value?.copy(info = fresh)
                            // retryWithFallback sigue en la posición actual del reproductor
                            PlayerHolder.playerOrNull?.seekTo(at)
                            PlayerHolder.retryWithFallback(context, fresh, s.quality)
                                .also { if (it) startStallWatch(context, fresh, s.quality, allowRefresh = false) }
                        }
                        else -> {
                            val tv = withContext(Dispatchers.IO) { com.silva.vidtube.data.KidsFallback.load(url) }
                            if (_state.value?.video?.url != url) return@launch
                            PlayerHolder.play(context, tv, s.quality, at)
                            _state.value = _state.value?.copy(info = tv)
                            startStallWatch(context, tv, s.quality, allowRefresh = false)
                            true
                        }
                    }
                }.onFailure { Log.w("Vidtube", "Recuperación (paso ${step + 1}) falló", it) }.getOrDefault(false)
                if (ok) return@launch
                if (_state.value?.video?.url != url) return@launch
            }
          } finally {
            _recovering.value = false
            releaseWakeLock()
          }
        }
    }

    /**
     * Si el video se queda "cargando" sin avanzar, probamos otra forma de cargarlo;
     * si ninguna funciona, mostramos el error real en vez de girar para siempre.
     */
    private fun startStallWatch(context: Context, info: StreamInfo, quality: Int, allowRefresh: Boolean = true) {
        stallJob?.cancel()
        stallJob = scope.launch {
            var refreshed = !allowRefresh
            var stuck = 0
            var lastPos = -1L
            var ticks = 0
            var cooled = false
            while (isActive) {
                delay(1_000)
                val p = PlayerHolder.playerOrNull ?: break
                if (_state.value?.info !== info) break
                val pos = p.currentPosition
                // Se calentó a mitad del video: se baja a 720p y 30 cuadros por segundo una vez
                // (antes el límite solo se aplicaba al empezar un video)
                if (++ticks % 15 == 0 && !cooled && p.isPlaying && !PlayerHolder.shortsMode) {
                    val f = p.videoFormat
                    if (f != null && (f.height > 720 || f.frameRate > 31f) &&
                        withContext(Dispatchers.IO) { com.silva.vidtube.data.DeviceLoad.hot() }
                    ) {
                        cooled = true
                        Log.i("Vidtube", "Celular caliente: bajo el video a 720p / 30 cuadros")
                        runCatching { PlayerHolder.changeQuality(context, info, _state.value?.quality ?: quality) }
                    }
                }
                // Vigía del final: el tiempo pasó la duración real del video (el sonido siguió
                // solo, con la pantalla en negro). Se da por terminado y sigue la cola.
                val realMs = info.duration * 1000L
                if (!PlayerHolder.shortsMode && info.streamType != org.schabi.newpipe.extractor.stream.StreamType.LIVE_STREAM &&
                    realMs > 0 && pos > realMs + 2_000 && p.playWhenReady
                ) {
                    Log.w("Vidtube", "El video siguió después de su final ($pos > $realMs); lo doy por terminado")
                    p.pause()
                    onEnded(context)
                    break
                }
                val waiting = p.playWhenReady && p.playbackState == Player.STATE_BUFFERING
                if (waiting && pos == lastPos) stuck++ else stuck = 0
                lastPos = pos
                if (stuck >= 10) {
                    stuck = 0
                    // 1º: los enlaces de YouTube pueden dejar de responder a mitad del video.
                    // Pedimos enlaces nuevos y seguimos desde el mismo punto.
                    if (!refreshed) {
                        refreshed = true
                        val url = _state.value?.video?.url
                        val fresh = url?.let { u -> runCatching { Repository.stream(u, fresh = true) }.getOrNull() }
                        if (fresh != null && _state.value?.info === info) {
                            Log.w("Vidtube", "Video atascado (${PlayerHolder.lastLoadError}); pido enlaces nuevos")
                            val at = p.currentPosition
                            val ok = runCatching { PlayerHolder.play(context, fresh, quality, at) }.isSuccess
                            if (ok) {
                                _state.value = _state.value?.copy(info = fresh)
                                startStallWatch(context, fresh, quality, allowRefresh = false)
                                break
                            }
                        }
                    }
                    Log.w("Vidtube", "Video atascado (${PlayerHolder.lastLoadError}); probando otro modo")
                    val retried = runCatching { PlayerHolder.retryWithFallback(context, info, quality) }
                        .getOrDefault(false)
                    if (!retried) {
                        val detail = PlayerHolder.lastLoadError?.let { " ($it)" } ?: ""
                        _state.value = _state.value?.copy(
                            error = "El video no termina de cargar$detail. Revisa tu internet o prueba otra calidad."
                        )
                        break
                    }
                }
            }
        }
    }

    private fun prefetch(next: VideoItem?) {
        prefetchJob?.cancel()
        if (next == null || !Library.settings.value.autoplay) return
        prefetchJob = scope.launch {
            runCatching { Repository.stream(next.url) }
                .onSuccess { prefetched = next.url to it }
                .onFailure { e ->
                    // El siguiente pide iniciar sesión (restricción de edad): ya salió de la cola;
                    // se prepara el que quedó en su lugar
                    if (com.silva.vidtube.data.Unplayable.isAgeRestricted(e)) {
                        AutoQueue.dropUnplayable(setOf(next.url))
                        AutoQueue.next()?.takeIf { it.url != next.url }?.let { prefetch(it) }
                    }
                }
        }
    }

    /** Siguiente video: el primer relacionado que no se haya visto en esta sesión. */
    // ---------- Cola, velocidad por canal, silencios y patrocinios ----------

    private var queueWatch: Job? = null

    private val _mutedNotice = MutableStateFlow<String?>(null)
    /** Video que tiene partes silenciadas por derechos (aviso con «Pasar al siguiente»). */
    val mutedNotice: StateFlow<String?> = _mutedNotice.asStateFlow()

    fun dismissMutedNotice() { _mutedNotice.value = null }

    /** Silencio largo en medio de un mix o concierto: se marca y se avisa (no se salta solo). */
    private fun onLongSilence() {
        val video = _state.value?.video ?: return
        if (PlayerHolder.shortsMode) return
        val p = PlayerHolder.playerOrNull ?: return
        val dur = p.duration
        val pos = p.currentPosition
        if (dur <= 0 || dur < 10 * 60_000L) return
        if (pos < dur * 0.03 || pos > dur * 0.97) return // el silencio del arranque o del cierre es normal
        if (!com.silva.vidtube.data.AudioCheck.isCandidate(video)) return
        com.silva.vidtube.data.AudioCheck.markMuted(video.url)
        _mutedNotice.value = video.url
    }

    /** true mientras se está saltando un silencio total con «Saltar silencios» puesto solo para eso. */
    private var deadAirSkipping = false

    /**
     * Silencio total a mitad de un video de YouTube (lo que deja YouTube al cortar canciones por
     * derechos de autor): se salta solo, aunque «Saltar silencios» esté apagado. No se toca en
     * Shorts, en directos ni en tus enlaces propios (películas, TV).
     */
    private fun onDeadAir() {
        val s = _state.value ?: return
        if (PlayerHolder.shortsMode || s.video.isLive) return
        if (!com.silva.vidtube.data.UserLinks.isYoutube(s.video.url)) return
        val p = PlayerHolder.playerOrNull ?: return
        if (p.skipSilenceEnabled) return // ya lo salta «Saltar silencios»
        deadAirSkipping = true
        p.skipSilenceEnabled = true
    }

    /** Volvió el sonido: «Saltar silencios» queda como lo tenías. */
    private fun onSoundBack() {
        if (!deadAirSkipping) return
        deadAirSkipping = false
        PlayerHolder.playerOrNull?.skipSilenceEnabled = com.silva.vidtube.data.PlaybackPrefs.skipSilence.value
    }

    /** «A continuación» es siempre el primero de la cola. */
    private fun watchQueue() {
        SilenceWatch.onLongSilence = { onLongSilence() }
        SilenceWatch.onDeadAir = { onDeadAir() }
        SilenceWatch.onSoundBack = { onSoundBack() }
        if (queueWatch?.isActive == true) return
        queueWatch = scope.launch {
            launch { com.silva.vidtube.data.AudioCheck.muted.collect { AutoQueue.dropMuted(it) } }
            // Restricción de edad (YouTube pide iniciar sesión): sale de la cola
            launch { com.silva.vidtube.data.Unplayable.hidden.collect { AutoQueue.dropUnplayable(it) } }
            AutoQueue.items.collect { _upNext.value = it.firstOrNull()?.video }
        }
    }

    /** «Reproducir después» desde cualquier lista (si no hay nada sonando, empieza ya). */
    fun playLater(context: Context, video: VideoItem) {
        watchQueue()
        if (_state.value == null) open(context, video) else AutoQueue.playLater(video)
    }

    private val _speed = MutableStateFlow(1f)
    /** Velocidad actual del video. */
    val speed: StateFlow<Float> = _speed.asStateFlow()

    private fun applyTweaks(channelUrl: String?) {
        val p = PlayerHolder.playerOrNull ?: return
        val sp = com.silva.vidtube.data.PlaybackPrefs.speedFor(channelUrl)
        p.setPlaybackSpeed(sp)
        _speed.value = sp
        deadAirSkipping = false
        p.skipSilenceEnabled = com.silva.vidtube.data.PlaybackPrefs.skipSilence.value
    }

    /** Cambia la velocidad y la recuerda para el canal de este video. */
    fun setSpeed(speed: Float) {
        PlayerHolder.playerOrNull?.setPlaybackSpeed(speed)
        _speed.value = speed
        com.silva.vidtube.data.PlaybackPrefs.setSpeed(_state.value?.video?.channelUrl, speed)
    }

    fun setSkipSilence(v: Boolean) {
        com.silva.vidtube.data.PlaybackPrefs.setSkipSilence(v)
        deadAirSkipping = false
        PlayerHolder.playerOrNull?.skipSilenceEnabled = v
    }

    /** Aviso «Patrocinio saltado · Deshacer». */
    data class SkipNotice(val segment: com.silva.vidtube.data.SponsorBlock.Segment, val at: Long = System.currentTimeMillis())

    private val _skipNotice = MutableStateFlow<SkipNotice?>(null)
    val skipNotice: StateFlow<SkipNotice?> = _skipNotice.asStateFlow()
    private var sponsorJob: Job? = null
    /** Segmentos ya saltados o que el usuario quiso ver: no se vuelven a saltar en este video. */
    private val sponsorAllowed = HashSet<String>()

    private fun startSponsor(url: String) {
        sponsorJob?.cancel()
        sponsorAllowed.clear()
        val cfg = com.silva.vidtube.data.PlaybackPrefs.sponsor.value
        if (!cfg.enabled) return
        sponsorJob = scope.launch {
            val segs = runCatching { com.silva.vidtube.data.SponsorBlock.segments(url, cfg.categories) }.getOrDefault(emptyList())
            if (segs.isEmpty()) return@launch
            while (true) {
                delay(400)
                if (_state.value?.video?.url != url) return@launch
                val p = PlayerHolder.playerOrNull ?: continue
                if (!p.isPlaying || PlayerHolder.shortsMode) continue
                val pos = p.currentPosition
                val seg = segs.firstOrNull { it.uuid !in sponsorAllowed && pos >= it.startMs && pos < it.endMs - 700 } ?: continue
                sponsorAllowed += seg.uuid // solo una vez: si retrocedes a propósito, se respeta
                val dur = p.duration
                if (dur > 0 && seg.endMs >= dur - 1_000) p.seekTo(dur) else p.seekTo(seg.endMs)
                _skipNotice.value = SkipNotice(seg)
            }
        }
    }

    /** Deshacer el salto: vuelve al inicio del segmento. */
    fun undoSkip() {
        val n = _skipNotice.value ?: return
        PlayerHolder.playerOrNull?.seekTo(n.segment.startMs)
        _skipNotice.value = null
    }

    fun dismissSkipNotice() { _skipNotice.value = null }

    private fun pickNext(info: StreamInfo): VideoItem? =
        info.relatedItems
            .filterIsInstance<StreamInfoItem>()
            .map { VideoItem.from(it) }
            .firstOrNull { !it.isLive && !it.isShort && it.url !in played && it.durationSec > 0 }

    private val backStack = ArrayDeque<VideoItem>()

    /** ⏮: si ya avanzó unos segundos vuelve al inicio; si no, al video anterior. */
    fun playPrevious(context: Context) {
        val p = PlayerHolder.playerOrNull
        if (p != null && p.currentPosition > 5_000) {
            p.seekTo(0)
            return
        }
        val prev = backStack.removeLastOrNull()
        if (prev == null) {
            p?.seekTo(0)
            return
        }
        // Evita que el video actual vuelva a meterse en la pila
        val currentUrl = _state.value?.video?.url
        open(context, prev, expand = false)
        if (backStack.lastOrNull()?.url == currentUrl) backStack.removeLast()
    }

    fun playNext(context: Context) {
        val next = _upNext.value ?: return
        open(context, next, expand = false)
    }

    fun openUrl(context: Context, url: String) {
        open(
            context,
            VideoItem(
                url = url, title = "", thumbnail = null, channelName = "", channelUrl = null,
                channelAvatar = null, durationSec = -1, views = -1, uploaded = null, isLive = false,
            )
        )
    }

    fun retry(context: Context) {
        val video = _state.value?.video ?: return
        Repository.forget(video.url)
        _state.value = null
        open(context, video)
    }

    fun setQuality(context: Context, quality: Int) {
        val s = _state.value ?: return
        val info = s.info ?: return
        _state.value = s.copy(quality = quality)
        val appContext = context.applicationContext
        scope.launch {
            runCatching { PlayerHolder.changeQuality(appContext, info, quality) }
                .onFailure { Log.e("Vidtube", "No se pudo cambiar la calidad", it) }
        }
    }

    fun expand() {
        if (_state.value != null) _expanded.value = true
    }

    fun minimize() {
        _expanded.value = false
    }

    fun close(context: Context) {
        saveCurrentPosition()
        loadJob?.cancel()
        saveJob?.cancel()
        stallJob?.cancel()
        prefetchJob?.cancel()
        prefetched = null
        // Primero limpiamos el estado para que el aviso del reproductor no vuelva a llamar aquí
        _expanded.value = false
        _state.value = null
        AutoQueue.clear()
        sponsorJob?.cancel()
        PlayerHolder.stop(context.applicationContext)
        releaseWakeLock()
    }

    fun saveCurrentPosition() {
        val url = _state.value?.video?.url ?: return
        val p = PlayerHolder.playerOrNull ?: return
        if (_state.value?.video?.isLive == true) return
        Library.savePosition(url, p.currentPosition, p.duration)
    }

    private fun startPositionSaver() {
        saveJob?.cancel()
        saveJob = scope.launch {
            while (isActive) {
                delay(10_000)
                if (PlayerHolder.playerOrNull?.isPlaying == true) saveCurrentPosition()
            }
        }
    }

    private fun friendlyError(e: Throwable): String = when {
        // Antes salía el texto de YouTube en inglés («Got error LOGIN_REQUIRED: Sign in to confirm your age»)
        com.silva.vidtube.data.Unplayable.isAgeRestricted(e) ->
            "Este video tiene restricción de edad: YouTube solo lo muestra con una cuenta iniciada. Ya no aparecerá en tus listas."
        e is SignInConfirmNotBotException -> "YouTube está pidiendo confirmar que no eres un bot. Si tienes una VPN encendida, apágala; si no, espera un rato o cambia de red (WiFi/datos)."
        e is GeographicRestrictionException -> "Este video no está disponible en tu país."
        e is ReCaptchaException -> "YouTube pidió verificación (captcha). Espera unos minutos e intenta de nuevo."
        e is ContentNotAvailableException -> notAvailableText(e.message)
        e is IOException -> "Sin conexión. Revisa tu internet e intenta de nuevo."
        e is org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.CreationException ->
            "YouTube no entregó este video en un formato compatible. Toca Reintentar o prueba otra calidad."
        else -> "No se pudo reproducir este video. (${e.javaClass.simpleName})"
    }

    /** Los motivos de YouTube vienen en inglés: se dicen en español. */
    internal fun notAvailableText(message: String?): String {
        val m = message.orEmpty()
        val l = m.lowercase()
        return when {
            m.startsWith("Plan B") -> m // ya está en español (motivo del cliente de TV)
            "private" in l -> "Este video es privado."
            "members" in l || "join this channel" in l -> "Este video es solo para miembros del canal."
            "premiere" in l || "will begin" in l || "upcoming" in l -> "Este video todavía no se estrena."
            "removed" in l || "terminated" in l -> "Este video fue eliminado de YouTube."
            "copyright" in l -> "Este video fue bloqueado por derechos de autor."
            "not available in your country" in l -> "Este video no está disponible en tu país."
            "sign in" in l || "login_required" in l -> "YouTube pide iniciar sesión para ver este video."
            else -> "Este video no está disponible en YouTube."
        }
    }
}
