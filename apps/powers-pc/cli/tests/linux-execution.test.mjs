import test from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { mkdtempSync, mkdirSync, writeFileSync, rmSync } from 'node:fs';
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { randomBytes } from 'node:crypto';
import { createServer } from 'node:net';
import { fileURLToPath } from 'node:url';

test('MCP to NovaLink over real HTTP and WebSocket with a fixture phone', {timeout:25000}, async t => {
  const home = mkdtempSync(join(tmpdir(), 'nova-link-test-'));
  const dir = join(home, '.nova-cli');
  mkdirSync(dir);
  const full = randomBytes(32).toString('hex');
  const read = randomBytes(32).toString('hex');
  const hash = randomBytes(32).toString('hex');
  writeFileSync(join(dir,'nova-powers-mcp-token.txt'), full);
  writeFileSync(join(dir,'nova-powers-mcp-readonly-token.txt'), read);
  const entry = fileURLToPath(new URL('../nova-powers.mjs',import.meta.url));
  const probe = createServer().listen(0,'127.0.0.1');
  await once(probe,'listening');
  const port = probe.address().port;
  await new Promise(resolve => probe.close(resolve));
  Object.assign(process.env, {HOME:home, USERPROFILE:home, NOVA_CLI_HOME:dir,
    NOVA_LINK_HOME:dir, NOVA_STORE:dir, NOVA_TERMINAL_MIRROR:'0', NOVA_STREAM_PORT:String(port), NOVA_STREAM_SECRET_HASH:hash,
    NOVA_POWERS_ENTRY:entry, NOVA_MCP_READ_ONLY_STARTUP:'1'});
  const stream = spawn(process.execPath,[fileURLToPath(new URL('../cli/nova-stream-server.mjs',import.meta.url))],
    {stdio:['ignore','pipe','inherit']});
  t.after(() => { stream.kill(); rmSync(home,{recursive:true,force:true}); });
  await once(stream.stdout,'data',{signal:AbortSignal.timeout(3000)});
  const {startNovaPowersMcp} = await import('../nova-powers-mcp.mjs');
  const {server} = await startNovaPowersMcp({port:0,quiet:true});
  t.after(() => { server.closeAllConnections(); server.close(); });
  let seq = 0;
  async function rpc(message, token = full) {
    const response = await fetch('http://127.0.0.1:' + server.address().port + '/mcp',{
      method:'POST',headers:{authorization:'Bearer '+token,'content-type':'application/json'},
      body:JSON.stringify({jsonrpc:'2.0',...message})});
    if (response.status === 202) return;
    return (await response.json()).result;
  }
  const call = (args={}, token) => rpc({method:'tools/call',id:++seq,
    params:{name:'nova_linux_execute',arguments:{command:'pwd',approved:true,...args}}},token);
  const result = r => JSON.parse(r.content[0].text);
  assert.match(result(await call()).error,/disconnected/);
  const base = 'http://127.0.0.1:'+port;
  assert.equal((await fetch(base+'/internal/linux',{method:'POST',headers:{'x-nova-request':'0'.repeat(32)}})).status,403);
  const open = async () => {
    const ws = new WebSocket('ws://127.0.0.1:'+port,hash);
    await once(ws,'open');
    t.after(()=>ws.close());
    return ws;
  };
  const ws = await open();
  let count = 0;
  ws.addEventListener('message', e => {
    const msg = JSON.parse(e.data);
    if (msg.type !== 'linux-exec') return;
    count++;
    const send = fields => ws.send(JSON.stringify({type:'linux-exec-result',id:msg.id,
      ok:true,exitCode:0,stdout:'fixture',stderr:'',internalError:false,...fields}));
    if (msg.command === 'disconnect') return ws.close();
    if (msg.command === 'wait') return;
    send({id:'wrong',stdout:'wrong'});
    if (msg.command === 'fail') return send({exitCode:7,stderr:'failed'});
    if (msg.command === 'bad') return send({exitCode:null});
    send({stdout:msg.command});
  });
  assert.equal((await call({approved:false})).isError,true);
  assert.equal((await call({},read)).isError,true);
  assert.equal((await call({timeoutMs:-1})).isError,true);
  assert.equal(count,0);
  const good = await call();
  assert.equal(good.isError,false);
  assert.equal(result(good).stdout,'pwd');
  assert.match(result(await call({cwd:"a'b"})).stdout,/^cd -- .*exit 1\npwd$/);
  const failed = await call({command:'fail'});
  assert.equal(failed.isError,true);
  assert.equal(result(failed).exitCode,7);
  assert.equal(result(failed).stderr,'failed');
  assert.match(result(await call({command:'bad'})).error,/Malformed/);
  const other = await open();
  assert.match(result(await call()).error,/Ambiguous/);
  other.close();
  await once(other,'close');
  const next = once(ws,'message');
  const pending = call({command:'wait'});
  const requestId = seq;
  await next;
  assert.match(result(await call()).error,/busy/);
  const cancelled = once(ws,'message');
  await rpc({method:'notifications/cancelled',params:{requestId}});
  assert.equal((await pending).isError,true);
  assert.equal(JSON.parse((await cancelled)[0].data).type,'linux-cancel');
  assert.match(result(await call({command:'wait',timeoutMs:1000})).error,/timed out/);
  assert.match(result(await call({command:'disconnect'})).error,/disconnected/);
});
