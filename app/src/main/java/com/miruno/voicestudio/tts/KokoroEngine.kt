package com.miruno.voicestudio.tts

import android.content.Context
import com.google.mediapipe.tasks.audio.texttospeech.AudioResult
import com.google.mediapipe.tasks.audio.texttospeech.SynthesisOptions
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeech
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeechOptions
import com.google.mediapipe.tasks.audio.texttospeech.VoiceInfo
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/**
 * Envolve o TextToSpeech do MediaPipe. Todas as chamadas ao motor rodam em UMA única thread
 * dedicada (como no exemplo oficial), fora da thread da interface.
 *
 * Chamadas usadas (todas conferidas no exemplo oficial do Google):
 *  - TextToSpeechOptions(baseOptions, defaultVoiceId, speakingRate, targetBucket, cacheDirectory)
 *  - TextToSpeech.create(options), listVoices(), synthesize(text, SynthesisOptions(voiceId)), close()
 */
class KokoroEngine(context: Context) {

    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "kokoro-tts") }
    private val dispatcher = executor.asCoroutineDispatcher()

    @Volatile private var tts: TextToSpeech? = null

    /** Velocidade com que o motor foi criado. Mudar a velocidade exige recriar o motor. */
    @Volatile var loadedSpeakingRate: Float? = null
        private set

    val isLoaded: Boolean get() = tts != null

    /** Carrega (ou recarrega) o modelo e devolve a lista de vozes disponíveis. */
    suspend fun load(modelFile: File, speakingRate: Float): List<VoiceInfo> = withContext(dispatcher) {
        tts?.close()
        tts = null
        loadedSpeakingRate = null

        val options = TextToSpeechOptions(
            baseOptions = BaseOptions.builder()
                .setModelAssetPath(modelFile.absolutePath)
                // Nesta etapa usamos CPU, que é o par recomendado para o arquivo kokoro_int8_fp16.
                .setDelegate(Delegate.CPU)
                .build(),
            defaultVoiceId = null,
            speakingRate = speakingRate,
            targetBucket = DEFAULT_TARGET_BUCKET,
            cacheDirectory = appContext.cacheDir.absolutePath,
        )
        val engine = TextToSpeech.create(options)
        tts = engine
        loadedSpeakingRate = speakingRate

        val voices = engine.listVoices()
        // Aquecimento curto em português, para a primeira geração real sair mais rápida.
        val ptVoice = voices.firstOrNull { isPortugueseBr(it) }?.voiceId
        runCatching { engine.synthesize("Olá.", SynthesisOptions(voiceId = ptVoice)) }
        voices
    }

    suspend fun synthesize(text: String, voiceId: String): AudioResult = withContext(dispatcher) {
        val engine = tts ?: throw IllegalStateException("O modelo ainda não foi carregado.")
        engine.synthesize(text, SynthesisOptions(voiceId = voiceId))
    }

    /** Libera o motor. Roda na mesma thread do motor, depois de qualquer geração em andamento. */
    fun release() {
        executor.execute {
            tts?.close()
            tts = null
        }
        executor.shutdown()
    }

    companion object {
        const val DEFAULT_TARGET_BUCKET = 64
        const val DEFAULT_PT_BR_VOICE = "pf_dora"

        /** Vozes pt-BR do Kokoro: pf_dora, pm_alex, pm_santa (prefixo "p"). */
        fun isPortugueseBr(voice: VoiceInfo): Boolean =
            voice.locale.lowercase().startsWith("pt") || voice.voiceId.startsWith("p")
    }
}
