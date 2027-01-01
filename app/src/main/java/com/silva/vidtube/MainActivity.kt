package com.silva.vidtube

import android.Manifest
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import com.google.android.exoplayer2.Player
import com.silva.vidtube.data.Library
import com.silva.vidtube.data.Repository
import com.silva.vidtube.player.NowPlaying
import com.silva.vidtube.player.PlayerHolder
import com.silva.vidtube.ui.VidtubeRoot
import com.silva.vidtube.ui.VidtubeTheme
import com.silva.vidtube.ui.pendingChannel
import org.schabi.newpipe.extractor.StreamingService

class MainActivity : ComponentActivity() {

    private val inPip = mutableStateOf(false)

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val storagePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        addOnPictureInPictureModeChangedListener { info ->
            inPip.value = info.isInPictureInPictureMode
            if (info.isInPictureInPictureMode) {
                updatePip()
            } else if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                // Se cerró la ventana flotante con la ✕ (no se volvió a la app): el video no sigue sonando escondido
                if (!Library.settings.value.backgroundPlay) PlayerHolder.playerOrNull?.pause()
            }
        }
        // Botones de la ventana flotante: ⏮ ⏯ ⏭ y cerrar
        ContextCompat.registerReceiver(this, pipReceiver, IntentFilter(ACTION_PIP), ContextCompat.RECEIVER_NOT_EXPORTED)

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (Build.VERSION.SDK_INT < 29 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }

        com.silva.vidtube.ui.lightTheme.value = Library.settings.value.lightMode
        setContent {
            VidtubeTheme {
                VidtubeRoot(isInPip = inPip.value)
            }
        }

        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** Abre links de YouTube compartidos o tocados en otras apps. */
    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(EXTRA_OPEN_DOWNLOADS, false)) {
            com.silva.vidtube.ui.pendingRoute.value = "downloads"
            return
        }
        val raw = when (intent.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        } ?: return
        val url = Regex("https?://\\S+").find(raw)?.value ?: return
        val type = runCatching { Repository.yt.getLinkTypeByUrl(url) }.getOrNull()
        when (type) {
            StreamingService.LinkType.STREAM -> NowPlaying.openUrl(this, url)
            StreamingService.LinkType.CHANNEL -> pendingChannel.value = url
            else -> {}
        }
    }

    // ---------- Ventana flotante (imagen en imagen) ----------

    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val p = PlayerHolder.playerOrNull
            when (intent.getIntExtra(EXTRA_PIP, 0)) {
                PIP_PLAY -> p?.play()
                PIP_PAUSE -> p?.pause()
                PIP_PREV -> NowPlaying.playPrevious(this@MainActivity)
                PIP_NEXT -> NowPlaying.playNext(this@MainActivity)
                PIP_BACK10 -> p?.let { it.seekTo((it.currentPosition - 10_000).coerceAtLeast(0)) }
                PIP_CLOSE -> {
                    // Cierra el video y la ventana flotante
                    NowPlaying.close(this@MainActivity)
                    finishAndRemoveTask()
                    return
                }
            }
            updatePip()
        }
    }

    /** Cambia el botón ⏯ al instante cuando el video se pausa o sigue (desde la ventana o desde los audífonos). */
    private val pipPlayerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isInPictureInPictureMode || Build.VERSION.SDK_INT >= 31) updatePip()
        }
        override fun onVideoSizeChanged(videoSize: com.google.android.exoplayer2.video.VideoSize) {
            if (isInPictureInPictureMode) updatePip()   // otro video con otra forma: la ventana se ajusta
        }
    }
    private var listenerOn = false

    private fun pipAction(code: Int, icon: Int, title: String): RemoteAction {
        val pi = PendingIntent.getBroadcast(
            this, code, Intent(ACTION_PIP).setPackage(packageName).putExtra(EXTRA_PIP, code),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return RemoteAction(Icon.createWithResource(this, icon), title, title, pi)
    }

    private fun pipParams(): PictureInPictureParams {
        val player = PlayerHolder.playerOrNull
        val size = player?.videoSize
        val ratio = if (size != null && size.width > 0 && size.height > 0) {
            Rational(size.width, size.height).coerceRatio()
        } else Rational(16, 9)
        val playing = player?.isPlaying == true
        val hayMas = NowPlaying.upNext.value != null
        // Android muestra hasta 3 botones (más en algunos teléfonos): ⏮/⏪ ⏯ ⏭/✕
        val actions = listOfNotNull(
            if (hayMas) pipAction(PIP_PREV, android.R.drawable.ic_media_previous, "Anterior")
            else pipAction(PIP_BACK10, android.R.drawable.ic_media_rew, "Retroceder 10 s"),
            if (playing) pipAction(PIP_PAUSE, android.R.drawable.ic_media_pause, "Pausar")
            else pipAction(PIP_PLAY, android.R.drawable.ic_media_play, "Reproducir"),
            if (hayMas) pipAction(PIP_NEXT, android.R.drawable.ic_media_next, "Siguiente") else null,
            pipAction(PIP_CLOSE, android.R.drawable.ic_menu_close_clear_cancel, "Cerrar"),
        ).take(maxPipActions())
        val b = PictureInPictureParams.Builder().setAspectRatio(ratio).setActions(actions)
        if (Build.VERSION.SDK_INT >= 31) {
            // Al ir al inicio con un video sonando, entra solo y con animación suave
            b.setAutoEnterEnabled(canPip()).setSeamlessResizeEnabled(true)
        }
        return b.build()
    }

    private fun maxPipActions(): Int = runCatching { maxNumPictureInPictureActions }.getOrDefault(3).coerceAtLeast(1)

    private fun canPip(): Boolean {
        val player = PlayerHolder.playerOrNull ?: return false
        return Library.settings.value.pictureInPicture &&
            NowPlaying.state.value != null &&
            player.isPlaying &&
            player.videoFormat != null &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }

    private fun updatePip() {
        val p = PlayerHolder.playerOrNull
        if (p != null && !listenerOn) { p.addListener(pipPlayerListener); listenerOn = true }
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        runCatching { setPictureInPictureParams(pipParams()) }
    }

    override fun onResume() {
        super.onResume()
        updatePip()   // deja listos los botones y la entrada automática (Android 12+)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // En Android 12+ normalmente entra solo (setAutoEnterEnabled); si no alcanzó a activarse, se pide aquí
        if (!isInPictureInPictureMode && canPip()) runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onStop() {
        super.onStop()
        NowPlaying.saveCurrentPosition()
        // Lo que quedó pendiente de guardar se escribe ya (por si Android cierra la app)
        Library.flushNow()
        // Los Shorts no suenan en segundo plano
        if (PlayerHolder.shortsMode && !isChangingConfigurations) PlayerHolder.playerOrNull?.pause()
        val keepPlaying = Library.settings.value.backgroundPlay || isInPictureInPictureMode
        if (!keepPlaying && !isChangingConfigurations) PlayerHolder.playerOrNull?.pause()
        // Sigue sonando sin que nadie vea la imagen: solo el sonido (menos calor y batería)
        if (!isChangingConfigurations) PlayerHolder.setVideoHidden(true)
    }

    override fun onStart() {
        super.onStart()
        PlayerHolder.setVideoHidden(false)
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(pipReceiver) }
        if (listenerOn) runCatching { PlayerHolder.playerOrNull?.removeListener(pipPlayerListener) }
        super.onDestroy()
        // Si la app se cierra del todo y no hay nada sonando, liberamos todo
        if (isFinishing && PlayerHolder.playerOrNull?.isPlaying != true) {
            NowPlaying.close(this)
        }
    }

    companion object {
        const val EXTRA_OPEN_DOWNLOADS = "open_downloads"
        private const val ACTION_PIP = "com.silva.vidtube.PIP"
        private const val EXTRA_PIP = "pip"
        private const val PIP_PLAY = 1
        private const val PIP_PAUSE = 2
        private const val PIP_PREV = 3
        private const val PIP_NEXT = 4
        private const val PIP_BACK10 = 5
        private const val PIP_CLOSE = 6
    }

    /** Android solo acepta proporciones entre 1:2,39 y 2,39:1 en imagen en imagen. */
    private fun Rational.coerceRatio(): Rational {
        val v = toFloat()
        return when {
            v > 2.39f -> Rational(239, 100)
            v < 1 / 2.39f -> Rational(100, 239)
            else -> this
        }
    }
}
