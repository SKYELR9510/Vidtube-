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
        channelName = "Canal $n", channelUrl = "https://www.youtube.com/@c$n", channelAvatar = null,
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
    fun mixSinRevisarNoSeMuestraEnElInicio() {
        val ac = com.silva.vidtube.data.AudioCheck
        val mix = v("MIX CUMBIA SUREÑA 2025 | DJ Monteza", 56)
        val normal = v("Documental de la Amazonía", 60)
        org.junit.Assert.assertFalse(ac.ready(mix, emptySet(), emptySet()))           // aún sin revisar
        org.junit.Assert.assertTrue(ac.ready(mix, emptySet(), setOf(mix.url)))         // revisado y limpio
        org.junit.Assert.assertFalse(ac.ready(mix, setOf(mix.url), setOf(mix.url)))    // con partes calladas
        org.junit.Assert.assertTrue(ac.ready(normal, emptySet(), emptySet()))          // no es un mix: siempre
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

class AuditTest {
    @org.junit.Test
    fun colaSinLaMismaCancionRepetida() {
        val q = com.silva.vidtube.player.AutoQueue
        org.junit.Assert.assertTrue(q.similar(q.words("RHENNÉ 🐸💓( VIDEO OFICIAL)"), q.words("Rhenné")))
        org.junit.Assert.assertTrue(q.similar(q.words("Rhenné"), q.words("LARA CAMPOS - RHENEÉ (Videoclip Oficial)")))
        org.junit.Assert.assertFalse(q.similar(q.words("Rhenné"), q.words("Pepa la cerdita canción")))
        org.junit.Assert.assertFalse(q.similar(q.words("Grandes éxitos de los 80 y 90"), q.words("Lo mejor del rock en español")))
    }

    @org.junit.Test
    fun fechaEnInglesSePasaAEspanol() {
        org.junit.Assert.assertEquals("hace 2 años", com.silva.vidtube.data.friendlyDate("2 years ago", null))
        org.junit.Assert.assertEquals("hace 4 meses", com.silva.vidtube.data.friendlyDate("hace 4 meses", null))
    }
}

class UnplayableTest {
    @org.junit.Test
    fun detectaRestriccionDeEdad() {
        val u = com.silva.vidtube.data.Unplayable
        val yt = org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException(
            "Got error LOGIN_REQUIRED: \"Sign in to confirm your age\"",
        )
        org.junit.Assert.assertTrue(u.isAgeRestricted(yt))
        org.junit.Assert.assertTrue(u.isAgeRestricted(RuntimeException("envuelto", yt)))
        org.junit.Assert.assertTrue(
            u.isAgeRestricted(org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException("x")),
        )
        org.junit.Assert.assertFalse(u.isAgeRestricted(java.io.IOException("timeout")))
        org.junit.Assert.assertFalse(u.isAgeRestricted(null))
    }
}
