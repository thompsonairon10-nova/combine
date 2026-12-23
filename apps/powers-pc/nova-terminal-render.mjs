/**
 * Terminal popup rendering helpers (deterministic, pure).
 *
 * Popup pickers repaint by moving the cursor up over the previous
 * frame and rewriting it. That math is only exact when every logical
 * line occupies exactly ONE physical terminal row. A line whose
 * visible width exceeds the terminal width wraps to two rows, the
 * cursor-up count falls short, and each repaint leaves ghost copies
 * of the previous frame behind (the stacked-headers bug).
 *
 * These helpers make the invariant enforceable: measure visible width
 * ignoring ANSI escapes, truncate to the terminal width preserving
 * escape sequences, and count physical rows the way the terminal does.
 */

const ANSI_RE = /\x1b\[[0-9;?]*[A-Za-z@~]/g;

/** Visible character count of a string, ignoring ANSI escape sequences. */
export function visibleWidth(s) {
  return String(s ?? '').replace(ANSI_RE, '').length;
}

/**
 * Truncate a (possibly ANSI-colored) line to at most `maxVisible`
 * visible characters. ANSI escape sequences are copied verbatim and
 * never counted; when truncation happens a reset is appended so color
 * cannot bleed into following output. A trailing ellipsis marks the cut.
 */
export function fitLine(s, maxVisible) {
  const str = String(s ?? '');
  const max = Math.max(1, Math.floor(maxVisible || 0));
  if (visibleWidth(str) <= max) return str;
  let out = '';
  let visible = 0;
  let i = 0;
  let sawAnsi = false;
  while (i < str.length && visible < max - 1) {
    const esc = str.startsWith('\x1b[', i) ? str.slice(i).match(/^\x1b\[[0-9;?]*[A-Za-z@~]/) : null;
    if (esc) { out += esc[0]; sawAnsi = true; i += esc[0].length; continue; }
    out += str[i];
    visible++;
    i++;
  }
  out += '…';
  if (sawAnsi) out += '\x1b[0m';
  return out;
}

/**
 * Physical terminal rows occupied by lines at the given column width.
 * An empty line still occupies one row (the cursor sits on it).
 */
export function physicalRows(lines, cols) {
  const width = Math.max(1, Math.floor(cols || 80));
  let rows = 0;
  for (const line of lines || []) {
    rows += Math.max(1, Math.ceil(visibleWidth(line) / width));
  }
  return rows;
}

/** Terminal column count with a sane floor (0/undefined in pipes). */
export function terminalCols(fallback = 80) {
  const c = Number(process.stdout?.columns || 0);
  return Number.isFinite(c) && c >= 20 ? c : fallback;
}
