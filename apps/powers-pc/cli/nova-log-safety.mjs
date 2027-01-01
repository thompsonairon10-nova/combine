// Redact before slicing, logging or sending text to the diagnostic process.
// With malformed JSON or shell quoting, discard the remaining line conservatively.
export function redactLog(value) {
  return String(value ?? '')
    .replace(/-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]*?(?:-----END [A-Z ]*PRIVATE KEY-----|$)/g, '[private key removed]')
    .replace(/(Bearer[ \t]+)[^\s"',;]+/gi, '$1[redacted]')
    .replace(/sk[-_][A-Za-z0-9_-]{8,}|NOVA1-[A-Za-z0-9_-]+|gh[pousr]_[A-Za-z0-9_]{16,}|github_pat_[A-Za-z0-9_]+/g, '[redacted-key]')
    .replace(/((?:api[_-]?key|token|secret|password|passwd|authorization|cookie|private[_-]?key|access[_-]?key)["'\\]*[ \t]*[:=][ \t]*(?:\r?\n[ \t]*)?)[^\r\n]*/gi, '$1[redacted]')
    .replace(/(--(?:password|token|api-key|secret)\s+)[^\r\n]*/gi, '$1[redacted]')
    .replace(/([A-Za-z][A-Za-z0-9+.-]{0,15}:\/\/[^/\s:@]+:)[^/\s@]+@/g, '$1[redacted]@');
}

export function compactDiagnostic(d) {
  if (d?.engine !== 'rust' || !['stdout','stderr','output'].includes(d.stream) ||
      !['storage','permission','compiler','dependency','test','error'].includes(d.category) ||
      !Number.isSafeInteger(d.outputLine) || d.outputLine < 1) return undefined;
  return {engine:'rust', category:d.category, stream:d.stream, outputLine:d.outputLine};
}
