package com.miruno.voicestudio.audio

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Grava amostras float (-1.0 a 1.0, saída do MediaPipe) como WAV PCM 16 bits mono.
 * Escreve em blocos pequenos, sem montar o arquivo inteiro na memória.
 */
object WavWriter {

    fun write(file: File, samples: FloatArray, sampleRateHz: Int) {
        file.parentFile?.mkdirs()
        val channels = 1
        val bitsPerSample = 16
        val bytesPerSample = bitsPerSample / 8
        val dataSize = samples.size * bytesPerSample

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)                                   // tamanho do bloco fmt
            putShort(1)                                  // formato PCM
            putShort(channels.toShort())
            putInt(sampleRateHz)
            putInt(sampleRateHz * channels * bytesPerSample)
            putShort((channels * bytesPerSample).toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }

        BufferedOutputStream(FileOutputStream(file)).use { out ->
            out.write(header.array())
            val block = ByteBuffer.allocate(16 * 1024).order(ByteOrder.LITTLE_ENDIAN)
            for (sample in samples) {
                if (block.remaining() < 2) {
                    out.write(block.array(), 0, block.position())
                    block.clear()
                }
                val clamped = sample.coerceIn(-1f, 1f)
                block.putShort((clamped * 32767f).roundToInt().toShort())
            }
            out.write(block.array(), 0, block.position())
        }
    }
}
