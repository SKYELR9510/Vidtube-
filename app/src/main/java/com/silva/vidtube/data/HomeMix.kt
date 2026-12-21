package com.silva.vidtube.data

/**
 * Reglas del nuevo Inicio, sin nada de Android (así se pueden probar):
 * en qué orden sale lo que escuchas en «Para ti» y cómo se arman Populares y Nuevos lanzamientos.
 */
object HomeMix {
    /** Un video del carrusel «Para ti» con la razón que se muestra en su tarjeta. */
    data class Pick(val video: VideoItem, val reason: String)

    /** Sirve para mostrar videos normales en «Para ti» (sin Shorts, directos ni lo ya visto). */
    fun fitsForYou(v: VideoItem, watched: Set<String>): Boolean =
        !v.isShort && !v.isLive && v.url !in watched

    /**
     * Lo que escuchaste, en orden: lo más reciente pesa más. En cada vuelta salen 3 videos del
     * último grupo, 2 del penúltimo y 1 de cada grupo anterior; así lo que suena ahora domina
     * el carrusel, pero no tapa todo lo demás.
     */
    fun listeningOrder(
        batches: List<Pair<String?, List<VideoItem>>>,
        watched: Set<String>,
        max: Int = 60,
    ): List<Pick> {
        val queues = batches.map { (from, list) ->
            val reason = from?.let { "Porque escuchaste «${short(it)}»" } ?: "Según lo que escuchas"
            ArrayDeque(list.filter { fitsForYou(it, watched) }.map { Pick(it, reason) })
        }
        val out = LinkedHashMap<String, Pick>()
        while (queues.any { it.isNotEmpty() } && out.size < max) {
            queues.forEachIndexed { i, q ->
                val take = when (i) { 0 -> 3; 1 -> 2; else -> 1 }
                repeat(take) { q.removeFirstOrNull()?.let { p -> out.putIfAbsent(p.video.url, p) } }
            }
        }
        return out.values.take(max)
    }

    /** Mete [add] justo después de la posición [index] (sin repetir lo que ya está). */
    fun <T> insertAfter(list: List<T>, index: Int, add: List<T>, key: (T) -> String): List<T> {
        if (add.isEmpty()) return list
        val have = list.map(key).toHashSet()
        val fresh = add.filter { have.add(key(it)) }
        if (fresh.isEmpty()) return list
        val at = (index + 1).coerceIn(0, list.size)
        return list.subList(0, at) + fresh + list.subList(at, list.size)
    }

    /** Intercala dos listas: [everyA] de la primera por cada una de la segunda. */
    fun <T> interleave(a: List<T>, b: List<T>, everyA: Int = 1): List<T> {
        val out = ArrayList<T>(a.size + b.size)
        var i = 0
        var j = 0
        while (i < a.size || j < b.size) {
            repeat(everyA) { if (i < a.size) out.add(a[i++]) }
            if (j < b.size) out.add(b[j++])
        }
        return out
    }

    /**
     * Populares: lo más visto de los últimos [maxAgeDays] días (lo que no tiene fecha cuenta),
     * sin Shorts ni directos y sin lo que ya sale en Tendencias.
     */
    fun popularOrder(pool: List<VideoItem>, exclude: Set<String> = emptySet(), maxAgeDays: Long = 30): List<VideoItem> =
        pool.asSequence()
            .filter { !it.isShort && !it.isLive && it.url !in exclude && (it.ageDays ?: 0) <= maxAgeDays && it.views > 0 }
            .distinctBy { it.url }
            .sortedByDescending { it.views }
            .toList()

    /** Nuevos lanzamientos: de los últimos [maxAgeDays] días, lo más nuevo primero (sin fecha, al final). */
    fun newestOrder(pool: List<VideoItem>, exclude: Set<String> = emptySet(), maxAgeDays: Long = 14): List<VideoItem> =
        pool.asSequence()
            .filter { !it.isShort && !it.isLive && it.url !in exclude && (it.ageDays ?: 0) <= maxAgeDays }
            .distinctBy { it.url }
            .sortedWith(compareBy<VideoItem> { it.ageDays ?: Long.MAX_VALUE }.thenByDescending { it.views })
            .toList()

    /** Título corto para la razón de la tarjeta. */
    fun short(title: String, max: Int = 32): String {
        val t = title.trim().replace(Regex("\\s+"), " ")
        return if (t.length <= max) t else t.take(max - 1).trimEnd() + "…"
    }
}
