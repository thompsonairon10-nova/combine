import { spawnSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, renameSync, rmSync, existsSync, copyFileSync } from 'node:fs';
import { dirname, join, basename } from 'node:path';
import { fileURLToPath } from 'node:url';
import { diagnosticBinary } from './powers-diagnostic.mjs';

const source = fileURLToPath(new URL('./powers_diagnostic.rs', import.meta.url));
const dir = dirname(diagnosticBinary);
mkdirSync(dir, {recursive:true,mode:0o700});
const tmp = mkdtempSync(join(dir,'.diagnostic-'));
const candidate = join(tmp,basename(diagnosticBinary));
const backup = join(tmp,'previous');
const lock = diagnosticBinary + '.installing';
function probe(binary) {
  const err = 'error: build failed\n';
  const p = spawnSync(binary, [String(Buffer.byteLength(err))], {
    input:err + 'example: "permission denied"\nerror[E0308]: mismatched types\n',
    encoding:'utf8', timeout:3000, maxBuffer:256, windowsHide:true
  });
  if (p.status !== 0 || p.stdout.trim() !== 'v2 stdout compiler 2')
    throw new Error('Native diagnostic protocol check failed');
}
let locked = false;
let retain = false;
try {
  mkdirSync(lock);
  locked = true;
  const build = spawnSync('rustc',['--edition=2021','-O',source,'-o',candidate],{stdio:'inherit'});
  if (build.error) throw build.error;
  if (build.status !== 0) throw new Error('Compilation failed. Previous installation retained.');
  probe(candidate);
  const prior = existsSync(diagnosticBinary);
  if (prior) copyFileSync(diagnosticBinary,backup);
  renameSync(candidate,diagnosticBinary);
  try { probe(diagnosticBinary); }
  catch (err) {
    try {
      if (prior) renameSync(backup,diagnosticBinary);
      else rmSync(diagnosticBinary,{force:true});
    } catch (restore) {
      retain = true;
      throw new Error('Rollback failed. Recovery directory: ' + tmp, {cause:restore});
    }
    throw err;
  }
  console.log('Installed and checked ' + diagnosticBinary);
} finally {
  if (locked) rmSync(lock,{recursive:true,force:true});
  if (!retain) rmSync(tmp,{recursive:true,force:true});
}
