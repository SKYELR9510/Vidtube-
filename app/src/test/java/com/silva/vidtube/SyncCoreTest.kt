package com.silva.vidtube

import com.silva.vidtube.data.ChannelItem
import com.silva.vidtube.data.SyncCore
import com.silva.vidtube.data.SyncCore.Change
import com.silva.vidtube.data.SyncCore.Entry
import com.silva.vidtube.data.SyncCore.Local
import com.silva.vidtube.data.VideoItem
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Servidor de mentira con las mismas reglas que panel/cuentas_lib.php: gana el ts más reciente. */
private class FakeServer {
    private class Row(val ts: Long, val deleted: Boolean, val data: JSONObject, var seq: Int)
    private val rows = LinkedHashMap<String, Row>()
    private var seq = 0

    fun push(changes: List<Change>) {
        for (c in changes) {
            val id = SyncCore.id(c.kind, c.key)
            val old = rows[id]
            if (old != null && old.ts >= c.ts) continue
            rows[id] = Row(c.ts, c.deleted, c.data, ++seq)
        }
    }

    /** (cambios, cursor) */
    fun pull(since: Int): Pair<List<Change>, Int> {
        val out = rows.entries.filter { it.value.seq > since }.sortedBy { it.value.seq }.map { (id, r) ->
            Change(id.substringBefore('|'), id.substringAfter('|'), r.ts, r.deleted, r.data)
        }
        return out to (rows.values.maxOfOrNull { it.seq } ?: since)
    }
}

/** Un dispositivo: hace lo mismo que Sync.syncNow, pero sin red ni Android. */
private class Device(var local: Local = Local()) {
    val baseline = HashMap<String, Entry>()
    var histTop: String? = null
    var cursor = 0
    var skip: Set<String> = emptySet()

    fun sync(server: FakeServer, now: Long) {
        val (remote, cur) = server.pull(cursor)
        val round = SyncCore.plan(local, baseline, histTop, remote, now, skip)
        round.result?.let { local = it }
        cursor = cur
        histTop = round.top
        server.push(round.pending)
        round.commit(baseline)
    }
}

private fun video(n: Int) = VideoItem(
    url = "https://www.youtube.com/watch?v=video$n", title = "Video $n", thumbnail = null, channelName = "Canal",
    channelUrl = null, channelAvatar = null, durationSec = 100, views = 10, uploaded = null, isLive = false,
)

private fun channel(n: Int) = ChannelItem("https://www.youtube.com/channel/UC$n", "Canal $n", null)

class SyncCoreTest {
    @Test
    fun unDispositivoNuevoRecuperaTodoEnElMismoOrden() {
        val server = FakeServer()
        val phone = Device(Local(subs = listOf(channel(1), channel(2)), hist = listOf(video(3), video(2), video(1)), liked = listOf(video(2))))
        phone.sync(server, 1_000_000)

        val newPhone = Device()
        newPhone.sync(server, 2_000_000)
        assertEquals(listOf("Canal 1", "Canal 2"), newPhone.local.subs.map { it.name })
        assertEquals(phone.local.hist.map { it.url }, newPhone.local.hist.map { it.url })
        assertEquals(listOf(video(2).url), newPhone.local.liked.map { it.url })
    }

    @Test
    fun loQueSeBorraEnUnLadoSeBorraEnElOtro() {
        val server = FakeServer()
        val phone = Device(Local(subs = listOf(channel(1), channel(2)), hist = listOf(video(2), video(1))))
        val pc = Device()
        phone.sync(server, 1_000)
        pc.sync(server, 2_000)
        assertEquals(2, pc.local.subs.size)

        // En la PC: se quita una suscripción y un video del historial
        pc.local = pc.local.copy(subs = pc.local.subs.filter { it.name != "Canal 1" }, hist = pc.local.hist.filter { it.title != "Video 1" })
        pc.sync(server, 3_000)
        phone.sync(server, 4_000)
        assertEquals(listOf("Canal 2"), phone.local.subs.map { it.name })
        assertEquals(listOf(video(2).url), phone.local.hist.map { it.url })
    }

    @Test
    fun loNuevoDeCadaDispositivoSeUneSinPerderNada() {
        val server = FakeServer()
        val phone = Device()
        val pc = Device()
        phone.sync(server, 1_000)
        pc.sync(server, 1_000)

        // Los dos ven cosas distintas sin conexión
        phone.local = phone.local.copy(hist = listOf(video(1)))
        pc.local = pc.local.copy(hist = listOf(video(2)))
        phone.sync(server, 10_000)
        pc.sync(server, 20_000)
        phone.sync(server, 30_000)

        assertEquals(setOf(video(1).url, video(2).url), pc.local.hist.map { it.url }.toSet())
        assertEquals(pc.local.hist.map { it.url }, phone.local.hist.map { it.url })
        // El más reciente (la PC, 20 s) va primero
        assertEquals(video(2).url, phone.local.hist.first().url)
    }

    @Test
    fun siSeEditaElMismoElementoGanaElMasReciente() {
        val server = FakeServer()
        val phone = Device(Local(subs = listOf(channel(1))))
        val pc = Device()
        phone.sync(server, 1_000)
        pc.sync(server, 2_000)

        // La PC borra la suscripción; después el celular (sin haber sincronizado) vuelve a tocarla
        pc.local = pc.local.copy(subs = emptyList())
        pc.sync(server, 3_000)
        phone.local = phone.local.copy(subs = listOf(channel(1).copy(name = "Canal 1 nuevo")))
        phone.sync(server, 4_000)
        pc.sync(server, 5_000)
        assertEquals(listOf("Canal 1 nuevo"), pc.local.subs.map { it.name })
        assertEquals(listOf("Canal 1 nuevo"), phone.local.subs.map { it.name })
    }

    @Test
    fun siNadaCambiaNoSeEnviaNada() {
        val server = FakeServer()
        val phone = Device(Local(subs = listOf(channel(1)), hist = listOf(video(1)), positions = mapOf(video(1).url to 60_000L)))
        phone.sync(server, 1_000)
        val round = SyncCore.plan(phone.local, phone.baseline, phone.histTop, emptyList(), 2_000, emptySet())
        assertTrue(round.pending.isEmpty())
        assertEquals(null, round.result)
    }

    @Test
    fun laPosicionSoloSeEnviaSiAvanzaLoSuficiente() {
        val server = FakeServer()
        val phone = Device(Local(positions = mapOf("v" to 60_000L)))
        phone.sync(server, 1_000)
        phone.local = phone.local.copy(positions = mapOf("v" to 70_000L)) // +10 s: no se envía
        assertTrue(SyncCore.plan(phone.local, phone.baseline, null, emptyList(), 2_000, emptySet()).pending.isEmpty())
        phone.local = phone.local.copy(positions = mapOf("v" to 90_000L)) // +30 s: sí
        val p = SyncCore.plan(phone.local, phone.baseline, null, emptyList(), 3_000, emptySet()).pending
        assertEquals(1, p.size)
        assertEquals(90_000L, p[0].data.getLong("ms"))
    }

    @Test
    fun verDeNuevoUnVideoViejoLoSubeAlInicio() {
        val server = FakeServer()
        val phone = Device(Local(hist = listOf(video(3), video(2), video(1))))
        val pc = Device()
        phone.sync(server, 1_000)
        pc.sync(server, 2_000)

        // En el celular se vuelve a ver el video 1: sube al primer lugar
        phone.local = phone.local.copy(hist = listOf(video(1), video(3), video(2)))
        phone.sync(server, 3_000)
        pc.sync(server, 4_000)
        assertEquals(listOf(video(1).url, video(3).url, video(2).url), pc.local.hist.map { it.url })
    }

    @Test
    fun sinGuardarHistorialNoSeTocaNiSeBorraElHistorial() {
        val server = FakeServer()
        val phone = Device(Local(hist = listOf(video(1)), searches = listOf("cumbia")))
        phone.sync(server, 1_000)

        // El usuario apaga «Guardar historial»: este dispositivo no envía ni recibe historial
        val other = Device(Local(hist = listOf(video(2))))
        other.sync(server, 2_000)
        phone.skip = setOf("hist", "search", "pos")
        phone.local = phone.local.copy(hist = emptyList(), searches = emptyList())
        phone.sync(server, 3_000)
        other.sync(server, 4_000)
        assertTrue(other.local.hist.any { it.url == video(1).url }) // no se borró del servidor
        assertTrue(phone.local.hist.isEmpty())                       // y aquí no se llenó
    }

    @Test
    fun losElementosDanadosDelServidorSeIgnoran() {
        val bad = Change("hist", "x", 5, false, JSONObject()) // sin «url»: no sirve
        val round = SyncCore.plan(Local(), HashMap(), null, listOf(bad, Change("zzz", "k", 5, false, JSONObject())), 10, emptySet())
        assertTrue(round.result!!.hist.isEmpty())
        assertFalse(round.pending.isNotEmpty())
    }

    @Test
    fun velocidadYDislikeViajan() {
        val server = FakeServer()
        val phone = Device(Local(disliked = setOf(video(9).url), speeds = mapOf("https://www.youtube.com/@canal" to 1.5f)))
        val pc = Device()
        phone.sync(server, 1_000)
        pc.sync(server, 2_000)
        assertEquals(setOf(video(9).url), pc.local.disliked)
        assertEquals(1.5f, pc.local.speeds["https://www.youtube.com/@canal"]!!, 0.0001f)
    }
}
