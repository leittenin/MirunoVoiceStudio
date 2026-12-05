# Miruno Voice Studio — Etapa 1

Objetivo desta etapa: baixar o modelo Kokoro-82M uma vez e gerar **um** áudio de teste em português brasileiro, 100% offline.

## O que foi verificado antes de escrever o código

- **API**: todas as classes e métodos foram copiados do exemplo oficial do Google
  (`google-ai-edge/mediapipe-samples/examples/text_to_speech/android`), não inventados:
  `TextToSpeech.create`, `TextToSpeechOptions(baseOptions, defaultVoiceId, speakingRate, targetBucket, cacheDirectory)`,
  `listVoices()`, `synthesize(text, SynthesisOptions(voiceId))`, `close()`.
- **Versões**: `com.google.mediapipe:tasks-audio:1.3.0`, AGP 8.13.2, Kotlin 2.2.20, Gradle 8.14.3, minSdk 28 (Android 9), compileSdk 36. São as mesmas do exemplo oficial.
- **Português**: o Kokoro-82M LiteRT tem 3 vozes pt-BR: `pf_dora` (feminina), `pm_alex` e `pm_santa` (masculinas). A conversão de texto em fonemas já vem dentro do modelo (sem internet).
- **Arquivo do modelo**: `kokoro_int8_fp16.litertlm` (versão para CPU, ~295 MB, Apache 2.0), fixado no mesmo commit e SHA-256 usados pelo Google. O app confere o SHA-256 antes de usar.
- **Aparelho**: precisa de processador ARM 64 bits (arm64-v8a), que é o caso de quase todo celular atual. **Emulador x86 do Android Studio não serve.** Teste em um celular de verdade.

## Como abrir e rodar

1. Instale o **Android Studio** (versão recente, com suporte a AGP 8.13).
2. Descompacte o ZIP e, no Android Studio, use **File > Open** e escolha a pasta `MirunoVoiceStudio`.
3. Espere o Gradle sincronizar (baixa as bibliotecas; precisa de internet só no computador).
4. No celular: ative **Opções do desenvolvedor > Depuração USB** e conecte no computador.
5. Clique em **Run ▶** (app `app`).
6. No app: toque em **Baixar modelo** (≈295 MB, de preferência no Wi‑Fi). Depois que carregar, escolha a voz, toque em **Gerar áudio** e ouça.
7. **Salvar WAV** grava em `Música/Miruno Voice Studio` (Android 10+).

Alternativa ao download pelo app: baixe `kokoro_int8_fp16.litertlm` em
https://huggingface.co/litert-community/Kokoro-82M (aba Files), copie para o celular e use **Já tenho o arquivo .litertlm**.
Mantenha o nome original do arquivo.

## Arquivos do projeto

```
MirunoVoiceStudio/
├── settings.gradle.kts, build.gradle.kts, gradle.properties
├── gradle/libs.versions.toml          ← versões das bibliotecas
├── gradle/wrapper/                    ← Gradle 8.14.3
└── app/
    ├── build.gradle.kts               ← dependência MediaPipe tasks-audio 1.3.0
    └── src/main/
        ├── AndroidManifest.xml        ← só permissão de INTERNET (para baixar o modelo)
        ├── res/                       ← nome, tema claro/escuro, ícone
        └── java/com/miruno/voicestudio/
            ├── MainActivity.kt
            ├── model/ModelManager.kt  ← baixa (com retomada), importa, confere SHA-256, apaga
            ├── tts/KokoroEngine.kt    ← carrega o Kokoro e gera a fala (thread própria)
            ├── audio/WavWriter.kt     ← grava WAV 16 bits 24 kHz mono
            ├── audio/AudioPlayer.kt   ← toca no alto-falante
            ├── audio/AudioExporter.kt ← salva em Música/Miruno Voice Studio
            └── ui/                    ← tela (Compose), lógica da tela e tema
```

## Limites conhecidos desta etapa

- O download roda com o app aberto (a tela fica ligada sozinha). Se fechar, ele **continua de onde parou** na próxima vez. Download em segundo plano entra na etapa de lote.
- Mudar a velocidade recarrega o modelo (alguns segundos): é assim que o MediaPipe funciona — a velocidade é definida ao criar o motor.
- Usa só CPU por enquanto. A versão GPU do modelo pode ser testada depois, se a CPU ficar lenta.

## Se der erro, me mande

- A mensagem exata do Android Studio (aba **Build**) ou do app.
- Modelo do celular e versão do Android.
- Para erros no app: aba **Logcat**, filtrando por `com.miruno.voicestudio`.
