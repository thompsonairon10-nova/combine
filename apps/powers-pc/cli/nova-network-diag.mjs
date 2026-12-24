/**
 * Authorized network diagnostics.
 * PCAPdroid-inspired evidence only: DNS, TCP reachability, HTTP status,
 * protocol identification, and error classification.
 * No VPN, no packet capture of unrelated apps, no TLS interception,
 * no credential collection. PCAPdroid source is GPL-3.0 and is not imported.
 */
import { lookup } from 'node:dns/promises';
import { connect } from 'node:net';
import { spawnSync } from 'node:child_process';
import { redactInteraction } from './nova-interaction-generate.mjs';

const SECRET = /-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----|sk-or-v1-[0-9a-f]{20,}|ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|\b(?:api[_-]?key|access[_-]?token|password|client[_-]?secret|authorization)\s*[:=]\s*\S+/i;

function classifyError(error) {
  const text = String(error?.code || error?.message || error || '');
  if (/ENOTFOUND|EAI_AGAIN|DNS/i.test(text)) return 'dns';
  if (/ECONNREFUSED/i.test(text)) return 'refused';
  if (/ETIMEDOUT|Timeout|AbortError/i.test(text)) return 'timeout';
  if (/CERT|TLS|SSL|UNABLE_TO_VERIFY/i.test(text)) return 'tls';
  if (/ECONNRESET|EPIPE/i.test(text)) return 'reset';
  if (/ENETUNREACH|EHOSTUNREACH/i.test(text)) return 'unreachable';
  return 'other';
}

function tcpProbe(host, port, timeoutMs, signal) {
  return new Promise((resolve) => {
    const socket = connect({ host, port });
    const finish = (result) => {
      socket.removeAllListeners();
      socket.destroy();
      resolve(result);
    };
    const timer = setTimeout(() => finish({ ok: false, error: 'timeout', class: 'timeout' }), timeoutMs);
    const onAbort = () => finish({ ok: false, error: 'cancelled', class: 'cancelled' });
    signal?.addEventListener?.('abort', onAbort, { once: true });
    socket.once('connect', () => {
      clearTimeout(timer);
      finish({ ok: true, localPort: socket.localPort, remotePort: port });
    });
    socket.once('error', (error) => {
      clearTimeout(timer);
      finish({ ok: false, error: error.message, class: classifyError(error) });
    });
  });
}

export async function diagnoseNetwork(target, { timeoutMs = 8000, signal } = {}) {
  const started = Date.now();
  const raw = String(target || '').trim();
  if (!raw) return { ok: false, error: 'diagnose needs a host or URL.' };
  if (SECRET.test(raw)) return { ok: false, error: 'Target contains secret-like material and was refused.' };
  if (signal?.aborted) return { ok: false, cancelled: true, error: 'Cancelled.' };

  let url = null;
  let host = raw;
  let port = 443;
  let protocol = 'tcp';
  try {
    if (/^https?:\/\//i.test(raw)) {
      url = new URL(raw);
      host = url.hostname;
      port = Number(url.port) || (url.protocol === 'https:' ? 443 : 80);
      protocol = url.protocol.replace(':', '');
    } else if (raw.includes(':') && !raw.includes(']')) {
      const [h, p] = raw.split(':');
      host = h;
      port = Number(p) || 443;
    }
  } catch (error) {
    return { ok: false, error: error.message, class: 'invalid-target' };
  }

  const evidence = { target: raw, host, port, protocol, dns: null, tcp: null, http: null };
  try {
    const answers = await lookup(host, { all: true });
    evidence.dns = { ok: true, addresses: answers.map(a => ({ address: a.address, family: a.family })) };
  } catch (error) {
    evidence.dns = { ok: false, error: error.message, class: classifyError(error) };
    return { ok: false, class: 'dns', evidence, durationMs: Date.now() - started };
  }

  evidence.tcp = await tcpProbe(host, port, timeoutMs, signal);
  if (!evidence.tcp.ok) {
    return { ok: false, class: evidence.tcp.class, evidence, durationMs: Date.now() - started };
  }

  if (url) {
    try {
      const response = await fetch(url, { method: 'GET', redirect: 'manual', signal: signal || AbortSignal.timeout(timeoutMs) });
      const headers = {};
      for (const [key, value] of response.headers.entries()) {
        if (/authorization|cookie|set-cookie/i.test(key)) continue;
        headers[key] = value;
      }
      evidence.http = {
        ok: response.status < 500,
        status: response.status,
        protocol: url.protocol.replace(':', ''),
        contentType: response.headers.get('content-type') || '',
        headers,
      };
      return {
        ok: evidence.http.ok,
        class: response.status >= 500 ? 'http-5xx' : response.status >= 400 ? 'http-4xx' : 'ok',
        evidence: JSON.parse(redactInteraction(JSON.stringify(evidence))),
        durationMs: Date.now() - started,
      };
    } catch (error) {
      evidence.http = { ok: false, error: error.message, class: classifyError(error) };
      return { ok: false, class: evidence.http.class, evidence, durationMs: Date.now() - started };
    }
  }

  return { ok: true, class: 'ok', evidence, durationMs: Date.now() - started };
}

/**
 * Authorized computer-side session analysis.
 * Records only Nova's own diagnostic request/response metadata.
 * tcpdump is probed and used only when the OS grants BPF access.
 * No Android VPN, no TLS interception, no GPL PCAPdroid source.
 */
export async function analyzeAuthorizedPackets(target, { authorized = false, timeoutMs = 8000, signal } = {}) {
  const started = Date.now();
  if (authorized !== true) return { ok: false, error: 'Packet analysis requires an explicit authorized flag for the owner-controlled target.' };
  const raw = String(target || '').trim();
  if (!raw) return { ok: false, error: 'analyze needs a host or URL.' };
  if (SECRET.test(raw)) return { ok: false, error: 'Target contains secret-like material and was refused.' };

  let host = raw;
  try {
    if (/^https?:\/\//i.test(raw)) host = new URL(raw).hostname;
    else if (raw.includes(':') && !raw.includes(']')) host = raw.split(':')[0];
  } catch (error) {
    return { ok: false, error: error.message };
  }
  const loopback = host === '127.0.0.1' || host === 'localhost' || host === '::1';
  if (!loopback) {
    return { ok: false, error: 'Computer-side packet analysis is limited to loopback owner-controlled services in this implementation.' };
  }

  const session = await diagnoseNetwork(raw, { timeoutMs, signal });
  const capture = { attempted: false, permitted: false, packets: [], error: '' };
  const tcpdump = spawnTcpdump(host);
  capture.attempted = true;
  capture.permitted = tcpdump.permitted;
  capture.error = tcpdump.error;
  capture.packets = tcpdump.packets;

  return {
    ok: session.ok === true,
    class: session.class,
    durationMs: Date.now() - started,
    evidence: {
      session: session.evidence,
      capture,
      method: capture.permitted ? 'loopback-tcpdump' : 'authorized-session-metadata',
      notes: [
        'Only Nova-originated diagnostic traffic to the authorized loopback target is analyzed.',
        'Android VPN capture is not used.',
        'PCAPdroid GPL source is not imported.',
        capture.permitted ? 'Host BPF capture succeeded.' : 'Host packet capture is unavailable without BPF permission; session metadata was used instead.',
      ],
    },
  };
}

function spawnTcpdump(host) {
  try {
    const result = spawnSync('tcpdump', ['-c', '2', '-i', 'lo0', '-n', '-q', 'host', host], {
      encoding: 'utf8',
      timeout: 2500,
    });
    const text = `${result.stdout || ''}\n${result.stderr || ''}`;
    if (/Permission denied|don't have permission|cannot open BPF/i.test(text) || result.status !== 0) {
      return { permitted: false, packets: [], error: text.trim().slice(0, 400) || 'tcpdump could not capture.' };
    }
    const packets = String(result.stdout || '').split(/\r?\n/).filter(Boolean).slice(0, 8);
    return { permitted: true, packets, error: '' };
  } catch (error) {
    return { permitted: false, packets: [], error: error.message };
  }
}
