#!/usr/bin/env node
import { writeTerminalModelSelection } from '../nova-terminal-model.mjs';
import { terminalStepRecord, terminalStepResult, terminalChatFrame } from '../nova-terminal-step.mjs';
/**
 * SISTER LIVE INTAKE WORKER
 * Watches stream-intake/ for jobs sent from Nova on the phone over port 17655,
 * executes them using Sister's real PC tools + loopback-only local model, streams live steps
 * to <jobId>.steps.jsonl, and writes <jobId>.result.json to stream-outbox/.
 */
import fs from 'node:fs';
import path from 'node:path';
import { homedir } from 'node:os';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { groupReachStatus } from '../nova-reach.mjs';
import { runSisterRequest, recoverBackgroundJobs } from '../nova-powers.mjs';
import { logExperience } from '../nova-rag.mjs';
import { runIsolatedRepair, standingAutoRepairMode } from '../nova-phone-autorepair.mjs';

const HOME_CLI = path.join(homedir(), '.nova-cli');
const CLI_ROOT = path.dirname(fileURLToPath(import.meta.url));
const ROOTS = [CLI_ROOT, HOME_CLI];
const INTAKE_NAME = 'stream-intake';
const OUTBOX_NAME = 'stream-outbox';
const LOCAL_MODEL_PORT = Number(process.env.NOVA_LOCAL_MODEL_PORT || 17664); // 17656 is the external term-sync server; never collide
const LOCAL_MODEL_URL = process.env.NOVA_LOCAL_MODEL_URL || `http://127.0.0.1:${LOCAL_MODEL_PORT}/v1`;
const LOCAL_MODEL_SERVER = path.join(CLI_ROOT, 'local-runtime', 'llama-server.exe');
const LOCAL_MODEL_FILE = path.join(CLI_ROOT, 'local-models', 'qwen3.5-2b-gguf--Qwen3.5-2B-Q4_K_M.gguf');
const MANAGE_LOCAL_MODEL = process.env.NOVA_LOCAL_MODEL_MANAGE === '1' || LOCAL_MODEL_URL.includes(`127.0.0.1:${LOCAL_MODEL_PORT}`);
let localModelProcess = null;
let localModelStderr = '';

for (const r of ROOTS) {
  try { fs.mkdirSync(path.join(r, INTAKE_NAME), { recursive: true }); } catch {}
  try { fs.mkdirSync(path.join(r, OUTBOX_NAME), { recursive: true }); } catch {}
}

function loadConfig() {
  try {
    let raw = fs.readFileSync(path.join(HOME_CLI, 'config.json'), 'utf8');
    if (raw.charCodeAt(0) === 0xFEFF) raw = raw.slice(1);
    return JSON.parse(raw);
  } catch {
    return {};
  }
}

function appendStep(jobId, kind, text, mirror = true) {
  const step = { ts: new Date().toISOString(), kind, text };
  const line = JSON.stringify({ ts: step.ts, jobId, kind, text }) + '\n';
  try {
    fs.appendFileSync(path.join(ROOTS[0], OUTBOX_NAME, `${jobId}.steps.jsonl`), line, 'utf8');
  } catch {}
  // Mirror (owner 2026-12-13): phone-chat jobs run through Sister
  // here, so print every step to the console too — the tee puts
  // the full steps/commands into terminal-mirror.log and the
  // phone terminal panel shows them live.
  if (mirror) try { console.log(`[step:${kind}] ${text}`); } catch {}
  return step;
}

function writeResult(jobId, status, answer, steps, road) {
  const cleanAnswer = answer.startsWith('Sister:') || answer.startsWith('**[Sister]**')
    ? answer
    : `Sister: ${answer}`;
  const frame = {
    type: 'result',
    id: jobId,
    jobId,
    sender: 'Sister',
    from: 'Sister',
    via: `via ${road || 'tunnel'}`,
    status,
    steps,
    answer: cleanAnswer,
    finished: new Date().toISOString(),
    road: road || 'tunnel',
    seq: Date.now()
  };
  const tmp = path.join(ROOTS[0], OUTBOX_NAME, `${jobId}.result.json.tmp`);
  const dst = path.join(ROOTS[0], OUTBOX_NAME, `${jobId}.result.json`);
  fs.writeFileSync(tmp, JSON.stringify(frame), 'utf8');
  fs.renameSync(tmp, dst);
}

function logExperienceLocal(rec) {
  // Route through the shared experience log (redaction, duplicate-window
  // skip, row cap) instead of appending raw rows ourselves.
  try {
    logExperience({
      source: rec.source || 'phone',
      task: rec.task || '',
      outcome: rec.outcome || 'unverified',
      method: rec.method || '',
      evidence: rec.evidence || '',
      lesson: rec.lesson || '',
    });
  } catch {}
}
function stampNow() { return new Date().toISOString().replace(/[:.]/g, '-').slice(0, 19); }
function archiveMove(src, dstDir) {
  try { fs.mkdirSync(dstDir, { recursive: true }); fs.renameSync(src, path.join(dstDir, path.basename(src))); return true; }
  catch { return false; }
}
// [ctrl] session-delete/session-clear (owner 2026-12-14): archive the
// Mac-side record for one phone chat so it can never come back.
function macSessionDelete(sessionId) {
  const id = String(sessionId || '').replace(/[^A-Za-z0-9_-]/g, '').slice(0, 80);
  if (!id) return 'No session id given — nothing deleted on the PC.';
  const arch = path.join(HOME_CLI, 'account-archives', `session-delete-${stampNow()}`);
  let n = 0;
  for (const t of [path.join(HOME_CLI, 'memory', `session-${id}.json`), path.join(HOME_CLI, 'term-sessions', `${id}.log`)]) {
    if (fs.existsSync(t) && archiveMove(t, arch)) n++;
  }
  // Owner law 2026-12-14: link ledger, pairing and connections are
  // NEVER touched by session deletes.
  return `PC session record archived (${n} file(s)) for ${id}.`;
}
// [ctrl] account-reset (owner 2026-12-14): logout + new account must
// start Powers fresh. Episodic/session state is archived (recoverable,
// invisible to the new account); standing facts, SOUL, skills, config
// and vault are kept — they are the fresh-install baseline.
function macAccountReset() {
  const arch = path.join(HOME_CLI, 'account-archives', `reset-${stampNow()}`);
  const memDir = path.join(HOME_CLI, 'memory');
  const move = (src, sub) => { if (fs.existsSync(src)) archiveMove(src, path.join(arch, sub)); };
  try {
    for (const n of fs.readdirSync(memDir)) {
      if (/^session-.*\.json$/.test(n) || ['current-session.json', 'last-session.json', 'phone-memory.json', 'experience.jsonl'].includes(n)) {
        move(path.join(memDir, n), 'memory');
      }
    }
  } catch {}
  move(path.join(memDir, 'notes'), 'memory');
  try { fs.mkdirSync(path.join(memDir, 'notes'), { recursive: true }); } catch {}
  move(path.join(HOME_CLI, 'term-sessions'), 'root');
  move(path.join(HOME_CLI, 'jobs'), 'root');
  for (const r of ROOTS) {
    move(path.join(r, OUTBOX_NAME), 'outbox');
    move(path.join(r, INTAKE_NAME), 'intake');
  }
  // Owner law 2026-12-14: account reset archives session state only —
  // the link ledger, pairing and connections are never touched.
  return `Powers reset fresh for the new account: prior session state archived to ${arch}. Standing memory, SOUL and skills kept.`;
}

const activeJobs = new Set();
const doneJobs = new Set();

function delay(ms) {
  return new Promise(resolve => setTimeout(resolve, ms));
}

async function localModelReady() {
  try {
    const response = await fetch(`${LOCAL_MODEL_URL}/models`, { signal: AbortSignal.timeout(1500) });
    return response.ok;
  } catch {
    return false;
  }
}

async function ensureLocalModel() {
  if (await localModelReady()) return;
  if (!MANAGE_LOCAL_MODEL) {
    throw new Error(`Local model endpoint is not ready at ${LOCAL_MODEL_URL}. Start it or set NOVA_LOCAL_MODEL_URL to a running OpenAI-compatible server.`);
  }
  if (!fs.existsSync(LOCAL_MODEL_SERVER)) throw new Error(`Phone-origin work needs a local model server, but it is missing: ${LOCAL_MODEL_SERVER}`);
  if (!fs.existsSync(LOCAL_MODEL_FILE)) throw new Error(`Phone-origin work needs a local model file, but it is missing: ${LOCAL_MODEL_FILE}`);

  if (!localModelProcess || localModelProcess.exitCode !== null) {
    localModelStderr = '';
    localModelProcess = spawn(LOCAL_MODEL_SERVER, [
      '--model', LOCAL_MODEL_FILE,
      '--host', '127.0.0.1',
      '--port', String(LOCAL_MODEL_PORT),
      '--ctx-size', '16384',
      '--n-gpu-layers', '0',
      '--jinja'
    ], { cwd: CLI_ROOT, windowsHide: true, stdio: ['ignore', 'ignore', 'pipe'] });
    localModelProcess.stderr.on('data', chunk => {
      localModelStderr = (localModelStderr + chunk.toString()).slice(-4000);
    });
    localModelProcess.once('error', error => {
      localModelStderr = `${localModelStderr}\n${error.message}`.slice(-4000);
    });
  }

  for (let attempt = 0; attempt < 120; attempt++) {
    if (await localModelReady()) return;
    if (localModelProcess.exitCode !== null) {
      throw new Error(`The local Qwen server exited with code ${localModelProcess.exitCode}.${localModelStderr ? ` ${localModelStderr.trim()}` : ''}`);
    }
    await delay(500);
  }
  throw new Error(`The local Qwen server did not become ready at ${LOCAL_MODEL_URL}.${localModelStderr ? ` ${localModelStderr.trim()}` : ''}`);
}

async function processJobFile(filePath, fileName) {
  const baseId = fileName.replace(/\.json$/i, '');
  if (fileName.endsWith('.brain.json') || fileName.endsWith('.result.json')) return;
  if (activeJobs.has(baseId) || doneJobs.has(baseId)) return;

  let raw = '';
  try { raw = fs.readFileSync(filePath, 'utf8'); } catch { return; }
  let parsed = null;
  try { parsed = JSON.parse(raw); } catch {
    try { fs.unlinkSync(filePath); } catch {}
    return;
  }

  const ftype = String(parsed?.type || '');
  if (ftype === 'brain' || ftype === 'result' || ftype === 'result-ack' || ftype === 'brain-ack') {
    return;
  }

  const spec = parsed?.job || parsed?.envelope || parsed;
  const jobId = String(spec?.id || baseId);
  if (!jobId || activeJobs.has(jobId) || doneJobs.has(jobId)) return;

  // phone-* (memory/shot/tap/swipe), command, download and fetch jobs
  // belong to the link watcher, not Sister: never claim or unlink them.
  const jobKind = String(spec?.kind || '');
  if (jobKind.startsWith('phone-') || jobKind === 'command' || jobKind === 'download' || jobKind === 'fetch') return;
  // Phone-originated autonomous repair (authenticated envelope from stream server).
  if (ftype === 'phone_autorepair' || jobKind === 'phone_autorepair' || spec?.type === 'phone_autorepair') {
    const jobId = String(spec?.id || baseId);
    if (!jobId || activeJobs.has(jobId) || doneJobs.has(jobId)) return;
    activeJobs.add(jobId);
    try { fs.unlinkSync(filePath); } catch {}
    const road = String(spec?.road || 'tunnel');
    const steps = [];
    steps.push(appendStep(jobId, 'start', 'Powers claimed phone auto-repair diagnostic evidence and is starting isolated repair.'));
    try {
      const approved = spec?.approved === true || String(spec?.standingApproval || '').includes('autoRepair=free');
      const diagnostic = spec?.diagnostic || spec?.evidence || {};
      if (!approved || standingAutoRepairMode() !== 'free') {
        const msg = `Auto-repair blocked: standing Auto-Repair approval missing/revoked (Powers mode=${standingAutoRepairMode()}).`;
        steps.push(appendStep(jobId, 'failed', msg));
        writeResult(jobId, 'error', msg, steps, road);
        return;
      }
      const r = await runIsolatedRepair({ diagnostic, deliver: true, deviceSerial: process.env.NOVA_DEFAULT_ADB || '' }, { approved: true, deliver: true, deviceSerial: process.env.NOVA_DEFAULT_ADB || '' });
      const msg = r.ok
        ? `Phone auto-repair ${r.duplicate ? '(duplicate prevention: prior verified repair)' : 'completed'}. APK sha256=${r.artifact?.sha256 || ''} delivered=${!!r.delivered?.ok} path=${r.delivered?.remotePath || ''}. Install remains owner-approved.`
        : `Phone auto-repair failed: ${r.error || 'unknown'}`;
      steps.push(appendStep(jobId, r.ok ? 'done' : 'failed', msg));
      writeResult(jobId, r.ok ? 'done' : 'error', msg, steps, road);
      logExperienceLocal({ jobId, source: 'phone-autorepair', task: String(diagnostic?.symptom || diagnostic?.failure || 'phone autorepair').slice(0,240), outcome: r.ok ? 'verified' : 'failed', evidence: JSON.stringify({ok:r.ok,duplicate:!!r.duplicate,sha256:r.artifact?.sha256,delivered:!!r.delivered?.ok,error:r.error}).slice(0,400) });
      console.log(`[Sister-Worker] phone_autorepair ${jobId} ${r.ok ? 'ok' : 'failed'}`);
    } catch (e) {
      const msg = `Phone auto-repair error: ${e.message}`;
      steps.push(appendStep(jobId, 'failed', msg));
      writeResult(jobId, 'error', msg, steps, road);
    } finally {
      doneJobs.add(jobId);
      activeJobs.delete(jobId);
    }
    return;
  }


  const cfg = loadConfig();
  if (cfg.LinkSecret && spec?.secret && spec.secret !== cfg.LinkSecret) {
    try { fs.unlinkSync(filePath); } catch {}
    const steps = [appendStep(jobId, 'failed', 'Sister rejected job: link secret mismatch.')];
    writeResult(jobId, 'error', 'Sister: Link secret mismatch between phone and PC.', steps, spec?.road || 'tunnel');
    doneJobs.add(jobId);
    return;
  }

  activeJobs.add(jobId);
  try { fs.unlinkSync(filePath); } catch {}

  const road = String(spec?.road || 'tunnel');
  const promptText = String(spec?.text || spec?.prompt || spec?.task || spec?.message || JSON.stringify(spec));
  const steps = [];
  steps.push(appendStep(jobId, 'start', 'Sister claimed this task on your PC and is working on it.'));
  console.log(`\nPhone › ${promptText}\n[Sister-Worker] Claimed ${jobId}.`);

  // Deterministic control jobs from the phone UI (owner 2026-12-14):
  // session delete/clear + account reset run here with no LLM
  // round-trip, so a fresh account can never inherit old state.
  if (promptText.startsWith('[ctrl]')) {
    const parts = promptText.split(/\s+/);
    const cmd = parts[1] || '';
    let msg;
    if (cmd === 'model') {
      try {
        const chosen = writeTerminalModelSelection(HOME_CLI, parts[2] || '', parts.slice(3).join(' '));
        msg = 'Powers model selected: ' + chosen.provider + (chosen.model ? ' / ' + chosen.model : '');
        console.log(msg);
      } catch { msg = 'Powers model selection failed.'; }
    } else if (cmd === 'session-delete' || cmd === 'session-clear') msg = macSessionDelete(parts[2] || '');
    else if (cmd === 'account-reset') msg = macAccountReset();
    else msg = `Unknown control command: ${cmd}`;
    steps.push(appendStep(jobId, 'done', msg));
    writeResult(jobId, 'done', msg, steps, road);
    console.log(`[ctrl] ${cmd} -> ${msg}`);
    doneJobs.add(jobId);
    activeJobs.delete(jobId);
    return;
  }

  try {
    // OpenRouter ONLY (owner order 2026-12-09): phone-origin work runs
    // on the configured OpenRouter model (cfg.ModelOR, Muse Ember) —
    // never the local llama model, whose file the owner removed.
    const statusReply = await groupReachStatus(promptText);
    if (statusReply!==null) {
      steps.push(appendStep(jobId,'done','Read handoff status.'));
      writeResult(jobId,'done',statusReply,steps,road);
      console.log(terminalChatFrame('Powers',statusReply));
      return;
    }
    const finalAnswer = await runSisterRequest(promptText, {
      context: 'This task arrived from Nova on the phone over the authenticated live link. This PC is her computer/server/Linux desk: use the full PC toolkit to do the real work here - shell/commands, files, browser automation, app building, PC control, memory, and phone-link actions as needed. The one hard rule: signing keys, certificates, keystores, pairing secrets and config credentials stay on this PC and must never be copied into a result, the phone, or the link outbox.',
      onAction: async act => {
        steps.push(appendStep(jobId, 'step', `Sister running ${act.tool}...`, false));
        console.log('[step:record] ' + JSON.stringify(terminalStepRecord(act)));
      },
      onToolResult: async (act, out) => {
        const result = terminalStepResult(act, out);
        if (result) console.log('[step:result] ' + JSON.stringify(result));
      }
    });
    steps.push(appendStep(jobId, 'done', 'Sister finished the task.'));
    writeResult(jobId, 'done', finalAnswer, steps, road);
    logExperienceLocal({ jobId, source: 'phone', task: promptText.slice(0, 240), outcome: 'unverified', evidence: String(finalAnswer).slice(0, 400) });
    console.log(terminalChatFrame('Powers', finalAnswer));
    console.log(`Sister › ${finalAnswer}\n[Sister-Worker] Completed ${jobId}\n`);
  } catch (e) {
    steps.push(appendStep(jobId, 'failed', `Sister error: ${e.message}`));
    writeResult(jobId, 'error', `Hit an error on the PC: ${e.message}`, steps, road);
    logExperienceLocal({ jobId, source: 'phone', task: promptText.slice(0, 240), outcome: 'failed', evidence: String(e.message || '').slice(0, 400) });
    console.error(`[Sister-Worker] Failed job ${jobId}:`, e.message);
  } finally {
    doneJobs.add(jobId);
    activeJobs.delete(jobId);
  }
}

function scanIntake() {
  for (const root of ROOTS) {
    const dir = path.join(root, INTAKE_NAME);
    let entries = [];
    try { entries = fs.readdirSync(dir); } catch { continue; }
    for (const name of entries) {
      if (!name.endsWith('.json')) continue;
      processJobFile(path.join(dir, name), name);
    }
  }
}

const displayModule = fs.existsSync(new URL('../nova-pc-display.mjs', import.meta.url))
  ? '../nova-pc-display.mjs' : './nova-terminal/nova-pc-display.mjs';
if (fs.existsSync(new URL(displayModule, import.meta.url))) {
  import(displayModule).catch(() => console.error('[PC display] Could not start the configured display service.'));
}
void recoverBackgroundJobs().catch(() => {});
console.log('[Sister-Worker] Live intake worker watching stream-intake/ for Nova jobs...');
setInterval(scanIntake, 400);
scanIntake();
