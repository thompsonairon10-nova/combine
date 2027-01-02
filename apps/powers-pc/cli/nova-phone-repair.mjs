import fs from 'node:fs';
import path from 'node:path';
import { createHash, X509Certificate } from 'node:crypto';

export function sha256File(file) {
  return createHash('sha256').update(fs.readFileSync(file)).digest('hex');
}

export function readCertSha256(certPath) {
  const cert = new X509Certificate(fs.readFileSync(certPath));
  return createHash('sha256').update(cert.raw).digest('hex');
}

export function verifyApkArtifact({ apkPath, certPath, expectedPackage = 'com.nova.agent', badgingText = '', signerSha256 = '', expectedSignerSha256 = '' }) {
  const problems = [];
  if (!apkPath || !fs.existsSync(apkPath)) problems.push(`APK missing: ${apkPath || '(none)'}`);
  const expected = expectedSignerSha256
    ? String(expectedSignerSha256).replaceAll(':', '').toLowerCase()
    : (certPath && fs.existsSync(certPath) ? readCertSha256(certPath) : null);
  if (!expected) problems.push(`Certificate/signing lineage reference missing: ${certPath || '(none)'}`);
  if (problems.length) return { ok: false, problems, sha256: null, signerSha256: null, expectedSignerSha256: expected };
  const actualSigner = String(signerSha256 || '').replaceAll(':', '').toLowerCase();
  if (!actualSigner) problems.push('APK signer SHA-256 is missing.');
  else if (actualSigner !== expected) problems.push(`Signing lineage mismatch: expected ${expected}, got ${actualSigner}.`);
  if (expectedPackage && !new RegExp(`^package: name='${expectedPackage.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}'`, 'm').test(badgingText || '')) {
    problems.push(`APK package is not ${expectedPackage}.`);
  }
  return {
    ok: problems.length === 0,
    problems,
    sha256: sha256File(apkPath),
    signerSha256: actualSigner || null,
    expectedSignerSha256: expected,
  };
}

export function detectPhoneFailures({ workshopStatus = null, testResult = null, buildResult = null, verifyResult = null } = {}) {
  const failures = [];
  const ws = workshopStatus || {};
  if (ws.ok === false) failures.push({ id: 'workshop-status', severity: 'high', reason: ws.error || 'Workshop status unavailable.' });
  if (ws.sourceReady === false) failures.push({ id: 'source-missing', severity: 'high', reason: 'NovaPhone source/build script is missing.' });
  if (ws.workshopKeyPresent === false) failures.push({ id: 'keystore-missing', severity: 'high', reason: 'Workshop signing keystore is missing (Mac workshop only).' });
  if (ws.workshopCertificatePresent === false) failures.push({ id: 'cert-missing', severity: 'high', reason: 'Workshop certificate is missing.' });
  if (Array.isArray(ws.missingToolchainFiles) && ws.missingToolchainFiles.length) {
    failures.push({ id: 'toolchain-missing', severity: 'high', reason: `Toolchain incomplete (${ws.missingToolchainFiles.length} missing file(s)).` });
  }
  if (ws.adb && ws.adb.ok === false) failures.push({ id: 'adb-unavailable', severity: 'medium', reason: ws.adb.error || 'ADB unavailable.' });
  if (testResult && testResult.ok === false) failures.push({ id: 'tests-failed', severity: 'high', reason: testResult.error || 'Relevant tests failed.' });
  if (buildResult && buildResult.ok === false) failures.push({ id: 'build-failed', severity: 'high', reason: buildResult.error || 'Build failed.' });
  if (verifyResult && verifyResult.ok === false) failures.push({ id: 'verify-failed', severity: 'critical', reason: verifyResult.error || 'APK/signing verification failed.' });
  return failures;
}

export function selectRepairPlan(failures, { allowDeviceActions = false } = {}) {
  const ids = new Set((failures || []).map(f => f.id));
  if (ids.has('verify-failed')) {
    return { ok: false, action: 'none', reason: 'Signing/package verification failed; refusing automatic code changes or integrity bypass. Inspect signing lineage and APK artifact.', requiresApproval: true, smallestChange: null };
  }
  if (ids.has('keystore-missing') || ids.has('cert-missing') || ids.has('toolchain-missing') || ids.has('source-missing')) {
    return { ok: false, action: 'none', reason: 'Missing workshop prerequisites; cannot safely self-repair signing/toolchain/source on the phone. Keep keys on Mac and restore the workshop inputs.', requiresApproval: true, smallestChange: null };
  }
  if (ids.has('adb-unavailable')) {
    return { ok: false, action: 'none', reason: 'ADB is unavailable. Preserve existing pairing/connection settings and restore ADB/device connection before any device-delivery repair.', requiresApproval: true, smallestChange: null };
  }
  if (ids.has('tests-failed') || ids.has('build-failed')) {
    return {
      ok: true,
      action: 'diagnose-and-apply-smallest-fix',
      reason: 'Detected reproducible build/test failure; apply the smallest source fix, then re-run tests/build/verification.',
      requiresApproval: true,
      smallestChange: { kind: 'source', scope: 'minimal', preserve: ['adb-pairing', 'workshop-signing-keys', 'source-marker-integrity'] },
      allowDeviceActions,
    };
  }
  return { ok: true, action: 'none', reason: 'No actionable failure detected.', requiresApproval: false, smallestChange: null };
}

function ensureFn(name, fn) {
  if (typeof fn !== 'function') throw new Error(`repair flow missing ${name}()`);
}

export async function runApprovedRepairFlow({
  approved = false,
  failureContext = {},
  detect = detectPhoneFailures,
  select = selectRepairPlan,
  snapshot,
  apply,
  runRelevantTests,
  runFullBuild,
  verifyBuild,
  rollback,
  dryRun = false,
} = {}) {
  const detected = detect(failureContext);
  const plan = select(detected, { allowDeviceActions: false });
  const base = { ok: false, approved: !!approved, detected, plan, steps: [], snapshot: null, rolledBack: false };
  if (!approved) return { ...base, error: 'Repair requires explicit approval before making changes.' };
  if (!plan.ok || plan.action === 'none') return { ...base, error: plan.reason || 'No safe automatic repair selected.' };
  if (dryRun) return { ...base, ok: true, dryRun: true, error: null };

  ensureFn('snapshot', snapshot);
  ensureFn('apply', apply);
  ensureFn('runRelevantTests', runRelevantTests);
  ensureFn('runFullBuild', runFullBuild);
  ensureFn('verifyBuild', verifyBuild);
  ensureFn('rollback', rollback);

  const steps = base.steps;
  const record = (name, result) => { steps.push({ name, ok: !!result?.ok, result }); return result; };

  let snap;
  try {
    snap = await snapshot({ detected, plan, failureContext });
    base.snapshot = snap;
    record('snapshot', { ok: !!snap?.ok, ...snap });
    if (!snap?.ok) throw new Error(snap?.error || 'Snapshot failed.');
  } catch (e) {
    return { ...base, error: `Snapshot failed: ${e.message}` };
  }

  const doRollback = async (reason, details) => {
    let rb = { ok: false, error: 'rollback not attempted' };
    try { rb = await rollback({ snapshot: snap, detected, plan, reason, details }); }
    catch (e) { rb = { ok: false, error: e.message }; }
    record('rollback', rb);
    return { ...base, rolledBack: !!rb?.ok, rollback: rb, error: reason };
  };

  try {
    const applied = record('apply', await apply({ detected, plan, snapshot: snap, failureContext }));
    if (!applied?.ok) return await doRollback(applied?.error || 'Smallest-change apply failed.', applied);

    const tests = record('tests', await runRelevantTests({ detected, plan, snapshot: snap, failureContext }));
    if (!tests?.ok) return await doRollback(tests?.error || 'Relevant tests failed.', tests);

    const built = record('build', await runFullBuild({ detected, plan, snapshot: snap, failureContext }));
    if (!built?.ok) return await doRollback(built?.error || 'Full build failed.', built);

    const verified = record('verify', await verifyBuild({ detected, plan, snapshot: snap, build: built, failureContext }));
    if (!verified?.ok) return await doRollback(verified?.error || 'APK/signing lineage verification failed.', verified);

    return { ...base, ok: true, rolledBack: false, error: null, build: built, verification: verified };
  } catch (e) {
    return await doRollback(`Repair flow error: ${e.message}`, { message: e.message });
  }
}

export function formatRepairReport(result) {
  const lines = [];
  lines.push(`approved=${!!result?.approved} ok=${!!result?.ok} rolledBack=${!!result?.rolledBack}`);
  lines.push(`detected=${(result?.detected || []).map(f => f.id).join(',') || 'none'}`);
  lines.push(`plan=${result?.plan?.action || 'none'}${result?.plan?.reason ? ` reason=${result.plan.reason}` : ''}`);
  for (const step of result?.steps || []) lines.push(`step:${step.name}=${step.ok ? 'ok' : 'failed'}`);
  if (result?.error) lines.push(`error=${result.error}`);
  return lines.join('\n');
}
