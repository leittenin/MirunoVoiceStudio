package com.miruno.voicestudio.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.miruno.voicestudio.engine.FishAudioClient
import java.util.Locale

private fun usd(v: Double): String = "US$ " + String.format(Locale.forLanguageTag("pt-BR"), "%.2f", v)

@Composable
fun FishCard(vm: FishViewModel) {
    val s by vm.state.collectAsStateWithLifecycle()
    var showKey by rememberSaveable { mutableStateOf(false) }

    // Mantém a tela ligada durante a geração em lote.
    val view = LocalView.current
    DisposableEffect(s.running) {
        if (s.running) view.keepScreenOn = true
        onDispose { if (s.running) view.keepScreenOn = false }
    }

    val pickSheet = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::loadSheet)
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(vm::setFolder)
    }

    SectionCard(title = "Fish Audio · online", step = "★") {
        Text(
            "Gera as falas com a sua voz da Fish Audio, usando a sua chave da API. " +
                "Precisa de internet. A chave fica guardada só neste aparelho.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        s.error?.let {
            Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp)) {
                Row(Modifier.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(it, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f))
                    TextButton(onClick = vm::dismissError) { Text("Ok") }
                }
            }
        }

        // 1. Chave e voz
        OutlinedTextField(
            value = s.apiKey,
            onValueChange = vm::setApiKey,
            label = { Text("Chave da API da Fish Audio") },
            singleLine = true,
            enabled = !s.running,
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = { TextButton(onClick = { showKey = !showKey }) { Text(if (showKey) "Ocultar" else "Ver") } },
            supportingText = { Text("fish.audio › Get Started › Get your API key") },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = s.voiceId,
            onValueChange = vm::setVoiceId,
            label = { Text("Código ou link da voz") },
            singleLine = true,
            enabled = !s.running,
            supportingText = { Text("Já vem com a sua voz Julie. Para trocar, cole o link da voz.") },
            modifier = Modifier.fillMaxWidth(),
        )

        // 2. Teste rápido
        OutlinedTextField(
            value = s.testText,
            onValueChange = vm::setTestText,
            label = { Text("Frase de teste") },
            enabled = !s.running && !s.testing,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = vm::test, enabled = !s.running && !s.testing) {
                if (s.testing) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (s.testing) "Gerando…" else "Testar voz")
            }
            if (s.testFile != null) {
                if (s.playing) OutlinedButton(onClick = vm::stop) { Text("Parar") }
                else OutlinedButton(onClick = vm::play) { Text("Ouvir de novo") }
            }
        }

        HorizontalDivider()

        // 3. Lote a partir da planilha
        Text("Gerar em lote", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(
            "Baixe a aba \"Falas\" da planilha do Miruno como CSV e escolha o arquivo aqui. " +
                "Cada áudio é salvo com o nome da coluna Arquivo (em MP3). Os que já existem na pasta são pulados, " +
                "então dá para pausar e continuar depois.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { pickSheet.launch(arrayOf("*/*")) }, enabled = !s.running) {
                Text(if (s.sheetName == null) "Escolher planilha" else "Trocar planilha")
            }
            OutlinedButton(onClick = { pickFolder.launch(null) }, enabled = !s.running) {
                Text(if (s.folderUri == null) "Escolher pasta" else "Trocar pasta")
            }
        }
        s.sheetName?.let { Text("Planilha: $it · ${s.lines.size} falas", style = MaterialTheme.typography.bodySmall) }
        s.folderName?.let { Text("Pasta: $it", style = MaterialTheme.typography.bodySmall) }

        if (s.packs.isNotEmpty()) {
            Text("Quais falas gerar", style = MaterialTheme.typography.labelLarge)
            Column {
                (listOf(FishViewModel.ALL) + s.packs).forEach { p ->
                    val count = if (p == FishViewModel.ALL) s.lines.size else s.lines.count { it.pack == p }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected = p == s.selectedPack, enabled = !s.running, role = Role.RadioButton) {
                                vm.selectPack(p)
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = p == s.selectedPack, onClick = null, enabled = !s.running)
                        Spacer(Modifier.width(8.dp))
                        Text("$p · $count falas")
                    }
                }
            }
            Text(
                "Custo estimado na API: ${usd(FishAudioClient.costUsd(s.selectedBytes))} " +
                    "(${s.selectedLines.size} falas, ${s.selectedBytes / 1000} mil bytes de texto). " +
                    "Falas que já estão na pasta não são cobradas de novo.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (s.running) {
            val processed = s.done + s.skipped + s.failed
            val fraction = if (s.total > 0) processed.toFloat() / s.total else 0f
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            Text("$processed de ${s.total} · ${s.done} geradas · ${s.skipped} já existiam · ${s.failed} com erro")
            s.current?.let {
                Text("\"${it.take(90)}\"", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Mantenha o app aberto e a internet ligada.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = vm::pauseBatch, modifier = Modifier.fillMaxWidth()) { Text("Pausar") }
        } else {
            Button(
                onClick = vm::startBatch,
                enabled = s.lines.isNotEmpty() && s.folderUri != null && !s.testing,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Gerar ${s.selectedLines.size} falas") }
        }
        s.status?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium) }
        if (s.done > 0) {
            Text("Gasto nesta rodada: ${usd(FishAudioClient.costUsd(s.bytesSent))}", style = MaterialTheme.typography.bodySmall)
        }
    }
}
