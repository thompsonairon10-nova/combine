#!/usr/bin/env node
/**
 * SisterAppForge - full-stack app building for local Nova.
 *
 * Scaffolds real projects on disk (static, Express API, Vite+React,
 * Next.js, or a combined fullstack app), installs their dependencies,
 * runs their dev server with captured logs, builds them, smoke-tests
 * the running URL, and commits to git. Nothing here is a mock: the
 * project it creates runs with `node`/`npm` on this machine.
 *
 * Dev servers are kept in a process table so Nova can start one, work
 * on the app, read its logs, and stop it in later turns.
 */
import { spawn } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, readdirSync, statSync, writeFileSync } from 'node:fs';
import { dirname, isAbsolute, join, resolve } from 'node:path';
import { homedir } from 'node:os';

const ROOT = process.env.NOVA_PROJECTS || join(homedir(), 'NovaProjects');
const MAX_LOG = 24_000;
const servers = new Map(); // dir -> { child, port, logs, startedAt, script }
const npmCmd = process.platform === 'win32' ? 'npm.cmd' : 'npm';

function projectDir(name) {
  const raw = String(name || '').trim();
  if (!raw) throw new Error('A project name is required.');
  if (isAbsolute(raw)) return raw;
  return join(ROOT, raw.replace(/[^a-zA-Z0-9._-]+/g, '-'));
}

function write(dir, rel, body) {
  const file = join(dir, rel);
  mkdirSync(dirname(file), { recursive: true });
  writeFileSync(file, body.replace(/\r\n/g, '\n'), 'utf8');
}

function run(cmd, args, { cwd, timeout = 300_000 } = {}) {
  return new Promise(resolve => {
    const child = spawn(cmd, args, { cwd, shell: process.platform === 'win32', windowsHide: true });
    let out = '';
    const timer = setTimeout(() => { try { child.kill(); } catch { /* gone */ } }, timeout);
    child.stdout?.on('data', d => { out += d.toString(); });
    child.stderr?.on('data', d => { out += d.toString(); });
    child.on('close', code => {
      clearTimeout(timer);
      const text = out.trim();
      resolve({
        ok: code === 0,
        code,
        output: text.length > MAX_LOG ? `${text.slice(0, MAX_LOG)}\n…[truncated]` : text,
      });
    });
    child.on('error', err => { clearTimeout(timer); resolve({ ok: false, code: -1, output: err.message }); });
  });
}

const TEMPLATES = {
  static: {
    files: {
      'package.json': JSON.stringify({
        name: 'nova-static-app', private: true, version: '0.1.0',
        scripts: { dev: 'node server.js', start: 'node server.js' },
      }, null, 2),
      'server.js': `import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { extname, join } from 'node:path';

const PORT = process.env.PORT || 3000;
const types = { '.html': 'text/html', '.css': 'text/css', '.js': 'text/javascript', '.json': 'application/json', '.svg': 'image/svg+xml' };

createServer(async (req, res) => {
  const url = req.url === '/' ? '/index.html' : req.url.split('?')[0];
  try {
    const body = await readFile(join('public', url));
    res.writeHead(200, { 'content-type': types[extname(url)] || 'text/plain' });
    res.end(body);
  } catch {
    res.writeHead(404, { 'content-type': 'text/plain' });
    res.end('Not found');
  }
}).listen(PORT, () => console.log('http://localhost:' + PORT));
`,
      'public/index.html': `<!doctype html>
<html lang="en">
<head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Nova App</title><link rel="stylesheet" href="/style.css"></head>
<body><main><h1>Nova App</h1><p>Built by Nova on the PC.</p><button id="go">Click me</button></main><script src="/app.js"></script></body>
</html>
`,
      'public/style.css': 'body{margin:0;font-family:system-ui,sans-serif;background:#0b0d12;color:#e8ecf4;display:grid;place-items:center;min-height:100vh}main{text-align:center}button{padding:.7rem 1.2rem;border-radius:.6rem;border:0;background:#4f7cff;color:#fff;font-size:1rem;cursor:pointer}',
      'public/app.js': "document.getElementById('go').addEventListener('click', () => alert('It works.'));",
      'README.md': '# Nova App\n\n`npm run dev` then open the printed URL.\n',
    },
  },

  express: {
    files: {
      'package.json': JSON.stringify({
        name: 'nova-express-api', private: true, version: '0.1.0', type: 'module',
        scripts: { dev: 'node --watch server.js', start: 'node server.js' },
      }, null, 2),
      'server.js': `import express from 'express';
import { json } from 'express';

const app = express();
app.use(json());

const items = [{ id: 1, name: 'First item' }];

app.get('/api/health', (req, res) => res.json({ ok: true, uptime: process.uptime() }));
app.get('/api/items', (req, res) => res.json(items));
app.post('/api/items', (req, res) => {
  const item = { id: items.length + 1, name: String(req.body?.name || 'Untitled') };
  items.push(item);
  res.status(201).json(item);
});
app.get('/', (req, res) => res.type('html').send('<h1>Nova API</h1><p>Try <a href="/api/items">/api/items</a></p>'));

const port = process.env.PORT || 3000;
app.listen(port, () => console.log('http://localhost:' + port));
`,
      'README.md': '# Nova Express API\n\n`npm install` then `npm run dev`.\n\n- GET /api/health\n- GET /api/items\n- POST /api/items {name}\n',
    },
  },

  'vite-react': {
    files: {
      'package.json': JSON.stringify({
        name: 'nova-vite-react', private: true, version: '0.1.0', type: 'module',
        scripts: { dev: 'vite --host', build: 'vite build', preview: 'vite preview --host' },
        dependencies: { react: '^18.3.1', 'react-dom': '^18.3.1' },
        devDependencies: { vite: '^5.4.0', '@vitejs/plugin-react': '^4.3.1' },
      }, null, 2),
      'vite.config.js': `import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
export default defineConfig({ plugins: [react()], server: { port: 3000 } });
`,
      'index.html': `<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Nova React</title></head>
<body><div id="root"></div><script type="module" src="/src/main.jsx"></script></body></html>
`,
      'src/main.jsx': `import React from 'react';
import { createRoot } from 'react-dom/client';
import App from './App.jsx';
import './index.css';

createRoot(document.getElementById('root')).render(<React.StrictMode><App /></React.StrictMode>);
`,
      'src/App.jsx': `import { useState } from 'react';

export default function App() {
  const [count, setCount] = useState(0);
  return (
    <main>
      <h1>Nova React</h1>
      <button onClick={() => setCount(c => c + 1)}>count is {count}</button>
    </main>
  );
}
`,
      'src/index.css': 'body{margin:0;font-family:system-ui,sans-serif;background:#0b0d12;color:#e8ecf4;display:grid;place-items:center;min-height:100vh}button{padding:.7rem 1.2rem;border-radius:.6rem;border:0;background:#4f7cff;color:#fff;font-size:1rem;cursor:pointer}',
      'README.md': '# Nova Vite + React\n\n`npm install` then `npm run dev`.\n',
    },
  },

  fullstack: {
    files: {
      'package.json': JSON.stringify({
        name: 'nova-fullstack', private: true, version: '0.1.0', type: 'module',
        scripts: { dev: 'node server.js', start: 'node server.js' },
        dependencies: { express: '^4.21.0' },
      }, null, 2),
      'server.js': `import express from 'express';
import { join } from 'node:path';

const app = express();
app.use(express.json());
app.use(express.static('public'));

const notes = [{ id: 1, text: 'First note' }];

app.get('/api/health', (req, res) => res.json({ ok: true }));
app.get('/api/notes', (req, res) => res.json(notes));
app.post('/api/notes', (req, res) => {
  const note = { id: notes.length + 1, text: String(req.body?.text || '') };
  notes.push(note);
  res.status(201).json(note);
});
app.delete('/api/notes/:id', (req, res) => {
  const i = notes.findIndex(n => n.id === Number(req.params.id));
  if (i >= 0) notes.splice(i, 1);
  res.status(204).end();
});
app.get('*', (req, res) => res.sendFile(join(process.cwd(), 'public', 'index.html')));

const port = process.env.PORT || 3000;
app.listen(port, () => console.log('http://localhost:' + port));
`,
      'public/index.html': `<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Nova Fullstack</title><link rel="stylesheet" href="/style.css"></head>
<body>
<main>
  <h1>Notes</h1>
  <form id="f"><input id="t" placeholder="New note" autocomplete="off"><button>Add</button></form>
  <ul id="list"></ul>
</main>
<script>
const list = document.getElementById('list');
async function load() {
  const notes = await (await fetch('/api/notes')).json();
  list.innerHTML = notes.map(n => '<li data-id="' + n.id + '">' + n.text + ' <button aria-label="delete">×</button></li>').join('');
}
document.getElementById('f').addEventListener('submit', async e => {
  e.preventDefault();
  const t = document.getElementById('t');
  if (!t.value.trim()) return;
  await fetch('/api/notes', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ text: t.value }) });
  t.value = ''; load();
});
list.addEventListener('click', async e => {
  if (e.target.tagName !== 'BUTTON') return;
  await fetch('/api/notes/' + e.target.closest('li').dataset.id, { method: 'DELETE' });
  load();
});
load();
</script>
</body></html>
`,
      'public/style.css': 'body{margin:0;font-family:system-ui,sans-serif;background:#0b0d12;color:#e8ecf4}main{max-width:34rem;margin:4rem auto;padding:0 1rem}form{display:flex;gap:.5rem}input{flex:1;padding:.6rem;border-radius:.5rem;border:1px solid #2a3142;background:#12161f;color:inherit}button{padding:.6rem 1rem;border-radius:.5rem;border:0;background:#4f7cff;color:#fff;cursor:pointer}ul{padding:0}li{display:flex;justify-content:space-between;padding:.6rem;border-bottom:1px solid #222a3a}',
      'README.md': '# Nova Fullstack\n\nExpress API + static front end on one port.\n\n`npm install` then `npm run dev`.\n\n- GET/POST /api/notes\n- DELETE /api/notes/:id\n',
    },
  },

  next: {
    files: {
      'package.json': JSON.stringify({
        name: 'nova-next-app', private: true, version: '0.1.0',
        scripts: { dev: 'next dev -p 3000', build: 'next build', start: 'next start -p 3000' },
        dependencies: { next: '^14.2.5', react: '^18.3.1', 'react-dom': '^18.3.1' },
      }, null, 2),
      'app/layout.js': `export const metadata = { title: 'Nova Next' };
export default function RootLayout({ children }) {
  return (<html lang="en"><body style={{ margin: 0, fontFamily: 'system-ui', background: '#0b0d12', color: '#e8ecf4' }}>{children}</body></html>);
}
`,
      'app/page.js': `export default function Home() {
  return (<main style={{ display: 'grid', placeItems: 'center', minHeight: '100vh' }}><h1>Nova Next</h1></main>);
}
`,
      'README.md': '# Nova Next\n\n`npm install` then `npm run dev`.\n',
    },
  },
};

export const SisterAppForge = {
  templates() {
    return { ok: true, output: Object.keys(TEMPLATES).join(', ') };
  },

  /** Create a project from a template (files on disk, no network). */
  async create(name, { template = 'fullstack', dir = '' } = {}) {
    const kind = String(template || 'fullstack').toLowerCase();
    const tpl = TEMPLATES[kind];
    if (!tpl) return { ok: false, error: `Unknown template "${template}". Available: ${Object.keys(TEMPLATES).join(', ')}.` };
    let target;
    try { target = dir ? projectDir(dir) : projectDir(name); } catch (e) { return { ok: false, error: e.message }; }
    if (existsSync(join(target, 'package.json'))) return { ok: false, error: `A project already exists at ${target}.` };
    try {
      for (const [rel, body] of Object.entries(tpl.files)) write(target, rel, body);
      return {
        ok: true,
        dir: target,
        template: kind,
        output: `Created ${kind} project at ${target}\nNext: app_forge install, then app_forge dev.`,
      };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  async install(name) {
    let dir;
    try { dir = projectDir(name); } catch (e) { return { ok: false, error: e.message }; }
    if (!existsSync(join(dir, 'package.json'))) return { ok: false, error: `No package.json in ${dir}.` };
    const res = await run(npmCmd, ['install', '--no-audit', '--no-fund'], { cwd: dir, timeout: 600_000 });
    return { ...res, dir, output: res.ok ? `Dependencies installed in ${dir}.\n${res.output}` : res.output };
  },

  async build(name) {
    let dir;
    try { dir = projectDir(name); } catch (e) { return { ok: false, error: e.message }; }
    if (!existsSync(join(dir, 'package.json'))) return { ok: false, error: `No package.json in ${dir}.` };
    const res = await run(npmCmd, ['run', 'build'], { cwd: dir, timeout: 600_000 });
    return { ...res, dir, output: res.ok ? `Build finished in ${dir}.\n${res.output}` : res.output };
  },

  /** Start the project's dev script and keep it running in the background. */
  async dev(name, { port = 3000, script = 'dev' } = {}) {
    let dir;
    try { dir = projectDir(name); } catch (e) { return { ok: false, error: e.message }; }
    if (!existsSync(join(dir, 'package.json'))) return { ok: false, error: `No package.json in ${dir}.` };
    const existing = servers.get(dir);
    if (existing?.child && existing.child.exitCode === null) {
      return { ok: true, dir, port: existing.port, output: `Already running on http://localhost:${existing.port}` };
    }
    const child = spawn(npmCmd, ['run', script, '--', '--port', String(port)], {
      cwd: dir, shell: process.platform === 'win32', windowsHide: true,
      env: { ...process.env, PORT: String(port) },
    });
    const entry = { child, port: Number(port), logs: '', startedAt: Date.now(), script };
    const append = d => { entry.logs = (entry.logs + d.toString()).slice(-MAX_LOG); };
    child.stdout?.on('data', append);
    child.stderr?.on('data', append);
    child.on('close', code => { entry.logs += `\n[exited ${code}]`; entry.child = null; });
    servers.set(dir, entry);
    await new Promise(r => setTimeout(r, 2500));
    return {
      ok: child.exitCode === null,
      dir,
      port: entry.port,
      output: child.exitCode === null
        ? `Started ${script} for ${dir} on http://localhost:${entry.port}\n${entry.logs.slice(-1500)}`
        : `Dev server exited immediately.\n${entry.logs.slice(-2000)}`,
    };
  },

  async stop(name) {
    let dir;
    try { dir = projectDir(name); } catch (e) { return { ok: false, error: e.message }; }
    const entry = servers.get(dir);
    if (!entry?.child) return { ok: false, error: `No running dev server for ${dir}.` };
    try { entry.child.kill(); } catch { /* already gone */ }
    servers.delete(dir);
    return { ok: true, dir, output: `Stopped dev server for ${dir}.` };
  },

  async logs(name, { tail = 4000 } = {}) {
    let dir;
    try { dir = projectDir(name); } catch (e) { return { ok: false, error: e.message }; }
    const entry = servers.get(dir);
    if (!entry) return { ok: false, error: `No dev server recorded for ${dir}.` };
    return { ok: true, dir, port: entry.port, running: Boolean(entry.child), output: entry.logs.slice(-Math.max(500, Number(tail) || 4000)) || '(no output yet)' };
  },

  async running() {
    const rows = [...servers.entries()].map(([dir, e]) => `${e.child ? '●' : '○'} ${dir} → http://localhost:${e.port}`);
    return { ok: true, output: rows.join('\n') || '(no projects running)' };
  },

  /** HTTP smoke test of a running app. */
  async test(url = 'http://localhost:3000', { expectStatus = 200 } = {}) {
    const target = String(url || '').includes('://') ? String(url) : `http://${url}`;
    try {
      const started = Date.now();
      const res = await fetch(target, { signal: AbortSignal.timeout(15_000) });
      const body = await res.text();
      const title = (body.match(/<title>([^<]*)<\/title>/i) || [])[1] || '';
      return {
        ok: res.status === Number(expectStatus),
        status: res.status,
        ms: Date.now() - started,
        bytes: body.length,
        title,
        output: `${target} → ${res.status} in ${Date.now() - started} ms · ${body.length} bytes${title ? ` · "${title}"` : ''}`,
      };
    } catch (e) {
      return { ok: false, error: e.message, output: `${target} → ${e.message}` };
    }
  },

  /** Fetch a JSON endpoint — handy for checking an API after a change. */
  async api(url, { method = 'GET', body = null } = {}) {
    const target = String(url || '').includes('://') ? String(url) : `http://${url}`;
    try {
      const res = await fetch(target, {
        method: String(method).toUpperCase(),
        headers: body ? { 'content-type': 'application/json' } : undefined,
        body: body ? JSON.stringify(body) : undefined,
        signal: AbortSignal.timeout(15_000),
      });
      const text = await res.text();
      return { ok: res.ok, status: res.status, output: `${res.status} ${res.statusText}\n${text.slice(0, 20_000)}` };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  async git(name, message = 'Update from Nova') {
    let dir;
    try { dir = projectDir(name); } catch (e) { return { ok: false, error: e.message }; }
    if (!existsSync(dir)) return { ok: false, error: `No project at ${dir}.` };
    if (!existsSync(join(dir, '.git'))) await run('git', ['init'], { cwd: dir });
    await run('git', ['add', '-A'], { cwd: dir });
    const res = await run('git', ['commit', '-m', message], { cwd: dir });
    return { ...res, dir, output: res.ok ? `Committed in ${dir}.` : res.output };
  },

  async files(name, { depth = 2 } = {}) {
    let dir;
    try { dir = projectDir(name); } catch (e) { return { ok: false, error: e.message }; }
    if (!existsSync(dir)) return { ok: false, error: `No project at ${dir}.` };
    const lines = [];
    const walk = (p, level) => {
      if (level > depth) return;
      for (const name of readdirSync(p).filter(n => n !== 'node_modules' && n !== '.git').sort()) {
        const full = join(p, name);
        const isDir = statSync(full).isDirectory();
        lines.push(`${'  '.repeat(level)}${isDir ? '/' : ''}${name}`);
        if (isDir) walk(full, level + 1);
      }
    };
    walk(dir, 0);
    return { ok: true, dir, output: `${dir}\n${lines.join('\n')}` };
  },

  async read(name, file) {
    let dir;
    try { dir = projectDir(name); } catch (e) { return { ok: false, error: e.message }; }
    const full = resolve(dir, String(file || ''));
    if (!full.startsWith(resolve(dir))) return { ok: false, error: 'Path escapes the project.' };
    try {
      const body = readFileSync(full, 'utf8');
      return { ok: true, path: full, output: body.slice(0, 40_000) };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  async writeFile(name, file, content) {
    let dir;
    try { dir = projectDir(name); } catch (e) { return { ok: false, error: e.message }; }
    const full = resolve(dir, String(file || ''));
    if (!full.startsWith(resolve(dir))) return { ok: false, error: 'Path escapes the project.' };
    try {
      write(dir, String(file), String(content ?? ''));
      return { ok: true, path: full, output: `Wrote ${full}.` };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },
};
