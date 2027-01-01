// Run with node native/verify.mjs. Compiles into a temporary user profile.
import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import { mkdtempSync, readFileSync, writeFileSync, rmSync, renameSync } from 'node:fs';
import { tmpdir, homedir } from 'node:os';
import { join, basename, dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const self = fileURLToPath(import.meta.url);
const installer = fileURLToPath(new URL('./install.mjs', import.meta.url));
if (process.argv[2] !== '--isolated' || process.argv[3] !== process.cwd() || process.env.HOME !== process.cwd()) {
  const dir = mkdtempSync(join(tmpdir(), 'powers-verify-'));
  try {
    const env = {...process.env, HOME:dir, USERPROFILE:dir, NOVA_LINK_HOME:join(dir,'.nova-cli'), NOVA_RUST_DIAGNOSTICS:'1'};
    // Keep rustup's toolchain discovery when the test profile changes.
    if (!env.RUSTUP_HOME && process.env.HOME) env.RUSTUP_HOME = join(process.env.HOME,'.rustup');
    execFileSync(process.execPath,[self,'--isolated',dir],{cwd:dir,env,stdio:'inherit'});
  } finally { rmSync(dir,{recursive:true,force:true}); }
} else {
  assert.equal(resolve(homedir()),process.cwd());
  assert.equal(dirname(process.cwd()),resolve(tmpdir()));
  assert.match(basename(process.cwd()),/^powers-verify-[a-zA-Z0-9]{6}$/);
  console.log(execFileSync('rustc',['--version'],{encoding:'utf8'}).trim(),process.platform,process.arch);
  execFileSync(process.execPath,[installer],{stdio:'inherit'});
  const {nativeDiagnostic: scan, diagnosticBinary: binary} = await import('./powers-diagnostic.mjs');
  const {SisterTools: tools} = await import('../nova-tools.mjs');
  const {formatToolResult} = await import('../nova-context-manager.mjs');
  const {compressToolHistory} = await import('../nova-context-compressor.mjs');
  for (const [input, expected] of [
    ['no space left on device','storage'],['Permission denied','permission'],
    ['command not found','dependency'],['error[E0308]: bad type','compiler'],
    ['not ok 1 - bad value','test'],['Caused by: failure','error']
  ]) assert.deepEqual(await scan(input,''),{engine:'rust',stream:'stderr',category:expected,outputLine:1});
  assert.equal(await scan('echo "permission denied"\nexample: error: quoted','ok 1 - assertion failed'),null);
  assert.equal(await scan('error: interrupted','',AbortSignal.abort()),null);
  const large = ('x'.repeat(65535)+'📱\r\n').repeat(64)+'error[E0308]: real failure';
  const start = performance.now();
  const found = await scan('error: build failed',large);
  assert.deepEqual(found,{engine:'rust',category:'compiler',stream:'stdout',outputLine:65});
  console.log('Categories, quoted examples, abort, UTF-8 and 4 MiB scan passed in',Math.round(performance.now()-start),'ms for the large scan');
  const opts = {shell: process.platform==='win32'?'cmd.exe':'/bin/sh',cwd:process.cwd(),force:true};
  writeFileSync('bad.rs','fn main() { let x: u32 = "wrong"; }');
  const failure = await tools.verify('rustc --color never bad.rs',opts);
  assert.equal(failure.status,'FAILED');
  assert.equal(failure.verified,false);
  assert.equal(failure.diagnostic?.category,'compiler');
  const good = await tools.verify('rustc --version',opts);
  assert.equal(good.verified,true);
  assert.equal(good.diagnostic,undefined);
  writeFileSync('sample.cjs',`console.error(JSON.stringify({password:"sample-only-value"}));console.error("Permission denied");process.exitCode=1;`);
  const denied = await tools.debug_run('node sample.cjs',opts);
  assert.equal(denied.diagnostic?.category,'permission');
  assert.ok(!JSON.stringify(denied).includes('sample-only-value'));
  assert.ok(!readFileSync(denied.logPath,'utf8').includes('sample-only-value'));
  const receipt = formatToolResult({...failure,stdout:large},{outputLimit:500});
  assert.deepEqual(JSON.parse(receipt).diagnostic,failure.diagnostic);
  const history = compressToolHistory([{role:'tool',content:JSON.stringify({...failure,stdout:large})},{role:'user',content:'next'}],{keepRecent:1});
  assert.deepEqual(JSON.parse(history[0].content).diagnostic,failure.diagnostic);
  console.log('Real rustc failure, successful verification, redaction, compact result and history passed');
  process.env.NOVA_RUST_DIAGNOSTICS = '0';
  assert.equal(await scan('Permission denied',''),null);
  process.env.NOVA_RUST_DIAGNOSTICS = '1';
  renameSync(binary,binary+'.saved');
  const fallback = await tools.verify('rustc --color never bad.rs',opts);
  assert.equal(fallback.verified,false);
  assert.equal(fallback.diagnostic,undefined);
  renameSync(binary+'.saved',binary);
  // Inject failure only for the probe of the installed copy, after the real candidate probe.
  const prior = Buffer.from('previous test installation');
  writeFileSync(binary,prior);
  writeFileSync('fault.cjs',`const cp = require('node:child_process'), original = cp.spawnSync;
    cp.spawnSync = (file,...args) => file === process.env.PROBE_TARGET ? {status:1,stdout:''} : original(file,...args);
    require('node:module').syncBuiltinESMExports();`);
  const failedInstall = spawnSync(process.execPath,['--require',join(process.cwd(),'fault.cjs'),installer],
    {env:{...process.env,PROBE_TARGET:binary},encoding:'utf8'});
  assert.notEqual(failedInstall.status,0);
  assert.match(failedInstall.stderr,/protocol check failed/);
  assert.deepEqual(readFileSync(binary),prior);
  console.log('Missing binary fallback and post-install rollback passed');
}
