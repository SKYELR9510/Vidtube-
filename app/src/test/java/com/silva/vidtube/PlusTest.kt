package com.silva.vidtube

import com.silva.vidtube.data.PlaybackPrefs
import com.silva.vidtube.data.SponsorBlock
import com.silva.vidtube.data.VideoItem
import com.silva.vidtube.player.AutoQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlusTest {
    private fun v(n: Int, dur: Long = 300, short: Boolean = false) = VideoItem(
        url = "https://www.youtube.com/watch?v=vid$n", title = "Video $n", thumbnail = null,
        channelName = "Canal", channelUrl = "https://www.youtube.com/@c$n", channelAvatar = null,
        durationSec = dur, views = 1, uploaded = null, isLive = false, isShort = short,
    )

    @Before fun limpia() = AutoQueue.clear()

    @Test
    fun laColaSeLlenaSolaYSigue() {
        AutoQueue.refill((1..20).map { v(it) }, played = setOf(v(2).url), current = v(1).url)
        val q = AutoQueue.items.value
        assertEquals(AutoQueue.TARGET, q.size)
        assertTrue(q.none { it.video.url == v(1).url || it.video.url == v(2).url })
        // Al abrir el siguiente, la cola avanza y se vuelve a rellenar
        val next = AutoQueue.next()!!
        AutoQueue.onOpened(next)
        assertEquals(AutoQueue.TARGET - 1, AutoQueue.items.value.size)
        AutoQueue.refill((30..40).map { v(it) }, emptySet(), next.url)
        assertEquals(AutoQueue.TARGET, AutoQueue.items.value.size)
    }

    @Test
    fun reproducirDespuesVaPrimeroYSeRespeta() {
        AutoQueue.refill((1..5).map { v(it) }, emptySet(), "x")
        AutoQueue.playLater(v(99))
        assertEquals(v(99).url, AutoQueue.next()!!.url)
        // Si eliges otro video a mano, los automáticos se rehacen pero el tuyo queda
        AutoQueue.onOpened(v(50))
        assertEquals(listOf(v(99).url), AutoQueue.items.value.map { it.video.url })
        AutoQueue.remove(v(99).url)
        assertNull(AutoQueue.next())
    }

    @Test
    fun noMeteShortsNiDirectos() {
        AutoQueue.refill(listOf(v(1, dur = 40, short = true), v(2, dur = 0), v(3)), emptySet(), "x")
        assertEquals(listOf(v(3).url), AutoQueue.items.value.map { it.video.url })
    }

    @Test
    fun patrociniosDeSponsorBlock() {
        assertEquals("dQw4w9WgXcQ", SponsorBlock.videoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=1"))
        assertEquals("dQw4w9WgXcQ", SponsorBlock.videoId("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals(4, SponsorBlock.hashPrefix("dQw4w9WgXcQ").length)
        val body = """[{"videoID":"otro","segments":[]},
            {"videoID":"dQw4w9WgXcQ","segments":[
              {"segment":[120.5,180.0],"category":"sponsor","UUID":"b"},
              {"segment":[10.0,10.4],"category":"interaction","UUID":"c"},
              {"segment":[1.0,6.0],"category":"intro","UUID":"a"}]}]"""
        val segs = SponsorBlock.parse(body, "dQw4w9WgXcQ")
        assertEquals(listOf("a", "b"), segs.map { it.uuid }) // ordenados y sin el de < 1 s
        assertEquals(120_500L, segs[1].startMs)
        assertEquals("Patrocinio", segs[1].label)
    }

    @Test
    fun etiquetaDeVelocidad() {
        assertEquals("1,5×", PlaybackPrefs.label(1.5f))
        assertEquals("2×", PlaybackPrefs.label(2f))
        assertEquals(1f, PlaybackPrefs.speedFor(null))
    }
}

class AudioCheckTest {
    private fun v(title: String, min: Long) = com.silva.vidtube.data.VideoItem(
        url = "u$title", title = title, thumbnail = null, channelName = "c", channelUrl = null,
        channelAvatar = null, durationSec = min * 60, views = 1, uploaded = null, isLive = false,
    )

    @org.junit.Test
    fun soloMixesYConciertosLargos() {
        val ac = com.silva.vidtube.data.AudioCheck
        org.junit.Assert.assertTrue(ac.isCandidate(v("MIX CUMBIA SUREÑA 2025 | DJ Monteza", 56)))
        org.junit.Assert.assertTrue(ac.isCandidate(v("Los Ronisch Concierto Completo de Lujo 4K", 45)))
        org.junit.Assert.assertTrue(ac.isCandidate(v("Grupo 5 EN VIVO desde el Estadio", 90)))
        org.junit.Assert.assertFalse(ac.isCandidate(v("Mix de recetas rápidas", 8)))   // corto
        org.junit.Assert.assertTrue(ac.isCandidate(v("Cumbia sureña 2024 lo más nuevo", 50)))    // género musical
        org.junit.Assert.assertTrue(ac.isCandidate(v("Huaynos del recuerdo", 12)))
        org.junit.Assert.assertFalse(ac.isCandidate(v("Documental de la Amazonía", 60))) // no es música
    }

    @org.junit.Test
    fun silencioDigitalEnCualquierPunto() {
        val ac = com.silva.vidtube.data.AudioCheck
        val pts = ac.points(3_600_000_000L)
        org.junit.Assert.assertEquals(24, pts.size)
        org.junit.Assert.assertTrue(pts.first() > 60_000_000L && pts.last() < 3_550_000_000L)
        org.junit.Assert.assertEquals(false, ac.isMutedPattern(listOf(0.4f, 0.6f, 0.3f)))
        org.junit.Assert.assertEquals(true, ac.isMutedPattern(listOf(0.4f, 0.0f, 0.3f)))   // medio cortado
        org.junit.Assert.assertEquals(true, ac.isMutedPattern(listOf(0.001f, 0.5f)))       // inicio cortado
        org.junit.Assert.assertEquals(null, ac.isMutedPattern(emptyList()))
    }
}
