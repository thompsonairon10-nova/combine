import http from 'node:http';
import crypto from 'node:crypto';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { readFileSync, unlinkSync } from 'node:fs';
import { join } from 'node:path';
import { homedir, tmpdir } from 'node:os';
import { desktopLease, setDesktopTakeover, ownerDesktopInput } from './nova-desktop-control.mjs';

const execFileAsync = promisify(execFile);
const ffmpeg = 'C:\\Users\\Watson\\AppData\\Local\\Microsoft\\WinGet\\Packages\\Gyan.FFmpeg_Microsoft.Winget.Source_8wekyb3d8bbwe\\ffmpeg-9.0.2-full_build\\bin\\ffmpeg.exe';
const store = join(homedir(), '.nova-cli');
// Use the existing display authentication and listener configuration unchanged.
const pairing = JSON.parse(readFileSync(join(store, 'pairing.json'), 'utf8'));
const token = String(pairing.secretHash || '').toLowerCase();
if (!/^[a-f0-9]{64}$/.test(token)) throw new Error('Nova PC link pairing is not configured.');

let capturePromise = null;
async function captureJpeg() {
  if (capturePromise) return capturePromise;
  capturePromise = (async () => {
    const target = join(tmpdir(), `nova-pc-${process.pid}.jpg`);
    try {
      if (process.platform === 'darwin') {
        await execFileAsync('/usr/sbin/screencapture', ['-x','-D','1','-t','jpg',target], { timeout:20000 });
      } else if (process.platform === 'win32') {
        await execFileAsync(ffmpeg, ['-hide_banner','-loglevel','error','-f','gdigrab','-framerate','1','-i','desktop','-frames:v','1','-vf','scale=1440:-1','-q:v','8','-y',target], { windowsHide:true, timeout:20000 });
      } else throw Error('Unsupported desktop');
      const image = readFileSync(target);
      if (image.length < 100) throw Error('Empty capture');
      return image;
    } finally { try { unlinkSync(target); } catch {} }
  })().finally(() => { capturePromise = null; });
  return capturePromise;
}
function safeEqual(candidate) {
  const a = Buffer.from(String(candidate || '')), b = Buffer.from(token);
  return a.length === b.length && crypto.timingSafeEqual(a, b);
}
const page = `<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="referrer" content="no-referrer"><title>Nova PC display</title>
<style>body{margin:0;background:#171717;color:#eee;font:16px system-ui}header,.controls,form{padding:12px;display:flex;gap:8px;align-items:center;flex-wrap:wrap}header span{flex:1}button,input{padding:10px;border-radius:10px;font:inherit}p{padding:0 12px;color:#bbb}img{width:100%;height:auto;display:block;touch-action:manipulation}#screen.control{outline:3px solid #50be91} [hidden]{display:none!important}</style>
<header><span>Nova PC display</span><button id="take">Take over</button><button id="give" hidden>Return to Powers</button><button id="toggle">Stop viewing</button></header>
<p id="state" role="status">Connecting to this computer…</p>
<img id="screen" alt="Current computer screen">
<details id="phoneView"><summary>Phone screen on this computer</summary>
<p id="phoneState" role="status">Start sharing from the Live phone display card in Nova.</p>
<img id="phoneScreen" alt="Shared phone screen" hidden></details>
<div id="tools" hidden><div class="controls"><button id="renew">Renew control</button><button id="right">Right click: off</button><button data-key="enter">Enter</button><button data-key="backspace">Backspace</button><button data-key="escape">Esc</button><button id="up">Scroll up</button><button id="down">Scroll down</button></div>
<form id="typing"><input id="text" autocomplete="off" placeholder="Type text on computer" maxlength="1000"><button>Send text</button></form>
<p>Tap the screen to click. Use the computer's own keyboard for passwords and protected prompts.</p></div>
<script>
const t=new URLSearchParams(location.search).get('k');history.replaceState(null,'',location.pathname);
const img=document.querySelector('#screen'),state=document.querySelector('#state'),take=document.querySelector('#take'),give=document.querySelector('#give'),tools=document.querySelector('#tools'),toggle=document.querySelector('#toggle');
let active=true,control=false,right=false,blob='',timer,busy=false;
function render(){take.hidden=control;give.hidden=!control;tools.hidden=!control;img.classList.toggle('control',control)}
async function command(action,extra={}){if(busy)return false;busy=true;try{
 const r=await fetch('/control',{method:'POST',headers:{'Content-Type':'application/json','Authorization':'Bearer '+t},body:JSON.stringify({action,...extra})});
 const data=await r.json();if(!r.ok||!data.ok)throw Error(data.error||'Control unavailable');
 control=!!data.takenOver;render();state.textContent=control?'You have control · Powers desktop actions are paused':'Live view · Powers has control';return true;
 }catch(e){state.textContent=e.message;return false}finally{busy=false}}
take.onclick=()=>command('takeover');give.onclick=()=>command('return');document.querySelector('#renew').onclick=()=>command('takeover');
document.querySelector('#right').onclick=e=>{right=!right;e.target.textContent='Right click: '+(right?'on':'off')};
img.onclick=e=>{if(!control)return;const b=img.getBoundingClientRect();if(!b.width||!b.height)return;
 command('click',{x:Math.max(0,Math.min(1,(e.clientX-b.left)/b.width)),y:Math.max(0,Math.min(1,(e.clientY-b.top)/b.height)),button:right?'right':'left'});};
document.querySelectorAll('[data-key]').forEach(b=>b.onclick=()=>command('key',{key:b.dataset.key}));
document.querySelector('#up').onclick=()=>command('scroll',{amount:3});document.querySelector('#down').onclick=()=>command('scroll',{amount:-3});
document.querySelector('#typing').onsubmit=async e=>{e.preventDefault();const f=document.querySelector('#text');if(f.value && await command('type',{text:f.value}))f.value=''};
toggle.onclick=()=>{active=!active;toggle.textContent=active?'Stop viewing':'Start viewing';if(!active){clearTimeout(timer);img.removeAttribute('src');if(blob)URL.revokeObjectURL(blob);blob='';state.textContent=control?'Viewing stopped · control remains paused':'Viewing stopped'}else refresh()};
async function refresh(){if(!active)return;try{const r=await fetch('/frame',{headers:{Authorization:'Bearer '+t},cache:'no-store'});if(!r.ok)throw Error('Computer screen is unavailable');const next=URL.createObjectURL(await r.blob());img.src=next;if(blob)URL.revokeObjectURL(blob);blob=next;}catch(e){state.textContent=e.message;img.removeAttribute('src')}finally{if(active)timer=setTimeout(refresh,2000)}}
addEventListener('pagehide',()=>{active=false;clearTimeout(timer);if(blob)URL.revokeObjectURL(blob)});
let phoneTimer,phoneBlob='';
const phoneView=document.querySelector('#phoneView'),phoneImg=document.querySelector('#phoneScreen'),phoneState=document.querySelector('#phoneState');
async function phoneRefresh(){
 if(!phoneView.open)return;
 try {
  const r=await fetch('/phone-frame',{headers:{Authorization:'Bearer '+t},cache:'no-store'});
  if(!r.ok)throw Error('No active phone share. Start it in Nova.');
  const next=URL.createObjectURL(await r.blob());phoneImg.src=next;phoneImg.hidden=false;
  if(phoneBlob)URL.revokeObjectURL(phoneBlob);phoneBlob=next;phoneState.textContent='Live phone screen';
 }catch(e){phoneImg.hidden=true;phoneImg.removeAttribute('src');phoneState.textContent=e.message}
 finally{if(phoneView.open)phoneTimer=setTimeout(phoneRefresh,1500)}
}
phoneView.ontoggle=()=>{clearTimeout(phoneTimer);if(phoneView.open)phoneRefresh();else{
 phoneImg.hidden=true;phoneImg.removeAttribute('src');if(phoneBlob)URL.revokeObjectURL(phoneBlob);phoneBlob=''}};
addEventListener('pagehide',()=>{clearTimeout(phoneTimer);if(phoneBlob)URL.revokeObjectURL(phoneBlob)});
if(t){command('status');refresh()}else state.textContent='This display link has no access key.';
</script>`;

const headers = { 'cache-control':'no-store', 'x-content-type-options':'nosniff', 'referrer-policy':'no-referrer',
  'content-security-policy':"default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src 'self' blob:; connect-src 'self'; frame-ancestors 'none'" };
function respond(res, code, body, type='application/json') {
  res.writeHead(code, {...headers, 'content-type':type});
  res.end(type === 'application/json' ? JSON.stringify(body) : body);
}
function authorized(req) {
  const auth = String(req.headers.authorization || '');
  return auth.startsWith('Bearer ') && safeEqual(auth.slice(7));
}
async function readBody(req) {
  let size=0;const chunks=[];
  for await (const chunk of req) { size+=chunk.length;if(size>8192) throw Error('Request too large');chunks.push(chunk); }
  return JSON.parse(Buffer.concat(chunks).toString('utf8'));
}
// Serialize owner input and mode changes so a Return cannot race a pending click.
let queue = Promise.resolve(), queued = 0;
function serialize(fn) {
  if (queued >= 4) return Promise.resolve({ok:false,error:'Desktop is busy. Try again.'});
  queued++;
  const task=queue.then(fn,fn);
  queue=task.catch(()=>{}).finally(()=>{queued--});
  return task;
}
// One explicitly shared phone frame, held in memory only. Expire stale frames.
let phoneFrame = null;
const PHONE_FRAME_TTL_MS = 10000;
async function receivePhoneFrame(req) {
  if (!String(req.headers['content-type'] || '').startsWith('image/jpeg')) throw Error('Expected JPEG');
  let size=0;const chunks=[];
  for await (const chunk of req) {
    size+=chunk.length;if(size>600000)throw Error('Frame too large');chunks.push(chunk);
  }
  const data=Buffer.concat(chunks);
  if(data.length<4 || data[0]!==0xff || data[1]!==0xd8 || data[2]!==0xff)throw Error('Invalid JPEG');
  return data;
}
const server = http.createServer(async (req, res) => {
  let url;try { url=new URL(req.url || '/', 'http://localhost'); } catch { respond(res,400,{ok:false});return; }
  if (req.method === 'GET' && url.pathname === '/' && safeEqual(url.searchParams.get('k'))) {
    respond(res,200,page,'text/html; charset=utf-8');return;
  }
  // Keep the existing read-only frame URL compatible with older viewers.
  if (req.method === 'GET' && url.pathname === '/frame' && (authorized(req) || safeEqual(url.searchParams.get('k')))) {
    try { respond(res,200,await captureJpeg(),'image/jpeg'); } catch { respond(res,503,{ok:false,error:'Desktop capture failed.'}); }
    return;
  }
  if (url.pathname === '/phone-frame' || url.pathname === '/phone-stop') {
    if (!authorized(req) || (req.headers.origin && req.headers.origin !== 'http://' + req.headers.host)) {
      respond(res,403,{ok:false,error:'Unauthorized phone display request.'});return;
    }
    if (req.method === 'GET' && url.pathname === '/phone-frame') {
      if (!phoneFrame || Date.now()-phoneFrame.at>PHONE_FRAME_TTL_MS) {
        phoneFrame=null;respond(res,404,{ok:false,error:'No active phone share.'});return;
      }
      respond(res,200,phoneFrame.data,'image/jpeg');return;
    }
    if (req.method === 'POST' && url.pathname === '/phone-frame') {
      try {
        const data=await receivePhoneFrame(req), frame={data,at:Date.now()};
        phoneFrame=frame;
        const expiry=setTimeout(()=>{if(phoneFrame===frame)phoneFrame=null},PHONE_FRAME_TTL_MS);
        expiry.unref();respond(res,200,{ok:true});
      }
      catch { respond(res,400,{ok:false,error:'Invalid phone frame.'}); } return;
    }
    if (req.method === 'POST' && url.pathname === '/phone-stop') {
      phoneFrame=null;respond(res,200,{ok:true});return;
    }
    respond(res,405,{ok:false});return;
  }
  if (req.method === 'POST' && url.pathname === '/control') {
    if (!authorized(req) || req.headers.origin !== 'http://' + req.headers.host ||
        !String(req.headers['content-type'] || '').startsWith('application/json')) {
      respond(res,403,{ok:false,error:'Unauthorized control request.'});return;
    }
    try {
      const body=await readBody(req);
      const result=await serialize(async()=>{
        if(body.action==='status') return {ok:true,...desktopLease()};
        if(body.action==='takeover') return {ok:true,...setDesktopTakeover(true)};
        if(body.action==='return') return {ok:true,...setDesktopTakeover(false)};
        const r=await ownerDesktopInput(body);
        return {...r,...desktopLease()};
      });
      respond(res,result.ok?200:409,result);
    } catch { respond(res,400,{ok:false,error:'Control request failed.'}); }
    return;
  }
  respond(res,404,{ok:false,error:'Not found.'});
});
server.listen(17659,String(pairing.host || '100.113.112.74'),()=>console.log('Nova PC display ready on Tailscale port 17659.'));
server.on('error',e=>{
  if(e?.code==='EADDRINUSE') {console.log('Nova PC display is already running.');return;}
  console.error('Nova PC display could not start.');
});

// Read-only local viewer for the phone screen. No pairing credential is exposed to the browser.
const phonePage = `<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Nova phone display</title><style>body{background:#171717;color:#eee;font:16px system-ui;margin:16px}img{max-width:100%;max-height:85vh}button{font:inherit;padding:8px}</style>
<h1>Nova phone display</h1><p id="state" role="status">Waiting for a shared phone screen.</p>
<button id="toggle">Stop viewing</button><p><img id="frame" alt="Shared phone screen" hidden></p>
<script>
let active=true,timer,blob='';const state=document.querySelector('#state'),img=document.querySelector('#frame');
async function refresh(){if(!active)return;try{
 const r=await fetch('/frame',{cache:'no-store'});if(!r.ok)throw Error();
 const next=URL.createObjectURL(await r.blob());img.src=next;img.hidden=false;
 if(blob)URL.revokeObjectURL(blob);blob=next;state.textContent='Live phone screen';
}catch{img.hidden=true;img.removeAttribute('src');state.textContent='Waiting for a shared phone screen.'}
finally{if(active)timer=setTimeout(refresh,1500)}}
document.querySelector('#toggle').onclick=e=>{active=!active;e.target.textContent=active?'Stop viewing':'Start viewing';
if(active)refresh();else{clearTimeout(timer);img.hidden=true;img.removeAttribute('src');if(blob)URL.revokeObjectURL(blob);blob='';state.textContent='Viewing stopped.'}};
addEventListener('pagehide',()=>{active=false;clearTimeout(timer);if(blob)URL.revokeObjectURL(blob)});refresh();
</script>`;
const localViewer=http.createServer((req,res)=>{
  const h={...headers,'cross-origin-resource-policy':'same-origin'};
  if(req.method!=='GET' || (req.headers['sec-fetch-site'] && !['same-origin','none'].includes(req.headers['sec-fetch-site'])) ||
     !['127.0.0.1:17661','localhost:17661'].includes(String(req.headers.host))) {
    res.writeHead(403,h);res.end();return;
  }
  if(req.url==='/') {res.writeHead(200,{...h,'content-type':'text/html; charset=utf-8'});res.end(phonePage);return}
  if(req.url==='/frame' && phoneFrame && Date.now()-phoneFrame.at<=PHONE_FRAME_TTL_MS) {
    res.writeHead(200,{...h,'content-type':'image/jpeg'});res.end(phoneFrame.data);return
  }
  res.writeHead(404,h);res.end();
});
localViewer.listen(17661,'127.0.0.1',()=>console.log('Nova phone viewer: http://127.0.0.1:17661/'));
localViewer.on('error',()=>console.error('Nova local phone viewer could not start on port 17661.'));
