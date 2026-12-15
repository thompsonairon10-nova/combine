import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fingerprint, requestJobId, readJobRecord, writeJobRecord, reserveJobRecord, reconcileJob } from '../nova-job-state.mjs';

test('request reservation, reconciliation and interrupted work', () => {
  const dir = mkdtempSync(join(tmpdir(), 'nova-job-test-'));
  try {
    const id = requestJobId('request-1');
    const record = { id, inputHash: fingerprint('task'), status: 'queued' };
    assert.equal(reserveJobRecord(dir, record), true);
    assert.equal(reserveJobRecord(dir, record), false);
    assert.match(reconcileJob(readJobRecord(dir, id), 'different'), /different task/);
    writeJobRecord(dir, { ...record, status: 'running', phase: 'executing' });
    assert.match(reconcileJob(readJobRecord(dir, id), 'task'), /reconcile/);
    writeJobRecord(dir, { ...record, status: 'done' });
    assert.match(reconcileJob(readJobRecord(dir, id), 'task'), /already completed/);
    assert.throws(() => readJobRecord(dir, '../../outside'), /Invalid job id/);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});
