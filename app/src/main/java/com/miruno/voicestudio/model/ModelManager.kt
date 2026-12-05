package com.miruno.voicestudio.model

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Modelo Kokoro-82M (versão para CPU), o mesmo usado por padrão no exemplo oficial do Google.
 * URL e SHA-256 fixados no mesmo commit do Hugging Face usado em
 * mediapipe-samples/examples/text_to_speech/android/app/download_models.gradle.kts.
 *
 * O nome original do arquivo é mantido, porque o MediaPipe usa o nome para detectar o tipo de modelo.
 */
object KokoroModel {
    const val FILE_NAME = "kokoro_int8_fp16.litertlm"
    const val DOWNLOAD_URL =
        "https://huggingface.co/litert-community/Kokoro-82M/resolve/" +
            "bf1c2405642aa310bd210205c22d3ae1abc253fb/kokoro_int8_fp16.litertlm"
    const val SHA256 = "e7b931ee5d4b7104012a838c9eee240d19ea69cb3ca269041a3274f83dbb7fa1"

    /** Tamanho aproximado informado no Hugging Face (~295 MB). */
    const val APPROX_SIZE_BYTES = 295_000_000L

    /** Folga extra exigida no armazenamento além do tamanho do modelo. */
    const val SAFETY_MARGIN_BYTES = 150_000_000L
}

class ModelVerificationException(message: String) : IOException(message)
class NotEnoughSpaceException(message: String) : IOException(message)

/**
 * Cuida do arquivo do modelo: baixar (com retomada), importar de um arquivo do aparelho,
 * conferir o SHA-256 e apagar. O modelo fica na pasta interna do app (não vai dentro do APK).
 */
class ModelManager(context: Context) {

    private val appContext = context.applicationContext
    private val modelDir = File(appContext.filesDir, "models").apply { mkdirs() }

    val modelFile = File(modelDir, KokoroModel.FILE_NAME)
    private val partFile = File(modelDir, KokoroModel.FILE_NAME + ".part")

    /** O arquivo final só existe depois de conferido, então existir = pronto. */
    fun isReady(): Boolean = modelFile.isFile && modelFile.length() > 0L

    fun partialBytes(): Long = if (partFile.isFile) partFile.length() else 0L

    fun freeSpaceBytes(): Long = StatFs(modelDir.path).availableBytes

    fun requiredFreeBytes(): Long =
        (KokoroModel.APPROX_SIZE_BYTES - partialBytes()).coerceAtLeast(0L) +
            KokoroModel.SAFETY_MARGIN_BYTES

    private fun checkSpace(neededBytes: Long) {
        val free = freeSpaceBytes()
        if (free < neededBytes) {
            throw NotEnoughSpaceException(
                "Espaço insuficiente: são necessários ${mb(neededBytes)} livres e há ${mb(free)}."
            )
        }
    }

    /**
     * Baixa o modelo do Hugging Face. Se já houver um download parcial, continua de onde parou.
     * Cancelar a corrotina interrompe o download e mantém o arquivo parcial para retomar depois.
     */
    suspend fun download(
        onProgress: (downloaded: Long, total: Long) -> Unit,
        onVerifying: () -> Unit,
    ) = withContext(Dispatchers.IO) {
        if (isReady()) return@withContext
        checkSpace(requiredFreeBytes())

        var alreadyHave = partialBytes()
        val connection = (URL(KokoroModel.DOWNLOAD_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            if (alreadyHave > 0L) setRequestProperty("Range", "bytes=$alreadyHave-")
        }
        try {
            val code = connection.responseCode
            if (code == 416 && alreadyHave > 0L) {
                // O servidor diz que não há mais nada para enviar: o parcial já está completo.
                connection.disconnect()
                onVerifying()
                verifyAndInstall()
                return@withContext
            }
            if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                throw IOException("O servidor respondeu com erro HTTP $code.")
            }
            val append = code == HttpURLConnection.HTTP_PARTIAL
            if (!append) alreadyHave = 0L

            val remaining = connection.contentLengthLong
            val total = if (remaining > 0L) alreadyHave + remaining else KokoroModel.APPROX_SIZE_BYTES

            connection.inputStream.use { input ->
                FileOutputStream(partFile, append).use { output ->
                    copyWithProgress(input, output, alreadyHave, total, onProgress)
                }
            }
        } finally {
            connection.disconnect()
        }

        onVerifying()
        verifyAndInstall()
    }

    /**
     * Importa um arquivo .litertlm que o usuário já baixou (por exemplo, pelo navegador).
     * O arquivo precisa ser exatamente o kokoro_int8_fp16.litertlm esperado (SHA-256 conferido).
     */
    suspend fun importFrom(
        uri: Uri,
        onProgress: (copied: Long, total: Long) -> Unit,
        onVerifying: () -> Unit,
    ) = withContext(Dispatchers.IO) {
        val resolver = appContext.contentResolver
        val size = resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
        } ?: -1L
        val total = if (size > 0L) size else KokoroModel.APPROX_SIZE_BYTES
        checkSpace(total + KokoroModel.SAFETY_MARGIN_BYTES)

        partFile.delete()
        val input = resolver.openInputStream(uri) ?: throw IOException("Não foi possível abrir o arquivo escolhido.")
        input.use { inp ->
            FileOutputStream(partFile, false).use { out ->
                copyWithProgress(inp, out, 0L, total, onProgress)
            }
        }
        onVerifying()
        verifyAndInstall()
    }

    fun delete() {
        modelFile.delete()
        partFile.delete()
    }

    private suspend fun copyWithProgress(
        input: InputStream,
        output: FileOutputStream,
        startAt: Long,
        total: Long,
        onProgress: (Long, Long) -> Unit,
    ) {
        val buffer = ByteArray(256 * 1024)
        var done = startAt
        var lastReport = 0L
        onProgress(done, total)
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            done += read
            if (done - lastReport >= 2_000_000L) {
                lastReport = done
                onProgress(done, total)
            }
        }
        output.flush()
        onProgress(done, total)
    }

    private suspend fun verifyAndInstall() {
        val actual = sha256(partFile)
        if (!actual.equals(KokoroModel.SHA256, ignoreCase = true)) {
            partFile.delete()
            throw ModelVerificationException(
                "O arquivo não confere com o ${KokoroModel.FILE_NAME} oficial " +
                    "(pode estar incompleto ou ser outra versão). Baixe novamente."
            )
        }
        modelFile.delete()
        if (!partFile.renameTo(modelFile)) {
            partFile.copyTo(modelFile, overwrite = true)
            partFile.delete()
        }
    }

    private suspend fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun mb(bytes: Long) = "${bytes / 1_000_000} MB"
}
