package com.silva.vidtube.player

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import android.view.TextureView
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.video.VideoSize
import com.silva.vidtube.data.HomePrefs
import com.silva.vidtube.data.Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Vista previa del Inicio: el video que queda quieto en el centro de la pantalla se
 * reproduce sin sonido sobre su miniatura (como en YouTube). Usa su propio reproductor,
 * así no toca el video que estés viendo, y se apaga al desplazarte o salir del Inicio.
 */
object PreviewPlayer {
    private const val TAG = "VidtubePreview"
    /** Cuánto dura como máximo la vista previa. */
    private const val MAX_MS = 30_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var player: ExoPlayer? = null
    private var job: Job? = null
    @Volatile private var wanted: String? = null
    private var surface: TextureView? = null

    private val _target = MutableStateFlow<String?>(null)
    /** Video que se está preparando: su tarjeta pone la superficie de video (invisible hasta tener imagen). */
    val target: StateFlow<String?> = _target.asStateFlow()

    private val _muted = MutableStateFlow(true)
    /** Sin sonido por defecto; si lo activas con la bocina, las siguientes vistas previas también suenan. */
    val muted: StateFlow<Boolean> = _muted.asStateFlow()

    /** Bocina de la tarjeta: activa o quita el sonido sin entrar al video. */
    fun toggleMute() {
        val m = !_muted.value
        _muted.value = m
        player?.let { applyAudio(it, m) }
    }

    private fun applyAudio(p: ExoPlayer, muted: Boolean) {
        p.volume = if (muted) 0f else 1f
        // Solo con sonido pide el audio al sistema (así una vista previa muda no pausa tu música)
        p.setAudioAttributes(
            com.google.android.exoplayer2.audio.AudioAttributes.Builder()
                .setUsage(com.google.android.exoplayer2.C.USAGE_MEDIA)
                .setContentType(com.google.android.exoplayer2.C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            !muted,
        )
    }

    private val _showing = MutableStateFlow<String?>(null)
    /** Video cuya vista previa ya tiene imagen (la tarjeta muestra el video encima de la miniatura). */
    val showing: StateFlow<String?> = _showing.asStateFlow()

    /** ¿Se puede usar ahora? (ajuste encendido, red permitida y nada sonando en el reproductor). */
    fun allowed(context: Context): Boolean {
        val p = HomePrefs.preview.value
        if (!p.enabled) return false
        if (PlayerHolder.playerOrNull?.isPlaying == true) return false
        if (p.wifiOnly) {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm == null || cm.isActiveNetworkMetered) return false
        }
        return true
    }

    /** Videos que están por llegar al centro: se preparan de uno en uno mientras deslizas. */
    @Volatile private var upcoming: List<String> = emptyList()
    private val wake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private var worker: Job? = null
    private var appContext: Context? = null
    /** Videos que no se pudieron leer: no se reintentan en bucle. */
    private val failed = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * Un solo trabajador lee los videos, uno a la vez (la lectura no se puede cortar a medias:
     * varias en paralelo ponían lenta la app). Primero el del centro, luego los que vienen.
     */
    private fun ensureWorker(context: Context) {
        appContext = context.applicationContext
        if (worker?.isActive == true) return
        worker = scope.launch {
            while (true) {
                val ctx = appContext
                val next = if (ctx == null || !allowed(ctx)) null
                else (listOfNotNull(wanted) + upcoming).firstOrNull { it !in failed && Repository.cachedStream(it) == null }
                if (next == null) { wake.receive(); continue }
                runCatching { Repository.warm(next) }
                if (Repository.cachedStream(next) == null) failed += next
                // Si era el que está en el centro, empieza ya
                if (next == wanted && ctx != null) play(ctx, next)
            }
        }
    }

    /** Lista de los próximos videos a preparar (el del centro y los siguientes). */
    fun prefetch(context: Context, urls: List<String>) {
        // Celular caliente o ahorrando batería: no se preparan videos de antemano
        if (com.silva.vidtube.data.DeviceLoad.busy()) return
        if (urls == upcoming) return
        upcoming = urls
        ensureWorker(context)
        wake.trySend(Unit)
    }

    /** Pide la vista previa de [url] (o ninguna con null). */
    fun request(context: Context, url: String?) {
        if (url == wanted) return
        wanted = url
        job?.cancel()
        stopPlayback()
        if (url == null || !allowed(context) || com.silva.vidtube.data.DeviceLoad.busy()) return
        ensureWorker(context)
        // Ya preparado: empieza al instante. Si no, el trabajador lo prepara primero y lo inicia.
        if (Repository.cachedStream(url) != null) play(context, url) else wake.trySend(Unit)
    }

    private fun play(context: Context, url: String) {
        val info = Repository.cachedStream(url) ?: return
        if (wanted != url || _target.value == url) return
        val app = context.applicationContext
        job?.cancel()
        job = scope.launch {
            _target.value = url
            val source = runCatching { PlayerHolder.previewSource(info) }.getOrNull() ?: return@launch
            val p = player ?: ExoPlayer.Builder(app)
                // Búfer chico: la vista previa dura poco y no hace falta bajar 50 s de video
                // (el valor de fábrica) por cada tarjeta que pasa por el centro
                .setLoadControl(
                    com.google.android.exoplayer2.DefaultLoadControl.Builder()
                        .setBufferDurationsMs(2_500, 8_000, 1_000, 1_000)
                        .build()
                )
                .build().also { created ->
                created.repeatMode = Player.REPEAT_MODE_OFF
                created.addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() { _showing.value = wanted }
                    override fun onVideoSizeChanged(videoSize: VideoSize) {}
                    override fun onPlayerError(error: com.google.android.exoplayer2.PlaybackException) {
                        Log.w(TAG, "Vista previa falló", error)
                        _showing.value = null
                    }
                })
                player = created
            }
            surface?.let { p.setVideoTextureView(it) }
            applyAudio(p, _muted.value)
            p.setMediaSource(source)
            p.prepare()
            p.playWhenReady = true
            // Sin sonido se corta al rato; con sonido sigue (lo estás escuchando)
            delay(MAX_MS)
            while (!_muted.value && wanted == url) delay(1_000)
            if (wanted == url) stopPlayback()
        }
    }

    /** La tarjeta que muestra la vista previa entrega su superficie de video. */
    fun attach(view: TextureView) {
        surface = view
        player?.setVideoTextureView(view)
    }

    fun detach(view: TextureView) {
        if (surface === view) {
            player?.clearVideoTextureView(view)
            surface = null
        }
    }

    /** Apaga la vista previa (al desplazarte, abrir un video o salir del Inicio). */
    fun stop() {
        wanted = null
        job?.cancel()
        stopPlayback()
    }

    private fun stopPlayback() {
        _showing.value = null
        _target.value = null
        player?.run { stop(); clearMediaItems() }
    }

    /** Libera el reproductor (la app pasa a segundo plano). */
    fun release() {
        stop()
        player?.release()
        player = null
    }
}
