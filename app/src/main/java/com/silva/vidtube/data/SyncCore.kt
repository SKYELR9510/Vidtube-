package com.silva.vidtube.data

import org.json.JSONObject

/**
 * Lógica pura de la sincronización (sin red ni Android): qué cambió en este dispositivo,
 * cómo se mezcla lo que llegó de otro y qué queda. Así se puede probar sola.
 *
 * Cada dato personal es un «elemento» con tipo y clave:
 *  sub (canal) · hist (historial) · later (Ver más tarde) · like (👍) · dislike (👎)
 *  pos (dónde te quedaste) · search (búsquedas recientes) · speed (velocidad por canal).
 * Gana el cambio más reciente de cada elemento. Borrar es un cambio más (una «lápida»).
 */
object SyncCore {
    val KINDS = listOf("sub", "hist", "later", "like", "dislike", "pos", "search", "speed")

    /** Cuánto debe avanzar un video para volver a enviar su posición (no cada 10 s). */
    const val POS_STEP_MS = 15_000L

    data class Local(
        val subs: List<ChannelItem> = emptyList(),
        val hist: List<VideoItem> = emptyList(),
        val later: List<VideoItem> = emptyList(),
        val liked: List<VideoItem> = emptyList(),
        val disliked: Set<String> = emptySet(),
        /** Del más viejo al más nuevo (como lo guarda Library). */
        val positions: Map<String, Long> = emptyMap(),
        val searches: List<String> = emptyList(),
        val speeds: Map<String, Float> = emptyMap(),
    )

    /** Lo último que se sincronizó de un elemento: su huella y su marca de tiempo. */
    data class Entry(val hash: String, val ts: Long)

    data class Item(
        val kind: String,
        val key: String,
        val data: JSONObject,
        val hash: String,
        val ts: Long = 0,
        /** Lugar en la lista local (0 = el primero). Solo ordena a los que llegan al mismo tiempo. */
        val rank: Int = 0,
    )

    data class Change(val kind: String, val key: String, val ts: Long, val deleted: Boolean, val data: JSONObject)

    fun id(kind: String, key: String) = "$kind|$key"

    /** Un canal se reconoce por el último tramo de su enlace (igual que Library.sameChannel). */
    fun channelKey(url: String) = url.trimEnd('/').substringAfterLast('/')

    /** El servidor limita la clave a 190 caracteres. */
    private fun k(s: String) = s.take(150)

    fun toItems(l: Local, skip: Set<String>): List<Item> = buildList {
        if ("sub" !in skip) l.subs.forEachIndexed { i, c -> add(Item("sub", k(channelKey(c.url)), c.toJson(), c.name, rank = i)) }
        fun vids(kind: String, list: List<VideoItem>) {
            if (kind !in skip) list.forEachIndexed { i, v -> add(Item(kind, k(v.url), v.toJson(), "1", rank = i)) }
        }
        vids("hist", l.hist); vids("later", l.later); vids("like", l.liked)
        if ("dislike" !in skip) l.disliked.forEachIndexed { i, u -> add(Item("dislike", k(u), JSONObject(), "1", rank = i)) }
        if ("pos" !in skip) l.positions.entries.forEach { (u, ms) -> add(Item("pos", k(u), JSONObject().put("ms", ms), ms.toString())) }
        if ("search" !in skip) l.searches.forEachIndexed { i, q ->
            add(Item("search", k(q.lowercase()), JSONObject().put("q", q), "1", rank = i))
        }
        if ("speed" !in skip) l.speeds.entries.forEach { (u, s) -> add(Item("speed", k(u), JSONObject().put("s", s.toDouble()), s.toString())) }
    }

    private fun changed(kind: String, local: String, base: String): Boolean =
        if (kind == "pos") {
            val a = local.toLongOrNull() ?: 0L
            val b = base.toLongOrNull() ?: 0L
            kotlin.math.abs(a - b) >= POS_STEP_MS
        } else local != base

    /**
     * Qué cambió aquí desde la última sincronización: elementos nuevos o cambiados y los borrados.
     * [topNow]/[topBase]: primer video del historial ahora y en la última sincronización; si cambió de
     * lugar sin ser nuevo (viste de nuevo uno viejo), se vuelve a enviar para que suba al inicio.
     */
    fun diff(
        items: List<Item>,
        baseline: Map<String, Entry>,
        topNow: String?,
        topBase: String?,
        now: Long,
        skip: Set<String>,
    ): List<Change> {
        val out = ArrayList<Change>()
        val seen = HashSet<String>(items.size * 2)
        for (it in items) {
            val id = id(it.kind, it.key)
            seen += id
            val b = baseline[id]
            val touchedTop = it.kind == "hist" && it.rank == 0 && topNow == it.key && topBase != null && topBase != it.key
            if (b == null || changed(it.kind, it.hash, b.hash) || touchedTop) {
                // Los que van en orden (el primero es el más nuevo) conservan su orden con milisegundos de diferencia
                val ts = if (it.kind in ORDERED) now - it.rank else now
                out += Change(it.kind, it.key, ts, false, it.data)
            }
        }
        for (id in baseline.keys) {
            val kind = id.substringBefore('|')
            if (kind in skip || id in seen) continue
            out += Change(kind, id.substringAfter('|'), now, true, JSONObject())
        }
        return out
    }

    private val ORDERED = setOf("hist", "later", "like", "search", "dislike")

    /** Convierte lo que mandó el servidor a un elemento propio (null si viene dañado). */
    fun normalize(kind: String, key: String, data: JSONObject): Item? = try {
        when (kind) {
            "sub" -> ChannelItem.fromJson(data).let { Item(kind, key, it.toJson(), it.name) }
            "hist", "later", "like" -> VideoItem.fromJson(data).let { Item(kind, key, it.toJson(), "1") }
            "dislike" -> Item(kind, key, JSONObject(), "1")
            "pos" -> data.getLong("ms").let { Item(kind, key, JSONObject().put("ms", it), it.toString()) }
            "search" -> data.getString("q").let { Item(kind, key, JSONObject().put("q", it), "1") }
            "speed" -> data.getDouble("s").toFloat().let { Item(kind, key, JSONObject().put("s", it.toDouble()), it.toString()) }
            else -> null
        }
    } catch (_: Exception) {
        null
    }

    /**
     * Aplica lo que llegó de otros dispositivos. Un elemento que cambió aquí y todavía no se envió
     * ([pendingIds]) no se pisa: lo de aquí se envía y gana. Devuelve los elementos resultantes y
     * deja en [baseline] lo recibido (para no volver a enviarlo).
     */
    fun applyRemote(
        items: List<Item>,
        baseline: MutableMap<String, Entry>,
        pendingIds: Set<String>,
        remote: List<Change>,
        skip: Set<String>,
    ): List<Item> {
        val map = LinkedHashMap<String, Item>()
        items.forEach { map[id(it.kind, it.key)] = it }
        for (r in remote) {
            if (r.kind !in KINDS || r.kind in skip) continue
            val id = id(r.kind, r.key)
            if (id in pendingIds) continue
            if (r.deleted) {
                map.remove(id)
                baseline.remove(id)
            } else {
                val n = normalize(r.kind, r.key, r.data) ?: continue
                val cur = map[id]
                if (cur != null && cur.ts > r.ts) continue
                map[id] = n.copy(ts = r.ts)
                baseline[id] = Entry(n.hash, r.ts)
            }
        }
        return map.values.toList()
    }

    /** Arma de nuevo las listas del dispositivo. Los tipos en [skip] se dejan como estaban en [base]. */
    fun fromItems(items: List<Item>, base: Local, skip: Set<String>): Local {
        fun of(kind: String) = items.filter { it.kind == kind }
        val newestFirst = compareByDescending<Item> { it.ts }.thenBy { it.rank }
        fun vids(kind: String, cur: List<VideoItem>, cap: Int): List<VideoItem> =
            if (kind in skip) cur
            else of(kind).sortedWith(newestFirst).mapNotNull { runCatching { VideoItem.fromJson(it.data) }.getOrNull() }.take(cap)
        return Local(
            subs = if ("sub" in skip) base.subs
            else of("sub").mapNotNull { runCatching { ChannelItem.fromJson(it.data) }.getOrNull() }.sortedBy { it.name.lowercase() },
            hist = vids("hist", base.hist, 300),
            later = vids("later", base.later, 1000),
            liked = vids("like", base.liked, 1000),
            disliked = if ("dislike" in skip) base.disliked else of("dislike").sortedWith(newestFirst).take(500).map { it.key }.toSet(),
            positions = if ("pos" in skip) base.positions
            else of("pos").sortedByDescending { it.ts }.take(400).reversed().associate { it.key to it.data.optLong("ms") },
            searches = if ("search" in skip) base.searches
            else of("search").sortedWith(newestFirst).take(15).map { it.data.optString("q") }.filter { it.isNotBlank() },
            speeds = if ("speed" in skip) base.speeds
            else of("speed").associate { it.key to it.data.optDouble("s", 1.0).toFloat() },
        )
    }

    /** Resultado de un turno de sincronización, antes de tocar la red por segunda vez. */
    class Round(
        /** Listas nuevas si llegó algo de otros dispositivos (null si no hay nada que aplicar). */
        val result: Local?,
        /** Lo que hay que enviar al servidor. */
        val pending: List<Change>,
        /** Primer video del historial tras mezclar. */
        val top: String?,
        private val stamped: List<Item>,
    ) {
        /** Se llama cuando el servidor aceptó [pending]: lo enviado pasa a ser lo ya sincronizado. */
        fun commit(baseline: MutableMap<String, Entry>) {
            val byId = stamped.associateBy { id(it.kind, it.key) }
            for (c in pending) {
                val id = id(c.kind, c.key)
                if (c.deleted) baseline.remove(id)
                else byId[id]?.let { baseline[id] = Entry(it.hash, c.ts) }
            }
        }
    }

    /**
     * Un turno: con lo que llegó del servidor ([remote]) y lo que hay aquí ([local]) decide qué se
     * aplica y qué se envía. Modifica [baseline] solo con lo recibido; lo enviado se anota en [Round.commit].
     */
    fun plan(
        local: Local,
        baseline: MutableMap<String, Entry>,
        histTop: String?,
        remote: List<Change>,
        now: Long,
        skip: Set<String>,
    ): Round {
        val items = toItems(local, skip)
        val pending = diff(items, baseline, local.hist.firstOrNull()?.url, histTop, now, skip)
        val pendingIds = pending.map { id(it.kind, it.key) }.toHashSet()
        val pendingTs = pending.filter { !it.deleted }.associate { id(it.kind, it.key) to it.ts }
        val stamped = items.map { it.copy(ts = pendingTs[id(it.kind, it.key)] ?: baseline[id(it.kind, it.key)]?.ts ?: 0L) }
        var result: Local? = null
        if (remote.isNotEmpty()) {
            result = fromItems(applyRemote(stamped, baseline, pendingIds, remote, skip), local, skip)
        }
        return Round(result, pending, (result ?: local).hist.firstOrNull()?.url, stamped)
    }
}
