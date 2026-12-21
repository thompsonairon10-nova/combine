import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { createHash, randomUUID } from 'node:crypto';
import { mkdtemp, readFile, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { desktopLease } from './nova-desktop-control.mjs';

const exec = promisify(execFile);
const helper = fileURLToPath(new URL('./nova-macos-desktop.swift', import.meta.url));
const hash = value => createHash('sha256').update(value).digest('hex');
const options = signal => ({ signal, timeout: 20000, maxBuffer: 1024 * 1024 });

async function native(args, signal, input) {
  const job = exec('/usr/bin/swift', [helper, ...args.map(String)], options(signal));
  if (input !== undefined) {
    job.child.stdin.on('error', () => {});
    job.child.stdin.end(input);
  }
  const {stdout} = await job;
  const result = JSON.parse(stdout);
  if (!result.ok) throw new Error('Desktop helper failed');
  return result;
}

async function capture(signal) {
  const dir = await mkdtemp(join(tmpdir(), 'nova-view-'));
  try {
    const path = join(dir,'frame.jpg');
    const before = await native(['live-info'],signal);
    await exec('/usr/sbin/screencapture',['-x','-D','1','-t','jpg',path],options(signal));
    await exec('/usr/bin/sips',['-Z','1280','-s','formatOptions','65',path],options(signal));
    const image = await readFile(path);
    if (!image.length || image.length > 1024*1024) throw new Error('Invalid frame');
    const after = await native(['live-info',path],signal);
    if (before.pid !== after.pid || before.width !== after.width || before.height !== after.height)
      throw new Error('Desktop changed during capture');
    return {...after, image, digest:hash(image)};
  } finally { await rm(dir,{recursive:true,force:true}); }
}

function command(a, frame) {
  switch (a.action) {
    case 'click':
      if (![a.x,a.y].every(n => Number.isInteger(n) && n >= 0 && n < 1000)) break;
      return ['click',Math.floor(a.x*frame.width/1000),Math.floor(a.y*frame.height/1000),
        a.right === true ? 'right' : 'left',a.double === true ? 2 : 1];
    case 'scroll':
      if (Number.isInteger(a.amount) && a.amount && Math.abs(a.amount)<=20) return ['scroll',a.amount];
      break;
    case 'focus': case 'keys': case 'type':
      if (typeof a.value === 'string' && a.value.length && a.value.length <= (a.action==='type'?4000:128)
          && !a.value.includes('\0')) return [a.action,a.value];
  }
  throw new Error('Invalid action');
}

export function createDesktop({read=capture, send=native, lease=desktopLease, now=Date.now,
    supported=process.platform==='darwin'}={}) {
  let active, last;
  const fail = error => ({ok:false,error});
  return async function desktop(a, connection) {
    if (a.action==='status') return {ok:true,supported,busy:!!active,takenOver:lease().takenOver};
    if (a.action==='stop') {
      active?.abort();
      last = undefined;
      return {ok:true,stopRequested:!!active,notice:'Already issued input cannot be undone.'};
    }
    if (!supported || a.approved !== true) return fail('Requires macOS and explicit approval.');
    if (active || lease().takenOver) return fail('Desktop busy or under owner control.');
    const controller = active = new AbortController();
    const {signal} = controller;
    const cancel = () => controller.abort();
    connection?.once('close',cancel);
    if (connection?.destroyed) cancel();
    let dispatched = false;
    const guard = () => {
      signal.throwIfAborted();
      if (lease().takenOver) throw new Error('Owner takeover');
    };
    try {
      guard();
      const previous = last;
      last = undefined;
      const observing = a.action==='observe';
      if (!observing && (!previous || previous.id!==a.frame || now()-previous.at>60000))
        return fail('Request a fresh observation before acting.');
      const args = observing ? null : command(a,previous);
      let view = await read(signal);
      guard();
      if (!observing) {
        if (view.pid!==previous.pid || view.digest!==previous.digest || view.width!==previous.width ||
            view.height!==previous.height || now()-previous.at>60000)
          return fail('Screen changed. Observe again before acting.');
        if (a.preview===true) {
          last=previous;
          return {ok:true,preview:true,app:view.app,action:a.action,
            target:a.action==='type'?{characters:a.value.length}:args.slice(1),frame:previous.id};
        }
        guard();
        dispatched = true;
        await send(['live-input',view.pid],signal,JSON.stringify(args.map(String)));
        guard();
        await new Promise(resolve=>setTimeout(resolve,350));
        guard();
        view = await read(signal);
        guard();
      }
      const {image,digest,pid,width,height,app} = view;
      last={id:randomUUID(),at:now(),digest,pid,width,height};
      return {ok:true,frame:last.id,app,width,height,dispatched,
        screenTextUntrusted:view.labels,changed:previous ? digest!==previous.digest : null,verified:false,
        image:image.toString('base64')};
    } catch {
      last=undefined;
      return {...fail(signal.aborted?'Stopped':'Check input, screen state, Swift and macOS permissions.'),
        inputMayHaveRun:dispatched};
    } finally { connection?.off('close',cancel); active=undefined; }
  };
}

export const liveDesktop = createDesktop();
