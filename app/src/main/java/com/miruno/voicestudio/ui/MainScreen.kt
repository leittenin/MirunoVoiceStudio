package com.miruno.voicestudio.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.miruno.voicestudio.model.KokoroModel

@Composable
fun MainScreen(vm: MainViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importModel(uri)
    }

    // Mantém a tela ligada enquanto baixa o modelo ou gera áudio.
    val busy = state.isGenerating || state.modelStatus is ModelStatus.Downloading ||
        state.modelStatus is ModelStatus.Importing || state.modelStatus is ModelStatus.Verifying
    val view = LocalView.current
    DisposableEffect(busy) {
        view.keepScreenOn = busy
        onDispose { view.keepScreenOn = false }
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Header()
            state.errorMessage?.let { ErrorCard(it, onDismiss = vm::dismissError) }
            ModelCard(
                state = state,
                onDownload = vm::downloadModel,
                onCancel = vm::cancelModelTask,
                onImport = { importLauncher.launch(arrayOf("*/*")) },
                onDelete = vm::deleteModel,
                onRetryLoad = vm::loadEngine,
            )
            VoiceTestCard(
                state = state,
                onSelectVoice = vm::selectVoice,
                onToggleAll = vm::toggleShowAllVoices,
                onSpeed = vm::setSpeed,
                onText = vm::setText,
                onGenerate = vm::generate,
                onPlay = vm::play,
                onStop = vm::stopPlayback,
                onSave = vm::saveWav,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Header() {
    Column(Modifier.padding(top = 8.dp, bottom = 4.dp)) {
        Text(
            "Miruno Voice Studio",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            "Etapa 1 · teste de narração offline em português",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SectionCard(title: String, step: String, content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = CardDefaults.outlinedCardBorder(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text(
                        step,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            content()
        }
    }
}

@Composable
private fun ModelCard(
    state: UiState,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onImport: () -> Unit,
    onDelete: () -> Unit,
    onRetryLoad: () -> Unit,
) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    SectionCard(title = "Modelo de voz", step = "1") {
        Text(
            "Kokoro-82M · cerca de ${mb(KokoroModel.APPROX_SIZE_BYTES)} · licença Apache 2.0",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        when (val m = state.modelStatus) {
            is ModelStatus.Missing -> {
                val enough = state.freeSpaceBytes >= state.requiredFreeBytes
                Text(
                    "Espaço livre: ${mb(state.freeSpaceBytes)} · necessário: ${mb(state.requiredFreeBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (enough) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                )
                if (state.partialBytes > 0) {
                    Text(
                        "Download parcial: ${mb(state.partialBytes)} já baixados.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(
                    "O download é feito uma única vez. Depois, tudo funciona sem internet e seus textos nunca saem do aparelho.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = onDownload, enabled = enough, modifier = Modifier.fillMaxWidth()) {
                    Text(if (state.partialBytes > 0) "Continuar download" else "Baixar modelo")
                }
                OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
                    Text("Já tenho o arquivo .litertlm")
                }
            }

            is ModelStatus.Downloading -> ProgressBlock("Baixando…", m.done, m.total, onCancel, "Pausar")
            is ModelStatus.Importing -> ProgressBlock("Copiando arquivo…", m.done, m.total, onCancel, "Cancelar")

            is ModelStatus.Verifying -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Conferindo a integridade do arquivo…")
                }
            }

            is ModelStatus.Ready -> {
                val engineText = when (state.engineStatus) {
                    EngineStatus.NotLoaded -> "Baixado · ainda não carregado"
                    EngineStatus.Loading -> "Carregando o modelo na memória…"
                    EngineStatus.Ready -> state.engineInfo ?: "Pronto"
                    EngineStatus.Failed -> "Falha ao carregar"
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.engineStatus == EngineStatus.Loading) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                    }
                    Column {
                        Text("Pronto · ${mb(m.sizeBytes)} no aparelho", fontWeight = FontWeight.Medium)
                        Text(engineText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.engineStatus == EngineStatus.Failed || state.engineStatus == EngineStatus.NotLoaded) {
                        OutlinedButton(onClick = onRetryLoad) { Text("Carregar de novo") }
                    }
                    TextButton(onClick = { confirmDelete = true }) { Text("Remover modelo") }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Remover o modelo?") },
            text = { Text("O arquivo de ${mb(KokoroModel.APPROX_SIZE_BYTES)} será apagado. Para usar de novo, será preciso baixar outra vez.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Remover") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") }
            },
        )
    }
}

@Composable
private fun ProgressBlock(label: String, done: Long, total: Long, onCancel: () -> Unit, cancelText: String) {
    val fraction = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
    Text("$label ${(fraction * 100).toInt()}% · ${mb(done)} de ${mb(total)}")
    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
    Text(
        "Mantenha o app aberto. Se parar, o download continua de onde ficou.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedButton(onClick = onCancel) { Text(cancelText) }
}

@Composable
private fun VoiceTestCard(
    state: UiState,
    onSelectVoice: (String) -> Unit,
    onToggleAll: () -> Unit,
    onSpeed: (Float) -> Unit,
    onText: (String) -> Unit,
    onGenerate: () -> Unit,
    onPlay: () -> Unit,
    onStop: () -> Unit,
    onSave: () -> Unit,
) {
    val ready = state.engineStatus == EngineStatus.Ready
    SectionCard(title = "Teste de narração", step = "2") {
        if (!ready && state.engineStatus != EngineStatus.Loading) {
            Text(
                "Baixe o modelo acima para liberar o teste.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@SectionCard
        }

        // Vozes
        Text("Voz", style = MaterialTheme.typography.labelLarge)
        val visible = if (state.showAllVoices) state.voices else state.voices.filter { it.isPtBr }
        Column {
            visible.forEach { v ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(
                            selected = v.id == state.selectedVoiceId,
                            enabled = ready && !state.isGenerating,
                            role = Role.RadioButton,
                            onClick = { onSelectVoice(v.id) },
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = v.id == state.selectedVoiceId, onClick = null, enabled = ready && !state.isGenerating)
                    Spacer(Modifier.width(8.dp))
                    Text(v.label, modifier = Modifier.weight(1f))
                    LocaleBadge(if (v.isPtBr) "pt-BR" else v.locale, highlight = v.isPtBr)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Mostrar vozes de outros idiomas",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = state.showAllVoices, onCheckedChange = { onToggleAll() })
        }

        // Velocidade
        Text("Velocidade: ${fmt1(state.speed.toDouble())}x", style = MaterialTheme.typography.labelLarge)
        Slider(
            value = state.speed,
            onValueChange = onSpeed,
            valueRange = 0.5f..2.0f,
            steps = 14,
            enabled = ready && !state.isGenerating,
        )

        // Texto
        OutlinedTextField(
            value = state.text,
            onValueChange = onText,
            label = { Text("Texto para narrar") },
            minLines = 3,
            maxLines = 8,
            enabled = !state.isGenerating,
            modifier = Modifier.fillMaxWidth(),
        )

        Button(
            onClick = onGenerate,
            enabled = ready && !state.isGenerating,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (state.isGenerating) {
                CircularProgressIndicator(
                    Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.width(10.dp))
                Text(state.generatingLabel.ifEmpty { "Gerando…" })
            } else {
                Text("Gerar áudio")
            }
        }

        state.lastAudio?.let { audio ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "${fmt1(audio.audioSeconds)} s de áudio gerados em ${fmt1(audio.generationMs / 1000.0)} s",
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "Voz ${audio.voiceId} · ${fmt1(audio.speed.toDouble())}x · WAV 24 kHz mono",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.isPlaying) {
                            OutlinedButton(onClick = onStop) { Text("Parar") }
                        } else {
                            OutlinedButton(onClick = onPlay) { Text("Ouvir") }
                        }
                        Button(onClick = onSave) { Text("Salvar WAV") }
                    }
                }
            }
        }
    }
}

@Composable
private fun LocaleBadge(text: String, highlight: Boolean) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (highlight) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = if (highlight) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ErrorCard(text: String, onDismiss: () -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f))
            TextButton(onClick = onDismiss) { Text("Ok") }
        }
    }
}

private fun mb(bytes: Long): String = "${bytes / 1_000_000} MB"
