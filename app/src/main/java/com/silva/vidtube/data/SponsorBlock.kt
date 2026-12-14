package com.silva.vidtube.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Partes de un video que la comunidad SponsorBlock marcó como patrocinio, autopromoción,
 * pedido de suscripción, intro o final. Por privacidad no se envía el video exacto: solo
 * los primeros 4 caracteres de su huella (SHA-256) y aquí se filtra el que corresponde.
 */
object SponsorBlock {
    data class Segment(val startMs: Long, val endMs: Long, val category: String, val uuid: String) {
        /** Nombre para el aviso «… saltado». */
        val label: String
            get() = when (category) {
                "sponsor" -> "Patrocinio"
                "selfpromo" -> "Autopromoción"
                "interaction" -> "Pedido de suscripción"
                "intro" -> "Intro"
                "outro" -> "Final"
                "preview" -> "Avance"
                else -> "Segmento"
            }
    }

    private const val API = "https://sponsor.ajay.app/api/skipSegments/"

    fun videoId(url: String): String? =
        Regex("(?:v=|youtu\\.be/|shorts/|live/|embed/)([A-Za-z0-9_-]{11})").find(url)?.groupValues?.get(1)

    internal fun hashPrefix(videoId: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray())
        return d.joinToString("") { "%02x".format(it) }.take(4)
    }

    suspend fun segments(url: String, categories: List<String>): List<Segment> = withContext(Dispatchers.IO) {
        val id = videoId(url) ?: return@withContext emptyList()
        val cats = URLEncoder.encode(JSONArray(categories).toString(), "UTF-8")
        val conn = (URL("$API${hashPrefix(id)}?categories=$cats&actionType=skip").openConnection() as HttpURLConnection).apply {
            connectTimeout = 6_000
            readTimeout = 6_000
            setRequestProperty("User-Agent", "Vidtube")
        }
        try {
            if (conn.responseCode == 404) return@withContext emptyList() // nadie marcó nada
            if (conn.responseCode !in 200..299) return@withContext emptyList()
            parse(conn.inputStream.bufferedReader().use { it.readText() }, id)
        } finally {
            conn.disconnect()
        }
    }

    internal fun parse(body: String, videoId: String): List<Segment> {
        val arr = JSONArray(body)
        for (i in 0 until arr.length()) {
            val v = arr.getJSONObject(i)
            if (v.optString("videoID") != videoId) continue
            val segs = v.optJSONArray("segments") ?: return emptyList()
            return (0 until segs.length()).mapNotNull { j ->
                val s = segs.getJSONObject(j)
                val range = s.optJSONArray("segment") ?: return@mapNotNull null
                val start = (range.optDouble(0) * 1000).toLong()
                val end = (range.optDouble(1) * 1000).toLong()
                // Segmentos de menos de 1 s no valen la pena
                if (end - start < 1_000) null
                else Segment(start, end, s.optString("category"), s.optString("UUID"))
            }.sortedBy { it.startMs }
        }
        return emptyList()
    }
}
