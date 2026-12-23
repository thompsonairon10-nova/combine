/**
 * Nova action-JSON parsing (deterministic, model-independent).
 *
 * Models (notably text-fence emitters) frequently produce JSON action
 * blocks whose string values contain RAW control characters (literal
 * newlines/tabs inside "content"/"cmd"/"target") or invalid backslash
 * escapes (Windows paths). JSON.parse rejects both. The repairs here
 * are meaning-preserving and string-aware:
 *   - a raw control character inside a string literal becomes its
 *     JSON escape (\n, \t, \r, \b, \f, or \u00XX) — same character;
 *   - a backslash before a character that cannot start a JSON escape
 *     becomes an escaped backslash — same literal backslash.
 * Nothing outside string literals is altered, no structure is invented
 * (bracket/quote closing is available ONLY through the explicit
 * truncated-salvage path), and nothing is executed here: callers get
 * either a validated action object or a classified failure they can
 * recover from without re-running completed work.
 */

const VALID_ESCAPE_NEXT = new Set(['"', '\\', '/', 'b', 'f', 'n', 'r', 't']);
const CONTROL_ESCAPES = new Map([
  [0x08, '\\b'], [0x09, '\\t'], [0x0a, '\\n'], [0x0c, '\\f'], [0x0d, '\\r'],
]);

function escapeControlChar(ch) {
  const code = ch.charCodeAt(0);
  return CONTROL_ESCAPES.get(code) ?? `\\u${code.toString(16).padStart(4, '0')}`;
}

function isHex4(s) {
  return /^[0-9a-fA-F]{4}$/.test(s);
}

/**
 * Scan JSON text tracking string state. Returns the first raw control
 * character inside a string, the first invalid escape inside a string,
 * whether a string is left open, and the unclosed bracket stack.
 */
export function scanJsonState(input) {
  const s = String(input ?? '');
  let inString = false;
  const stack = [];
  let firstControlIndex = -1;
  let firstInvalidEscapeIndex = -1;
  for (let i = 0; i < s.length; i++) {
    const ch = s[i];
    if (inString) {
      if (ch === '\\') {
        const next = s[i + 1];
        if (next === undefined) break;
        if (VALID_ESCAPE_NEXT.has(next)) { i++; continue; }
        if (next === 'u' && isHex4(s.slice(i + 2, i + 6))) { i += 5; continue; }
        if (firstInvalidEscapeIndex < 0) firstInvalidEscapeIndex = i;
        i++; // skip the escaped char so \" does not end the string here
        continue;
      }
      if (ch === '"') { inString = false; continue; }
      if (ch.charCodeAt(0) < 0x20 && firstControlIndex < 0) firstControlIndex = i;
      continue;
    }
    if (ch === '"') inString = true;
    else if (ch === '{') stack.push('}');
    else if (ch === '[') stack.push(']');
    else if (ch === '}' || ch === ']') stack.pop();
  }
  return { inString, stack, firstControlIndex, firstInvalidEscapeIndex };
}

/**
 * Repair raw control characters and/or invalid escapes INSIDE string
 * literals only. Meaning-preserving: the repaired text parses to the
 * same string values the author emitted.
 */
export function repairJsonStringSyntax(input, { controls = true, invalidEscapes = true } = {}) {
  const s = String(input ?? '');
  let out = '';
  let inString = false;
  for (let i = 0; i < s.length; i++) {
    const ch = s[i];
    if (!inString) {
      out += ch;
      if (ch === '"') inString = true;
      continue;
    }
    if (ch === '"') { out += ch; inString = false; continue; }
    if (ch === '\\') {
      const next = s[i + 1];
      if (next === undefined) { out += '\\\\'; continue; }
      if (!invalidEscapes) {
        // Controls-only pass: copy the escape pair verbatim so an
        // escaped quote never ends the string during this scan.
        out += ch + next;
        i++;
        continue;
      }
      if (VALID_ESCAPE_NEXT.has(next)) { out += ch + next; i++; continue; }
      if (next === 'u' && isHex4(s.slice(i + 2, i + 6))) { out += s.slice(i, i + 6); i += 5; continue; }
      // Invalid escape (or invalid \uXXXX): the backslash was meant
      // literally. Emit an escaped backslash and reprocess `next`.
      out += '\\\\';
      continue;
    }
    if (controls && ch.charCodeAt(0) < 0x20) { out += escapeControlChar(ch); continue; }
    out += ch;
  }
  return out;
}

function closeUnclosed(repaired) {
  const { inString, stack } = scanJsonState(repaired);
  return repaired + (inString ? '"' : '') + [...stack].reverse().join('');
}

/**
 * Sanitized diagnostic for a JSON.parse failure: position + character
 * CODES only, never the raw content (which may carry private data).
 */
export function diagnoseJsonError(raw, err) {
  const s = String(raw ?? '');
  const message = String(err?.message || err || '');
  let position = null;
  const m = message.match(/position\s+(\d+)/i);
  if (m) position = Number(m[1]);
  const state = scanJsonState(s);
  if (position === null || !Number.isFinite(position)) {
    if (state.firstControlIndex >= 0) position = state.firstControlIndex;
    else if (state.firstInvalidEscapeIndex >= 0) position = state.firstInvalidEscapeIndex;
    else position = s.length;
  }
  position = Math.max(0, Math.min(position, s.length));
  const from = Math.max(0, position - 8);
  const to = Math.min(s.length, position + 9);
  const contextCodes = [];
  for (let i = from; i < to; i++) contextCodes.push(s.charCodeAt(i));
  let kind = 'syntax';
  if (state.firstControlIndex >= 0 || /bad control character/i.test(message)) kind = 'control-char';
  else if (state.firstInvalidEscapeIndex >= 0 || /bad escape|invalid escape/i.test(message)) kind = 'invalid-escape';
  else if (state.inString || state.stack.length > 0 || /unterminated string/i.test(message)) kind = 'truncated';
  return {
    position,
    charCode: position < s.length ? s.charCodeAt(position) : null,
    contextCodes,
    contextStart: from,
    kind,
    rawLength: s.length,
    unclosedString: state.inString,
    unclosedDepth: state.stack.length,
    message: message.slice(0, 300),
  };
}

export function validateAction(value) {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    return { ok: false, reason: 'action must be a JSON object' };
  }
  if (typeof value.tool !== 'string' || !value.tool.trim()) {
    return { ok: false, reason: 'action requires a non-empty string "tool"' };
  }
  if (value.tool.length > 128 || /[\u0000-\u001f]/.test(value.tool)) {
    return { ok: false, reason: 'action "tool" name is invalid' };
  }
  return { ok: true };
}

function validatePlainObject(value) {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    return { ok: false, reason: 'arguments must be a JSON object' };
  }
  return { ok: true };
}

function parseWithRepairs(raw, validate, { allowClose = false } = {}) {
  const s = String(raw ?? '');
  if (!s.trim()) {
    return {
      ok: false, kind: 'empty', error: 'empty action JSON',
      diagnostic: diagnoseJsonError(s, new Error('empty')),
    };
  }
  let firstError = null;
  const candidates = [];
  const seen = new Set();
  const attempt = (label, text) => {
    if (seen.has(text)) return null;
    seen.add(text);
    try {
      const value = JSON.parse(text);
      const verdict = validate(value);
      if (!verdict.ok) return { schemaFailure: verdict.reason };
      return { value, label };
    } catch (e) {
      if (!firstError) firstError = e;
      return null;
    }
  };

  let r = attempt('strict', s);
  if (r?.value !== undefined) return { ok: true, ...r, act: r.value };
  if (r?.schemaFailure) {
    return {
      ok: false, kind: 'schema', error: r.schemaFailure,
      diagnostic: diagnoseJsonError(s, firstError || new Error(r.schemaFailure)),
    };
  }
  candidates.push(['control-escaped', repairJsonStringSyntax(s, { controls: true, invalidEscapes: false })]);
  candidates.push(['control-and-escape-repaired', repairJsonStringSyntax(s, { controls: true, invalidEscapes: true })]);
  for (const [label, text] of candidates) {
    r = attempt(label, text);
    if (r?.value !== undefined) return { ok: true, ...r, act: r.value };
    if (r?.schemaFailure) {
      return {
        ok: false, kind: 'schema', error: r.schemaFailure,
        diagnostic: diagnoseJsonError(s, firstError || new Error(r.schemaFailure)),
      };
    }
  }
  if (allowClose) {
    const closed = closeUnclosed(repairJsonStringSyntax(s, { controls: true, invalidEscapes: true }));
    r = attempt('salvage-closed', closed);
    if (r?.value !== undefined) return { ok: true, ...r, act: r.value };
  }
  const diagnostic = diagnoseJsonError(s, firstError || new Error('invalid JSON'));
  return {
    ok: false,
    kind: diagnostic.kind === 'syntax' ? 'syntax' : diagnostic.kind,
    error: firstError?.message || 'invalid JSON',
    diagnostic,
  };
}

/**
 * Parse one ```action block's JSON text into a validated action.
 * Result: { ok:true, act, repair } | { ok:false, kind, error, diagnostic }
 */
export function parseActionJson(raw, opts = {}) {
  const r = parseWithRepairs(raw, validateAction, opts);
  if (!r.ok) return r;
  return { ok: true, act: r.act, repair: r.label, value: r.value };
}

/**
 * Parse provider-native tool-call `arguments` (a JSON string assembled
 * from streaming deltas). NEVER silently degrades to {} on failure —
 * callers must recover/regenerate instead of executing empty args.
 * Bracket-closing is not applied here: a truncated native call is
 * regenerated, not guessed.
 */
export function parseNativeToolArguments(raw) {
  if (raw && typeof raw === 'object' && !Array.isArray(raw)) {
    return { ok: true, args: raw, repair: 'strict' };
  }
  if (raw === undefined || raw === null || raw === '') {
    return { ok: true, args: {}, repair: 'strict' };
  }
  const r = parseWithRepairs(raw, validatePlainObject, { allowClose: false });
  if (!r.ok) return { ok: false, kind: r.kind, error: r.error, diagnostic: r.diagnostic };
  return { ok: true, args: r.value, repair: r.label };
}

/**
 * Parse every ```action match in a reply. Valid actions are returned
 * in order; malformed blocks are isolated as classified failures so
 * the caller can recover the batch without losing or duplicating
 * any tool execution.
 */
export function parseActionMatches(matches) {
  const acts = [];
  const failures = [];
  (matches || []).forEach((match, index) => {
    const raw = match?.[1] ?? match?.raw ?? String(match ?? '');
    const r = parseActionJson(raw);
    if (r.ok) acts.push(r.act);
    else failures.push({ index, kind: r.kind, error: r.error, diagnostic: r.diagnostic });
  });
  return { acts, failures };
}

/**
 * Compatibility salvage for truncated/open-fence action text:
 * repairs string syntax and closes genuinely unclosed structures.
 * Returns a validated action or null. Never executes anything.
 */
export function salvageActionJson(text) {
  let s = String(text || '').trim();
  s = s.replace(/```[\s\S]*$/, '').trim();
  const start = s.indexOf('{');
  if (start < 0) return null;
  s = s.slice(start);
  const r = parseActionJson(s, { allowClose: true });
  return r.ok ? r.act : null;
}
