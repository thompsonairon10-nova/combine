#!/usr/bin/env node
/**
 * SisterEngines — named high-level workflows over Nova's hands.
 *
 * learning   research a topic or read exact URLs, full text, save notes
 * building   scaffold → install → build/serve → smoke-test an app
 * debugging  pull device/app state, crash buffer, and recent log
 * coding     syntax-check, audit, or surgically edit real source
 * cloning    site / repo / self / APK / directory / file
 *
 * Every run writes what it learned into SisterMind, so the next session
 * starts from the result instead of from zero.
 */
import { existsSync, mkdirSync, cpSync, copyFileSync, statSync, readdirSync } from 'node:fs';
import { join, dirname, isAbsolute, basename } from 'node:path';
import { homedir } from 'node:os';
import { fileURLToPath } from 'node:url';
import { execFile } from 'node:child_process';
import { SisterMind } from './nova-mind.mjs';
import { SisterBrowser } from './nova-browser.mjs';
import { SisterAppForge } from './nova-appforge.mjs';
import { SisterPhoneDebug } from './nova-phone-debug.mjs';
import { SisterComputer } from './nova-computer.mjs';
import { SisterTools } from './nova-tools.mjs';
import { GrandmasterEngine } from './nova-grandmaster.mjs';

const HERE = dirname(fileURLToPath(import.meta.url));
const CLONES = join(homedir(), '.nova-cli', 'clones');

function adbBinary() {
  const candidates = [
    process.env.ADB,
    join(homedir(), '.nova-cli', 'platform-tools', 'adb.exe'),
    join(homedir(), 'AppData', 'Local', 'Android', 'Sdk', 'platform-tools', 'adb.exe'),
  ].filter(Boolean);
  return candidates.find(p => existsSync(p)) || 'adb';
}
function adb(args, { timeout = 120_000 } = {}) {
  return new Promise(resolve => {
    execFile(adbBinary(), args, { timeout, windowsHide: true, encoding: 'utf8', maxBuffer: 32 * 1024 * 1024 }, (err, stdout, stderr) => {
      resolve({ ok: !err, output: String(err ? (stderr || stdout || err.message) : stdout || '').trim() });
    });
  });
}
const asList = v => Array.isArray(v) ? v : v ? [v] : [];

/** Learning engine: read full sources (never summaries) and keep notes. */
async function learning({ topic = '', urls = [], query = '', maxUrls = 5 } = {}) {
  const subject = String(topic || query || '').trim() || 'research';
  const sources = asList(urls).map(String).filter(Boolean);
  const notes = [];
  const results = [];
  if (sources.length) {
    for (const url of sources.slice(0, Math.max(1, Number(maxUrls) || 5))) {
      const r = await SisterBrowser.readFull(url, { save: true, all: false, tags: ['learning', subject] });
      results.push(`${url} → ${r.ok ? `${r.chars} chars, note ${r.noteId}` : `FAILED ${r.error}`}`);
      if (r.ok) notes.push({ url, noteId: r.noteId, file: r.file, chars: r.chars });
    }
  } else {
    const search = await SisterTools.search_web(subject);
    const body = String(search.output || search.error || '').trim();
    const saved = SisterMind.note(`${subject} — research`, body, { tags: ['learning', 'research', subject], source: 'web' });
    results.push(`web research → ${body.length} chars, note ${saved.id}`);
    notes.push({ noteId: saved.id, file: saved.file, chars: body.length });
  }
  SisterMind.remember(`learned:${subject.toLowerCase().replace(/[^a-z0-9]+/g, '-').slice(0, 60)}`, { subject, notes, ts: new Date().toISOString() }, { tags: ['learning'], source: 'engine' });
  return {
    ok: notes.length > 0,
    engine: 'learning',
    notes,
    output: `Learning: ${subject}\n${results.join('\n')}`,
  };
}

/** Building engine: scaffold, install, build or serve, smoke test. */
async function building({ project = '', template = 'fullstack', dir = '', port = 3000, install = true, dev = true, build = false, test = true } = {}) {
  const name = String(project || '').trim();
  if (!name) return { ok: false, engine: 'building', error: 'building needs a project name.' };
  const steps = [];
  const push = (label, r) => {
    steps.push(`${r?.ok === false ? '✗' : '✓'} ${label}${r?.output ? ` → ${String(r.output).replace(/\s+/g, ' ').slice(0, 240)}` : ''}${r?.error ? ` → ${r.error}` : ''}`);
    return r;
  };
  const created = push('create', await SisterAppForge.create(name, { template, dir }));
  if (!created.ok) return { ok: false, engine: 'building', output: steps.join('\n'), steps };
  if (install) push('install', await SisterAppForge.install(name));
  if (build) push('build', await SisterAppForge.build(name));
  if (dev) {
    const served = push('dev', await SisterAppForge.dev(name, { port }));
    if (served.ok && test) {
      push('test', await SisterAppForge.test(`http://localhost:${port}`));
      push('api', await SisterAppForge.api(`http://localhost:${port}/api/notes`));
    }
  }
  const ok = !steps.some(l => l.startsWith('✗'));
  SisterMind.remember(`built:${name}`, { name, template, port, steps }, { tags: ['building', 'app'], source: 'engine' });
  return { ok, engine: 'building', output: `Building ${name}\n${steps.join('\n')}`, steps };
}

/** Debugging engine: one-shot device/app diagnosis with the crash buffer. */
async function debugging({ pkg = 'com.nova.agent', lines = 250, save = true } = {}) {
  const diag = await SisterPhoneDebug.diagnose(pkg, { lines });
  if (!diag.ok) return { ok: false, engine: 'debugging', error: diag.error || diag.output };
  const crashLines = String(diag.crash || '').split(/\r?\n/).filter(l => /FATAL|Exception|Error|ANR|com\.nova\.agent/i.test(l)).slice(-80).join('\n');
  let saved = null;
  if (save) {
    saved = SisterMind.note(`${pkg} — diagnosis ${new Date().toISOString().slice(0, 16)}`, `${diag.summary}\n\n--- CRASH FILTER ---\n${crashLines || '(no matching crash lines)'}\n`, { tags: ['debugging', 'phone', pkg], source: 'phone' });
  }
  SisterMind.remember('last_debug:' + pkg, { pkg, at: new Date().toISOString(), noteId: saved?.id || '' }, { tags: ['debugging'], source: 'engine' });
  return {
    ok: true,
    engine: 'debugging',
    summary: diag.summary,
    crash: crashLines,
    noteId: saved?.id || '',
    output: `Debugging ${pkg}\n${diag.summary.split(/\r?\n/).slice(0, 8).join('\n')}\nCrash lines: ${crashLines ? crashLines.split('\n').length : 0}${saved ? `\nSaved: ${saved.file}` : ''}`,
  };
}

/** Coding engine: audit, syntax gate, or a real surgical edit. */
async function coding({ path = '', target = '', replacement = '', audit = false, verify = true, note = true } = {}) {
  const file = String(path || '').trim();
  if (!file) return { ok: false, engine: 'coding', error: 'coding needs a file path.' };
  const out = [];
  let result = { ok: true };
  if (verify) result = await GrandmasterEngine.verifySyntax(file);
  if (result.ok) out.push('✓ syntax');
  else out.push(`✗ syntax → ${result.error || result.output || 'failed'}`);
  if (result.ok && target && replacement !== undefined && replacement !== null && replacement !== '') {
    const edit = await GrandmasterEngine.surgicalEdit(file, target, replacement);
    result = edit;
    out.push(`${edit.ok ? '✓' : '✗'} surgical edit${edit.error ? ` → ${edit.error}` : ''}`);
  }
  if (audit) {
    const a = await GrandmasterEngine.auditCode(file);
    out.push(`${a.ok === false ? '✗' : '✓'} audit${a.output ? ` → ${String(a.output).slice(0, 400)}` : ''}`);
    result = a.ok === false ? a : result;
  }
  if (note) {
    SisterMind.note(`code — ${basename(file)}`, `File: ${file}\n\n${out.join('\n')}\n\n${JSON.stringify(result, null, 2).slice(0, 6000)}`, { tags: ['coding', 'audit'], source: 'engine' });
  }
  return { ok: result.ok !== false, engine: 'coding', output: `Coding ${file}\n${out.join('\n')}`, result };
}

/** Clone engine: website, git repo, this codebase, phone APK, dir or file. */
async function cloning({ what = 'site', target = '', dir = '', maxAssets = 300 } = {}) {
  const kind = String(what || 'site').toLowerCase();
  mkdirSync(CLONES, { recursive: true });
  if (kind === 'site' || kind === 'website' || kind === 'web') {
    const r = await SisterBrowser.cloneSite(target, { dir, maxAssets });
    if (r.ok) SisterMind.remember(`clone:site:${target}`, { target, dir: r.dir, assets: r.assets }, { tags: ['clone', 'site'], source: 'engine' });
    return { ...r, engine: 'cloning', what: 'site' };
  }
  if (kind === 'repo' || kind === 'git') {
    const dest = dir ? (isAbsolute(dir) ? dir : join(CLONES, dir)) : join(CLONES, basename(String(target)).replace(/\.git$/i, '') || `repo-${Date.now().toString(36)}`);
    const r = await SisterComputer.exec(`git clone ${JSON.stringify(String(target))} ${JSON.stringify(dest)}`, { timeout: 300_000 });
    if (r.ok) SisterMind.remember(`clone:repo:${target}`, { target, dir: dest }, { tags: ['clone', 'repo'], source: 'engine' });
    return { ok: r.ok, engine: 'cloning', what: 'repo', dir: dest, output: r.output };
  }
  if (kind === 'self' || kind === 'nova') {
    const dest = dir ? (isAbsolute(dir) ? dir : join(CLONES, dir)) : join(CLONES, `nova-self-${new Date().toISOString().replace(/[:.]/g, '-')}`);
    mkdirSync(dest, { recursive: true });
    const files = readdirSync(HERE).filter(f => f.endsWith('.mjs') || f === 'package.json' || f === 'README.md');
    for (const f of files) copyFileSync(join(HERE, f), join(dest, f));
    SisterMind.remember('clone:self:last', { dir: dest, files: files.length, at: new Date().toISOString() }, { tags: ['clone', 'self'], source: 'engine' });
    return { ok: true, engine: 'cloning', what: 'self', dir: dest, files: files.length, output: `Cloned ${files.length} Nova module(s) to ${dest}` };
  }
  if (kind === 'apk' || kind === 'android') {
    const pkg = String(target || 'com.nova.agent');
    const dest = dir ? (isAbsolute(dir) ? dir : join(CLONES, dir)) : join(CLONES, 'apk');
    mkdirSync(dest, { recursive: true });
    const paths = await adb(['shell', 'pm', 'path', pkg]);
    const apkPath = (paths.output.match(/package:(.+\.apk)/) || [])[1];
    if (!apkPath) return { ok: false, engine: 'cloning', what: 'apk', error: `Could not find the APK path for ${pkg}: ${paths.output}` };
    const file = join(dest, `${pkg}.apk`);
    const pull = await adb(['pull', apkPath.trim(), file]);
    return {
      ok: pull.ok,
      engine: 'cloning',
      what: 'apk',
      file,
      output: pull.ok ? `Pulled ${pkg} APK to ${file}` : `APK pull failed: ${pull.output}`,
    };
  }
  if (kind === 'dir' || kind === 'folder') {
    const src = String(target || '').trim();
    if (!src || !existsSync(src)) return { ok: false, engine: 'cloning', what: 'dir', error: `No directory at ${src}` };
    const dest = dir ? (isAbsolute(dir) ? dir : join(CLONES, dir)) : join(CLONES, `${basename(src)}-${Date.now().toString(36)}`);
    cpSync(src, dest, { recursive: true });
    return { ok: true, engine: 'cloning', what: 'dir', dir: dest, output: `Copied ${src} → ${dest}` };
  }
  if (kind === 'file') {
    const src = String(target || '').trim();
    if (!src || !existsSync(src) || !statSync(src).isFile()) return { ok: false, engine: 'cloning', what: 'file', error: `No file at ${src}` };
    const dest = dir ? (isAbsolute(dir) ? dir : join(CLONES, dir)) : CLONES;
    mkdirSync(dest, { recursive: true });
    const out = join(dest, basename(src));
    copyFileSync(src, out);
    return { ok: true, engine: 'cloning', what: 'file', file: out, output: `Copied ${src} → ${out}` };
  }
  return { ok: false, engine: 'cloning', error: `Unknown clone target "${what}". Use site, repo, self, apk, dir, or file.` };
}

async function reverse(params = {}) {
  const { operation, file, old, newFile, approvalCode } = params;
  if (!operation) return { ok: false, error: 'reverse engine requires operation' };
  const { reverseActions } = await import('./nova-reverse.mjs');
  return reverseActions({ action: operation, file, old, new: newFile, approvalCode });
}

async function run(name, params = {}) {
  const engine = String(name || '').toLowerCase();
  if (engine === 'learning' || engine === 'learn' || engine === 'research') return learning(params);
  if (engine === 'building' || engine === 'build') return building(params);
  if (engine === 'debugging' || engine === 'debug') return debugging(params);
  if (engine === 'coding' || engine === 'code') return coding(params);
  if (engine === 'cloning' || engine === 'clone') return cloning(params);
  if (engine === 'reverse' || engine === 're') return reverse(params);
  return { ok: false, error: `Unknown engine "${name}". Use learning, building, debugging, coding, cloning, or reverse.` };
}

export const SisterEngines = { run, learning, building, debugging, coding, cloning, reverse, paths: { CLONES } };
