// Nova Powers live voice (ElevenLabs Agents).
// The API key stays server-side; the browser only receives a short-lived signed URL.
const btn = document.getElementById('liveVoiceBtn');
const statusEl = document.getElementById('liveVoiceStatus');
let conversation = null;

function setStatus(t) { if (statusEl) statusEl.textContent = t; }

if (btn) {
  btn.addEventListener('click', async () => {
    try {
      if (conversation) {
        await conversation.endSession();
        conversation = null;
        btn.textContent = 'Live Voice';
        setStatus('');
        return;
      }
      const client = window.ElevenLabsClient;
      if (!client?.Conversation) throw new Error('ElevenLabs client failed to load');
      btn.disabled = true;
      setStatus('Connecting…');
      const res = await fetch('/api/elevenlabs/live-voice/session');
      const data = await res.json().catch(() => ({}));
      if (!res.ok) throw new Error(data.error || ('HTTP ' + res.status));
      conversation = await client.Conversation.startSession({
        signedUrl: data.signedUrl,
        onStatusChange: (s) => setStatus(s.status === 'connected' ? 'Live — speak now' : ('Status: ' + s.status)),
        onMessage: (m) => setStatus(m.source === 'ai'
          ? 'Nova (live): ' + String(m.message || '').slice(0, 120)
          : 'You: ' + String(m.message || '').slice(0, 120)),
        onError: (e) => setStatus('Live voice error: ' + String(e?.message || e).slice(0, 200)),
        onDisconnect: () => {
          conversation = null;
          btn.disabled = false;
          btn.textContent = 'Live Voice';
          setStatus('');
        },
      });
      btn.disabled = false;
      btn.textContent = 'Stop Live Voice';
    } catch (e) {
      btn.disabled = false;
      conversation = null;
      btn.textContent = 'Live Voice';
      setStatus('Live voice unavailable: ' + String(e?.message || e).slice(0, 200));
    }
  });
}

const speakBtn = document.getElementById('speakBtn');
let speakAudio = null;
if (speakBtn) {
  speakBtn.addEventListener('click', async () => {
    try {
      if (speakAudio && !speakAudio.paused) {
        speakAudio.pause();
        speakAudio = null;
        speakBtn.textContent = 'Play Voice';
        setStatus('');
        return;
      }
      speakBtn.disabled = true;
      setStatus('Generating voice…');
      const res = await fetch('/api/elevenlabs/tts', {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ text: 'Hi, this is Sister speaking live from Nova Powers. Voice is enabled on your Mac now. You can hear me.' }),
      });
      if (!res.ok) {
        const d = await res.json().catch(() => ({}));
        throw new Error(d.error || ('HTTP ' + res.status));
      }
      const blob = await res.blob();
      speakAudio = new Audio(URL.createObjectURL(blob));
      speakAudio.onended = () => {
        speakBtn.disabled = false;
        speakBtn.textContent = 'Play Voice';
        setStatus('');
      };
      await speakAudio.play();
      speakBtn.disabled = false;
      speakBtn.textContent = 'Stop Voice';
      setStatus('Playing voice on this Mac…');
    } catch (e) {
      speakBtn.disabled = false;
      speakBtn.textContent = 'Play Voice';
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
