import { inflateSync } from 'node:zlib';

const ICON_LIMIT = 96 * 1024;
const ICON_CACHE = new Map();

function htmlText(value) {
  return String(value || '')
    .replace(/<[^>]*>/g, ' ')
    .replace(/&amp;/gi, '&').replace(/&quot;/gi, '"').replace(/&#39;|&apos;/gi, "'")
    .replace(/&lt;/gi, '<').replace(/&gt;/gi, '>').replace(/&nbsp;/gi, ' ')
    .replace(/&#(\d+);/g, (_, n) => String.fromCodePoint(Number(n)))
    .replace(/&#x([0-9a-f]+);/gi, (_, n) => String.fromCodePoint(parseInt(n, 16)))
    .replace(/[\u0000-\u001f\u007f]/g, ' ').replace(/\s+/g, ' ').trim();
}

function resultUrl(raw) {
  try {
    let url = new URL(raw.startsWith('//') ? `https:${raw}` : raw, 'https://html.duckduckgo.com');
    if (url.hostname.endsWith('duckduckgo.com') && url.pathname.includes('/l/')) {
      const wrapped = url.searchParams.get('uddg');
      if (wrapped) url = new URL(wrapped);
    }
    return ['http:', 'https:'].includes(url.protocol) ? url.href : '';
  } catch { return ''; }
}

export function siteFaviconUrl(pageUrl) {
  try {
    const host = new URL(pageUrl).hostname.toLowerCase().replace(/^www\./, '');
    if (!host || host === 'localhost' || !host.includes('.') || /^(?:\d{1,3}\.){3}\d{1,3}$/.test(host)) return '';
    return `https://www.google.com/s2/favicons?domain=${encodeURIComponent(host)}&sz=96`;
  } catch { return ''; }
}

export function parseDuckDuckGoResults(html, limit = 5) {
  const links = [...String(html || '').matchAll(/<a\b(?=[^>]*\bclass\s*=\s*["'][^"']*\bresult__a\b[^"']*["'])[^>]*\bhref\s*=\s*["']([^"']+)["'][^>]*>([\s\S]*?)<\/a>/gi)];
  const snippets = [...String(html || '').matchAll(/<a\b(?=[^>]*\bclass\s*=\s*["'][^"']*\bresult__snippet\b[^"']*["'])[^>]*>([\s\S]*?)<\/a>/gi)];
  const items = [];
  for (let i = 0; i < links.length && items.length < Math.min(10, Math.max(1, limit)); i++) {
    const url = resultUrl(links[i][1]);
    const title = htmlText(links[i][2]);
    if (!url || !title) continue;
    let host = '';
    try { host = new URL(url).hostname.replace(/^www\./i, ''); } catch {}
    items.push({ title, url, host, snippet: htmlText(snippets[i]?.[1] || ''), icon: siteFaviconUrl(url) });
  }
  return items;
}

function paeth(a, b, c) {
  const p = a + b - c;
  const pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
  return pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
}

function decodePng(buffer) {
  if (!Buffer.isBuffer(buffer) || buffer.length < 33 || buffer.subarray(0, 8).toString('hex') !== '89504e470d0a1a0a') return null;
  let width = 0, height = 0, depth = 0, colorType = 0, interlace = 0;
  const imageParts = [], palette = [], transparency = [];
  for (let offset = 8; offset + 12 <= buffer.length;) {
    const size = buffer.readUInt32BE(offset);
    if (size > ICON_LIMIT || offset + 12 + size > buffer.length) return null;
    const type = buffer.toString('ascii', offset + 4, offset + 8);
    const data = buffer.subarray(offset + 8, offset + 8 + size);
    if (type === 'IHDR') {
      width = data.readUInt32BE(0); height = data.readUInt32BE(4); depth = data[8]; colorType = data[9]; interlace = data[12];
    } else if (type === 'IDAT') imageParts.push(data);
    else if (type === 'PLTE') for (let i = 0; i + 2 < data.length; i += 3) palette.push([data[i], data[i + 1], data[i + 2]]);
    else if (type === 'tRNS') transparency.push(...data);
    offset += 12 + size;
    if (type === 'IEND') break;
  }
  const channels = ({ 0: 1, 2: 3, 3: 1, 4: 2, 6: 4 })[colorType];
  if (!width || !height || width > 256 || height > 256 || depth !== 8 || interlace !== 0 || !channels || !imageParts.length) return null;
  const rowBytes = width * channels;
  let raw;
  try { raw = inflateSync(Buffer.concat(imageParts), { maxOutputLength: (rowBytes + 1) * height + 1 }); } catch { return null; }
  if (raw.length < (rowBytes + 1) * height) return null;
  const pixels = Buffer.alloc(rowBytes * height);
  let sourceAt = 0;
  for (let y = 0; y < height; y++) {
    const filter = raw[sourceAt++], rowAt = y * rowBytes;
    for (let x = 0; x < rowBytes; x++) {
      const value = raw[sourceAt++], left = x >= channels ? pixels[rowAt + x - channels] : 0;
      const above = y ? pixels[rowAt - rowBytes + x] : 0;
      const upperLeft = y && x >= channels ? pixels[rowAt - rowBytes + x - channels] : 0;
      const predict = filter === 0 ? 0 : filter === 1 ? left : filter === 2 ? above : filter === 3 ? Math.floor((left + above) / 2) : filter === 4 ? paeth(left, above, upperLeft) : NaN;
      if (!Number.isFinite(predict)) return null;
      pixels[rowAt + x] = (value + predict) & 255;
    }
  }
  const rgba = (x, y) => {
    const at = (y * width + x) * channels;
    if (colorType === 6) return [pixels[at], pixels[at + 1], pixels[at + 2], pixels[at + 3]];
    if (colorType === 2) return [pixels[at], pixels[at + 1], pixels[at + 2], 255];
    if (colorType === 0) return [pixels[at], pixels[at], pixels[at], 255];
    if (colorType === 4) return [pixels[at], pixels[at], pixels[at], pixels[at + 1]];
    const color = palette[pixels[at]];
    return color ? [...color, transparency[pixels[at]] ?? 255] : [22, 22, 22, 255];
  };
  return { width, height, rgba };
}

function iconRows(decoded, size = 8) {
  if (!decoded) return null;
  const bg = [22, 22, 22];
  const grid = Array.from({ length: size }, (_, y) => Array.from({ length: size }, (_, x) => {
    const [r, g, b, a] = decoded.rgba(Math.min(decoded.width - 1, Math.floor(x * decoded.width / size)), Math.min(decoded.height - 1, Math.floor(y * decoded.height / size)));
    const alpha = a / 255;
    return [0, 1, 2].map((_, i) => Math.round(([r, g, b][i] * alpha) + bg[i] * (1 - alpha)));
  }));
  const reset = '\x1b[0m';
  return Array.from({ length: Math.ceil(size / 2) }, (_, row) => {
    let line = '';
    for (let x = 0; x < size; x++) {
      const top = grid[row * 2][x], bottom = grid[row * 2 + 1]?.[x] || bg;
      line += `\x1b[38;2;${top.join(';')}m\x1b[48;2;${bottom.join(';')}m▀`;
    }
    return `${line}${reset}`;
  });
}

async function fetchIcon(url) {
  if (!url) return null;
  if (ICON_CACHE.has(url)) return ICON_CACHE.get(url);
  let rows = null;
  try {
    const response = await fetch(url, { signal: AbortSignal.timeout(2500), headers: { 'user-agent': 'Nova-Powers/1.0' } });
    const length = Number(response.headers.get('content-length') || 0);
    if (response.ok && (!length || length <= ICON_LIMIT)) {
      const bytes = Buffer.from(await response.arrayBuffer());
      if (bytes.length <= ICON_LIMIT) rows = iconRows(decodePng(bytes));
    }
  } catch {}
  if (ICON_CACHE.size >= 100) ICON_CACHE.delete(ICON_CACHE.keys().next().value);
  ICON_CACHE.set(url, rows);
  return rows;
}

function badgeFor(host) {
  const label = (String(host || '?').replace(/^www\./i, '').split('.')[0] || '?').slice(0, 2).toUpperCase();
  let hash = 0;
  for (const char of String(host || '?')) hash = (hash * 31 + char.charCodeAt(0)) >>> 0;
  const color = [60 + (hash & 95), 60 + ((hash >> 8) & 95), 60 + ((hash >> 16) & 95)];
  return `\x1b[1;38;2;255;255;255;48;2;${color.join(';')}m ${label.padEnd(2, ' ')} \x1b[0m`;
}

export async function renderSearchItems(items) {
  if (!Array.isArray(items) || !items.length) return '';
  const cards = await Promise.all(items.slice(0, 5).map(async item => ({ item, rows: await fetchIcon(item.icon) })));
  const clean = value => String(value || '').replace(/[\u0000-\u001f\u007f\x1b]/g, ' ').replace(/\s+/g, ' ').trim();
  const out = ['Search results'];
  for (const { item, rows } of cards) {
    const title = clean(item.title) || '(untitled result)';
    const host = clean(item.host || (() => { try { return new URL(item.url).hostname; } catch { return ''; } })());
    const iconLines = rows || [badgeFor(host)];
    out.push(`  ${iconLines[0]}  ${title}`);
    for (let i = 1; i < iconLines.length; i++) out.push(`  ${iconLines[i]}  ${i === 1 ? clean(item.url) : ''}`);
    if (item.snippet) out.push(`     ${clean(item.snippet).slice(0, 220)}`);
  }
  return out.join('\n');
}
