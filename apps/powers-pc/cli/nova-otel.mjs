import { randomBytes } from 'node:crypto';

function parseHeaders(raw) {
  const out = {};
  for (const part of String(raw || '').split(',')) {
    const idx = part.indexOf('=');
    if (idx > 0) out[part.slice(0, idx).trim()] = part.slice(idx + 1).trim();
  }
  return out;
}

export function startOtelSpan(name, attrs = {}) {
  const endpoint = (process.env.OTEL_EXPORTER_OTLP_ENDPOINT || '').replace(/\/+$/, '');
  const apiKey = process.env.EXPERIENTIAL_API_KEY || '';
  if (!endpoint || (!apiKey && !process.env.OTEL_EXPORTER_OTLP_HEADERS)) {
    return { end() {} };
  }
  const traceId = randomBytes(16).toString('hex');
  const spanId = randomBytes(8).toString('hex');
  const startNs = BigInt(Date.now()) * 1_000_000n;
  const headers = {
    'Content-Type': 'application/json',
    ...parseHeaders(process.env.OTEL_EXPORTER_OTLP_HEADERS),
  };
  if (apiKey && !headers.Authorization) headers.Authorization = `Bearer ${apiKey}`;

  return {
    end(extra = {}, error = null) {
      const endNs = BigInt(Date.now()) * 1_000_000n;
      const merged = { ...attrs, ...extra };
      if (error) merged['error.message'] = String(error?.message || error).slice(0, 300);
      const attributes = Object.entries(merged).map(([key, v]) => ({
        key,
        value: typeof v === 'number' ? { intValue: Math.trunc(v) } : { stringValue: String(v) },
      }));
      const payload = {
        resourceSpans: [{
          resource: { attributes: [{ key: 'service.name', value: { stringValue: 'nova-powers-cli' } }] },
          scopeSpans: [{
            spans: [{
              traceId,
              spanId,
              name,
              kind: 3,
              startTimeUnixNano: startNs.toString(),
              endTimeUnixNano: endNs.toString(),
              attributes,
              status: { code: error ? 2 : 1 },
            }],
          }],
        }],
      };
      fetch(`${endpoint}/v1/traces`, {
        method: 'POST',
        headers,
        body: JSON.stringify(payload),
        signal: AbortSignal.timeout(3000),
      }).catch(() => {});
    },
  };
}
