/**
 * Native UI harness for the Universal Interaction Engine.
 *
 * Adapted from the Mika UI harness (Apache License 2.0, Copyright 2026 wangzan101):
 *   ShellService.displayFlags, AgentDisplay preview limits, ScreenInspect,
 *   UiTree / ActionEffect / EffectTuning / ScreenDiagnosis, RouteAnchors /
 *   Replayer, ManualControl, DeviceProfile, PersonalSkills.
 *
 * Mika is not installed. Pairing, BuiltinShellManager, HelperProcess, and the
 * Mika agent runtime are not imported. Display helpers are task-scoped
 * authorized ADB shell processes owned by the existing interaction worker.
 */
import { existsSync, mkdirSync, readFileSync, writeFileSync, renameSync, copyFileSync } from 'node:fs';
import { spawn, spawnSync } from 'node:child_process';
import { homedir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { createHash } from 'node:crypto';
import { resolveAdb } from './nova-adb-path.mjs';

export const UI_HARNESS_ACTIONS = Object.freeze([
  'ui-status', 'ui-compat', 'ui-display', 'ui-display-release', 'ui-launch',
  'ui-perceive', 'ui-act', 'ui-verify', 'ui-preview', 'ui-takeover', 'ui-handback',
  'ui-replay', 'ui-checkpoint', 'ui-resume', 'ui-recover', 'ui-skill',
]);

export const EFFECT_TUNING = Object.freeze({
  MAJOR_MIN: 3,
  MAJOR_SHARE: 0.10,
  NEAR: 50,
  SAME_FIELD: 120,
  FEW_ELEMENTS: 3,
  PREVIEW_SHORT_SIDE: 360,
});

const CAPTCHA = ['captcha', '人机验证', '安全验证', '滑块验证', '拖动滑块', '向右滑动完成', '请完成验证', 'verify you are human', 'not a robot'];
const PAYMENT = ['支付密码', '确认支付', '确认付款', '立即支付', '输入密码支付', 'payment password', 'confirm payment', 'pay now'];
const SMS_CODE = ['获取验证码', '发送验证码', '短信验证码', 'get code', 'send code', 'verification code'];
const VOLATILE = /[0-9０-９¥￥$€£%]/;
const LIST_ROLES = new Set(['list', 'grid', 'recycler', 'scroll']);
const ROOT = dirname(fileURLToPath(import.meta.url));
const HELPER_DIR = join(ROOT, 'helpers', 'nova-ui-display');

const session = {
  display: null,
  holder: null,
  control: { state: 'automatic', version: 0, reason: null },
  lastSnapshot: null,
  lastPreview: null,
  device: null,
};

function realHome() {
  return process.env.NOVA_REAL_HOME || process.env.NOVA_TOOLCHAIN_HOME || homedir();
}

function workDir() {
  return process.env.NOVA_INTERACTION_DIR || join(process.env.NOVA_LINK_HOME || join(homedir(), '.nova-cli'), 'interaction');
}

function harnessDir() {
  const dir = join(workDir(), 'ui-harness');
  mkdirSync(dir, { recursive: true });
  return dir;
}

function sha256(text) {
  return createHash('sha256').update(String(text ?? ''), 'utf8').digest('hex');
}

function atomicWrite(path, value) {
  mkdirSync(dirname(path), { recursive: true });
  const tmp = `${path}.tmp`;
  writeFileSync(tmp, typeof value === 'string' ? value : JSON.stringify(value, null, 2) + '\n');
  renameSync(tmp, path);
}

function readJson(path, fallback) {
  try { return JSON.parse(readFileSync(path, 'utf8')); } catch { return fallback; }
}

export function displayFlags(sdk, trusted, focusWindow = false) {
  let flags = (1 << 0) | (1 << 3) | (1 << 6) | (1 << 7) | (1 << 8);
  if (sdk >= 33) {
    flags |= (1 << 13);
    if (trusted) flags |= (1 << 10) | (1 << 11) | (1 << 12);
  }
  if (sdk >= 34 && trusted) {
    flags |= (1 << 14);
    if (!focusWindow) flags |= (1 << 16);
  }
  return flags;
}

export function vendorFamily(manufacturer, brand, product) {
  const p = String(product || '').trim();
  if (p.startsWith('sdk_gphone') || p.startsWith('sdk_phone')) return 'Google';
  const names = {
    Google: ['google'],
    Xiaomi: ['xiaomi', 'redmi', 'poco'],
    Oplus: ['oppo', 'oneplus', 'realme'],
    Vivo: ['vivo', 'iqoo'],
    Honor: ['honor'],
    Huawei: ['huawei'],
    Samsung: ['samsung'],
  };
  for (const name of [manufacturer, brand]) {
    const n = String(name || '').trim().toLowerCase();
    if (!n) continue;
    for (const [family, list] of Object.entries(names)) {
      if (list.includes(n)) return family;
    }
  }
  return 'Generic';
}

export function resolveDeviceProfile(input = {}) {
  const family = vendorFamily(input.manufacturer, input.brand, input.product);
  const property = (name) => {
    const value = input.properties?.[name];
    return value == null ? null : String(value).trim() || null;
  };
  const display = String(input.display || '');
  const named = (prefix) => display.toLowerCase().startsWith(prefix.toLowerCase()) ? display : null;
  const major = (raw) => {
    const match = String(raw || '').match(/(?:V|OS)?\s*([0-9]{1,2})(?:$|[.\s_-])/i);
    return match ? Number(match[1]) : null;
  };
  if (family === 'Xiaomi') {
    const hyper = property('ro.mi.os.version.name') || named('HyperOS');
    if (hyper) return { family, skin: 'HyperOS', skinVersion: hyper, skinMajor: major(hyper) };
    const miui = property('ro.miui.ui.version.name') || named('MIUI');
    if (miui) return { family, skin: 'MIUI', skinVersion: miui, skinMajor: major(miui) };
  }
  if (family === 'Oplus') {
    const realme = property('ro.build.version.realmeui') || named('RealmeUI');
    if (realme) return { family, skin: 'RealmeUI', skinVersion: realme, skinMajor: major(realme) };
    const oxygen = property('ro.oxygen.version') || named('OxygenOS');
    if (oxygen) return { family, skin: 'OxygenOS', skinVersion: oxygen, skinMajor: major(oxygen) };
    const color = property('ro.build.version.oplusrom.display') || property('ro.build.version.opporom') || named('ColorOS');
    if (color) return { family, skin: 'ColorOS', skinVersion: color, skinMajor: major(color) };
  }
  if (family === 'Honor') {
    const magic = property('ro.honor.version.magic') || property('ro.build.version.magic') || named('MagicOS');
    if (magic) return { family, skin: 'MagicOS', skinVersion: magic, skinMajor: major(magic) };
  }
  if (family === 'Vivo') {
    const origin = property('ro.vivo.os.build.display.id') || named('OriginOS');
    if (origin) return { family, skin: 'OriginOS', skinVersion: origin, skinMajor: /OriginOS[\s_-]+Ocean/i.test(origin) ? 2 : major(origin) };
  }
  if (family === 'Samsung') {
    const code = Number(property('ro.build.version.oneui'));
    if (Number.isFinite(code) && code > 0) {
      return { family, skin: 'One UI', skinVersion: `${Math.floor(code / 10000)}.${Math.floor(code / 100) % 100}`, skinMajor: Math.floor(code / 10000) };
    }
  }
  if (family === 'Huawei') {
    const harmony = property('hw_sc.build.platform.version');
    if (harmony) return { family, skin: 'HarmonyOS', skinVersion: harmony, skinMajor: major(harmony) };
    const emui = property('ro.build.version.emui');
    if (emui) return { family, skin: 'EMUI', skinVersion: emui, skinMajor: major(emui) };
  }
  return { family, skin: null, skinVersion: null, skinMajor: null };
}

function parseBounds(raw) {
  const nums = String(raw || '').match(/-?\d+/g);
  if (!nums || nums.length < 4) return [0, 0, 0, 0];
  return nums.slice(0, 4).map(Number);
}

function roleOf(className, editable) {
  const cls = String(className || '').split('.').pop() || 'View';
  if (editable || /EditText/i.test(cls)) return 'textbox';
  if (/Button/i.test(cls)) return 'button';
  if (/CheckBox/i.test(cls)) return 'checkbox';
  if (/Switch/i.test(cls)) return 'switch';
  if (/Image/i.test(cls)) return 'image';
  if (/Recycler|ListView|Grid/i.test(cls)) return 'list';
  if (/Scroll/i.test(cls)) return 'scroll';
  if (/Progress/i.test(cls)) return 'progress';
  if (/TextView/i.test(cls)) return 'text';
  return cls.toLowerCase();
}

function meaningful(element) {
  return Boolean(element.name) || element.clickable || element.editable || element.scrollable;
}

function center(bounds) {
  return { x: Math.round((bounds[0] + bounds[2]) / 2), y: Math.round((bounds[1] + bounds[3]) / 2) };
}

function distance(a, b) {
  if (!a?.bounds || !b?.bounds) return 0;
  const ca = center(a.bounds);
  const cb = center(b.bounds);
  return Math.round(Math.hypot(ca.x - cb.x, ca.y - cb.y));
}

function attr(tag, name) {
  const match = tag.match(new RegExp(`${name}="([^"]*)"`));
  return match ? decodeXml(match[1]) : '';
}

function decodeXml(value) {
  return String(value || '')
    .replace(/&quot;/g, '"')
    .replace(/&apos;/g, "'")
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&amp;/g, '&');
}

export function parseUiDump(xml, options = {}) {
  const text = String(xml || '');
  const width = Number(options.width) || 0;
  const height = Number(options.height) || 0;
  const elements = [];
  const windows = [];
  const nodeRe = /<node\b[^>]*>/g;
  let match;
  let packageName = options.packageName || null;
  let maxX = width;
  let maxY = height;
  while ((match = nodeRe.exec(text))) {
    const tag = match[0];
    const bounds = parseBounds(attr(tag, 'bounds'));
    maxX = Math.max(maxX, bounds[2]);
    maxY = Math.max(maxY, bounds[3]);
    const password = attr(tag, 'password') === 'true';
    const editable = attr(tag, 'class').includes('EditText') || attr(tag, 'editable') === 'true';
    const nameRaw = attr(tag, 'content-desc') || attr(tag, 'text');
    const pkg = attr(tag, 'package') || packageName;
    if (pkg) packageName = pkg;
    const clickable = attr(tag, 'clickable') === 'true';
    const scrollable = attr(tag, 'scrollable') === 'true';
    const focused = attr(tag, 'focused') === 'true';
    const enabled = attr(tag, 'enabled') !== 'false';
    const states = [];
    if (attr(tag, 'checked') === 'true') states.push('checked');
    if (attr(tag, 'selected') === 'true') states.push('selected');
    if (!enabled) states.push('disabled');
    const element = {
      ref: `e${elements.length}`,
      role: roleOf(attr(tag, 'class'), editable),
      name: password ? '' : nameRaw,
      centerX: center(bounds).x,
      centerY: center(bounds).y,
      bounds,
      resourceId: attr(tag, 'resource-id') || null,
      clickable,
      editable,
      scrollable,
      longClickable: attr(tag, 'long-clickable') === 'true',
      focused,
      secret: password,
      hint: Boolean(attr(tag, 'hint')) && !attr(tag, 'text'),
      states,
      packageName: pkg || null,
    };
    if (meaningful(element) || password) elements.push(element);
  }
  windows.push({
    id: 0,
    type: 'application',
    layer: 0,
    title: packageName,
    packageName,
    active: true,
    focused: true,
    nodes: elements.map(el => ({ role: el.role, bounds: el.bounds, ref: el.ref, text: el.secret ? null : el.name })),
  });
  const snapshotId = sha256(`${packageName}|${elements.map(e => `${e.role}:${e.name}:${e.bounds.join(',')}`).join('|')}`).slice(0, 16);
  return {
    snapshotId,
    packageName,
    elements,
    width: maxX || width,
    height: maxY || height,
    changedDuringRead: false,
    protected: false,
    hasWindow: elements.length > 0 || Boolean(packageName),
    windows,
    displayId: options.displayId ?? 0,
    source: options.source || 'uiautomator-dump',
  };
}

function flattenInspectNode(node, out, displayId) {
  if (!node || typeof node !== 'object') return;
  const bounds = Array.isArray(node.bounds) ? node.bounds : [0, 0, 0, 0];
  const editable = node.editable === true;
  const password = node.password === true;
  const name = password ? '' : String(node.description || node.text || '');
  const element = {
    ref: `e${out.length}`,
    role: roleOf(node.className, editable),
    name,
    centerX: center(bounds).x,
    centerY: center(bounds).y,
    bounds,
    resourceId: node.resourceId || null,
    clickable: node.clickable === true,
    editable,
    scrollable: node.scrollable === true,
    longClickable: node.longClickable === true,
    focused: node.focused === true,
    secret: password,
    hint: false,
    states: [
      node.checked ? 'checked' : null,
      node.selected ? 'selected' : null,
      node.enabled === false ? 'disabled' : null,
    ].filter(Boolean),
    packageName: node.packageName || null,
    displayId,
  };
  if (meaningful(element) || password) out.push(element);
  for (const child of node.children || []) flattenInspectNode(child, out, displayId);
}

export function parseInspectJson(raw, options = {}) {
  const parsed = typeof raw === 'string' ? JSON.parse(raw) : raw;
  if (!parsed || parsed.status === 'error') {
    return { ok: false, error: parsed?.code || 'screen_unavailable' };
  }
  const displayId = options.displayId;
  const windows = [];
  const elements = [];
  let packageName = null;
  let width = 0;
  let height = 0;
  for (const window of parsed.windows || []) {
    if (displayId != null && Number(window.display_id) !== Number(displayId)) continue;
    windows.push({
      id: window.id,
      type: String(window.type ?? 'application'),
      layer: 0,
      title: window.title || null,
      packageName: window.root?.packageName || null,
      active: window.active === true,
      focused: window.focused === true,
      nodes: [],
    });
    const before = elements.length;
    flattenInspectNode(window.root, elements, window.display_id);
    windows[windows.length - 1].nodes = elements.slice(before).map(el => ({ role: el.role, bounds: el.bounds, ref: el.ref }));
    packageName = packageName || window.root?.packageName || null;
    if (Array.isArray(window.bounds)) {
      width = Math.max(width, window.bounds[2] || 0);
      height = Math.max(height, window.bounds[3] || 0);
    }
  }
  const snapshotId = sha256(JSON.stringify(elements.map(e => [e.role, e.name, e.bounds]))).slice(0, 16);
  return {
    ok: true,
    snapshotId,
    packageName,
    elements,
    width,
    height,
    changedDuringRead: false,
    protected: false,
    hasWindow: windows.length > 0,
    windows,
    displayId: displayId ?? windows[0]?.displayId ?? 0,
    source: 'uiautomation-inspect',
  };
}

function elementKey(element) {
  return [element.role, element.name, element.resourceId || '', String(Boolean(element.hint))];
}

function sameKey(a, b) {
  return elementKey(a).join('\0') === elementKey(b).join('\0');
}

function pairOff(left, right, match) {
  let n = 0;
  for (let i = 0; i < left.length;) {
    const j = right.findIndex(item => match(left[i], item));
    if (j >= 0) {
      left.splice(i, 1);
      right.splice(j, 1);
      n++;
    } else i++;
  }
  return n;
}

export function interfaceDiff(before, after) {
  const a = (before?.elements || []).filter(meaningful).map(el => ({ ...el, states: [...(el.states || [])] }));
  const b = (after?.elements || []).filter(meaningful).map(el => ({ ...el, states: [...(el.states || [])] }));
  const leftA = a.slice();
  const leftB = b.slice();
  pairOff(leftA, leftB, (x, y) => sameKey(x, y) && String(x.bounds) === String(y.bounds) && String(x.states) === String(y.states));
  const toggled = pairOff(leftA, leftB, (x, y) => sameKey(x, y) && String(x.bounds) === String(y.bounds));
  const moved = pairOff(leftA, leftB, (x, y) => sameKey(x, y));
  const edited = pairOff(leftA, leftB, (x, y) => x.editable && y.editable && x.role === y.role && x.resourceId === y.resourceId && distance(x, y) <= EFFECT_TUNING.NEAR);
  const focusA = a.find(el => el.focused);
  const focusB = b.find(el => el.focused);
  const changes = leftB.length + leftA.length + moved + edited + toggled;
  const total = Math.max(a.length, b.length);
  return {
    added: leftB.length,
    removed: leftA.length,
    moved,
    edited,
    toggled,
    focusMoved: String(focusA?.bounds || '') !== String(focusB?.bounds || '') || Boolean(focusA) !== Boolean(focusB),
    total,
    changes,
    none: changes === 0 && String(focusA?.bounds || '') === String(focusB?.bounds || '') && Boolean(focusA) === Boolean(focusB),
    major: changes >= Math.max(EFFECT_TUNING.MAJOR_MIN, Math.ceil(total * EFFECT_TUNING.MAJOR_SHARE)),
  };
}

export function classifyEffect(before, after, facts = {}) {
  if (facts.switchedTo) return { kind: 'place_changed', place: facts.switchedTo };
  if (!before || !after) {
    if (facts.changed === true) return { kind: 'small_change' };
    if (facts.changed === false) return { kind: 'no_effect' };
    return null;
  }
  if (before.packageName && after.packageName && before.packageName !== after.packageName) {
    return { kind: 'place_changed', place: after.packageName };
  }
  const diff = interfaceDiff(before, after);
  const loading = after.changedDuringRead || (after.elements || []).some(el => String(el.role).includes('progress'));
  let kind;
  if (facts.verified) kind = 'done';
  else if (diff.major) kind = 'done';
  else if (diff.none) kind = facts.frameChanged ? 'small_change' : 'no_effect';
  else kind = 'small_change';
  if (kind === 'no_effect' && (loading || facts.changed === true)) kind = 'small_change';
  return { kind, diff, loading: loading && kind === 'small_change' };
}

function textsOf(snapshot) {
  return (snapshot?.elements || []).map(el => el.secret ? '' : el.name).filter(Boolean);
}

export function diagnoseScreen(snapshot, facts = {}) {
  const texts = facts.texts || textsOf(snapshot);
  const blob = texts.join('\n').toLowerCase();
  const hit = (words) => words.find(word => blob.includes(word));
  const passwordField = facts.passwordField ?? (snapshot?.elements || []).some(el => el.secret);
  const readable = facts.readableElements ?? (snapshot?.elements || []).filter(meaningful).length;
  const hasWindow = facts.hasWindow ?? snapshot?.hasWindow !== false;
  const changing = facts.changing ?? snapshot?.changedDuringRead === true;
  const blackFrames = facts.blackFrames || [];
  const currentApp = facts.currentApp ?? snapshot?.packageName ?? null;
  if (changing && blackFrames.some(Boolean)) {
    return { state: 'loading', currentApp, needsHuman: false, cause: 'black frame while the screen keeps changing' };
  }
  const human = hit(CAPTCHA) ? ['captcha', `captcha text: ${hit(CAPTCHA)}`]
    : hit(PAYMENT) ? ['payment', `payment text: ${hit(PAYMENT)}`]
    : passwordField ? ['login', 'password field']
    : hit(SMS_CODE) ? ['login', `verification code text: ${hit(SMS_CODE)}`]
    : null;
  if (hasWindow && blackFrames.length >= 2 && blackFrames.every(Boolean)) {
    const needsHuman = Boolean(human) || readable === 0;
    return {
      state: 'capture_unavailable',
      currentApp,
      needsHuman,
      takeoverReason: needsHuman ? (human?.[0] || 'display_capture') : null,
      cause: 'frames stay black; secure window and display rendering failure cannot be distinguished',
    };
  }
  if (human) return { state: 'needs_human', currentApp, needsHuman: true, takeoverReason: human[0], cause: human[1] };
  if (changing && (!hasWindow || readable === 0)) {
    return { state: 'loading', currentApp, needsHuman: false, cause: 'screen keeps changing without readable content' };
  }
  if (!hasWindow || readable === 0) {
    return { state: 'blank', currentApp, needsHuman: false, cause: hasWindow ? 'no readable elements' : 'no window' };
  }
  return { state: 'normal', currentApp, needsHuman: false };
}

function stable(text) {
  const t = String(text || '').trim();
  return t.length >= 1 && t.length <= 12 && !VOLATILE.test(t);
}

function container(element) {
  return element.scrollable || LIST_ROLES.has(String(element.role || '').toLowerCase());
}

function inside(element, box) {
  return element !== box && element.bounds?.length === 4 && box.bounds?.length === 4
    && element.bounds[0] >= box.bounds[0] && element.bounds[1] >= box.bounds[1]
    && element.bounds[2] <= box.bounds[2] && element.bounds[3] <= box.bounds[3];
}

export function anchorTexts(snapshot) {
  const boxes = (snapshot?.elements || []).filter(container);
  return (snapshot?.elements || [])
    .filter(el => !el.editable && !container(el) && boxes.every(box => !inside(el, box)) && stable(el.name))
    .sort((a, b) => Number(a.resourceId == null) - Number(b.resourceId == null))
    .map(el => el.name.trim())
    .filter((name, index, all) => all.indexOf(name) === index);
}

export function makeSelector(snapshot, element) {
  const name = element.editable ? '' : (stable(element.name) ? element.name.trim() : '');
  const same = (item) => item.role === element.role && item.resourceId === element.resourceId && (!name || item.name.trim() === element.name.trim());
  const ordinal = (snapshot.elements || []).slice(0, (snapshot.elements || []).indexOf(element)).filter(same).length;
  return { role: element.role, name, resourceId: element.resourceId, bounds: element.bounds, ordinal, uniqueAtRecord: (snapshot.elements || []).filter(same).length === 1 };
}

export function findSelector(snapshot, selector) {
  const matches = (snapshot.elements || []).filter(item => item.role === selector.role && item.resourceId === selector.resourceId && (!selector.name || item.name.trim() === selector.name));
  if (selector.uniqueAtRecord && matches.length === 1) return matches[0];
  return matches[selector.ordinal] || (matches.length === 1 ? matches[0] : null);
}

export function anchorsMatch(snapshot, anchors) {
  if (!anchors) return true;
  if (anchors.packageName && snapshot.packageName !== anchors.packageName) return false;
  const have = new Set(anchorTexts(snapshot).concat(textsOf(snapshot)));
  return (anchors.texts || []).every(text => have.has(text) || textsOf(snapshot).some(item => item.includes(text)));
}

export function checkDeviceCompat(input = {}) {
  const sdk = Number(input.sdk || 0);
  const profile = resolveDeviceProfile(input);
  const restrictions = [];
  if (sdk && sdk < 31) restrictions.push('Android 12 (API 31) is required to operate phone apps on a virtual display.');
  if (sdk && sdk < 34) restrictions.push('Android 14 (API 34) is recommended so the virtual display can keep its own focus.');
  if (sdk && sdk < 30) restrictions.push('Windows on every display require API 30; older devices inspect the default display only.');
  if (input.shellUid != null && Number(input.shellUid) !== 2000) restrictions.push('Virtual display creation requires an authorized shell uid 2000 session.');
  if (input.targetSdk != null && Number(input.targetSdk) < 31) {
    restrictions.push('A targetSdk 28 application cannot create a public virtual display for other packages; the harness uses authorized ADB shell.');
  }
  const canVirtualDisplay = !sdk || sdk >= 31;
  return {
    ok: true,
    sdk: sdk || null,
    profile,
    canVirtualDisplay,
    canOwnFocus: !sdk || sdk >= 34,
    canInspectAllDisplays: !sdk || sdk >= 30,
    canInputOnDisplay: !sdk || sdk >= 29,
    restrictions,
    flagsTrusted: displayFlags(sdk || 34, true, false),
    flagsUntrusted: displayFlags(sdk || 34, false, false),
  };
}

function skillsPath() { return join(harnessDir(), 'ui-skills.json'); }
function routesPath() { return join(harnessDir(), 'ui-routes.json'); }
function checkpointPath(id) { return join(harnessDir(), 'checkpoints', `${id}.json`); }
function replayPath() { return join(harnessDir(), 'replay-log.json'); }

export function loadUiSkills() {
  return readJson(skillsPath(), { version: 1, skills: {} });
}

export function saveUiSkill(skill) {
  const store = loadUiSkills();
  const name = String(skill.name || '').trim();
  if (!name) return { ok: false, error: 'A skill name is required.' };
  store.skills[name] = {
    name,
    packageName: skill.packageName || null,
    markdown: skill.markdown || '',
    status: skill.status || 'trial',
    routeId: skill.routeId || null,
    outcomes: skill.outcomes || [],
    learnedFrom: skill.learnedFrom || 'ui-harness',
    updatedAt: new Date().toISOString(),
  };
  atomicWrite(skillsPath(), store);
  return { ok: true, skill: store.skills[name] };
}

export function matchUiSkill(objective, packageName) {
  const store = loadUiSkills();
  const text = String(objective || '').toLowerCase();
  const matches = Object.values(store.skills).filter(skill => {
    if (skill.status === 'suspended') return false;
    if (packageName && skill.packageName && skill.packageName !== packageName) return false;
    return text.includes(skill.name.toLowerCase()) || (skill.packageName && text.includes(skill.packageName));
  });
  return { ok: true, matches };
}

export function recordUiSkillOutcome(name, outcome) {
  const store = loadUiSkills();
  const skill = store.skills[name];
  if (!skill) return { ok: false, error: 'Unknown UI skill.' };
  skill.outcomes = [...(skill.outcomes || []), outcome].slice(-8);
  if (skill.outcomes.slice(-3).every(item => item === 'miss')) skill.status = 'suspended';
  else if (outcome === 'verified') skill.status = 'active';
  atomicWrite(skillsPath(), store);
  return { ok: true, skill };
}

function loadRoutes() {
  return readJson(routesPath(), { version: 1, routes: [] });
}

export function rememberRoute(route) {
  const store = loadRoutes();
  const id = route.id || sha256(route.template || JSON.stringify(route.steps || [])).slice(0, 12);
  const next = { ...route, id, lastUsedMs: Date.now(), successes: route.successes || 1 };
  store.routes = [next, ...store.routes.filter(item => item.id !== id)].slice(0, 40);
  atomicWrite(routesPath(), store);
  return next;
}

function bigrams(text) {
  const s = String(text || '').toLowerCase();
  const out = new Set();
  for (let i = 0; i < s.length - 1; i++) out.add(s.slice(i, i + 2));
  return out;
}

function jaccard(a, b) {
  if (!a.size || !b.size) return 0;
  let inter = 0;
  for (const item of a) if (b.has(item)) inter++;
  return inter / (a.size + b.size - inter);
}

export function matchRoute(goal, packageName) {
  const store = loadRoutes();
  const g = bigrams(goal);
  const ranked = store.routes
    .filter(route => !route.disabled)
    .map(route => ({ route, score: jaccard(g, bigrams(route.template || '')) }))
    .filter(item => item.score >= 0.34 || (packageName && (item.route.packages || []).includes(packageName)))
    .sort((a, b) => b.score - a.score);
  return ranked[0]?.route || null;
}

function appendReplay(event) {
  const log = readJson(replayPath(), { version: 1, events: [] });
  log.events = [...log.events, { at: new Date().toISOString(), ...event }].slice(-200);
  atomicWrite(replayPath(), log);
  return log;
}

export function replayRoute(route, snapshots, options = {}) {
  const steps = route?.steps || [];
  const events = [];
  for (let i = 0; i < steps.length; i++) {
    const step = steps[i];
    const snap = snapshots[i];
    if (!snap) {
      const diverged = { ok: false, done: i, expected: step.tool, seen: 'the screen could not be read', blocked: true };
      appendReplay({ routeId: route.id, step: i + 1, matched: false, detail: diverged.seen });
      return diverged;
    }
    if (step.before?.packageName && snap.packageName !== step.before.packageName) {
      appendReplay({ routeId: route.id, step: i + 1, matched: false, detail: 'foreground app mismatch' });
      return { ok: false, done: i, expected: `foreground ${step.before.packageName}`, seen: snap.packageName || '', executed: false };
    }
    if (!anchorsMatch(snap, step.before)) {
      appendReplay({ routeId: route.id, step: i + 1, matched: false, detail: 'anchors mismatch' });
      return { ok: false, done: i, expected: (step.before?.texts || []).join(','), seen: anchorTexts(snap).join(','), executed: false };
    }
    if (step.target) {
      const target = findSelector(snap, step.target);
      if (!target) {
        appendReplay({ routeId: route.id, step: i + 1, matched: false, detail: 'target not unique or missing' });
        return { ok: false, done: i, expected: step.target.name || step.target.role, seen: 'missing', executed: false };
      }
      events.push({ step: i + 1, tool: step.tool, target: target.ref, x: target.centerX, y: target.centerY });
    } else {
      events.push({ step: i + 1, tool: step.tool });
    }
    appendReplay({ routeId: route.id, step: i + 1, matched: true, detail: step.tool });
    if (options.execute === false) continue;
  }
  return { ok: true, done: steps.length, events };
}

export function saveCheckpoint(record) {
  const id = record.id || sha256(`${record.goal || ''}|${Date.now()}`).slice(0, 12);
  const stored = {
    id,
    goal: record.goal || '',
    snapshot: record.snapshot || session.lastSnapshot,
    remaining: record.remaining || [],
    completed: record.completed || [],
    displayId: record.displayId ?? session.display?.displayId ?? 0,
    control: session.control,
    packageName: record.packageName || record.snapshot?.packageName || null,
    savedAt: new Date().toISOString(),
  };
  atomicWrite(checkpointPath(id), stored);
  return { ok: true, checkpoint: stored };
}

export function loadCheckpoint(id) {
  const stored = readJson(checkpointPath(id), null);
  if (!stored) return { ok: false, error: 'Checkpoint not found.' };
  return { ok: true, checkpoint: stored };
}

export function resumeCheckpoint(id, currentSnapshot) {
  const loaded = loadCheckpoint(id);
  if (!loaded.ok) return loaded;
  const checkpoint = loaded.checkpoint;
  if (!currentSnapshot) {
    return { ok: false, error: 'Resume requires a fresh screen read.', checkpoint };
  }
  const anchors = { packageName: checkpoint.packageName, texts: anchorTexts(checkpoint.snapshot).slice(0, 3) };
  if (!anchorsMatch(currentSnapshot, anchors) && checkpoint.packageName && currentSnapshot.packageName !== checkpoint.packageName) {
    return {
      ok: false,
      error: 'Current screen does not match the checkpoint anchors. Re-read and recover before continuing.',
      checkpoint,
      currentApp: currentSnapshot.packageName,
    };
  }
  return {
    ok: true,
    resumed: true,
    checkpoint,
    remaining: checkpoint.remaining,
    snapshot: currentSnapshot,
    note: 'Nova resumes from a checkpoint after a fresh screen read. Mika records interrupted runs and does not continue mid-screen; Nova adds verified resume on top of that record.',
  };
}

export function recoverUiFailure(input = {}) {
  const effect = input.effect?.kind || input.kind;
  const diagnosis = input.diagnosis || diagnoseScreen(input.snapshot, input.facts || {});
  if (diagnosis.needsHuman || diagnosis.state === 'needs_human') {
    return { ok: true, strategy: 'takeover', reason: diagnosis.takeoverReason || diagnosis.cause };
  }
  if (diagnosis.state === 'loading' || effect === 'small_change' && input.effect?.loading) {
    return { ok: true, strategy: 'wait', waitMs: 700, reason: diagnosis.cause || 'screen may still be loading' };
  }
  if (diagnosis.state === 'blank') {
    return { ok: true, strategy: 'relaunch', reason: diagnosis.cause };
  }
  if (diagnosis.state === 'capture_unavailable') {
    return { ok: true, strategy: readableFallback(input.snapshot), reason: diagnosis.cause };
  }
  if (effect === 'no_effect') {
    return { ok: true, strategy: 'retarget', reason: 'The last action produced no screen change. Choose a different target or scroll the control into view.' };
  }
  if (effect === 'place_changed') {
    return { ok: true, strategy: 'reread', reason: 'The foreground app changed. Read the new screen before the next action.' };
  }
  return { ok: true, strategy: 'reread', reason: 'Read the current screen and continue from verified state.' };
}

function readableFallback(snapshot) {
  return (snapshot?.elements || []).filter(meaningful).length ? 'use_tree' : 'takeover';
}

export function requestTakeover(reason = 'owner') {
  if (session.control.state === 'closed') return { ok: false, error: 'UI harness session is closed.' };
  if (session.control.state === 'manual') return { ok: true, state: 'manual', already: true, reason: session.control.reason };
  session.control = { state: 'manual', version: session.control.version + 1, reason };
  return {
    ok: true,
    state: 'manual',
    reason,
    moveToMain: session.display?.displayId != null && session.display.displayId !== 0,
    displayId: session.display?.displayId ?? 0,
    note: 'Automation is paused. The current app can move to the primary screen for the owner.',
  };
}

export function handbackControl() {
  if (session.control.state !== 'manual' && session.control.state !== 'requesting') {
    return { ok: false, error: 'Control is already automatic.' };
  }
  session.control = { state: 'automatic', version: session.control.version + 1, reason: null };
  return { ok: true, state: 'automatic', rereadRequired: true, note: 'Read the current screen again before acting.' };
}

export function controlState() {
  return { ...session.control };
}

function adbBin() {
  return resolveAdb();
}

function adb(args, timeoutMs = 15000) {
  const result = spawnSync(adbBin(), args, { encoding: 'utf8', timeout: timeoutMs, maxBuffer: 8_000_000 });
  return {
    ok: result.status === 0,
    status: result.status,
    stdout: String(result.stdout || ''),
    stderr: String(result.stderr || ''),
    error: result.error ? String(result.error.message || result.error) : '',
  };
}

export function listAuthorizedDevices() {
  const result = adb(['devices', '-l'], 8000);
  const devices = result.stdout.split(/\r?\n/).slice(1).map(line => line.trim()).filter(Boolean)
    .map(line => {
      const [serial, state] = line.split(/\s+/);
      return { serial, state, detail: line };
    })
    .filter(item => item.state === 'device');
  return { ok: result.ok, devices, raw: result.stdout.trim(), error: result.ok ? null : (result.stderr || result.error || 'adb devices failed') };
}

function pickSerial(request = {}) {
  if (request.serial) return request.serial;
  if (process.env.NOVA_UI_SERIAL) return process.env.NOVA_UI_SERIAL;
  const listed = listAuthorizedDevices();
  return listed.devices[0]?.serial || null;
}

function deviceAdapter(request = {}, opts = {}) {
  if (opts.device) return opts.device;
  if (session.device) return session.device;
  return createAdbDevice(pickSerial(request));
}

export function createAdbDevice(serial) {
  const prefix = serial ? ['-s', serial] : [];
  return {
    serial,
    async props() {
      const get = (name) => adb([...prefix, 'shell', 'getprop', name]).stdout.trim();
      return {
        sdk: Number(get('ro.build.version.sdk') || 0),
        manufacturer: get('ro.product.manufacturer'),
        brand: get('ro.product.brand'),
        product: get('ro.product.name'),
        display: get('ro.build.display.id'),
        incremental: get('ro.build.version.incremental'),
        properties: {
          'ro.mi.os.version.name': get('ro.mi.os.version.name'),
          'ro.miui.ui.version.name': get('ro.miui.ui.version.name'),
          'ro.build.version.oneui': get('ro.build.version.oneui'),
        },
        width: Number((adb([...prefix, 'shell', 'wm', 'size']).stdout.match(/(\d+)x(\d+)/) || [])[1] || 0),
        height: Number((adb([...prefix, 'shell', 'wm', 'size']).stdout.match(/(\d+)x(\d+)/) || [])[2] || 0),
        density: Number((adb([...prefix, 'shell', 'wm', 'density']).stdout.match(/(\d+)/) || [])[1] || 320),
      };
    },
    dump(displayId) {
      if (displayId && displayId !== 0) return this.inspect(displayId);
      adb([...prefix, 'shell', 'uiautomator', 'dump', '/data/local/tmp/nova-ui.xml']);
      const xml = adb([...prefix, 'shell', 'cat', '/data/local/tmp/nova-ui.xml']).stdout;
      return { ok: xml.includes('<hierarchy') || xml.includes('<node'), xml, source: 'uiautomator-dump' };
    },
    inspect(displayId) {
      const jar = ensureHelpers();
      if (!jar.ok) return jar;
      const remote = '/data/local/tmp/nova-ui-inspect.jar';
      const pushed = adb([...prefix, 'push', jar.inspectJar, remote], 20000);
      if (!pushed.ok) return { ok: false, error: pushed.stderr || pushed.error || 'inspect helper push failed' };
      const ran = adb([...prefix, 'shell', `CLASSPATH=${remote}`, 'app_process', '/system/bin', 'com.nova.ui.NovaUiInspectMain', String(displayId ?? '')], 20000);
      try {
        const parsed = parseInspectJson(ran.stdout.trim().split('\n').filter(Boolean).pop() || '{}', { displayId });
        return { ok: parsed.ok !== false, inspect: parsed, stdout: ran.stdout, stderr: ran.stderr };
      } catch (error) {
        return { ok: false, error: String(error.message || error), stdout: ran.stdout, stderr: ran.stderr };
      }
    },
    tap(x, y, displayId) {
      const args = [...prefix, 'shell', 'input'];
      if (displayId) args.push('-d', String(displayId));
      args.push('tap', String(x), String(y));
      return adb(args);
    },
    swipe(x1, y1, x2, y2, ms, displayId) {
      const args = [...prefix, 'shell', 'input'];
      if (displayId) args.push('-d', String(displayId));
      args.push('swipe', String(x1), String(y1), String(x2), String(y2), String(ms || 350));
      return adb(args);
    },
    text(value, displayId) {
      const args = [...prefix, 'shell', 'input'];
      if (displayId) args.push('-d', String(displayId));
      args.push('text', String(value).replace(/ /g, '%s'));
      return adb(args);
    },
    key(code, displayId) {
      const args = [...prefix, 'shell', 'input'];
      if (displayId) args.push('-d', String(displayId));
      args.push('keyevent', String(code));
      return adb(args);
    },
    launch(packageName, displayId) {
      const args = [...prefix, 'shell', 'am', 'start'];
      if (displayId) args.push('--display', String(displayId));
      args.push('-a', 'android.intent.action.MAIN', '-c', 'android.intent.category.LAUNCHER', packageName);
      const started = adb(args);
      if (started.ok) return started;
      const monkey = [...prefix, 'shell', 'monkey'];
      if (displayId) monkey.push('--display', String(displayId));
      monkey.push('-p', packageName, '1');
      return adb(monkey);
    },
    screencap(displayId) {
      const args = [...prefix, 'exec-out', 'screencap'];
      if (displayId) args.push('-d', String(displayId));
      args.push('-p');
      const result = spawnSync(adbBin(), args, { encoding: 'buffer', timeout: 15000, maxBuffer: 12_000_000 });
      return { ok: result.status === 0 && result.stdout?.length > 100, png: result.stdout, stderr: String(result.stderr || '') };
    },
    moveTask(displayId, toMain) {
      const dump = adb([...prefix, 'shell', 'dumpsys', 'activity', 'activities']).stdout;
      const stack = [...dump.matchAll(/Stack id=(\d+)[^\n]*displayId=(\d+)/g)]
        .map(match => ({ stackId: match[1], displayId: Number(match[2]) }))
        .find(item => item.displayId === Number(displayId));
      if (!stack) return { ok: false, error: 'No stack found on the harness display.' };
      const target = toMain ? 0 : displayId;
      const moved = adb([...prefix, 'shell', 'am', 'display', 'move-stack', stack.stackId, String(target)]);
      return { ok: moved.ok, stackId: stack.stackId, displayId: target, stdout: moved.stdout, stderr: moved.stderr };
    },
  };
}

export function ensureHelpers() {
  const displaySrc = join(HELPER_DIR, 'NovaUiDisplayMain.java');
  const inspectSrc = join(HELPER_DIR, 'NovaUiInspectMain.java');
  const outDir = join(harnessDir(), 'helpers');
  mkdirSync(outDir, { recursive: true });
  const displayJar = join(outDir, 'nova-ui-display.jar');
  const inspectJar = join(outDir, 'nova-ui-inspect.jar');
  if (existsSync(displayJar) && existsSync(inspectJar)) return { ok: true, displayJar, inspectJar, reused: true };
  const home = realHome();
  const androidJar = [
    process.env.ANDROID_JAR,
    join(home, 'workspace', 'nova-apk', 'toolchain', 'android-sdk', 'platforms', 'android-35', 'android.jar'),
    join(home, 'workspace', 'nova-apk', 'toolchain', 'platform-extract', 'android-35', 'android.jar'),
  ].find(path => path && existsSync(path));
  const javac = [
    process.env.JAVAC,
    join(home, 'workspace', 'nova-apk', 'toolchain', 'jdk17', 'bin', 'javac'),
    'javac',
  ].find(bin => bin === 'javac' || (typeof bin === 'string' && existsSync(bin)));
  const d8 = [
    process.env.D8,
    join(home, '.local', 'bin', 'd8'),
    'd8',
  ].find(bin => bin === 'd8' || (typeof bin === 'string' && existsSync(bin)));
  if (!androidJar) return { ok: false, error: 'android.jar is required to compile the UI harness helpers.' };
  const classes = join(outDir, 'classes');
  mkdirSync(classes, { recursive: true });
  const javaHome = process.env.JAVA_HOME || join(realHome(), 'workspace', 'nova-apk', 'toolchain', 'jdk17');
  const helperEnv = { ...process.env, JAVA_HOME: javaHome, PATH: `${join(javaHome, 'bin')}:${process.env.PATH || ''}` };
  const compiled = spawnSync(javac, ['-encoding', 'UTF-8', '-source', '8', '-target', '8', '-bootclasspath', androidJar, '-d', classes, displaySrc, inspectSrc], { encoding: 'utf8', timeout: 30000, env: helperEnv });
  if (compiled.status !== 0) return { ok: false, error: compiled.stderr || compiled.stdout || 'helper javac failed' };
  const packedDisplay = spawnSync(d8, ['--lib', androidJar, '--output', outDir, join(classes, 'com', 'nova', 'ui', 'NovaUiDisplayMain.class')], {
    encoding: 'utf8', timeout: 30000, env: helperEnv,
  });
  if (packedDisplay.status !== 0) return { ok: false, error: packedDisplay.stderr || packedDisplay.stdout || 'd8 display helper failed' };
  if (existsSync(join(outDir, 'classes.dex'))) renameSync(join(outDir, 'classes.dex'), displayJar);
  const packedInspect = spawnSync(d8, ['--lib', androidJar, '--output', outDir, join(classes, 'com', 'nova', 'ui', 'NovaUiInspectMain.class')], {
    encoding: 'utf8', timeout: 30000, env: helperEnv,
  });
  if (packedInspect.status !== 0) return { ok: false, error: packedInspect.stderr || packedInspect.stdout || 'd8 inspect helper failed' };
  if (existsSync(join(outDir, 'classes.dex'))) renameSync(join(outDir, 'classes.dex'), inspectJar);
  return { ok: existsSync(displayJar) && existsSync(inspectJar), displayJar, inspectJar, reused: false };
}

function waitForLine(stream, pattern, timeoutMs) {
  return new Promise((resolve, reject) => {
    let buf = '';
    const timer = setTimeout(() => reject(new Error('display helper timed out')), timeoutMs);
    const onData = (chunk) => {
      buf += chunk.toString('utf8');
      if (pattern.test(buf)) {
        clearTimeout(timer);
        stream.off('data', onData);
        resolve(buf);
      }
    };
    stream.on('data', onData);
  });
}

export async function createBackgroundDisplay(request = {}, opts = {}) {
  const device = deviceAdapter(request, opts);
  if (opts.device?.createDisplay) {
    const created = await opts.device.createDisplay(request);
    session.display = created;
    return created;
  }
  if (!device.serial && !opts.device) {
    return { ok: false, blocker: 'device_offline', error: 'No authorized ADB device is connected. Pairing and reconnect were not attempted.' };
  }
  const helpers = ensureHelpers();
  if (!helpers.ok) return helpers;
  const props = device.props ? await device.props() : { width: 1080, height: 1920, density: 320, sdk: 34 };
  const compat = checkDeviceCompat({ ...props, targetSdk: 28 });
  if (!compat.canVirtualDisplay) return { ok: false, error: compat.restrictions[0], compat };
  const remote = '/data/local/tmp/nova-ui-display.jar';
  const prefix = device.serial ? ['-s', device.serial] : [];
  const pushed = adb([...prefix, 'push', helpers.displayJar, remote], 20000);
  if (!pushed.ok) return { ok: false, error: pushed.stderr || 'display helper push failed' };
  const child = spawn(adbBin(), [...prefix, 'shell', `CLASSPATH=${remote}`, 'app_process', '/system/bin', 'com.nova.ui.NovaUiDisplayMain', String(props.width || 1080), String(props.height || 1920), String(props.density || 320)], {
    stdio: ['pipe', 'pipe', 'pipe'],
  });
  try {
    const output = await waitForLine(child.stdout, /DISPLAY_ID=\d+/, 12000);
    const displayId = Number((output.match(/DISPLAY_ID=(\d+)/) || [])[1]);
    const trusted = /TRUSTED=true/.test(output);
    session.holder = child;
    session.display = {
      ok: true,
      displayId,
      trusted,
      width: props.width,
      height: props.height,
      density: props.density,
      flags: displayFlags(props.sdk || 34, trusted, false),
      taskScoped: true,
      daemon: false,
    };
    return session.display;
  } catch (error) {
    child.kill();
    return { ok: false, error: String(error.message || error) };
  }
}

export function releaseBackgroundDisplay() {
  if (session.holder) {
    try { session.holder.stdin.write('stop\n'); } catch {}
    try { session.holder.kill(); } catch {}
  }
  const released = session.display;
  session.holder = null;
  session.display = null;
  return { ok: true, released };
}

function currentDisplayId(request = {}) {
  if (request.displayId != null) return Number(request.displayId);
  if (request.background === true && session.display?.displayId != null) return session.display.displayId;
  return session.display?.displayId ?? 0;
}

export async function perceiveScreen(request = {}, opts = {}) {
  const device = deviceAdapter(request, opts);
  const displayId = currentDisplayId(request);
  if (opts.device?.perceive) {
    const snap = await opts.device.perceive({ ...request, displayId });
    session.lastSnapshot = snap;
    return { ok: true, snapshot: snap, diagnosis: diagnoseScreen(snap) };
  }
  if (!device.serial && !opts.device) {
    if (request.xml) {
      const snap = parseUiDump(request.xml, { displayId, width: request.width, height: request.height });
      session.lastSnapshot = snap;
      return { ok: true, snapshot: snap, diagnosis: diagnoseScreen(snap), source: 'supplied-xml' };
    }
    return { ok: false, blocker: 'device_offline', error: 'No authorized ADB device is connected. Pairing and reconnect were not attempted.' };
  }
  if (displayId) {
    const inspected = await device.inspect(displayId);
    if (inspected.ok && inspected.inspect) {
      session.lastSnapshot = inspected.inspect;
      return { ok: true, snapshot: inspected.inspect, diagnosis: diagnoseScreen(inspected.inspect) };
    }
  }
  const dumped = await device.dump(displayId);
  if (!dumped?.ok && !dumped?.xml) return { ok: false, error: dumped?.error || 'screen dump failed', evidence: dumped };
  const snap = dumped.inspect || parseUiDump(dumped.xml, { displayId });
  session.lastSnapshot = snap;
  return { ok: true, snapshot: snap, diagnosis: diagnoseScreen(snap) };
}

function resolveTarget(snapshot, request) {
  if (request.ref) return (snapshot.elements || []).find(el => el.ref === request.ref) || null;
  if (request.selector) return findSelector(snapshot, request.selector);
  const needle = String(request.target || request.text || request.name || '').trim().toLowerCase();
  if (!needle) return null;
  const matches = (snapshot.elements || []).filter(el => !el.secret && (el.name.toLowerCase().includes(needle) || String(el.resourceId || '').toLowerCase().includes(needle)));
  return matches.length === 1 ? matches[0] : matches.find(el => el.clickable || el.editable) || null;
}

export async function executeUiAction(request = {}, opts = {}) {
  if (session.control.state === 'manual') {
    return { ok: false, error: 'Human takeover is active. Hand control back before automation continues.', control: controlState() };
  }
  const perceived = session.lastSnapshot && request.reuseSnapshot ? { ok: true, snapshot: session.lastSnapshot } : await perceiveScreen(request, opts);
  if (!perceived.ok) return perceived;
  const before = perceived.snapshot;
  const diagnosis = diagnoseScreen(before);
  if (diagnosis.needsHuman) {
    return { ok: false, needsHuman: true, diagnosis, error: 'This screen needs the owner before automation continues.' };
  }
  const action = String(request.uiAction || request.verb || 'tap').toLowerCase();
  const device = deviceAdapter(request, opts);
  const displayId = currentDisplayId(request);
  const target = resolveTarget(before, request);
  let acted;
  if (opts.device?.act) acted = await opts.device.act({ action, target, request, displayId, snapshot: before });
  else if (!device.serial) return { ok: false, blocker: 'device_offline', error: 'No authorized ADB device is connected.' };
  else if (action === 'tap' || action === 'click') {
    if (!target) return { ok: false, error: 'No unique target matched the current screen.' };
    acted = device.tap(target.centerX, target.centerY, displayId);
  } else if (action === 'type' || action === 'text') {
    if (target) device.tap(target.centerX, target.centerY, displayId);
    acted = device.text(request.value || request.input || '', displayId);
  } else if (action === 'swipe' || action === 'scroll') {
    acted = device.swipe(request.x1 || 500, request.y1 || 1400, request.x2 || 500, request.y2 || 400, request.ms, displayId);
  } else if (action === 'back') acted = device.key(4, displayId);
  else if (action === 'home') acted = device.key(3, displayId);
  else if (action === 'launch') acted = device.launch(request.packageName || request.package, displayId);
  else return { ok: false, error: `Unsupported UI action ${action}.` };

  const afterRead = await perceiveScreen({ ...request, reuseSnapshot: false }, opts);
  const after = afterRead.snapshot || before;
  const verified = action === 'type' || action === 'text'
    ? Boolean(target && (after.elements || []).some(el => el.editable && String(el.name).replace(/\s+/g, '') === String(request.value || request.input || '').replace(/\s+/g, '')))
    : false;
  const effect = classifyEffect(before, after, { verified, changed: acted?.ok });
  session.lastSnapshot = after;
  const preview = request.preview === false ? null : await capturePreview(request, opts);
  return {
    ok: acted?.ok !== false && effect?.kind !== 'no_effect',
    action,
    target: target ? { ref: target.ref, name: target.name, bounds: target.bounds } : null,
    effect,
    diagnosis: diagnoseScreen(after),
    snapshot: after,
    preview,
    evidence: acted,
  };
}

export async function verifyScreen(request = {}, opts = {}) {
  const perceived = await perceiveScreen(request, opts);
  if (!perceived.ok) return perceived;
  const snapshot = perceived.snapshot;
  const expect = request.expect || {};
  const failures = [];
  if (expect.packageName && snapshot.packageName !== expect.packageName) failures.push(`expected package ${expect.packageName}, saw ${snapshot.packageName}`);
  if (expect.text && !textsOf(snapshot).some(text => text.includes(expect.text))) failures.push(`expected text ${expect.text}`);
  if (expect.state && perceived.diagnosis.state !== expect.state) failures.push(`expected state ${expect.state}, saw ${perceived.diagnosis.state}`);
  const effect = request.before ? classifyEffect(request.before, snapshot, request.facts || {}) : null;
  return { ok: failures.length === 0, failures, snapshot, diagnosis: perceived.diagnosis, effect };
}

export async function capturePreview(request = {}, opts = {}) {
  const device = deviceAdapter(request, opts);
  const displayId = currentDisplayId(request);
  const dir = harnessDir();
  const path = join(dir, 'preview.png');
  if (opts.device?.preview) {
    const preview = await opts.device.preview({ displayId });
    session.lastPreview = preview;
    return preview;
  }
  if (!device.serial) {
    const meta = { ok: true, simulated: Boolean(request.xml), path: null, shortSideLimit: EFFECT_TUNING.PREVIEW_SHORT_SIDE, displayId, note: 'Live preview frames come from the harness display or the existing ADB screencap path.' };
    session.lastPreview = meta;
    return meta;
  }
  const shot = device.screencap(displayId);
  if (!shot.ok) return { ok: false, error: 'preview capture failed', stderr: shot.stderr };
  writeFileSync(path, shot.png);
  const meta = {
    ok: true,
    path,
    bytes: shot.png.length,
    displayId,
    shortSideLimit: EFFECT_TUNING.PREVIEW_SHORT_SIDE,
    capturedAt: new Date().toISOString(),
    showWorkLiveUntouched: true,
  };
  atomicWrite(join(dir, 'preview.json'), meta);
  session.lastPreview = meta;
  return meta;
}

export async function launchOnDisplay(request = {}, opts = {}) {
  const packageName = request.packageName || request.package;
  if (!packageName) return { ok: false, error: 'packageName is required.' };
  const displayId = currentDisplayId({ ...request, background: request.background !== false });
  if (opts.device?.launch) return opts.device.launch(packageName, displayId);
  const device = deviceAdapter(request, opts);
  if (!device.serial) return { ok: false, blocker: 'device_offline', error: 'No authorized ADB device is connected.' };
  const launched = device.launch(packageName, displayId);
  const perceived = await perceiveScreen({ ...request, displayId }, opts);
  return { ok: launched.ok === true, launched, displayId, snapshot: perceived.snapshot, diagnosis: perceived.diagnosis };
}

export function uiHarnessStatus() {
  const helpers = {
    displaySource: existsSync(join(HELPER_DIR, 'NovaUiDisplayMain.java')),
    inspectSource: existsSync(join(HELPER_DIR, 'NovaUiInspectMain.java')),
  };
  const devices = listAuthorizedDevices();
  return {
    ok: true,
    subsystem: 'nova-ui-harness',
    method: 'ui-harness',
    license: 'Apache-2.0',
    attribution: 'third_party/mika/NOTICE',
    capabilities: {
      backgroundVirtualDisplays: helpers.displaySource,
      backgroundApplicationInteraction: true,
      semanticScreenPerception: true,
      nativeUiActionExecution: true,
      screenStateVerification: true,
      liveExecutionPreview: true,
      humanTakeoverAndHandback: true,
      uiExecutionReplay: true,
      taskCheckpointAndResume: true,
      deviceCompatibilityChecks: true,
      uiFailureRecovery: true,
      applicationSpecificLearnedSkills: true,
    },
    reused: {
      adbPath: true,
      uiautomatorDump: true,
      inputTapSwipeText: true,
      screencap: true,
      showWorkLive: 'untouched',
    },
    notImported: ['Mika pairing', 'BuiltinShellManager', 'HelperProcess daemon', 'Mika agent runtime', 'action cards', 'VPN'],
    control: controlState(),
    display: session.display,
    devices: devices.devices,
    deviceError: devices.error,
    helpers,
  };
}

export function uiHarnessLooksLike(objective) {
  return /\b(virtual display|background (app|application|screen)|ui harness|screen[- ]state|takeover|handback|ui replay|checkpoint|ui recovery|learned skill)\b/i.test(String(objective || ''));
}

export async function runUiHarness(request = {}, opts = {}) {
  const action = String(request.action || request.uiAction || 'ui-status').toLowerCase();
  if (opts.device) session.device = opts.device;
  try {
    if (action === 'ui-status' || action === 'status') return uiHarnessStatus();
    if (action === 'ui-compat' || action === 'compat') {
      if (request.sdk || request.manufacturer) return checkDeviceCompat(request);
      const device = deviceAdapter(request, opts);
      if (opts.device?.props) return checkDeviceCompat({ ...(await opts.device.props()), targetSdk: 28 });
      if (!device.serial) return { ...checkDeviceCompat({ targetSdk: 28 }), blocker: 'device_offline', error: 'No authorized ADB device is connected. Compatibility flags are computed from supplied or default values.' };
      return checkDeviceCompat({ ...(await device.props()), targetSdk: 28 });
    }
    if (action === 'ui-display' || action === 'display') return createBackgroundDisplay(request, opts);
    if (action === 'ui-display-release' || action === 'display-release') return releaseBackgroundDisplay();
    if (action === 'ui-launch' || action === 'launch') return launchOnDisplay(request, opts);
    if (action === 'ui-perceive' || action === 'perceive') return perceiveScreen(request, opts);
    if (action === 'ui-act' || action === 'act') return executeUiAction(request, opts);
    if (action === 'ui-verify' || action === 'verify') return verifyScreen(request, opts);
    if (action === 'ui-preview' || action === 'preview') return capturePreview(request, opts);
    if (action === 'ui-takeover' || action === 'takeover') {
      const takeover = requestTakeover(request.reason || 'owner');
      if (takeover.moveToMain && !opts.device) {
        const device = deviceAdapter(request, opts);
        takeover.move = device.serial ? device.moveTask(session.display.displayId, true) : { ok: false, blocker: 'device_offline' };
      }
      if (opts.device?.moveTask) takeover.move = await opts.device.moveTask(session.display?.displayId, true);
      return takeover;
    }
    if (action === 'ui-handback' || action === 'handback') {
      const handed = handbackControl();
      if (handed.ok && session.display?.displayId && !opts.device) {
        const device = deviceAdapter(request, opts);
        handed.move = device.serial ? device.moveTask(0, false) : { ok: false, blocker: 'device_offline' };
      }
      if (opts.device?.moveTask) handed.move = await opts.device.moveTask(session.display?.displayId, false);
      if (handed.ok) handed.screen = await perceiveScreen(request, opts);
      return handed;
    }
    if (action === 'ui-replay' || action === 'replay') {
      const route = request.route || matchRoute(request.objective || request.goal || '', request.packageName);
      if (!route) return { ok: false, error: 'No matching UI route is stored.' };
      const snapshots = request.snapshots || [];
      if (!snapshots.length) {
        const perceived = await perceiveScreen(request, opts);
        if (perceived.ok) snapshots.push(perceived.snapshot);
      }
      return replayRoute(route, snapshots, request);
    }
    if (action === 'ui-checkpoint' || action === 'checkpoint') {
      const perceived = request.snapshot ? { snapshot: request.snapshot } : await perceiveScreen(request, opts);
      return saveCheckpoint({ ...request, snapshot: perceived.snapshot });
    }
    if (action === 'ui-resume' || action === 'resume') {
      const perceived = await perceiveScreen(request, opts);
      return resumeCheckpoint(request.id || request.checkpointId, perceived.snapshot);
    }
    if (action === 'ui-recover' || action === 'recover') {
      const perceived = request.snapshot ? { ok: true, snapshot: request.snapshot, diagnosis: diagnoseScreen(request.snapshot) } : await perceiveScreen(request, opts);
      return recoverUiFailure({ ...request, snapshot: perceived.snapshot, diagnosis: perceived.diagnosis });
    }
    if (action === 'ui-skill' || action === 'skill') {
      if (request.skillAction === 'save' || request.name && request.markdown) return saveUiSkill(request);
      if (request.skillAction === 'outcome') return recordUiSkillOutcome(request.name, request.outcome);
      return matchUiSkill(request.objective || request.query || '', request.packageName);
    }
    return { ok: false, error: `Unknown UI harness action ${action}.` };
  } finally {
    if (opts.device) session.device = null;
  }
}

export function resetUiHarnessSession() {
  releaseBackgroundDisplay();
  session.control = { state: 'automatic', version: 0, reason: null };
  session.lastSnapshot = null;
  session.lastPreview = null;
  session.device = null;
}

export function uiHarnessCapabilityReport() {
  const status = uiHarnessStatus();
  return {
    ok: true,
    integrated: true,
    evaluationOnly: false,
    present: status.capabilities,
    reused: status.reused,
    androidLimits: [
      'MediaProjection mirrors the default display and is not a background workspace.',
      'Creating a public virtual display for other packages requires authorized ADB shell uid 2000.',
      'Android 12 is required to operate phone apps on a virtual display; Android 14 is recommended for own focus.',
      'A targetSdk 28 app cannot silently host other packages on a hidden display.',
      'Secure windows stay blank by Android policy.',
      'Windows on every display require API 30.',
      'uiautomator dump reads the default display; background-display perception uses the task-scoped UiAutomation inspect helper.',
    ],
    refused: status.notImported,
    runtime: {
      devices: status.devices,
      deviceConnected: status.devices.length > 0,
    },
  };
}
