package com.silva.vidtube.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException

/**
 * Videos que YouTube solo entrega con una cuenta iniciada (restricción de edad: «Sign in to
 * confirm your age»). Vidtube no inicia sesión en YouTube, así que no se pueden ver: en cuanto
 * se descubre uno (al abrirlo, al prepararlo como siguiente o al revisarlo), deja de aparecer
 * en todas las listas y en tu cola. Se guarda para no volver a mostrarlo.
 */
object Unplayable {
    private const val MAX = 3_000

    private var prefs: SharedPreferences? = null
    private val _hidden = MutableStateFlow<Set<String>>(emptySet())
    /** Videos que no se muestran. */
    val hidden: StateFlow<Set<String>> = _hidden.asStateFlow()

    fun init(context: Context) {
        val p = context.getSharedPreferences("vidtube_unplayable", Context.MODE_PRIVATE)
        prefs = p
        _hidden.value = p.all.keys.toSet()
    }

    fun has(url: String): Boolean = url in _hidden.value

    fun mark(url: String) {
        if (url in _hidden.value) return
        _hidden.update { it + url }
        prefs?.let { p ->
            val e = p.edit().putBoolean(url, true)
            if (p.all.size >= MAX) p.all.keys.take(p.all.size - MAX + 1).forEach { e.remove(it) }
            e.apply()
        }
    }

    /** ¿YouTube pide iniciar sesión para confirmar la edad? (revisa el error y sus causas) */
    fun isAgeRestricted(e: Throwable?): Boolean {
        var c: Throwable? = e
        var depth = 0
        while (c != null && depth++ < 8) {
            if (c is AgeRestrictedContentException) return true
            val m = c.message.orEmpty().lowercase()
            if ("confirm your age" in m || "age-restricted" in m || "age restricted" in m ||
                "inappropriate for some users" in m || "confirma tu edad" in m
            ) return true
            c = c.cause
        }
        return false
    }
}
