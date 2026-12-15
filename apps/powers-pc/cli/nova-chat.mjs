#!/usr/bin/env node
import { createInterface } from 'node:readline';
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { join } from 'node:path';
import { homedir } from 'node:os';
import { createHash } from 'node:crypto';
import https from 'node:https';
import WebSocket from 'ws';

const STORE = join(homedir(), '.nova-cli');
const CFG_FILE = join(STORE, 'terminal-link.json');
mkdirSync(STORE, { recursive: true });

const R = '\x1b[0m', B = '\x1b[1m', D = '\x1b[2m';
const CY = '\x1b[36m', GR = '\x1b[32m', YL = '\x1b[33m', RD = '\x1b[31m';

function load() { try { return JSON.parse(readFileSync(CFG_FILE,'utf8')); } catch { return {}; } }
function save(c) { writeFileSync(CFG_FILE, JSON.stringify(c,null,2),'utf8'); }

const args = process.argv.slice(2);
const getArg = n => { const i = args.indexOf('--'+n); return i>=0 && i+1<args.length ? args[i+1] : null; };

const cfg = load();
if (getArg('host')) { cfg.host = getArg('host'); save(cfg); }
if (getArg('fingerprint')) { cfg.fingerprint = getArg('fingerprint'); save(cfg); }
let pairCode = getArg('pair') || '';
let token = cfg.token || null;

const rl = createInterface({ input: process.stdin, output: process.stdout });
const ask = q => new Promise(r => rl.question(q, r));

const nova = t => console.log(`${CY}${B}Nova${R} ${D}›${R} ${t}`);
const you  = t => console.log(`${GR}${B}You${R}  ${D}›${R} ${t}`);
const sys  = t => console.log(`${D}${t}${R}`);
const step = (title, detail, state) => {
  const ic = state==='done'?`${GR}✓${R}`:state==='fail'?`${RD}✗${R}`:`${YL}⟳${R}`;
  console.log(`  ${ic} ${title}${detail?` ${D}${detail}${R}`:''}`);
};

function pinnedAgent(fp) {
  const exp = fp.replace(/:/g,'').trim().toLowerCase();
  return new https.Agent({ rejectUnauthorized: false, checkServerIdentity: (_h, cert) => {
    const act = createHash('sha256').update(cert.raw).digest('hex');
    if (act !== exp) return new Error('TLS fingerprint mismatch');
  }});
}

let ws = null, thinking = false;

function connect() {
  const url = `wss://${cfg.host}:8765/link`;
  sys(`Connecting to ${cfg.host} ...`);
  const agent = cfg.fingerprint ? pinnedAgent(cfg.fingerprint) : undefined;
  ws = new WebSocket(url, { agent, rejectUnauthorized: false });

  ws.on('open', () => {
    if (token) ws.send(JSON.stringify({ type:'auth', token }));
    else if (pairCode) ws.send(JSON.stringify({ type:'pair', code: pairCode }));
    else sys('Connected — run with --pair <code> to authenticate');
  });

  ws.on('message', raw => {
    try {
      const j = JSON.parse(raw.toString());
      switch (j.type) {
        case 'paired':
          token = j.token; cfg.token = token; save(cfg);
          sys(`${GR}✓ Paired! Token saved.${R}`);
          ws.send(JSON.stringify({ type:'history', conversation_id:'terminal' }));
          break;
        case 'authenticated':
          sys(`${GR}✓ Connected to Nova on PC${R}`);
          ws.send(JSON.stringify({ type:'history', conversation_id:'terminal' }));
          break;
        case 'thinking':
          break;
        case 'step':
          if (thinking) { process.stdout.write('\r\x1b[K'); thinking = false; }
          step(j.title||'Working', j.detail||'', j.state||'running');
          break;
        case 'reply':
          if (thinking) { process.stdout.write('\r\x1b[K'); thinking = false; }
          nova(j.text||'');
          break;
        case 'history':
          if (j.messages) for (const m of j.messages) {
            if (m.role==='user') you(m.text);
            else { if (m.steps) for (const s of m.steps) step(s.title||'',s.detail||'',s.state||'done'); nova(m.text||''); }
          }
          sys('─── ready ───\n');
          break;
        case 'error':
          if (thinking) { process.stdout.write('\r\x1b[K'); thinking = false; }
          if (j.message==='Authentication failed') { token=null; delete cfg.token; save(cfg); sys(`${RD}Auth failed — re-run with --pair <code>${R}`); }
          else console.log(`${RD}Error: ${j.message}${R}`);
          break;
      }
    } catch (e) { sys(`Bad message: ${e.message}`); }
  });

  ws.on('close', () => { sys(`${YL}Disconnected. Reconnecting in 5s...${R}`); setTimeout(connect, 5000); });
  ws.on('error', err => sys(`${RD}${err.message}${R}`));
}

(async () => {
  // If no host provided or default, support local link if host isn't set yet
  if (!cfg.host) {
    const inputHost = await ask(`${YL}Tailscale hostname (press Enter for local 127.0.0.1):${R} `);
    cfg.host = inputHost.trim() || '127.0.0.1';
    save(cfg);
  }
  if (!cfg.fingerprint && cfg.host !== '127.0.0.1' && cfg.host !== 'localhost') {
    cfg.fingerprint = await ask(`${YL}PC TLS SHA-256 fingerprint (press Enter to skip check):${R} `);
    save(cfg);
  }
  if (!token && !pairCode && cfg.host !== '127.0.0.1' && cfg.host !== 'localhost') {
    pairCode = await ask(`${YL}Pairing code (from PC):${R} `);
  }
  connect();

  rl.on('line', line => {
    const t = line.trim();
    if (!t) return;
    if (t==='/quit'||t==='/exit') { ws?.close(); process.exit(0); }
    if (t==='/reconnect') { ws?.close(); connect(); return; }
    if (t==='/status') { sys(`Host: ${cfg.host}  Token: ${token?'saved':'none'}  WS: ${ws?.readyState===1?'open':'closed'}`); return; }
    if (t==='/help') { sys('/status /reconnect /quit'); return; }
    if (!ws||ws.readyState!==1) { sys(`${RD}Not connected${R}`); return; }
    you(t);
    ws.send(JSON.stringify({ type:'chat', conversation_id:'terminal', text: t }));
  });
})();
