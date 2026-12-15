// Only explicit, low-sensitivity presentation preferences are retained.
import { readFileSync, writeFileSync, mkdirSync, renameSync, unlinkSync } from 'node:fs';
import { join } from 'node:path';
import { homedir } from 'node:os';
import { randomUUID } from 'node:crypto';
const defaultDir = join(homedir(), '.nova-cli');
const sensitive = /password|secret|token|credential|api.?key|bank|payment|medical|diagnos|address|phone number|https?:|[\r\n]/i;
const patterns = [
  [/^(?:concise|short|brief) (?:answers|responses|replies)$/i,'Prefers concise answers'],
  [/^(?:detailed|thorough|long) (?:answers|responses|replies|explanations)$/i,'Prefers detailed explanations'],
  [/^(?:examples|code examples)(?: in (?:answers|responses|replies))?$/i,'Prefers examples in answers'],
  [/^bullet points(?: in (?:answers|responses|replies))?$/i,'Prefers bullet points'],
  [/^(dark|light) (?:theme|mode)$/i, m=>'Prefers ' + m[1].toLowerCase() + ' theme'],
  [/^(python|javascript|typescript|kotlin|java|rust|swift) (?:code|examples)$/i, m=>'Prefers ' + m[1] + ' examples']
];
export function preferenceFromText(text) {
  if (typeof text !== 'string' || text.length > 180 || sensitive.test(text)) return null;
  const m = text.trim().match(/^(?:remember (?:that )?)?I prefer ([^.!?]+)[.!]?$/i);
  if (!m) return null;
  for (const [pattern, value] of patterns) {
    const hit = m[1].trim().match(pattern);
    if (hit) return typeof value === 'function' ? value(hit) : value;
  }
  return null;
}
function read(dir) {
  try {
    const s = JSON.parse(readFileSync(join(dir,'preferences.json'),'utf8'));
    return { enabled:s.enabled !== false, items:Array.isArray(s.items) ? s.items.filter(x=>typeof x==='string').slice(-20) : [] };
  } catch { return {enabled:true,items:[]}; }
}
function save(dir, state) {
  mkdirSync(dir,{recursive:true,mode:0o700});
  const tmp=join(dir,'preferences.'+randomUUID()+'.tmp');
  try { writeFileSync(tmp,JSON.stringify(state,null,2),{mode:0o600,flag:'wx'});renameSync(tmp,join(dir,'preferences.json')); }
  finally { try { unlinkSync(tmp); } catch {} }
}
export function observePreferences(text, dir=defaultDir) {
  const state=read(dir);
  const t=String(text || '').trim().toLowerCase();
  let changed=false;
  if (/^(forget|clear|delete) my preferences[.!]?$/.test(t)) {state.items=[];changed=true;}
  else if (/^stop learning my preferences[.!]?$/.test(t)) {state.enabled=false;changed=true;}
  else if (/^(start|resume) learning my preferences[.!]?$/.test(t)) {state.enabled=true;changed=true;}
  else if (state.enabled) {
    const p=preferenceFromText(text);
    if (p && !state.items.some(x=>x.toLowerCase()===p.toLowerCase())) {
      state.items=[...state.items,p].slice(-20);changed=true;
    }
  }
  if(changed) save(dir,state);
  return state;
}
export function preferenceBlock(dir=defaultDir) {
  const s=read(dir);
  return s.enabled && s.items.length ? '\n[Explicit presentation preferences, for style only]\n'+s.items.map(x=>'- '+x).join('\n') : '';
}
