package com.silva.vidtube.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Respuesta del servidor: [error] viene escrito en español, listo para mostrar. */
data class ApiResult(val code: Int, val json: JSONObject?, val error: String?) {
    val ok get() = error == null && json != null
}

/**
 * Cuenta de Vidtube (usuario y contraseña) en el panel del dueño. Sirve para que el historial,
 * las suscripciones y la lista sean los mismos en el celular, la PC y la TV, y para recuperarlos
 * si se pierde el dispositivo. No usa cuenta de Google.
 */
object Account {
    private var prefs: SharedPreferences? = null
    private val _user = MutableStateFlow<String?>(null)
    /** Usuario con sesión abierta (null si no ha entrado). */
    val user: StateFlow<String?> = _user

    fun init(context: Context) {
        prefs = context.getSharedPreferences("vidtube_account", Context.MODE_PRIVATE)
        _user.value = if (token() != null) prefs?.getString("user", null) else null
    }

    fun isLoggedIn() = _user.value != null
    private fun token(): String? = prefs?.getString("token", null)?.takeIf { it.length == 64 }

    private fun deviceName(): String {
        val model = listOf(Build.MANUFACTURER, Build.MODEL).filter { !it.isNullOrBlank() }.joinToString(" ").take(40)
        return "Android · $model"
    }

    private fun validUser(u: String) = Regex("^[a-z0-9][a-z0-9._-]{2,29}$").matches(u)

    /** Entra con una cuenta que ya existe. */
    suspend fun login(username: String, password: String): String? = enter("entrar", username, password)

    /** Crea una cuenta nueva (el servidor puede tenerlo cerrado: entonces las crea el administrador). */
    suspend fun register(username: String, password: String): String? = enter("registro", username, password)

    /** Devuelve null si salió bien, o el mensaje de error. */
    private suspend fun enter(action: String, usernameRaw: String, password: String): String? {
        val username = usernameRaw.trim().lowercase()
        if (!validUser(username)) return "El usuario va de 3 a 30 caracteres: letras, números, punto o guion."
        if (password.length < 8) return "La contraseña debe tener al menos 8 caracteres."
        val r = call(action, JSONObject().put("username", username).put("password", password).put("device", deviceName()), auth = false)
        if (!r.ok) return r.error
        val tok = r.json?.optString("token").orEmpty()
        if (tok.length != 64) return "Respuesta no válida del servidor."
        val previous = prefs?.getString("last_user", null)
        // Otra persona en el mismo celular: no se mezclan sus datos con los de la cuenta nueva
        if (previous != null && previous != username) {
            Library.clearLocal()
            Sync.resetState()
        }
        prefs?.edit()?.putString("token", tok)?.putString("user", username)?.putString("last_user", username)?.apply()
        _user.value = username
        Sync.requestSync(500)
        return null
    }

    /** Cierra la sesión de este dispositivo. Con [wipeLocal] también borra lo guardado aquí. */
    suspend fun logout(wipeLocal: Boolean) {
        if (isLoggedIn()) runCatching { call("salir", JSONObject(), auth = true) }
        prefs?.edit()?.remove("token")?.remove("user")?.apply()
        _user.value = null
        Sync.resetState()
        if (wipeLocal) {
            Library.clearLocal()
            prefs?.edit()?.remove("last_user")?.apply()
        }
    }

    suspend fun changePassword(old: String, new: String): String? {
        if (new.length < 8) return "La contraseña nueva debe tener al menos 8 caracteres."
        return call("clave", JSONObject().put("old", old).put("new", new), auth = true).error
    }

    /** Borra la cuenta y todos sus datos del servidor (lo de este celular se queda). */
    suspend fun deleteAccount(password: String): String? {
        val r = call("borrar", JSONObject().put("password", password), auth = true)
        if (!r.ok) return r.error
        prefs?.edit()?.remove("token")?.remove("user")?.remove("last_user")?.apply()
        _user.value = null
        Sync.resetState()
        return null
    }

    /** La sesión ya no vale (la cerró el administrador o cambió la contraseña): pide entrar de nuevo. */
    fun sessionExpired() {
        prefs?.edit()?.remove("token")?.apply()
        _user.value = null
    }

    suspend fun call(action: String, body: JSONObject, auth: Boolean): ApiResult = withContext(Dispatchers.IO) {
        val endpoint = PanelLinks.accountEndpoint(action)
            ?: return@withContext ApiResult(0, null, "Primero conecta el panel en Configuración → Películas.")
        val tok = token()
        if (auth && tok == null) return@withContext ApiResult(401, null, "Sesión vencida. Vuelve a entrar.")
        try {
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 12_000
                readTimeout = 25_000
                instanceFollowRedirects = false
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                if (auth && tok != null) setRequestProperty("X-Vidtube-Token", tok)
            }
            try {
                body.put("key", PanelLinks.accountKey())
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                val json = runCatching { JSONObject(text) }.getOrNull()
                if (code in 200..299 && json != null) ApiResult(code, json, null)
                else ApiResult(code, json, json?.optString("error")?.takeIf { it.isNotBlank() } ?: "El servidor respondió HTTP $code")
            } finally { conn.disconnect() }
        } catch (e: Exception) {
            ApiResult(0, null, "No se pudo conectar con el servidor. Revisa tu internet.")
        }
    }
}
