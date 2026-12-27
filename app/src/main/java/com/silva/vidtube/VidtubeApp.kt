package com.silva.vidtube

import kotlinx.coroutines.launch
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.util.Log
import com.silva.vidtube.data.DownloaderImpl
import com.silva.vidtube.data.Library
import com.silva.vidtube.potoken.PoTokenProviderImpl
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor

class VidtubeApp : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this

        // Tendencias, Top 10 y búsquedas siempre de Perú y en español (como la PC y el TV), aunque el
        // celular esté en otro país o idioma. Si se pedía en el idioma del celular (inglés, por ejemplo),
        // YouTube devolvía los títulos de los resultados traducidos automáticamente.
        val country = "PE"
        NewPipe.init(
            DownloaderImpl.init(),
            Localization("es", country),
            ContentCountry(country)
        )
        YoutubeStreamExtractor.setPoTokenProvider(PoTokenProviderImpl)

        // Evita que errores tardíos de RxJava (WebView del PoToken) cierren la app
        RxJavaPlugins.setErrorHandler { Log.w("Vidtube", "Error RxJava no entregado", it) }

        // Ajustes remotos (antes que el reproductor: define el navegador de TV del plan B)
        com.silva.vidtube.data.RemoteFix.init(this)
        com.silva.vidtube.data.DeviceLoad.init(this)
        Library.init(this)
        com.silva.vidtube.data.FeedCache.init(this)
        com.silva.vidtube.data.HomePrefs.init(this)
        com.silva.vidtube.data.PlaybackPrefs.init(this)
        com.silva.vidtube.data.AudioCheck.init(this)
        com.silva.vidtube.data.Unplayable.init(this)
        com.silva.vidtube.data.Tmdb.init(this)
        com.silva.vidtube.data.UserLinks.init(this)
        com.silva.vidtube.data.PanelLinks.init(this)
        // Enlaces del panel web: se actualizan al abrir la app
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
            com.silva.vidtube.data.PanelLinks.refresh()
        }
        // Plan B de videos de niños: revisa si GitHub tiene un descifrador nuevo (una consulta
        // pequeña, como mucho cada 6 horas). Espera 20 s para no competir con el inicio.
        // La preparación del reproductor se hace al ver un video (NowPlaying), no aquí: así no
        // se carga el motor de Chrome mientras solo navegas por el Inicio.
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
            kotlinx.coroutines.delay(20_000)
            com.silva.vidtube.data.RemoteFix.refresh()
        }
        com.silva.vidtube.download.Downloads.init(this)

        val channel = NotificationChannel(
            PLAYBACK_CHANNEL_ID,
            "Reproducción",
            NotificationManager.IMPORTANCE_LOW
        ).apply { description = "Controles de reproducción en segundo plano" }
        val downloads = NotificationChannel(
            DOWNLOAD_CHANNEL_ID,
            "Descargas",
            NotificationManager.IMPORTANCE_LOW
        ).apply { description = "Progreso de las descargas" }
        getSystemService(NotificationManager::class.java).apply {
            createNotificationChannel(channel)
            createNotificationChannel(downloads)
        }
    }

    companion object {
        const val PLAYBACK_CHANNEL_ID = "playback"
        const val DOWNLOAD_CHANNEL_ID = "downloads"

        lateinit var instance: VidtubeApp
            private set
    }
}
