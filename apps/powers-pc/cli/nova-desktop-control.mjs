// Owner takeover for the PC display. The lease is shared between the display
// server and Powers processes. No input is accepted before an owner starts it.
import { readFileSync, writeFileSync, mkdirSync, renameSync, unlinkSync } from 'node:fs';
import { join } from 'node:path';
import { homedir } from 'node:os';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { randomUUID } from 'node:crypto';
import { macDesktop } from './nova-macos-desktop.mjs';

const exec = promisify(execFile);
const dir = join(homedir(), '.nova-cli');
const file = join(dir, 'desktop-takeover.json');
const LEASE_MS = 15 * 60 * 1000;

export function desktopLease(now = Date.now()) {
  try {
    const state = JSON.parse(readFileSync(file, 'utf8'));
    if (state.owner && Number.isFinite(state.until))
      return { takenOver: true, until: state.until, inputExpired: state.until <= now };
    return { takenOver: false };
  } catch (e) {
    if (e.code === 'ENOENT') return { takenOver: false };
    // An unreadable lease must never enable automation.
    return { takenOver: true, error: 'Desktop control state is unreadable.' };
  }
}
export function setDesktopTakeover(active, now = Date.now()) {
  mkdirSync(dir, { recursive: true, mode: 0o700 });
  if (!active) {
    try { unlinkSync(file); } catch (e) { if (e.code !== 'ENOENT') throw e; }
    return { takenOver: false };
  }
  const temp = file + '.' + randomUUID() + '.tmp';
  writeFileSync(temp, JSON.stringify({ owner: true, until: now + LEASE_MS }), { mode: 0o600, flag: 'wx' });
  renameSync(temp, file);
  return { takenOver: true, until: now + LEASE_MS };
}

export function normalizePointer(x, y, geometry) {
  if (![x,y,geometry?.left,geometry?.top,geometry?.width,geometry?.height].every(Number.isFinite) ||
      x < 0 || x > 1 || y < 0 || y > 1 || geometry.width < 1 || geometry.height < 1) return null;
  return { x: Math.round(geometry.left + x * (geometry.width - 1)),
    y: Math.round(geometry.top + y * (geometry.height - 1)) };
}
const keys = new Set(['enter','return','tab','escape','esc','backspace','delete','left','right','up','down','space']);
export function validDesktopKey(key) {
  const p = String(key || '').toLowerCase().split('+');
  return p.length <= 5 && (keys.has(p.at(-1)) || /^[a-z0-9]$/.test(p.at(-1) || '')) &&
    p.slice(0,-1).every(x => ['cmd','command','ctrl','control','alt','option','shift'].includes(x));
}
async function win(script) {
  try {
    const { stdout } = await exec('powershell.exe', ['-NoProfile','-NonInteractive','-Command',script],
      { timeout: 15000, windowsHide: true, maxBuffer: 1024 * 1024 });
    return { ok: true, output: stdout.trim() };
  } catch { return { ok: false, error: 'Windows desktop action failed.' }; }
}
const psQuote = s => "'" + String(s).replace(/'/g, "''") + "'";
const winNative = `Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public static class NovaDesktopInput {
 [DllImport("user32.dll")] public static extern bool SetCursorPos(int x,int y);
 [DllImport("user32.dll")] public static extern void mouse_event(uint flags,uint dx,uint dy,uint data,UIntPtr extra);
}
'@
`;
let geometryCache = null;
export async function desktopAccess(prompt = false) {
  if (process.platform === 'darwin') {
    const status = await macDesktop(prompt ? 'prompt' : 'status');
    return status?.ok === true && status.accessibility === true;
  }
  return process.platform === 'win32';
}
export async function desktopGeometry() {
  if (geometryCache && Date.now() - geometryCache.at < 5000) return geometryCache.value;
  const value = await readDesktopGeometry();
  if (value?.ok) geometryCache = { at: Date.now(), value };
  return value;
}
async function readDesktopGeometry() {
  if (process.platform === 'darwin') return macDesktop('screen-info');
  if (process.platform === 'win32') {
    const r = await win('Add-Type -AssemblyName System.Windows.Forms; $b=[System.Windows.Forms.SystemInformation]::VirtualScreen; @{left=$b.Left;top=$b.Top;width=$b.Width;height=$b.Height;ok=$true} | ConvertTo-Json -Compress');
    try { return JSON.parse(r.output); } catch { return { ok:false, error:'Could not read screen geometry.' }; }
  }
  return { ok:false, error:'Desktop control is available on macOS and Windows.' };
}
export async function ownerDesktopInput(body) {
  const lease = desktopLease();
  if (!lease.takenOver || lease.inputExpired || lease.error) return { ok:false, error:'Take over the computer first.' };
  const action = body?.action;
  let result;
  if (action === 'move' || action === 'click' || action === 'down' || action === 'up') {
    const geometry = await desktopGeometry();
    const point = normalizePointer(body.x, body.y, geometry);
    if (!point) return { ok:false, error:'Invalid screen coordinates.' };
    const right = body.button === 'right';
    if (process.platform === 'darwin') {
      if (action === 'move') result = await macDesktop('move', { ...point, drag: body.drag === 'left' || body.drag === 'right' ? body.drag : '' });
      else if (action === 'down' || action === 'up') result = await macDesktop('button', { ...point, button:right?'right':'left', down: action === 'down' });
      else result = await macDesktop('click', { ...point, button:right?'right':'left', double:body.double === true });
    } else if (process.platform === 'win32') {
      const place = `[NovaDesktopInput]::SetCursorPos(${point.x},${point.y}) | Out-Null; `;
      if (action === 'move') result = await win(winNative + place);
      else if (action === 'down') result = await win(winNative + place + `[NovaDesktopInput]::mouse_event(${right ? 8 : 2},0,0,0,[UIntPtr]::Zero);`);
      else if (action === 'up') result = await win(winNative + place + `[NovaDesktopInput]::mouse_event(${right ? 16 : 4},0,0,0,[UIntPtr]::Zero);`);
      else {
        const down = right ? 8 : 2, up = right ? 16 : 4;
        result = await win(winNative + place +
          Array.from({length:body.double === true ? 2 : 1}, () =>
            `[NovaDesktopInput]::mouse_event(${down},0,0,0,[UIntPtr]::Zero); [NovaDesktopInput]::mouse_event(${up},0,0,0,[UIntPtr]::Zero); Start-Sleep -Milliseconds 60; `).join(''));
      }
    }
  } else if (action === 'key') {
    if (!validDesktopKey(body.key)) return { ok:false, error:'Unsupported key.' };
    if (process.platform === 'darwin') result = await macDesktop('keys', { sequence:body.key });
    else if (process.platform === 'win32') {
      const parts = body.key.toLowerCase().split('+');
      const special = {enter:'{ENTER}',return:'{ENTER}',tab:'{TAB}',escape:'{ESC}',esc:'{ESC}',backspace:'{BACKSPACE}',delete:'{DELETE}',left:'{LEFT}',right:'{RIGHT}',up:'{UP}',down:'{DOWN}',space:' '};
      const prefix = parts.slice(0,-1).map(x=>({cmd:'',command:'',ctrl:'^',control:'^',alt:'%',option:'%',shift:'+'})[x]).join('');
      if (parts.some(x=>x === 'cmd' || x === 'command')) return {ok:false,error:'Use Ctrl on Windows.'};
      const seq = prefix + (special[parts.at(-1)] || parts.at(-1));
      result = await win('Add-Type -AssemblyName System.Windows.Forms; [System.Windows.Forms.SendKeys]::SendWait(' + psQuote(seq) + ')');
    }
  } else if (action === 'type') {
    if (typeof body.text !== 'string' || !body.text || body.text.length > 1000 || /[\r\n\x00]/.test(body.text))
      return {ok:false,error:'Enter a single line of up to 1000 characters.'};
    if (process.platform === 'darwin') result = await macDesktop('type', { text:body.text });
    else if (process.platform === 'win32') {
      const literal = body.text.replace(/[+^%~(){}\[\]]/g, c => '{' + c + '}');
      result = await win('Add-Type -AssemblyName System.Windows.Forms; [System.Windows.Forms.SendKeys]::SendWait(' + psQuote(literal) + ')');
    }
  } else if (action === 'scroll') {
    const amount = body.amount;
    if (!Number.isInteger(amount) || Math.abs(amount) > 20 || amount === 0) return {ok:false,error:'Invalid scroll amount.'};
    if (process.platform === 'darwin') result = await macDesktop('scroll', { amount });
    else if (process.platform === 'win32') result = await win(winNative + `[NovaDesktopInput]::mouse_event(2048,0,0,[uint32]([int64](${amount * 120}) -band 0xffffffff),[UIntPtr]::Zero)`);
  } else return {ok:false,error:'Unsupported desktop input.'};
  if (!result?.ok) return result || {ok:false,error:'Desktop input is unavailable.'};
  setDesktopTakeover(true);
  return {ok:true};
}
