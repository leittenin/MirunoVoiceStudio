package com.miruno.voicestudio.engine

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/**
 * Cliente simples da API de voz da Fish Audio (online).
 * Envia o texto com a chave do usuário e devolve o áudio em MP3.
 * A chave nunca sai do aparelho para outro lugar além de api.fish.audio.
 */
class FishAudioClient(private val apiKey: String) {

    /** Erro com mensagem amigável; [retry] diz se vale tentar de novo daqui a pouco. */
    class FishException(message: String, val retry: Boolean = false, val stop: Boolean = false) : IOException(message)

    fun tts(text: String, voiceId: String, model: String = DEFAULT_MODEL): ByteArray {
        val body = JSONObject().apply {
            put("text", text)
            if (voiceId.isNotBlank()) put("reference_id", voiceId.trim())
            put("format", "mp3")
            put("mp3_bitrate", 64)
            put("normalize", true)
            put("latency", "normal")
        }.toString().toByteArray(Charsets.UTF_8)

        val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 120_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("model", model)
        }
        try {
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            if (code in 200..299) {
                val audio = conn.inputStream.use { it.readBytes() }
                if (audio.size < 200) throw FishException("A Fish Audio não devolveu áudio.", retry = true)
                return audio
            }
            val err = runCatching { conn.errorStream?.use { String(it.readBytes(), Charsets.UTF_8) } }.getOrNull().orEmpty()
            val detail = runCatching { JSONObject(err).optString("message") }.getOrNull().orEmpty().ifBlank { err.take(160) }
            throw when (code) {
                401 -> FishException("Chave da Fish Audio inválida. Confira e cole de novo.", stop = true)
                402 -> FishException("Sem créditos na Fish Audio. Recarregue a conta para continuar.", stop = true)
                403 -> FishException("A Fish Audio recusou o pedido ($detail).", stop = true)
                404 -> FishException("Voz não encontrada. Confira o código da voz.", stop = true)
                429 -> FishException("Muitos pedidos seguidos; esperando um pouco…", retry = true)
                in 500..599 -> FishException("Servidor da Fish Audio ocupado; tentando de novo…", retry = true)
                else -> FishException("Erro $code da Fish Audio: $detail")
            }
        } catch (e: SocketTimeoutException) {
            throw FishException("A internet demorou demais; tentando de novo…", retry = true)
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val ENDPOINT = "https://api.fish.audio/v1/tts"
        const val DEFAULT_MODEL = "s2.1-pro"

        /** Preço da API (dez/2026): US$ 15 por milhão de bytes UTF-8 de texto. */
        const val USD_PER_MILLION_BYTES = 15.0

        fun costUsd(bytes: Long): Double = bytes * USD_PER_MILLION_BYTES / 1_000_000.0
    }
}
