package com.silva.vidtube.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Ajustes que YouTube nos obliga a cambiar seguido, traídos de la carpeta `remote/` del
 * repositorio de Vidtube en GitHub, para no tener que publicar una versión de la app cada vez:
 *  - El solucionador de yt-dlp (ejs) que descifra los enlaces del plan B. Un robot de GitHub
 *    copia cada día la última versión publicada por yt-dlp, después de probarla.
 *  - La versión del cliente de TV que imitamos y qué variante del reproductor usar.
 *
 * Si no hay internet o algo llega dañado, se usa lo que viene dentro de la app.
 * Solo se consulta GitHub una vez cada 6 horas (o antes si el plan B falla).
 */
object RemoteFix {
    private const val TAG = "VidtubeRemote"
    const val BASE = "https://raw.githubusercontent.com/SKYELR9510/Vidtube-/main/remote/"

    /** Versión del solucionador que viene dentro de la app (assets/ejs). */
    const val BUNDLED_EJS = "0.9.0"

    private const val NORMAL_EVERY_MS = 6 * 60 * 60 * 1000L
    private const val FORCED_EVERY_MS = 10 * 60 * 1000L

    data class Config(
        val tvClientVersion: String = "5.20260707",
        val tvUserAgent: String = KidsFallback.TV_USER_AGENT_DEFAULT,
        /** Variantes del reproductor a probar en orden ("tv", "main"). */
        val playerVariants: List<String> = listOf("tv", "main"),
        val solverTimeoutSec: Int = 60,
        val ejsVersion: String = BUNDLED_EJS,
        val libSha256: String = "",
        val coreSha256: String = "",
        val libPath: String = "ejs/yt.solver.lib.min.js",
        val corePath: String = "ejs/yt.solver.core.min.js",
    )

    @Volatile var config = Config()
        private set

    private lateinit var prefs: SharedPreferences
    private lateinit var dir: File
    private var lastCheck = 0L

    fun init(context: Context) {
        prefs = context.getSharedPreferences("vidtube_remote", Context.MODE_PRIVATE)
        dir = File(context.filesDir, "remote").apply { mkdirs() }
        prefs.getString("config", null)?.let { raw -> parse(raw)?.let { config = it } }
        lastCheck = prefs.getLong("last_check", 0L)
    }

    /** Versión del solucionador descargado y verificado (null = se usa el incluido). */
    fun installedEjs(): String? = if (::prefs.isInitialized) prefs.getString("ejs_installed", null) else null

    /** Texto del solucionador descargado, si está completo y verificado. */
    fun solverFiles(): Pair<String, String>? {
        val v = installedEjs() ?: return null
        val lib = File(dir, "lib-$v.js")
        val core = File(dir, "core-$v.js")
        if (!lib.isFile || !core.isFile) return null
        return runCatching { lib.readText() to core.readText() }.getOrNull()
    }

    /** Deja de usar el solucionador descargado (por ejemplo, si dio error). */
    fun dropDownloadedSolver() {
        if (!::prefs.isInitialized) return
        Log.w(TAG, "Se descarta el solucionador descargado ${installedEjs()}")
        prefs.edit().remove("ejs_installed").apply()
    }

    /**
     * Consulta GitHub si toca. Devuelve true si cambió el solucionador.
     * Se llama desde hilos de fondo.
     */
    @Synchronized
    fun refresh(force: Boolean = false): Boolean {
        if (!::prefs.isInitialized) return false
        val now = System.currentTimeMillis()
        val every = if (force) FORCED_EVERY_MS else NORMAL_EVERY_MS
        if (now - lastCheck < every) return false
        lastCheck = now
        prefs.edit().putLong("last_check", now).apply()
        return try {
            val client = DownloaderImpl.getInstance().client.newBuilder()
                .callTimeout(20, TimeUnit.SECONDS).build()
            val raw = client.newCall(Request.Builder().url(BASE + "config.json").build()).execute().use { r ->
                if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
                r.body?.string() ?: ""
            }
            val cfg = parse(raw) ?: throw java.io.IOException("config.json no válido")
            config = cfg
            prefs.edit().putString("config", raw).apply()
            updateSolver(client, cfg)
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo consultar los ajustes remotos", e)
            false
        }
    }

    private fun updateSolver(client: okhttp3.OkHttpClient, cfg: Config): Boolean {
        val wanted = cfg.ejsVersion
        if (wanted == BUNDLED_EJS) {
            // GitHub dice que el incluido es el vigente
            val changed = installedEjs() != null
            if (changed) prefs.edit().remove("ejs_installed").apply()
            return changed
        }
        if (wanted == installedEjs()) return false
        if (cfg.libSha256.isBlank() || cfg.coreSha256.isBlank()) return false
        fun download(path: String, sha: String): String {
            val body = client.newCall(Request.Builder().url(BASE + path).build()).execute().use { r ->
                if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code} en $path")
                r.body?.bytes() ?: ByteArray(0)
            }
            if (!sha256(body).equals(sha, ignoreCase = true)) throw java.io.IOException("$path llegó dañado")
            return String(body, Charsets.UTF_8)
        }
        val lib = download(cfg.libPath, cfg.libSha256)
        val core = download(cfg.corePath, cfg.coreSha256)
        // Se escribe a un temporal y luego se renombra: nunca queda un archivo a medias
        fun save(name: String, text: String) {
            val tmp = File(dir, "$name.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(File(dir, name))) throw java.io.IOException("no se pudo guardar $name")
        }
        save("lib-$wanted.js", lib)
        save("core-$wanted.js", core)
        dir.listFiles()?.forEach { f ->
            if ((f.name.startsWith("lib-") || f.name.startsWith("core-")) && !f.name.contains("-$wanted.")) f.delete()
        }
        prefs.edit().putString("ejs_installed", wanted).apply()
        Log.i(TAG, "Solucionador actualizado a $wanted sin actualizar la app")
        return true
    }

    fun parse(raw: String): Config? = runCatching {
        val j = JSONObject(raw)
        val d = Config()
        val ejs = j.optJSONObject("ejs") ?: JSONObject()
        val variants = j.optJSONArray("playerVariants")?.let { a ->
            (0 until a.length()).map { a.optString(it) }.filter { it == "tv" || it == "main" }
        }?.takeIf { it.isNotEmpty() } ?: d.playerVariants
        Config(
            tvClientVersion = j.optString("tvClientVersion").ifBlank { d.tvClientVersion },
            tvUserAgent = j.optString("tvUserAgent").ifBlank { d.tvUserAgent },
            playerVariants = variants,
            solverTimeoutSec = j.optInt("solverTimeoutSec", d.solverTimeoutSec).coerceIn(15, 120),
            ejsVersion = ejs.optString("version").ifBlank { d.ejsVersion },
            libSha256 = ejs.optString("libSha256"),
            coreSha256 = ejs.optString("coreSha256"),
            libPath = ejs.optString("lib").ifBlank { d.libPath }.takeIf { safePath(it) } ?: d.libPath,
            corePath = ejs.optString("core").ifBlank { d.corePath }.takeIf { safePath(it) } ?: d.corePath,
        )
    }.getOrNull()

    /** Solo rutas dentro de remote/ (sin "..", sin direcciones completas). */
    private fun safePath(p: String) = Regex("""[A-Za-z0-9._/-]{1,80}""").matches(p) && !p.contains("..") && !p.startsWith("/")

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
