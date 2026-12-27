import http from 'node:http';
import crypto from 'node:crypto';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { readFileSync, unlinkSync } from 'node:fs';
import { join } from 'node:path';
import { homedir, tmpdir } from 'node:os';
import { desktopLease, setDesktopTakeover, ownerDesktopInput, desktopAccess } from './nova-desktop-control.mjs';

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
const page = `<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no"><meta name="referrer" content="no-referrer"><title>Nova PC display</title>
<style>html,body{height:100%}body{margin:0;background:#171717;color:#eee;font:16px system-ui;display:flex;flex-direction:column;min-height:100dvh}header,.controls,form,.zoombar{padding:10px 12px;display:flex;gap:8px;align-items:center;flex-wrap:wrap}header span{flex:1}button,input[type=text],#text{padding:12px;border-radius:10px;font:inherit;min-height:44px}button{padding:12px;border-radius:10px;font:inherit;min-height:44px}p{padding:0 12px;color:#bbb}#stage{position:relative;touch-action:none;overflow:auto;flex:1 1 auto;min-height:220px;background:#000}#view{position:relative;width:max-content;min-width:100%}#screen{width:100%;height:auto;display:block;touch-action:none;pointer-events:none}#phoneScreen{width:100%;height:auto;display:block}#screen.control{outline:3px solid #50be91;cursor:none}#pointer{position:absolute;width:18px;height:18px;margin:-9px 0 0 -9px;border:2px solid #50be91;border-radius:50%;background:rgba(80,190,145,.35);pointer-events:none}#grip{position:fixed;right:12px;bottom:18px;width:44px;height:44px;border-right:4px solid #eee;border-bottom:4px solid #eee;z-index:7;touch-action:none}#zoomLevel{min-width:3.5em;color:#bbb}#zoomSlide{flex:1 1 140px;min-width:140px;height:44px}body.full #phoneView{display:none} [hidden]{display:none!important}</style>
<header><span>Nova PC display</span><button id="take">Take over</button><button id="give" hidden>Return to Powers</button><button id="toggle">Stop viewing</button></header>
<div class="zoombar"><button id="smaller">Smaller</button><button id="bigger">Bigger</button><button id="fit">Fit</button><button id="full">Full screen</button><input id="zoomSlide" type="range" min="100" max="400" step="5" value="100" aria-label="Screen size"><span id="zoomLevel">100%</span></div>
<p id="state" role="status">Connecting to this computer…</p>
<div id="stage"><div id="view"><img id="screen" alt="Current computer screen"><div id="pointer" hidden></div></div></div>
<div id="grip" title="Drag to resize the computer screen"></div>
<details id="phoneView"><summary>Phone screen on this computer</summary>
<p id="phoneState" role="status">Start sharing from the Live phone display card in Nova.</p>
<img id="phoneScreen" alt="Shared phone screen" hidden></details>
<div id="tools" hidden><div class="controls"><button id="renew">Renew control</button><button id="right">Right click: off</button><button data-key="enter">Enter</button><button data-key="backspace">Backspace</button><button data-key="escape">Esc</button><button id="up">Scroll up</button><button id="down">Scroll down</button></div>
<form id="typing"><input id="text" autocomplete="off" placeholder="Type text on computer" maxlength="1000"><button>Send text</button></form>
<p>Use the size slider, Bigger, or Smaller on this phone to resize the computer screen. Drag the corner handle or pinch with two fingers. Drag with two fingers to move around. One finger moves the pointer. Tap to click. Tap twice to open. Use the computer's own keyboard for passwords and protected prompts.</p></div>
<script>
const t=new URLSearchParams(location.search).get('k');history.replaceState(null,'',location.pathname);
const img=document.querySelector('#screen'),stage=document.querySelector('#stage'),view=document.querySelector('#view'),state=document.querySelector('#state'),take=document.querySelector('#take'),give=document.querySelector('#give'),tools=document.querySelector('#tools'),toggle=document.querySelector('#toggle'),pointer=document.querySelector('#pointer'),grip=document.querySelector('#grip'),zoomLevel=document.querySelector('#zoomLevel'),zoomSlide=document.querySelector('#zoomSlide'),full=document.querySelector('#full');
let active=true,control=false,right=false,blob='',heldFrame='',timer,busy=false,access=true,dragging=false,dragged=false,held='',last=null,queuedMove=null,noticeUntil=0,lastTap=0,lastTapPoint=null,statusTimer;
let zoom=1,pointers=new Map(),pinching=false,pinchDist=0,pinchZoom=1,pinchMid=null,panning=false,panStart=null,gripDrag=null;
function applyZoom(){const base=stage.clientWidth||window.innerWidth;view.style.width=Math.round(base*zoom)+'px';img.style.width='100%';img.style.maxWidth='none';zoomLevel.textContent=Math.round(zoom*100)+'%';zoomSlide.value=String(Math.round(zoom*100))}
function setZoom(next){zoom=Math.max(1,Math.min(4,next));applyZoom()}
function finger(e){return {clientX:e.clientX,clientY:e.clientY}}
function dist(a,b){return Math.hypot(a.clientX-b.clientX,a.clientY-b.clientY)}
function mid(a,b){return {clientX:(a.clientX+b.clientX)/2,clientY:(a.clientY+b.clientY)/2}}
document.querySelector('#smaller').onclick=()=>setZoom(zoom-0.25);
document.querySelector('#bigger').onclick=()=>setZoom(zoom+0.25);
document.querySelector('#fit').onclick=()=>{setZoom(1);stage.scrollLeft=0;stage.scrollTop=0};
zoomSlide.oninput=()=>setZoom(Number(zoomSlide.value)/100);
full.onclick=()=>{const on=document.body.classList.toggle('full');full.textContent=on?'Exit full screen':'Full screen';applyZoom()};
addEventListener('resize',()=>applyZoom());
img.addEventListener('load',()=>applyZoom());
applyZoom();
grip.addEventListener('pointerdown',e=>{e.preventDefault();e.stopPropagation();try{grip.setPointerCapture(e.pointerId)}catch{}gripDrag={x:e.clientX,zoom}});
grip.addEventListener('pointermove',e=>{if(!gripDrag)return;setZoom(gripDrag.zoom+(e.clientX-gripDrag.x)/160)});
grip.addEventListener('pointerup',()=>{gripDrag=null});
grip.addEventListener('pointercancel',()=>{gripDrag=null});
function inControl(data){return !!data.takenOver && !data.inputExpired}
function say(text,hold){state.textContent=text;if(hold)noticeUntil=Date.now()+hold}
function controlText(){return !control?'Live view · Powers has control':access?'You have control · drag to move, tap to click, tap twice to open':'You have control, but macOS Accessibility is off for Powers. Allow it in System Settings, Privacy and Security, Accessibility.'}
function note(data){const next=inControl(data),changed=next!==control;control=next;if(typeof data.accessibility==='boolean')access=data.accessibility;render();
 if(changed||Date.now()>noticeUntil)say(!control?(data.takenOver&&data.inputExpired?'Control ended. Take over again.':controlText()):controlText())}
function render(){take.hidden=control;give.hidden=!control;tools.hidden=!control;img.classList.toggle('control',control);if(!control)pointer.hidden=true}
function showFrame(url){if(dragging){if(heldFrame)URL.revokeObjectURL(heldFrame);heldFrame=url;return}img.src=url;if(blob)URL.revokeObjectURL(blob);blob=url}
function releaseFrame(){if(!heldFrame)return;const next=heldFrame;heldFrame='';img.src=next;if(blob)URL.revokeObjectURL(blob);blob=next}
let chain=Promise.resolve();
function command(action,extra={}){const run=chain.then(()=>commandNow(action,extra),()=>commandNow(action,extra));chain=run.catch(()=>{});return run}
async function commandNow(action,extra={}){busy=true;try{
 const r=await fetch('/control',{method:'POST',headers:{'Content-Type':'application/json','Authorization':'Bearer '+t},body:JSON.stringify({action,...extra})});
 const data=await r.json();if(!r.ok||!data.ok)throw Error(data.error||'Control unavailable');
 note(data);return true;
 }catch(e){say(e.message,4000);return false}finally{busy=false}}
function point(e){const b=img.getBoundingClientRect();if(!b.width||!b.height)return null;
 return {x:Math.max(0,Math.min(1,(e.clientX-b.left)/b.width)),y:Math.max(0,Math.min(1,(e.clientY-b.top)/b.height)),left:e.clientX-b.left,top:e.clientY-b.top}}
function showPointer(p){pointer.hidden=false;pointer.style.left=p.left+'px';pointer.style.top=p.top+'px'}
function sendMove(p,drag){queuedMove={x:p.x,y:p.y,drag:drag||''};const run=chain.then(async()=>{
 if(!queuedMove)return;const next=queuedMove;queuedMove=null;
 try{const r=await fetch('/control',{method:'POST',headers:{'Content-Type':'application/json','Authorization':'Bearer '+t},body:JSON.stringify({action:'move',...next})});
  const data=await r.json();if(!r.ok||!data.ok)throw Error(data.error||'Pointer move failed');note(data)}
 catch(e){say(e.message,4000)}});
 chain=run.catch(()=>{});return run}
function endDrag(){dragging=false;releaseFrame()}
take.onclick=()=>command('takeover');give.onclick=()=>command('return');document.querySelector('#renew').onclick=()=>command('takeover');
document.querySelector('#right').onclick=e=>{right=!right;e.target.textContent='Right click: '+(right?'on':'off')};
stage.addEventListener('pointerdown',e=>{e.preventDefault();try{stage.setPointerCapture(e.pointerId)}catch{}pointers.set(e.pointerId,finger(e));
 if(pointers.size>=2){if(dragging){if(held)command('up',{x:(last&&last.x)||0,y:(last&&last.y)||0,button:held});held='';endDrag()}pinching=true;panning=false;const pts=[...pointers.values()];pinchDist=dist(pts[0],pts[1]);pinchZoom=zoom;pinchMid=mid(pts[0],pts[1]);return}
 if(!control){if(zoom>1){panning=true;panStart={x:e.clientX,y:e.clientY,sl:stage.scrollLeft,st:stage.scrollTop}}return}
 const p=point(e);if(!p)return;dragging=true;dragged=false;held='';last=p;showPointer(p);sendMove(p)});
stage.addEventListener('pointermove',e=>{if(pointers.has(e.pointerId))pointers.set(e.pointerId,finger(e));
 if(pinching&&pointers.size>=2){const pts=[...pointers.values()],d=dist(pts[0],pts[1]),m=mid(pts[0],pts[1]);if(pinchDist>0)setZoom(pinchZoom*(d/pinchDist));if(pinchMid){stage.scrollLeft-=m.clientX-pinchMid.clientX;stage.scrollTop-=m.clientY-pinchMid.clientY}pinchMid=m;return}
 if(panning&&panStart){stage.scrollLeft=panStart.sl-(e.clientX-panStart.x);stage.scrollTop=panStart.st-(e.clientY-panStart.y);return}
 if(!control||!dragging)return;const p=point(e);if(!p||!last)return;showPointer(p);
 if(!dragged && Math.hypot(p.x-last.x,p.y-last.y)>0.012){dragged=true;held=right?'right':'left';command('down',{x:last.x,y:last.y,button:held})}
 last=p;sendMove(p,held)});
stage.addEventListener('pointerup',e=>{pointers.delete(e.pointerId);
 if(pinching){if(pointers.size<2){pinching=false;pinchMid=null}return}
 if(panning){panning=false;panStart=null;return}
 if(!control||!dragging)return;const p=point(e)||last;endDrag();if(!p)return;showPointer(p);
 if(dragged){command('up',{x:p.x,y:p.y,button:held||'left'});held='';lastTap=0;lastTapPoint=null}
 else{const now=Date.now(),twice=lastTapPoint&&now-lastTap<450&&Math.hypot(p.x-lastTapPoint.x,p.y-lastTapPoint.y)<0.03;
  command('click',{x:p.x,y:p.y,button:right?'right':'left',double:!!twice});lastTap=twice?0:now;lastTapPoint=twice?null:p}});
stage.addEventListener('pointercancel',e=>{pointers.delete(e.pointerId);pinching=false;panning=false;pinchMid=null;if(held)command('up',{x:(last&&last.x)||0,y:(last&&last.y)||0,button:held});held='';endDrag()});
document.querySelectorAll('[data-key]').forEach(b=>b.onclick=()=>command('key',{key:b.dataset.key}));
document.querySelector('#up').onclick=()=>command('scroll',{amount:3});document.querySelector('#down').onclick=()=>command('scroll',{amount:-3});
document.querySelector('#typing').onsubmit=async e=>{e.preventDefault();const f=document.querySelector('#text');if(f.value && await command('type',{text:f.value}))f.value=''};
toggle.onclick=()=>{active=!active;toggle.textContent=active?'Stop viewing':'Start viewing';if(!active){clearTimeout(timer);clearInterval(statusTimer);img.removeAttribute('src');if(blob)URL.revokeObjectURL(blob);if(heldFrame)URL.revokeObjectURL(heldFrame);blob='';heldFrame='';say(control?'Viewing stopped · control remains paused':'Viewing stopped')}else{refresh();statusTimer=setInterval(()=>{if(active&&!dragging)command('status')},4000)}};
async function refresh(){if(!active)return;try{const r=await fetch('/frame',{headers:{Authorization:'Bearer '+t},cache:'no-store'});if(!r.ok)throw Error('Computer screen is unavailable');showFrame(URL.createObjectURL(await r.blob()));if(Date.now()>noticeUntil)say(controlText())}catch(e){say(e.message,4000);if(!dragging){img.removeAttribute('src');if(blob)URL.revokeObjectURL(blob);blob=''}}finally{if(active)timer=setTimeout(refresh,control?700:1200)}}
addEventListener('pagehide',()=>{active=false;clearTimeout(timer);clearInterval(statusTimer);if(blob)URL.revokeObjectURL(blob);if(heldFrame)URL.revokeObjectURL(heldFrame)});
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
if(t){command('status');refresh();statusTimer=setInterval(()=>{if(active&&!dragging)command('status')},4000)}else state.textContent='This display link has no access key.';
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
// One input chain so a Return, click, or drag cannot race a pending pointer move.
let inputChain = Promise.resolve();
function enqueue(fn) {
  const task = inputChain.then(fn, fn);
  inputChain = task.then(() => {}, () => {});
  return task;
}
let latestMove = null, moveQueued = false;
function queueMove(body) {
  latestMove = body;
  if (moveQueued) return enqueue(async () => ({ok:true,...desktopLease()}));
  moveQueued = true;
  return enqueue(async () => {
    moveQueued = false;
    const next = latestMove;
    latestMove = null;
    if (!next) return {ok:true,...desktopLease()};
    const r = await ownerDesktopInput(next);
    return {...r,...desktopLease()};
  });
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
    const origin = req.headers.origin;
    const originOk = !origin || origin === 'http://' + req.headers.host;
    const fetchSite = String(req.headers['sec-fetch-site'] || '');
    if (!authorized(req) || !originOk || (fetchSite && fetchSite !== 'same-origin' && fetchSite !== 'none') ||
        !String(req.headers['content-type'] || '').startsWith('application/json')) {
      respond(res,403,{ok:false,error:'Unauthorized control request.'});return;
    }
    try {
      const body=await readBody(req);
      if(body.action==='move') {
        const result=await queueMove(body);
        respond(res,result.ok?200:409,result);return;
      }
      const result=await enqueue(async()=>{
        if(latestMove){
          const next=latestMove; latestMove=null; moveQueued=false;
          const moved=await ownerDesktopInput(next);
          if(!moved.ok && body.action!=='status' && body.action!=='return') return {...moved,...desktopLease()};
        }
        if(body.action==='status') return {ok:true,...desktopLease(),accessibility:await desktopAccess()};
        if(body.action==='takeover') { setDesktopTakeover(true); return {ok:true,...desktopLease(),accessibility:await desktopAccess(true)}; }
        if(body.action==='return') { setDesktopTakeover(false); return {ok:true,...desktopLease()}; }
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
