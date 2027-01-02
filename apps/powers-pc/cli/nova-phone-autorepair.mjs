import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import { spawn, spawnSync } from 'node:child_process';
import { createHash, randomUUID } from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { detectPhoneFailures, selectRepairPlan, verifyApkArtifact } from './nova-phone-repair.mjs';
import { getWorkshopSigningEnvironment } from './nova-lineage-forge.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const DEFAULT_SOURCE = process.env.NOVA_PHONE_SOURCE
  ? path.resolve(process.env.NOVA_PHONE_SOURCE)
  : [path.join(ROOT, 'NovaPhoneSource'), path.join(ROOT, 'nova'), path.join(os.homedir(), 'nova')]
      .find(p => fs.existsSync(path.join(p, 'build.sh'))) || path.join(ROOT, 'nova');
const WORKSHOP = process.env.NOVA_WORKSHOP_DIR
  ? path.resolve(process.env.NOVA_WORKSHOP_DIR)
  : [path.join(ROOT, 'workshop'), path.join(os.homedir(), 'workshop'), path.join(os.homedir(), '.nova-cli', 'workshop')]
      .find(p => fs.existsSync(p)) || path.join(ROOT, 'workshop');
const STATE = path.join(os.homedir(), '.nova-cli', 'phone-autorepair');
const LEDGER = path.join(STATE, 'repairs.json');
const APK_NAME = 'Nova-parity-dev.apk';

function now() { return Date.now(); }
function iso(ts = now()) { return new Date(ts).toISOString(); }
function ensureDir(p) { fs.mkdirSync(p, { recursive: true }); }
function readJson(p, fallback) { try { return JSON.parse(fs.readFileSync(p, 'utf8')); } catch { return fallback; } }
function writeJson(p, v) { ensureDir(path.dirname(p)); fs.writeFileSync(p, JSON.stringify(v, null, 2)); }
function tail(s, n = 4000) { const t = String(s || ''); return t.length <= n ? t : t.slice(-n); }
function sha256(bufOrStr) { return createHash('sha256').update(bufOrStr).digest('hex'); }
function sha256File(f) { return sha256(fs.readFileSync(f)); }

function run(cmd, args, opts = {}) {
  return new Promise((resolve) => {
    const child = spawn(cmd, args, {
      cwd: opts.cwd || DEFAULT_SOURCE,
      env: { ...process.env, ...(opts.env || {}) },
      stdio: ['ignore', 'pipe', 'pipe'],
    });
    let stdout = '', stderr = '';
    child.stdout.on('data', d => { stdout += d; if (stdout.length > 200000) stdout = stdout.slice(-200000); });
    child.stderr.on('data', d => { stderr += d; if (stderr.length > 200000) stderr = stderr.slice(-200000); });
    const timer = opts.timeoutMs ? setTimeout(() => { try { child.kill('SIGKILL'); } catch {} }, opts.timeoutMs) : null;
    child.on('error', (e) => { if (timer) clearTimeout(timer); resolve({ ok: false, code: -1, stdout, stderr, error: e.message }); });
    child.on('close', (code) => { if (timer) clearTimeout(timer); resolve({ ok: code === 0, code, stdout, stderr, error: code === 0 ? null : (stderr.trim() || stdout.trim() || `exit ${code}`) }); });
  });
}
function runSync(cmd, args, opts = {}) {
  const r = spawnSync(cmd, args, { cwd: opts.cwd || DEFAULT_SOURCE, env: { ...process.env, ...(opts.env || {}) }, encoding: 'utf8', timeout: opts.timeoutMs || 120000 });
  return { ok: r.status === 0, code: r.status, stdout: r.stdout || '', stderr: r.stderr || '', error: r.error?.message || (r.status === 0 ? null : (r.stderr || r.stdout || `exit ${r.status}`).trim()) };
}

const STANDING_APPROVAL_FILE = path.join(os.homedir(), '.nova-cli', 'phone-autorepair-approval.json');

export function standingAutoRepairMode() {
  const envMode = String(process.env.NOVA_AUTO_REPAIR_MODE || '').trim().toLowerCase();
  if (['free', 'ask', 'never'].includes(envMode)) return envMode;
  const st = readJson(STANDING_APPROVAL_FILE, null);
  if (st && ['free', 'ask', 'never'].includes(String(st.mode || '').toLowerCase())) return String(st.mode).toLowerCase();
  return 'ask'; // fail-closed by default
}

export function setStandingAutoRepairMode(mode) {
  const m = String(mode || '').toLowerCase();
  if (!['free', 'ask', 'never'].includes(m)) throw new Error('Invalid Auto-Repair mode (expected free|ask|never)');
  writeJson(STANDING_APPROVAL_FILE, { mode: m, ts: iso() });
  return { ok: true, mode: m };
}

export function loadRepairLedger() { return readJson(LEDGER, { version: 1, repairs: [] }); }
export function saveRepairLedger(v) { writeJson(LEDGER, v); }
export function recordRepair(entry) {
  const l = loadRepairLedger();
  l.repairs = [entry, ...(l.repairs || [])].slice(0, 100);
  saveRepairLedger(l);
  return entry;
}
export function hasSuccessfulRepair(signature) {
  const l = loadRepairLedger();
  return (l.repairs || []).find(r => r && r.signature === signature && r.ok === true) || null;
}

export function normalizeDiagnostic(input = {}) {
  const d = input && typeof input === 'object' ? input : {};
  const failure = String(d.failure || d.stage || d.id || 'unknown').trim();
  const detail = String(d.detail || d.error || d.message || '').trim();
  const file = typeof d.file === 'string' ? d.file.trim() : '';
  const symptom = String(d.symptom || `${failure}: ${detail}`).slice(0, 1000);
  const signature = d.signature || sha256(`${failure}\n${file}\n${symptom}`).slice(0, 24);
  return {
    ok: true,
    source: String(d.source || 'phone'),
    failure,
    detail,
    file,
    symptom,
    signature,
    evidence: d.evidence && typeof d.evidence === 'object' ? d.evidence : {},
    suggestedFix: d.suggestedFix && typeof d.suggestedFix === 'object' ? d.suggestedFix : null,
    ts: d.ts || iso(),
  };
}

function verifySourceRevision(sourceDir) {
  const head = runSync('git', ['-C', sourceDir, 'rev-parse', '--verify', 'HEAD']);
  if (!head.ok) return { ok: false, error: 'Source is not a verified git revision: ' + (head.error || 'HEAD missing') };
  const rev = head.stdout.trim();
  const dirty = runSync('git', ['-C', sourceDir, 'status', '--porcelain']);
  return { ok: true, rev, dirty: (dirty.stdout || '').trim(), clean: !(dirty.stdout || '').trim() };
}

function makeWorktree(sourceDir, rev) {
  const id = `phone-repair-${Date.now()}-${randomUUID().slice(0, 8)}`;
  const base = path.join(os.tmpdir(), 'nova-phone-repair');
  ensureDir(base);
  const wt = path.join(base, id);
  const r = runSync('git', ['-C', sourceDir, 'worktree', 'add', '--detach', wt, rev], { timeoutMs: 120000 });
  if (!r.ok) return { ok: false, error: `git worktree add failed: ${tail(r.stderr || r.stdout || r.error)}` };
  return { ok: true, id, path: wt, rev };
}

function removeWorktree(sourceDir, wtPath) {
  const r = runSync('git', ['-C', sourceDir, 'worktree', 'remove', '--force', wtPath], { timeoutMs: 120000 });
  if (r.ok) return { ok: true };
  try { fs.rmSync(wtPath, { recursive: true, force: true }); } catch {}
  runSync('git', ['-C', sourceDir, 'worktree', 'prune'], { timeoutMs: 60000 });
  return { ok: true, warning: tail(r.stderr || r.stdout || r.error) };
}

function applyPatchInWorktree(wt, patch) {
  if (!patch || typeof patch !== 'object') return { ok: false, error: 'No patch provided.' };
  if (patch.kind === 'replace') {
    const rel = String(patch.file || '').replace(/^\/+/, '');
    if (!rel || rel.includes('..') || path.isAbsolute(rel)) return { ok: false, error: 'Invalid patch file path.' };
    const abs = path.join(wt, rel);
    if (!fs.existsSync(abs)) return { ok: false, error: `Patch target missing: ${rel}` };
    const before = fs.readFileSync(abs, 'utf8');
    const from = String(patch.find ?? '');
    const to = String(patch.replace ?? '');
    if (!from || from === to) return { ok: false, error: 'Patch find/replace invalid.' };
    let count = before.split(from).length - 1;
    let actualFrom = from;
    let actualTo = to;
    if (count !== 1 && from.includes('\\n')) {
      const from2 = from.replace(/\\n/g, '\n');
      const to2 = to.replace(/\\n/g, '\n');
      const c2 = before.split(from2).length - 1;
      if (c2 === 1) { actualFrom = from2; actualTo = to2; count = c2; }
    }
    if (count !== 1) return { ok: false, error: `Patch target must match exactly once (matched ${count}): ${rel}` };
    const after = before.replace(actualFrom, actualTo);
    if (after === before) return { ok: false, error: 'Patch produced no change.' };
    // preserve original line endings
    fs.writeFileSync(abs, after, 'utf8');
    return { ok: true, file: rel, count, bytesBefore: Buffer.byteLength(before), bytesAfter: Buffer.byteLength(after) };
  }
  if (patch.kind === 'write') {
    const rel = String(patch.file || '').replace(/^\/+/, '');
    if (!rel || rel.includes('..') || path.isAbsolute(rel)) return { ok: false, error: 'Invalid patch file path.' };
    const abs = path.join(wt, rel);
    ensureDir(path.dirname(abs));
    fs.writeFileSync(abs, String(patch.content ?? ''), 'utf8');
    return { ok: true, file: rel, wrote: true };
  }
  return { ok: false, error: `Unsupported patch kind: ${patch.kind}` };
}

function buildWorktreeEnv(sourceDir) {
  const env = { ...process.env };
  // Preserve signing/toolchain env; never invent keys. Ensure source/build uses worktree by cwd.
  // Keep NOVA_GRADLE_KIT / ANDROID_* / NOVA_* from current environment.
  // Preserve ADB-related env as-is (no pairing/connection mutation).
  env.NOVA_PHONE_SOURCE = sourceDir;
  if (!env.NOVA_GRADLE_KIT) {
    const candidates = [
      '/Users/aironthompson/Documents/Codex/2026-12-29/new-chat/work/nova-final366/build-out/build/assetstage/assets/nova-gradle.zip',
      path.join(ROOT, 'project', 'assets', 'nova-gradle.zip'),
    ];
    for (const c of candidates) if (fs.existsSync(c)) { env.NOVA_GRADLE_KIT = c; break; }
  }
  // If NOVA_GRADLE_KIT points to a .zip file, extract it to a stable directory and use that.
  if (env.NOVA_GRADLE_KIT && env.NOVA_GRADLE_KIT.endsWith('.zip')) {
    const zipPath = env.NOVA_GRADLE_KIT;
    const extractDir = path.join(os.homedir(), '.nova-cli', 'gradle-kit');
    if (!fs.existsSync(path.join(extractDir, 'gradle', 'bin', 'gradle'))) {
      try {
        if (fs.existsSync(extractDir)) fs.rmSync(extractDir, { recursive: true, force: true });
        fs.mkdirSync(extractDir, { recursive: true });
        const { spawnSync } = require('node:child_process');
        const r = spawnSync('python3', ['-c', `
import zipfile, sys
with zipfile.ZipFile(sys.argv[1], "r") as z:
    z.extractall(sys.argv[2])
`, zipPath, extractDir], { encoding: 'utf8', timeout: 120000 });
        if (r.status !== 0) throw new Error(r.stderr || r.stdout || 'extract failed');
      } catch (e) {
        // fall through - build.sh will fail with clear error
      }
    }
    if (fs.existsSync(path.join(extractDir, 'gradle', 'bin', 'gradle'))) {
      env.NOVA_GRADLE_KIT = extractDir;
    }
  }
  // Use existing workshop password-file integration securely (no credential display/copy).
  if (!env.NOVA_WORKSHOP_PASS_FILE) {
    const pf = path.join(os.homedir(), '.nova-cli', 'workshop-pass.txt');
    if (fs.existsSync(pf)) env.NOVA_WORKSHOP_PASS_FILE = pf;
  }
  return env;
}

async function runRelevantTests(wt) {
  const script = path.join(wt, 'tests', 'test_phone_terminal_history_contract.py');
  if (!fs.existsSync(script)) return { ok: false, error: 'Relevant test script missing: tests/test_phone_terminal_history_contract.py' };
  const r = await run('python3', [script], { cwd: wt, env: { ...process.env, HOME: process.env.HOME, PATH: process.env.PATH }, timeoutMs: 120000 });
  return { ok: r.ok, exitCode: r.code, stdout: tail(r.stdout, 4000), stderr: tail(r.stderr, 4000), error: r.ok ? null : tail(r.stderr || r.stdout || r.error, 1000) };
}

function toolchainTools() {
  const tc = process.env.NOVA_TOOLCHAIN || path.join(os.homedir(), 'workspace', 'nova-apk', 'toolchain');
  return {
    tc,
    apksigner: path.join(tc, 'build-tools-35', 'android-15', 'apksigner'),
    aapt: path.join(tc, 'build-tools-35', 'android-15', 'aapt'),
    java: path.join(tc, 'jdk17', 'bin', 'java'),
    keytool: path.join(tc, 'jdk17', 'bin', 'keytool'),
  };
}

function runSyncProc(cmd, args, opts = {}) {
  return runSync(cmd, args, opts);
}

function readExpectedSignerDigest(signing) {
  if (!signing || !signing.NOVA_KEYSTORE || !signing.NOVA_KEY_ALIAS) return null;
  const tools = toolchainTools();
  const keytool = fs.existsSync(tools.keytool) ? tools.keytool : 'keytool';
  // Export cert to stdout only; never write or display the keystore password.
  const r = runSyncProc(keytool, [
    '-exportcert', '-rfc', '-keystore', signing.NOVA_KEYSTORE,
    '-alias', signing.NOVA_KEY_ALIAS, '-storepass', signing.NOVA_KS_PASS
  ], { timeoutMs: 60000 });
  if (!r.ok) return null;
  const m = (r.stdout || '').match(/-----BEGIN CERTIFICATE-----([\s\S]*?)-----END CERTIFICATE-----/);
  if (!m) return null;
  const der = Buffer.from(m[1].replace(/\s+/g, ''), 'base64');
  return createHash('sha256').update(der).digest('hex').toLowerCase();
}

async function runCompileCheck(wt, buildResult) {
  const changed = runSync('git', ['-C', wt, 'diff', '--name-only', '--', 'project/src'], { timeoutMs: 30000 });
  const files = (changed.stdout || '').split('\n').map(s => s.trim()).filter(Boolean);
  const kt = files.filter(f => f.endsWith('.kt'));
  // Check if Kotlin class files were produced (more reliable than grepping truncated build output)
  const kotlinClassesDir = path.join(wt, 'build-out', 'build', 'classes-kotlin');
  const hasKotlinClasses = fs.existsSync(kotlinClassesDir) && fs.readdirSync(kotlinClassesDir).length > 0;
  const compiled = hasKotlinClasses && buildResult?.ok === true;
  if (!kt.length) return { ok: true, skipped: true, reason: 'No changed Kotlin source files; full build compiled the source tree.' };
  return {
    ok: compiled,
    files: kt,
    reason: compiled
      ? 'Full Android compile (kotlinc + javac + d8) completed in build.sh for the changed Kotlin sources.'
      : 'Full Android compile evidence missing (no Kotlin class files produced).',
  };
}

async function runFullBuild(wt) {
  const buildScript = path.join(wt, 'build.sh');
  if (!fs.existsSync(buildScript)) return { ok: false, error: `build.sh missing in worktree: ${buildScript}` };
  // Guard: signing env must exist; keys stay on Mac.
  let signing;
  try { signing = getWorkshopSigningEnvironment(); } catch (e) { return { ok: false, error: `Signing environment unavailable (keys stay on Mac): ${e.message}` }; }
  if (!signing.NOVA_KS_PASS) return { ok: false, error: 'Signing password unavailable (keys stay on Mac).' };
  const env = buildWorktreeEnv(wt);
  Object.assign(env, signing);
  const tools = toolchainTools();
  env.PATH = [path.join(tools.tc, 'build-tools-35', 'android-15'), path.join(tools.tc, 'jdk17', 'bin'), env.PATH || ''].join(path.delimiter);
  env.JAVA_HOME = path.join(tools.tc, 'jdk17');
  const r = await run('bash', ['build.sh'], { cwd: wt, env, timeoutMs: 30 * 60 * 1000 });
  const apk = path.join(wt, 'build', APK_NAME);
  return { ok: r.ok && fs.existsSync(apk), exitCode: r.code, apk: fs.existsSync(apk) ? apk : null, stdout: tail(r.stdout, 4000), stderr: tail(r.stderr, 4000), error: r.ok ? (fs.existsSync(apk) ? null : 'Build exited ok but APK missing') : tail(r.stderr || r.stdout || r.error, 1500) };
}

async function verifyBuildArtifact(apkPath) {
  if (!apkPath || !fs.existsSync(apkPath)) return { ok: false, error: 'APK missing for verification.' };
  let signing;
  try { signing = getWorkshopSigningEnvironment(); } catch (e) { return { ok: false, error: `Signing environment unavailable: ${e.message}` }; }
  const expectedSignerSha256 = readExpectedSignerDigest(signing);
  if (!expectedSignerSha256) return { ok: false, error: 'Could not derive expected signing lineage from Mac workshop keystore.' };
  const tools = toolchainTools();
  const env = { ...process.env, PATH: [path.dirname(tools.apksigner), envPath()].join(path.delimiter) };
  let signerSha256 = '';
  let badgingText = '';
  const details = {};

  const v = await run(tools.apksigner, ['verify', '--print-certs', apkPath], { env, timeoutMs: 120000 });
  details.apksigner = { ok: v.ok, out: tail(v.stdout, 2000), err: tail(v.stderr, 2000) };
  const m = (v.stdout || '').match(/Signer #1 certificate SHA-256 digest:\s*([0-9a-f:]+)/i);
  if (m) signerSha256 = m[1].replaceAll(':', '').toLowerCase();

  const b = await run(tools.aapt, ['dump', 'badging', apkPath], { env, timeoutMs: 120000 });
  details.aapt = { ok: b.ok, err: tail(b.stderr, 1000) };
  badgingText = b.stdout || '';

  const artifact = verifyApkArtifact({ apkPath, expectedSignerSha256, expectedPackage: 'com.nova.agent', badgingText, signerSha256 });
  if (!v.ok) {
    artifact.ok = false;
    artifact.problems.push('apksigner verify failed');
  }
  if (!b.ok) {
    artifact.ok = false;
    artifact.problems.push('aapt badging failed');
  }
  if (!signerSha256) artifact.problems.push('Signer SHA-256 could not be read.');
  return { ...artifact, apkPath, details, sha256: artifact.sha256 || sha256File(apkPath) };
}

function envPath() {
  return process.env.PATH || '';
}

async function deliverToDownloads(apkPath, serial = '') {
  const adb = process.env.ADB_BIN || (process.platform === 'win32' ? 'adb.exe' : 'adb');
  const devs = await run(adb, ['devices'], { timeoutMs: 30000 });
  if (!devs.ok) return { ok: false, error: 'adb unavailable' };
  const devices = (devs.stdout || '').split('\n').map(l => l.trim()).filter(l => l.endsWith('\tdevice')).map(l => l.split(/\s+/)[0]);
  const preferred = String(serial || process.env.NOVA_DEFAULT_ADB || '').trim();
  const target = preferred || (devices.length === 1 ? devices[0] : (devices.includes('100.80.5.3:5555') ? '100.80.5.3:5555' : ''));
  if (!target) return { ok: false, error: devices.length ? `Multiple/no unambiguous ADB device (preserved settings; specify device): ${devices.join(', ')}` : 'No authorized ADB device connected (pairing/connection preserved).' };
  if (!devices.includes(target)) return { ok: false, error: `ADB device ${target} not connected/authorized.` };
  const name = `Nova-${Date.now()}.apk`;
  const remote = `/sdcard/Download/${name}`;
  const tmp = remote + '.part';
  const push = await run(adb, ['-s', target, 'push', apkPath, tmp], { timeoutMs: 10 * 60 * 1000 });
  if (!push.ok) return { ok: false, error: tail(push.stderr || push.stdout || push.error, 800) };
  const hashLocal = sha256File(apkPath);
  const remoteHash = await run(adb, ['-s', target, 'shell', 'sha256sum', tmp], { timeoutMs: 60000 });
  const got = (remoteHash.stdout || '').trim().split(/\s+/)[0];
  if (got !== hashLocal) {
    await run(adb, ['-s', target, 'shell', 'rm', '-f', tmp], { timeoutMs: 30000 });
    return { ok: false, error: `Delivery hash mismatch (local ${hashLocal} remote ${got || 'missing'}).` };
  }
  const mv = await run(adb, ['-s', target, 'shell', 'mv', '-f', tmp, remote], { timeoutMs: 30000 });
  if (!mv.ok) return { ok: false, error: tail(mv.stderr || mv.stdout || mv.error, 800) };
  // Final phone-side hash check on the delivered file (not the .part temp).
  const finalHash = await run(adb, ['-s', target, 'shell', 'sha256sum', remote], { timeoutMs: 60000 });
  const phoneSha256 = (finalHash.stdout || '').trim().split(/\s+/)[0];
  if (phoneSha256 !== hashLocal) return { ok: false, error: `Final phone hash mismatch (Mac ${hashLocal}, phone ${phoneSha256 || 'missing'}).`, remotePath: remote };
  return { ok: true, device: target, remotePath: remote, sha256: hashLocal, sha256Mac: hashLocal, sha256Phone: phoneSha256, delivered: true, installed: false, install: 'owner-approved-only' };
}

export function proposePatches(diagnostic, wt) {
  const patches = [];
  const d = diagnostic || {};
  const suggested = d.suggestedFix;
  if (suggested && typeof suggested === 'object' && suggested.kind) {
    patches.push({ ...suggested, source: 'diagnostic-suggested' });
  }
  // evidence-based alternatives: if diagnostic contains find/replace candidates
  if (Array.isArray(d.evidence?.candidates)) {
    for (const c of d.evidence.candidates) if (c && c.kind) patches.push({ ...c, source: 'evidence-candidate' });
  }
  // bounded evidence-based heuristic: a reversible explicit marker defect.
  if (d.evidence?.find && d.evidence?.replace && d.file) {
    patches.push({ kind:'replace', file:d.file, find:String(d.evidence.find), replace:String(d.evidence.replace), source:'evidence-find-replace' });
  }
  return patches;
}

export function extractPatchFromModelText(text='') {
  const s = String(text || '');
  const m = s.match(/```(?:json)?\s*([\s\S]*?)```/i);
  const raw = m ? m[1] : s;
  try {
    const obj = JSON.parse(raw);
    if (obj && obj.kind === 'replace' && obj.file && typeof obj.find === 'string' && typeof obj.replace === 'string') return obj;
  } catch {}
  // fallback: find JSON object
  const j = s.match(/\{[\s\S]*"kind"\s*:\s*"replace"[\s\S]*\}/);
  if (j) {
    try {
      const obj = JSON.parse(j[0]);
      if (obj && obj.kind === 'replace' && obj.file && typeof obj.find === 'string' && typeof obj.replace === 'string') return obj;
    } catch {}
  }
  return null;
}

export async function generatePatchWithCodingEngine(diagnostic, { sourceDir, runRequest } = {}) {
  // Use evidence first (deterministic, safe). Then try existing coding engine (runSisterRequest) if available.
  const d = diagnostic || {};
  if (d?.evidence?.find && d?.evidence?.replace && d.file) {
    return { ok:true, patch:{ kind:'replace', file:d.file, find:String(d.evidence.find), replace:String(d.evidence.replace), source:'evidence-find-replace' } };
  }
  try {
    let runner = runRequest;
    if (!runner) {
      const mod = await import('./nova-powers.mjs');
      runner = mod.runSisterRequest;
    }
    if (typeof runner !== 'function') throw new Error('runSisterRequest not exported');
    let sourceExcerpt = d.evidence?.excerpt ? String(d.evidence.excerpt).slice(0, 6000) : '';
    if (!sourceExcerpt && d.file && sourceDir) {
      const rel = String(d.file).replace(/^\/+/, '');
      if (rel && !rel.includes('..') && !path.isAbsolute(rel)) {
        const abs = path.join(sourceDir, rel);
        if (fs.existsSync(abs)) {
          const content = fs.readFileSync(abs, 'utf8');
          const marker = String(d.evidence?.marker || d.evidence?.find || '');
          const idx = marker ? content.indexOf(marker) : -1;
          if (idx >= 0) {
            const start = Math.max(0, content.lastIndexOf('\n', Math.max(0, idx - 1200)));
            sourceExcerpt = content.slice(start, start + 2400);
          } else {
            sourceExcerpt = content.slice(0, 6000);
          }
        }
      }
    }
    const evidence = JSON.stringify({
      failure: d.failure, symptom: d.symptom, detail: d.detail, file: d.file,
      evidence: d.evidence || {}
    }).slice(0, 6000);
    const prompt = `Return ONLY a JSON object for the smallest corrective patch. No prose. Schema: {"kind":"replace","file":"relative/path.kt","find":"exact existing text from the file","replace":"replacement text"}. Diagnostic evidence:\n${evidence}\nRelevant source excerpt:\n${sourceExcerpt}\nIf not enough evidence, return {"kind":"none","reason":"..."}.`;
    const out = await runner(prompt, { context: 'Generate a minimal phone source repair patch. Output JSON only.' });
    const patch = extractPatchFromModelText(String(out || ''));
    if (patch) return { ok:true, patch:{ ...patch, source:'coding-engine' } };
    return { ok:false, error:'Coding engine did not return a valid patch', raw: String(out||'').slice(0,1000) };
  } catch (e) {
    return { ok:false, error:`Coding engine unavailable: ${e.message}` };
  }
}

export async function runIsolatedRepair(input = {}, opts = {}) {
  const diagnostic = normalizeDiagnostic(input.diagnostic || input);
  const approved = opts.approved === true || input.approved === true;
  const allowDelivery = opts.deliver === true || input.deliver === true;
  const serial = String(opts.deviceSerial || input.deviceSerial || '');
  const dryRun = opts.dryRun === true;
  const result = { ok: false, diagnostic, approved, dryRun, steps: [], attempts: [], worktree: null, delivered: null };

  const standingMode = standingAutoRepairMode();
  result.standingApprovalMode = standingMode;
  if (!approved || standingMode !== 'free') {
    return { ...result, error: `Standing Auto-Repair approval is required and must not be revoked (Powers mode=${standingMode}; revocation/absence blocks execution).` };
  }

  const sourceDir = path.resolve(opts.sourceDir || DEFAULT_SOURCE);
  const revInfo = verifySourceRevision(sourceDir);
  result.sourceRevision = revInfo;
  if (!revInfo.ok) return { ...result, error: revInfo.error };

  let patches = proposePatches(diagnostic, sourceDir);
  if (!patches.length) {
    // Autonomous corrective patch generation via existing coding engine (evidence-bounded).
    const gen = await generatePatchWithCodingEngine(diagnostic, { sourceDir, runRequest: opts.patchGenerator });
    result.patchGeneration = gen;
    if (gen.ok && gen.patch) patches = [gen.patch];
  }
  if (!patches.length) {
    return { ...result, error: 'No evidence-based corrective patch was provided or generated. Refusing to guess source changes.' };
  }

  const prior = hasSuccessfulRepair(diagnostic.signature);
  result.priorSuccessfulRepair = prior ? { id: prior.id, ts: prior.ts, signature: prior.signature, artifact: prior.artifact || null } : null;
  // Duplicate prevention: a previously verified successful repair for this exact
  // diagnostic signature is not rebuilt or re-delivered.
  if (prior) {
    return { ...result, ok: true, duplicate: true, artifact: prior.artifact || null, error: null };
  }

  for (let i = 0; i < patches.length; i++) {
    const patch = patches[i];
    const attempt = { index: i, patch: { kind: patch.kind, file: patch.file, source: patch.source }, ok: false, steps: [] };
    result.attempts.push(attempt);
    const wt = makeWorktree(sourceDir, revInfo.rev);
    attempt.worktree = wt;
    if (!wt.ok) { attempt.error = wt.error; continue; }
    result.worktree = { path: wt.path, rev: revInfo.rev };
    try {
      if (dryRun) {
        attempt.ok = true; attempt.dryRun = true; attempt.error = null;
        attempt.steps.push({ name: 'dry-run', ok: true });
        break;
      }
      const applied = applyPatchInWorktree(wt.path, patch);
      attempt.steps.push({ name: 'apply', ok: !!applied.ok, ...applied });
      if (!applied.ok) { attempt.error = applied.error; continue; }

      const tests = await runRelevantTests(wt.path);
      attempt.steps.push({ name: 'tests', ok: !!tests.ok, ...tests });
      if (!tests.ok) { attempt.error = tests.error || 'Relevant tests failed'; continue; }

      const build = await runFullBuild(wt.path);
      attempt.steps.push({ name: 'build', ok: !!build.ok, apk: build.apk, error: build.error, exitCode: build.code });
      if (!build.ok) { attempt.error = build.error || 'Build failed'; continue; }

      const compile = await runCompileCheck(wt.path, build);
      attempt.steps.push({ name: 'compile', ok: !!compile.ok, ...compile });
      if (!compile.ok) { attempt.error = compile.error || compile.reason || 'Compile check failed'; continue; }

      const verify = await verifyBuildArtifact(build.apk);
      attempt.steps.push({ name: 'verify', ok: !!verify.ok, sha256: verify.sha256, signerSha256: verify.signerSha256, problems: verify.problems, details: verify.details });
      if (!verify.ok) { attempt.error = (verify.problems || []).join('; ') || 'Verification failed'; continue; }

      // success
      attempt.ok = true;
      attempt.artifact = { apk: build.apk, sha256: verify.sha256, signerSha256: verify.signerSha256 };
      result.ok = true;
      result.artifact = attempt.artifact;
      result.successfulAttempt = i;

      // preserve original source library: only worktree changed; do not touch sourceDir.
      result.preservedOriginalSource = true;

      // optional delivery to Downloads (no install)
      if (allowDelivery) {
        const delivery = await deliverToDownloads(build.apk, serial);
        attempt.steps.push({ name: 'deliver', ...delivery });
        result.delivered = delivery;
        if (!delivery.ok) { result.ok = false; attempt.ok = false; attempt.error = delivery.error; continue; }
      }

      recordRepair({ id: randomUUID(), ts: iso(), ok: true, signature: diagnostic.signature, failure: diagnostic.failure, file: patch.file, sourceRevision: revInfo.rev, artifact: { sha256: verify.sha256, signerSha256: verify.signerSha256 }, delivered: !!result.delivered?.ok });
      break;
    } finally {
      // discard failed candidate worktree; keep successful worktree path only in result for audit but remove it too (original preserved).
      const rm = removeWorktree(sourceDir, wt.path);
      attempt.worktreeRemoved = rm.ok;
      if (!attempt.ok) {
        recordRepair({ id: randomUUID(), ts: iso(), ok: false, signature: diagnostic.signature, failure: diagnostic.failure, file: patch.file, sourceRevision: revInfo.rev, error: attempt.error || 'failed' });
      }
    }
  }

  if (!result.ok && !result.error) result.error = 'All evidence-based repair candidates failed; no changes applied to original source.';
  return result;
}
