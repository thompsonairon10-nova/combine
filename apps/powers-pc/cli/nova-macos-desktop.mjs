import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { fileURLToPath } from 'node:url';
import { mkdtemp, chmod, rm, stat, copyFile, mkdir } from 'node:fs/promises';
import { constants } from 'node:fs';
import { tmpdir, homedir } from 'node:os';
import { join, resolve } from 'node:path';
const exec = promisify(execFile);
const helper = fileURLToPath(new URL('./nova-macos-desktop.swift', import.meta.url));
const compiled = join(homedir(), '.nova-cli', 'nova-macos-desktop');
let helperReady = null;

// Compile once so pointer moves stay fast enough to follow a finger on the phone.
async function helperCommand() {
  if (!helperReady) helperReady = (async () => {
    try {
      const [source, binary] = await Promise.all([stat(helper), stat(compiled)]);
      if (binary.mtimeMs >= source.mtimeMs && (binary.mode & 0o111)) return { file: compiled, prefix: [] };
    } catch {}
    try {
      await mkdir(join(homedir(), '.nova-cli'), { recursive: true, mode: 0o700 });
      await exec('/usr/bin/swiftc', ['-O', helper, '-o', compiled], { timeout: 120000, maxBuffer: 1024 * 1024 });
      await chmod(compiled, 0o700);
      return { file: compiled, prefix: [] };
    } catch {
      return { file: '/usr/bin/swift', prefix: [helper] };
    }
  })();
  return helperReady;
}

async function native(action, ...args) {
  try {
    const command = await helperCommand();
    const { stdout } = await exec(command.file, [...command.prefix, action, ...args.map(String)],
      { timeout: 30000, maxBuffer: 1024 * 1024 });
    return JSON.parse(stdout);
  } catch (e) {
    try { return JSON.parse(e.stdout); } catch {}
    return { ok:false, error:'The macOS desktop helper could not run.' };
  }
}
export async function macDesktop(action, args = {}) {
  if (process.platform !== 'darwin') return { ok:false, error:'macOS desktop is available on macOS only.' };
  if (action === 'ps' || action === 'processes') {
    try {
      const { stdout } = await exec('/bin/ps', ['-axo', 'pid=,ppid=,comm='], { timeout: 10000, maxBuffer: 4 * 1024 * 1024 });
      const filter = String(args.filter || '').toLowerCase();
      const limit = Math.max(1, Math.min(Number(args.limit) || 40, 500));
      const output = stdout.split('\n').map(s => s.trim()).filter(s => s && (!filter || s.toLowerCase().includes(filter))).slice(0, limit).join('\n');
      return { ok: true, output };
    } catch {
      return { ok: false, error: 'macOS process listing failed.' };
    }
  }
  if (action === 'status' || action === 'prompt' || action === 'screen-info' || action === 'windows') return native(action);
  if (action === 'focus') return native('focus', args.title || '');
  if (action === 'keys') return native('keys', args.sequence || args.value || '');
  if (action === 'type') return native('type', args.text || args.value || '');
  if (action === 'click') return native('click', args.x, args.y, args.button === 'right' ? 'right' : 'left', args.double ? 2 : 1);
  if (action === 'move') return native('move', args.x, args.y, ...(args.drag === 'left' || args.drag === 'right' ? [args.drag] : []));
  if (action === 'button') return native('button', args.x, args.y, args.button === 'right' ? 'right' : 'left', args.down === false ? 'up' : 'down');
  if (action === 'scroll') return native('scroll', args.amount);
  if (action === 'screenshot' || action === 'shot') {
    const dir = await mkdtemp(join(tmpdir(), 'powers-shot-'));
    await chmod(dir, 0o700);
    const frame = join(dir, 'screen.png');
    try {
      await exec('/usr/sbin/screencapture', ['-x','-D','1','-t','png',frame], { timeout:10000 });
      if ((await stat(frame)).size < 100) throw Error('Empty screen');
      if (args.path) {
        await copyFile(frame, resolve(args.path), constants.COPYFILE_EXCL);
        await rm(dir, {recursive:true,force:true});
        return {ok:true,path:resolve(args.path)};
      }
      return {ok:true,path:frame};
    } catch {
      await rm(dir, {recursive:true,force:true});
      return {ok:false,error:'Screen capture failed or the destination already exists. Check macOS Screen Recording permission.'};
    }
  }
  return {ok:false,error:'Unsupported macOS desktop action.'};
}
