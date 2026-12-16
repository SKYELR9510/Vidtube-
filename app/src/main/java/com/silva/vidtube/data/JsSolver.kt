package com.silva.vidtube.data

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Descifra las "firmas" y el parámetro "n" de las URLs de YouTube ejecutando el propio
 * reproductor de YouTube con el solucionador de yt-dlp (yt-dlp/ejs).
 * Se ejecuta en un WebView invisible (el mismo motor de Chrome del celular).
 *
 * Para que sea rápido:
 *  - Usa la variante de TV del reproductor (la que usa yt-dlp desde nov-2026), más liviana.
 *  - El trabajo pesado (preparar el reproductor) se hace UNA vez por versión de YouTube y se
 *    guarda en el celular. Con eso ni siquiera hace falta volver a descargar el reproductor.
 *  - La versión del reproductor se consulta como mucho cada 30 minutos.
 */
object JsSolver {
    private const val TAG = "VidtubeJs"
    private val HASH = Regex("""player\\/([a-z0-9]{8})\\/""")
    private val STS = Regex("""signatureTimestamp[=:](\d+)""")
    private const val HASH_TTL_MS = 30 * 60 * 1000L

    private val PATHS = mapOf(
        "tv" to "tv-player-ias.vflset/tv-player-ias.js",
        "main" to "player_ias.vflset/en_US/base.js",
    )

    /** Reproductor listo para resolver: preprocesado (rápido) o el código original. */
    private class Prepared(val hash: String, val variant: String, val solver: String, val sts: Int?, var pre: String?, var code: String?)

    private var hash: String? = null
    private var hashAt = 0L
    private var current: Prepared? = null
    private var scriptKey: String? = null
    private var script: String? = null
    private var cacheDir: File? = null

    private fun dir(context: Context): File =
        cacheDir ?: File(context.applicationContext.filesDir, "ejs-cache").apply { mkdirs() }.also { cacheDir = it }

    /** Versión del solucionador en uso (la descargada de GitHub o la incluida). */
    private fun solverVersion(): String = RemoteFix.installedEjs() ?: RemoteFix.BUNDLED_EJS

    @Synchronized
    private fun playerHash(): String {
        val now = System.currentTimeMillis()
        hash?.let { if (now - hashAt < HASH_TTL_MS) return it }
        val iframe = DownloaderImpl.getInstance().get("https://www.youtube.com/iframe_api").responseBody() ?: ""
        val h = HASH.find(iframe)?.groupValues?.get(1)
            ?: hash ?: throw IOException("No se encontró la versión del reproductor de YouTube")
        hash = h
        hashAt = now
        return h
    }

    private fun preFile(context: Context, h: String, variant: String) =
        File(dir(context), "pre-$h-$variant-${solverVersion()}.js")

    private fun stsFile(context: Context, h: String, variant: String) = File(dir(context), "sts-$h-$variant")

    /** Prepara el reproductor actual: desde el disco si ya se hizo antes, si no lo descarga. */
    @Synchronized
    private fun prepared(context: Context, variant: String): Prepared {
        val h = playerHash()
        val sv = solverVersion()
        current?.let { if (it.hash == h && it.variant == variant && it.solver == sv) return it }
        val pf = preFile(context, h, variant)
        val sf = stsFile(context, h, variant)
        if (pf.isFile && sf.isFile) {
            val p = Prepared(h, variant, sv, sf.readText().trim().toIntOrNull(), pf.readText(), null)
            current = p
            return p
        }
        val path = PATHS[variant] ?: PATHS.getValue("main")
        val code = DownloaderImpl.getInstance().get("https://www.youtube.com/s/player/$h/$path").responseBody()
        if (code.isNullOrBlank() || code.length < 10_000) {
            throw IOException("No se pudo descargar el reproductor de YouTube ($variant)")
        }
        val sts = STS.find(code)?.groupValues?.get(1)?.toInt()
        sts?.let { runCatching { sf.writeText(it.toString()) } }
        val p = Prepared(h, variant, sv, sts, null, code)
        current = p
        return p
    }

    private fun savePre(context: Context, p: Prepared, pre: String) {
        p.pre = pre
        p.code = null // ya no hace falta: libera unos MB de memoria
        runCatching {
            val f = preFile(context, p.hash, p.variant)
            val tmp = File(f.path + ".tmp")
            tmp.writeText(pre)
            tmp.renameTo(f)
            // Borra lo de versiones anteriores de YouTube
            dir(context).listFiles()?.forEach { old ->
                if (!old.name.contains(p.hash)) old.delete()
            }
        }.onFailure { Log.w(TAG, "No se pudo guardar el reproductor preparado", it) }
    }

    fun variants(): List<String> = RemoteFix.config.playerVariants

    fun signatureTimestamp(context: Context): Int? =
        runCatching { prepared(context, variants().first()).sts }.getOrNull()

    /**
     * Prepara el reproductor de antemano (una vez por versión de YouTube), en segundo plano y
     * con prioridad baja, para que el primer video de niños no tenga que esperar.
     */
    fun warm(context: Context) {
        runCatching {
            val v = variants().first()
            // Si ya está preparado en el disco no se carga nada (no ocupa memoria)
            if (preFile(context, playerHash(), v).isFile) return
            val p = prepared(context, v)
            if (p.pre != null) return
            Log.i(TAG, "Preparando el reproductor ${p.hash} ($v) por adelantado")
            solveWith(context, v, emptyList(), listOf("vidtubewarmup0123"), important = false)
        }.onFailure { Log.w(TAG, "No se pudo preparar el reproductor", it) }
        // Queda guardado en el disco: se suelta de la memoria hasta que haga falta
        synchronized(this) { current = null }
    }

    /**
     * Resuelve los desafíos. Devuelve mapas desafío → resultado para "sig" y "n".
     * Prueba las variantes del reproductor en orden y, si el solucionador descargado falla,
     * vuelve al que viene en la app.
     */
    fun solve(context: Context, sigs: Collection<String>, ns: Collection<String>): Pair<Map<String, String>, Map<String, String>> {
        if (sigs.isEmpty() && ns.isEmpty()) return emptyMap<String, String>() to emptyMap()
        var last: Exception? = null
        for (v in variants()) {
            try {
                return solveWith(context, v, sigs, ns, important = true)
            } catch (e: Exception) {
                Log.w(TAG, "Variante $v falló", e)
                last = e
                // Si fue por lentitud, otra variante tardaría igual: no hacemos esperar el doble
                if (e is java.util.concurrent.TimeoutException) break
                if (RemoteFix.installedEjs() != null) {
                    // Puede ser el solucionador descargado: se reintenta con el incluido
                    RemoteFix.dropDownloadedSolver()
                    runCatching { return solveWith(context, v, sigs, ns, important = true) }
                        .onFailure { last = it as? Exception ?: last }
                }
            }
        }
        throw last ?: IOException("Solucionador sin resultado")
    }

    private fun solveWith(
        context: Context,
        variant: String,
        sigs: Collection<String>,
        ns: Collection<String>,
        important: Boolean,
    ): Pair<Map<String, String>, Map<String, String>> {
        val p = prepared(context, variant)
        val requests = JSONArray()
        if (sigs.isNotEmpty()) requests.put(JSONObject().put("type", "sig").put("challenges", JSONArray(sigs.distinct())))
        if (ns.isNotEmpty()) requests.put(JSONObject().put("type", "n").put("challenges", JSONArray(ns.distinct())))
        val pre = p.pre
        val input = if (pre != null) {
            JSONObject().put("type", "preprocessed").put("preprocessed_player", pre).put("requests", requests)
        } else {
            val code = p.code ?: run {
                // Se liberó el código pero no hay preprocesado: se vuelve a preparar
                current = null
                prepared(context, variant).code ?: throw IOException("Reproductor no disponible")
            }
            JSONObject().put("type", "player").put("player", code).put("requests", requests)
                .put("output_preprocessed", true)
        }
        val started = System.currentTimeMillis()
        val raw = runInWebView(context.applicationContext, input.toString(), important)
        Log.i(TAG, "Solucionador ($variant, ${if (pre != null) "preparado" else "desde cero"}): ${System.currentTimeMillis() - started} ms")
        val out = JSONObject(raw)
        if (out.optString("type") != "result") {
            throw IOException("Solucionador: " + out.optString("error").take(200))
        }
        out.optString("preprocessed_player").takeIf { it.isNotBlank() }?.let { savePre(context, p, it) }

        val sigMap = HashMap<String, String>()
        val nMap = HashMap<String, String>()
        val responses = out.optJSONArray("responses") ?: JSONArray()
        var solvedAny = false
        for (i in 0 until responses.length()) {
            val r = responses.getJSONObject(i)
            val type = requests.getJSONObject(i).getString("type")
            if (r.optString("type") != "result") {
                Log.w(TAG, "No se resolvió $type: ${r.optString("error").take(300)}")
                continue
            }
            val data = r.getJSONObject("data")
            val target = if (type == "sig") sigMap else nMap
            data.keys().forEach { k ->
                data.optString(k).takeIf { it.isNotBlank() && it != "null" }?.let { target[k] = it; solvedAny = true }
            }
        }
        if (!solvedAny && (sigs.isNotEmpty() || ns.isNotEmpty())) throw IOException("El solucionador no resolvió nada ($variant)")
        return sigMap to nMap
    }

    /** lib + núcleo del solucionador listos para ejecutar (se arman una sola vez). */
    @Synchronized
    private fun solverScript(context: Context): String {
        val key = solverVersion()
        script?.let { if (scriptKey == key) return it }
        val (lib, core) = RemoteFix.solverFiles()
            ?: (context.assets.open("ejs/yt.solver.lib.min.js").bufferedReader().readText() to
                context.assets.open("ejs/yt.solver.core.min.js").bufferedReader().readText())
        // ejs 0.9.0 o más nuevo: el núcleo pide sus librerías con require() y se llama con jsc.default
        val s = lib + "\n;Object.assign(globalThis, lib.lib ?? lib);\n" +
            "function require(n){var r=(lib.lib??lib)[n];if(!r)throw 'Missing library: '+n;return r;}\n" +
            "if(typeof structuredClone!=='function'){globalThis.structuredClone=function(x){return JSON.parse(JSON.stringify(x));};}\n" +
            core + "\n;" +
            "(function(){try{var f=typeof jsc==='function'?jsc:jsc.default;" +
            "return JSON.stringify(f(JSON.parse(VidtubeBridge.input())));}" +
            "catch(e){return JSON.stringify({type:'error',error:String(e&&e.stack||e)});}})()"
        script = s
        scriptKey = key
        return s
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun runInWebView(context: Context, inputJson: String, important: Boolean): String {
        val script = solverScript(context)
        val latch = CountDownLatch(1)
        var result: String? = null
        var view: WebView? = null
        val main = Handler(Looper.getMainLooper())
        main.post {
            try {
                val wv = WebView(context)
                view = wv
                // Un WebView invisible queda con prioridad baja y Android lo frena; cuando el
                // usuario espera el video, se le da prioridad alta.
                wv.setRendererPriorityPolicy(
                    if (important) WebView.RENDERER_PRIORITY_IMPORTANT else WebView.RENDERER_PRIORITY_BOUND,
                    false,
                )
                wv.settings.javaScriptEnabled = true
                wv.settings.blockNetworkLoads = true // el solucionador no necesita internet
                wv.addJavascriptInterface(object {
                    @JavascriptInterface
                    fun input(): String = inputJson
                }, "VidtubeBridge")
                var started = false
                wv.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String?) {
                        if (started) return
                        started = true
                        view.evaluateJavascript(script) { r ->
                            result = r
                            latch.countDown()
                            main.post { runCatching { view.destroy() } }
                        }
                    }
                }
                wv.loadDataWithBaseURL("https://www.youtube.com/", "<html><body></body></html>", "text/html", "utf-8", null)
            } catch (e: Throwable) {
                Log.e(TAG, "WebView no disponible", e)
                result = null
                latch.countDown()
            }
        }
        val timeout = RemoteFix.config.solverTimeoutSec.toLong()
        if (!latch.await(timeout, TimeUnit.SECONDS)) {
            main.post { runCatching { view?.destroy() } }
            throw java.util.concurrent.TimeoutException("El solucionador tardó demasiado")
        }
        val r = result ?: throw IOException("No se pudo ejecutar el solucionador")
        // evaluateJavascript entrega el valor como texto JSON (una cadena entre comillas)
        if (r == "null") throw IOException("El solucionador no devolvió resultado")
        return JSONArray("[$r]").getString(0)
    }
}
