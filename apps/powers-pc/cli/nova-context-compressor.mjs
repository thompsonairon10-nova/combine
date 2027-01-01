// Compact older tool receipts for model context. The stored conversation is
// untouched, and recent receipts remain verbatim.
import { compactDiagnostic } from './nova-log-safety.mjs';

export function compressToolHistory(messages, { keepRecent = 6, maxChars = 1800 } = {}) {
  if (!Array.isArray(messages)) return messages;
  const boundary = Math.max(0, messages.length - Math.max(1, keepRecent));
  let changed = false;
  const result = messages.map((message, index) => {
    if (index >= boundary || typeof message?.content !== 'string') return message;
    const content = message.content;
    const header = content.match(/^TOOL_RESULT \([^\n]+\):\n/);
    if (message.role !== 'tool' && !(message.role === 'user' && header)) return message;
    const prefix = header ? header[0] : '';
    const payload = content.slice(prefix.length);
    if (payload.length <= maxChars) return message;
    const room = Math.max(100, Math.floor(maxChars / 2) - 80);
    const excerpt = payload.slice(0, room) + '\n[older output omitted]\n' + payload.slice(-room);
    let summary = { contextCompressed: true, originalChars: payload.length, excerpt };
    try {
      const parsed = JSON.parse(payload);
      if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
        summary.diagnostic = compactDiagnostic(parsed.diagnostic);
        for (const key of ['status', 'ok', 'verified', 'verdict', 'exitCode', 'timedOut', 'path', 'error']) {
          const value = parsed[key];
          if (typeof value === 'boolean' || typeof value === 'number') summary[key] = value;
          else if (typeof value === 'string') summary[key] = value.slice(0, 300);
        }
      }
    } catch {}
    changed = true;
    return { ...message, content: prefix + JSON.stringify(summary) };
  });
  return changed ? result : messages;
}
