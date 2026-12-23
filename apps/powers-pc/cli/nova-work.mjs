import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { createHash, randomUUID } from 'node:crypto';
import { spawnSync } from 'node:child_process';

const digest = value => createHash('sha256').update(value).digest('hex');
const cache = new Map();
const tools = {
  lsp: 'typescript-language-server', ast: 'ast-grep', debugger: 'node',
  browser: 'playwright', worktrees: 'git', containers: 'docker',
  profiler: 'node', visual: 'playwright', ci: 'gh', python: 'python3'
};
export function inventory(root = process.cwd()) {
  const key = digest(root + process.env.PATH);
  const hit = cache.get(key);
  if (hit && hit.until > Date.now()) return hit.value;
  const dirs = [path.join(root,'node_modules','.bin'), ...(process.env.PATH || '').split(path.delimiter)];
  const suffixes = process.platform === 'win32' ? ['.cmd','.exe','.bat'] : [''];
  const value = Object.fromEntries(Object.entries(tools).map(([role, name]) => {
    const found = dirs.some(dir => suffixes.some(ext => {
      try {
        const file = path.join(dir, name + ext);
        fs.accessSync(file, fs.constants.X_OK);
        return fs.statSync(file).isFile();
      } catch { return false; }
    }));
    return [role, found ? name : 'missing ' + name];
  }));
  if (cache.size >= 8) cache.clear();
  cache.set(key, { value, until: Date.now()+30000 });
  return value;
}

// Hash only the tracked diff. Never forward source or a worker's free-form report.
export function workspaceProof(root) {
  const result = spawnSync('git',['diff','--no-ext-diff','--no-textconv','--binary','HEAD','--'],{
    cwd:root, timeout:3000, maxBuffer:4*1024*1024
  });
  return result.status === 0 && result.stdout.length ? digest(result.stdout) : null;
}

const changes = new Set(['self_heal','write_file','edit_file','surgical_edit','apply_patch','delegate','delegate_parallel','evolve_tool']);
const checks = new Set(['debug_run','verify','repro']);
const categories = ['typescript','javascript','python','kotlin','gradle','playwright','build','test','bug','repair','refactor'];
function save(file, data) {
  fs.mkdirSync(path.dirname(file), { recursive:true, mode:0o700 });
  const tmp = file + '.' + randomUUID();
  fs.writeFileSync(tmp, JSON.stringify(data), { mode:0o600, flag:'wx' });
  fs.renameSync(tmp,file);
}
function read(file) {
  try { return JSON.parse(fs.readFileSync(file,'utf8')); } catch { return null; }
}
export function workSession(input, root = process.cwd(), store = path.join(os.homedir(),'.nova-work')) {
  const tags = categories.filter(word => String(input).toLowerCase().includes(word));
  let scope;
  function files() {
    if (scope) return scope;
    const head = spawnSync('git',['rev-parse','--verify','HEAD'],{cwd:root,encoding:'utf8',timeout:1500});
    const version = head.status === 0 ? head.stdout.trim() : 'unversioned';
    const dir = path.join(store,digest(root),digest(version));
    scope = { state:path.join(dir,'latest.json'), lesson:path.join(dir,digest(tags.join('/'))+'.json') };
    return scope;
  }
  const failures = new Set();
  const causes = new Set();
  let handoff;
  let mutationFailed = false;
  let delegated = false;
  let artifact = null;
  let matchedRegression = false;
  let edited = false, revision = 0, proven = false, method, attempts = 0;
  const start = process.cpuUsage();
  const id = randomUUID();
  return {
    status() { return read(files().state); },
    hint() {
      const lesson = read(files().lesson);
      if (!tags.length || !lesson || !changes.has(lesson.method)) return '';
      const causes = ['assertion','syntax','dependency','type','timeout','exit'].filter(c => lesson.causes?.includes(c));
      return 'Earlier local check passed after ' + lesson.method + '. Prior failure categories ' + causes.join(', ') + '. Inspect current source and reproduce before reuse.';
    },
    observe(act, out, number) {
      const tool = act.tool;
      if (act.preview || out?.preview) return;
      const mutation = (tool==='reach' && act.action==='handoff') || (changes.has(tool) && tool !== 'self_heal' && (!['write_file','edit_file'].includes(tool) ||
        /\.(?:[cm]?[jt]sx?|py|rs|go|kt[s]?|java|swift|c|cpp|cs|rb|php|sh|css|html|vue|svelte)$/i.test(act.path || act.file || ''))) || (tool === 'self_heal' && ['repair','rollback','rebuild'].includes(act.action));
      const command = String(act.cmd || act.command || '').trim();
      const key = checks.has(tool) ? digest(JSON.stringify([
        path.resolve(root,String(act.cwd || '.')),act.shell || '',command,act.env || {}
      ])) : null;
      const check = checks.has(tool) && command.length > 0;
      if (!check && !mutation && !edited) return;
      if (tool==='reach' && act.action==='check' && edited) {
        attempts++;
        proven = out?.verified===true && out?.ok===true && !failures.size && method==='reach' && out.id===handoff;
      }
      const suite = !/[;&|\n`<>]/.test(command) && [
        /^node\s+--test\b/, /^(?:npm|yarn|pnpm|bun)\s+(?:run\s+)?(?:test|check|lint|build)\b/,
        /^(?:python3?\s+-m\s+)?(?:pytest|unittest)\b/,
        /^(?:npx\s+)?(?:vitest|jest|tsc|playwright\s+test)\b/,
        /^(?:cargo|go|swift|dotnet|mvn)\s+test\b/, /^(?:\.\/)?gradlew?\s+(?:test|check|build|testDebugUnitTest)\b/
      ].some(pattern=>pattern.test(command));
      if (mutation) {
        edited = true;
        revision = Math.max(revision, number);
        method = tool;
        if(tool==='reach') handoff=act.id;
        mutationFailed = out?.ok !== true;
        if (tool === 'delegate' || tool === 'delegate_parallel') delegated = true;
        if (delegated) artifact = workspaceProof(root);
        matchedRegression = false;
        proven = false;
      }
      // RUNNING (duplicate suppressed) is neutral: the original execution
      // owns the outcome; counting it as a failed check here would poison
      // proven/verification until the same command is re-run green.
      const neutralResult = out?.status === 'RUNNING' || out?.running === true;
      if (check && !neutralResult && (out?.ok === false || out?.timedOut || out?.cancelled || out?.verified === false)) {
        failures.add(key);
        const log = String(out?.output || '').slice(-8192);
        causes.add(out?.timedOut ? 'timeout' : /assert/i.test(log) ? 'assertion' :
          /syntaxerror/i.test(log) ? 'syntax' : /cannot find module/i.test(log) ? 'dependency' :
          /typeerror/i.test(log) ? 'type' : 'exit');
      }
      if (!edited) return;
      if (check && number > revision) {
        attempts++;
        const pass = out?.ok === true && out.exitCode === 0 && !out.timedOut && !out.cancelled && out.verified !== false;
        if (pass && failures.delete(key) && !/[;&|\n`<>]/.test(command)) matchedRegression = true;
        const stable = !delegated || (artifact && artifact === workspaceProof(root));
        proven = method!=='reach' && Boolean(stable) && pass && !mutationFailed && failures.size === 0 && (suite || matchedRegression);
      }
      const cpu = process.cpuUsage(start);
      const state = { id, tags, method, delegated, artifact, causes:[...causes], matchedRegression, step:number, attempts, unresolved:failures.size, proven,
        rssMB:Math.round(process.memoryUsage().rss/1048576), cpuMs:Math.round((cpu.user+cpu.system)/1000),
        at:new Date().toISOString() };
      try {
        save(files().state,state);
        if (proven && check && matchedRegression && tags.length) save(files().lesson,state);
      } catch { state.persistenceUnavailable = true; }
      return state;
    }
  };
}

export function pauseGate() {
  let pending, release;
  return {
    pause() {
      pending ??= new Promise(resolve => { release = resolve; });
    },
    resume() { release?.(); pending = release = undefined; },
    async wait(signal) {
      while (pending) {
        signal?.throwIfAborted();
        let stop;
        const abort = new Promise((_,reject) => {
          stop = () => reject(signal.reason);
          signal?.addEventListener('abort',stop,{once:true});
        });
        try { await Promise.race([pending,abort]); }
        finally { signal?.removeEventListener('abort',stop); }
      }
      signal?.throwIfAborted();
    }
  };
}

// Explicit local terminal shortcuts. No repository-supplied command interpolation.
export const recipes = Object.freeze({
  node: 'node --test',
  python: 'python3 -m pytest -q',
  types: 'tsc --noEmit',
  lsp: 'typescript-language-server --version',
  ast: 'ast-grep scan',
  worktrees: 'git worktree list --porcelain',
  containers: 'docker compose config --quiet',
  browser: 'playwright test --workers=1',
  visual: 'playwright test --workers=1 --grep @visual',
  profile: 'node --cpu-prof --test --test-concurrency=1',
  ci: 'gh run list --limit 5 --json headSha,status,conclusion',
  diff: 'git diff --check HEAD'
});

export async function remoteEvidence(root, signal) {
  const { execFile } = await import('node:child_process');
  const { promisify } = await import('node:util');
  const run = promisify(execFile);
  async function git(...args) {
    const {stdout} = await run('git', args, {
      cwd:root, timeout:15000, maxBuffer:65536, signal,
      env:{...process.env,GIT_TERMINAL_PROMPT:'0'}
    });
    return stdout.trim();
  }
  try {
    const branch = await git('symbolic-ref','--quiet','HEAD');
    const local = await git('rev-parse','--verify','HEAD');
    const refs = await git('ls-remote','--exit-code','--refs','origin',branch);
    const remote = refs.split('\n').map(line=>line.split('\t')).find(([,ref])=>ref===branch)?.[0];
    if (!/^(?:[0-9a-f]{40}|[0-9a-f]{64})$/.test(remote)) return {verified:false};
    const verified = remote === local && await git('rev-parse','HEAD') === local &&
      await git('symbolic-ref','--quiet','HEAD') === branch;
    return {verified,local,remote};
  } catch {
    return {verified:false, reason:signal?.aborted ? 'Cancelled' : 'Could not verify current branch against origin.'};
  }
}
