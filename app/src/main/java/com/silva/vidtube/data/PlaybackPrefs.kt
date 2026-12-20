package com.silva.vidtube.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Ajustes de reproducción que YouTube no tiene:
 * - La velocidad se recuerda por canal (p. ej. 1,5× en un podcast, 1× en música).
 * - Saltar silencios: acelera las pausas largas.
 * - Saltar patrocinios (datos de la comunidad SponsorBlock).
 */
object PlaybackPrefs {
    data class Sponsor(
        val enabled: Boolean = true,
        /** Además de patrocinios: intros, finales y avances. */
        val introsOutros: Boolean = false,
    ) {
        val categories: List<String>
            get() = listOf("sponsor", "selfpromo", "interaction") +
                if (introsOutros) listOf("intro", "outro", "preview") else emptyList()
    }

    val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

    private var prefs: SharedPreferences? = null
    private val _speeds = MutableStateFlow<Map<String, Float>>(emptyMap())
    val speeds: StateFlow<Map<String, Float>> = _speeds.asStateFlow()
    private val _skipSilence = MutableStateFlow(false)
    val skipSilence: StateFlow<Boolean> = _skipSilence.asStateFlow()
    private val _sponsor = MutableStateFlow(Sponsor())
    val sponsor: StateFlow<Sponsor> = _sponsor.asStateFlow()

    fun init(context: Context) {
        val p = context.getSharedPreferences("vidtube_playback", Context.MODE_PRIVATE)
        prefs = p
        _speeds.value = runCatching {
            val o = JSONObject(p.getString("speeds", "{}") ?: "{}")
            o.keys().asSequence().associateWith { o.getDouble(it).toFloat() }
        }.getOrDefault(emptyMap())
        _skipSilence.value = p.getBoolean("skip_silence", false)
        _sponsor.value = Sponsor(p.getBoolean("sponsor", true), p.getBoolean("sponsor_intros", false))
    }

    /** Velocidad guardada para este canal (1× si no hay). */
    fun speedFor(channelUrl: String?): Float = channelUrl?.let { _speeds.value[it] } ?: 1f

    /** Guarda la velocidad del canal (1× la borra: es lo normal). */
    fun setSpeed(channelUrl: String?, speed: Float) {
        if (channelUrl == null) return
        val m = _speeds.value.toMutableMap()
        if (speed == 1f) m.remove(channelUrl) else m[channelUrl] = speed
        _speeds.value = m
        val o = JSONObject()
        m.forEach { (k, v) -> o.put(k, v.toDouble()) }
        prefs?.edit()?.putString("speeds", o.toString())?.apply()
    }

    /** Reemplaza todas las velocidades por canal (viene de la sincronización). */
    fun replaceSpeeds(m: Map<String, Float>) {
        if (m == _speeds.value) return
        _speeds.value = m
        val o = JSONObject()
        m.forEach { (k, v) -> o.put(k, v.toDouble()) }
        prefs?.edit()?.putString("speeds", o.toString())?.apply()
    }

    fun setSkipSilence(v: Boolean) {
        _skipSilence.value = v
        prefs?.edit()?.putBoolean("skip_silence", v)?.apply()
    }

    fun setSponsor(s: Sponsor) {
        _sponsor.value = s
        prefs?.edit()?.putBoolean("sponsor", s.enabled)?.putBoolean("sponsor_intros", s.introsOutros)?.apply()
    }

    /** Texto corto para la velocidad: «1,5×». */
    fun label(speed: Float): String =
        (if (speed == speed.toInt().toFloat()) speed.toInt().toString() else speed.toString().replace('.', ',')) + "×"
}
