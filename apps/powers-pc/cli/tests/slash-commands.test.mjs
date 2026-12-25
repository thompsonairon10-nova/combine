import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

// Isolate all Nova state before importing the CLI module.
const STORE = mkdtempSync(join(tmpdir(), 'nova-slash-audit-'));
process.env.NOVA_LINK_HOME = STORE;
process.env.NOVA_STORE = STORE;

const cli = await import('../nova-powers.mjs');
const { terminalCommandCatalog } = await import('../nova-terminal-catalog.mjs');
const { TOOL_CATALOG } = await import('../nova-tool-catalog.mjs');

const SRC = readFileSync(new URL('../nova-powers.mjs', import.meta.url), 'utf8');

function explicitCmds() {
  const found = new Set();
  for (const m of SRC.matchAll(/cmd === '([a-z0-9_-]+)'/g)) found.add(m[1]);
  for (const m of SRC.matchAll(/cmd === "([a-z0-9_-]+)"/g)) found.add(m[1]);
  return found;
}

test('every catalogued slash command has a dispatch path', () => {
  const explicit = explicitCmds();
  const toolNames = new Set(TOOL_CATALOG.map(([n]) => n));
  const catalog = terminalCommandCatalog();
  assert.ok(catalog.length > 100, `catalog too small: ${catalog.length}`);
  const uncovered = [];
  for (const item of catalog) {
    const cmd = item.command.slice(1);
    if (explicit.has(cmd)) continue;
    if (cmd.startsWith('reverse_') || cmd === 'reverse') continue; // reverse family handler
    if (toolNames.has(cmd)) continue; // generic TOOL_CATALOG fallback
    if (item.kind === 'skill') continue; // skill-name fallback before Unknown command
    uncovered.push(cmd);
  }
  assert.deepEqual(uncovered, [], `commands with no dispatch path: ${uncovered.join(', ')}`);
});

test('key commands dispatch to their named behavior (source anchors)', () => {
  // /agent must NOT fall through to the model picker.
  assert.match(SRC, /if \(cmd === 'agent'\) \{\s*\n\s*console\.log\(`\$\{GR\}Agent mode/);
  // /models family goes to the provider/model handler.
  assert.match(SRC, /cmd === 'models' \|\| cmd === 'm'/);
  // /mode family incl. aliases sets approval mode.
  assert.match(SRC, /cmd === 'mode' \|\| cmd === 'auto'/);
  // Generic tool fallback exists before Unknown command.
  assert.ok(SRC.indexOf('TOOL_CATALOG.some') > -1 && SRC.indexOf('TOOL_CATALOG.some') < SRC.indexOf('Unknown command'));
  // Reverse family dispatched before Unknown command.
  assert.ok(SRC.indexOf("cmd.startsWith('reverse_')") > -1);
  // Skill names dispatch before Unknown command.
  assert.ok(SRC.indexOf('runSkillCommand(skillCmd.name') > -1 && SRC.indexOf('runSkillCommand(skillCmd.name') < SRC.indexOf('Unknown command'));
});

test('skills are slash commands and a video path uses the watch skill', () => {
  const catalog = terminalCommandCatalog();
  assert.ok(catalog.some(item => item.command === '/youtube-content' && item.kind === 'skill'));
  assert.ok(catalog.some(item => item.command === '/watch' && item.kind === 'shortcut'));
  assert.match(SRC, /cmd === 'watch' && isVideoWatchRequest\(rest\)/);
});

test('approvalMode gates consequential actions (review holds, auto runs)', async () => {
  const fakeLLM = async () => { throw new Error('no llm needed'); };
  const vaultGet = { tool: 'vault', action: 'get', name: 'definitely-not-a-real-entry' };

  await cli.handleInput('/mode review');
  const held = await cli.executeAction(vaultGet, fakeLLM, false);
  assert.equal(held.needsApproval, true, `review mode must hold vault access, got: ${JSON.stringify(held).slice(0, 200)}`);

  await cli.handleInput('/mode auto');
  const ran = await cli.executeAction(vaultGet, fakeLLM, false);
  assert.notEqual(ran.needsApproval, true, 'auto mode must not hold vault access');
  assert.match(String(ran.error || ''), /No vault entry/, `expected clean vault miss, got: ${JSON.stringify(ran).slice(0, 200)}`);

  // Restore a clean default for any later tests in this process.
  await cli.handleInput('/mode auto');
});

test('approval mode persists to disk and status bar shows it', async () => {
  await cli.handleInput('/mode review');
  // nova-powers.mjs STORE honors NOVA_STORE (set to the temp STORE
  // above), falling back to ~/.nova-cli — read the persisted file there.
  const persisted = JSON.parse(readFileSync(join(process.env.NOVA_STORE || join(process.env.HOME, '.nova-cli'), 'approval-mode.json'), 'utf8'));
  assert.equal(persisted.mode, 'review');
  assert.match(cli.statusBarText({ model: 'x', health: {} }), /REVIEW/);
  await cli.handleInput('/mode auto');
  assert.match(cli.statusBarText({ model: 'x', health: {} }), /AUTO-APPROVAL/);
});

test.after(() => {
  rmSync(STORE, { recursive: true, force: true });
});
