import { spawn } from 'node:child_process';
import { createServer, connect as tcpConnect } from 'node:net';
import { pathToFileURL } from 'node:url';
import { resolve, isAbsolute } from 'node:path';
import WebSocket from 'ws';

const sessions = new Map();
const safe = value => String(value ?? '').replace(/(Bearer\s+)[A-Za-z0-9._\-~+/=]+/gi, '$1[redacted]').replace(/(sk-[A-Za-z0-9]{8,})/g, '[redacted-key]');

async function freePort() {
  const server=createServer();
  await new Promise((resolve,reject)=>{server.once('error',reject);server.listen(0,'127.0.0.1',resolve)});
  const port=server.address().port;
  await new Promise(resolve=>server.close(resolve));
  return port;
}
const delay=ms=>new Promise(resolve=>setTimeout(resolve,ms));
async function waitFor(url, child, attempts=100) {
  for(let i=0;i<attempts;i++) {
    if(child.exitCode!==null)throw new Error(`Debug target exited early (${child.exitCode}).`);
    try { const r=await fetch(url,{signal:AbortSignal.timeout(400)});if(r.ok)return await r.json(); } catch {}
    await delay(100);
  }
  throw new Error('Debugger endpoint did not become ready within 10 seconds.');
}
function makeNodeClient(ws) {
  let seq=0;const pending=new Map();
  const record={protocol:'inspector',state:'paused',frames:[],lastException:null};
  ws.on('message',raw=>{let msg;try{msg=JSON.parse(String(raw))}catch{return}
    if(msg.id&&pending.has(msg.id)){const p=pending.get(msg.id);pending.delete(msg.id);msg.error?p.reject(new Error(msg.error.message||'Inspector command failed')):p.resolve(msg.result||{});return}
    if(msg.method==='Debugger.paused'){record.state='paused';record.frames=msg.params?.callFrames||[];record.pauseReason=msg.params?.reason||''}
    if(msg.method==='Debugger.resumed'){record.state='running';record.frames=[]}
    if(msg.method==='Runtime.exceptionThrown')record.lastException=safe(msg.params?.exceptionDetails?.text||'Runtime exception');
  });
  const send=(method,params={})=>new Promise((resolve,reject)=>{const id=++seq;pending.set(id,{resolve,reject});ws.send(JSON.stringify({id,method,params}),error=>{if(error){pending.delete(id);reject(error)}});setTimeout(()=>{if(pending.has(id)){pending.delete(id);reject(new Error(`Debugger command timed out: ${method}`))}},10000).unref?.()});
  return {record,send,close:()=>ws.close()};
}

function makeDapClient(socket) {
  let seq=0,buffer=Buffer.alloc(0);const pending=new Map();
  const record={protocol:'dap',state:'starting',frames:[],lastException:null};
  socket.on('data',chunk=>{
    buffer=Buffer.concat([buffer,chunk]);
    while(true){const marker=buffer.indexOf('\r\n\r\n');if(marker<0)break;const header=buffer.subarray(0,marker).toString('ascii');const length=Number(header.match(/Content-Length:\s*(\d+)/i)?.[1]);if(!Number.isFinite(length)||buffer.length<marker+4+length)break;
      const message=JSON.parse(buffer.subarray(marker+4,marker+4+length).toString('utf8'));buffer=buffer.subarray(marker+4+length);
      if(message.type==='response'&&pending.has(message.request_seq)){const p=pending.get(message.request_seq);pending.delete(message.request_seq);message.success?p.resolve(message.body||{}):p.reject(new Error(message.message||message.body?.error||'Debugger request failed'));}
      if(message.type==='event'&&message.event==='stopped')record.state='paused';
      if(message.type==='event'&&message.event==='continued')record.state='running';
      if(message.type==='event'&&message.event==='terminated')record.state='exited';
      if(message.type==='event'&&message.event==='output'&&message.body?.category==='stderr')record.lastException=safe(message.body.output||'');
    }
  });
  const send=(command,args={})=>new Promise((resolve,reject)=>{const request_seq=++seq;pending.set(request_seq,{resolve,reject});const body=JSON.stringify({seq:request_seq,type:'request',command,arguments:args});socket.write(`Content-Length: ${Buffer.byteLength(body)}\r\n\r\n${body}`);setTimeout(()=>{if(pending.has(request_seq)){pending.delete(request_seq);reject(new Error(`Debugger request timed out: ${command}`))}},12000).unref?.()});
  return {record,send,close:()=>socket.end()};
}
function simpleValue(value) { return {type:value?.type||'',value:value?.value,description:safe(value?.description||'').slice(0,800)}; }

export const NovaDebugger = {
  async startNode({script='',args=[],cwd=process.cwd()}={}) {
    if(!script)return {ok:false,error:'Provide the JavaScript file to debug.'};
    const target=isAbsolute(script)?script:resolve(cwd,script);const port=await freePort();const id=`node-${Date.now().toString(36)}`;
    let child;try{child=spawn(process.execPath,[`--inspect-brk=127.0.0.1:${port}`,target,...args.map(String)],{cwd:resolve(cwd),shell:false,windowsHide:true,stdio:['ignore','pipe','pipe']})}catch(e){return {ok:false,error:safe(e.message||String(e))}}
    const record={id,language:'node',child,port,cwd:resolve(cwd),script:target,state:'starting',startedAt:new Date().toISOString(),lastException:null,protocol:null};sessions.set(id,record);
    child.stderr?.on('data',chunk=>{const text=String(chunk);const url=text.match(/ws:\/\/127\.0\.0\.1:\d+\/[^\s]+/)?.[0];if(url)record.webSocketUrl=url;else if(/error|exception/i.test(text))record.lastException=safe(text).slice(-1200)});
    child.once('exit',()=>{record.state='exited';record.endedAt=new Date().toISOString()});
    try{const rows=await waitFor(`http://127.0.0.1:${port}/json/list`,child);const wsUrl=rows.find(row=>row.webSocketDebuggerUrl)?.webSocketDebuggerUrl;if(!wsUrl)throw new Error('Node did not publish a debugger WebSocket.');
      const ws=new WebSocket(wsUrl,{origin:`http://127.0.0.1:${port}`});await new Promise((resolve,reject)=>{ws.once('open',resolve);ws.once('error',reject)});
      const client=makeNodeClient(ws);record.client=client;record.state='paused';await client.send('Runtime.enable');await client.send('Debugger.enable');
      return {ok:true,id,language:'node',state:record.state,script:target,port,output:`Node debugger attached on localhost:${port}; execution is paused at startup.`};
    }catch(error){try{child.kill()}catch{}sessions.delete(id);return {ok:false,error:safe(error?.message||String(error))}}
  },
  async startPython({script='',args=[],cwd=process.cwd(),python='python'}={}) {
    if(!script)return {ok:false,error:'Provide the Python file to debug.'};
    const target=isAbsolute(script)?script:resolve(cwd,script);const port=await freePort();const id=`python-${Date.now().toString(36)}`;
    let child;try{child=spawn(python,['-m','debugpy','--listen',`127.0.0.1:${port}`,'--wait-for-client',target,...args.map(String)],{cwd:resolve(cwd),shell:false,windowsHide:true,stdio:['ignore','pipe','pipe']})}catch(e){return {ok:false,error:safe(e.message||String(e))}}
    const record={id,language:'python',child,port,cwd:resolve(cwd),script:target,state:'starting',startedAt:new Date().toISOString(),lastException:null,protocol:null};sessions.set(id,record);
    child.stderr?.on('data',chunk=>{const text=String(chunk);if(/No module named debugpy/i.test(text))record.lastException='debugpy is not installed for the selected Python. Install it with python -m pip install debugpy.'});
    child.once('exit',()=>{record.state='exited';record.endedAt=new Date().toISOString()});
    try{
      const socket=await new Promise((resolve,reject)=>{let tries=0;const attempt=()=>{if(child.exitCode!==null)return reject(new Error(record.lastException||`Python target exited early (${child.exitCode}).`));const s=tcpConnect(port,'127.0.0.1');s.once('connect',()=>resolve(s));s.once('error',()=>{s.destroy();if(++tries>=100)reject(new Error(record.lastException||'debugpy did not accept a local connection within 10 seconds.'));else setTimeout(attempt,100)})};attempt()});
      const client=makeDapClient(socket);record.client=client;record.state='paused';
      await client.send('initialize',{clientID:'nova-powers',adapterID:'python',pathFormat:'path',linesStartAt1:true,columnsStartAt1:true,supportsVariableType:true,supportsRunInTerminalRequest:false});
      await client.send('attach',{connect:{host:'127.0.0.1',port},justMyCode:false});
      await client.send('configurationDone',{});
      return {ok:true,id,language:'python',state:record.state,script:target,port,output:`Python debugpy attached on localhost:${port}.`};
    }catch(error){try{child.kill()}catch{}sessions.delete(id);return {ok:false,error:safe(error?.message||String(error))}}
  },
  list(){return {ok:true,sessions:[...sessions.values()].map(s=>({id:s.id,language:s.language,state:s.client?.record?.state||s.state,port:s.port,startedAt:s.startedAt,lastException:s.lastException||s.client?.record?.lastException||null}))}},
  async command(id,action,opts={}){
    const s=sessions.get(String(id||''));if(!s)return {ok:false,error:'No debugger session has that id.'};
    const client=s.client;if(!client)return {ok:false,error:`Debugger is not attached (${s.state}).`};
    const cmd=String(action||'').toLowerCase();
    try{
      if(cmd==='status')return {ok:true,id:s.id,language:s.language,state:client.record.state,lastException:s.lastException||client.record.lastException||null,stack:client.record.frames?.slice(0,20).map(f=>({name:f.functionName||f.name||'',file:f.url||f.source?.path||'',line:(f.location?.lineNumber??f.lineNumber??0)+(s.language==='node'?1:0),column:f.location?.columnNumber??f.column??0}))||[]};
      if(s.language==='node'){
        if(cmd==='continue'||cmd==='resume'){await client.send('Debugger.resume');return {ok:true,state:'running'}}
        if(cmd==='pause'){await client.send('Debugger.pause');return {ok:true,state:'pausing'}}
        if(cmd==='step_over'){await client.send('Debugger.stepOver');return {ok:true,state:'stepping'}}
        if(cmd==='step_into'){await client.send('Debugger.stepInto');return {ok:true,state:'stepping'}}
        if(cmd==='step_out'){await client.send('Debugger.stepOut');return {ok:true,state:'stepping'}}
        if(cmd==='stack')return {ok:true,frames:client.record.frames.slice(0,100).map(f=>({id:f.callFrameId,name:f.functionName||'(anonymous)',file:f.url,line:f.location.lineNumber+1,column:f.location.columnNumber+1}))};
        if(cmd==='evaluate'){const frame=client.record.frames[Number(opts.frame)||0];const result=frame?await client.send('Debugger.evaluateOnCallFrame',{callFrameId:frame.callFrameId,expression:String(opts.expression||''),returnByValue:true}):await client.send('Runtime.evaluate',{expression:String(opts.expression||''),returnByValue:true});if(result.exceptionDetails)return {ok:false,error:safe(result.exceptionDetails.text||'Evaluation failed')};return {ok:true,result:simpleValue(result.result)}}
        if(cmd==='locals'){const frame=client.record.frames[Number(opts.frame)||0];if(!frame)return {ok:false,error:'The target is not paused on a stack frame.'};const scopes=[];for(const scope of frame.scopeChain||[]){const props=await client.send('Runtime.getProperties',{objectId:scope.object.objectId,ownProperties:true});scopes.push({name:scope.type,variables:(props.result||[]).slice(0,100).map(p=>({name:p.name,...simpleValue(p.value)}))})}return {ok:true,scopes}}
        if(cmd==='breakpoint'){const url=pathToFileURL(isAbsolute(opts.file||'')?opts.file:resolve(opts.cwd||s.cwd,opts.file||'')).href;const result=await client.send('Debugger.setBreakpointByUrl',{lineNumber:Math.max(0,Number(opts.line||1)-1),url});return {ok:true,breakpoint:result.breakpointId,locations:result.locations}}
      } else {
        if(cmd==='continue'||cmd==='resume'){const r=await client.send('continue',{threadId:Number(opts.threadId||1)});return {ok:true,state:'running',...r}}
        if(cmd==='pause'){const r=await client.send('pause',{threadId:Number(opts.threadId||1)});return {ok:true,...r}}
        if(cmd==='step_over'){const r=await client.send('next',{threadId:Number(opts.threadId||1)});return {ok:true,...r}}
        if(cmd==='step_into'){const r=await client.send('stepIn',{threadId:Number(opts.threadId||1)});return {ok:true,...r}}
        if(cmd==='step_out'){const r=await client.send('stepOut',{threadId:Number(opts.threadId||1)});return {ok:true,...r}}
        if(cmd==='stack'){const r=await client.send('stackTrace',{threadId:Number(opts.threadId||1),startFrame:0,levels:100});return {ok:true,frames:r.stackFrames||[]}}
        if(cmd==='breakpoint'){const r=await client.send('setBreakpoints',{source:{path:isAbsolute(opts.file||'')?opts.file:resolve(opts.cwd||s.cwd,opts.file||'')},breakpoints:[{line:Math.max(1,Number(opts.line||1))}],sourceModified:false});return {ok:true,breakpoints:r.breakpoints||[]}}
        if(cmd==='evaluate'){const frameId=Number(opts.frameId||client.record.frameId||0);const r=await client.send('evaluate',{expression:String(opts.expression||''),frameId,context:'watch'});return {ok:true,result:r}}
        if(cmd==='locals'){const frames=await client.send('stackTrace',{threadId:Number(opts.threadId||1),startFrame:0,levels:1});const frame=frames.stackFrames?.[Number(opts.frame)||0];if(!frame)return {ok:false,error:'The target is not paused on a stack frame.'};const scopes=await client.send('scopes',{frameId:frame.id});const values=[];for(const scope of scopes.scopes||[]){const vars=await client.send('variables',{variablesReference:scope.variablesReference});values.push({name:scope.name,variables:vars.variables||[]})}return {ok:true,scopes:values}}
      }
      return {ok:false,error:`Unsupported ${s.language} debugger action: ${cmd}`};
    }catch(error){return {ok:false,error:safe(error?.message||String(error))}}
  },
  stop(id){const s=sessions.get(String(id||''));if(!s)return {ok:false,error:'No debugger session has that id.'};try{s.client?.close?.();s.child?.kill()}catch{}s.state='stopping';return {ok:true,id:s.id,status:'stopping'}}
};
