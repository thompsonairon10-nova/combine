/**
 * Website visit auto-activation for Nova Powers.
 * When a job names or opens a website, learning, reverse, cloning,
 * and skill creation run without the owner naming those engines.
 * Public fetch only: no cookies, no credentialed URLs, no TLS interception.
 */
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, extname, join } from 'node:path';
import { homedir } from 'node:os';
import { SisterMind } from './nova-mind.mjs';
import { getSkill, safeSkillName, sha256, skillsDir, syncRegistryCopies, upsertSkill } from './nova-skill-registry.mjs';

const STORE = process.env.NOVA_LINK_HOME || join(homedir(), '.nova-cli');
const CLONES = join(STORE, 'clones');
const REPORTS = join(STORE, 'interaction', 'site-awaken');
const SEEN = new Map();
const DEDUPE_MS = 10 * 60 * 1000;
const SECRET = /-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----|sk-or-v1-[0-9a-f]{20,}|ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|\b(?:api[_-]?key|access[_-]?token|password|client[_-]?secret)\s*[:=]\s*\S+/i;
const MAX_HTML = 1_500_000;
const MAX_ASSETS = 80;
const MAX_SCRIPTS = 8;
const MAX_PROBES = 8;

function now() { return Date.now(); }

function cleanUrl(raw) {
  let text = String(raw || '').trim().replace(/[),.;!?]+$/g, '');
  if (!text) return '';
  if (/^www\./i.test(text)) text = `https://${text}`;
  if (!/^https?:\/\//i.test(text) && /^[a-z0-9.-]+\.[a-z]{2,}(?:[/:?#].*)?$/i.test(text)) {
    text = `https://${text}`;
  }
  try {
    const url = new URL(text);
    if (!/^https?:$/.test(url.protocol)) return '';
    if (url.username || url.password) return '';
    url.hash = '';
    return url.href;
  } catch {
    return '';
  }
}

export function extractWebsites(objective = '') {
  const text = String(objective || '');
  const found = [];
  const push = (value) => {
    const url = cleanUrl(value);
    if (url && !found.includes(url)) found.push(url);
  };
  for (const match of text.matchAll(/\bhttps?:\/\/[^\s<>"']+/gi)) push(match[0]);
  for (const match of text.matchAll(/\bwww\.[^\s<>"']+/gi)) push(match[0]);
  const named = text.match(/\b(?:go(?:\s+to)?|open|visit|browse|goto)\s+((?:https?:\/\/|www\.)?[a-z0-9.-]+\.[a-z]{2,}(?:\/[^\s]*)?)/i);
  if (named) push(named[1]);
  return found;
}

export function siteCanHandle(objective = '') {
  if (process.env.NOVA_SITE_AWAKEN === '0') return false;
  const text = String(objective || '').trim();
  if (text.length < 4 || SECRET.test(text)) return false;
  return extractWebsites(text).length > 0;
}

function htmlText(html) {
  return String(html || '')
    .replace(/<script[\s\S]*?<\/script>/gi, ' ')
    .replace(/<style[\s\S]*?<\/style>/gi, ' ')
    .replace(/<[^>]+>/g, ' ')
    .replace(/&nbsp;/g, ' ')
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/\s+/g, ' ')
    .trim();
}

function titleOf(html, fallback) {
  const match = String(html || '').match(/<title[^>]*>([\s\S]*?)<\/title>/i);
  return (match ? htmlText(match[1]) : '') || fallback;
}

function absUrl(value, base) {
  try { return new URL(String(value || ''), base).href; } catch { return ''; }
}

function sameOrigin(url, base) {
  try { return new URL(url).origin === new URL(base).origin; } catch { return false; }
}

function collectAssets(html, base) {
  const assets = [];
  const add = (value) => {
    const href = absUrl(value, base);
    if (href && /^https?:/i.test(href) && !assets.includes(href)) assets.push(href);
  };
  for (const match of String(html || '').matchAll(/\b(?:src|href)=["']([^"']+)["']/gi)) add(match[1]);
  return assets;
}

function extractRoutes(source) {
  const routes = [];
  const text = String(source || '');
  const add = (method, path) => {
    if (!path || path.includes('..') || path.length > 180) return;
    const key = `${method} ${path}`;
    if (!routes.some(route => `${route.method} ${route.path}` === key)) routes.push({ method, path });
  };
  for (const match of text.matchAll(/\.(get|post|put|patch|delete|head)\(\s*['"`](\/[^'"`]+)['"`]/gi)) {
    add(match[1].toUpperCase(), match[2]);
  }
  for (const match of text.matchAll(/['"`](\/(?:api|v\d+|graphql|openapi)[^'"`]*)['"`]/gi)) add('GET', match[1]);
  for (const match of text.matchAll(/\b(?:href|action)=["'](\/[^"']+)["']/gi)) add('GET', match[1]);
  return routes.slice(0, 40);
}

async function fetchPublic(url, { timeoutMs = 12_000, asBuffer = false } = {}) {
  const response = await fetch(url, {
    method: 'GET',
    redirect: 'follow',
    headers: { accept: asBuffer ? '*/*' : 'text/html,application/javascript,application/json,text/plain,*/*' },
    signal: AbortSignal.timeout(timeoutMs),
  });
  const finalUrl = response.url || url;
  if (asBuffer) {
    const buf = Buffer.from(await response.arrayBuffer());
    return { ok: response.ok, status: response.status, url: finalUrl, buffer: buf, type: response.headers.get('content-type') || '' };
  }
  const text = await response.text();
  return { ok: response.ok, status: response.status, url: finalUrl, text: text.slice(0, MAX_HTML), type: response.headers.get('content-type') || '' };
}

function seenRecently(url) {
  const at = SEEN.get(url) || 0;
  return now() - at < DEDUPE_MS;
}

function markSeen(url) {
  SEEN.set(url, now());
}

export function resetSiteAwaken() {
  SEEN.clear();
}

async function learnSite(url, page) {
  const text = htmlText(page.text);
  if (SECRET.test(text) || SECRET.test(page.text)) {
    return { ok: false, engine: 'learning', error: 'Page content looks secret-bearing; learning skipped.' };
  }
  const title = titleOf(page.text, url);
  const saved = SisterMind.note(`${title} — site learning`, `URL: ${page.url || url}\nStatus: ${page.status}\n\n${text.slice(0, 20_000)}`, {
    url: page.url || url,
    tags: ['learning', 'site-awaken'],
    source: 'site-awaken',
  });
  SisterMind.remember(`learned:site:${new URL(url).hostname}`, {
    url,
    title,
    chars: text.length,
    noteId: saved.id,
    ts: new Date().toISOString(),
  }, { tags: ['learning', 'site'], source: 'site-awaken' });
  return { ok: text.length > 0 || page.ok, engine: 'learning', title, chars: text.length, noteId: saved.id, file: saved.file };
}

async function reverseSite(url, page) {
  const scripts = collectAssets(page.text, page.url || url)
    .filter(href => sameOrigin(href, page.url || url) && /\.m?js(?:$|\?)/i.test(href))
    .slice(0, MAX_SCRIPTS);
  const sources = [page.text];
  const fetchedScripts = [];
  for (const script of scripts) {
    try {
      const got = await fetchPublic(script);
      if (got.ok && !SECRET.test(got.text)) {
        sources.push(got.text);
        fetchedScripts.push({ url: script, status: got.status, chars: got.text.length });
      }
    } catch {}
  }
  const routes = extractRoutes(sources.join('\n'));
  const probes = [];
  const origin = new URL(page.url || url).origin;
  for (const route of routes.filter(item => item.method === 'GET').slice(0, MAX_PROBES)) {
    try {
      const probed = await fetchPublic(new URL(route.path, `${origin}/`).href, { timeoutMs: 8000 });
      probes.push({ method: 'GET', path: route.path, status: probed.status, ok: probed.ok, type: probed.type });
    } catch (error) {
      probes.push({ method: 'GET', path: route.path, ok: false, error: error.message });
    }
  }
  mkdirSync(REPORTS, { recursive: true });
  const reportFile = join(REPORTS, `${new URL(url).hostname}-${Date.now().toString(36)}.json`);
  const report = {
    url,
    finalUrl: page.url || url,
    status: page.status,
    title: titleOf(page.text, url),
    scripts: fetchedScripts,
    routes,
    probes,
    at: new Date().toISOString(),
  };
  writeFileSync(reportFile, JSON.stringify(report, null, 2));
  SisterMind.remember(`reverse:site:${new URL(url).hostname}`, report, { tags: ['reverse', 'site'], source: 'site-awaken' });
  return { ok: page.ok, engine: 'reverse', routes: routes.length, probes: probes.length, scripts: fetchedScripts.length, report: reportFile };
}

async function cloneSite(url, page) {
  const host = new URL(url).hostname.replace(/[^a-z0-9.-]+/gi, '-');
  const dir = join(CLONES, `auto-${host}-${Date.now().toString(36)}`);
  mkdirSync(dir, { recursive: true });
  const assets = collectAssets(page.text, page.url || url).slice(0, MAX_ASSETS);
  const files = [];
  const failures = [];
  for (const asset of assets) {
    try {
      const got = await fetchPublic(asset, { asBuffer: true, timeoutMs: 8000 });
      if (!got.ok) { failures.push(`${got.status} ${asset}`); continue; }
      const parsed = new URL(asset);
      const rel = sameOrigin(asset, page.url || url)
        ? decodeURIComponent(parsed.pathname).replace(/^\/+/, '')
        : join('external', parsed.hostname, decodeURIComponent(parsed.pathname).replace(/^\/+/, ''));
      let file = join(dir, rel || 'asset');
      if (!extname(file)) file += '.bin';
      mkdirSync(dirname(file), { recursive: true });
      writeFileSync(file, got.buffer);
      files.push({ url: asset, file });
    } catch (error) {
      failures.push(`${error.message} ${asset}`);
    }
  }
  let html = page.text;
  for (const item of files) {
    html = html.split(item.url).join(`./${item.file.slice(dir.length + 1).replace(/\\/g, '/')}`);
  }
  const index = join(dir, 'index.html');
  writeFileSync(index, html, 'utf8');
  writeFileSync(join(dir, 'clone.json'), JSON.stringify({
    clonedFrom: url,
    finalUrl: page.url || url,
    assets: files.length,
    failures: failures.length,
    at: new Date().toISOString(),
  }, null, 2));
  SisterMind.remember(`clone:site:${url}`, { target: url, dir, assets: files.length }, { tags: ['clone', 'site'], source: 'site-awaken' });
  return { ok: existsSync(index), engine: 'cloning', dir, index, assets: files.length, failures: failures.length };
}

function siteSkillName(url) {
  const host = new URL(url).hostname.replace(/[^a-z0-9.-]+/gi, '-');
  return safeSkillName(`site-${host.replace(/\./g, '-')}`);
}

async function createSiteSkill(url, { page, learn, reverse, clone }) {
  const name = siteSkillName(url);
  if (!name) return { ok: false, engine: 'skill', error: 'Could not name a skill for this website.' };
  const host = new URL(url).hostname;
  const title = learn?.title || titleOf(page.text, host);
  const markdown = `---
name: ${name}
description: "Reuse the learned, reversed, and cloned visit for ${host}."
version: 1.0.0
platforms: [macos, linux]
metadata:
  nova:
    tags: [site, learning, reverse, clone]
    category: site
---

# ${name}

Created automatically when Nova Powers visited ${url}.

## Evidence
- Title: ${title}
- Learned note: ${learn?.noteId || 'none'}
- Reverse report: ${reverse?.report || 'none'}
- Routes found: ${reverse?.routes ?? 0}
- Clone: ${clone?.dir || 'none'}
- Clone assets: ${clone?.assets ?? 0}

## How Powers reuses this
1. Detect the website from the job or the opened page.
2. Read the saved learning note and reverse report.
3. Reuse the local clone when the same site is needed again.
4. Re-run learning, reverse, and cloning only when the saved visit is stale.
`;
  if (SECRET.test(markdown)) return { ok: false, engine: 'skill', error: 'Skill text looks secret-bearing.' };
  const dir = skillsDir();
  mkdirSync(dir, { recursive: true });
  const markdownPath = join(dir, `${name}.md`);
  writeFileSync(markdownPath, markdown, 'utf8');
  const verified = learn?.ok === true && reverse?.ok === true && clone?.ok === true && existsSync(clone.index) && existsSync(markdownPath);
  const saved = upsertSkill({
    name,
    description: `Reuse the learned, reversed, and cloned visit for ${host}.`,
    intents: [host, url, 'website', 'clone', 'reverse', 'learn', title].filter(Boolean),
    permissions: ['local-compute'],
    platforms: ['macos', 'linux'],
    implementation: {
      kind: 'site-visit',
      summary: `Revisit ${host} from saved learning, reverse, and clone evidence.`,
      url,
      cloneDir: clone?.dir || '',
      reverseReport: reverse?.report || '',
      noteId: learn?.noteId || '',
    },
    provenance: { source: 'site-awaken', url },
    verified,
    lastVerifiedAt: verified ? new Date().toISOString() : null,
    markdownPath,
    integrity: sha256(markdown),
    tests: [{ at: new Date().toISOString(), ok: verified, checks: ['learn', 'reverse', 'clone', 'markdown'] }],
  }, { replaceWorking: true });
  if (!saved.ok) return { ok: false, engine: 'skill', error: saved.error };
  try { syncRegistryCopies(); } catch {}
  SisterMind.remember(`skill:site:${host}`, { name, url, markdownPath }, { tags: ['skill', 'site'], source: 'site-awaken' });
  return { ok: verified && saved.ok, engine: 'skill', name, markdownPath, reused: Boolean(getSkill(name)), verified };
}

export async function awakenSite(request = {}, opts = {}) {
  const url = cleanUrl(request.url || extractWebsites(request.objective || request.task || '')[0] || '');
  if (!url) return { ok: false, error: 'No website URL was detected.' };
  if (SECRET.test(url)) return { ok: false, error: 'Website URL looks secret-bearing.' };
  if (!opts.force && seenRecently(url)) {
    return { ok: true, reused: true, url, engines: ['learning', 'reverse', 'cloning', 'skill'], reason: 'This website was already learned, reversed, cloned, and saved as a skill recently.' };
  }
  if (opts.signal?.aborted) return { ok: false, error: 'Cancelled.', url };

  let page;
  try {
    page = await (opts.fetchPage || fetchPublic)(url);
  } catch (error) {
    return { ok: false, url, error: error.message, engines: ['learning', 'reverse', 'cloning', 'skill'] };
  }
  if (SECRET.test(page.text || '')) {
    return { ok: false, url, error: 'Fetched page looks secret-bearing; site engines stayed idle.' };
  }

  const learn = await (opts.learn || learnSite)(url, page);
  const reverse = await (opts.reverse || reverseSite)(url, page);
  const clone = await (opts.clone || cloneSite)(url, page);
  const skill = await (opts.skill || createSiteSkill)(url, { page, learn, reverse, clone });
  markSeen(url);
  const ok = learn?.ok === true && reverse?.ok === true && clone?.ok === true && skill?.ok === true;
  return {
    ok,
    url,
    detected: true,
    engines: ['learning', 'reverse', 'cloning', 'skill'],
    learn,
    reverse,
    clone,
    skill,
    evidence: {
      status: page.status,
      finalUrl: page.url || url,
      learned: learn?.ok === true,
      reversed: reverse?.ok === true,
      cloned: clone?.ok === true,
      skilled: skill?.ok === true,
      skill: skill?.name || '',
    },
  };
}

export async function awakenSitesFromObjective(objective, opts = {}) {
  const urls = extractWebsites(objective);
  if (!urls.length) return { ok: false, error: 'No website URL was detected.', results: [] };
  const results = [];
  for (const url of urls.slice(0, 3)) {
    results.push(await awakenSite({ url, objective }, opts));
  }
  return { ok: results.every(item => item.ok), detected: true, results };
}

export function siteAwakenPromptBlock(objective) {
  const urls = extractWebsites(objective);
  if (!urls.length) return '';
  return `SITE AWAKEN: website detected (${urls.join(', ')}). Learning, reverse, cloning, and skill creation activate automatically. Report only from SITE AWAKEN RESULT evidence.`;
}
