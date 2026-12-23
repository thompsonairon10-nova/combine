// Keep the verdict and diagnostic evidence within the phone's MCP text limit.
export function verificationEvidence(result) {
  const output = String(result.output || '');
  const limit = 6500;
  const evidence = {
    verdict: result.verdict || (result.ok ? 'PASS' : 'FAIL'),
    ok: result.ok === true,
    verified: result.verified === true,
    status: result.status ?? null,
    executionId: result.executionId ?? null,
    exitCode: result.exitCode ?? null,
    timedOut: !!result.timedOut,
    cancelled: !!result.cancelled,
    durationMs: result.durationMs ?? null,
    summary: String(result.summary || '').slice(0, 300),
    ...(result.tapSummary ? { tapSummary: result.tapSummary } : {}),
    cwd: String(result.cwd || '').slice(0, 500),
    logPath: String(result.logPath || '').slice(0, 700),
    locations: (Array.isArray(result.locations) ? result.locations : []).slice(0, 8).map(x => ({
      file: String(x.file || '').slice(0, 250), line: x.line, column: x.column,
      context: String(x.context || '').slice(0, 180),
    })),
    outputTail: output.slice(-limit),
    outputTruncated: output.length > limit,
  };
  // JSON escaping can expand control characters considerably.
  while (JSON.stringify(evidence, null, 2).length > 11000) {
    if (evidence.outputTail.length) {
      evidence.outputTail = evidence.outputTail.slice(Math.ceil(evidence.outputTail.length / 3));
      evidence.outputTruncated = true;
    } else if (evidence.locations.length) {
      evidence.locations.pop();
    } else {
      evidence.cwd = evidence.cwd.slice(0, 100);
      evidence.logPath = evidence.logPath.slice(0, 150);
      break;
    }
  }
  return evidence;
}
