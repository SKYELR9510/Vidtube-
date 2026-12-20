package com.silva.vidtube.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * Mantiene igual lo personal (suscripciones, historial, Ver más tarde, 👍/👎, dónde te quedaste,
 * búsquedas y velocidad por canal) entre todos los dispositivos de la misma cuenta.
 *
 * Funciona sin conexión: todo se sigue guardando en el celular y, cuando hay internet, se envía lo
 * que cambió y se recibe lo de los otros dispositivos. La lógica de mezcla está en [SyncCore].
 */
object Sync {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var prefs: SharedPreferences? = null
    private var pendingJob: Job? = null

    private var cursor = 0L
    private var baseline = HashMap<String, SyncCore.Entry>()
    private var histTop: String? = null

    private val _status = MutableStateFlow<String?>(null)
    /** Último resultado, para Configuración. */
    val status: StateFlow<String?> = _status
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    private val _lastOk = MutableStateFlow(0L)
    /** Hora (ms) de la última sincronización correcta. */
    val lastOk: StateFlow<Long> = _lastOk

    @OptIn(FlowPreview::class)
    fun init(context: Context) {
        prefs = context.getSharedPreferences("vidtube_sync", Context.MODE_PRIVATE)
        load()
        // Al cambiar algo de lo personal, se sincroniza a los 15 s (agrupa varios cambios seguidos)
        scope.launch {
            merge(
                Library.subscriptions.map { }, Library.history.map { }, Library.watchLater.map { },
                Library.liked.map { }, Library.disliked.map { }, Library.searches.map { },
                PlaybackPrefs.speeds.map { },
            ).debounce(15_000).collect { if (Account.isLoggedIn()) syncNow() }
        }
        // Y cada 5 minutos mientras la app esté abierta (trae lo de los otros dispositivos)
        scope.launch {
            while (true) {
                delay(300_000)
                if (Account.isLoggedIn()) syncNow()
            }
        }
        if (Account.isLoggedIn()) requestSync(3_000)
    }

    /** Pide una sincronización en [delayMs] (si ya había una esperando, la reemplaza). */
    fun requestSync(delayMs: Long = 2_000) {
        pendingJob?.cancel()
        pendingJob = scope.launch {
            delay(delayMs)
            if (Account.isLoggedIn()) syncNow()
        }
    }

    /** Olvida lo sincronizado (al cerrar sesión o cambiar de cuenta): la próxima vez se hace desde cero. */
    fun resetState() {
        cursor = 0; baseline = HashMap(); histTop = null
        _status.value = null; _lastOk.value = 0
        prefs?.edit()?.clear()?.apply()
    }

    private fun load() {
        val p = prefs ?: return
        cursor = p.getLong("cursor", 0L)
        histTop = p.getString("hist_top", null)
        baseline = HashMap()
        runCatching {
            val o = JSONObject(p.getString("baseline", "{}") ?: "{}")
            o.keys().forEach { k -> o.getJSONArray(k).let { a -> baseline[k] = SyncCore.Entry(a.getString(0), a.getLong(1)) } }
        }
        _lastOk.value = p.getLong("last_ok", 0L)
    }

    private fun save() {
        val o = JSONObject()
        baseline.forEach { (k, e) -> o.put(k, JSONArray().put(e.hash).put(e.ts)) }
        prefs?.edit()?.putLong("cursor", cursor)?.putString("baseline", o.toString())?.putString("hist_top", histTop)
            ?.putLong("last_ok", _lastOk.value)?.apply()
    }

    private fun failed(r: ApiResult): Boolean {
        if (r.code == 401) {
            Account.sessionExpired()
            _status.value = "La sesión se cerró. Entra de nuevo para seguir sincronizando."
        } else {
            _status.value = r.error ?: "No se pudo sincronizar. Se reintentará."
        }
        return false
    }

    private fun parseChanges(arr: JSONArray?): List<SyncCore.Change> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val kind = o.optString("kind")
            val key = o.optString("key")
            if (kind.isEmpty() || key.isEmpty()) return@mapNotNull null
            SyncCore.Change(kind, key, o.optLong("ts"), o.optBoolean("deleted"), o.optJSONObject("data") ?: JSONObject())
        }
    }

    /** Sincroniza ya. Devuelve true si salió bien. Solo corre una a la vez. */
    suspend fun syncNow(): Boolean = mutex.withLock {
        if (!Account.isLoggedIn()) return@withLock false
        _busy.value = true
        try {
            Library.awaitLoaded()
            val skip = if (Library.settings.value.saveHistory) emptySet() else setOf("hist", "search", "pos")

            // 1) Lo que hay de nuevo en el servidor
            val remote = ArrayList<SyncCore.Change>()
            var cur = cursor
            while (true) {
                val r = Account.call("sync", JSONObject().put("since", cur).put("changes", JSONArray()), auth = true)
                if (!r.ok) return@withLock failed(r)
                val j = r.json!!
                remote += parseChanges(j.optJSONArray("changes"))
                cur = j.optLong("cursor", cur)
                if (!j.optBoolean("more")) break
            }

            // 2) Lo que cambió aquí y la mezcla (sin esperas entre medio: lo de aquí no se pierde)
            val local = Library.syncSnapshot()
            val round = SyncCore.plan(local, baseline, histTop, remote, System.currentTimeMillis(), skip)
            round.result?.let { Library.applySync(it) }
            cursor = cur
            histTop = round.top
            save()

            // 3) Lo de aquí, al servidor (de a 500 cambios)
            if (round.pending.isNotEmpty()) {
                for (chunk in round.pending.chunked(500)) {
                    val arr = JSONArray()
                    chunk.forEach { c ->
                        arr.put(JSONObject().put("kind", c.kind).put("key", c.key).put("ts", c.ts).put("deleted", c.deleted).put("data", c.data))
                    }
                    val r = Account.call("sync", JSONObject().put("since", cur).put("nopull", true).put("changes", arr), auth = true)
                    if (!r.ok) return@withLock failed(r)
                }
                round.commit(baseline)
            }
            _lastOk.value = System.currentTimeMillis()
            _status.value = null
            save()
            true
        } catch (e: Exception) {
            _status.value = "No se pudo sincronizar. Se reintentará."
            false
        } finally {
            _busy.value = false
        }
    }
}
