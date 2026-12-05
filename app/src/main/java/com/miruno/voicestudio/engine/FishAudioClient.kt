package com.miruno.voicestudio.engine

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Teste de vozes do Fish Audio pela API, usando só os modelos GRATUITOS
 * (sem gastar créditos). Precisa de internet e da chave de API do usuário (sk-fish-...).
 * Atenção: aqui o texto SAI do aparelho e vai para o servidor do Fish Audio.
 */
object FishAudioClient {

    private const val ENDPOINT = "https://api.fish.audio/v1/tts"

    /** Modelos gratuitos citados na documentação do Fish Audio (o nome muda conforme a versão). */
    val FREE_MODELS = listOf("s2.1-pro-free", "s3-pro-free")

    class FishError(message: String) : IOException(message)

    /** Gera a fala e devolve um WAV completo (com cabeçalho). Bloqueia: chame fora da thread principal. */
    fun tts(apiKey: String, model: String, voiceId: String, text: String): ByteArray {
        require(model in FREE_MODELS) { "Só modelos gratuitos são permitidos aqui." }
        val body = JSONObject()
            .put("text", text)
            .put("reference_id", voiceId)
            .put("format", "wav")
            .put("sample_rate", 44_100)
            .put("normalize", true)
            .put("latency", "normal")
            .toString()
            .toByteArray(Charsets.UTF_8)

        val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 180_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("model", model)
        }
        try {
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val detail = runCatching {
                    conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty().take(300)
                }.getOrDefault("")
                throw FishError(friendly(code, detail))
            }
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.size <= 44 || String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF") {
                throw FishError("O Fish Audio não devolveu um áudio WAV válido.")
            }
            return bytes
        } finally {
            conn.disconnect()
        }
    }

    private fun friendly(code: Int, detail: String): String = when (code) {
        401, 403 -> "Chave de API recusada ($code). Confira se copiou a chave sk-fish- inteira."
        402 -> "O Fish Audio pediu pagamento ($code): este modelo grátis não está liberado para a sua conta agora. Tente o outro modelo grátis."
        404, 400, 422 -> "O Fish Audio recusou o pedido ($code). Se falar do modelo, tente o outro modelo grátis. $detail".trim()
        429 -> "Limite de uso grátis atingido por agora ($code). Espere um pouco e tente de novo."
        else -> "Erro do Fish Audio ($code). $detail".trim()
    }

    /** Duração em segundos lida do próprio cabeçalho WAV. */
    fun wavSeconds(wav: ByteArray): Double {
        if (wav.size < 44) return 0.0
        fun le32(i: Int) = (wav[i].toInt() and 0xff) or ((wav[i + 1].toInt() and 0xff) shl 8) or
            ((wav[i + 2].toInt() and 0xff) shl 16) or ((wav[i + 3].toInt() and 0xff) shl 24)
        fun le16(i: Int) = (wav[i].toInt() and 0xff) or ((wav[i + 1].toInt() and 0xff) shl 8)
        val channels = le16(22).coerceAtLeast(1)
        val rate = le32(24).coerceAtLeast(1)
        val bits = le16(34).coerceAtLeast(8)
        // procura o bloco "data" (pode não estar logo depois do cabeçalho)
        var i = 12
        while (i + 8 <= wav.size) {
            val id = String(wav, i, 4, Charsets.US_ASCII)
            val size = le32(i + 4)
            if (id == "data") {
                val len = if (size <= 0 || size > wav.size - i - 8) wav.size - i - 8 else size
                return len.toDouble() / (rate * channels * (bits / 8))
            }
            i += 8 + size.coerceAtLeast(0)
        }
        return (wav.size - 44).toDouble() / (rate * channels * (bits / 8))
    }
}
