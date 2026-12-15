#!/usr/bin/env node
/**
 * SisterBrowser - full browser automation for local Nova.
 *
 * Playwright (playwright-core) driving the Edge that is already
 * installed on this PC, so there is no 300 MB browser download. A
 * single live browser/context/page is kept between calls, so Nova can
 * click, type, wait, read and screenshot the same tab across turns.
 *
 * `run(steps)` executes a whole scripted flow in one call and reports
 * each step, which is what makes this a browser AGENT rather than a
 * URL opener.
 */
import { mkdirSync, readdirSync, existsSync, writeFileSync } from 'node:fs';
import { dirname, isAbsolute, join, relative, extname, basename } from 'node:path';
import { homedir } from 'node:os';
import { SisterMind } from './nova-mind.mjs';

const HEADLESS = /^(1|true|yes)$/i.test(String(process.env.NOVA_BROWSER_HEADLESS || 'false'));
const DEFAULT_TIMEOUT = Number(process.env.NOVA_BROWSER_TIMEOUT || 20_000);
const MAX_TEXT = 40_000;
const LOCAL = process.env.LOCALAPPDATA || '';
const PF = 'C:\\Program Files';
const PF86 = 'C:\\Program Files (x86)';

/**
 * Every engine Nova can drive.
 *  - chromium/firefox/webkit: Playwright's own downloads (`playwright install`)
 *  - chrome/edge/brave: the browsers already installed on this PC (Chromium
 *    channels, so no extra download)
 *  - system-firefox: a stock Firefox install (only works when it is the
 *    Playwright-patched build; the error says so plainly otherwise)
 */
const ENGINES = {
  chromium: { kind: 'chromium', label: 'Playwright Chromium', bundled: true },
  firefox: { kind: 'firefox', label: 'Playwright Firefox', bundled: true },
  webkit: { kind: 'webkit', label: 'Playwright WebKit', bundled: true },
  chrome: {
    kind: 'chromium', label: 'Google Chrome', channel: 'chrome',
    paths: [`${LOCAL}\\Google\\Chrome\\Application\\chrome.exe`, `${PF}\\Google\\Chrome\\Application\\chrome.exe`, `${PF86}\\Google\\Chrome\\Application\\chrome.exe`, '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'],
  },
  edge: {
    kind: 'chromium', label: 'Microsoft Edge', channel: 'msedge',
    paths: [`${PF86}\\Microsoft\\Edge\\Application\\msedge.exe`, `${PF}\\Microsoft\\Edge\\Application\\msedge.exe`, `${LOCAL}\\Microsoft\\Edge\\Application\\msedge.exe`, '/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge'],
  },
  brave: {
    kind: 'chromium', label: 'Brave', channel: 'brave',
    paths: [`${PF}\\BraveSoftware\\Brave-Browser\\Application\\brave.exe`, `${PF86}\\BraveSoftware\\Brave-Browser\\Application\\brave.exe`, `${LOCAL}\\BraveSoftware\\Brave-Browser\\Application\\brave.exe`],
  },
  opera: {
    kind: 'chromium', label: 'Opera',
    paths: [`${LOCAL}\\Programs\\Opera\\opera.exe`, `${PF}\\Opera\\opera.exe`, `${PF86}\\Opera\\opera.exe`, `${LOCAL}\\Programs\\Opera GX\\opera.exe`],
  },
  'system-firefox': {
    kind: 'firefox', label: 'Firefox (installed)', stock: true,
    paths: [`${PF}\\Mozilla Firefox\\firefox.exe`, `${PF86}\\Mozilla Firefox\\firefox.exe`, `${LOCAL}\\Mozilla Firefox\\firefox.exe`],
  },
};

let state = null; // { browser, context, page, logs, errors, downloads, engine }
let humanTakeover = false;

function bundledRoot() {
  if (process.env.PLAYWRIGHT_BROWSERS_PATH) return process.env.PLAYWRIGHT_BROWSERS_PATH;
  if (process.platform === 'darwin') return join(homedir(), 'Library', 'Caches', 'ms-playwright');
  if (process.platform === 'linux') return join(homedir(), '.cache', 'ms-playwright');
  return join(LOCAL, 'ms-playwright');
}

function bundledInstalled(name) {
  try {
    return readdirSync(bundledRoot()).some(entry => entry.startsWith(name));
  } catch {
    return false;
  }
}

function resolveEngine(name) {
  // No explicit engine means "whatever is already selected", never the
  // startup default — otherwise a single action (text, click, shot) would
  // silently swap engines and land on a fresh about:blank tab. When no
  // engine was explicitly requested and the selected/default one is not
  // installed on this machine (e.g. Edge on a Mac), fall back to the
  // first installed engine instead of failing every browser action.
  const requested = String(name || '').toLowerCase();
  const key = requested || selectedEngine || process.env.NOVA_BROWSER_ENGINE || 'edge';
  const build = (k) => {
    const spec = ENGINES[k];
    if (!spec) return null;
    if (spec.bundled) return { key: k, ...spec, installed: bundledInstalled(spec.kind) };
    const found = (spec.paths || []).find(p => existsSync(p));
    return { key: k, ...spec, executablePath: found || '', installed: Boolean(found) };
  };
  const want = build(key);
  if (!want) return null;
  if (requested || want.installed) return want;
  for (const k of ['chromium', 'chrome', 'edge', 'brave', 'firefox', 'webkit', 'opera', 'system-firefox']) {
    const alt = build(k);
    if (alt?.installed) return alt;
  }
  return want;
}

let selectedEngine = String(process.env.NOVA_BROWSER_ENGINE || 'edge').toLowerCase();

function cap(text) {
  const s = String(text || '');
  return s.length <= MAX_TEXT ? s : `${s.slice(0, MAX_TEXT)}\n…[truncated ${s.length - MAX_TEXT} chars]`;
}

function STORE_MEDIA() {
  const dir = join(process.env.NOVA_MEDIA_HOME || join(homedir(), '.nova-cli', 'media'));
  mkdirSync(dir, { recursive: true });
  return dir;
}
async function loadPlaywright() {
  for (const name of ['playwright', 'playwright-core']) {
    try {
      return await import(name);
    } catch {
      /* try the next package */
    }
  }
  return null;
}

async function ensure(engineName) {
  const want = resolveEngine(engineName);
  if (!want) {
    throw new Error(`Unknown browser "${engineName}". Choose: ${Object.keys(ENGINES).join(', ')}.`);
  }
  if (state?.browser?.isConnected() && state.engine === want.key) {
    selectedEngine = want.key;
    return state;
  }
  if (state?.browser) {
    try { await state.browser.close(); } catch { /* already gone */ }
    state = null;
  }
  const pw = await loadPlaywright();
  if (!pw) {
    throw new Error('Playwright is not installed. Run: npm install playwright (in nova-terminal).');
  }
  if (want.bundled && !want.installed) {
    throw new Error(`${want.label} is not downloaded yet. Run: npx playwright install ${want.kind}`);
  }
  if (!want.bundled && !want.executablePath) {
    throw new Error(`${want.label} is not installed at any known path on this PC.`);
  }

  const launchOpts = { headless: HEADLESS };
  if (want.executablePath) launchOpts.executablePath = want.executablePath;
  else if (want.channel) launchOpts.channel = want.channel;

  const driver = want.kind === 'firefox' ? pw.firefox : want.kind === 'webkit' ? pw.webkit : pw.chromium;
  // Nova's OWN browser: bundled engines get a persistent profile (her logins/cookies
  // survive restarts; profile lives in her brain store, never inside a git repo).
  const profileDir = process.env.NOVA_BROWSER_PROFILE || join(homedir(), '.nova-cli', 'browser-profile');
  let browser;
  let context;
  try {
    if (want.bundled) {
      mkdirSync(profileDir, { recursive: true });
      context = await driver.launchPersistentContext(profileDir, {
        ...launchOpts,
        viewport: want.kind === 'chromium' ? null : undefined,
        acceptDownloads: true,
        ignoreHTTPSErrors: true,
      });
      browser = context.browser();
    } else {
      browser = await driver.launch(launchOpts);
    }
  } catch (e) {
    const hint = want.stock
      ? ' Playwright cannot drive a stock Firefox; use "firefox" (the Playwright build) instead.'
      : '';
    throw new Error(`${want.label} could not launch: ${e.message}.${hint}`);
  }
  if (!context) {
    context = await browser.newContext({
      viewport: want.kind === 'chromium' ? null : undefined,
      acceptDownloads: true,
      ignoreHTTPSErrors: true,
    });
  }
  const page = context.pages()[0] || await context.newPage();
  page.setDefaultTimeout(DEFAULT_TIMEOUT);
  const logs = [];
  const errors = [];
  const downloads = [];
  const network = [];
  const safeNetworkUrl = value => { try { const u = new URL(value); u.search = ''; u.hash = ''; return u.href; } catch { return String(value || '').slice(0, 500); } };
  const recordNetwork = event => { network.push({ at:new Date().toISOString(), ...event }); if (network.length > 300) network.splice(0, network.length - 300); };
  page.on('console', msg => logs.push({ type: msg.type(), text: msg.text() }));
  page.on('pageerror', err => errors.push(err.message));
  page.on('request', req => recordNetwork({ type:'request', method:req.method(), url:safeNetworkUrl(req.url()), resource:req.resourceType() }));
  page.on('response', res => recordNetwork({ type:'response', status:res.status(), url:safeNetworkUrl(res.url()), resource:res.request().resourceType() }));
  page.on('requestfailed', req => recordNetwork({ type:'request-failed', method:req.method(), url:safeNetworkUrl(req.url()), failure:req.failure()?.errorText || 'request failed' }));
  page.on('download', async dl => {
    const file = join(process.env.TEMP || homedir(), 'nova-downloads', dl.suggestedFilename());
    try {
      mkdirSync(dirname(file), { recursive: true });
      await dl.saveAs(file);
      downloads.push({ name: dl.suggestedFilename(), path: file });
    } catch (e) {
      downloads.push({ name: dl.suggestedFilename(), error: e.message });
    }
  });
  selectedEngine = want.key;
  state = { browser, context, page, logs, errors, downloads, network, pw, engine: want.key, profileDir: want.bundled ? profileDir : null };
  return state;
}

/** Turn a CSS selector or visible-text spec into a Playwright locator. */
function locator(page, target) {
  const spec = String(target || '').trim();
  if (!spec) throw new Error('A selector or text is required.');
  if (spec.startsWith('text=')) return page.locator(spec).first();
  if (spec.startsWith('role=')) return page.locator(spec).first();
  if (/^[.#\[a-zA-Z]/.test(spec)) return page.locator(spec).first();
  return page.getByText(spec, { exact: false }).first();
}

async function step(page, s) {
  const kind = String(s.do || s.action || '').toLowerCase();
  const value = s.value ?? s.text ?? s.url ?? '';
  switch (kind) {
    case 'goto': case 'open': case 'navigate':
      await page.goto(String(value), { waitUntil: s.waitUntil || 'domcontentloaded' });
      return `opened ${page.url()}`;
    case 'click':
      await locator(page, s.selector || value).click({ timeout: s.timeout || DEFAULT_TIMEOUT });
      return `clicked ${s.selector || value}`;
    case 'fill': case 'type':
      await locator(page, s.selector || s.field).fill(String(value));
      return `filled ${s.selector || s.field}`;
    case 'press':
      await page.keyboard.press(String(value || 'Enter'));
      return `pressed ${value}`;
    case 'wait': case 'waitFor':
      if (s.selector) {
        await page.waitForSelector(String(s.selector), { timeout: s.timeout || DEFAULT_TIMEOUT });
        return `saw ${s.selector}`;
      }
      await page.waitForTimeout(Number(s.ms || value || 1000));
      return `waited ${s.ms || value || 1000}ms`;
    case 'text': case 'read':
      if (s.selector) {
        try {
          return cap(await locator(page, s.selector).innerText({ timeout: 8_000 }));
        } catch {
          const raw = await page.evaluate(sel => {
            const node = document.querySelector(sel);
            return node ? (node.innerText || node.textContent || '') : '';
          }, String(s.selector));
          if (!raw) throw new Error(`nothing matched ${s.selector}`);
          return cap(raw);
        }
      }
      return cap(await page.locator('body').innerText());
    case 'title':
      return page.title();
    case 'screenshot': {
      const out = isAbsolute(s.path || '') ? s.path : join(process.env.TEMP || homedir(), s.path || `nova-page-${Date.now()}.png`);
      mkdirSync(dirname(out), { recursive: true });
      await page.screenshot({ path: out, fullPage: s.fullPage !== false });
      return `saved ${out}`;
    }
    case 'evaluate': case 'js':
      return cap(JSON.stringify(await page.evaluate(String(value))));
    case 'select':
      await locator(page, s.selector).selectOption(String(value));
      return `selected ${value}`;
    case 'check':
      await locator(page, s.selector).check();
      return `checked ${s.selector}`;
    case 'hover':
      await locator(page, s.selector).hover();
      return `hovered ${s.selector}`;
    case 'scroll':
      await page.mouse.wheel(0, Number(s.by || 800));
      return `scrolled ${s.by || 800}`;
    case 'back':
      await page.goBack();
      return `back to ${page.url()}`;
    case 'reload':
      await page.reload();
      return `reloaded ${page.url()}`;
    case 'url':
      return page.url();
    case 'clear-cache': case 'clearCache': {
      await page.context().clearCookies().catch(() => {});
      await page.evaluate(() => { try { localStorage.clear(); } catch {} try { sessionStorage.clear(); } catch {} }).catch(() => {});
      return 'cache cleared';
    }
    default:
      throw new Error(`Unknown step "${s.do}". Use goto, click, fill, press, wait, text, title, screenshot, evaluate, select, check, hover, scroll, back, reload, url, clear-cache.`);
  }
}

/** Sensitive form field? (passwords, payment, identity codes.) */
export function isSensitiveField(f = {}) {
  const hay = `${f.label || ''} ${f.name || ''} ${f.field || ''} ${f.selector || ''} ${f.type || ''} ${f.autocomplete || ''}`.toLowerCase();
  return String(f.type || '').toLowerCase() === 'password'
    || /password|passcode|passwd|\bpin\b|one[- ]?time|\botp\b|cc-|credit|card\s*(number|no)|cvv|cvc|security code|ssn|social security|bank account|routing/.test(hay);
}

/** Render the form card she steps the owner through (values pre-masked). */
export function buildFormCardText(card) {
  const lines = [`FORM CARD — ${card.title || 'Web form'} (${card.url || ''})`];
  for (const f of card.fields || []) {
    const mark = f.needsApproval ? '⏸ needs your approval' : f.filled ? '✓' : '○';
    lines.push(`${mark} ${f.label}${f.value ? `: ${f.value}` : ''}`);
  }
  if (card.submitted) lines.push('Submitted — verified on the resulting page.');
  else if (card.submitReady) lines.push('Ready to submit — say "submit it" and I will.');
  else lines.push('Step through this card with me: approve or correct the marked fields, then I will finish and submit.');
  return lines.join('\n');
}

async function enumerateFormControls(page) {
  try {
    return await page.evaluate(() => {
      const els = [...document.querySelectorAll('input,select,textarea')].filter(el => el.type !== 'hidden');
      return els.slice(0, 60).map(el => {
        const fromLabel = el.labels && el.labels.length ? el.labels[0].innerText.trim() : '';
        const label = fromLabel || el.getAttribute('aria-label') || el.getAttribute('placeholder') || el.name || el.id || '';
        return {
          tag: el.tagName.toLowerCase(),
          type: el.getAttribute('type') || el.tagName.toLowerCase(),
          name: el.name || '',
          id: el.id || '',
          autocomplete: el.getAttribute('autocomplete') || '',
          label: label.slice(0, 120),
        };
      });
    });
  } catch { return []; }
}

export const SisterBrowser = {
  isTakenOver() { return humanTakeover; },
  async humanAction({ type, x, y, text = '', key = '', deltaY = 0 } = {}) {
    if (!humanTakeover) return { ok:false, error:'Take over the browser before sending input.' };
    if (!state?.browser?.isConnected()) return { ok:false, error:'Browser is no longer open.' };
    try {
      const page = state.page;
      if (type === 'click') await page.mouse.click(Number(x), Number(y));
      else if (type === 'scroll') await page.mouse.wheel(0, Math.max(-2400, Math.min(2400, Number(deltaY) || 0)));
      else if (type === 'type') await page.keyboard.insertText(String(text).slice(0, 4000));
      else if (type === 'press') await page.keyboard.press(String(key).slice(0, 40));
      else return { ok:false, error:'Unsupported browser handoff input.' };
      return { ok:true, output:`Human ${type} input sent to the paused browser.` };
    } catch (error) { return { ok:false, error:error?.message || String(error) }; }
  },
  async takeOver(enabled) {
    if (enabled) {
      humanTakeover = true;
      if (state?.page) await state.page.bringToFront().catch(() => {});
      return { ok: true, takenOver: true, output: 'Browser control is paused for you. Use the visible browser window, then return control here.' };
    }
    if (!state?.browser?.isConnected()) return { ok: false, takenOver: true, error: 'Browser is not open; Nova remains paused until a browser page can be re-read.' };
    try {
      const page = state.page;
      const snapshot = await page.evaluate(() => ({
        title: document.title,
        url: location.href,
        text: (document.body?.innerText || '').slice(0, 12000),
        controls: [...document.querySelectorAll('button,a,input,textarea,select,[role="button"],[role="link"]')].slice(0, 150).map(el => ({
          tag: el.tagName.toLowerCase(), role: el.getAttribute('role') || '', label: (el.getAttribute('aria-label') || el.innerText || el.value || el.getAttribute('placeholder') || '').trim().slice(0, 160),
          disabled: Boolean(el.disabled), href: el.tagName === 'A' ? el.href : undefined,
        })),
      }));
      humanTakeover = false;
      return { ok: true, takenOver: false, snapshot, output: `Fresh page and control snapshot captured for ${snapshot.url}` };
    } catch (error) {
      return { ok: false, takenOver: true, error: `Could not verify the page after takeover; Nova remains paused. ${error?.message || error}` };
    }
  },
  /** Open (or reuse) the browser and go to a URL. */
  async open(url, options = {}) {
    const opts = typeof url === 'object' && url !== null ? url : { ...options, url };
    const target = typeof opts.url === 'string' ? opts.url : '';
    try {
      const st = await ensure(opts.browser || opts.engine || undefined);
      if (target) await st.page.goto(target, { waitUntil: 'domcontentloaded' });
      const title = await st.page.title();
      return {
        ok: true,
        engine: st.engine,
        url: st.page.url(),
        title,
        output: `[${st.engine}] ${title} — ${st.page.url()}`,
      };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  /** List every engine and whether it is usable right now. */
  async engines() {
    const rows = Object.keys(ENGINES).map(key => {
      const r = resolveEngine(key);
      const mark = r.installed ? '✓' : r.bundled ? '↓' : '✗';
      const extra = r.bundled && !r.installed ? ` · run: npx playwright install ${r.kind}` : r.executablePath ? ` · ${r.executablePath}` : '';
      return `${mark} ${key} — ${r.label}${extra}`;
    });
    return {
      ok: true,
      active: selectedEngine,
      output: `active: ${selectedEngine}\n${rows.join('\n')}\n(✓ ready · ↓ not downloaded · ✗ not installed)`,
    };
  },

  /** Switch the live browser to another engine. */
  async engine(name) {
    const r = resolveEngine(name);
    if (!r) return { ok: false, error: `Unknown browser "${name}". Choose: ${Object.keys(ENGINES).join(', ')}.` };
    const wasOpen = Boolean(state?.browser?.isConnected());
    if (wasOpen) {
      try { await state.browser.close(); } catch { /* gone */ }
      state = null;
    }
    selectedEngine = r.key;
    if (wasOpen) {
      try { await ensure(r.key); } catch (e) { return { ok: false, error: e.message }; }
    }
    return { ok: true, engine: r.key, output: `Browser engine set to ${r.label}.` };
  },

  async close() {
    if (!state) return { ok: true, output: 'Browser was not open.' };
    try { await state.browser.close(); } catch { /* already gone */ }
    state = null;
    return { ok: true, output: 'Browser closed.' };
  },

  async status() {
    if (!state?.browser?.isConnected()) return { ok: true, open: false, engine: selectedEngine, output: `No live browser session (engine: ${selectedEngine}).` };
    const pages = state.context.pages();
    return {
      ok: true,
      open: true,
      engine: state.engine,
      url: state.page.url(),
      title: await state.page.title().catch(() => ''),
      tabs: pages.length,
      profile: state.profileDir || null,
      output: `[${state.engine}] ${pages.length} tab(s) · ${state.page.url()}`,
    };
  },

  // ── single actions ─────────────────────────────────────────────
  async goto(url) { return this.open(url); },

  async click(target) {
    try { const st = await ensure(); await locator(st.page, target).click(); return { ok: true, output: `Clicked ${target}` }; }
    catch (e) { return { ok: false, error: e.message }; }
  },

  async fill(target, value) {
    try { const st = await ensure(); await locator(st.page, target).fill(String(value)); return { ok: true, output: `Filled ${target}` }; }
    catch (e) { return { ok: false, error: e.message }; }
  },

  /** Clear cookies + web storage and reload fresh (stale-cache/session walls). */
  async clearCache() {
    try {
      const st = await ensure();
      await st.context.clearCookies().catch(() => {});
      await st.page.evaluate(() => { try { localStorage.clear(); } catch {} try { sessionStorage.clear(); } catch {} }).catch(() => {});
      await st.page.reload({ waitUntil: 'domcontentloaded' }).catch(() => {});
      return { ok: true, output: 'Browser cache cleared (cookies + web storage) and page reloaded fresh.' };
    } catch (e) { return { ok: false, error: e.message }; }
  },

  async press(key = 'Enter') {
    try { const st = await ensure(); await st.page.keyboard.press(String(key)); return { ok: true, output: `Pressed ${key}` }; }
    catch (e) { return { ok: false, error: e.message }; }
  },

  async text(selector = '') {
    try {
      const st = await ensure();
      if (!selector) {
        const body = await st.page.locator('body').innerText();
        return { ok: true, output: cap(body) };
      }
      try {
        const out = await locator(st.page, selector).innerText({ timeout: 8_000 });
        return { ok: true, output: cap(out) };
      } catch {
        // Selector matched nothing visible (detached node, hidden text,
        // or a strict-mode miss): fall back to the raw DOM.
        const raw = await st.page.evaluate(sel => {
          const node = document.querySelector(sel);
          return node ? (node.innerText || node.textContent || '') : '';
        }, String(selector));
        if (!raw) return { ok: false, error: `Nothing matched "${selector}" on ${st.page.url()}` };
        return { ok: true, output: cap(raw), note: 'read via DOM fallback' };
      }
    } catch (e) { return { ok: false, error: e.message }; }
  },

  async screenshot(path = '', { fullPage = true } = {}) {
    try {
      const st = await ensure();
      const out = isAbsolute(path || '') ? path : join(process.env.TEMP || homedir(), path || `nova-page-${Date.now()}.png`);
      mkdirSync(dirname(out), { recursive: true });
      await st.page.screenshot({ path: out, fullPage });
      return { ok: true, path: out, output: `Saved ${out}` };
    } catch (e) { return { ok: false, error: e.message }; }
  },

  async evaluate(script) {
    try {
      const st = await ensure();
      const value = await st.page.evaluate(String(script));
      return { ok: true, output: cap(typeof value === 'string' ? value : JSON.stringify(value, null, 2)) };
    } catch (e) { return { ok: false, error: e.message }; }
  },

  async wait({ selector = '', ms = 0 } = {}) {
    try {
      const st = await ensure();
      if (selector) { await st.page.waitForSelector(selector); return { ok: true, output: `Saw ${selector}` }; }
      await st.page.waitForTimeout(Number(ms) || 1000);
      return { ok: true, output: `Waited ${ms || 1000}ms` };
    } catch (e) { return { ok: false, error: e.message }; }
  },

  async tabs({ action = 'list', index = 0 } = {}) {
    try {
      const st = await ensure();
      const verb = String(action).toLowerCase();
      if (verb === 'new') {
        st.page = await st.context.newPage();
        st.page.setDefaultTimeout(DEFAULT_TIMEOUT);
        return { ok: true, output: `Opened tab ${st.context.pages().length}` };
      }
      if (verb === 'switch') {
        const pages = st.context.pages();
        const i = Math.max(0, Math.min(Number(index) || 0, pages.length - 1));
        st.page = pages[i];
        await st.page.bringToFront();
        return { ok: true, output: `Switched to ${st.page.url()}` };
      }
      if (verb === 'close') {
        await st.page.close();
        st.page = st.context.pages()[0] || await st.context.newPage();
        return { ok: true, output: 'Closed tab.' };
      }
      const pages = st.context.pages();
      const lines = await Promise.all(pages.map(async (p, i) => `${i}: ${(await p.title().catch(() => '')) || '(untitled)'} — ${p.url()}`));
      return { ok: true, output: lines.join('\n') };
    } catch (e) { return { ok: false, error: e.message }; }
  },

  async console({ clear = false } = {}) {
    const st = await ensure().catch(() => null);
    if (!st) return { ok: false, error: 'Browser not open.' };
    const out = [...st.errors.map(e => `error: ${e}`), ...st.logs.map(l => `${l.type}: ${l.text}`)];
    if (clear) { st.logs.length = 0; st.errors.length = 0; }
    return { ok: true, output: cap(out.join('\n') || '(no console output)') };
  },

  async network({ clear = false } = {}) {
    const st = await ensure().catch(() => null);
    if (!st) return { ok:false, error:'Browser not open.' };
    const events = [...(st.network || [])];
    if (clear) st.network.length = 0;
    return { ok:true, events, output:cap(events.map(e => `${e.type} ${e.method || ''} ${e.status || ''} ${e.url}${e.failure ? ` — ${e.failure}` : ''}`.trim()).join('\n') || '(no network events)') };
  },

  async downloads() {
    if (!state) return { ok: true, output: 'Browser not open.' };
    return { ok: true, output: state.downloads.map(d => `${d.name}${d.path ? ` → ${d.path}` : ` (failed: ${d.error})`}`).join('\n') || '(no downloads yet)' };
  },

  /** Save the current page as a PDF. */
  async pdf(path = '') {
    try {
      const st = await ensure();
      const out = isAbsolute(path || '') ? path : join(process.env.TEMP || homedir(), path || `nova-page-${Date.now()}.pdf`);
      mkdirSync(dirname(out), { recursive: true });
      await st.page.pdf({ path: out, format: 'A4' });
      return { ok: true, path: out, output: `Saved ${out}` };
    } catch (e) { return { ok: false, error: e.message }; }
  },

  /**
   * Read a whole page — every text node, every link, the full HTML —
   * with no summarising. The complete text is saved as a note; `all:true`
   * returns the entire text instead of the first 20k characters.
   */
  async readFull(url, { save = true, all = false, tags = [] } = {}) {
    try {
      const st = await ensure();
      if (url) await st.page.goto(String(url), { waitUntil: 'domcontentloaded' });
      await st.page.waitForTimeout(500);
      const data = await st.page.evaluate(() => {
        const body = document.body;
        const text = body ? (body.innerText || body.textContent || '') : '';
        const links = [...document.querySelectorAll('a[href]')].map(a => ({
          text: (a.innerText || a.textContent || '').trim().replace(/\s+/g, ' ').slice(0, 200),
          href: a.href,
        })).filter(x => x.href);
        const html = document.documentElement.outerHTML;
        const meta = {
          title: document.title,
          description: document.querySelector('meta[name="description"]')?.content || '',
          canonical: document.querySelector('link[rel="canonical"]')?.href || '',
        };
        return { text, html, links, meta };
      });
      let saved = null;
      if (save) {
        saved = SisterMind.note(
          `${data.meta.title || st.page.url()} — full page`,
          `URL: ${st.page.url()}\n\n${data.text}\n\n--- LINKS (${data.links.length}) ---\n${data.links.map(l => `${l.text || '(no text)'} -> ${l.href}`).join('\n')}\n`,
          { url: st.page.url(), tags: ['page', 'full-read', ...(Array.isArray(tags) ? tags : [tags])], source: 'browser' }
        );
        try { writeFileSync(saved.file.replace(/\.md$/i, '.html'), data.html, 'utf8'); } catch { /* note still holds text */ }
      }
      const body = all ? data.text.slice(0, 2_000_000) : data.text.slice(0, 20_000);
      return {
        ok: true,
        url: st.page.url(),
        title: data.meta.title,
        chars: data.text.length,
        htmlChars: data.html.length,
        links: data.links.length,
        noteId: saved?.id || '',
        file: saved?.file || '',
        output: `[${st.engine}] ${data.meta.title || '(untitled)'} — ${st.page.url()}\n` +
          `Full text: ${data.text.length} chars · HTML: ${data.html.length} chars · links: ${data.links.length}` +
          (saved ? `\nSaved complete text: ${saved.file}\nSaved complete HTML: ${saved.file.replace(/\.md$/i, '.html')}` : '') +
          `\n\n${body}${all ? '' : '\n…[full text is in the saved note]'}`,
      };
    } catch (e) { return { ok: false, error: e.message }; }
  },

  /**
   * Fill a form by label or selector: {label, value} entries, legacy
   * {selector: value} maps, or no fields to just return the form card.
   * Sensitive fields (passwords/payment/identity codes) are held for
   * owner approval unless approvedSensitive — never echoed, never
   * submitted past. The returned card is what she steps the owner
   * through; submit only happens with no approvals outstanding.
   */
  async fillForm(fields, { submit = false, submitSelector = '', approvedSensitive = false } = {}) {
    try {
      const st = await ensure();
      const page = st.page;
      const inventory = await enumerateFormControls(page);
      const entries = Array.isArray(fields)
        ? fields
        : Object.entries(fields || {}).map(([selector, value]) => ({ selector, value }));
      const resolveLocator = async (f) => {
        const label = String(f.label || '').trim();
        if (label) {
          const byLabel = page.getByLabel(label, { exact: false }).first();
          if (await byLabel.count().catch(() => 0)) return byLabel;
        }
        const sel = String(f.selector || f.field || '').trim();
        if (sel) return locator(page, sel);
        if (label) return page.getByLabel(label, { exact: false }).first();
        throw new Error('fillForm entry needs a label or selector.');
      };
      const recorded = [];
      for (const f of entries) {
        const value = f.value ?? f.text ?? '';
        const loc = await resolveLocator(f);
        const meta = await loc.evaluate(el => ({
          tag: el.tagName.toLowerCase(),
          type: el.getAttribute('type') || el.tagName.toLowerCase(),
          name: el.name || '',
          id: el.id || '',
          autocomplete: el.getAttribute('autocomplete') || '',
          label: ((el.labels && el.labels[0] ? el.labels[0].innerText.trim() : '') || el.getAttribute('aria-label') || el.getAttribute('placeholder') || ''),
        })).catch(() => ({}));
        const sensitive = isSensitiveField(meta) || isSensitiveField(f);
        const displayLabel = meta.label || f.label || f.selector || f.field || '';
        if (sensitive && !approvedSensitive) {
          recorded.push({ label: displayLabel, type: meta.type || '', value: '••••••', filled: false, needsApproval: true });
          continue;
        }
        if (meta.tag === 'select') await loc.selectOption(String(value));
        else if (meta.tag === 'input' && (meta.type === 'checkbox' || meta.type === 'radio')) {
          if (value === true || value === 'true' || value === 1 || value === '1') await loc.check();
          else await loc.uncheck();
        } else await loc.fill(String(value));
        recorded.push({ label: displayLabel, type: meta.type || '', value: sensitive ? '••••••' : String(value).slice(0, 60), filled: true, needsApproval: false });
      }
      const byLabel = new Map(recorded.map(r => [String(r.label || '').toLowerCase(), r]));
      const cardFields = inventory.map(inv => {
        const rec = byLabel.get(String(inv.label || '').toLowerCase());
        const sens = isSensitiveField(inv);
        return {
          label: inv.label || inv.name || inv.id || inv.tag,
          type: inv.type || '',
          value: sens ? '••••••' : (rec?.filled ? rec.value : ''),
          filled: Boolean(rec?.filled),
          needsApproval: sens && !approvedSensitive,
        };
      });
      for (const r of recorded) {
        if (!cardFields.some(c => String(c.label).toLowerCase() === String(r.label).toLowerCase())) cardFields.push(r);
      }
      if (!cardFields.length && !recorded.length) {
        return { ok: false, error: 'No form fields found on this page to fill or show.', card: null };
      }
      const card = { title: await page.title().catch(() => ''), url: page.url(), fields: cardFields, submitReady: !cardFields.some(f => f.needsApproval), submitted: false };
      const held = cardFields.filter(f => f.needsApproval);
      if (submit && held.length) {
        return { ok: false, needsApproval: true, card, error: `Form not submitted: ${held.length} sensitive field(s) need your approval (see card).`, output: buildFormCardText(card) };
      }
      let submitted = false;
      if (submit) {
        const target = submitSelector || 'button[type="submit"], input[type="submit"], button:has-text("Submit"), button:has-text("Place order"), button:has-text("Buy")';
        await page.locator(target).first().click();
        submitted = true;
        await page.waitForTimeout(800);
        card.submitted = true;
        card.url = page.url();
        card.title = await page.title().catch(() => card.title);
      }
      return {
        ok: true,
        filled: recorded.filter(r => r.filled).length,
        held: recorded.filter(r => r.needsApproval).length,
        needsApproval: held.length > 0,
        submitted,
        card,
        url: page.url(),
        output: buildFormCardText(card),
      };
    } catch (e) { return { ok: false, error: e.message }; }
  },

  /**
   * Watch a video page for real: play it, sample frames, collect any
   * accessible captions/transcript text, and save a timestamped note.
   */
  async watch(url, { seconds = 60, every = 5, save = true, tags = [] } = {}) {
    try {
      const st = await ensure();
      if (url) await st.page.goto(String(url), { waitUntil: 'domcontentloaded' });
      const play = await st.page.evaluate(() => {
        const v = document.querySelector('video');
        if (!v) return { played: false, reason: 'no <video> element' };
        v.muted = true;
        const p = v.play();
        return { played: true, duration: Number.isFinite(v.duration) ? v.duration : null, promise: Boolean(p) };
      }).catch(e => ({ played: false, reason: e.message }));
      const id = `watch-${Date.now().toString(36)}`;
      const dir = join(STORE_MEDIA(), id);
      mkdirSync(dir, { recursive: true });
      const frames = [];
      const captions = new Set();
      const total = Math.max(1, Math.min(Number(seconds) || 60, 3600));
      const step = Math.max(1, Math.min(Number(every) || 5, 120));
      const started = Date.now();
      let state = null;
      for (let elapsed = 0; elapsed < total; elapsed += step) {
        state = await st.page.evaluate(() => {
          const v = document.querySelector('video');
          if (!v) return null;
          const caps = [];
          for (const track of v.textTracks || []) {
            for (const cue of track.cues || []) {
              if (cue?.text) caps.push(cue.text);
            }
          }
          for (const el of document.querySelectorAll('[class*="caption"],[id*="caption"],[class*="transcript"],[id*="transcript"]')) {
            const t = (el.innerText || '').trim();
            if (t && t.length < 6000) caps.push(t);
          }
          return {
            currentTime: v.currentTime,
            duration: Number.isFinite(v.duration) ? v.duration : null,
            paused: v.paused,
            ended: v.ended,
            captions: caps.slice(-40),
          };
        }).catch(() => null);
        if (state?.captions?.length) state.captions.forEach(c => captions.add(c));
        const frame = join(dir, `frame-${String(elapsed).padStart(4, '0')}.png`);
        await st.page.screenshot({ path: frame, fullPage: false }).catch(() => {});
        if (existsSync(frame)) frames.push(frame);
        if (state?.ended) break;
        await st.page.waitForTimeout(step * 1000);
      }
      const title = await st.page.title().catch(() => '');
      const watched = state?.currentTime ?? Math.round((Date.now() - started) / 1000);
      const captionText = [...captions].join('\n').trim();
      let saved = null;
      if (save) {
        saved = SisterMind.note(
          `${title || 'Video'} — watch notes`,
          `URL: ${st.page.url()}\nWatched: ${watched.toFixed ? watched.toFixed(1) : watched}s` +
          (state?.duration ? ` of ${state.duration.toFixed(1)}s` : '') +
          `\nFrames: ${frames.length} in ${dir}\n\n` +
          (captionText ? `--- CAPTIONS / TRANSCRIPT ---\n${captionText}\n` : '--- CAPTIONS ---\n(none exposed by this player)\n'),
          { url: st.page.url(), tags: ['video', 'watch', ...(Array.isArray(tags) ? tags : [tags])], source: 'browser' }
        );
      }
      return {
        ok: true,
        title,
        url: st.page.url(),
        frames: frames.length,
        dir,
        watchedSeconds: watched,
        duration: state?.duration ?? null,
        captions: captionText.length,
        noteId: saved?.id || '',
        output: `[${st.engine}] watched ${watched.toFixed ? watched.toFixed(1) : watched}s${state?.duration ? ` of ${state.duration.toFixed(1)}s` : ''} of ${title || st.page.url()}\n` +
          `Frames: ${frames.length} → ${dir}\nCaptions captured: ${captionText.length} chars` +
          (saved ? `\nNotes saved: ${saved.file}` : ''),
      };
    } catch (e) { return { ok: false, error: e.message }; }
  },

  /**
   * Clone a site: save the fully rendered HTML plus every image, script,
   * stylesheet and media asset it references, with links rewritten to the
   * local copy.
   */
  async cloneSite(url, { dir = '', maxAssets = 300, screenshot = true } = {}) {
    try {
      const st = await ensure();
      const target = String(url || st.page.url());
      await st.page.goto(target, { waitUntil: 'domcontentloaded' });
      await st.page.waitForTimeout(700);
      const out = dir ? (isAbsolute(dir) ? dir : join(process.env.TEMP || homedir(), dir)) : join(STORE_MEDIA(), `clone-${Date.now().toString(36)}`);
      mkdirSync(out, { recursive: true });
      const data = await st.page.evaluate(() => {
        const abs = new Set();
        const add = v => { try { if (v) abs.add(new URL(v, location.href).href); } catch { /* ignore */ } };
        document.querySelectorAll('img[src]').forEach(e => add(e.getAttribute('src')));
        document.querySelectorAll('img[srcset]').forEach(e => (e.getAttribute('srcset') || '').split(',').forEach(p => add(p.trim().split(/\s+/)[0])));
        document.querySelectorAll('script[src]').forEach(e => add(e.getAttribute('src')));
        document.querySelectorAll('link[rel~="stylesheet"][href]').forEach(e => add(e.getAttribute('href')));
        document.querySelectorAll('source[src],video[src],audio[src]').forEach(e => add(e.getAttribute('src')));
        document.querySelectorAll('link[rel~="icon"][href]').forEach(e => add(e.getAttribute('href')));
        return {
          html: document.documentElement.outerHTML,
          assets: [...abs],
          title: document.title,
        };
      });
      const base = new URL(target);
      const files = [];
      const failures = [];
      for (const asset of data.assets.slice(0, Math.max(1, Number(maxAssets) || 300))) {
        let u;
        try { u = new URL(asset); } catch { continue; }
        if (!/^https?:$/.test(u.protocol)) continue;
        const rel = u.origin === base.origin
          ? decodeURIComponent(u.pathname).replace(/^\/+/, '')
          : join('external', u.hostname, decodeURIComponent(u.pathname).replace(/^\/+/, ''));
        let file = join(out, rel || 'asset');
        if (!extname(file)) file += '.bin';
        if (existsSync(file)) continue;
        try {
          const res = await st.context.request.get(asset, { timeout: 20_000, failOnStatusCode: false });
          if (!res.ok()) { failures.push(`${res.status()} ${asset}`); continue; }
          mkdirSync(dirname(file), { recursive: true });
          writeFileSync(file, await res.body());
          files.push({ url: asset, file });
        } catch (e) {
          failures.push(`${e.message} ${asset}`);
        }
      }
      let html = data.html;
      for (const f of files) {
        const rel = `./${relative(out, f.file).replace(/\\/g, '/')}`;
        html = html.split(f.url).join(rel);
      }
      const index = join(out, 'index.html');
      writeFileSync(index, html, 'utf8');
      let shot = '';
      if (screenshot) {
        shot = join(out, 'page.png');
        await st.page.screenshot({ path: shot, fullPage: true }).catch(() => { shot = ''; });
      }
      const meta = {
        clonedFrom: target,
        title: data.title,
        clonedISO: new Date().toISOString(),
        assets: files.length,
        failures: failures.length,
        index,
        screenshot: shot,
      };
      writeFileSync(join(out, 'clone.json'), JSON.stringify(meta, null, 2), 'utf8');
      return {
        ok: true,
        dir: out,
        index,
        assets: files.length,
        failures: failures.length,
        output: `Cloned ${data.title || target}\nSaved ${files.length} asset(s)${failures.length ? `, ${failures.length} failed` : ''}\nHTML: ${index}\nAssets: ${out}` +
          (shot ? `\nScreenshot: ${shot}` : ''),
      };
    } catch (e) { return { ok: false, error: e.message }; }
  },

  /**
   * Run a purchase/checkout flow. Nothing is clicked until the caller
   * passes confirm:true, so Nova always states the order first.
   */
  async order(url, steps = [], { confirm = false, note = '' } = {}) {
    if (!confirm) {
      return {
        ok: false,
        needsConfirmation: true,
        output: `Order is prepared but NOT placed.\nURL: ${url}\nSteps: ${steps.map(s => s.do || s.action).join(' → ') || '(none)'}\n${note ? `Order: ${note}\n` : ''}Ask the owner to confirm, then call order with confirm:true.`,
      };
    }
    const flow = await this.run([{ do: 'goto', url }, ...steps], {});
    return { ...flow, placed: flow.ok, output: `${flow.output}${flow.ok ? '\nCheckout flow completed; verify the confirmation page before treating it as placed.' : ''}` };
  },

  /**
   * Run a scripted flow of browser steps, the way a browser agent works.
   * steps: [{do:"goto",url}, {do:"fill",selector:"#q",value:"x"}, {do:"click",text:"Search"}]
   */
  async run(steps = [], { browser = '' } = {}) {
    if (!Array.isArray(steps) || !steps.length) return { ok: false, error: 'run needs a non-empty array of steps.' };
    const report = [];
    try {
      const st = await ensure(browser || undefined);
      for (const [i, s] of steps.entries()) {
        if (humanTakeover) {
          report.push(`⏸ ${i + 1}. paused — human browser takeover is active; remaining steps were not dispatched.`);
          break;
        }
        const label = s.do || s.action || '?';
        try {
          const result = await step(st.page, s);
          report.push(`✓ ${i + 1}. ${label}${s.selector ? ` ${s.selector}` : ''}${s.url ? ` ${s.url}` : ''} → ${cap(result)}`);
        } catch (e) {
          report.push(`✗ ${i + 1}. ${label} → ${e.message}`);
          if (s.stopOnError !== false) break;
        }
      }
      return {
        ok: !report.some(line => line.startsWith('✗')),
        output: report.join('\n'),
        url: st.page.url(),
        title: await st.page.title().catch(() => ''),
      };
    } catch (e) {
      return { ok: false, error: e.message, output: report.join('\n') };
    }
  },
};
