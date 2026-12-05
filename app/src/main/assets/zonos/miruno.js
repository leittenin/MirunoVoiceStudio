// Ponte entre o app (Kotlin) e o motor ZONOS3-Mini que roda no navegador (WebGPU).
// O motor (engine/engine.js, worker.js, codec-worker.js) é o build oficial de
// github.com/Zyphra/ZONOS3-Mini/servers/web, montado automaticamente no GitHub Actions.
//
// API usada (conferida em servers/web/src/client.ts e docs/api.md):
//   engine.init(progress, { base, cache })  → carrega o modelo
//   localFetch('/v2/generate', { method: 'POST', body: JSON })  → { text, language, speaker_embedding_id,
//                                                                   stream: false, format: 'wav' } → WAV 16 bits 44,1 kHz

const bridge = window.MirunoBridge;

function send(type, data = {}) {
  try {
    bridge.onEvent(JSON.stringify({ type, ...data }));
  } catch (e) {
    console.error('bridge', e);
  }
}

function errText(e) {
  return String((e && e.message) || e);
}

let enginePromise = null;
async function loadEngineModule() {
  enginePromise ??= import('./engine/engine.js');
  return enginePromise;
}

async function checkGpu() {
  if (!('gpu' in navigator) || !navigator.gpu) {
    return { ok: false, reason: 'O navegador interno deste aparelho não tem WebGPU.' };
  }
  try {
    const adapter = await navigator.gpu.requestAdapter({ powerPreference: 'high-performance' });
    if (!adapter) return { ok: false, reason: 'O WebGPU não encontrou uma placa de vídeo compatível.' };
    return { ok: true };
  } catch (e) {
    return { ok: false, reason: 'Erro ao iniciar o WebGPU: ' + errText(e) };
  }
}

function toBase64(bytes) {
  let bin = '';
  const CHUNK = 0x8000;
  for (let i = 0; i < bytes.length; i += CHUNK) {
    bin += String.fromCharCode.apply(null, bytes.subarray(i, i + CHUNK));
  }
  return btoa(bin);
}

window.miruno = {
  async init(modelsBase) {
    const gpu = await checkGpu();
    send('gpu', gpu);
    if (!gpu.ok) return;
    try {
      const { engine } = await loadEngineModule();
      let last = 0;
      await engine.init((p) => {
        const now = Date.now();
        if (now - last < 250) return;
        last = now;
        send('progress', { loaded: p.loaded || 0, total: p.total || 0, fetched: p.fetched || 0 });
      }, { base: modelsBase, cache: false });
      send('ready');
    } catch (e) {
      send('error', { stage: 'init', message: errText(e) });
    }
  },

  async generate(id, text, voiceId, language) {
    try {
      const { localFetch } = await loadEngineModule();
      const res = await localFetch('/v2/generate', {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({
          text,
          language,
          speaker_embedding_id: voiceId,
          stream: false,
          format: 'wav',
        }),
      });
      if (!res.ok) {
        throw new Error('HTTP ' + res.status + ': ' + (await res.text()).slice(0, 300));
      }
      const bytes = new Uint8Array(await res.arrayBuffer());
      send('audio', { id, wav: toBase64(bytes) });
    } catch (e) {
      send('error', { stage: 'generate', id, message: errText(e) });
    }
  },
};

window.addEventListener('error', (ev) => send('error', { stage: 'page', message: String(ev.message) }));
window.addEventListener('unhandledrejection', (ev) => send('error', { stage: 'page', message: errText(ev.reason) }));

send('pageLoaded');
