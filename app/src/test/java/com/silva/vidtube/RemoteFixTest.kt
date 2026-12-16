package com.silva.vidtube

import com.silva.vidtube.data.RemoteFix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class RemoteFixTest {
    private fun repoFile(path: String): File =
        listOf(File(path), File("../$path")).first { it.exists() }

    @Test
    fun leeElConfigDelRepositorio() {
        val cfg = RemoteFix.parse(repoFile("remote/config.json").readText())!!
        assertEquals(listOf("tv", "main"), cfg.playerVariants)
        assertEquals(RemoteFix.BUNDLED_EJS, cfg.ejsVersion)
        // Las huellas del config coinciden con los archivos publicados
        assertEquals(RemoteFix.sha256(repoFile("remote/" + cfg.libPath).readBytes()), cfg.libSha256)
        assertEquals(RemoteFix.sha256(repoFile("remote/" + cfg.corePath).readBytes()), cfg.coreSha256)
    }

    @Test
    fun elSolucionadorIncluidoEsElMismoQueElRemoto() {
        assertEquals(
            RemoteFix.sha256(repoFile("remote/ejs/yt.solver.core.min.js").readBytes()),
            RemoteFix.sha256(repoFile("app/src/main/assets/ejs/yt.solver.core.min.js").readBytes()),
        )
    }

    @Test
    fun ignoraValoresPeligrososOInvalidos() {
        val cfg = RemoteFix.parse(
            """{"playerVariants":["../x","evil"],"solverTimeoutSec":5000,
               "ejs":{"version":"9.9","lib":"https://malo.com/x.js","core":"../../etc"}}"""
        )!!
        assertEquals(listOf("tv", "main"), cfg.playerVariants)
        assertEquals(120, cfg.solverTimeoutSec)
        assertEquals("ejs/yt.solver.lib.min.js", cfg.libPath)
        assertEquals("ejs/yt.solver.core.min.js", cfg.corePath)
        assertNull(RemoteFix.parse("no es json"))
    }
}
