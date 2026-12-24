package com.silva.vidtube.data

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.services.youtube.InnertubeClientRequestInfo
import org.schabi.newpipe.extractor.services.youtube.ItagItem
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Plan B para videos "hechos para niños".
 *
 * Desde fines de octubre de 2026 YouTube ya no entrega esos videos al cliente que usa
 * NewPipe Extractor (visionOS) y responde "UNPLAYABLE: This video is not available".
 * yt-dlp lo resolvió pidiéndolos como si fuera un Smart TV Samsung (cliente TVHTML5),
 * y aquí hacemos lo mismo solo cuando falla el camino normal.
 *
 * Cuando NewPipe Extractor lo arregle, el camino normal volverá a funcionar
 * y este plan B dejará de usarse solo.
 */
object KidsFallback {
    private const val TAG = "VidtubeKids"

    const val TV_USER_AGENT_DEFAULT =
        "Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 (KHTML, like Gecko) " +
            "Version/2.4.0 TV Safari/538.1"
    private const val CLIENT_NAME = "TVHTML5"
    /** Navegador de TV que imitamos (se puede cambiar desde GitHub, ver RemoteFix). */
    val TV_USER_AGENT: String get() = RemoteFix.config.tvUserAgent
    private val CLIENT_VERSION: String get() = RemoteFix.config.tvClientVersion
    private const val CLIENT_ID = "7"

    /** Videos que se están reproduciendo con este plan B (el reproductor usa otro "navegador"). */
    private val tvVideos = ConcurrentHashMap.newKeySet<String>()

    fun isTvStream(videoId: String?) = videoId != null && tvVideos.contains(videoId)

    /** ¿Vale la pena intentar el plan B con este error? */
    fun applies(e: Throwable): Boolean =
        isBotCheck(e) || isDecipherFailure(e) || (
            e is ContentNotAvailableException &&
                e.javaClass == ContentNotAvailableException::class.java &&
                (e.message ?: "").contains("UNPLAYABLE", ignoreCase = true)
            )

    /**
     * El motor de NewPipe no pudo descifrar los enlaces porque YouTube cambió su reproductor
     * (pasó el 22 de dic de 2026: «Could not find/parse deobfuscation function», o se queda sin
     * ningún enlace: «Could not get any stream»). El plan B
     * descifra con el solucionador de yt-dlp, que se actualiza solo desde GitHub.
     */
    fun isDecipherFailure(e: Throwable): Boolean {
        var t: Throwable? = e
        var depth = 0
        while (t != null && depth < 6) {
            if (t is ContentNotAvailableException) return false
            val m = (t.message ?: "").lowercase()
            // Sin ningún enlace usable: NewPipe descarta los que no pudo descifrar y termina así
            if (t is org.schabi.newpipe.extractor.stream.StreamInfo.StreamExtractException) return true
            if (t is org.schabi.newpipe.extractor.exceptions.ExtractionException &&
                (DECIPHER_WORDS.any { it in m })
            ) return true
            if (t.javaClass.name.startsWith("org.mozilla.javascript")) return true
            t = t.cause
            depth++
        }
        return false
    }
    private val DECIPHER_WORDS = listOf("deobfuscat", "signature", "throttling", "decipher", "javascript", "player")

    /**
     * "Confirma que no eres un bot": YouTube desconfía de la red y bloquea al cliente de NewPipe
     * (visionOS), pero suele seguir entregando el video al cliente de TV. Mismo plan B.
     */
    fun isBotCheck(e: Throwable): Boolean =
        e is org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException

    /** Pide el video como Smart TV y arma un StreamInfo como el que da el extractor. */
    fun load(url: String): StreamInfo {
        val yt = ServiceList.YouTube
        val videoId = yt.streamLHFactory.getId(url)
        val loc = NewPipe.getPreferredLocalization()
        val country = NewPipe.getPreferredContentCountry()

        // Identificador de visitante (como hace yt-dlp): sin él YouTube a veces rechaza la TV
        val visitorData = runCatching {
            val web = InnertubeClientRequestInfo.ofWebClient()
            web.clientInfo.clientVersion = YoutubeParsingHelper.getClientVersion()
            YoutubeParsingHelper.getVisitorDataFromInnertube(
                web, loc, country, YoutubeParsingHelper.getYouTubeHeaders(),
                YoutubeParsingHelper.YOUTUBEI_V1_URL, null, false,
            )
        }.onFailure { Log.w(TAG, "Sin visitorData", it) }.getOrNull()

        val sts = JsSolver.signatureTimestamp(com.silva.vidtube.VidtubeApp.instance)
            ?: runCatching { YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId) }
                .onFailure { Log.w(TAG, "Sin signatureTimestamp", it) }
                .getOrNull()

        val body = JSONObject()
            .put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject()
                        .put("clientName", CLIENT_NAME)
                        .put("clientVersion", CLIENT_VERSION)
                        .put("deviceMake", "Samsung")
                        .put("deviceModel", "UKS9800")
                        .put("userAgent", TV_USER_AGENT)
                        .put("osName", "Tizen")
                        .put("osVersion", "2.4.0")
                        .put("hl", loc.localizationCode)
                        .put("gl", country.countryCode)
                        .apply { if (visitorData != null) put("visitorData", visitorData) }
                )
            )
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
            .apply {
                if (sts != null) {
                    put(
                        "playbackContext",
                        JSONObject().put(
                            "contentPlaybackContext",
                            JSONObject()
                                .put("html5Preference", "HTML5_PREF_WANTS")
                                .put("signatureTimestamp", sts)
                        )
                    )
                }
            }

        val headers = mutableMapOf(
            "User-Agent" to listOf(TV_USER_AGENT),
            "Content-Type" to listOf("application/json"),
            "Origin" to listOf("https://www.youtube.com"),
            "X-YouTube-Client-Name" to listOf(CLIENT_ID),
            "X-YouTube-Client-Version" to listOf(CLIENT_VERSION),
        )
        if (visitorData != null) headers["X-Goog-Visitor-Id"] = listOf(visitorData)
        val resp = DownloaderImpl.getInstance().post(
            "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
            headers,
            body.toString().toByteArray(),
        )
        if (resp.responseCode() != 200) {
            throw ContentNotAvailableException("Plan B (TV): YouTube respondió HTTP ${resp.responseCode()}")
        }
        val answeredAt = System.currentTimeMillis()
        val json = JSONObject(resp.responseBody() ?: throw ContentNotAvailableException("Plan B (TV): respuesta vacía"))
        // YouTube bloquea los enlaces de la TV mientras duraría su anuncio inicial
        val readyAt = answeredAt + (adWaitSeconds(json) * 1000).toLong()

        val playability = json.optJSONObject("playabilityStatus")
        val status = playability?.optString("status").orEmpty()
        if (!status.equals("OK", ignoreCase = true)) {
            throw ContentNotAvailableException(
                "Plan B (TV) también falló: $status ${playability?.optString("reason").orEmpty()}"
            )
        }

        val details = json.optJSONObject("videoDetails") ?: JSONObject()
        val streaming = json.optJSONObject("streamingData")
            ?: throw ContentNotAvailableException("Plan B (TV): sin formatos")

        // La respuesta de la TV a veces no trae título ni canal: los pedimos a oEmbed
        val oembed = if (details.optString("title").isBlank() || details.optString("author").isBlank()) {
            runCatching {
                JSONObject(
                    DownloaderImpl.getInstance()
                        .get("https://www.youtube.com/oembed?format=json&url=https://www.youtube.com/watch?v=$videoId")
                        .responseBody() ?: ""
                )
            }.onFailure { Log.w(TAG, "oEmbed falló", it) }.getOrNull()
        } else null

        val info = StreamInfo(
            yt.serviceId,
            "https://www.youtube.com/watch?v=$videoId",
            url,
            if (details.optBoolean("isLive")) StreamType.LIVE_STREAM else StreamType.VIDEO_STREAM,
            videoId,
            details.optString("title").ifBlank { oembed?.optString("title").orEmpty() },
            0,
        )
        val duration = details.optString("lengthSeconds").toLongOrNull() ?: 0L
        info.duration = duration
        info.viewCount = details.optString("viewCount").toLongOrNull() ?: -1
        info.uploaderName = details.optString("author")
        details.optString("channelId").takeIf { it.isNotBlank() }?.let {
            info.uploaderUrl = "https://www.youtube.com/channel/$it"
        }
        info.description = Description(details.optString("shortDescription"), Description.Type.PLAIN_TEXT)
        info.thumbnails = images(details.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))

        val videos = ArrayList<VideoStream>()
        val videoOnly = ArrayList<VideoStream>()
        val audios = ArrayList<AudioStream>()
        val all = ArrayList<JSONObject>()
        streaming.optJSONArray("formats")?.let { a -> for (i in 0 until a.length()) all += a.getJSONObject(i) }
        streaming.optJSONArray("adaptiveFormats")?.let { a -> for (i in 0 until a.length()) all += a.getJSONObject(i) }

        var firstError: String? = null
        var unsupported = 0

        // 1) Separar la URL base, la firma cifrada y el parámetro "n" de cada formato
        data class Raw(val f: JSONObject, val base: String, val s: String?, val sp: String, val n: String?)
        val raws = ArrayList<Raw>()
        for (f in all) {
            if (!ItagItem.isSupported(f.optInt("itag"))) {
                unsupported++
                continue
            }
            var base = f.optString("url")
            var sig: String? = null
            var sp = "signature"
            if (base.isBlank()) {
                val cipher = f.optString("signatureCipher").ifBlank { f.optString("cipher") }
                if (cipher.isBlank()) continue
                val params = cipher.split("&").associate {
                    it.substringBefore("=") to java.net.URLDecoder.decode(it.substringAfter("=", ""), "UTF-8")
                }
                base = params["url"] ?: continue
                sig = params["s"]
                sp = params["sp"] ?: "signature"
            }
            val n = android.net.Uri.parse(base).getQueryParameter("n")
            raws += Raw(f, base, sig, sp, n)
        }

        // 2) Resolver todos los desafíos de una vez con el reproductor de YouTube
        val ctx = com.silva.vidtube.VidtubeApp.instance
        val sigs = raws.mapNotNull { it.s }
        val ns = raws.mapNotNull { it.n }
        val (sigMap, nMap) = try {
            JsSolver.solve(ctx, sigs, ns)
        } catch (e: Exception) {
            Log.w(TAG, "Solucionador falló", e)
            // ¿Hay un solucionador más nuevo en GitHub? Se descarga y se reintenta una vez
            val retried = if (RemoteFix.refresh(force = true)) {
                runCatching { JsSolver.solve(ctx, sigs, ns) }.getOrNull()
            } else null
            retried ?: run {
                firstError = "${e.javaClass.simpleName}: ${e.message}".take(160)
                emptyMap<String, String>() to emptyMap()
            }
        }

        // 3) Armar las URLs finales y los streams
        for (r in raws) {
            val f = r.f
            val itag = f.optInt("itag")
            var streamUrl = r.base
            if (r.s != null) {
                val solved = sigMap[r.s]
                if (solved == null) {
                    if (firstError == null) firstError = "Firma sin resolver"
                    continue
                }
                streamUrl += "&${r.sp}=" + java.net.URLEncoder.encode(solved, "UTF-8")
            }
            if (r.n != null) {
                nMap[r.n]?.let { streamUrl = replaceParam(streamUrl, "n", it) }
            }
            val item = runCatching { ItagItem(ItagItem.getItag(itag)) }.getOrNull() ?: continue
            fillItag(item, f, duration)
            val mime = f.optString("mimeType")
            val format = when {
                mime.startsWith("video/mp4") -> MediaFormat.MPEG_4
                mime.startsWith("video/webm") -> MediaFormat.WEBM
                mime.startsWith("audio/mp4") -> MediaFormat.M4A
                mime.startsWith("audio/webm") -> MediaFormat.WEBMA_OPUS
                else -> item.mediaFormat
            }
            when (item.itagType) {
                ItagItem.ItagType.AUDIO -> audios += AudioStream.Builder()
                    .setId(itag.toString())
                    .setContent(streamUrl, true)
                    .setMediaFormat(format)
                    .setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP)
                    .setAverageBitrate(f.optInt("averageBitrate", f.optInt("bitrate")) / 1000)
                    .setItagItem(item)
                    .build()
                ItagItem.ItagType.VIDEO, ItagItem.ItagType.VIDEO_ONLY -> {
                    val onlyVideo = item.itagType == ItagItem.ItagType.VIDEO_ONLY
                    val stream = VideoStream.Builder()
                        .setId(itag.toString())
                        .setContent(streamUrl, true)
                        .setMediaFormat(format)
                        .setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP)
                        .setIsVideoOnly(onlyVideo)
                        .setResolution(f.optString("qualityLabel").ifBlank { item.resolutionString ?: "" })
                        .setItagItem(item)
                        .build()
                    if (onlyVideo) videoOnly += stream else videos += stream
                }
                else -> {}
            }
        }
        if (videos.isEmpty() && videoOnly.isEmpty() && audios.isEmpty()) {
            val abr = streaming.has("serverAbrStreamingUrl")
            throw ContentNotAvailableException(
                "Plan B (TV): no se pudo leer ningún formato (${all.size} formatos, " +
                    "$unsupported no soportados, abr=$abr). ${firstError ?: ""}"
            )
        }
        // La TV recibe los enlaces con un tiempo de espera (YouTube los rechaza con 403 durante
        // unos segundos, el lugar de su anuncio). Esperamos a que estén listos antes de reproducir.
        (audios.firstOrNull()?.content ?: videoOnly.firstOrNull()?.content ?: videos.firstOrNull()?.content)
            ?.let { waitUntilReady(it, readyAt) }
        info.videoStreams = videos
        info.videoOnlyStreams = videoOnly
        info.audioStreams = audios
        completeMetadata(info, videoId, oembed)
        tvVideos += videoId
        Log.i(TAG, "Video $videoId cargado con el plan B (TV): ${videoOnly.size} video, ${audios.size} audio")
        return info
    }

    /**
     * Segundos que YouTube bloquea los enlaces de la TV (el lugar del anuncio previo), como lo
     * calcula yt-dlp: duración del anuncio o el momento en que se puede saltar. Máximo 40 s.
     */
    fun adWaitSeconds(json: JSONObject): Double {
        var wait = 0.0
        fun visit(r: JSONObject?) {
            if (r == null) return
            val skip = r.optDouble("skipOffsetMilliseconds", Double.NaN)
            val secs = if (!skip.isNaN() && skip > 0) skip / 1000.0
            else Regex("""(?:^|&)length_seconds=(\d+)""").find(r.optString("playerVars"))
                ?.groupValues?.get(1)?.toDoubleOrNull() ?: return
            wait = maxOf(wait, secs)
        }
        fun walk(n: Any?) {
            when (n) {
                is JSONObject -> {
                    n.optJSONObject("instreamVideoAdRenderer")?.let { visit(it) }
                    n.keys().forEach { walk(n.opt(it)) }
                }
                is JSONArray -> for (i in 0 until n.length()) walk(n.opt(i))
            }
        }
        json.optJSONArray("adPlacements")?.let { a ->
            for (i in 0 until a.length()) {
                val r = a.optJSONObject(i)?.optJSONObject("adPlacementRenderer") ?: continue
                if (r.optJSONObject("config")?.optJSONObject("adPlacementConfig")?.optString("kind") == "AD_PLACEMENT_KIND_START") {
                    visit(r.optJSONObject("renderer")?.optJSONObject("instreamVideoAdRenderer"))
                }
            }
        }
        json.optJSONArray("adSlots")?.let { a ->
            for (i in 0 until a.length()) {
                val r = a.optJSONObject(i)?.optJSONObject("adSlotRenderer") ?: continue
                if (r.optJSONObject("adSlotMetadata")?.optString("triggerEvent") == "SLOT_TRIGGER_EVENT_BEFORE_CONTENT") {
                    walk(r.opt("fulfillmentContent"))
                }
            }
        }
        return minOf(wait, 40.0)
    }

    /**
     * Pide 1 byte del enlace: si YouTube responde 403 (todavía no está disponible), reintenta
     * cada 0,7 s hasta 8 s. Si el enlace ya está listo, cuesta una sola consulta pequeña.
     */
    private fun waitUntilReady(url: String, readyAt: Long) {
        val client = DownloaderImpl.getInstance().client
        val early = readyAt - System.currentTimeMillis()
        if (early > 0) {
            Log.i(TAG, "YouTube pide esperar ${early / 1000} s antes de entregar el video")
            Thread.sleep(early + 300)
        }
        val deadline = System.currentTimeMillis() + 8_000
        var tries = 0
        while (true) {
            tries++
            val code = runCatching {
                client.newCall(
                    okhttp3.Request.Builder().url(url)
                        .header("User-Agent", TV_USER_AGENT)
                        .header("Range", "bytes=0-0")
                        .build()
                ).execute().use { it.code }
            }.getOrElse { return } // sin red: que el reproductor lo intente
            if (code != 403) {
                if (tries > 1) Log.i(TAG, "Enlace listo tras $tries intentos")
                return
            }
            if (System.currentTimeMillis() > deadline) {
                Log.w(TAG, "YouTube sigue rechazando el enlace (403)")
                RemoteFix.refresh(force = true)
                throw ContentNotAvailableException("Plan B (TV): YouTube rechazó los enlaces (403)")
            }
            Thread.sleep(700)
        }
    }

    /**
     * La respuesta de la TV trae pocos datos (a veces ni el título). Completamos con
     * oEmbed (título, canal, miniatura) y buscamos videos parecidos para la reproducción
     * automática, porque la TV no entrega "relacionados".
     */
    private fun completeMetadata(info: StreamInfo, videoId: String, o: JSONObject?) {
        if (o != null) {
            if (info.uploaderName.isNullOrBlank()) info.uploaderName = o.optString("author_name")
            if (info.uploaderUrl.isNullOrBlank()) {
                o.optString("author_url").takeIf { it.isNotBlank() }?.let { info.uploaderUrl = it }
            }
            if (info.thumbnails.isEmpty()) {
                o.optString("thumbnail_url").takeIf { it.isNotBlank() }?.let {
                    val h = o.optInt("thumbnail_height", Image.HEIGHT_UNKNOWN)
                    info.thumbnails = listOf(
                        Image(it, h, o.optInt("thumbnail_width", Image.WIDTH_UNKNOWN), Image.ResolutionLevel.fromHeight(h))
                    )
                }
            }
        }

        // Avatar del canal
        runCatching {
            val url = info.uploaderUrl
            if (!url.isNullOrBlank() && info.uploaderAvatars.isEmpty()) {
                val ch = org.schabi.newpipe.extractor.channel.ChannelInfo.getInfo(ServiceList.YouTube, url)
                info.uploaderAvatars = ch.avatars
                if (info.uploaderSubscriberCount < 0) info.uploaderSubscriberCount = ch.subscriberCount
            }
        }.onFailure { Log.w(TAG, "Sin datos del canal", it) }

        // "Relacionados": buscamos por el título para que la reproducción automática siga
        runCatching {
            val title = info.name
            if (!title.isNullOrBlank()) {
                val yt = ServiceList.YouTube
                val search = org.schabi.newpipe.extractor.search.SearchInfo.getInfo(
                    yt, yt.searchQHFactory.fromQuery(title)
                )
                info.relatedItems = search.relatedItems
                    .filterIsInstance<org.schabi.newpipe.extractor.stream.StreamInfoItem>()
                    .filter { it.url?.contains(videoId) != true }
                    .take(20)
            }
        }.onFailure { Log.w(TAG, "Búsqueda de relacionados falló", it) }
    }

    private fun replaceParam(url: String, key: String, value: String): String =
        url.replace(Regex("([?&])$key=[^&]*"), "$1$key=" + java.net.URLEncoder.encode(value, "UTF-8"))

    private fun fillItag(item: ItagItem, f: JSONObject, durationSec: Long) {
        f.optString("contentLength").toLongOrNull()?.let { item.contentLength = it }
        f.optString("approxDurationMs").toLongOrNull()?.let { item.approxDurationMs = it }
            ?: run { if (durationSec > 0) item.approxDurationMs = durationSec * 1000 }
        if (f.has("bitrate")) item.bitrate = f.optInt("bitrate")
        if (f.has("width")) item.width = f.optInt("width")
        if (f.has("height")) item.height = f.optInt("height")
        if (f.has("fps")) item.fps = f.optInt("fps")
        f.optJSONObject("initRange")?.let {
            item.initStart = it.optString("start").toIntOrNull() ?: 0
            item.initEnd = it.optString("end").toIntOrNull() ?: 0
        }
        f.optJSONObject("indexRange")?.let {
            item.indexStart = it.optString("start").toIntOrNull() ?: 0
            item.indexEnd = it.optString("end").toIntOrNull() ?: 0
        }
        f.optString("quality").takeIf { it.isNotBlank() }?.let { item.quality = it }
        Regex("codecs=\"([^\"]+)\"").find(f.optString("mimeType"))?.groupValues?.get(1)?.let { item.codec = it }
        if (f.has("audioSampleRate")) f.optString("audioSampleRate").toIntOrNull()?.let { item.sampleRate = it }
        if (f.has("audioChannels")) item.audioChannels = f.optInt("audioChannels")
    }

    private fun images(arr: JSONArray?): List<Image> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val h = o.optInt("height", Image.HEIGHT_UNKNOWN)
            Image(
                o.optString("url"),
                h,
                o.optInt("width", Image.WIDTH_UNKNOWN),
                Image.ResolutionLevel.fromHeight(h),
            )
        }
    }
}
