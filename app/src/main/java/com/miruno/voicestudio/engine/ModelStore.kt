package com.miruno.voicestudio.engine

import android.content.Context
import android.os.StatFs
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Arquivos do modelo ZONOS3-Mini (formato web, pasta `web/` de huggingface.co/Zyphra/ZONOS3-Mini).
 *
 * Funciona como um "cache em disco": na primeira vez que o motor pede um arquivo, ele é baixado do
 * Hugging Face e gravado no armazenamento interno do app. Depois disso, tudo é lido do aparelho
 * e o app funciona sem internet. Só são baixados os arquivos que o motor realmente usa (~1 GB).
 */
class ModelStore(context: Context) {

    companion object {
        /** Mesmo endereço usado pela própria Zyphra no site de teste (servers/web/worker). */
        const val HF_BASE = "https://huggingface.co/Zyphra/ZONOS3-Mini/resolve/main/web/"

        /** Espaço livre exigido antes do primeiro download (modelo ~1,1 GB + folga). */
        const val REQUIRED_FREE_BYTES = 1_600_000_000L

        /** Tamanho aproximado para exibir na tela. */
        const val APPROX_SIZE_BYTES = 1_100_000_000L

        private val SAFE_PATH = Regex("^[\\p{L}\\p{N} _\\-.,()/]+$")
    }

    private val root = File(context.applicationContext.filesDir, "zonos3/web").apply { mkdirs() }
    private val readyMarker = File(root.parentFile, "ready.txt")
    private val locks = ConcurrentHashMap<String, Any>()

    /** Verdadeiro depois que o motor carregou com sucesso pelo menos uma vez (tudo no disco). */
    fun isReady(): Boolean = readyMarker.isFile

    fun markReady() {
        readyMarker.writeText("ok")
    }

    fun sizeOnDisk(): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun freeSpaceBytes(): Long = StatFs(root.path).availableBytes

    fun delete() {
        readyMarker.delete()
        root.deleteRecursively()
        root.mkdirs()
    }

    class Opened(val stream: InputStream, val length: Long?)

    /**
     * Abre um arquivo do modelo pelo caminho relativo (ex.: "backbone/shard-000.bin").
     * Se ainda não estiver no aparelho, baixa do Hugging Face enquanto entrega os bytes.
     */
    fun open(relativePath: String): Opened {
        if (!SAFE_PATH.matches(relativePath) || relativePath.contains("..")) {
            throw SecurityException("Caminho inválido: $relativePath")
        }
        val file = File(root, relativePath)
        if (file.isFile) return Opened(file.inputStream().buffered(), file.length())

        // Evita dois downloads simultâneos do mesmo arquivo.
        val lock = locks.getOrPut(relativePath) { Any() }
        synchronized(lock) {
            if (file.isFile) return Opened(file.inputStream().buffered(), file.length())
            return download(relativePath, file)
        }
    }

    private fun download(relativePath: String, target: File): Opened {
        // Codifica cada parte do caminho (ex.: "Mandarin Chinese" -> "Mandarin%20Chinese").
        val encoded = relativePath.split('/').joinToString("/") {
            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
        val connection = (URL(HF_BASE + encoded).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
        }
        val code = try {
            connection.responseCode
        } catch (e: IOException) {
            connection.disconnect()
            throw IOException("Sem internet para baixar o modelo ($relativePath).", e)
        }
        if (code != HttpURLConnection.HTTP_OK) {
            connection.disconnect()
            throw FileNotFoundExceptionHttp(code, relativePath)
        }
        val length = connection.contentLengthLong.takeIf { it > 0 }
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        val out = FileOutputStream(part)
        val tee = TeeToFile(connection.inputStream, out, length) { complete ->
            connection.disconnect()
            if (complete) {
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
            } else {
                part.delete()
            }
        }
        return Opened(tee, length)
    }

    class FileNotFoundExceptionHttp(val code: Int, path: String) :
        IOException("O servidor respondeu HTTP $code para $path")

    /** Entrega os bytes da rede e grava uma cópia; só confirma o arquivo se chegou inteiro. */
    private class TeeToFile(
        input: InputStream,
        private val out: FileOutputStream,
        private val expected: Long?,
        private val onFinish: (complete: Boolean) -> Unit,
    ) : FilterInputStream(input) {
        private var copied = 0L
        private var reachedEnd = false
        private var finished = false

        override fun read(): Int {
            val b = super.read()
            if (b < 0) reachedEnd = true else { out.write(b); copied++ }
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n < 0) reachedEnd = true else if (n > 0) { out.write(b, off, n); copied += n }
            return n
        }

        override fun close() {
            if (finished) return
            finished = true
            try {
                // Se quem lia parou antes do fim, tenta completar o arquivo mesmo assim.
                if (!reachedEnd) {
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = super.read(buf, 0, buf.size)
                        if (n < 0) { reachedEnd = true; break }
                        out.write(buf, 0, n)
                        copied += n
                    }
                }
            } catch (_: IOException) {
                // conexão caiu: arquivo incompleto será descartado
            } finally {
                runCatching { out.close() }
                runCatching { super.close() }
                val complete = reachedEnd && (expected == null || copied == expected)
                onFinish(complete)
            }
        }
    }
}
