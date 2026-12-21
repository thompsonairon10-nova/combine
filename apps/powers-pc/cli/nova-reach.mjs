import fs from 'node:fs/promises';
import path from 'node:path';
import { createHash,randomUUID } from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { homedir } from 'node:os';
import { recipes } from './nova-work.mjs';
import { windowStats } from './nova-window.mjs';

const root = path.dirname(fileURLToPath(import.meta.url));
const hash = text => createHash('sha256').update(text).digest('hex');
const assistants = ['opencode','hermes','antigravity','codex'];
const sensitive = /(?:\.env\b|private.key|password|secret|credential|token\b|api[-_ ]?key|authorization|bearer\s|\b(?:sk-|ghp_|oc_sk_)|keystore|\.pem\b|\.jks\b|\.p12\b|config\.)/i;

async function fingerprint(base,name) {
  if (!/^[\w.-]+(?:\/[\w.-]+)*$/.test(name) || name.split('/').some(p=>p.startsWith('.')) ||
      sensitive.test(name) || !/\.(?:[cm]?[jt]sx?|py|java|kt|swift|css|html|go|rs|md|rb|cpp|c|h)$/.test(name))
    throw Error('Expected a relative project source path.');
  const file = path.join(base,name);
  if (await fs.realpath(path.dirname(file)) !== path.dirname(file)) throw Error('Linked directories are excluded.');
  let stat;
  try { stat=await fs.lstat(file); } catch(e) { if(e.code==='ENOENT') return null; throw e; }
  if (!stat.isFile() || stat.size>4*1024*1024 || stat.nlink>1) throw Error('Expected a regular source file up to 4 MiB.');
  return hash(await fs.readFile(file));
}

export function createReach(base=root,store=path.join(homedir(),'.nova-cli','reach')) {
  const dir=path.join(store,hash(base));
  const record = id => path.join(dir,id+'.json');
  const save = async row => {
    const tmp=record(row.id)+'.'+randomUUID();
    await fs.writeFile(tmp,JSON.stringify(row),{flag:'wx',mode:0o600});
    await fs.rename(tmp,record(row.id));
  };
  return async function reach(act,dispatch,signal) {
    const {target,task='',file='',id='',action='list'}=act;
    if (action==='list') return {ok:true,assistants,host:process.platform,local:['read_window','browser','verify'],windows:windowStats()};
    if (action==='browser') return dispatch({tool:'browser',action:'status'});
    if (action==='inspect') {
      if (!await fingerprint(base,file)) throw Error('Source missing.');
      return dispatch({tool:'read_window',path:path.join(base,file),line:Math.max(1,Number(act.line)||1),radius:40});
    }
    if (!/^[a-zA-Z0-9_-]{1,80}$/.test(id) || typeof id!=='string') throw Error('Use a stable handoff ID.');
    await fs.mkdir(dir,{recursive:true,mode:0o700});
    let previous;
    try { previous=JSON.parse(await fs.readFile(record(id),'utf8')); } catch(e) { if(e.code!=='ENOENT') throw e; }
    if (action==='release') {
      if (!previous || act.approved!==true) throw Error('Inspect the handoff before releasing.');
      const owner=JSON.parse(await fs.readFile(path.join(dir,'active','owner'),'utf8'));
      if (owner.id!==id) throw Error('Different handoff active.');
      try { process.kill(owner.pid,0); throw Error('Controller still running.'); }
      catch(e) { if(e.code!=='ESRCH') throw e; }
      await fs.unlink(path.join(dir,'active','owner'));
      await fs.rmdir(path.join(dir,'active'));
      return {ok:true,id,state:'released',verified:false};
    }
    if (action==='reconcile') {
      if (!previous || act.approved!==true || !['reserved','dispatched','uncertain'].includes(previous.state))
        throw Error('Expected an interrupted handoff.');
      try { await fs.stat(path.join(dir,'active')); throw Error('Controller active or not released.'); }
      catch(e) { if(e.code!=='ENOENT') throw e; }
      previous.after=await fingerprint(base,previous.file);
      previous.state=previous.after && previous.after!==previous.before?'needs-verification':'no-change';
      await save(previous);
      return {ok:true,...previous,verified:false};
    }
    if (action==='status') {
      if (!previous) return {ok:false,error:'Unknown handoff'};
      const current=await fingerprint(base,previous.file);
      return {ok:true,...previous,unchanged:!!current && current===previous.after,verified:false};
    }
    if (action==='check') {
      if (!previous?.after || !['needs-verification','checked','failed'].includes(previous.state) ||
          act.approved!==true || !['node','python','types','browser','visual'].includes(target))
        throw Error('Choose an existing changed handoff and an approved project suite.');
      if (previous.after!==await fingerprint(base,previous.file)) throw Error('Artifact changed. Inspect before proceeding.');
      const check=await dispatch({tool:'verify',cmd:recipes[target],cwd:base,approved:true});
      signal?.throwIfAborted();
      const verified=check?.ok===true && check.verified===true && check.exitCode===0 && !check.timedOut &&
        !check.cancelled && previous.after===await fingerprint(base,previous.file);
      previous.state=verified?'checked':'failed';
      previous.suite=target;
      await save(previous);
      return {ok:verified,verified,id,state:previous.state,output:verified?'Artifact unchanged and suite passed.':'Check failed or artifact changed.'};
    }
    if (action!=='handoff' || !assistants.includes(target) || act.approved!==true) throw Error('An approved assistant handoff is required.');
    if (typeof task!=='string' || !task.trim() || task.length>4000 || sensitive.test(task)) throw Error('Supply a bounded task without credentials.');
    if (previous) return {ok:false,error:'ID already reserved. Reconcile with reach status.',state:previous.state};
    signal?.throwIfAborted();
    const before=await fingerprint(base,file);
    let prior;
    if (act.parent) {
      if (!/^[a-zA-Z0-9_-]{1,80}$/.test(act.parent)) throw Error('Invalid prior task ID.');
      prior=JSON.parse(await fs.readFile(record(act.parent),'utf8'));
      if (!before || prior.file!==file || prior.state!=='checked' || prior.after!==before)
        throw Error('Prior task needs a verified, current artifact.');
    }
    const lock=path.join(dir,'active');
    try { await fs.mkdir(lock); } catch(e) {
      if(e.code==='EEXIST') return {ok:false,error:'Another handoff is active or interrupted. Reconcile before continuing.'};
      throw e;
    }
    const row={id,target,file,before,parent:prior?.id,state:'reserved',at:Date.now()};
    try {
      await fs.writeFile(path.join(lock,'owner'),JSON.stringify({pid:process.pid,id}),{mode:0o600});
      await fs.writeFile(record(id),JSON.stringify(row),{flag:'wx',mode:0o600});
      try {
        const status=await dispatch({tool:target,action:'status'});
        const info=status?.[target==='antigravity'?'agy':target];
        if (!status?.ok || !info?.installed) throw Error('Assistant unavailable or unconfigured.');
        signal?.throwIfAborted();
        if (before!==await fingerprint(base,file)) throw Error('Source changed before dispatch.');
        row.state='dispatched';
        await save(row);
        const response=await dispatch({tool:target,action:'ask',approved:true,
          prompt:(prior?'Continue from the locally checked '+prior.suite+' result on this file. ':'')+'Work only on '+file+' in this project. Do not delegate, publish or access credentials. Report checks. Task: '+task});
        signal?.throwIfAborted();
        row.after=await fingerprint(base,file);
        row.state=!response?.ok?'uncertain':!row.after || before===row.after?'no-change':'needs-verification';
        await save(row);
        return {ok:row.state==='needs-verification',...row,verified:false,
          output:'Handoff '+id+' '+row.state+'. Inspect the diff and run local regression checks.'};
      } catch(err) {
        row.state=row.state==='reserved'?'blocked':'uncertain';
        await save(row);
        if(signal?.aborted) throw err;
        return {ok:false,id,state:row.state,error:row.state==='blocked'?'Assistant unavailable or source changed.':'Check local files before retrying.'};
      }
    } finally { await fs.rm(path.join(lock,'owner'),{force:true}); await fs.rmdir(lock); }
  };
}
export const reach = createReach();

// The existing @Powers job road supplies the text after the mention.
// Only status queries take this shortcut. Never forward group transcripts.
export async function groupReachStatus(text, query=reach) {
  const match=String(text).trim().match(/^\/reach\s+(list|status\s+([a-z0-9_-]{1,80}))$/i);
  if (!match) return null;
  if (!match[2]) return 'Powers handoff adapters: '+assistants.join(', ')+'. Availability is checked before dispatch. Use /reach status <id>.';
  const row=await query({action:'status',id:match[2]});
  if (!row.ok) return 'Unknown handoff ID.';
  const evidence=row.state==='checked' && row.unchanged?'local '+row.suite+' check passed':'not verified';
  return [row.id,row.target,row.state,evidence].join(' · ');
}
