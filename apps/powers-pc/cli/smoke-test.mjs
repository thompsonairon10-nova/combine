// Offline smoke checks for Nova Powers. Run with: npm test
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync, writeFileSync, mkdirSync, readdirSync, chmodSync, existsSync } from 'node:fs';
import { tmpdir, homedir } from 'node:os';
import { join } from 'node:path';

const temp = mkdtempSync(join(tmpdir(), 'nova-powers-smoke-'));
process.env.NOVA_UI_HISTORY_HOME = join(temp, 'ui-sessions');
process.env.NOVA_SKILLS_DIR = join(temp, 'skills');
process.env.NOVA_PROJECTS_DIR = join(temp, 'projects');
let failures = 0;
const check = (name, fn) => {
  try { fn(); console.log(`PASS ${name}`); }
  catch (error) { failures++; console.error(`FAIL ${name} — ${error?.message || error}`); }
};
const checkAsync = async (name, fn) => {
  try { await fn(); console.log(`PASS ${name}`); }
  catch (error) { failures++; console.error(`FAIL ${name} — ${error?.message || error}`); }
};

try {
  await checkAsync('core module loads without starting services', async () => { await import('./nova-powers.mjs'); });
  await checkAsync('terminal theme: banner, logo art, abort detection', async () => {
    const theme = await import('./nova-powers.mjs');
    const wide = theme.novaBannerPlainLines(140);
    assert.equal(wide.length, 5);
    assert.ok(wide.every(l => l.length > 80 && l.length <= 140), 'banner rows within width');
    assert.ok(wide[0].includes('█'), 'banner is block art');
    assert.deepEqual(theme.novaBannerPlainLines(60), ['N O V A - P O W E R S']);
    assert.deepEqual(theme.novaBannerPlainLines(10), ['NOVA-POWERS']);
    const cliSrc = readFileSync(new URL('./nova-powers.mjs', import.meta.url), 'utf8');
    assert.match(cliSrc, /const STY_BODY = tc\(192, 132, 252\)/, 'Powers CLI body is purple (owner visibility)');
    assert.match(cliSrc, /const STY_NOVA = tc\(250, 204, 21\)/, 'Powers CLI label stays yellow (intended design preserved)');
    const fancyCss = readFileSync(new URL('./nova-powers-ui/style-h.html', import.meta.url), 'utf8');
    assert.match(fancyCss, /\.body\{color:#c084fc;/, 'web Powers body is purple');
    assert.match(fancyCss, /\.msg \.who \.n\{color:#e9d5ff\}/, 'web Powers label is bright purple');
    const { NOVA_LOGO_ART_LINES, NOVA_LOGO_WIDTH } = await import('./nova-logo-art.mjs');
    const strip = s => s.replace(/\x1b\[[0-9;]*m/g, '');
    assert.ok(NOVA_LOGO_ART_LINES.length >= 10, 'logo art present');
    assert.ok(NOVA_LOGO_ART_LINES.every(l => strip(l).length === NOVA_LOGO_WIDTH), 'logo lines padded to one width');
    assert.ok(NOVA_LOGO_ART_LINES.join('').includes('▀'), 'logo uses half-blocks');
    assert.equal(theme.isAbortError(Object.assign(new Error('x'), { name: 'AbortError' })), true);
    assert.equal(theme.isAbortError(new Error('Interrupted by a new message.')), true);
    assert.equal(theme.isAbortError(new Error('model returned no message')), false);
    assert.equal(theme.isRefusalReply("I can't open that app for you."), true);
    assert.equal(theme.isRefusalReply("Unfortunately, I am unable to run that."), true);
    assert.equal(theme.isRefusalReply("As an AI, I cannot do that."), true);
    assert.equal(theme.isRefusalReply("Type /agent and ask again in a new session."), true);
    assert.equal(theme.isRefusalReply("Done — the file was updated and the tests pass."), false);
    assert.equal(theme.isRefusalReply("The command ran and exited with code 1; output follows."), false);
    assert.equal(theme.isCompletionClaim("Done — the file was deleted."), true);
    assert.equal(theme.isCompletionClaim("Created the file successfully."), true);
    assert.equal(theme.isCompletionClaim("The test exited with code 1."), false);
    const blocker = theme.professionalBlocker();
    assert.ok(!/sorry|as an ai|can '?t|cannot/i.test(blocker), 'blocker line carries no refusal language');
    assert.match(blocker, /nothing was changed/i);
    const listed = await theme.executeAction({ tool: 'list_tools' }, async () => { throw new Error('no llm needed'); });
    for (const raw of listed.tools || []) {
      const base = String(raw).split('/')[0].split(' ')[0].split('(')[0].trim();
      if (base) assert.notEqual(theme.toolIcon(base), '🔧', `tool ${base} needs a related icon`);
    }
    assert.equal(theme.toolIcon('search_resources'), '🔍');
    assert.equal(theme.toolIcon('remote_connect'), '🌐');
    assert.equal(theme.toolIcon('absorb_skill'), '📚');
    assert.equal(theme.spinnerFrame(0), theme.SPINNER_FRAMES[0]);
    assert.notEqual(theme.spinnerFrame(0), theme.spinnerFrame(80));
    assert.equal(theme.spinnerFrame(800), theme.SPINNER_FRAMES[0]);
    assert.equal(theme.planFlowLine({ steps: [] }), '');
    const flow = theme.planFlowLine({ steps: [{ id: 1, text: 'Write file', done: true }, { id: 2, text: 'Verify', done: false }, { id: 3, text: 'Report', done: false }] });
    assert.match(flow, /^1\/3 done · 2 remaining/);
    assert.match(flow, /☑ 1\. Write file ✓/);
    assert.match(flow, /▶ 2\. Verify/);
    const bar = theme.statusBarText({ model: 'muse-ember', ctxPct: 12, elapsedSecs: 125, health: { mcp: true, ui: false, stream: null } });
    assert.match(bar, /muse-ember/);
    assert.match(bar, /ctx 12%/);
    assert.match(bar, /02:05/);
    assert.match(bar, /GOD_MODE/);
    assert.match(bar, /MCP ● UI ○ stream …/);
    assert.equal(theme.completionState({ actionsRun: 0 }), 'COMPLETE');
    assert.equal(theme.completionState({ actionsRun: 2, lastMutatingAction: 2, lastVerifiedAction: 0 }), 'IMPLEMENTED');
    assert.equal(theme.completionState({ actionsRun: 3, lastMutatingAction: 2, lastVerifiedAction: 3, plan: { steps: [{ done: true }, { done: false }] } }), 'PARTIALLY_VERIFIED');
    assert.equal(theme.completionState({ actionsRun: 3, lastMutatingAction: 2, lastVerifiedAction: 3, plan: { steps: [{ done: true }] } }), 'COMPLETE');
    assert.equal(theme.completionState({ blocked: true, actionsRun: 2 }), 'BLOCKED');
    assert.equal(theme.destructiveCommandText('echo "sudo is great"'), '');
    assert.ok(theme.destructiveCommandText('rm -rf /tmp/x'));
    assert.ok(theme.destructiveCommandText('cd /tmp && rm -rf y'));
    assert.equal(theme.phoneGrantAllows(Date.now() + 1000, 0), true);
    assert.equal(theme.phoneGrantAllows(Date.now() + 1000, 20), false);
    assert.equal(theme.phoneGrantAllows(Date.now() - 1000, 0), false);
  });
  await checkAsync('browser module loads without opening a browser', async () => { await import('./nova-browser.mjs'); });
  await checkAsync('UI module loads without binding a port', async () => { await import('./nova-powers-ui/fancy-server.mjs'); });
  const { SisterTools, defaultShell, isGodMode, resourceSearchPlan, parseSkillFrontmatter, skillSearchPlan, parseTailscaleStatus, parseAdbDevices, pruneOldestFiles } = await import('./nova-tools.mjs');
  check('diagnostic parser extracts file, line, and column', () => {
    const locations = SisterTools.parse_error_locations('src\\app.ts:18:7: error TS1005');
    assert.equal(locations[0]?.file, 'src\\app.ts');
    assert.equal(locations[0]?.line, 18);
    assert.equal(locations[0]?.column, 7);
  });
  check('diagnostic parser handles Python tracebacks', () => {
    const locations = SisterTools.parse_error_locations('  File "worker.py", line 42, in run');
    assert.equal(locations[0]?.file, 'worker.py');
    assert.equal(locations[0]?.line, 42);
  });
  check('diagnostic parser handles TypeScript, Gradle, and Android paths with spaces', () => {
    const locations = SisterTools.parse_error_locations([
      'src/client code/app.ts(18,7): error TS1005',
      'e: file:///C:/work area/mobile/src/Main.kt: (71, 4): Unresolved reference',
      'at com.example.Main.run(Main Activity.java:29)',
    ].join('\n'));
    assert.equal(locations[0]?.file, 'src/client code/app.ts');
    assert.equal(locations[0]?.line, 18);
    assert.equal(locations[0]?.column, 7);
    assert.equal(locations[1]?.file, 'C:/work area/mobile/src/Main.kt');
    assert.equal(locations[1]?.line, 71);
    assert.equal(locations[1]?.column, 4);
    assert.equal(locations[2]?.file, 'Main Activity.java');
    assert.equal(locations[2]?.line, 29);
  });
  await checkAsync('file edit previews do not change source', async () => {
    const path = join(temp, 'preview.txt');
    writeFileSync(path, 'before\n', 'utf8');
    const writePreview = await SisterTools.write_file(path, 'after\n', { preview:true });
    assert.equal(writePreview.preview, true);
    assert.match(writePreview.diff, /-before/);
    assert.equal(readFileSync(path, 'utf8'), 'before\n');
    const editPreview = await SisterTools.edit_file(path, 'before', 'changed', { preview:true });
    assert.equal(editPreview.preview, true);
    assert.match(editPreview.diff, /\+changed/);
    assert.equal(readFileSync(path, 'utf8'), 'before\n');
  });

  const { NovaUiSessions } = await import('./nova-ui-session-store.mjs');
  const id = '12345678-1234-1234-1234-123456789abc';
  await checkAsync('UI chat history saves and restores safe transcript', async () => {
    const saved = NovaUiSessions.save(id, [
      { role: 'system', content: 'internal prompt' },
      { role: 'user', content: 'hello' },
      { role: 'assistant', content: '```action {"tool":"run_command"}```' },
      { role: 'user', content: 'TOOL_RESULT (run_command): private output' },
      { role: 'assistant', content: 'Hi. Authorization: Bearer abcdefghijklmnop' },
    ], value => SisterTools._redact(value), { id:'run-1', at:new Date().toISOString(), status:'done', events:[{type:'result',tool:'verify',ok:true,at:new Date().toISOString()}] });
    assert.equal(saved.ok, true);
    const restored = NovaUiSessions.get(id);
    assert.deepEqual(restored?.messages.map(message => message.role), ['user', 'assistant']);
    assert.equal(restored?.messages[0]?.content, 'hello');
    assert.match(restored?.messages[1]?.content || '', /\[redacted\]/);
    assert.equal(NovaUiSessions.latest()?.id, id);
    assert.equal(NovaUiSessions.latest()?.runs?.[0]?.events?.[0]?.tool, 'verify');
  });
  const { NovaProcesses } = await import('./nova-process-manager.mjs');
  check('process manager rejects an empty launch and reports an empty list', () => {
    assert.equal(NovaProcesses.start({}).ok, false);
    assert.deepEqual(NovaProcesses.status().processes, []);
  });
  check('default shell matches platform', () => {
    const sh = defaultShell();
    assert.equal(typeof sh, 'string');
    assert.ok(sh.length > 0);
    if (process.platform === 'win32') assert.equal(sh, 'powershell.exe');
    else assert.notEqual(sh, 'powershell.exe');
  });
  check('god mode is always on in the runtime (no toggle/env off-ramp)', () => {
    delete process.env.NOVA_GOD_MODE;
    assert.equal(isGodMode(), true);
    process.env.NOVA_GOD_MODE = '0';
    assert.equal(isGodMode(), true);
    process.env.NOVA_GOD_MODE = '1';
    assert.equal(isGodMode(), true);
    delete process.env.NOVA_GOD_MODE;
  });
  check('resource search plan covers web/youtube/github/x', () => {
    const plan = resourceSearchPlan('node test runner');
    assert.deepEqual(plan.map(p => p.source), ['web', 'youtube', 'github', 'x']);
    assert.match(plan[1].query, /^site:youtube\.com /);
    assert.match(plan[3].query, /^site:x\.com /);
  });
  check('skill frontmatter + search plan parsers', () => {
    const parsed = parseSkillFrontmatter('---\nname: demo-skill\ndescription: "Demo skill"\nversion: 1.0.0\n---\n# Body\n');
    assert.equal(parsed.meta.name, 'demo-skill');
    assert.equal(parsed.meta.description, 'Demo skill');
    assert.match(parsed.body, /# Body/);
    assert.deepEqual(skillSearchPlan('video tools').map(s => s.source), ['local', 'github', 'web']);
    const ts = parseTailscaleStatus(JSON.stringify({ Self: { HostName: 'mac', DNSName: 'mac.tailnet.ts.net.', OS: 'macOS', TailscaleIPs: ['100.1.1.1'] }, Peer: { x: { HostName: 'pc', DNSName: 'pc.tailnet.ts.net.', OS: 'windows', Online: true, TailscaleIPs: ['100.1.1.2'] } } }));
    assert.equal(ts.self.dns, 'mac.tailnet.ts.net');
    assert.equal(ts.peers[0].online, true);
    assert.deepEqual(parseAdbDevices('List of devices attached\nemulator-5554\tdevice\n192.168.1.9:5555\toffline\n'), [
      { serial: 'emulator-5554', state: 'device' },
      { serial: '192.168.1.9:5555', state: 'offline' },
    ]);
  });
  await checkAsync('form sensitivity + card rendering', async () => {
    const b = await import('./nova-browser.mjs');
    assert.equal(b.isSensitiveField({ label: 'Password', type: 'password' }), true);
    assert.equal(b.isSensitiveField({ label: 'Email', type: 'email' }), false);
    assert.equal(b.isSensitiveField({ label: 'Card number', type: 'text', autocomplete: 'cc-number' }), true);
    const txt = b.buildFormCardText({ title: 'Checkout', url: 'https://example.test/pay', fields: [
      { label: 'Name', type: 'text', value: 'Ada', filled: true, needsApproval: false },
      { label: 'Password', type: 'password', value: '••••••', filled: false, needsApproval: true },
    ] });
    assert.match(txt, /FORM CARD/);
    assert.match(txt, /needs your approval/);
  });
  await checkAsync('skill absorb + session harvest + local search round-trip', async () => {
    const incoming = join(temp, 'incoming-skill.md');
    writeFileSync(incoming, '---\nname: incoming-skill\ndescription: "Absorbed in smoke"\n---\n# Incoming\nDo the thing.\n', 'utf8');
    const absorbed = await SisterTools.absorb_skill(incoming);
    assert.equal(absorbed.ok, true);
    assert.equal(absorbed.name, 'incoming-skill');
    assert.match(SisterTools.load_skill('incoming-skill').skill || '', /Absorbed in smoke/);
    const harvested = await SisterTools.harvest_session_skill('session-route-test', { description: 'Route taken in smoke', steps: ['Read the input', 'Transform it', 'Verify by reading back'], tools_used: ['read_file', 'write_file'] });
    assert.equal(harvested.ok, true);
    assert.match(SisterTools.load_skill('session-route-test').skill || '', /## Route/);
    const found = await SisterTools.search_skills('session route', { localOnly: true });
    assert.ok((found.results || []).some(r => r.name === 'session-route-test'), 'local search finds harvested skill');
  });
  await checkAsync('deep audit finds gaps/secrets/hidden/inaccessible + disk prune', async () => {
    const tree = join(temp, 'audit-tree');
    mkdirSync(join(tree, '.hidden-secret'), { recursive: true });
    mkdirSync(join(tree, 'locked'), { recursive: true });
    writeFileSync(join(tree, 'a.mjs'), "import './missing.mjs';\n// TODO fix this\n", 'utf8');
    writeFileSync(join(tree, '.hidden-secret', 'note.txt'), 'hidden\n', 'utf8');
    const fake = 'sk-or-v1-' + 'a'.repeat(64);
    writeFileSync(join(tree, 'secret.txt'), `key=${fake}\n`, 'utf8');
    writeFileSync(join(tree, '.env'), 'FOO=bar\n', 'utf8');
    try { chmodSync(join(tree, 'locked'), 0o000); } catch {}
    try {
      const r = await SisterTools.deep_audit({ path: tree });
      assert.equal(r.ok, true);
      assert.ok((r.brokenImports || []).some(b => b.spec === './missing.mjs'));
      assert.ok((r.todos || []).some(t => t.count >= 1));
      assert.ok((r.secrets || []).some(s => s.type === 'openrouter-key' && s.tail === 'aaaa'));
      assert.ok(!JSON.stringify(r).includes(fake), 'secret never printed in full');
      assert.ok((r.hiddenFolders || []).some(p => p.includes('.hidden-secret')));
      assert.ok((r.envFiles || []).some(p => p.endsWith('.env')));
      if (process.platform !== 'win32' && process.getuid?.() !== 0) {
        assert.ok((r.inaccessible || []).some(p => String(p.path).includes('locked')), 'locked folder reported inaccessible');
      }
    } finally {
      try { chmodSync(join(tree, 'locked'), 0o755); } catch {}
    }
    const pdir = join(temp, 'prune-dir');
    mkdirSync(pdir, { recursive: true });
    for (let i = 0; i < 5; i++) writeFileSync(join(pdir, `f${i}.txt`), 'x'.repeat(10), 'utf8');
    const pruned = pruneOldestFiles(pdir, { keep: 2, maxBytes: 1024 * 1024 });
    assert.equal(pruned.removed, 3);
    assert.equal(readdirSync(pdir).length, 2);
    const ds = await SisterTools.disk_status({});
    assert.equal(typeof ds.volume.freeBytes, 'number');
    assert.ok(Array.isArray(ds.dirs));
  });
  await checkAsync('self-upgrade approval holds (absorb/evolve/install/self-heal)', async () => {
    const pw = await import('./nova-powers.mjs');
    await pw.handleInput('/mode review'); // holds fire in review mode (auto bypasses)
    const noLlm = async () => { throw new Error('no llm needed'); };
    const a1 = await pw.executeAction({ tool: 'absorb_skill', source: 'https://example.com/SKILL.md', name: 'approval-gate-test' }, noLlm);
    assert.equal(a1.needsApproval, true);
    assert.equal(a1.upgradeCard.kind, 'absorb_skill');
    const a2 = await pw.executeAction({ tool: 'evolve_tool', name: 'approvalGateSentinelTool', code: 'export function approvalGateSentinelTool(){return 1;}' }, noLlm);
    assert.equal(a2.needsApproval, true);
    assert.equal(existsSync(join(homedir(), '.nova-cli', 'evolved_tools', 'approvalGateSentinelTool.mjs')), false);
    const a3 = await pw.executeAction({ tool: 'self_heal', action: 'repair', file: 'nova-tools.mjs' }, noLlm);
    assert.equal(a3.needsApproval, true);
    const a4 = await pw.executeAction({ tool: 'install_repo', url: 'owner/repo' }, noLlm);
    assert.equal(a4.needsApproval, true);
  });
  await checkAsync('consequential-action approval holds (phone/destructive/github/vault)', async () => {
    const pw = await import('./nova-powers.mjs');
    const noLlm = async () => { throw new Error('no llm needed'); };
    const h1 = await pw.executeAction({ tool: 'phone_link', action: 'tap', x: 10, y: 20 }, noLlm);
    assert.equal(h1.needsApproval, true);
    assert.equal(h1.approvalCard.kind, 'phone_link:tap');
    const h2 = await pw.executeAction({ tool: 'run_command', cmd: 'rm -rf /tmp/nova-should-not-run' }, noLlm);
    assert.equal(h2.needsApproval, true);
    const h3 = await pw.executeAction({ tool: 'github', action: 'create_issue', repo: 'o/r' }, noLlm);
    assert.equal(h3.needsApproval, true);
    const h4 = await pw.executeAction({ tool: 'vault', action: 'get', name: 'test-secret' }, noLlm);
    assert.equal(h4.needsApproval, true);
    const ok1 = await pw.executeAction({ tool: 'run_command', cmd: 'echo approval-gate-ok' }, noLlm);
    assert.equal(ok1.ok, true);
    assert.match(String(ok1.output || ''), /approval-gate-ok/);
    const tr = await pw.executeAction({ tool: 'transcribe_audio', path: '/nonexistent/nova-missing.wav' }, noLlm);
    assert.equal(tr.ok, false);
    // Auto-approval (full access): the same consequential actions run
    // without a hold; hard safety blocks (signing material) still apply.
    await pw.handleInput('/mode auto');
    const autoVault = await pw.executeAction({ tool: 'vault', action: 'get', name: 'definitely-not-a-real-entry' }, noLlm);
    assert.notEqual(autoVault.needsApproval, true);
    assert.match(String(autoVault.error || ''), /No vault entry/);
  });
  await checkAsync('project workspace init/checkpoint/learn/resume round-trip', async () => {
    const init = await SisterTools.project_init('smoke-project', { goal: 'Smoke project', steps: ['Write', 'Verify'], acceptance: ['file exists'] });
    assert.equal(init.ok, true);
    assert.equal(init.existed, false);
    const again = await SisterTools.project_init('smoke-project', {});
    assert.equal(again.existed, true);
    const cp = await SisterTools.project_checkpoint('smoke-project', { note: 'milestone 1', state: 'VERIFYING' });
    assert.equal(cp.ok, true);
    const learned = await SisterTools.project_learn('smoke-project', { problem: 'Missing file', rootCause: 'Deleted', fix: 'Recreated and read back', failedApproaches: ['Blind retry'], evidence: ['read-back ok'], versions: { node: '22' } });
    assert.equal(learned.ok, true);
    const resumed = await SisterTools.project_resume('smoke-project');
    assert.equal(resumed.ok, true);
    assert.equal(resumed.workstate.state, 'VERIFYING');
    assert.ok((resumed.learnedSolutionsIndex || []).some(e => String(e.problem).includes('Missing file')));
    assert.ok(resumed.latestCheckpoint);
  });
  const { NovaDebugger } = await import('./nova-debugger.mjs');
  await checkAsync('debugger listing and unknown-session errors are safe', async () => {
    assert.deepEqual(NovaDebugger.list().sessions, []);
    assert.equal((await NovaDebugger.command('missing','status')).ok, false);
  });
} finally {
  try { rmSync(temp, { recursive: true, force: true }); } catch {}
  delete process.env.NOVA_UI_HISTORY_HOME;
}

console.log(failures ? `\nSMOKE FAILED (${failures})` : '\nSMOKE OK');
process.exitCode = failures ? 1 : 0;
