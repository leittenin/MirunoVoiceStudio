# Miruno Voice Studio

App Android que gera narrações em português brasileiro, offline, para os vídeos do Miruno.

## Versão atual: 0.2 — motor ZONOS3-Mini

- **Motor de voz:** ZONOS3-Mini (Zyphra), pesos e vozes padrão sob **Apache 2.0** (uso comercial permitido).
  Vozes pt-BR: **Leonor** (feminina) e **Thiago** (masculino).
- **Como roda:** o motor oficial da Zyphra para navegador (WebGPU) roda dentro de um WebView invisível no app.
  Um servidor interno (só em 127.0.0.1) entrega o motor e os arquivos do modelo ao WebView.
- **Modelo:** ~1 GB, baixado uma vez do Hugging Face (`Zyphra/ZONOS3-Mini`, pasta `web/`) e guardado no app.
  Depois disso, funciona sem internet. Nenhum texto sai do aparelho.
- **Montagem:** o GitHub Actions baixa o motor no commit fixo `aaa1a98` de github.com/Zyphra/ZONOS3-Mini,
  monta com `vite build` e coloca em `app/src/main/assets/zonos/engine/` antes de montar o APK.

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
    ├── audio/AudioExporter.kt ← salva em Música/Miruno Voice Studio
    └── ui/                    ← tela e lógica
```

A versão anterior (Kokoro-82M) está guardada na tag `v0.1-kokoro`.
