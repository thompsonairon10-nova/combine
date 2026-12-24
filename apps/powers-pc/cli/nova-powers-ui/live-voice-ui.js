// Nova Powers live voice (local quota-free loop).
const btn = document.getElementById('liveVoiceBtn');
const statusEl = document.getElementById('liveVoiceStatus');
let liveOn = false;

function setStatus(t) { if (statusEl) statusEl.textContent = t; }

async function refreshLive() {
  try {
    const r = await fetch('/api/local-live/status');
    const d = await r.json().catch(() => ({}));
    liveOn = !!d.running;
    if (btn) btn.textContent = liveOn ? 'Stop Live Voice' : 'Live Voice';
    return d;
  } catch { return {}; }
}

if (btn) {
  btn.addEventListener('click', async () => {
    try {
      btn.disabled = true;
      if (liveOn) {
        const r = await fetch('/api/local-live/stop', { method: 'POST' });
        const d = await r.json().catch(() => ({}));
        if (!r.ok) throw new Error(d.error || ('HTTP ' + r.status));
        setStatus('Local live voice stopped.');
      } else {
        setStatus('Starting local live voice… talk to your mic.');
        const r = await fetch('/api/local-live/start', { method: 'POST' });
        const d = await r.json().catch(() => ({}));
        if (!r.ok) throw new Error(d.error || ('HTTP ' + r.status));
        setStatus(d.already ? 'Local live voice is already up.' : ('Local live voice starting (pid ' + (d.pid || '?') + ') — talk to your Mac mic.'));
      }
      await refreshLive();
    } catch (e) {
      setStatus('Live voice unavailable: ' + String(e?.message || e).slice(0, 200));
    } finally {
      btn.disabled = false;
    }
  });
  refreshLive();
}

const speakBtn = document.getElementById('speakBtn');
if (speakBtn) {
  speakBtn.addEventListener('click', async () => {
    try {
      speakBtn.disabled = true;
      setStatus('Speaking with the local voice…');
      const res = await fetch('/api/local-tts', {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ text: 'Hi, this is Sister speaking live from Nova Powers. Voice is enabled on your Mac now. You can hear me.' }),
      });
      const d = await res.json().catch(() => ({}));
      if (!res.ok) throw new Error(d.error || ('HTTP ' + res.status));
      speakBtn.disabled = false;
      setStatus('Played local voice on this Mac.');
    } catch (e) {
      speakBtn.disabled = false;
      setStatus('Voice unavailable: ' + String(e?.message || e).slice(0, 200));
    }
  });
}

// OpenCode-style sidebar actions (delegate to existing controls/functions)
const ocNew = document.getElementById('ocNewChat');
if (ocNew) ocNew.addEventListener('click', () => { if (typeof window.newSession === 'function') window.newSession(); });
const ocLive = document.getElementById('ocLiveNav');
if (ocLive) ocLive.addEventListener('click', () => document.getElementById('liveVoiceBtn')?.click());
const ocSpeak = document.getElementById('ocSpeakNav');
if (ocSpeak) ocSpeak.addEventListener('click', () => document.getElementById('speakBtn')?.click());

// Gemini Live bridge (Mac mic/speakers; manual start/stop only — the
// watchdog never auto-starts it, owner order 2026-12-14).
const geminiBtn = document.getElementById('geminiLiveBtn');
let geminiOn = false;
async function geminiRefresh() {
  try {
    const r = await fetch('/api/gemini-live/status');
    const d = await r.json().catch(() => ({}));
    geminiOn = !!d.running;
    if (geminiBtn) geminiBtn.textContent = geminiOn ? 'Stop Gemini Live' : 'Gemini Live';
    return d;
  } catch { return {}; }
}
if (geminiBtn) {
  geminiBtn.addEventListener('click', async () => {
    try {
      geminiBtn.disabled = true;
      if (geminiOn) {
        const r = await fetch('/api/gemini-live/stop', { method: 'POST' });
        const d = await r.json().catch(() => ({}));
        if (!r.ok) throw new Error(d.error || ('HTTP ' + r.status));
        setStatus('Gemini Live stopped.');
      } else {
        setStatus('Starting Gemini Live on this Mac… talk to your mic.');
        const r = await fetch('/api/gemini-live/start', { method: 'POST' });
        const d = await r.json().catch(() => ({}));
        if (!r.ok) throw new Error(d.error || ('HTTP ' + r.status));
        setStatus('Gemini Live starting (pid ' + (d.pid || '?') + ') — talk to your Mac mic.');
      }
      await geminiRefresh();
    } catch (e) {
      setStatus('Gemini Live: ' + String(e?.message || e).slice(0, 200));
    } finally {
      geminiBtn.disabled = false;
    }
  });
  geminiRefresh();
}
const ocGemini = document.getElementById('ocGeminiNav');
if (ocGemini) ocGemini.addEventListener('click', () => geminiBtn?.click());
