import { createHash, randomUUID } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync, renameSync } from 'node:fs';
import { join } from 'node:path';

export function fingerprint(value) {
  return createHash('sha256').update(String(value)).digest('hex');
}
export function requestJobId(requestId) {
  return 'job-' + fingerprint(requestId).slice(0, 32);
}
function fileFor(dir, id) {
  if (!/^job-[a-z0-9-]{1,80}$/i.test(id)) throw Error('Invalid job id');
  return join(dir, id + '.json');
}
export function readJobRecord(dir, id) {
  try { return JSON.parse(readFileSync(fileFor(dir, id), 'utf8')); }
  catch (e) { if (e.code === 'ENOENT') return null; throw e; }
}
export function writeJobRecord(dir, record) {
  mkdirSync(dir, { recursive: true, mode: 0o700 });
  const file = fileFor(dir, record.id);
  const tmp = file + '.' + randomUUID() + '.tmp';
  writeFileSync(tmp, JSON.stringify(record, null, 2), { mode: 0o600, flag: 'wx' });
  renameSync(tmp, file);
}
export function reconcileJob(record, input) {
  if (!record) return null;
  if (record.inputHash && record.inputHash !== fingerprint(input)) {
    return 'BLOCKED: This request ID belongs to a different task.';
  }
  if (record.status === 'done') return 'This request already completed. Review its saved job record before starting another task.';
  return `BLOCKED: This request has a saved ${record.status} record. Review its checkpoint and reconcile the last action before resuming.`;
}
export function reserveJobRecord(dir, record) {
  mkdirSync(dir, { recursive: true, mode: 0o700 });
  try {
    writeFileSync(fileFor(dir, record.id), JSON.stringify(record, null, 2), { mode: 0o600, flag: 'wx' });
    return true;
  } catch (e) {
    if (e.code === 'EEXIST') return false;
    throw e;
  }
}
