# Miruno Voice Studio

App Android que gera narrações em português brasileiro, offline, para os vídeos do Miruno.

## Versão atual: 0.3 — Fish Audio (online) + ZONOS3-Mini (offline)

### Motor offline: ZONOS3-Mini

- **Motor de voz:** ZONOS3-Mini (Zyphra), pesos e vozes padrão sob **Apache 2.0** (uso comercial permitido).
  Vozes pt-BR: **Leonor** (feminina) e **Thiago** (masculino).
- **Como roda:** o motor oficial da Zyphra para navegador (WebGPU) roda dentro de um WebView invisível no app.
  Um servidor interno (só em 127.0.0.1) entrega o motor e os arquivos do modelo ao WebView.
- **Modelo:** ~1 GB, baixado uma vez do Hugging Face (`Zyphra/ZONOS3-Mini`, pasta `web/`) e guardado no app.
  Depois disso, funciona sem internet. Nenhum texto sai do aparelho.
- **Montagem:** o GitHub Actions baixa o motor no commit fixo `aaa1a98` de github.com/Zyphra/ZONOS3-Mini,
  monta com `vite build` e coloca em `app/src/main/assets/zonos/engine/` antes de montar o APK.

## Novo na 0.3 — modo Fish Audio (online)

- Cartão **"Fish Audio · online"** no topo da tela: cole a sua **chave da API** (fish.audio › Get Started › Get your API key) e o código ou link da voz (já vem com a voz **Julie**).
- **Testar voz:** gera e toca uma frase.
- **Gerar em lote:** escolha o CSV da aba **Falas** da planilha "Miruno — falas para narrar" e uma pasta. Cada fala vira um MP3 com o nome da coluna **Arquivo** (ex.: `pt-86a5f37db1.mp3`). Dá para escolher o pacote (Grátis, Joguinhos, Plus…).
- Arquivos que já estão na pasta são pulados: dá para **pausar e continuar** sem pagar de novo.
- Mostra o **custo estimado** (US$ 15 por milhão de bytes de texto, preço de dez/2026) e o gasto da rodada.
- A chave fica só no aparelho (preferências privadas do app) e só é enviada para `api.fish.audio`.
- Erros comuns: chave inválida (401), sem créditos (402) e voz não encontrada (404) param o lote; servidor ocupado e excesso de pedidos tentam de novo sozinhos.

## Requisitos do celular

- Android com **WebGPU** no WebView (na prática, Android 12+ com GPU Qualcomm/Arm e WebView atualizado).
  Se o app disser que não há WebGPU, atualize "Android System WebView" e "Chrome" na Play Store.
- ~1,6 GB livres para o primeiro download.

## Limites conhecidos

- O motor web não converte números em palavras: escreva "três", não "3" (vamos tratar isso numa etapa futura).
- Ainda sem controle de velocidade nesta versão.
- O motor precisa do app aberto (tela ligada) durante a geração.

## Estrutura

```
app/src/main/
├── assets/zonos/index.html, miruno.js   ← página que conversa com o motor
├── assets/zonos/engine/                  ← motor ZONOS3 (gerado no GitHub Actions; não fica no git)
├── res/xml/network_security_config.xml   ← libera HTTP só para 127.0.0.1
└── java/com/miruno/voicestudio/
    ├── engine/ModelStore.kt   ← baixa e guarda os arquivos do modelo (cache em disco)
    ├── engine/LocalServer.kt  ← servidor interno 127.0.0.1
    ├── engine/ZonosEngine.kt  ← WebView + ponte com a página
    ├── engine/FishAudioClient.kt ← API da Fish Audio (online)
    ├── audio/AudioExporter.kt ← salva em Música/Miruno Voice Studio
    └── ui/                    ← tela e lógica (FishCard/FishViewModel: modo Fish Audio)
```

A versão anterior (Kokoro-82M) está guardada na tag `v0.1-kokoro`.
