package com.miruno.voicestudio.ui

import android.app.Application
import android.media.MediaPlayer
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.miruno.voicestudio.audio.AudioExporter
import com.miruno.voicestudio.engine.ModelStore
import com.miruno.voicestudio.engine.ZonosEngine
import com.miruno.voicestudio.engine.ZonosVoices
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

sealed interface EngineState {
    /** Modelo ainda não baixado; aguardando o usuário tocar em "Baixar". */
    data object Idle : EngineState
    data object CheckingGpu : EngineState
    data class Loading(val loaded: Long, val total: Long, val firstTime: Boolean) : EngineState
    data object Ready : EngineState
    data class NoGpu(val reason: String) : EngineState
    data class Failed(val message: String) : EngineState
}

data class VoiceOption(val id: String, val name: String, val description: String)

val PT_BR_VOICES = listOf(
    VoiceOption(ZonosVoices.LEONOR, "Leonor", "voz feminina"),
    VoiceOption(ZonosVoices.THIAGO, "Thiago", "voz masculina"),
)

class GeneratedAudio(
    val wavFile: File,
    val voiceId: String,
    val voiceName: String,
    val audioSeconds: Double,
    val generationMs: Long,
)

data class UiState(
    val modelReady: Boolean = false,
    val modelSizeBytes: Long = 0L,
    val freeSpaceBytes: Long = 0L,
    val engine: EngineState = EngineState.Idle,
    val selectedVoiceId: String = ZonosVoices.LEONOR,
    val text: String = DEFAULT_TEXT,
    val isGenerating: Boolean = false,
    val lastAudio: GeneratedAudio? = null,
    val isPlaying: Boolean = false,
    val message: String? = null,
    val errorMessage: String? = null,
)

const val DEFAULT_TEXT =
    "Olá! Eu sou a voz do Miruno. Hoje vamos descobrir por que o céu é azul " +
        "e como o sol ilumina o nosso planeta. Vamos lá?"

class MainViewModel(app: Application) : AndroidViewModel(app) {

    /** Substituível: ao remover o modelo ou após uma falha, criamos um motor novo do zero. */
    var engine = ZonosEngine(app)
        private set

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var eventsJob: Job? = null
    private var generateJob: Job? = null
    private var player: MediaPlayer? = null

    init {
        refreshStorage()
        listenToEngine()
        if (engine.models.isReady()) startEngine()
    }

    private fun refreshStorage() {
        val m = engine.models
        _state.update {
            it.copy(
                modelReady = m.isReady(),
                modelSizeBytes = if (m.isReady()) m.sizeOnDisk() else 0L,
                freeSpaceBytes = m.freeSpaceBytes(),
            )
        }
    }

    private fun listenToEngine() {
        eventsJob?.cancel()
        val current = engine
        eventsJob = viewModelScope.launch {
            current.events.collect { event ->
                when (event) {
                    is ZonosEngine.Event.Gpu -> if (!event.ok) {
                        _state.update { it.copy(engine = EngineState.NoGpu(event.reason ?: "WebGPU indisponível.")) }
                    } else {
                        _state.update { it.copy(engine = EngineState.Loading(0, 0, !current.models.isReady())) }
                    }
                    is ZonosEngine.Event.Progress -> _state.update {
                        it.copy(engine = EngineState.Loading(event.loaded, event.total, !current.models.isReady()))
                    }
                    ZonosEngine.Event.Ready -> {
                        val firstTime = !current.models.isReady()
                        withContext(Dispatchers.IO) { current.models.markReady() }
                        refreshStorage()
                        _state.update {
                            it.copy(
                                engine = EngineState.Ready,
                                message = if (firstTime) "Voz pronta! Agora funciona sem internet." else null,
                            )
                        }
                    }
                    is ZonosEngine.Event.Failed -> {
                        val text = friendlyInitError(event.message, current.models.isReady())
                        _state.update { it.copy(engine = EngineState.Failed(text)) }
                    }
                }
            }
        }
    }

    private fun friendlyInitError(raw: String, ready: Boolean): String =
        if (!ready && (raw.contains("503") || raw.contains("fetch", ignoreCase = true))) {
            "Não foi possível baixar o modelo. Verifique a internet e tente de novo; o que já foi baixado fica guardado. ($raw)"
        } else {
            raw
        }

    fun startEngine() {
        val s = _state.value
        if (s.engine is EngineState.Loading || s.engine is EngineState.CheckingGpu || s.engine is EngineState.Ready) return
        if (!engine.models.isReady() && engine.models.freeSpaceBytes() < ModelStore.REQUIRED_FREE_BYTES) {
            showError("Espaço insuficiente: libere pelo menos ${mb(ModelStore.REQUIRED_FREE_BYTES)} no celular.")
            return
        }
        _state.update { it.copy(engine = EngineState.CheckingGpu, errorMessage = null) }
        val current = engine
        viewModelScope.launch {
            try {
                current.start()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(engine = EngineState.Failed(e.message ?: e.javaClass.simpleName)) }
            }
        }
    }

    /** Depois de uma falha, recria o motor do zero e tenta de novo. */
    fun retryEngine() {
        if (_state.value.isGenerating) return
        stopPlayback()
        engine.release()
        engine = ZonosEngine(getApplication())
        listenToEngine()
        _state.update { it.copy(engine = EngineState.Idle) }
        startEngine()
    }

    fun deleteModel() {
        if (_state.value.isGenerating) {
            _state.update { it.copy(message = "Aguarde a geração terminar.") }
            return
        }
        stopPlayback()
        engine.release()
        engine.models.delete()
        engine = ZonosEngine(getApplication())
        listenToEngine()
        _state.update { it.copy(engine = EngineState.Idle, lastAudio = null) }
        refreshStorage()
    }

    // ---------- Teste de voz ----------

    fun selectVoice(id: String) = _state.update { it.copy(selectedVoiceId = id) }

    fun setText(value: String) = _state.update { it.copy(text = value) }

    fun generate() {
        val s = _state.value
        val text = s.text.trim()
        if (text.isEmpty()) {
            _state.update { it.copy(message = "Digite um texto para gerar o áudio.") }
            return
        }
        if (s.engine != EngineState.Ready || generateJob?.isActive == true) return
        stopPlayback()
        val voice = PT_BR_VOICES.firstOrNull { it.id == s.selectedVoiceId } ?: PT_BR_VOICES.first()
        val current = engine

        generateJob = viewModelScope.launch {
            _state.update { it.copy(isGenerating = true, errorMessage = null) }
            try {
                val start = SystemClock.elapsedRealtime()
                val wav = current.generate(text, voice.id)
                val genMs = SystemClock.elapsedRealtime() - start
                if (wav.size <= 44) throw IllegalStateException("O motor não devolveu áudio.")

                val file = File(getApplication<Application>().cacheDir, "teste/miruno_teste.wav")
                withContext(Dispatchers.IO) {
                    file.parentFile?.mkdirs()
                    file.writeBytes(wav)
                }
                val seconds = (wav.size - 44) / (2.0 * 44_100)
                _state.update {
                    it.copy(lastAudio = GeneratedAudio(file, voice.id, voice.name, seconds, genMs))
                }
                play()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showError("Erro ao gerar: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                _state.update { it.copy(isGenerating = false) }
            }
        }
    }

    fun play() {
        val audio = _state.value.lastAudio ?: return
        stopPlayback()
        try {
            val mp = MediaPlayer()
            mp.setDataSource(audio.wavFile.absolutePath)
            mp.setOnCompletionListener { stopPlayback() }
            mp.prepare()
            mp.start()
            player = mp
            _state.update { it.copy(isPlaying = true) }
        } catch (e: Exception) {
            stopPlayback()
            showError("Erro ao tocar o áudio: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun stopPlayback() {
        player?.let { p ->
            runCatching { p.stop() }
            p.release()
        }
        player = null
        _state.update { it.copy(isPlaying = false) }
    }

    fun saveWav() {
        val audio = _state.value.lastAudio ?: return
        viewModelScope.launch {
            try {
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val name = "teste_${audio.voiceName.lowercase()}_$stamp.wav"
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
        stopPlayback()
        engine.release()
        super.onCleared()
    }
}

private val PT_BR: Locale = Locale.forLanguageTag("pt-BR")

fun fmt1(value: Double): String = String.format(PT_BR, "%.1f", value)

fun mb(bytes: Long): String = "${bytes / 1_000_000} MB"
