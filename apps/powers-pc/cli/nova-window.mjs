import { open } from 'node:fs/promises';
import { freemem } from 'node:os';
import { resolve } from 'node:path';

const indexes = new Map();
const waiting = [];
let active = 0;
let scanned = 0;
let hits = 0;
const chunkSize = 64 * 1024;
const maxBytes = 1024 * 1024;
const stamp = s => [s.dev,s.ino,s.size,s.mtimeNs,s.ctimeNs].join(':');

export function windowStats() {
  return { active, queued: waiting.length, indexes: indexes.size, scanned, hits };
}

function pump() {
  const limit = freemem() < 1024 ** 3 ? 1 : 2;
  while (active < limit && waiting.length) {
    active++;
    waiting.shift()();
  }
}

// Keep byte offsets only. The first pass counts lines for the existing CLI contract.
async function index(file, key, version, size) {
  const previous = indexes.get(key);
  if (previous?.version === version) {
    hits++;
    indexes.delete(key);
    indexes.set(key,previous);
    return previous;
  }
  const buffer = Buffer.allocUnsafe(chunkSize);
  let total = 1, stride = 128, offsets = [0];
  for (let pos=0; pos<size;) {
    const {bytesRead:n} = await file.read(buffer,0,Math.min(chunkSize,size-pos),pos);
    if (!n) throw Error('File changed during indexing');
    scanned += n;
    for (let i=buffer.indexOf(10); i>=0 && i<n; i=buffer.indexOf(10,i+1)) {
      if (total % stride === 0) offsets.push(pos+i+1);
      total++;
      if (offsets.length >= 8192) {
        offsets = offsets.filter((_,i)=>i%2===0);
        stride *= 2;
      }
    }
    pos += n;
  }
  const entry = { version, total, stride, offsets };
  if (indexes.size >= 32) indexes.delete(indexes.keys().next().value);
  indexes.set(key,entry);
  return entry;
}

export async function readWindow(path, start, end) {
  await new Promise(resolve => { waiting.push(resolve); pump(); });
  let file;
  try {
    file = await open(path,'r');
    const stat = await file.stat({bigint:true});
    if (!stat.isFile()) throw Error('Expected a regular file');
    const size = Number(stat.size);
    const version = stamp(stat);
    const {total,stride,offsets} = await index(file,resolve(path),version,size);
    const block = Math.floor((Math.min(start,total)-1)/stride);
    let line = block*stride+1, pos = offsets[block], bytes = 0;
    const chunks = [];
    const buffer = Buffer.allocUnsafe(chunkSize);
    while (pos<size && line<=end && start<=total) {
      const {bytesRead:n} = await file.read(buffer,0,Math.min(chunkSize,size-pos),pos);
      if (!n) throw Error('File changed during read');
      const part = buffer.subarray(0,n);
      let from = line>=start ? 0 : -1;
      let until=n;
      for(let i=part.indexOf(10); i>=0; i=part.indexOf(10,i+1)) {
        line++;
        if (line===start) from=i+1;
        if (line>end) { until=i+1; break; }
      }
      if (from>=0 && until>from) {
        bytes+=until-from;
        if(bytes>maxBytes) throw Error('Window exceeds 1 MiB. Request fewer lines.');
        chunks.push(Buffer.from(part.subarray(from,until)));
      }
      pos+=n;
    }
    if (stamp(await file.stat({bigint:true}))!==version) throw Error('File changed during read');
    const lines = Buffer.concat(chunks).toString('utf8').split(/\r?\n/).slice(0,Math.max(0,Math.min(total,end)-start+1));
    return {ok:true,path,totalLines:total,startLine:start,endLine:Math.min(end,total),
      content:lines.map((value,i)=>`${start+i}: ${value}`).join('\n')};
  } finally {
    try { await file?.close(); } finally { active--; pump(); }
  }
}
