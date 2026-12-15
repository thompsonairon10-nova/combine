// Durable background checkpoints. Uncertain side effects always require review.
import { mkdirSync, readFileSync, writeFileSync, renameSync, readdirSync, unlinkSync } from 'node:fs';
import { join } from 'node:path';
import { homedir } from 'node:os';
import { randomUUID } from 'node:crypto';
const dirDefault = join(homedir(), '.nova-cli', 'background-checkpoints');
const readOnly = new Set(['read_file','read_window','list_dir','glob','grep','search_files','list_skills','load_skill','find_app']);
export const isRecoveryRead = tool => readOnly.has(String(tool || ''));
export function safeCheckpointTask(task) {
  if (typeof task !== 'string' || task.length > 8000 ||
      /password|secret|credential|authorization|bearer|api.?key|access.?token|private.?key|-----BEGIN|sk-[\w-]{12,}|gh[pousr]_/i.test(task)) return null;
  return task;
}
function pathFor(dir,id) {
  if (!/^bg-[a-z0-9-]{4,80}$/.test(String(id))) throw Error('Invalid background job ID.');
  return join(dir,id+'.json');
}
export function saveBackground(record, dir=dirDefault) {
  const path=pathFor(dir,record.id);
  mkdirSync(dir,{recursive:true,mode:0o700});
  const tmp=path+'.'+randomUUID()+'.tmp';
  try { writeFileSync(tmp,JSON.stringify(record,null,2),{mode:0o600,flag:'wx'});renameSync(tmp,path); }
  finally { try { unlinkSync(tmp); } catch {} }
}
export function readBackground(id, dir=dirDefault) {
  try { return JSON.parse(readFileSync(pathFor(dir,id),'utf8')); } catch { return null; }
}
export function listBackground(dir=dirDefault) {
  try { return readdirSync(dir).filter(n=>/^bg-[a-z0-9-]+\.json$/.test(n))
    .map(n=>readBackground(n.slice(0,-5),dir)).filter(Boolean); } catch { return []; }
}
export function processAlive(pid) {
  if (!Number.isInteger(pid) || pid < 1) return false;
  try { process.kill(pid,0);return true; } catch(e) { return e.code !== 'ESRCH'; }
}
export function canAutoRecover(r, alive=processAlive) {
  return !!r && r.status==='running' && !alive(r.ownerPid) && r.localOnly===true &&
    r.readOnly===true && !!safeCheckpointTask(r.task) && (r.recoveryAttempts || 0)<1;
}
export function claimRecovery(id, dir=dirDefault) {
  const lock=pathFor(dir,id)+'.recovery-lock';
  try { writeFileSync(lock,String(process.pid),{mode:0o600,flag:'wx'});return true; }
  catch { return false; }
}

export function releaseRecovery(id, dir=dirDefault) {
  try { unlinkSync(pathFor(dir,id)+'.recovery-lock'); } catch {}
}
