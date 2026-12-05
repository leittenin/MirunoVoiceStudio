package com.miruno.voicestudio.engine

import android.annotation.SuppressLint
import android.content.Context
import android.util.Base64
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.MainThread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Vozes em português brasileiro do ZONOS3-Mini (assets/default_voices/README.md do repositório oficial). */
object ZonosVoices {
    const val LEONOR = "default_e11f53895cad62fa"
    const val THIAGO = "default_4562e98e005b69cc"
    const val LANGUAGE_PT_BR = "pt_br"
}

/**
 * Motor de voz ZONOS3-Mini rodando num WebView (WebGPU), totalmente no aparelho.
 * O WebView carrega a página do motor a partir do servidor local (LocalServer).
 * Todas as chamadas ao WebView acontecem na thread principal.
 */
class ZonosEngine(context: Context) {

    sealed interface Event {
        data class Gpu(val ok: Boolean, val reason: String?) : Event
        data class Progress(val loaded: Long, val total: Long) : Event
        data object Ready : Event
        data class Failed(val stage: String, val message: String) : Event
    }

    private val appContext = context.applicationContext
    val models = ModelStore(appContext)
    private val server = LocalServer(appContext, models)

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 128)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    private val pending = ConcurrentHashMap<String, CompletableDeferred<ByteArray>>()
    private val pageLoaded = CompletableDeferred<Unit>()
    private var webView: WebView? = null

    /** Cria (uma vez) e devolve o WebView do motor. Ele precisa estar na tela (mesmo minúsculo) para não ser pausado. */
    @SuppressLint("SetJavaScriptEnabled")
    @MainThread
    fun webView(): WebView {
        webView?.let { return it }
        val port = server.start()
        val view = WebView(appContext).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            addJavascriptInterface(Bridge(), "MirunoBridge")
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                    Log.d("MirunoEngine", "${message.messageLevel()}: ${message.message()}")
                    return true
                }
            }
            webViewClient = object : WebViewClient() {
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    // O sistema encerrou o motor (geralmente por falta de memória). Não derruba o app.
                    failAllPending("O motor de voz foi encerrado pelo sistema.")
                    _events.tryEmit(Event.Failed("crash", "O motor de voz foi encerrado pelo sistema (pouca memória?). Feche outros apps e abra de novo."))
                    (view.parent as? ViewGroup)?.removeView(view)
                    view.destroy()
                    if (webView === view) webView = null
                    return true
                }
            }
            loadUrl("http://127.0.0.1:$port/app/index.html")
        }
        webView = view
        return view
    }

    /** Carrega o modelo. Na primeira vez, baixa os arquivos (~1 GB); depois, funciona offline. */
    suspend fun start() {
        withContext(Dispatchers.Main) { webView() }
        withTimeoutOrNull(30_000) { pageLoaded.await() }
            ?: throw IOException("A página do motor de voz não abriu. Feche e abra o app de novo.")
        val base = "http://127.0.0.1:${server.port}/models/"
        withContext(Dispatchers.Main) {
            webView?.evaluateJavascript("miruno.init(${JSONObject.quote(base)})", null)
        }
    }

    /** Gera a fala e devolve um arquivo WAV completo (16 bits, 44,1 kHz, mono). */
    suspend fun generate(text: String, voiceId: String, language: String = ZonosVoices.LANGUAGE_PT_BR): ByteArray {
        val id = UUID.randomUUID().toString()
        val result = CompletableDeferred<ByteArray>()
        pending[id] = result
        withContext(Dispatchers.Main) {
            val view = webView ?: throw IOException("O motor de voz não está carregado.")
            val js = "miruno.generate(${JSONObject.quote(id)}, ${JSONObject.quote(text)}, " +
                "${JSONObject.quote(voiceId)}, ${JSONObject.quote(language)})"
            view.evaluateJavascript(js, null)
        }
        return try {
            result.await()
        } finally {
            pending.remove(id)
        }
    }

    @MainThread
    fun release() {
        failAllPending("O motor foi desligado.")
        webView?.let { v ->
            (v.parent as? ViewGroup)?.removeView(v)
            v.destroy()
        }
        webView = null
        server.stop()
    }

    private fun failAllPending(message: String) {
        pending.values.forEach { it.completeExceptionally(IOException(message)) }
        pending.clear()
    }

    /** Recebe as mensagens da página (roda numa thread do WebView, não na principal). */
    private inner class Bridge {
        @JavascriptInterface
        fun onEvent(json: String) {
            try {
                val o = JSONObject(json)
                when (o.optString("type")) {
                    "pageLoaded" -> pageLoaded.complete(Unit)
                    "gpu" -> _events.tryEmit(Event.Gpu(o.optBoolean("ok"), o.optString("reason").ifEmpty { null }))
                    "progress" -> _events.tryEmit(Event.Progress(o.optLong("loaded"), o.optLong("total")))
                    "ready" -> _events.tryEmit(Event.Ready)
                    "audio" -> {
                        val bytes = Base64.decode(o.getString("wav"), Base64.DEFAULT)
                        pending[o.getString("id")]?.complete(bytes)
                    }
                    "error" -> {
                        val message = o.optString("message", "erro desconhecido")
                        val id = o.optString("id")
                        val waiting = if (id.isNotEmpty()) pending[id] else null
                        if (waiting != null) {
                            waiting.completeExceptionally(IOException(message))
                        } else {
                            _events.tryEmit(Event.Failed(o.optString("stage"), message))
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w("MirunoEngine", "Mensagem inválida da página", e)
            }
        }
    }
}
