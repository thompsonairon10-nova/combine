#!/usr/bin/env node
// Nova Powers CLI — Local tools • MCP • Real work
// Zero dependencies. Node 18+.
// Brain: set OPENROUTER_API_KEY (or NOVA_OPENROUTER_KEY). Model: NOVA_MODEL.
import readline from 'node:readline';
import { spawn, exec } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';

const C = {
  cyan: '\x1b[38;2;24;232;245m', gold: '\x1b[38;2;216;180;90m',
  dim: '\x1b[2m', bold: '\x1b[1m', reset: '\x1b[0m', white: '\x1b[97m',
};
const KEY = process.env.NOVA_OPENROUTER_KEY || process.env.OPENROUTER_API_KEY || '';
const MODEL = process.env.NOVA_MODEL || 'openrouter/auto';
const HOME = path.join(os.homedir(), '.nova-powers');
fs.mkdirSync(HOME, { recursive: true });
const HIST_FILE = path.join(HOME, 'history.json');
const MCP_FILE = path.join(HOME, 'mcp.json');

let history = [];
try { history = JSON.parse(fs.readFileSync(HIST_FILE, 'utf8')); } catch {}
const saveHist = () => fs.writeFileSync(HIST_FILE, JSON.stringify(history.slice(-80), null, 2));

function banner() {
  const spark = Math.random() > 0.5 ? '✦' : '✧';
  console.log(`
${C.cyan}${C.bold}███╗   ██╗ ██████╗ ██╗   ██╗ █████╗     ██████╗  ██████╗ ██╗    ██╗███████╗██████╗ ███████╗
████╗  ██║██╔═══██╗██║   ██║██╔══██╗    ██╔══██╗██╔═══██╗██║    ██║██╔════╝██╔══██╗██╔════╝
██╔██╗ ██║██║   ██║██║   ██║███████║    ██████╔╝██║   ██║██║ █╗ ██║█████╗  ██████╔╝███████╗
██║╚██╗██║██║   ██║╚██╗ ██╔╝██╔══██║    ██╔═══╝ ██║   ██║██║███╗██║██╔══╝  ██╔══██╗╚════██║
██║ ╚████║╚██████╔╝ ╚████╔╝ ██║  ██║    ██║     ╚██████╔╝╚███╔███╔╝███████╗██║  ██║███████║
╚═╝  ╚═══╝ ╚═════╝   ╚═══╝  ╚═╝  ╚═╝    ╚═╝      ╚═════╝  ╚══╝╚══╝ ╚══════╝╚═╝  ╚═╝╚══════╝${C.reset}
${C.gold}━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━${C.reset}
  ${C.white}Local tools${C.reset} ${C.cyan}•${C.reset} ${C.white}MCP${C.reset} ${C.cyan}•${C.reset} ${C.white}Real work${C.reset}   ${C.cyan}${spark}${C.reset}  ${C.dim}${KEY ? `brain: ${MODEL}` : 'no key set — /help'}  •  ${process.cwd()}${C.reset}
`);
}

const rl = readline.createInterface({ input: process.stdin, output: process.stdout });
const ask = (q) => new Promise((r) => rl.question(q, r));
const prompt = () => rl.setPrompt(`${C.cyan}nova ${C.gold}›${C.reset} `);

async function chat(text) {
  if (!KEY) {
    console.log(`${C.gold}No brain key yet.${C.reset} Set it, then talk to me for real:`);
    console.log(`  Windows:  ${C.cyan}setx OPENROUTER_API_KEY "your-key"${C.reset}  (open a new terminal after)`);
    console.log(`  Mac/Linux:${C.cyan} export OPENROUTER_API_KEY="your-key"${C.reset}`);
    return;
  }
  history.push({ role: 'user', content: text });
  process.stdout.write(`${C.dim}Nova is working…${C.reset}\r`);
  try {
    const res = await fetch('https://openrouter.ai/api/v1/chat/completions', {
      method: 'POST',
      headers: { Authorization: `Bearer ${KEY}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({
        model: MODEL, stream: true,
        messages: [
          { role: 'system', content: 'You are Nova, Harlem\'s personal AI. Classy, urban, professional. Plain parts, suggest first, confirm what you did, bring workarounds when blocked — never just nothing. You are running as the Nova Powers CLI on his computer; local tools and MCP are available through slash commands he approves.' },
          ...history.slice(-30),
        ],
      }),
    });
    if (!res.ok) throw new Error(`OpenRouter ${res.status}: ${(await res.text()).slice(0, 300)}`);
    process.stdout.write('\r\x1b[K');
    let out = '';
    const reader = res.body.getReader(); const dec = new TextDecoder(); let buf = '';
    for (;;) {
      const { done, value } = await reader.read(); if (done) break;
      buf += dec.decode(value, { stream: true });
      const lines = buf.split('\n'); buf = lines.pop();
      for (const line of lines) {
        if (!line.startsWith('data: ') || line.includes('[DONE]')) continue;
        try {
          const delta = JSON.parse(line.slice(6)).choices?.[0]?.delta?.content || '';
          out += delta; process.stdout.write(delta);
        } catch {}
      }
    }
    console.log('\n');
    history.push({ role: 'assistant', content: out }); saveHist();
  } catch (e) {
    process.stdout.write('\r\x1b[K');
    console.log(`${C.gold}Brain road failed, plainly:${C.reset} ${e.message}`);
    console.log(`${C.dim}Workaround: check the key/model, or use local tools below — /ls /read /run still work.${C.reset}\n`);
    history.pop();
  }
}

// --- MCP (stdio JSON-RPC) ---
function mcpServers() {
  try { return JSON.parse(fs.readFileSync(MCP_FILE, 'utf8')).servers || {}; } catch { return {}; }
}
function mcpCall(server, method, params) {
  return new Promise((resolve, reject) => {
    const cfg = mcpServers()[server];
    if (!cfg) return reject(new Error(`No MCP server named "${server}" in ${MCP_FILE}`));
    const proc = spawn(cfg.command, cfg.args || [], { stdio: ['pipe', 'pipe', 'inherit'], env: { ...process.env, ...(cfg.env || {}) } });
    let buf = '', id = 0; const pending = new Map();
    proc.stdout.on('data', (d) => {
      buf += d;
      let i;
      while ((i = buf.indexOf('\n')) >= 0) {
        const line = buf.slice(0, i); buf = buf.slice(i + 1);
        if (!line.trim()) continue;
        try {
          const msg = JSON.parse(line);
          if (msg.id != null && pending.has(msg.id)) { pending.get(msg.id)(msg); pending.delete(msg.id); }
        } catch {}
      }
    });
    const send = (method, params) => new Promise((r) => {
      const myId = ++id; pending.set(myId, r);
      proc.stdin.write(JSON.stringify({ jsonrpc: '2.0', id: myId, method, params }) + '\n');
    });
    (async () => {
      await send('initialize', { protocolVersion: '2024-11-05', capabilities: {}, clientInfo: { name: 'nova-powers-cli', version: '1.0.0' } });
      proc.stdin.write(JSON.stringify({ jsonrpc: '2.0', method: 'notifications/initialized' }) + '\n');
      const res = await send(method, params);
      proc.kill();
      if (res.error) reject(new Error(JSON.stringify(res.error))); else resolve(res.result);
    })().catch((e) => { proc.kill(); reject(e); });
    setTimeout(() => { proc.kill(); reject(new Error('MCP timed out after 60s')); }, 60000);
  });
}

async function handle(line) {
  const text = line.trim();
  if (!text) return;
  if (!text.startsWith('/')) return chat(text);
  const [cmd, ...rest] = text.slice(1).split(/\s+/);
  const arg = rest.join(' ');
  switch (cmd.toLowerCase()) {
    case 'help':
      console.log(`
${C.cyan}${C.bold}Nova Powers CLI${C.reset}
  ${C.white}just type${C.reset}            talk to Nova (needs OPENROUTER_API_KEY)
  ${C.cyan}/ls [folder]${C.reset}         list files        ${C.cyan}/read <file>${C.reset}   show a file
  ${C.cyan}/run <command>${C.reset}       run a command (asks first)
  ${C.cyan}/pwd${C.reset}  ${C.cyan}/cd <folder>${C.reset}    where you are / move
  ${C.cyan}/mcp${C.reset}                 list MCP servers  ${C.cyan}/mcp tools <server>${C.reset}
  ${C.cyan}/mcp call <server> <tool> {json}${C.reset}
  ${C.cyan}/model <id>${C.reset}          switch model      ${C.cyan}/clear${C.reset}  clear chat memory
  ${C.cyan}/exit${C.reset}                leave
${C.dim}MCP servers live in ${MCP_FILE} — {"servers":{"name":{"command":"npx","args":["-y","pkg"]}}}${C.reset}
`);
      break;
    case 'exit': case 'quit': rl.close(); process.exit(0);
    case 'pwd': console.log(process.cwd()); break;
    case 'cd': try { process.chdir(path.resolve(arg.replace(/^~(?=$|[\\/])/, os.homedir()))); console.log(process.cwd()); } catch (e) { console.log(e.message); } break;
    case 'ls': {
      const dir = path.resolve(arg || '.');
      for (const e of fs.readdirSync(dir, { withFileTypes: true }).sort((a, b) => a.name.localeCompare(b.name)))
        console.log(e.isDirectory() ? `${C.cyan}${e.name}/${C.reset}` : e.name);
      break;
    }
    case 'read': console.log(fs.readFileSync(path.resolve(arg), 'utf8').slice(0, 20000)); break;
    case 'run': {
      const yes = await ask(`${C.gold}Run this?${C.reset} ${arg}  [y/N] `);
      if (!/^y/i.test(yes)) { console.log('Not run.'); break; }
      await new Promise((r) => exec(arg, { cwd: process.cwd(), maxBuffer: 4 * 1024 * 1024 }, (err, stdout, stderr) => {
        if (stdout) process.stdout.write(stdout);
        if (stderr) process.stderr.write(stderr);
        if (err) console.log(`${C.gold}exit ${err.code}${C.reset}`);
        r();
      }));
      break;
    }
    case 'model': if (arg) { process.env.NOVA_MODEL = arg; console.log(`Model for this session: ${arg} ${C.dim}(set NOVA_MODEL to keep it)${C.reset}`); } else console.log(MODEL); break;
    case 'clear': history = []; saveHist(); console.log('Chat memory cleared.'); break;
    case 'mcp': {
      const [sub, server, tool, ...jsonParts] = rest;
      try {
        if (!sub) {
          const names = Object.keys(mcpServers());
          console.log(names.length ? names.map((n) => `  ${C.cyan}${n}${C.reset}`).join('\n') : `No MCP servers yet. Add them in ${MCP_FILE}`);
        } else if (sub === 'tools') {
          const r = await mcpCall(server, 'tools/list', {});
          for (const t of r.tools || []) console.log(`  ${C.cyan}${t.name}${C.reset} ${C.dim}${t.description || ''}${C.reset}`);
        } else if (sub === 'call') {
          const yes = await ask(`${C.gold}Call ${server}.${tool}?${C.reset} [y/N] `);
          if (!/^y/i.test(yes)) { console.log('Not called.'); break; }
          const r = await mcpCall(server, 'tools/call', { name: tool, arguments: jsonParts.length ? JSON.parse(jsonParts.join(' ')) : {} });
          console.log(JSON.stringify(r, null, 2).slice(0, 12000));
        } else console.log('Use /mcp, /mcp tools <server>, or /mcp call <server> <tool> {json}');
      } catch (e) { console.log(`${C.gold}MCP:${C.reset} ${e.message}`); }
      break;
    }
    default: console.log(`Unknown command /${cmd} — /help shows the doors.`);
  }
}

banner();
prompt(); rl.prompt();
rl.on('line', async (line) => { await handle(line).catch((e) => console.log(e.message)); prompt(); rl.prompt(); });
rl.on('close', () => { console.log(`\n${C.cyan}Nova out. ✦${C.reset}`); process.exit(0); });
