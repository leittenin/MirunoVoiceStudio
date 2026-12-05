package com.miruno.voicestudio.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.miruno.voicestudio.engine.FishAudioClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Uma fala da planilha do Miruno. */
data class SheetLine(val fileName: String, val pack: String, val text: String)

data class FishState(
    val apiKey: String = "",
    val voiceId: String = FishViewModel.DEFAULT_VOICE,
    val testText: String = "Muito bem! Você acertou!",
    val testing: Boolean = false,
    val testFile: File? = null,
    val playing: Boolean = false,
    val sheetName: String? = null,
    val lines: List<SheetLine> = emptyList(),
    val packs: List<String> = emptyList(),
    val selectedPack: String = FishViewModel.ALL,
    val folderUri: Uri? = null,
    val folderName: String? = null,
    val running: Boolean = false,
    val total: Int = 0,
    val done: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    val bytesSent: Long = 0L,
    val current: String? = null,
    val status: String? = null,
    val error: String? = null,
) {
    val selectedLines: List<SheetLine>
        get() = if (selectedPack == FishViewModel.ALL) lines else lines.filter { it.pack == selectedPack }
    val selectedBytes: Long get() = selectedLines.sumOf { it.text.toByteArray(Charsets.UTF_8).size.toLong() }
}

class FishViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("fish_audio", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(
        FishState(
            apiKey = prefs.getString(KEY_API, "").orEmpty(),
            voiceId = prefs.getString(KEY_VOICE, DEFAULT_VOICE).orEmpty().ifBlank { DEFAULT_VOICE },
            folderUri = prefs.getString(KEY_FOLDER, null)?.let(Uri::parse),
            folderName = prefs.getString(KEY_FOLDER_NAME, null),
        )
    )
    val state: StateFlow<FishState> = _state.asStateFlow()

    private var batchJob: Job? = null
    private var player: MediaPlayer? = null

    // ---------- Configuração ----------

    fun setApiKey(v: String) {
        _state.update { it.copy(apiKey = v.trim()) }
        prefs.edit().putString(KEY_API, v.trim()).apply()
    }

    fun setVoiceId(v: String) {
        // Aceita o código puro ou o link inteiro da voz (fish.audio/m/<código>).
        val id = Regex("[0-9a-f]{32}").find(v)?.value ?: v.trim()
        _state.update { it.copy(voiceId = id) }
        prefs.edit().putString(KEY_VOICE, id).apply()
    }

    fun setTestText(v: String) = _state.update { it.copy(testText = v) }

    fun selectPack(p: String) = _state.update { it.copy(selectedPack = p) }

    fun dismissError() = _state.update { it.copy(error = null) }

    private fun client(): FishAudioClient? {
        val s = _state.value
        if (s.apiKey.isBlank()) {
            _state.update { it.copy(error = "Cole a sua chave da API da Fish Audio primeiro.") }
            return null
        }
        if (s.voiceId.isBlank()) {
            _state.update { it.copy(error = "Cole o código da voz.") }
            return null
        }
        return FishAudioClient(s.apiKey)
    }

    // ---------- Teste rápido ----------

    fun test() {
        val c = client() ?: return
        val s = _state.value
        val text = s.testText.trim()
        if (text.isEmpty() || s.testing || s.running) return
        stop()
        viewModelScope.launch {
            _state.update { it.copy(testing = true, error = null) }
            try {
                val audio = withContext(Dispatchers.IO) { c.tts(text, s.voiceId) }
                val f = File(getApplication<Application>().cacheDir, "teste/fish_teste.mp3")
                withContext(Dispatchers.IO) { f.parentFile?.mkdirs(); f.writeBytes(audio) }
                _state.update { it.copy(testFile = f) }
                play()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) }
            } finally {
                _state.update { it.copy(testing = false) }
            }
        }
    }

    fun play() {
        val f = _state.value.testFile ?: return
        stop()
        runCatching {
            val mp = MediaPlayer()
            mp.setDataSource(f.absolutePath)
            mp.setOnCompletionListener { stop() }
            mp.prepare(); mp.start()
            player = mp
            _state.update { it.copy(playing = true) }
        }.onFailure { e -> _state.update { it.copy(error = "Erro ao tocar: ${e.message}") } }
    }

    fun stop() {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        _state.update { it.copy(playing = false) }
    }

    // ---------- Planilha ----------

    fun loadSheet(uri: Uri) {
        viewModelScope.launch {
            try {
                val ctx = getApplication<Application>()
                val (name, raw) = withContext(Dispatchers.IO) {
                    val n = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    } ?: "planilha.csv"
                    val t = ctx.contentResolver.openInputStream(uri)?.use { String(it.readBytes(), Charsets.UTF_8) }
                        ?: throw IllegalStateException("Não foi possível abrir o arquivo.")
                    n to t
                }
                val lines = SheetParser.parse(raw)
                val packs = lines.map { it.pack }.filter { it.isNotBlank() }.distinct()
                _state.update {
                    it.copy(
                        sheetName = name, lines = lines, packs = packs, selectedPack = ALL,
                        status = "${lines.size} falas carregadas.", error = null,
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(error = e.message ?: "Planilha inválida.") }
            }
        }
    }

    fun setFolder(uri: Uri) {
        val ctx = getApplication<Application>()
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        val name = DocumentsContract.getTreeDocumentId(uri).substringAfterLast(':').ifBlank { "pasta escolhida" }
        prefs.edit().putString(KEY_FOLDER, uri.toString()).putString(KEY_FOLDER_NAME, name).apply()
        _state.update { it.copy(folderUri = uri, folderName = name) }
    }

    // ---------- Geração em lote ----------

    fun startBatch() {
        val c = client() ?: return
        val s = _state.value
        val folder = s.folderUri
        if (s.lines.isEmpty()) { _state.update { it.copy(error = "Escolha a planilha (CSV) primeiro.") }; return }
        if (folder == null) { _state.update { it.copy(error = "Escolha a pasta onde os áudios serão salvos.") }; return }
        if (s.running) return
        stop()
        val todo = s.selectedLines
        batchJob = viewModelScope.launch {
            _state.update {
                it.copy(running = true, total = todo.size, done = 0, skipped = 0, failed = 0, bytesSent = 0, error = null,
                    status = "Verificando o que já foi gerado…")
            }
            try {
                val dir = withContext(Dispatchers.IO) { FolderWriter(getApplication(), folder) }
                val existing = withContext(Dispatchers.IO) { dir.existingNames() }
                for (line in todo) {
                    if (!isActive) break
                    val outName = line.fileName.substringBeforeLast('.') + ".mp3"
                    if (outName in existing) {
                        _state.update { it.copy(skipped = it.skipped + 1) }
                        continue
                    }
                    _state.update { it.copy(current = line.text, status = null) }
                    var ok = false
                    var wait = 5_000L
                    for (attempt in 1..4) {
                        try {
                            val audio = withContext(Dispatchers.IO) { c.tts(line.text, s.voiceId) }
                            withContext(Dispatchers.IO) { dir.write(outName, audio) }
                            existing.add(outName)
                            ok = true
                            break
                        } catch (e: FishAudioClient.FishException) {
                            if (e.stop) throw e
                            _state.update { it.copy(status = e.message) }
                            if (!e.retry || attempt == 4) break
                            delay(wait); wait *= 2
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            _state.update { it.copy(status = "Erro: ${e.message}") }
                            if (attempt == 4) break
                            delay(wait); wait *= 2
                        }
                    }
                    val b = line.text.toByteArray(Charsets.UTF_8).size.toLong()
                    _state.update {
                        if (ok) it.copy(done = it.done + 1, bytesSent = it.bytesSent + b, status = null)
                        else it.copy(failed = it.failed + 1)
                    }
                }
                val f = _state.value
                _state.update {
                    it.copy(status = "Pronto! ${f.done} geradas, ${f.skipped} já existiam" +
                        (if (f.failed > 0) ", ${f.failed} com erro (toque em Gerar de novo para tentar só essas)." else "."))
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(status = "Pausado. Toque em Gerar para continuar de onde parou.") }
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = e.message ?: e.javaClass.simpleName, status = "Parado.") }
            } finally {
                _state.update { it.copy(running = false, current = null) }
            }
        }
    }

    fun pauseBatch() { batchJob?.cancel() }

    override fun onCleared() {
        stop()
        super.onCleared()
    }

    companion object {
        const val ALL = "Todos os pacotes"
        /** Voz "Julie" criada pelo usuário na Fish Audio (pode ser trocada na tela). */
        const val DEFAULT_VOICE = "c4dc8ed13e8e4a0a84c1dc5238792392"
        private const val KEY_API = "api_key"
        private const val KEY_VOICE = "voice_id"
        private const val KEY_FOLDER = "folder_uri"
        private const val KEY_FOLDER_NAME = "folder_name"
    }
}

/** Lê o CSV baixado da planilha "Miruno — falas para narrar" (aba Falas). */
object SheetParser {
    fun parse(raw: String): List<SheetLine> {
        val text = raw.removePrefix("﻿")
        val firstLine = text.lineSequence().firstOrNull().orEmpty()
        val sep = listOf(',', ';', '\t').maxByOrNull { c -> firstLine.count { it == c } } ?: ','
        val rows = readRows(text, sep)
        if (rows.isEmpty()) throw IllegalArgumentException("A planilha está vazia.")
        val header = rows.first().map { it.trim().lowercase() }
        val iFile = header.indexOfFirst { it.startsWith("arquivo") }
        val iPack = header.indexOfFirst { it.startsWith("pacote") }
        val iText = header.indexOfFirst { it.startsWith("texto") }
        if (iFile < 0 || iText < 0) {
            throw IllegalArgumentException(
                "Não achei as colunas \"Arquivo\" e \"Texto para narrar\". Baixe a aba Falas da planilha como CSV."
            )
        }
        return rows.drop(1).mapNotNull { r ->
            val f = r.getOrNull(iFile)?.trim().orEmpty()
            val t = r.getOrNull(iText)?.trim().orEmpty()
            if (f.isEmpty() || t.isEmpty()) null
            else SheetLine(f, if (iPack >= 0) r.getOrNull(iPack)?.trim().orEmpty() else "", t)
        }
    }

    /** CSV com aspas, vírgulas e quebras de linha dentro das células. */
    private fun readRows(text: String, sep: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { cell.append('"'); i++ } else quoted = false
                } else cell.append(ch)
            } else when (ch) {
                '"' -> quoted = true
                sep -> { row.add(cell.toString()); cell.setLength(0) }
                '\r' -> {}
                '\n' -> { row.add(cell.toString()); cell.setLength(0); rows.add(row); row = mutableListOf() }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row.add(cell.toString()); rows.add(row) }
        return rows.filter { r -> r.any { it.isNotBlank() } }
    }
}

/** Grava os MP3 na pasta que o usuário escolheu (Storage Access Framework). */
private class FolderWriter(private val ctx: Context, treeUri: Uri) {
    private val resolver = ctx.contentResolver
    private val dirDoc: Uri = DocumentsContract.buildDocumentUriUsingTree(
        treeUri, DocumentsContract.getTreeDocumentId(treeUri),
    )
    private val children: Uri = DocumentsContract.buildChildDocumentsUriUsingTree(
        treeUri, DocumentsContract.getTreeDocumentId(treeUri),
    )

    fun existingNames(): MutableSet<String> {
        val out = HashSet<String>()
        resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) c.getString(0)?.let(out::add)
        }
        return out
    }

    fun write(name: String, bytes: ByteArray) {
        val doc = DocumentsContract.createDocument(resolver, dirDoc, "audio/mpeg", name)
            ?: throw IllegalStateException("Não foi possível criar $name na pasta.")
        resolver.openOutputStream(doc)?.use { it.write(bytes) }
            ?: throw IllegalStateException("Não foi possível gravar $name.")
    }
}
