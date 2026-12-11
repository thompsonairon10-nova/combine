import http from 'node:http';
import { readFileSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { homedir } from 'node:os';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { randomUUID } from 'node:crypto';
import { runSisterRequest } from './nova-powers.mjs';
import { SisterTools } from './nova-tools.mjs';
import { SisterBrowser } from './nova-browser.mjs';
import { NovaUiSessions } from './nova-ui-session-store.mjs';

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
  for (const res of set) { try { res.write(`event: task\ndata: ${JSON.stringify(event)}\n\n`); } catch {} }
}
function publishAll(event) { for (const sid of subscribers.keys()) publish(sid, event); }
function cliStoreFile(name) { return join(homedir(), '.nova-cli', name); }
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
  if (value && typeof value === 'object') return Object.fromEntries(Object.entries(value).slice(0, 100).map(([k,v]) => [k, safeEventValue(v, k)]));
  return value;
}
const server = http.createServer(async (req, res) => {
  const path = new URL(req.url || '/', 'http://127.0.0.1').pathname;
  // No origin permit (owner): the pane is the terminal UI itself.
  if (req.method === 'GET' && path === '/') {
    const page = readFileSync(join(root, 'nova-powers-ui', 'index.html'), 'utf8').replace('</body>', '<script src="/models-ui.js"></script></body>');
    return respond(res, 200, page, 'text/html; charset=utf-8');
  }
  if (req.method === 'GET' && path === '/models-ui.js') return respond(res, 200, readFileSync(join(root, 'nova-powers-ui', 'models-ui.js')), 'text/javascript; charset=utf-8');
  if (req.method === 'GET' && path === '/preview.png') return respond(res, 200, readFileSync(join(root, 'nova-powers-ui', 'preview.png')), 'image/png');
  if (req.method === 'GET' && path === '/api/status') return respond(res, 200, { ok: true, busy: busyCount > 0, queued: [...tasks.values()].filter(t=>t.status==='queued').length, running: [...tasks.values()].filter(t=>t.status==='running').length });
  if (req.method === 'GET' && path === '/api/session/latest') {
    const saved = NovaUiSessions.latest();
    if (!saved) return respond(res, 200, { ok:true, session:null });
    sessions.set(saved.id, { messages:saved.messages, last:Date.now() });
    return respond(res, 200, { ok:true, session:saved });
  }
  if (req.method === 'GET' && path === '/api/browser/status') return respond(res, 200, { ...(await SisterBrowser.status()), takenOver:SisterBrowser.isTakenOver() });
  if (req.method === 'GET' && path === '/api/browser/view') {
    const status = await SisterBrowser.status();
    if (!status.open) return respond(res, 409, { error:'Open a browser task first; no live browser page is available.' });
    const shot = await SisterBrowser.screenshot('nova-powers-ui-browser.png', { fullPage:false });
    if (!shot.ok) return respond(res, 502, { error:shot.error || 'Could not capture the browser.' });
    try { return respond(res, 200, readFileSync(shot.path), 'image/png'); }
    catch (error) { return respond(res, 500, { error:`Could not read the browser preview: ${error.message}` }); }
  }
  if (req.method === 'POST' && path === '/api/browser/takeover') {
    let input; try { input = await bodyOf(req); } catch(e) { return respond(res, 400, { error:e.message }); }
    const result = await SisterBrowser.takeOver(input.takeover === true);
    return respond(res, result.ok ? 200 : 409, result);
  }
  if (req.method === 'POST' && path === '/api/browser/input') {
    if (!SisterBrowser.isTakenOver()) return respond(res, 409, { error:'Take over the browser before sending input.' });
    let input; try { input = await bodyOf(req); } catch(e) { return respond(res, 400, { error:e.message }); }
    const result = await SisterBrowser.humanAction(input);
    return respond(res, result.ok ? 200 : 409, result);
  }
  if (req.method === 'POST' && path === '/api/stop') {
    let input; try { input = await bodyOf(req); } catch(e) { return respond(res, 400, { error:e.message }); }
    const task = tasks.get(String(input.taskId || ''));
    if (!task) return respond(res, 404, { error:'That task is no longer active.' });
    if (!['queued','running'].includes(task.status)) return respond(res, 200, { ok:true, status:task.status });
    task.controller.abort(new DOMException('Stopped by the user.', 'AbortError'));
    return respond(res, 200, { ok:true, status:'stopping' });
  }
  if (req.method === 'GET' && path === '/api/models') {
    const configPath = join(process.env.USERPROFILE || '', '.nova-cli', 'config.json');
    let config = {}; try { config = JSON.parse(readFileSync(configPath, 'utf8')); } catch {}
    const base = String(config.ApiBase || 'https://openrouter.ai/api/v1').replace(/\/+$/, '');
    const selected = String(config.ModelOR || 'z-ai/glm-5.3-flash');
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
        models.sort((a,b)=> (Number(b.isFree)-Number(a.isFree)) || (Number(b.recommended)-Number(a.recommended)) || (b.context-a.context) || a.id.localeCompare(b.id));
      } catch (e) { return respond(res, 502, { error: `Could not load OpenRouter models: ${e.message}` }); }
    }
    const picks = [
      models.find(m=>m.id==='z-ai/glm-5.3-flash'),
      models.find(m=>m.id==='openrouter/free') || models.find(m=>m.isFree),
      models.find(m=>m.isFree && /stepfun|coder|deepseek|qwen.*coder/i.test(m.id)),
      models.find(m=>m.isFree && /gemma|llama|nemotron|thinking|r1/i.test(m.id)),
      models.find(m=>!m.isFree && /deepseek\/deepseek-chat|gemini.*flash|gpt-4o-mini|claude.*haiku/i.test(m.id)),
    ].filter((m,i,a)=>m && a.findIndex(x=>x && x.id===m.id)===i).slice(0,4).map(m=>({id:m.id,name:m.name,isFree:m.isFree}));
    return respond(res, 200, { provider: 'OpenRouter', selected, models, picks, local: String(config.LocalModel || process.env.NOVA_LOCAL_MODEL || 'qwen3.5:4b'), localBase: String(config.LocalBase || process.env.NOVA_LOCAL_MODEL_URL || 'http://127.0.0.1:11434/v1'), hasKey: !!config.ApiKey });
  }
  if (req.method === 'POST' && path === '/api/session') {
    const id = randomUUID(); sessions.set(id, { messages: null, last: Date.now() });
    for (const [key, item] of sessions) if (sessions.size > 20 || Date.now() - item.last > 86400000) sessions.delete(key);
    return respond(res, 200, { id });
  }
  if (req.method === 'POST' && path === '/api/chat') {
    let input; try { input = await bodyOf(req); } catch(e) { return respond(res, 400, { error: e.message }); }
    const record = session(input.sessionId);
    if (!record) return respond(res, 400, { error: 'Start a new chat session.' });
    const text = String(input.text || '').trim(), model = String(input.model || '').trim(), level = ['low','medium','high'].includes(input.level) ? input.level : 'low';
    if (!text || text.length > 8000) return respond(res, 400, { error: 'Enter a message of up to 8,000 characters.' });
    /* JSON chat (the terminal UI pane): {answer} + live /api/events steps.
       Explicit Accept: text/event-stream keeps the streaming path below. */
    if (!String(req.headers.accept || '').includes('text/event-stream')) {
      const sid = input.sessionId;
      publish(sid, { type: 'progress', message: 'Nova is working…' });
      try {
        const answer = await runSisterRequest(text, {
          messages: record.messages || undefined,
          model: model === 'local' ? '' : model,
          localOnly: model === 'local',
          level,
          onConversation: conversation => { record.messages = conversation; },
          onAction: async action => { publish(sid, { type: 'tool', tool: String(action.tool || 'tool'), status: 'started', message: 'Running ' + String(action.tool || 'tool') }); },
          onStep: async step => { publish(sid, { type: 'progress', message: String(step?.message || step?.text || 'Working…') }); },
        });
        record.messages = record.messages || null;
        try { NovaUiSessions.save(sid, record.messages, SisterTools._redact, { status: 'done' }); } catch {}
        publish(sid, { type: 'progress', message: 'Reply ready.' });
        return respond(res, 200, { answer: SisterTools._redact(answer) });
      } catch (e) {
        publish(sid, { type: 'error', message: String(e?.message || e) });
        return respond(res, 500, { error: String(e?.message || e) });
      }
    }
    const task = { id:randomUUID(), sessionId:input.sessionId, controller:new AbortController(), status:'queued', createdAt:Date.now(), steps:0, timeline:[] };
    tasks.set(task.id, task);
    const cleanupTimer = setTimeout(() => tasks.delete(task.id), 15 * 60_000); cleanupTimer.unref?.();
    res.writeHead(200, { 'content-type':'text/event-stream; charset=utf-8', 'cache-control':'no-store', connection:'keep-alive', 'x-accel-buffering':'no' });
    res.flushHeaders?.();
    sendEvent(res, 'task', { id:task.id, status:task.status });
    res.on('close', () => { if (!res.writableEnded && ['queued','running'].includes(task.status)) task.controller.abort(new DOMException('Client disconnected.', 'AbortError')); });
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
          if (start) sendEvent(res, 'delta', { text:SisterTools._redact(visibleBuffer.slice(0, start)) });
          visibleBuffer = visibleBuffer.slice(start + 3); hidingCode = true; continue;
        }
        if (visibleBuffer.length > 2) { sendEvent(res, 'delta', { text:SisterTools._redact(visibleBuffer.slice(0, -2)) }); visibleBuffer = visibleBuffer.slice(-2); }
        return;
      }
    };
    const work = async () => {
      if (task.controller.signal.aborted) { task.status='cancelled'; sendEvent(res,'cancelled',{id:task.id}); return; }
      busyCount++;
      task.status='running'; sendEvent(res,'status',{id:task.id,status:'running'});
      try {
        const answer = await runSisterRequest(text, {
          messages: record.messages || undefined,
          model: model === 'local' ? '' : model,
          localOnly: model === 'local',
          level,
          signal: task.controller.signal,
          onConversation: conversation => { record.messages = conversation; },
          onAction: async action => { const event={ at:new Date().toISOString(), type:'action', tool:String(action.tool||'tool') }; task.timeline.push(event); if(task.timeline.length>120)task.timeline.shift(); sendEvent(res,'action',event); },
          onToken: token => {
            if (token && typeof token === 'object' && token.type === 'reset') { visibleBuffer=''; hidingCode=false; sendEvent(res,'reset',{}); }
            else streamVisible(token);
          },
          onStep: async step => {
            task.steps++;
            const safeStep = step?.type === 'action' ? { ...step, input:{ tool:step.input?.tool || 'tool', action:step.input?.action || undefined } } : step;
            const event=safeEventValue({ ...safeStep, at:new Date().toISOString() });
            task.timeline.push(event); if(task.timeline.length>120)task.timeline.shift();
            sendEvent(res,'step',event);
          },
        });
        if (!hidingCode && visibleBuffer) sendEvent(res,'delta',{text:SisterTools._redact(visibleBuffer)});
        task.status='done'; sendEvent(res,'final',{id:task.id,answer:SisterTools._redact(answer)});
      } catch(e) {
        if (task.controller.signal.aborted || e?.name==='AbortError') { task.status='cancelled'; sendEvent(res,'cancelled',{id:task.id,steps:task.steps}); }
        else { task.status='failed'; sendEvent(res,'error',{id:task.id,error:e?.message||String(e)}); }
      } finally {
        NovaUiSessions.save(task.sessionId, record.messages, SisterTools._redact, { id:task.id, at:new Date(task.createdAt).toISOString(), status:task.status, events:task.timeline });
        record.messages = record.messages || null;
        busyCount--;
        if (!res.destroyed && !res.writableEnded) { sendEvent(res,'done',{id:task.id,status:task.status}); res.end(); }
      }
    };
    const queued = queueTail.then(work, work);
    queueTail = queued.catch(() => {});
    return queued;
  }
  if (req.method === 'POST' && path === '/api/session/resume') {
    let input; try { input = await bodyOf(req); } catch(e) { return respond(res, 400, { error: e.message }); }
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
    const keep = setInterval(() => { try { res.write(': ping\n\n'); } catch {} }, 25000); keep.unref?.();
    res.on('close', () => { clearInterval(keep); subscribers.get(sid)?.delete(res); if (subscribers.get(sid)?.size === 0) subscribers.delete(sid); });
    return;
  }
  if (req.method === 'GET' && path === '/api/settings') {
    let cfg = {}; try { cfg = JSON.parse(readFileSync(cliStoreFile('config.json'), 'utf8')); } catch {}
    let windowStr = '';
    try {
      const prefs = readFileSync(cliStoreFile('PROACTIVE-PREFERENCES.md'), 'utf8');
      const m = prefs.match(/(\d{2}:\d{2})\s*(?:to|-)\s*(\d{2}:\d{2})/);
      if (m) windowStr = m[1] + '-' + m[2];
    } catch {}
    let mcp = { name: '', url: '', protocol: '', enabled: false };
    try {
      const c = JSON.parse(readFileSync(cliStoreFile('nova-powers-mcp-connection.json'), 'utf8'));
      let en = false;
      try { en = /enabled|true|1/i.test(readFileSync(cliStoreFile('nova-powers-mcp-enabled'), 'utf8')); } catch {}
      mcp = { name: c.name || '', url: c.url || '', protocol: c.protocol || '', enabled: en };
    } catch {}
    return respond(res, 200, { model: cfg.ModelOR || '', provider: cfg.Provider || (cfg.ModelOR ? String(cfg.ModelOR).split('/')[0] : ''), progressWindow: windowStr, mcp, voice: null, keys: 'Harlem' });
  }
  if (req.method === 'GET' && path === '/api/term-token') {
    if (process.env.NOVA_NO_TERM_TOKEN === '1') return respond(res, 403, { error: 'Term token disabled (public mode).' });
    const token = readTermToken();
    if (!token) return respond(res, 404, { error: 'No term token on this PC yet.' });
    return respond(res, 200, { token });
  }
  if (path === '/api/phone-steps' && req.method === 'POST') {
    const tok = readTermToken();
    if (!tok || req.headers['x-nova-term-token'] !== tok) return respond(res, 403, { error: 'Bad term token.' });
    let input; try { input = await bodyOf(req); } catch(e) { return respond(res, 400, { error: e.message }); }
    const text = String(input.text || '').trim().slice(0, 500);
    if (!text) return respond(res, 400, { error: 'Empty step text.' });
    const ev = { type: 'phone-step', source: 'phone', kind: String(input.kind || 'step').slice(0, 40), text, at: Date.now() };
    phoneSteps.push(ev); if (phoneSteps.length > 200) phoneSteps.shift();
    publishAll(ev);
    return respond(res, 200, { ok: true });
  }
  if (req.method === 'GET' && path === '/api/phone-steps') {
    return respond(res, 200, { steps: phoneSteps.slice(-50) });
  }
  respond(res, 404, { error: 'Not found.' });
});

export async function startNovaPowersUi() {
  try {
    const healMod = await import('./nova-self-heal.mjs');
    const r = await healMod.NovaSelfHeal.startup();
    if (!r.ok && !r.unavailable) for (const f of r.findings || []) await healMod.NovaSelfHeal.rollback(f.file).catch(() => {});
  } catch {}
  if (!Number.isInteger(port) || port < 1 || port > 65535) throw Error('Invalid NOVA_POWERS_UI_PORT.');
  await new Promise((resolve, reject) => { server.once('error', reject); server.listen(port, '0.0.0.0', resolve); });
  return { server, url: `http://127.0.0.1:${port}/` };
}
if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  startNovaPowersUi().then(({ url }) => console.log(`Nova-Powers interface: ${url}`)).catch(e => { console.error(e.message); process.exitCode = 1; });
}
