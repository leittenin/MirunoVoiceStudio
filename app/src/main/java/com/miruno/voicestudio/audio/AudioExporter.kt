package com.miruno.voicestudio.audio

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException

/**
 * Copia um WAV para uma pasta que o usuário enxerga.
 * Android 10+: Música/Miruno Voice Studio (sem pedir permissão).
 * Android 9: pasta Música do próprio app (Android/data/com.miruno.voicestudio/files/Music).
 */
object AudioExporter {

    private const val FOLDER = "Miruno Voice Studio"

    /** Devolve uma descrição legível de onde o arquivo foi salvo. */
    fun saveToMusic(context: Context, source: File, fileName: String): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/x-wav")
                put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/" + FOLDER)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values)
                ?: throw IOException("Não foi possível criar o arquivo em Música.")
            try {
                val out = resolver.openOutputStream(uri)
                    ?: throw IOException("Não foi possível gravar o arquivo em Música.")
                out.use { o -> source.inputStream().use { it.copyTo(o) } }
                values.clear()
                values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            "Música/$FOLDER/$fileName"
        } else {
            val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
                ?: throw IOException("Armazenamento indisponível.")
            val dir = File(base, FOLDER).apply { mkdirs() }
            val target = File(dir, fileName)
            source.copyTo(target, overwrite = true)
            target.absolutePath
        }
    }
}
