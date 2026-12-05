package com.miruno.voicestudio.engine

import android.content.Context
import android.util.Log
import java.io.BufferedOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * Servidor HTTP mínimo, só no próprio aparelho (127.0.0.1), para o WebView:
 *  - /app/...    → arquivos do motor e da página (pasta assets/zonos do APK)
 *  - /models/... → arquivos do modelo (ModelStore: disco, ou download na primeira vez)
 *
 * 127.0.0.1 é tratado pelo navegador como "contexto seguro", requisito do WebGPU.
 * Nenhum texto passa por aqui: a geração de voz acontece dentro do WebView.
 */
class LocalServer(context: Context, private val models: ModelStore) {

    private val appContext = context.applicationContext
    private val pool = Executors.newFixedThreadPool(6)
    private var server: ServerSocket? = null

    val port: Int get() = server?.localPort ?: -1

    fun start(): Int {
        server?.let { return it.localPort }
        val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        server = socket
        Thread({
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (_: IOException) { break }
                pool.execute { handle(client) }
            }
        }, "miruno-local-server").apply { isDaemon = true }.start()
        return socket.localPort
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
        pool.shutdownNow()
    }

    private fun handle(client: Socket) {
        client.use { s ->
            try {
                s.soTimeout = 30_000
                val requestLine = readLine(s.getInputStream()) ?: return
                // Descarta os cabeçalhos da requisição.
                while (true) {
                    val line = readLine(s.getInputStream()) ?: break
                    if (line.isEmpty()) break
                }
                val parts = requestLine.split(" ")
                if (parts.size < 2) return respondError(s.getOutputStream(), 400, "Bad Request")
                val method = parts[0]
                val rawPath = parts[1].substringBefore('?')
                val path = URLDecoder.decode(rawPath, "UTF-8")
                if (method != "GET" && method != "HEAD") return respondError(s.getOutputStream(), 405, "Method Not Allowed")
                val headOnly = method == "HEAD"

                when {
                    path.startsWith("/app/") -> serveAsset(s.getOutputStream(), path.removePrefix("/app/"), headOnly)
                    path.startsWith("/models/") -> serveModel(s.getOutputStream(), path.removePrefix("/models/"), headOnly)
                    else -> respondError(s.getOutputStream(), 404, "Not Found")
                }
            } catch (e: Exception) {
                Log.w("MirunoServer", "Erro ao responder", e)
            }
        }
    }

    private fun serveAsset(out: OutputStream, rel: String, headOnly: Boolean) {
        if (rel.contains("..")) return respondError(out, 403, "Forbidden")
        val stream = try {
            appContext.assets.open("zonos/$rel")
        } catch (_: FileNotFoundException) {
            return respondError(out, 404, "Not Found")
        }
        stream.use { input ->
            val bytes = input.readBytes()
            writeHeaders(out, 200, "OK", contentType(rel), bytes.size.toLong())
            if (!headOnly) out.write(bytes)
            out.flush()
        }
    }

    private fun serveModel(out: OutputStream, rel: String, headOnly: Boolean) {
        val opened = try {
            models.open(rel)
        } catch (e: ModelStore.FileNotFoundExceptionHttp) {
            return respondError(out, if (e.code == 404) 404 else 502, e.message ?: "Erro")
        } catch (e: SecurityException) {
            return respondError(out, 403, "Forbidden")
        } catch (e: IOException) {
            return respondError(out, 503, e.message ?: "Sem conexão")
        }
        opened.stream.use { input ->
            writeHeaders(out, 200, "OK", contentType(rel), opened.length)
            if (!headOnly) {
                val buffered = BufferedOutputStream(out, 64 * 1024)
                input.copyTo(buffered, 64 * 1024)
                buffered.flush()
            }
        }
    }

    private fun writeHeaders(out: OutputStream, code: Int, text: String, type: String, length: Long?) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(code).append(' ').append(text).append("\r\n")
        sb.append("Content-Type: ").append(type).append("\r\n")
        if (length != null) sb.append("Content-Length: ").append(length).append("\r\n")
        sb.append("Cache-Control: no-store\r\n")
        sb.append("Connection: close\r\n\r\n")
        out.write(sb.toString().toByteArray(Charsets.US_ASCII))
    }

    private fun respondError(out: OutputStream, code: Int, message: String) {
        val body = message.toByteArray(Charsets.UTF_8)
        writeHeaders(out, code, "Error", "text/plain; charset=utf-8", body.size.toLong())
        out.write(body)
        out.flush()
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
            if (sb.length > 8192) return null
        }
    }

    private fun contentType(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "html" -> "text/html; charset=utf-8"
        "js", "mjs" -> "text/javascript; charset=utf-8"
        "json" -> "application/json"
        "css" -> "text/css"
        "wav" -> "audio/wav"
        "mp3" -> "audio/mpeg"
        "wgsl", "txt" -> "text/plain; charset=utf-8"
        else -> "application/octet-stream"
    }
}
