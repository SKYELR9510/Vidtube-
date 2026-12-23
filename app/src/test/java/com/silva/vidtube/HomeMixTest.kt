package com.silva.vidtube

import com.silva.vidtube.data.HomeMix
import com.silva.vidtube.data.VideoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMixTest {
    private val now = System.currentTimeMillis() / 1000

    private fun v(id: String, views: Long = 1000, daysAgo: Long? = 1, short: Boolean = false, live: Boolean = false) = VideoItem(
        url = "https://www.youtube.com/watch?v=$id",
        title = "Video $id",
        thumbnail = null,
        channelName = "Canal",
        channelUrl = null,
        channelAvatar = null,
        durationSec = 200,
        views = views,
        uploaded = null,
        isLive = live,
        isShort = short,
        publishedAt = daysAgo?.let { now - it * 86_400 - 60 },
    )

    @Test
    fun loUltimoQueEscuchasVaPrimeroYPesaMas() {
        val nuevo = "Canción nueva" to (1..6).map { v("n$it") }
        val viejo = "Canción vieja" to (1..6).map { v("o$it") }
        val picks = HomeMix.listeningOrder(listOf(nuevo, viejo), watched = emptySet())
        // 3 del último grupo, luego 2 del anterior
        assertEquals(listOf("n1", "n2", "n3", "o1", "o2"), picks.take(5).map { it.video.url.substringAfter("v=") })
        assertEquals("Porque escuchaste «Canción nueva»", picks.first().reason)
        assertEquals(12, picks.size)
    }

    @Test
    fun paraTiSinVistosNiShortsNiDirectos() {
        val grupo = null to listOf(v("a"), v("b", short = true), v("c", live = true), v("d"))
        val picks = HomeMix.listeningOrder(listOf(grupo), watched = setOf(v("d").url))
        assertEquals(listOf("a"), picks.map { it.video.url.substringAfter("v=") })
        assertEquals("Según lo que escuchas", picks.first().reason)
    }

    @Test
    fun loNuevoEntraJustoDespuesDeLaTarjetaActual() {
        val list = listOf("a", "b", "c", "d")
        val out = HomeMix.insertAfter(list, index = 1, add = listOf("x", "c", "y")) { it }
        assertEquals(listOf("a", "b", "x", "y", "c", "d"), out)
        // Al final de la lista también funciona
        assertEquals(listOf("a", "z"), HomeMix.insertAfter(listOf("a"), 5, listOf("z")) { it })
    }

    @Test
    fun popularesPorVistasDelUltimoMes() {
        val pool = listOf(
            v("poco", views = 10), v("mucho", views = 5_000_000), v("viejo", views = 9_000_000, daysAgo = 90),
            v("short", views = 8_000_000, short = true), v("tendencia", views = 7_000_000), v("medio", views = 50_000),
        )
        val out = HomeMix.popularOrder(pool, exclude = setOf(v("tendencia").url))
        assertEquals(listOf("mucho", "medio", "poco"), out.map { it.url.substringAfter("v=") })
    }

    @Test
    fun nuevosLanzamientosLoMasNuevoPrimero() {
        val pool = listOf(v("tres", daysAgo = 3), v("hoy", daysAgo = 0), v("mes", daysAgo = 40), v("sinfecha", daysAgo = null))
        val out = HomeMix.newestOrder(pool)
        assertEquals(listOf("hoy", "tres", "sinfecha"), out.map { it.url.substringAfter("v=") })
    }

    @Test
    fun tituloCorto() {
        assertEquals("Hola", HomeMix.short("  Hola  "))
        val largo = HomeMix.short("Un título muy largo de una canción con muchas palabras", 20)
        assertTrue(largo.length <= 20)
        assertTrue(largo.endsWith("…"))
        assertFalse(HomeMix.fitsForYou(v("s", short = true), emptySet()))
    }
}
