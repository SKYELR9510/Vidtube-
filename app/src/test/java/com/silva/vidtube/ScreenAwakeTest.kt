package com.silva.vidtube

import com.google.android.exoplayer2.Player
import com.silva.vidtube.ui.ScreenAwake
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenAwakeTest {

    @Test
    fun encendidaMientrasSeReproduceOCarga() {
        assertTrue(ScreenAwake.shouldKeep(true, Player.STATE_READY, false))
        assertTrue(ScreenAwake.shouldKeep(true, Player.STATE_BUFFERING, false))
    }

    @Test
    fun seSueltaEnPausaAlTerminarOSinVideo() {
        assertFalse(ScreenAwake.shouldKeep(false, Player.STATE_READY, false))   // pausa
        assertFalse(ScreenAwake.shouldKeep(true, Player.STATE_ENDED, false))    // terminó
        assertFalse(ScreenAwake.shouldKeep(true, Player.STATE_IDLE, false))     // detenido / sin video
    }

    @Test
    fun seSueltaSiOtraAppTomaElAudio() {
        assertFalse(ScreenAwake.shouldKeep(true, Player.STATE_READY, true))
    }
}
