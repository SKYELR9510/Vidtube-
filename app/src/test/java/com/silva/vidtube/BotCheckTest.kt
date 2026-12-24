package com.silva.vidtube

import com.silva.vidtube.data.KidsFallback
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException

class BotCheckTest {
    @Test
    fun elAvisoDeBotUsaElPlanB() {
        val bot = SignInConfirmNotBotException("YouTube probably temporarily blocked anonymous watch access with this IP")
        assertTrue(KidsFallback.isBotCheck(bot))
        assertTrue(KidsFallback.applies(bot))
        // Lo de antes sigue igual
        assertTrue(KidsFallback.applies(ContentNotAvailableException("Got error UNPLAYABLE: \"This video is not available\"")))
        assertFalse(KidsFallback.applies(PrivateContentException("This video is private")))
        assertFalse(KidsFallback.isBotCheck(ContentNotAvailableException("Got error UNPLAYABLE")))
    }

    @Test
    fun siNewPipeNoPuedeDescifrarSeUsaElPlanB() {
        // Lo que lanza NewPipe cuando YouTube cambia su reproductor (22 dic 2026)
        val noFn = ParsingException("Could not find deobfuscation function with any of the known patterns")
        assertTrue(KidsFallback.isDecipherFailure(noFn))
        assertTrue(KidsFallback.applies(noFn))
        val wrapped = ParsingException("Could not get stream info", ParsingException("Could not parse deobfuscation function"))
        assertTrue(KidsFallback.applies(wrapped))
        // Otros errores no cambian: un video privado no pasa al plan B
        assertFalse(KidsFallback.isDecipherFailure(PrivateContentException("This video is private")))
        assertFalse(KidsFallback.isDecipherFailure(ParsingException("Could not get upload date")))
    }
}
