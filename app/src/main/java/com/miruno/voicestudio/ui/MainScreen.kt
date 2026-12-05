package com.miruno.voicestudio.ui

import android.view.ViewGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.miruno.voicestudio.engine.ModelStore
import com.miruno.voicestudio.engine.ZonosEngine

@Composable
fun MainScreen(vm: MainViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val fish: FishViewModel = viewModel()
    val snackbar = remember { SnackbarHostState() }

    // Mantém a tela ligada enquanto baixa/carrega o modelo ou gera áudio.
    val busy = state.isGenerating || state.engine is EngineState.Loading || state.engine is EngineState.CheckingGpu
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
        Box(Modifier.fillMaxSize().padding(padding)) {
            // O motor de voz (WebView) precisa estar "na tela" para não ser pausado; fica com 1 dp, invisível.
            key(vm.engine) { EngineHost(vm.engine) }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Header()
                state.errorMessage?.let { ErrorCard(it, onDismiss = vm::dismissError) }
                FishCard(fish)
                ModelCard(
                    state = state,
                    onStart = vm::startEngine,
                    onRetry = vm::retryEngine,
                    onDelete = vm::deleteModel,
                )
                VoiceTestCard(
                    state = state,
                    onSelectVoice = vm::selectVoice,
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
}

@Composable
private fun EngineHost(engine: ZonosEngine) {
    AndroidView(
        factory = {
            engine.webView().also { (it.parent as? ViewGroup)?.removeView(it) }
        },
        modifier = Modifier.size(1.dp),
    )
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
            "Narrações do Miruno · Fish Audio (online) ou ZONOS3-Mini (offline)",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun SectionCard(title: String, step: String, content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = CardDefaults.outlinedCardBorder(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primaryContainer) {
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
    onStart: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    SectionCard(title = "Modelo de voz", step = "1") {
        Text(
            "ZONOS3-Mini (Zyphra) · licença Apache 2.0 · uso comercial permitido",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        when (val e = state.engine) {
            EngineState.Idle -> {
                val enough = state.freeSpaceBytes >= ModelStore.REQUIRED_FREE_BYTES
                Text(
                    "Download único de cerca de ${mb(ModelStore.APPROX_SIZE_BYTES)}. " +
                        "Espaço livre: ${mb(state.freeSpaceBytes)}.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (enough) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                )
                Text(
                    "Depois do download, tudo funciona sem internet e seus textos nunca saem do aparelho. Use o Wi‑Fi.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = onStart, enabled = enough, modifier = Modifier.fillMaxWidth()) {
                    Text("Baixar e preparar a voz")
                }
            }

            EngineState.CheckingGpu -> Busy("Iniciando o motor de voz…")

            is EngineState.Loading -> {
                val fraction = if (e.total > 0) (e.loaded.toFloat() / e.total).coerceIn(0f, 1f) else 0f
                val label = if (e.firstTime) "Baixando o modelo…" else "Carregando o modelo…"
                Text(
                    if (e.total > 0) "$label ${(fraction * 100).toInt()}% · ${mb(e.loaded)} de ${mb(e.total)}" else label
                )
                if (e.total > 0) {
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                if (e.firstTime) {
                    Text(
                        "Mantenha o app aberto. Se a internet cair, o que já foi baixado fica guardado.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            EngineState.Ready -> {
                Text("Pronto · ${mb(state.modelSizeBytes)} no aparelho · funciona offline", fontWeight = FontWeight.Medium)
                TextButton(onClick = { confirmDelete = true }) { Text("Remover modelo") }
            }

            is EngineState.NoGpu -> {
                Text(e.reason, color = MaterialTheme.colorScheme.error)
                Text(
                    "Atualize o app \"Android System WebView\" e o Chrome pela Play Store e tente de novo. " +
                        "Se continuar, me envie o modelo do celular.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = onRetry) { Text("Tentar de novo") }
            }

            is EngineState.Failed -> {
                Text(e.message, color = MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onRetry) { Text("Tentar de novo") }
                    if (state.modelReady) TextButton(onClick = { confirmDelete = true }) { Text("Remover modelo") }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Remover o modelo?") },
            text = { Text("Os arquivos do modelo serão apagados. Para usar de novo, será preciso baixar outra vez.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Remover") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun Busy(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Text(text)
    }
}

@Composable
private fun VoiceTestCard(
    state: UiState,
    onSelectVoice: (String) -> Unit,
    onText: (String) -> Unit,
    onGenerate: () -> Unit,
    onPlay: () -> Unit,
    onStop: () -> Unit,
    onSave: () -> Unit,
) {
    val ready = state.engine == EngineState.Ready
    SectionCard(title = "Teste de narração", step = "2") {
        if (!ready) {
            Text(
                "Prepare o modelo acima para liberar o teste.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@SectionCard
        }

        Text("Voz", style = MaterialTheme.typography.labelLarge)
        Column {
            PT_BR_VOICES.forEach { v ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(
                            selected = v.id == state.selectedVoiceId,
                            enabled = !state.isGenerating,
                            role = Role.RadioButton,
                            onClick = { onSelectVoice(v.id) },
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = v.id == state.selectedVoiceId, onClick = null, enabled = !state.isGenerating)
                    Spacer(Modifier.width(8.dp))
                    Text("${v.name} · ${v.description}", modifier = Modifier.weight(1f))
                    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primaryContainer) {
                        Text(
                            "pt-BR",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
        }

        OutlinedTextField(
            value = state.text,
            onValueChange = onText,
            label = { Text("Texto para narrar") },
            supportingText = { Text("Dica: escreva números por extenso (\"três\", não \"3\").") },
            minLines = 3,
            maxLines = 8,
            enabled = !state.isGenerating,
            modifier = Modifier.fillMaxWidth(),
        )

        Button(onClick = onGenerate, enabled = !state.isGenerating, modifier = Modifier.fillMaxWidth()) {
            if (state.isGenerating) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                Spacer(Modifier.width(10.dp))
                Text("Gerando narração…")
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
                        "Voz ${audio.voiceName} · WAV 44,1 kHz mono",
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
private fun ErrorCard(text: String, onDismiss: () -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f))
            TextButton(onClick = onDismiss) { Text("Ok") }
        }
    }
}
