import http from 'node:http';
import crypto from 'node:crypto';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { mkdirSync, readFileSync, writeFileSync, existsSync, unlinkSync } from 'node:fs';
import { join } from 'node:path';
import { homedir, tmpdir } from 'node:os';

const execFileAsync = promisify(execFile);
const ffmpeg = 'C:\\Users\\Watson\\AppData\\Local\\Microsoft\\WinGet\\Packages\\Gyan.FFmpeg_Microsoft.Winget.Source_8wekyb3d8bbwe\\ffmpeg-9.0.2-full_build\\bin\\ffmpeg.exe';
const store = join(homedir(), '.nova-cli');
const pairing = JSON.parse(readFileSync(join(store, 'pairing.json'), 'utf8'));
const token = String(pairing.secretHash || '').toLowerCase();
if (!/^[a-f0-9]{64}$/.test(token)) throw new Error('Nova PC link pairing is not configured.');

let capturePromise = null;
async function captureJpeg() {
  if (capturePromise) return capturePromise;
  capturePromise = (async () => {
    const target = join(tmpdir(), `nova-pc-${process.pid}.jpg`);
    try {
      await execFileAsync(ffmpeg, ['-hide_banner','-loglevel','error','-f','gdigrab','-framerate','1','-i','desktop','-frames:v','1','-vf','scale=1440:-1','-q:v','8','-y',target], { windowsHide:true, timeout:20000 });
      return readFileSync(target);
    } finally {
      try { unlinkSync(target); } catch {}
    }
  })().finally(() => { capturePromise = null; });
  return capturePromise;
}

function safeEqual(candidate) {
  const a = Buffer.from(String(candidate || ''));
  const b = Buffer.from(token);
  return a.length === b.length && crypto.timingSafeEqual(a, b);
}

const page = `<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="referrer" content="no-referrer"><title>Nova PC display</title>
<style>body{margin:0;background:#171717;color:#eee;font:16px system-ui}header{padding:12px;display:flex;gap:12px;align-items:center}header span{flex:1}button{padding:10px 16px;border-radius:12px}p{padding:0 12px;color:#bbb}img{width:100%;height:auto;display:block}</style>
<header><span>Nova PC display · View only</span><button id="toggle">Stop viewing</button></header><p id="state">Connecting to this computer…</p><img id="screen" alt="Current computer screen">
<script>const t=new URLSearchParams(location.search).get('k');history.replaceState(null,'',location.pathname);let active=true,blob='',timer;const img=document.querySelector('#screen'),state=document.querySelector('#state'),btn=document.querySelector('#toggle');btn.onclick=()=>{active=!active;btn.textContent=active?'Stop viewing':'Start viewing';if(!active){clearTimeout(timer);img.removeAttribute('src');if(blob)URL.revokeObjectURL(blob);blob='';state.textContent='Viewing stopped';}else refresh()};async function refresh(){if(!active)return;try{const r=await fetch('/frame?k='+encodeURIComponent(t),{cache:'no-store'});if(!r.ok)throw Error('Computer screen is unavailable');const next=URL.createObjectURL(await r.blob());img.src=next;if(blob)URL.revokeObjectURL(blob);blob=next;state.textContent='Live view · refreshes every 2 seconds';}catch(e){state.textContent=e.message;img.removeAttribute('src')}finally{if(active)timer=setTimeout(refresh,2000)}}addEventListener('pagehide',()=>{active=false;clearTimeout(timer);if(blob)URL.revokeObjectURL(blob)});if(t)refresh();else state.textContent='This display link has no access key.';</script>`;

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url || '/', 'http://localhost');
  const headers = { 'cache-control':'no-store', 'x-content-type-options':'nosniff', 'referrer-policy':'no-referrer', 'content-security-policy':"default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src 'self' blob:; connect-src 'self'; frame-ancestors 'none'" };
  if (req.method === 'GET' && url.pathname === '/' && safeEqual(url.searchParams.get('k'))) {
    res.writeHead(200,{...headers,'content-type':'text/html; charset=utf-8'});res.end(page);return;
  }
  if (req.method === 'GET' && url.pathname === '/frame' && safeEqual(url.searchParams.get('k'))) {
    try { const image=await captureJpeg();res.writeHead(200,{...headers,'content-type':'image/jpeg'});res.end(image); }
    catch { res.writeHead(503,headers);res.end('Desktop capture failed.'); }
    return;
  }
  res.writeHead(404,headers);res.end('Not found');
});
server.listen(17659,String(pairing.host || '100.113.112.74'),()=>console.log('Nova PC display ready on Tailscale port 17659.'));
server.on('error',e=>{
  if (e?.code === 'EADDRINUSE') { console.log('Nova PC display is already running.'); return; }
  console.error(`Nova PC display could not start: ${e.message}`);
});
