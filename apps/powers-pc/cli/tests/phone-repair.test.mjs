import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { detectPhoneFailures, selectRepairPlan, runApprovedRepairFlow, verifyApkArtifact } from '../nova-phone-repair.mjs';

function tmp() { return fs.mkdtempSync(path.join(os.tmpdir(), 'nova-phone-repair-')); }

test('detectPhoneFailures classifies workshop/test/build/verify failures', () => {
  const failures = detectPhoneFailures({
    workshopStatus: { ok: true, sourceReady: false, workshopKeyPresent: false, workshopCertificatePresent: false, missingToolchainFiles: ['aapt2'], adb: { ok: false, error: 'no adb' } },
    testResult: { ok: false, error: 'tests failed' },
    buildResult: { ok: false, error: 'build failed' },
    verifyResult: { ok: false, error: 'bad signature' },
  });
  const ids = failures.map(f => f.id).sort();
  assert.deepEqual(ids, ['adb-unavailable','build-failed','cert-missing','keystore-missing','source-missing','tests-failed','toolchain-missing','verify-failed'].sort());
});

test('selectRepairPlan refuses integrity/signing bypass and missing prerequisites', () => {
  const integrity = selectRepairPlan([{ id: 'verify-failed', reason: 'bad sig' }]);
  assert.equal(integrity.ok, false);
  assert.match(integrity.reason, /refusing/i);
  const missing = selectRepairPlan([{ id: 'keystore-missing' }]);
  assert.equal(missing.ok, false);
  assert.match(missing.reason, /Mac/i);
});

test('selectRepairPlan chooses smallest safe source repair for build/test failure', () => {
  const plan = selectRepairPlan([{ id: 'tests-failed' }]);
  assert.equal(plan.ok, true);
  assert.equal(plan.action, 'diagnose-and-apply-smallest-fix');
  assert.equal(plan.requiresApproval, true);
  assert.deepEqual(plan.smallestChange.preserve, ['adb-pairing','workshop-signing-keys','source-marker-integrity']);
});

test('runApprovedRepairFlow requires approval, snapshots, verifies, and rolls back on failure', async () => {
  const calls = [];
  const base = {
    failureContext: { testResult: { ok: false, error: 'tests failed' } },
    snapshot: async () => { calls.push('snapshot'); return { ok: true, id: 'snap1' }; },
    apply: async () => { calls.push('apply'); return { ok: true }; },
    runRelevantTests: async () => { calls.push('tests'); return { ok: true }; },
    runFullBuild: async () => { calls.push('build'); return { ok: true, apkPath: '/tmp/fake.apk' }; },
    verifyBuild: async () => { calls.push('verify'); return { ok: false, error: 'lineage mismatch' }; },
    rollback: async () => { calls.push('rollback'); return { ok: true }; },
  };

  const denied = await runApprovedRepairFlow({ ...base, approved: false });
  assert.equal(denied.ok, false);
  assert.match(denied.error, /approval/i);
  assert.deepEqual(calls, []);

  const res = await runApprovedRepairFlow({ ...base, approved: true });
  assert.equal(res.ok, false);
  assert.equal(res.rolledBack, true);
  assert.deepEqual(calls, ['snapshot','apply','tests','build','verify','rollback']);
});

test('runApprovedRepairFlow does not mutate before snapshot and stops on snapshot failure', async () => {
  const calls = [];
  const res = await runApprovedRepairFlow({
    approved: true,
    failureContext: { buildResult: { ok: false } },
    snapshot: async () => { calls.push('snapshot'); return { ok: false, error: 'disk full' }; },
    apply: async () => { calls.push('apply'); return { ok: true }; },
    runRelevantTests: async () => { calls.push('tests'); return { ok: true }; },
    runFullBuild: async () => { calls.push('build'); return { ok: true }; },
    verifyBuild: async () => { calls.push('verify'); return { ok: true }; },
    rollback: async () => { calls.push('rollback'); return { ok: true }; },
  });
  assert.equal(res.ok, false);
  assert.equal(res.rolledBack, false);
  assert.deepEqual(calls, ['snapshot']);
});

test('verifyApkArtifact rejects package/signing mismatch and accepts matching lineage', async () => {
  const dir = tmp();
  const cert = path.join(dir, 'cert.pem');
  const apk = path.join(dir, 'app.apk');
  const { spawnSync } = await import('node:child_process');
  const { X509Certificate, createHash } = await import('node:crypto');
  const key = path.join(dir, 'k.pem');
  const r = spawnSync('openssl', ['req','-x509','-newkey','rsa:2048','-keyout',key,'-out',cert,'-days','1','-nodes','-subj','/CN=test'], { encoding:'utf8' });
  if (r.status !== 0) {
    fs.writeFileSync(apk, 'apk');
    const bad = verifyApkArtifact({ apkPath: apk, certPath: apk, expectedPackage: 'com.nova.agent', badgingText: "package: name='com.nova.agent'", signerSha256: '' });
    assert.equal(bad.ok, false);
    return;
  }
  fs.writeFileSync(apk, 'fakeapk');
  const expected = createHash('sha256').update(new X509Certificate(fs.readFileSync(cert)).raw).digest('hex');
  const ok = verifyApkArtifact({ apkPath: apk, certPath: cert, expectedPackage: 'com.nova.agent', badgingText: "package: name='com.nova.agent' versionCode='1'", signerSha256: expected });
  assert.equal(ok.ok, true);
  assert.equal(ok.signerSha256, expected);

  const bad = verifyApkArtifact({ apkPath: apk, certPath: cert, expectedPackage: 'com.nova.agent', badgingText: "package: name='com.other'", signerSha256: 'deadbeef' });
  assert.equal(bad.ok, false);
  assert.match(bad.problems.join('\n'), /mismatch|package/i);
});
