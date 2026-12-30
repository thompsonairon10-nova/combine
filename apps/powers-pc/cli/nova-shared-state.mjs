import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {createHash, randomUUID} from 'node:crypto';

const STATE_DIR = path.join(os.homedir(), '.nova-cli', 'shared-sessions');
function sessionPath(sessionId) {
  return path.join(STATE_DIR, String(sessionId || 'default').replace(/[^a-zA-Z0-9._-]/g, '_') + '.json');
}

export function listSharedSessions() {
  if (!fs.existsSync(STATE_DIR)) return [];
  return [...new Set(fs.readdirSync(STATE_DIR).filter(f => /\.json(\.keys)?$/.test(f))
    .map(f => f.replace(/\.json(\.keys)?$/, '')))];
}

// Existing session files remain the baseline. Each new key is independently
// replaced, so unrelated writers never contend or leave a lock after a crash.
export function getSharedState(sessionId = 'default', key = null) {
  const p = sessionPath(sessionId);
  const baseline = fs.existsSync(p) ? JSON.parse(fs.readFileSync(p, 'utf8')) : {};
  const state = {...baseline.state};
  let updatedAt = baseline.updatedAt || null;
  const dir = p + '.keys';
  if (fs.existsSync(dir)) {
    for (const name of fs.readdirSync(dir)) {
      if (!/^[a-f0-9]{64}$/.test(name)) continue;
      const entry = JSON.parse(fs.readFileSync(path.join(dir,name), 'utf8'));
      Object.defineProperty(state, entry.key, {value:entry.value, enumerable:true, writable:true, configurable:true});
      if (!updatedAt || entry.updatedAt > updatedAt) updatedAt = entry.updatedAt;
    }
  }
  return key ? {ok:true,sessionId,key,value:Object.hasOwn(state,key) ? state[key] ?? null : null,updatedAt}
    : {ok:true,sessionId,state,updatedAt};
}

export function setSharedState(sessionId = 'default', key, value) {
  if (!key) return {ok:false,error:'key required'};
  const dir = sessionPath(sessionId) + '.keys';
  fs.mkdirSync(dir,{recursive:true,mode:0o700});
  const file = path.join(dir,createHash('sha256').update(String(key)).digest('hex'));
  const tmp = path.join(dir,randomUUID()+'.tmp');
  const entry = {key:String(key),value,updatedAt:new Date().toISOString()};
  try {
    fs.writeFileSync(tmp,JSON.stringify(entry),{flag:'wx',mode:0o600});
    fs.renameSync(tmp,file);
    return {ok:true,sessionId,...entry};
  } finally {
    fs.rmSync(tmp,{force:true});
  }
}
