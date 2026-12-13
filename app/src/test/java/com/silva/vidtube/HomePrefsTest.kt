package com.silva.vidtube

import com.silva.vidtube.data.HomePrefs
import com.silva.vidtube.data.VideoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePrefsTest {
    @Test
    fun feedsSeGuardanYLeen() {
        val list = listOf(
            HomePrefs.Feed("a1", "Recetas peruanas", "recetas peruanas rápidas"),
            HomePrefs.Feed("b2", "Liga 1", "goles de la liga 1"),
        )
        val back = HomePrefs.parseFeeds(HomePrefs.feedsJson(list))
        assertEquals(list, back)
        assertEquals("f:a1", back[0].chipId)
        // Un feed vacío no se carga
        assertEquals(0, HomePrefs.parseFeeds("""[{"id":"x","name":"","q":"  "}]""").size)
    }

    @Test
    fun nombreCortoDelChip() {
        assertEquals("Cumbia para trabajar", HomePrefs.nameFor("  cumbia   para trabajar "))
        val largo = HomePrefs.nameFor("documentales de animales de la selva peruana")
        assertTrue(largo.length <= 22)
        assertTrue(largo.endsWith("…"))
    }

    private fun v(url: String, ch: String?) = VideoItem(
        url = url, title = "t", thumbnail = null, channelName = "Canal", channelUrl = ch,
        channelAvatar = null, durationSec = 60, views = 1, uploaded = null, isLive = false,
    )

    @Test
    fun noMeInteresaYCanalesBloqueados() {
        val hidden = setOf("https://y/1")
        val blocked = mapOf("https://y/@malo" to "Malo")
        assertFalse(HomePrefs.allowed(v("https://y/1", null), hidden, blocked))
        assertFalse(HomePrefs.allowed(v("https://y/2", "https://y/@malo"), hidden, blocked))
        assertTrue(HomePrefs.allowed(v("https://y/3", "https://y/@bueno"), hidden, blocked))
    }
}
