import { previewSource } from './nova-sandbox.mjs';
import { loadedIdentity, assessFreshness, assessFreshnessCached, describeRuntimeFreshness } from './nova-runtime-version.mjs';
import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { createHash, randomUUID } from 'node:crypto';

const ROOT = path.dirname(fileURLToPath(import.meta.url));
const STORE = path.join(os.homedir(), '.nova-cli', 'self-heal');
const DEFAULT_SOURCES = new Set(['nova-powers.mjs','nova-powers-ui/fancy-server.mjs','nova-grandmaster.mjs','nova-tools.mjs','nova-search-results.mjs','nova-self-heal.mjs','nova-runtime-version.mjs','nova-capabilities.mjs','nova-omega.mjs']);

function listSourceFiles() {
  try {
    const names = fs.readdirSync(ROOT, { withFileTypes: true })
      .filter(e => e.isFile() && e.name.endsWith('.mjs'))
      .map(e => e.name)
      .sort();
    if (fs.existsSync(path.join(ROOT, 'nova-powers-ui', 'fancy-server.mjs'))) names.push('nova-powers-ui/fancy-server.mjs');
    return names;
  } catch {
    return [...DEFAULT_SOURCES];
  }
}
const safeFile = name => {
  const raw = String(name || '').replaceAll('\\', '/');
  const allowed = new Set(listSourceFiles());
  if (!raw.endsWith('.mjs') || !allowed.has(raw)) {
    throw new Error(`Self-repair is limited to Nova-Powers .mjs modules in ${ROOT}.`);
  }
  return path.join(ROOT, raw);
};
function hash(bytes) { return createHash('sha256').update(bytes).digest('hex'); }
function syntax(file) {
  const r = spawnSync(process.execPath, ['--check', file], { encoding:'utf8', timeout:30000, windowsHide:true });
  if (r.error || r.status === null) {
    const cause = r.error?.message || (r.signal ? `checker terminated by ${r.signal}` : 'checker did not return an exit status');
    return { ok:false, unavailable:true, file:path.basename(file), error:`Syntax checker unavailable: ${cause}` };
  }
  return r.status === 0 ? { ok:true, file:path.basename(file) } : { ok:false, file:path.basename(file), error:(r.stderr || r.stdout || 'Syntax check failed').trim() };
}
// Reuse only successful syntax checks within this Node process.
const checked = new Map();
function incrementalSyntax(file) {
  let key;
  try { key = hash(fs.readFileSync(file)); } catch { return syntax(file); }
  if (checked.get(file)===key) return {ok:true,file:path.basename(file),cached:true};
  const result=syntax(file);
  if (result.ok && hash(fs.readFileSync(file))===key) {
    if (checked.size>=512) checked.delete(checked.keys().next().value);
    checked.set(file,key);
  }
  return result;
}
function snapshot(file) {
  fs.mkdirSync(STORE,{recursive:true});
  const dir=path.join(STORE,`${path.basename(file)}-${new Date().toISOString().replace(/[:.]/g,'-')}`);
  fs.mkdirSync(dir,{recursive:true});
  fs.copyFileSync(file,path.join(dir,path.basename(file)));
  fs.writeFileSync(path.join(dir,'source.sha256'),`${hash(fs.readFileSync(file))}\n`);
  return dir;
}
function snapshotDirs(name) {
  try { return fs.readdirSync(STORE,{withFileTypes:true}).filter(e=>e.isDirectory()&&e.name.startsWith(`${path.basename(name)}-`)).map(e=>e.name).sort(); } catch { return []; }
}
function latestSnapshotHash(name) {
  const dirs = snapshotDirs(name);
  if (!dirs.length) return null;
  try { return fs.readFileSync(path.join(STORE,dirs[dirs.length-1],'source.sha256'),'utf8').trim(); } catch { return null; }
}
function pruneSnapshots(keep = 10) {
  try {
    const known = listSourceFiles();
    const byFile = new Map();
    for (const e of fs.readdirSync(STORE,{withFileTypes:true})) {
      if (!e.isDirectory()) continue;
      const name = known.find(n => e.name.startsWith(`${path.basename(n)}-`));
      if (!name) continue;
      if (!byFile.has(name)) byFile.set(name, []);
      byFile.get(name).push(e.name);
    }
    for (const dirs of byFile.values()) {
      dirs.sort();
      for (const d of dirs.slice(0, Math.max(0, dirs.length - keep))) {
        try { fs.rmSync(path.join(STORE,d),{recursive:true,force:true}); } catch {}
      }
    }
  } catch {}
}
function journal(entry) {
  fs.mkdirSync(STORE,{recursive:true});
  fs.appendFileSync(path.join(STORE,'events.jsonl'),JSON.stringify({at:new Date().toISOString(),...entry})+'\n');
}
function npmCmd() {
  return process.platform === 'win32' ? 'npm.cmd' : 'npm';
}

export const NovaSelfHeal = {
  async startup() {
    const findings=[];
    for(const name of listSourceFiles()){const file=path.join(ROOT,name);if(!fs.existsSync(file))continue;const check=syntax(file);if(!check.ok)findings.push({file:name,error:check.error});}
    if(findings.some(f=>f.error?.startsWith('Syntax checker unavailable:'))){journal({event:'startup-check-unavailable',findings});return {ok:false,unavailable:true,findings};}
    if(findings.length){journal({event:'startup-check-failed',findings});return {ok:false,findings};}
    for(const name of listSourceFiles()){const file=path.join(ROOT,name);if(!fs.existsSync(file))continue;if(latestSnapshotHash(name)!==hash(fs.readFileSync(file)))snapshot(file);}
    pruneSnapshots();
    const runtimeFreshness = assessFreshness();
    journal({event:'healthy-start',files:listSourceFiles().length,runtime:{loadedHead:runtimeFreshness.loadedHeadShort,stale:runtimeFreshness.stale,changedFiles:runtimeFreshness.changedFiles}});
    return {ok:true,files:listSourceFiles(),runtime:runtimeFreshness,runtimeDescription:describeRuntimeFreshness(runtimeFreshness)};
  },
  async inspect(name) {
    if (!name) {
      const files = listSourceFiles();
      const checks = files.map(n => syntax(path.join(ROOT,n)));
      const ok = checks.every(c => c.ok);
      journal({event:'inspect-all',ok,count:checks.length});
      return { ok, files: checks };
    }
    const file=safeFile(name), check=syntax(file);
    journal({event:'inspect',file:path.basename(file),ok:check.ok,error:check.error||null});
    return check;
  },
  async preview(name,target,replacement,testSource = '') {
    const file=safeFile(name), before=fs.readFileSync(file,'utf8');
    if(typeof target!=='string'||!target||typeof replacement!=='string')throw new Error('Preview needs an exact source block and replacement text.');
    const first=before.indexOf(target);
    if(first<0||before.indexOf(target,first+1)>=0)throw new Error('The target must match exactly once; no file changed.');
    const next=before.slice(0,first)+replacement+before.slice(first+target.length);
    return { ...previewSource(next,testSource), file:path.basename(file), liveChanged:false, runtimeFreshness: assessFreshnessCached() };
  },
  async repair(name,target,replacement,testSource = '') {
    const runtimeStale = assessFreshnessCached();
    if (runtimeStale.stale) {
      journal({event:'repair-refused-stale-runtime',file:String(name||''),loadedHead:runtimeStale.loadedHeadShort,diskHead:runtimeStale.diskHeadShort,changedFiles:runtimeStale.changedFiles});
      return { ok:false, liveChanged:false, staleRuntime:true, runtimeFreshness:runtimeStale,
        error:`Refusing source repair from a stale runtime (${describeRuntimeFreshness(runtimeStale)}). Restart this process to load current code, re-inspect, then repair — defects fixed after the loaded revision must not be re-repaired.` };
    }
    const file=safeFile(name), before=fs.readFileSync(file,'utf8');
    if(typeof target!=='string'||!target||typeof replacement!=='string')throw new Error('Repair needs an exact source block and replacement text.');
    const first=before.indexOf(target);
    if(first<0||before.indexOf(target,first+1)>=0)throw new Error('The target must match exactly once; no file changed.');
    const next=before.slice(0,first)+replacement+before.slice(first+target.length);
    const trial=previewSource(next,testSource);
    if(!trial.ok)return { ok:false, liveChanged:false, stage:trial.stage, error:trial.error };
    if(fs.readFileSync(file,'utf8')!==before)return { ok:false, liveChanged:false, error:'Source changed during preview; inspect it again.' };
    const backup=snapshot(file);
    if (hash(fs.readFileSync(path.join(backup,path.basename(file)))) !== hash(before) ||
        fs.readFileSync(file,'utf8') !== before)
      return {ok:false,liveChanged:false,error:'Source changed during snapshot. Inspect again.'};
    const replace = (expected, content) => {
      const tmp=path.join(path.dirname(file),'.nova-repair-'+randomUUID());
      try {
        fs.writeFileSync(tmp,content,{flag:'wx', mode:fs.statSync(file).mode});
        if(fs.readFileSync(file,'utf8')!==expected) return false;
        fs.renameSync(tmp,file);
        return true;
      } finally { fs.rmSync(tmp,{force:true}); }
    };
    if(!replace(before,next)) return {ok:false,liveChanged:false,error:'Source changed. Inspect again.'};
    try {
      const check=syntax(file);
      if(!check.ok) throw Error(check.error);
      const installed=fs.readFileSync(file,'utf8');
      if(installed!==next) throw Error('Installed source changed.');
      if(testSource) {
        const regression=previewSource(installed,testSource);
        if(!regression.ok) throw Error(regression.error);
      }
      if(fs.readFileSync(file,'utf8')!==next) throw Error('Concurrent edit during verification.');
      journal({event:'repair-verified',file:path.basename(file),backup});
      return {ok:true,file:path.basename(file),backup,verified:true,checks:trial.checks};
    } catch (err) {
      const rolledBack=replace(next,before) && fs.readFileSync(file,'utf8')===before;
      journal({event:rolledBack?'repair-rolled-back':'repair-conflict',file:path.basename(file),backup});
      return {ok:false,rolledBack,error:err.message,backup};
    }
  },
  async rollback(name) {
    const file=safeFile(name);
    if(!fs.existsSync(STORE))throw new Error('No recovery snapshots exist.');
    const dirs=fs.readdirSync(STORE,{withFileTypes:true}).filter(x=>x.isDirectory()&&x.name.startsWith(`${path.basename(file)}-`)).map(x=>x.name).sort().reverse();
    for(const dir of dirs){
      const candidate=path.join(STORE,dir,path.basename(file));
      if(!fs.existsSync(candidate))continue;
      const data=fs.readFileSync(candidate);
      if(hash(data)!==fs.readFileSync(path.join(STORE,dir,'source.sha256'),'utf8').trim())continue;
      const check=syntax(candidate);
      if(check.unavailable)return {ok:false,unavailable:true,error:check.error};
      if(!check.ok)continue;
      fs.copyFileSync(candidate,file);
      journal({event:'rollback-restored',file:path.basename(file),backup:dir});
      return {ok:true,file:path.basename(file),backup:dir,verified:true};
    }
    return {ok:false,error:'No syntax-valid snapshot was available.'};
  },
  async rebuild(opts = {}) {
    const install = opts.install === true;
    const files = listSourceFiles();
    const checks = files.map(n => incrementalSyntax(path.join(ROOT,n)));
    const syntaxOk = checks.every(c => c.ok);
    let installResult = null;
    if (install) {
      const r = spawnSync(npmCmd(), ['install'], { cwd: ROOT, encoding:'utf8', timeout: 10*60*1000, windowsHide:true, shell: process.platform === 'win32' });
      installResult = { ok: r.status === 0, status: r.status, output: ((r.stdout||'') + (r.stderr||'')).trim().slice(-4000) };
    }
    const result = { ok: syntaxOk && (installResult ? installResult.ok : true), root: ROOT, syntaxOk, filesChecked: checks.length, reused: checks.filter(c=>c.cached).length, failures: checks.filter(c=>!c.ok), install: installResult };
    journal({event:'rebuild', ...result, failures: result.failures });
    return result;
  },
  runtime() {
    const freshness = assessFreshness();
    return { ok:true, pid: process.pid,
      identity: { startedAt: loadedIdentity.startedAt, argvPath: loadedIdentity.argvPath, rootDir: loadedIdentity.rootDir,
        gitHead: loadedIdentity.gitHead, gitDirtyCount: loadedIdentity.gitDirtyCount,
        modulesWatched: Object.keys(loadedIdentity.moduleHashes || {}) },
      freshness, description: describeRuntimeFreshness(freshness),
      note: freshness.stale ? 'This process is running outdated code. Restart it (with checkpoints preserved) before diagnosing or repairing defects — the defect may already be fixed on disk.' : 'This process runs the current on-disk code.' };
  },
  status() {
    const freshness = assessFreshnessCached();
    return { ok:true, root: ROOT, store: STORE, files: listSourceFiles(), runtime: freshness,
      runtimeDescription: describeRuntimeFreshness(freshness),
      note: freshness.stale ? 'STALE runtime: this process loaded older code than disk. Restart to load current code before repairing. Repairs are source-level (syntax-verified) and only take effect after restart.' : 'Repairs are source-level (syntax-verified). A running process must be restarted to load repaired code.' };
  }
};
