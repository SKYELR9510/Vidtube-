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
    /** Espera con el video quieto antes de empezar (evita cargar mientras pasas rápido). */
    private const val DWELL_MS = 1_500L
    /** Cuánto dura como máximo la vista previa. */
    private const val MAX_MS = 45_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var player: ExoPlayer? = null
    private var job: Job? = null
    private var wanted: String? = null
    private var surface: TextureView? = null
    /**
     * Una sola consulta a la vez: la lectura de un video no se puede cortar a medias, así que
     * si pidiéramos una por cada parada al desplazarte se acumularían y la app se pondría lenta.
     */
    @Volatile private var loading = false

    private val _target = MutableStateFlow<String?>(null)
    /** Video que se está preparando: su tarjeta pone la superficie de video (invisible hasta tener imagen). */
    val target: StateFlow<String?> = _target.asStateFlow()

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

    /** Pide la vista previa de [url] (o ninguna con null). */
    fun request(context: Context, url: String?) {
        if (url == wanted) return
        wanted = url
        job?.cancel()
        stopPlayback()
        if (url == null || !allowed(context)) return
        val app = context.applicationContext
        job = scope.launch {
            delay(DWELL_MS)
            if (loading || wanted != url) return@launch
            loading = true
            val info = try {
                runCatching { Repository.stream(url) }.getOrNull()
            } finally {
                loading = false
            }
            if (info == null) return@launch
            if (wanted != url) {
                // Mientras se leía, el usuario siguió bajando: probamos con el video de ahora
                val now = wanted
                wanted = null
                request(app, now)
                return@launch
            }
            _target.value = url
            val source = runCatching { PlayerHolder.previewSource(info) }.getOrNull() ?: return@launch
            val p = player ?: ExoPlayer.Builder(app).build().also { created ->
                created.volume = 0f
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
            p.setMediaSource(source)
            p.prepare()
            p.playWhenReady = true
            delay(MAX_MS)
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
