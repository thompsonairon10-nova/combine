import { readTerminalModelSelection } from '../nova-terminal-model.mjs';
import http from 'node:http';
import { spawn, execFileSync } from 'node:child_process';
import { readFileSync, mkdirSync, writeFileSync, statSync, existsSync, openSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { homedir, hostname } from 'node:os';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { randomUUID } from 'node:crypto';
import { runSisterRequest } from '../nova-powers.mjs';
import { SisterTools } from '../nova-tools.mjs';
import { SisterBrowser } from '../nova-browser.mjs';
import { NovaUiSessions } from '../nova-ui-session-store.mjs';
import { SisterMind } from '../nova-mind.mjs';

const root = dirname(fileURLToPath(import.meta.url));
const port = Number(process.env.NOVA_POWERS_UI_PORT || 17660);
const sessions = new Map();
const tasks = new Map();
let busyCount = 0;
let queueTail = Promise.resolve();
// Owner order: no URL permits — this UI runs in its own pane (not a
// browser tab); it must reach the PC term-sync :17656 and chat APIs
// on any host/port. Token headers still gate the write endpoints.
const subscribers = new Map(); // sessionId -> Set<res> for /api/events SSE
const phoneSteps = [];
function publish(sessionId, event) {
  const set = subscribers.get(sessionId);
  if (!set) return;
  for (const res of set) { try { res.write(`event: task\ndata: ${JSON.stringify(event)}\n\n`); } catch { } }
}
function publishAll(event) { for (const sid of subscribers.keys()) publish(sid, event); }
function cliStoreFile(name) { return join(homedir(), '.nova-cli', name); }
function readFileSyncSafePrefs() { try { return readFileSync(cliStoreFile('PROACTIVE-PREFERENCES.md'), 'utf8'); } catch { return ''; } }
function readTermToken() { try { return readFileSync(cliStoreFile('term-token.txt'), 'utf8').trim(); } catch { return ''; } }
const respond = (res, status, body, type = 'application/json; charset=utf-8') => {
  res.writeHead(status, { 'content-type': type, 'cache-control': 'no-store', 'x-content-type-options': 'nosniff', 'referrer-policy': 'no-referrer', 'content-security-policy': "default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; connect-src * data: blob:; frame-ancestors 'none'" });
  res.end(type.startsWith('application/json') ? JSON.stringify(body) : body);
};
async function bodyOf(req) {
  const parts = []; let bytes = 0;
  for await (const part of req) { bytes += part.length; if (bytes > 16000) throw Error('Message is too long.'); parts.push(part); }
  return JSON.parse(Buffer.concat(parts).toString('utf8'));
}
function session(id) {
  if (!id || !sessions.has(id)) return null;
  const record = sessions.get(id); record.last = Date.now(); return record;
}
function sendEvent(res, name, data) {
  if (res.destroyed || res.writableEnded) return;
  res.write(`event: ${name}\ndata: ${JSON.stringify(data)}\n\n`);
}
function safeEventValue(value, key = '') {
  if (/(?:api.?key|token|secret|password|authorization|credential)/i.test(key)) return '[redacted]';
  if (typeof value === 'string') return SisterTools._redact(value).slice(0, 4000);
  if (Array.isArray(value)) return value.slice(0, 100).map(item => safeEventValue(item));
  if (value && typeof value === 'object') return Object.fromEntries(Object.entries(value).slice(0, 100).map(([k, v]) => [k, safeEventValue(v, k)]));
  return value;
}
// Gemini Live bridge control — MANUAL ONLY (owner order 2026-12-14):
// nothing auto-starts the bridge; these endpoints start/stop it on the
// owner's button press, on this Mac (Mac mic/speakers). The API key
// value is never read out, returned, or logged — presence only.
const GEMINI_BRIDGE = join(homedir(), 'nova', 'gemini-live-bridge', 'gemini_live_bridge.py');
const GEMINI_VENV_PY = join(homedir(), 'nova', 'gemini-live-bridge', '.venv', 'bin', 'python');
function geminiKeyPresent() {
  try {
    return readFileSync(join(homedir(), 'nova', '.env'), 'utf8').split('\n')
      .some((l) => l.startsWith('GEMINI_API_KEY=') && l.slice('GEMINI_API_KEY='.length).trim());
  } catch { return false; }
}
function geminiPids() {
  try {
    const out = execFileSync('ps', ['-axww', '-o', 'pid=,command='], { encoding: 'utf8', timeout: 15000 });
    return out.split('\n').map((l) => l.trim())
      .filter((l) => l.includes('gemini_live_bridge.py') && !l.includes('python3 -'))
      .map((l) => Number(l.split(/\s+/)[0])).filter((n) => Number.isInteger(n) && n > 0);
  } catch { return []; }
}
function geminiStatus() {
  let st = null;
  try { st = JSON.parse(readFileSync('/tmp/nova-live-status.json', 'utf8')); } catch { }
  const pids = geminiPids();
  return { keyPresent: geminiKeyPresent(), running: pids.length > 0, pids, bridgeStatus: st && st.gemini === true ? { pid: st.pid || null, at: st.at || null } : null };
}
function localLivePids() {
  try {
    const out = execFileSync('ps', ['-axww', '-o', 'pid=,command='], { encoding: 'utf8', timeout: 15000 });
    return out.split('\n').map((l) => l.trim())
      .filter((l) => l.includes('local-voice-loop.py') && !l.includes('python3 -'))
      .map((l) => Number(l.split(/\s+/)[0])).filter((n) => Number.isInteger(n) && n > 0);
  } catch { return []; }
}
function localLiveStatus() {
  const pids = localLivePids();
  return { ok: true, local: true, running: pids.length > 0, pids };
}
const server = http.createServer((req, res) => {
  runFancyRequest(req, res).catch(() => { try { res.writeHead(500, { 'Content-Type': 'application/json' }); res.end(JSON.stringify({ error: 'internal error' })); } catch { } });
});
async function runFancyRequest(req, res) {
  const path = new URL(req.url || '/', 'http://127.0.0.1').pathname;
  // Mutating doors are loopback/tailnet-only (LAN blocked):
  // chat/upload/settings/browser-control must not be open to
  // the home Wi-Fi. Reads (status/models/page) stay open.
  if (req.method !== 'GET' && path.startsWith('/api/')) {
    const remote = String(req.socket?.remoteAddress || '').replace(/^::ffff:/, '');
    const tm = remote.match(/^100\.(\d+)\./);
    const okRoad = remote === '::1' || remote.startsWith('127.') || (!!tm && Number(tm[1]) >= 64 && Number(tm[1]) <= 127);
    if (!okRoad) return respond(res, 403, { error: 'Mutating API is loopback/tailnet-only.' });
  }
  // No origin permit (owner): the pane is the terminal UI itself.
  if (req.method === 'GET' && path === '/') {
    const page = readFileSync(join(root, 'index.html'), 'utf8').replace('</body>', '<script src="/models-ui.js"></script><script type="module" src="/live-voice-ui.js"></script></body>');
    return respond(res, 200, page, 'text/html; charset=utf-8');
  }
  if (req.method === 'GET' && path === '/models-ui.js') return respond(res, 200, readFileSync(join(root, 'models-ui.js')), 'text/javascript; charset=utf-8');
  if (req.method === 'GET' && path === '/live-voice-ui.js') return respond(res, 200, readFileSync(join(root, 'live-voice-ui.js')), 'text/javascript; charset=utf-8');
  if (req.method === 'GET' && path === '/api/local-live/status') return respond(res, 200, localLiveStatus());
  if (req.method === 'POST' && path === '/api/local-live/start') {
    const cur = localLivePids();
    if (cur.length) return respond(res, 200, { ok: true, already: true, local: true, pids: cur });
    try { execFileSync('pkill', ['-f', 'mac-voice-gemini-live.py'], { timeout: 15000 }); } catch { }
    const novaRoot = join(homedir(), 'nova');
    const script = join(novaRoot, 'local-voice-loop.py');
    if (!existsSync(script)) return respond(res, 500, { error: 'Local voice loop missing at ~/nova/local-voice-loop.py' });
    const stamp = new Date().toISOString().replace(/[:.]/g, '-').slice(0, 19);
    const logPath = `/tmp/nova-local-live-${stamp}.log`;
    let fd;
    try { fd = openSync(logPath, 'a'); } catch (e) { return respond(res, 500, { error: 'Cannot open local live log', detail: String(e?.message || e).slice(0, 200) }); }
    try { execFileSync('rm', ['-f', '/tmp/nova-live-stopped'], { timeout: 5000 }); } catch { }
    const child = spawn('/usr/bin/python3', [script], { cwd: novaRoot, detached: true, stdio: ['ignore', fd, fd] });
    child.unref();
    return respond(res, 200, { ok: true, local: true, pid: child.pid, log: logPath });
  }
  if (req.method === 'POST' && path === '/api/local-live/stop') {
    const stopped = [];
    for (const pid of localLivePids()) {
      try { process.kill(pid, 'SIGTERM'); stopped.push(pid); } catch { }
    }
    try { writeFileSync('/tmp/nova-live-stopped', String(Date.now())); } catch { }
    return respond(res, 200, { ok: true, stopped });
  }
  if (req.method === 'POST' && path === '/api/local-tts') {
    let text = '';
    try { text = String((await bodyOf(req)).text || '').trim(); } catch { return respond(res, 400, { error: 'Invalid JSON body' }); }
    if (!text) return respond(res, 400, { error: 'text is required' });
    if (text.length > 2000) return respond(res, 400, { error: 'text too long (max 2000 chars)' });
    const spoken = await SisterTools.speak(text);
    if (!spoken?.ok) return respond(res, 502, { error: spoken?.error || 'Local TTS failed' });
    return respond(res, 200, { ok: true, output: spoken.output });
  }
  if (req.method === 'GET' && path === '/api/gemini-live/status') return respond(res, 200, geminiStatus());
  if (req.method === 'POST' && path === '/api/gemini-live/start') {
    const cur = geminiPids();
    if (cur.length) return respond(res, 200, { ok: true, already: true, pids: cur });
    if (!geminiKeyPresent()) return respond(res, 409, { error: 'GEMINI_API_KEY is not set in ~/nova/.env — add that line there yourself (never in chat), then start again.' });
    if (!existsSync(GEMINI_VENV_PY)) return respond(res, 500, { error: 'Gemini bridge venv missing (deps not installed yet)' });
    const stamp = new Date().toISOString().replace(/[:.]/g, '-').slice(0, 19);
    const logPath = `/tmp/nova-gemini-bridge-live-${stamp}.log`;
    let fd;
    try { fd = openSync(logPath, 'a'); } catch (e) { return respond(res, 500, { error: 'Cannot open bridge log', detail: String(e?.message || e).slice(0, 200) }); }
    const child = spawn(GEMINI_VENV_PY, [GEMINI_BRIDGE], { cwd: join(homedir(), 'nova'), detached: true, stdio: ['ignore', fd, fd] });
    child.unref();
    return respond(res, 200, { ok: true, pid: child.pid, log: logPath });
  }
  if (req.method === 'POST' && path === '/api/gemini-live/stop') {
    const stopped = [];
    for (const pid of geminiPids()) {
      try {
        const cmd = execFileSync('ps', ['-o', 'command=', '-p', String(pid)], { encoding: 'utf8', timeout: 15000 });
        if (cmd.includes('gemini_live_bridge.py')) { process.kill(pid, 'SIGTERM'); stopped.push(pid); }
      } catch { }
    }
    return respond(res, 200, { ok: true, stopped });
  }
  if (req.method === 'GET' && path === '/preview.png') return respond(res, 200, readFileSync(join(root, 'preview.png')), 'image/png');
  if (req.method === 'GET' && path === '/style-h.html') { try { return respond(res, 200, readFileSync(join(root, 'style-h.html')), 'text/html; charset=utf-8'); } catch { return respond(res, 404, { error: 'style-h page not built' }); } }
  if (req.method === 'GET' && path === '/api/status') {
    let governingLoaded = [];
    let journalRecent = [];
    try { governingLoaded = SisterMind.governingContext?.().loaded || []; } catch { }
    try { journalRecent = (SisterMind.journalRecent?.(5).entries || []); } catch { }
    return respond(res, 200, { ok: true, busy: busyCount > 0, queued: [...tasks.values()].filter(t => t.status === 'queued').length, running: [...tasks.values()].filter(t => t.status === 'running').length, governingLoaded, journalRecent });
  }
  if (req.method === 'GET' && path === '/api/session/latest') {
    const saved = NovaUiSessions.latest();
    if (!saved) return respond(res, 200, { ok: true, session: null });
    sessions.set(saved.id, { messages: saved.messages, last: Date.now() });
    return respond(res, 200, { ok: true, session: saved });
  }
  if (req.method === 'GET' && path === '/api/browser/status') return respond(res, 200, { ...(await SisterBrowser.status()), takenOver: SisterBrowser.isTakenOver() });
  if (req.method === 'GET' && path === '/api/browser/view') {
    const status = await SisterBrowser.status();
    if (!status.open) return respond(res, 409, { error: 'Open a browser task first; no live browser page is available.' });
    const shot = await SisterBrowser.screenshot('nova-powers-ui-browser.png', { fullPage: false });
    if (!shot.ok) return respond(res, 502, { error: shot.error || 'Could not capture the browser.' });
    try { return respond(res, 200, readFileSync(shot.path), 'image/png'); }
    catch (error) { return respond(res, 500, { error: `Could not read the browser preview: ${error.message}` }); }
  }
  if (req.method === 'POST' && path === '/api/browser/takeover') {
    let input; try { input = await bodyOf(req); } catch (e) { return respond(res, 400, { error: e.message }); }
    const result = await SisterBrowser.takeOver(input.takeover === true);
    return respond(res, result.ok ? 200 : 409, result);
  }
  if (req.method === 'POST' && path === '/api/browser/input') {
    if (!SisterBrowser.isTakenOver()) return respond(res, 409, { error: 'Take over the browser before sending input.' });
    let input; try { input = await bodyOf(req); } catch (e) { return respond(res, 400, { error: e.message }); }
    const result = await SisterBrowser.humanAction(input);
    return respond(res, result.ok ? 200 : 409, result);
  }
  if (req.method === 'POST' && path === '/api/stop') {
    let input; try { input = await bodyOf(req); } catch (e) { return respond(res, 400, { error: e.message }); }
    const task = tasks.get(String(input.taskId || ''));
    if (!task) return respond(res, 404, { error: 'That task is no longer active.' });
    if (!['queued', 'running'].includes(task.status)) return respond(res, 200, { ok: true, status: task.status });
    task.controller.abort(new DOMException('Stopped by the user.', 'AbortError'));
    return respond(res, 200, { ok: true, status: 'stopping' });
  }
  if (req.method === 'GET' && path === '/api/models') {
    const configPath = join(process.env.USERPROFILE || homedir(), '.nova-cli', 'config.json');
    let config = {}; try { config = JSON.parse(readFileSync(configPath, 'utf8')); } catch { }
    const base = String(config.ApiBase || 'https://openrouter.ai/api/v1').replace(/\/+$/, '');
    const selection = readTerminalModelSelection(join(homedir(), '.nova-cli'));
    const selected = String(selection?.provider === 'openrouter' ? selection.model : (config.ModelOR || 'z-ai/glm-5.3-flash'));
    const models = [];
    if (config.ApiKey) {
      try {
        const upstream = await fetch(`${base}/models`, { headers: { Authorization: `Bearer ${config.ApiKey}` }, signal: AbortSignal.timeout(12000) });
        if (!upstream.ok) throw Error(`OpenRouter model list returned ${upstream.status}.`);
        const data = await upstream.json();
        for (const model of Array.isArray(data.data) ? data.data : []) {
          if (typeof model.id === 'string' && model.id) {
            const label = `${model.id} ${model.name || ''}`.toLowerCase();
            const level = 'low'; // all OpenRouter reasoning levels default to low (owner setting)
            const prompt = Number(model?.pricing?.prompt || 0);
            const completion = Number(model?.pricing?.completion || 0);
            const isFree = /:free($|\/|\?|#)/i.test(model.id) || (prompt === 0 && completion === 0);
            const recommended = /(^z-ai\/glm-5\.3-flash$|^openrouter\/free$|stepfun\/step-3\.5-flash:free|deepseek|gemini.*flash|qwen.*coder|llama.*instruct|gpt-4o-mini|claude.*haiku)/i.test(model.id);
            models.push({ id: model.id, name: String(model.name || model.id), context: Number(model.context_length || 0), level, isFree, recommended });
          }
        }
        models.sort((a, b) => (Number(b.isFree) - Number(a.isFree)) || (Number(b.recommended) - Number(a.recommended)) || (b.context - a.context) || a.id.localeCompare(b.id));
      } catch (e) { return respond(res, 502, { error: `Could not load OpenRouter models: ${e.message}` }); }
    }
    try {
      const g = await fetch('http://127.0.0.1:8080/v1/models', { signal: AbortSignal.timeout(2000) });
      if (g.ok) models.unshift({ id: 'glimmer', name: 'Muse Glimmer 30B (Mac local fallback)', context: 16384, level: 'low', isFree: true, recommended: true });
    } catch { }
    try {
      const o = await fetch('http://127.0.0.1:11434/api/tags', { signal: AbortSignal.timeout(2000) });
      if (o.ok) {
        const od = await o.json();
        const hasTwil = Array.isArray(od?.models) && od.models.some(m => /TwIL-8B/i.test(m?.name || m?.model || ''));
        if (hasTwil) {
          models.unshift({ id: 'hf.co/NovaAi1978/TwIL-8B:Q4_K_M-balanced', name: 'TwIL-8B (Ollama local reasoning/coding)', context: 131072, level: 'medium', isFree: true, recommended: false, local: true });
        }
      }
    } catch { }
    try {
      const expKey = process.env.EXPERIENTIAL_API_KEY || config.ExperientialApiKey || '';
      if (expKey) {
        const er = await fetch('https://api.experientiallabs.ai/v1/models', { headers: { Authorization: `Bearer ${expKey}` }, signal: AbortSignal.timeout(3000) });
        if (er.ok) {
          const ed = await er.json();
          for (const em of (Array.isArray(ed?.data) ? ed.data : [])) {
            const id = String(em?.id || '').trim();
            if (!id || models.some(m => m.id === id)) continue;
            const isFree = em?.input_cost_per_million_tokens_usd === 0 || /:free$/i.test(id);
            models.push({ id, name: `${id} (Experiential Labs)`, context: Number(em?.context_window_tokens || 0), level: em?.reasoning_effort || 'medium', isFree, recommended: false });
          }
        }
      }
    } catch { }
    const picks = [
      models.find(m => m.id === 'z-ai/glm-5.3-flash'),
      models.find(m => m.id === 'openrouter/free') || models.find(m => m.isFree),
      models.find(m => m.isFree && /stepfun|coder|deepseek|qwen.*coder/i.test(m.id)),
      models.find(m => m.isFree && /gemma|llama|nemotron|thinking|r1/i.test(m.id)),
      models.find(m => !m.isFree && /deepseek\/deepseek-chat|gemini.*flash|gpt-4o-mini|claude.*haiku/i.test(m.id)),
    ].filter((m, i, a) => m && a.findIndex(x => x && x.id === m.id) === i).slice(0, 4).map(m => ({ id: m.id, name: m.name, isFree: m.isFree }));
    return respond(res, 200, { provider: 'OpenRouter', selected, models, picks, local: String(config.LocalModel || process.env.NOVA_LOCAL_MODEL || 'qwen3.5:4b'), localBase: String(config.LocalBase || process.env.NOVA_LOCAL_MODEL_URL || 'http://127.0.0.1:11434/v1'), hasKey: !!config.ApiKey });
  }
  if (req.method === 'POST' && path === '/api/session') {
    const id = randomUUID(); sessions.set(id, { messages: null, last: Date.now() });
    for (const [key, item] of sessions) if (sessions.size > 20 || Date.now() - item.last > 86400000) sessions.delete(key);
    return respond(res, 200, { id });
  }
  if (req.method === 'POST' && path === '/api/upload') {
    let raw = ''; let tooBig = false;
    for await (const part of req) { raw += part; if (raw.length > 45_000_000) { tooBig = true; break; } }
    if (tooBig) return respond(res, 413, { error: 'File too large (max ~30MB).' });
    let input; try { input = JSON.parse(raw); } catch (e) { return respond(res, 400, { error: 'Bad upload JSON.' }); }
    const name = String(input.name || 'upload').replace(/[^\w.\- ]/g, '_').slice(0, 120) || 'upload';
    const mime = String(input.mime || '').slice(0, 80);
    const b64 = String(input.dataBase64 || '');
    if (!b64) return respond(res, 400, { error: 'File data missing.' });
    if (mime.startsWith('video/')) return respond(res, 400, { error: 'Video upload is not supported.' });
    try {
      const dir = cliStoreFile('uploads'); mkdirSync(dir, { recursive: true });
      const pth = join(dir, Date.now() + '-' + name);
      writeFileSync(pth, Buffer.from(b64, 'base64'));
      return respond(res, 200, { ok: true, path: pth, name, size: statSync(pth).size });
    } catch (e) { return respond(res, 500, { error: String(e.message || e) }); }
  }
  if (req.method === 'POST' && path === '/api/chat') {
    let input; try { input = await bodyOf(req); } catch (e) { return respond(res, 400, { error: e.message }); }
    const record = session(input.sessionId);
    if (!record) return respond(res, 400, { error: 'Start a new chat session.' });
    const text = String(input.text || '').trim(), model = String(input.model || '').trim(), level = ['low', 'medium', 'high'].includes(input.level) ? input.level : 'low';
    const attachRefs = Array.isArray(input.attachments) ? input.attachments.filter(a => a && a.path).map(a => String(a.path)) : [];
    const fullText = attachRefs.length ? text + '\n\n[Attached files saved on this PC: ' + attachRefs.join(', ') + ' — read them with read_file if you need their contents.]' : text;
    // Glimmer mode: route the local provider at the Muse Glimmer server.
    if (model === 'glimmer') process.env.NOVA_LOCAL_MODEL_URL = 'http://127.0.0.1:8080/v1';
    else if (model === 'local' && process.env.NOVA_LOCAL_MODEL_URL === 'http://127.0.0.1:8080/v1') delete process.env.NOVA_LOCAL_MODEL_URL;
    if (!text || text.length > 8000) return respond(res, 400, { error: 'Enter a message of up to 8,000 characters.' });
    /* JSON chat (the terminal UI pane): {answer} + live /api/events steps.
       Explicit Accept: text/event-stream keeps the streaming path below. */
    if (!String(req.headers.accept || '').includes('text/event-stream')) {
      const sid = input.sessionId;
      publish(sid, { type: 'progress', message: 'Nova is working…' });
      try {
        const answer = await runSisterRequest(fullText, {
          messages: record.messages || undefined,
          model: model === 'local' || model === 'glimmer' ? (model === 'glimmer' ? 'muse-glimmer-30b' : '') : model,
          localOnly: model === 'local' || model === 'glimmer',
          level,
          onConversation: conversation => { record.messages = conversation; },
          onAction: async action => { publish(sid, { type: 'tool', tool: String(action.tool || 'tool'), status: 'started', message: 'Running ' + String(action.tool || 'tool') }); },
          onStep: async step => { publish(sid, { type: 'progress', message: String(step?.message || step?.text || 'Working…') }); },
        });
        record.messages = record.messages || null;
        try { NovaUiSessions.save(sid, record.messages, SisterTools._redact, { status: 'done' }); } catch { }
        publish(sid, { type: 'progress', message: 'Reply ready.' });
        return respond(res, 200, { answer: SisterTools._redact(answer) });
      } catch (e) {
        publish(sid, { type: 'error', message: String(e?.message || e) });
        return respond(res, 500, { error: String(e?.message || e) });
      }
    }
    const task = { id: randomUUID(), sessionId: input.sessionId, controller: new AbortController(), status: 'queued', createdAt: Date.now(), steps: 0, timeline: [] };
    tasks.set(task.id, task);
    const cleanupTimer = setTimeout(() => tasks.delete(task.id), 15 * 60_000); cleanupTimer.unref?.();
    res.writeHead(200, { 'content-type': 'text/event-stream; charset=utf-8', 'cache-control': 'no-store', connection: 'keep-alive', 'x-accel-buffering': 'no' });
    res.flushHeaders?.();
    sendEvent(res, 'task', { id: task.id, status: task.status });
    res.on('close', () => { if (!res.writableEnded && ['queued', 'running'].includes(task.status)) task.controller.abort(new DOMException('Client disconnected.', 'AbortError')); });
    let visibleBuffer = '', hidingCode = false;
    const streamVisible = token => {
      visibleBuffer += String(token || '');
      while (visibleBuffer) {
        if (hidingCode) {
          const end = visibleBuffer.indexOf('```');
          if (end < 0) { visibleBuffer = visibleBuffer.slice(-2); return; }
          visibleBuffer = visibleBuffer.slice(end + 3); hidingCode = false; continue;
        }
        const start = visibleBuffer.indexOf('```');
        if (start >= 0) {
          if (start) sendEvent(res, 'delta', { text: SisterTools._redact(visibleBuffer.slice(0, start)) });
          visibleBuffer = visibleBuffer.slice(start + 3); hidingCode = true; continue;
        }
        if (visibleBuffer.length > 2) { sendEvent(res, 'delta', { text: SisterTools._redact(visibleBuffer.slice(0, -2)) }); visibleBuffer = visibleBuffer.slice(-2); }
        return;
      }
    };
    const work = async () => {
      if (task.controller.signal.aborted) { task.status = 'cancelled'; sendEvent(res, 'cancelled', { id: task.id }); return; }
      busyCount++;
      task.status = 'running'; sendEvent(res, 'status', { id: task.id, status: 'running' });
      try {
        const answer = await runSisterRequest(fullText, {
          messages: record.messages || undefined,
          model: model === 'local' || model === 'glimmer' ? (model === 'glimmer' ? 'muse-glimmer-30b' : '') : model,
          localOnly: model === 'local' || model === 'glimmer',
          level,
          signal: task.controller.signal,
          onConversation: conversation => { record.messages = conversation; },
          onAction: async action => { const event = { at: new Date().toISOString(), type: 'action', tool: String(action.tool || 'tool') }; task.timeline.push(event); if (task.timeline.length > 120) task.timeline.shift(); sendEvent(res, 'action', event); },
          onToken: token => {
            if (token && typeof token === 'object' && token.type === 'reset') { visibleBuffer = ''; hidingCode = false; sendEvent(res, 'reset', {}); }
            else streamVisible(token);
          },
          onStep: async step => {
            task.steps++;
            let safeStep = step;
            if (step?.type === 'action') {
              const pick = {};
              for (const k of ['tool', 'action', 'path', 'cmd', 'command', 'url', 'query', 'pattern', 'name', 'app', 'repo', 'task', 'model', 'text', 'selector']) if (step.input?.[k] !== undefined) pick[k] = step.input[k];
              safeStep = { ...step, input: pick };
            }
            const event = safeEventValue({ ...safeStep, at: new Date().toISOString() });
            task.timeline.push(event); if (task.timeline.length > 120) task.timeline.shift();
            sendEvent(res, 'step', event);
          },
        });
        if (!hidingCode && visibleBuffer) sendEvent(res, 'delta', { text: SisterTools._redact(visibleBuffer) });
        task.status = 'done'; sendEvent(res, 'final', { id: task.id, answer: SisterTools._redact(answer) });
      } catch (e) {
        if (task.controller.signal.aborted || e?.name === 'AbortError') { task.status = 'cancelled'; sendEvent(res, 'cancelled', { id: task.id, steps: task.steps }); }
        else { task.status = 'failed'; sendEvent(res, 'error', { id: task.id, error: e?.message || String(e) }); }
      } finally {
        NovaUiSessions.save(task.sessionId, record.messages, SisterTools._redact, { id: task.id, at: new Date(task.createdAt).toISOString(), status: task.status, events: task.timeline });
        record.messages = record.messages || null;
        busyCount--;
        if (!res.destroyed && !res.writableEnded) { sendEvent(res, 'done', { id: task.id, status: task.status }); res.end(); }
      }
    };
    const queued = queueTail.then(work, work);
    queueTail = queued.catch(() => { });
    return queued;
  }
  if (req.method === 'POST' && path === '/api/session/resume') {
    let input; try { input = await bodyOf(req); } catch (e) { return respond(res, 400, { error: e.message }); }
    const record = session(String(input.sessionId || ''));
    if (!record) return respond(res, 404, { error: 'Session not found.' });
    return respond(res, 200, { ok: true, id: String(input.sessionId) });
  }
  if (req.method === 'GET' && path === '/api/events') {
    const sid = new URL(req.url || '/', 'http://127.0.0.1').searchParams.get('sessionId') || 'default';
    res.writeHead(200, { 'content-type': 'text/event-stream', 'cache-control': 'no-store', connection: 'keep-alive', 'x-accel-buffering': 'no', 'access-control-allow-origin': '*' });
    res.write(': connected\n\n');
    if (!subscribers.has(sid)) subscribers.set(sid, new Set());
    subscribers.get(sid).add(res);
    const keep = setInterval(() => { try { res.write(': ping\n\n'); } catch { } }, 25000); keep.unref?.();
    res.on('close', () => { clearInterval(keep); subscribers.get(sid)?.delete(res); if (subscribers.get(sid)?.size === 0) subscribers.delete(sid); });
    return;
  }
  if (req.method === 'GET' && path === '/api/settings') {
    let cfg = {}; try { cfg = JSON.parse(readFileSync(cliStoreFile('config.json'), 'utf8')); } catch { }
    let windowStr = '';
    try {
      const prefs = readFileSync(cliStoreFile('PROACTIVE-PREFERENCES.md'), 'utf8');
      const m = prefs.match(/(\d{2}:\d{2})\s*(?:to|-)\s*(\d{2}:\d{2})/);
      if (m) windowStr = m[1] + '-' + m[2];
    } catch { }
    let mcp = { name: '', url: '', protocol: '', enabled: false };
    try {
      const c = JSON.parse(readFileSync(cliStoreFile('nova-powers-mcp-connection.json'), 'utf8'));
      let en = false;
      try { en = /enabled|true|1/i.test(readFileSync(cliStoreFile('nova-powers-mcp-enabled'), 'utf8')); } catch { }
      mcp = { name: c.name || '', url: c.url || '', protocol: c.protocol || '', enabled: en, tokenSet: !!c.token };
    } catch { }
    let uiSettings = {}; try { uiSettings = JSON.parse(readFileSync(cliStoreFile('ui-settings.json'), 'utf8')); } catch { }
    let link = { connected: false, road: '', sinceISO: '' };
    try { link = { ...link, ...JSON.parse(readFileSync(cliStoreFile('stream/stream-status.json'), 'utf8')) }; } catch { }
    return respond(res, 200, { model: cfg.ModelOR || '', provider: cfg.Provider || (cfg.ModelOR ? String(cfg.ModelOR).split('/')[0] : ''), progressWindow: windowStr, checkInsOff: /check-ins off/i.test(readFileSyncSafePrefs()), mcp, voice: uiSettings.voice || null, keys: 'Harlem', level: uiSettings.level || 'low', hasKey: !!cfg.ApiKey, chains: uiSettings.chains || {}, permissions: uiSettings.permissions || {}, link, device: { hostname: hostname() || '', platform: process.platform || '' } });
  }
  /* Settings write-back (wired settings subtabs): persists model to
     config.json ModelOR (other keys untouched, ApiKey never returned)
     and voice/level to ui-settings.json. Read-modify-write server-side. */
  if (req.method === 'POST' && path === '/api/settings') {
    let input; try { input = await bodyOf(req); } catch (e) { return respond(res, 400, { error: e.message }); }
    const { writeFileSync } = await import('node:fs');
    let cfg = {}; try { cfg = JSON.parse(readFileSync(cliStoreFile('config.json'), 'utf8')); } catch { }
    let uiSettings = {}; try { uiSettings = JSON.parse(readFileSync(cliStoreFile('ui-settings.json'), 'utf8')); } catch { }
    if (input.model !== undefined) {
      const model = String(input.model || '').trim();
      if (!model || model.length > 120 || /[\s\x00-\x1f]/.test(model)) return respond(res, 400, { error: 'Invalid model id.' });
      cfg.ModelOR = model;
      writeFileSync(cliStoreFile('config.json'), JSON.stringify(cfg, null, 4) + '\n');
    }
    if (input.level !== undefined) {
      if (!['low', 'medium', 'high'].includes(input.level)) return respond(res, 400, { error: 'Invalid level.' });
      uiSettings.level = input.level;
    }
    if (input.voice !== undefined) {
      const voice = String(input.voice || '').trim().slice(0, 80);
      uiSettings.voice = voice || null;
    }
    if (input.checkIns !== undefined) {
      if (!['on', 'off'].includes(input.checkIns)) return respond(res, 400, { error: 'Invalid check-ins value.' });
      const whenText = input.checkIns === 'off'
        ? 'Check-ins OFF (owner instruction via phone, 2026-12-11): send no proactive check-in messages at any time of day. Only direct replies to his messages, and a failure notice for a job he is actively waiting on, may reach him unsolicited.'
        : "06:30 to 21:30 local time. Outside the window items wait for a quiet moment inside it, except a failure on a job he is actively waiting on.";
      let prefs = readFileSyncSafePrefs();
      if (/^## When\s*\n[\s\S]*?(?=^## |\Z)/m.test(prefs)) prefs = prefs.replace(/^## When\s*\n[\s\S]*?(?=^## |\Z)/m, `## When\n\n${whenText}\n\n`);
      else prefs += `\n## When\n\n${whenText}\n`;
      writeFileSync(cliStoreFile('PROACTIVE-PREFERENCES.md'), prefs);
    }
    if (input.chains !== undefined) {
      const cleanChains = {};
      for (const sec of ['main', 'video', 'image', 'audio']) {
        const arr = Array.isArray(input.chains?.[sec]) ? input.chains[sec] : [];
        cleanChains[sec] = arr.map(x => String(x || '').trim()).filter(x => x && x.length <= 120 && !/[\s\x00-\x1f]/.test(x)).slice(0, 8);
      }
      uiSettings.chains = cleanChains;
    }
    if (input.permissions !== undefined && input.permissions && typeof input.permissions === 'object') {
      const cleanPerms = {};
      for (const [k, v] of Object.entries(input.permissions).slice(0, 40)) {
        if (['FREE', 'ASK', 'NEVER'].includes(v)) cleanPerms[String(k).slice(0, 60)] = v;
      }
      uiSettings.permissions = cleanPerms;
    }
    if (input.mcpAdd !== undefined) {
      const { name, url, token } = input.mcpAdd || {};
      let u; try { u = new URL(String(url || '')); } catch { return respond(res, 400, { error: 'Invalid MCP server address.' }); }
      if (!['http:', 'https:'].includes(u.protocol) || !u.pathname.endsWith('/mcp')) return respond(res, 400, { error: 'MCP address must be an http(s) URL ending in /mcp.' });
      writeFileSync(cliStoreFile('nova-powers-mcp-connection.json'), JSON.stringify({ name: String(name || 'MCP server').slice(0, 80), url: u.toString(), protocol: 'mcp', token: String(token || '') }, null, 2) + '\n', { mode: 0o600 });
    }
    if (input.mcpRemove === true) {
      try { const { unlinkSync } = await import('node:fs'); unlinkSync(cliStoreFile('nova-powers-mcp-connection.json')); } catch { }
    }
    if (input.resetUi === true) { uiSettings = {}; }
    writeFileSync(cliStoreFile('ui-settings.json'), JSON.stringify(uiSettings, null, 2) + '\n');
    return respond(res, 200, { ok: true, model: cfg.ModelOR || '', level: uiSettings.level || 'low', voice: uiSettings.voice || null });
  }
  if (req.method === 'GET' && path === '/api/term-token') {
    if (process.env.NOVA_NO_TERM_TOKEN === '1') return respond(res, 403, { error: 'Term token disabled (public mode).' });
    const remote = String(req.socket?.remoteAddress || '').replace(/^::ffff:/, '');
    const isLoop = remote === '::1' || remote.startsWith('127.');
    const tm = remote.match(/^100\.(\d+)\./);
    const isTailnet = !!tm && Number(tm[1]) >= 64 && Number(tm[1]) <= 127;
    if (!isLoop && !isTailnet) return respond(res, 403, { error: 'Term token is loopback/tailnet-only.' });
    const token = readTermToken();
    if (!token) return respond(res, 404, { error: 'No term token on this PC yet.' });
    return respond(res, 200, { token });
  }
  if (path === '/api/phone-steps' && req.method === 'POST') {
    const tok = readTermToken();
    if (!tok || req.headers['x-nova-term-token'] !== tok) return respond(res, 403, { error: 'Bad term token.' });
    let input; try { input = await bodyOf(req); } catch (e) { return respond(res, 400, { error: e.message }); }
    const text = String(input.text || '').trim().slice(0, 500);
    if (!text) return respond(res, 400, { error: 'Empty step text.' });
    const ev = { type: 'phone-step', source: 'phone', kind: String(input.kind || 'step').slice(0, 40), text, at: Date.now() };
    phoneSteps.push(ev); if (phoneSteps.length > 200) phoneSteps.shift();
    // Muted 2026-12-13 (owner): work chatter no longer broadcasts into every session. History stays pull-only via GET /api/phone-steps.
    return respond(res, 200, { ok: true });
  }
  if (req.method === 'GET' && path === '/api/phone-steps') {
    return respond(res, 200, { steps: phoneSteps.slice(-50) });
  }
  respond(res, 404, { error: 'Not found.' });
}

export async function startNovaPowersUi() {
  try {
    const healMod = await import('../nova-self-heal.mjs');
    const r = await healMod.NovaSelfHeal.startup();
    if (!r.ok && !r.unavailable) for (const f of r.findings || []) await healMod.NovaSelfHeal.rollback(f.file).catch(() => { });
  } catch { }
  if (!Number.isInteger(port) || port < 1 || port > 65535) throw Error('Invalid NOVA_POWERS_UI_PORT.');
  try {
    const response = await fetch(`http://127.0.0.1:${port}/api/status`, { signal: AbortSignal.timeout(500) });
    if (response.ok && (await response.json())?.ok === true) return { server: null, url: `http://127.0.0.1:${port}/` };
  } catch { }
  await new Promise((resolve, reject) => { server.once('error', reject); server.listen(port, '0.0.0.0', resolve); });
  return { server, url: `http://127.0.0.1:${port}/` };
}
if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  startNovaPowersUi().then(({ url }) => console.log(`Nova-Powers interface: ${url}`)).catch(e => { console.error(e.message); process.exitCode = 1; });
}
