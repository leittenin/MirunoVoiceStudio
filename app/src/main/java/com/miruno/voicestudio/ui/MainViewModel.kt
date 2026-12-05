package com.miruno.voicestudio.ui

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.mediapipe.tasks.audio.texttospeech.VoiceInfo
import com.miruno.voicestudio.audio.AudioExporter
import com.miruno.voicestudio.audio.AudioPlayer
import com.miruno.voicestudio.audio.WavWriter
import com.miruno.voicestudio.model.ModelManager
import com.miruno.voicestudio.tts.KokoroEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

sealed interface ModelStatus {
    data object Missing : ModelStatus
    data class Downloading(val done: Long, val total: Long) : ModelStatus
    data class Importing(val done: Long, val total: Long) : ModelStatus
    data object Verifying : ModelStatus
    data class Ready(val sizeBytes: Long) : ModelStatus
}

enum class EngineStatus { NotLoaded, Loading, Ready, Failed }

data class VoiceOption(val id: String, val label: String, val locale: String, val isPtBr: Boolean)

/** Último áudio gerado (classe comum, não data class, por causa do FloatArray). */
class GeneratedAudio(
    val samples: FloatArray,
    val sampleRateHz: Int,
    val wavFile: File,
    val voiceId: String,
    val speed: Float,
    val audioSeconds: Double,
    val generationMs: Long,
)

data class UiState(
    val modelStatus: ModelStatus = ModelStatus.Missing,
    val partialBytes: Long = 0L,
    val freeSpaceBytes: Long = 0L,
    val requiredFreeBytes: Long = 0L,
    val engineStatus: EngineStatus = EngineStatus.NotLoaded,
    val engineInfo: String? = null,
    val voices: List<VoiceOption> = emptyList(),
    val showAllVoices: Boolean = false,
    val selectedVoiceId: String = KokoroEngine.DEFAULT_PT_BR_VOICE,
    val speed: Float = 1.0f,
    val text: String = DEFAULT_TEXT,
    val isGenerating: Boolean = false,
    val generatingLabel: String = "",
    val lastAudio: GeneratedAudio? = null,
    val isPlaying: Boolean = false,
    val message: String? = null,
    val errorMessage: String? = null,
)

const val DEFAULT_TEXT =
    "Olá! Eu sou a voz do Miruno. Hoje vamos descobrir por que o céu é azul " +
        "e como o sol ilumina o nosso planeta. Vamos lá?"

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val models = ModelManager(app)
    // Substituível: o KokoroEngine encerra sua thread no release() e não pode ser reutilizado.
    private var engineRef = KokoroEngine(app)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var modelJob: Job? = null
    private var engineJob: Job? = null
    private var generateJob: Job? = null
    private var playJob: Job? = null

    init {
        refreshModelStatus()
        if (models.isReady()) loadEngine()
    }

    // ---------- Modelo ----------

    private fun refreshModelStatus() {
        _state.update {
            it.copy(
                modelStatus = if (models.isReady()) ModelStatus.Ready(models.modelFile.length()) else ModelStatus.Missing,
                partialBytes = models.partialBytes(),
                freeSpaceBytes = models.freeSpaceBytes(),
                requiredFreeBytes = models.requiredFreeBytes(),
            )
        }
    }

    fun downloadModel() {
        if (modelJob?.isActive == true) return
        modelJob = viewModelScope.launch {
            try {
                models.download(
                    onProgress = { done, total -> _state.update { it.copy(modelStatus = ModelStatus.Downloading(done, total)) } },
                    onVerifying = { _state.update { it.copy(modelStatus = ModelStatus.Verifying) } },
                )
                refreshModelStatus()
                _state.update { it.copy(message = "Modelo baixado e conferido.") }
                loadEngine()
            } catch (e: CancellationException) {
                refreshModelStatus()
                _state.update { it.copy(message = "Download pausado. Toque em Continuar para retomar.") }
                throw e
            } catch (e: Exception) {
                refreshModelStatus()
                showError("Falha no download: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    fun importModel(uri: Uri) {
        if (modelJob?.isActive == true) return
        modelJob = viewModelScope.launch {
            try {
                models.importFrom(
                    uri,
                    onProgress = { done, total -> _state.update { it.copy(modelStatus = ModelStatus.Importing(done, total)) } },
                    onVerifying = { _state.update { it.copy(modelStatus = ModelStatus.Verifying) } },
                )
                refreshModelStatus()
                _state.update { it.copy(message = "Modelo importado e conferido.") }
                loadEngine()
            } catch (e: CancellationException) {
                refreshModelStatus()
                throw e
            } catch (e: Exception) {
                refreshModelStatus()
                showError("Falha ao importar: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    fun cancelModelTask() {
        modelJob?.cancel()
    }

    fun deleteModel() {
        if (generateJob?.isActive == true || engineJob?.isActive == true) {
            _state.update { it.copy(message = "Aguarde a tarefa atual terminar.") }
            return
        }
        playJob?.cancel()
        engineRef.release()
        engineRef = KokoroEngine(getApplication())
        models.delete()
        _state.update {
            it.copy(engineStatus = EngineStatus.NotLoaded, engineInfo = null, voices = emptyList(), lastAudio = null)
        }
        refreshModelStatus()
    }

    // ---------- Motor de voz ----------

    fun loadEngine() {
        if (engineJob?.isActive == true || !models.isReady()) return
        engineJob = viewModelScope.launch { loadEngineInternal() }
    }

    private suspend fun loadEngineInternal(): Boolean {
        _state.update { it.copy(engineStatus = EngineStatus.Loading, engineInfo = null) }
        return try {
            val start = SystemClock.elapsedRealtime()
            val voices = engineRef.load(models.modelFile, _state.value.speed)
            val seconds = (SystemClock.elapsedRealtime() - start) / 1000.0
            val options = voices.map { it.toOption() }
                .sortedWith(compareBy<VoiceOption>({ !it.isPtBr }, { it.id }))
            val hasPt = options.any { it.isPtBr }
            _state.update { s ->
                s.copy(
                    engineStatus = EngineStatus.Ready,
                    engineInfo = "Carregado em ${fmt1(seconds)} s · CPU · ${options.size} vozes",
                    voices = options,
                    selectedVoiceId = if (options.any { it.id == s.selectedVoiceId }) s.selectedVoiceId
                    else options.firstOrNull { it.isPtBr }?.id ?: options.firstOrNull()?.id ?: s.selectedVoiceId,
                )
            }
            if (!hasPt) showError("O modelo carregou, mas não trouxe vozes em português brasileiro.")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnsatisfiedLinkError) {
            _state.update { it.copy(engineStatus = EngineStatus.Failed) }
            showError("Este aparelho não é compatível com o motor de voz (é preciso um processador ARM 64 bits).")
            false
        } catch (e: Throwable) {
            _state.update { it.copy(engineStatus = EngineStatus.Failed) }
            showError("Não foi possível carregar o modelo: ${e.message ?: e.javaClass.simpleName}")
            false
        }
    }

    // ---------- Teste de voz ----------

    fun selectVoice(id: String) = _state.update { it.copy(selectedVoiceId = id) }

    fun toggleShowAllVoices() = _state.update { it.copy(showAllVoices = !it.showAllVoices) }

    fun setSpeed(value: Float) = _state.update { it.copy(speed = (value * 10f).roundToInt() / 10f) }

    fun setText(value: String) = _state.update { it.copy(text = value) }

    fun generate() {
        val s = _state.value
        val text = s.text.trim()
        if (text.isEmpty()) {
            _state.update { it.copy(message = "Digite um texto para gerar o áudio.") }
            return
        }
        if (generateJob?.isActive == true || engineJob?.isActive == true) return
        playJob?.cancel()

        generateJob = viewModelScope.launch {
            _state.update { it.copy(isGenerating = true, errorMessage = null) }
            try {
                // A velocidade é definida ao criar o motor; se mudou, recarregamos.
                if (engineRef.loadedSpeakingRate != s.speed || !engineRef.isLoaded) {
                    _state.update { it.copy(generatingLabel = "Aplicando velocidade ${fmt1(s.speed.toDouble())}x…") }
                    if (!loadEngineInternal()) return@launch
                }
                _state.update { it.copy(generatingLabel = "Gerando narração…") }
                val start = SystemClock.elapsedRealtime()
                val result = engineRef.synthesize(text, s.selectedVoiceId)
                val genMs = SystemClock.elapsedRealtime() - start
                if (result.samples.isEmpty()) throw IllegalStateException("O modelo não devolveu áudio.")

                val wav = File(getApplication<Application>().cacheDir, "teste/miruno_teste.wav")
                withContext(Dispatchers.IO) { WavWriter.write(wav, result.samples, result.sampleRateHz) }

                val audio = GeneratedAudio(
                    samples = result.samples,
                    sampleRateHz = result.sampleRateHz,
                    wavFile = wav,
                    voiceId = s.selectedVoiceId,
                    speed = s.speed,
                    audioSeconds = result.samples.size.toDouble() / result.sampleRateHz,
                    generationMs = genMs,
                )
                _state.update { it.copy(lastAudio = audio) }
                play()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                showError("Erro ao gerar: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                _state.update { it.copy(isGenerating = false, generatingLabel = "") }
            }
        }
    }

    fun play() {
        val audio = _state.value.lastAudio ?: return
        playJob?.cancel()
        playJob = viewModelScope.launch {
            _state.update { it.copy(isPlaying = true) }
            try {
                AudioPlayer.play(audio.samples, audio.sampleRateHz)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showError(e.message ?: "Erro ao tocar o áudio.")
            } finally {
                _state.update { it.copy(isPlaying = false) }
            }
        }
    }

    fun stopPlayback() {
        playJob?.cancel()
    }

    fun saveWav() {
        val audio = _state.value.lastAudio ?: return
        viewModelScope.launch {
            try {
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val name = "teste_${audio.voiceId}_$stamp.wav"
                val where = withContext(Dispatchers.IO) {
                    AudioExporter.saveToMusic(getApplication(), audio.wavFile, name)
                }
                _state.update { it.copy(message = "Salvo em $where") }
            } catch (e: Exception) {
                showError("Não foi possível salvar: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    // ---------- Mensagens ----------

    fun consumeMessage() = _state.update { it.copy(message = null) }

    fun dismissError() = _state.update { it.copy(errorMessage = null) }

    private fun showError(text: String) = _state.update { it.copy(errorMessage = text) }

    override fun onCleared() {
        engineRef.release()
        super.onCleared()
    }

    private fun VoiceInfo.toOption(): VoiceOption {
        val isPt = KokoroEngine.isPortugueseBr(this)
        val name = voiceId.substringAfter('_', voiceId).replaceFirstChar { it.uppercase() }
        val gender = when (voiceId.getOrNull(1)) {
            'f' -> "voz feminina"
            'm' -> "voz masculina"
            else -> null
        }
        val label = if (gender != null) "$name · $gender" else name
        return VoiceOption(id = voiceId, label = label, locale = locale, isPtBr = isPt)
    }
}

private val PT_BR: Locale = Locale.forLanguageTag("pt-BR")

fun fmt1(value: Double): String = String.format(PT_BR, "%.1f", value)
