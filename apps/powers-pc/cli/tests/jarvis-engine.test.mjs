import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';
import { parseJarvisCommand, briefingSpeech, DEFAULT_CONTEXT, SIMULATED_LABELS } from '../nova-jarvis-commands.mjs';

test('jarvis commands: natural-language place, layers, styles and context merge', () => {
  const tokyo = parseJarvisCommand('take me to Tokyo');
  assert.equal(tokyo.ok, true);
  assert.equal(tokyo.kind, 'command');
  assert.ok(Math.abs(tokyo.view.camera.lat - 35.6762) < 0.01);
  assert.ok(Math.abs(tokyo.view.camera.lon - 139.6503) < 0.01);
  assert.match(tokyo.say, /Tokyo/i);

  const layers = parseJarvisCommand('show flights and satellites, earthquakes');
  assert.equal(layers.ok, true);
  assert.deepEqual([...layers.view.layers].sort(), ['earthquakes', 'flights', 'satellites']);

  const off = parseJarvisCommand('turn off flights and hide earthquakes', layers.context);
  assert.equal(off.ok, true);
  assert.deepEqual(off.view.layers, ['satellites']);

  const nv = parseJarvisCommand('switch to night vision', layers.context);
  assert.equal(nv.view.style, 'surveillance');
  assert.match(nv.simulated, /SIMULATED/);
  assert.match(nv.simulated, /Night vision/i);
  assert.equal(SIMULATED_LABELS.surveillance.includes('SIMULATED'), true);

  const thermal = parseJarvisCommand('thermal mode and satellite imagery', nv.context);
  assert.equal(thermal.view.style, 'thermal');
  assert.equal(thermal.view.map, 'esri-imagery');
  assert.match(thermal.say, /simulated/i);

  const normal = parseJarvisCommand('normal vision', thermal.context);
  assert.equal(normal.view.style, 'normal');

  const zoomed = parseJarvisCommand('zoom in', tokyo.context);
  assert.ok(zoomed.view.camera.altitude_m < tokyo.view.camera.altitude_m);

  const reset = parseJarvisCommand('reset globe', { lat: 10, lon: 10, altitude_m: 5000, layers: ['flights'], style: 'thermal' });
  assert.equal(reset.view.camera.altitude_m, 15000000);
  assert.deepEqual(reset.view.layers, []);
  assert.equal(reset.view.style, 'thermal');
});

test('jarvis commands: follow, simulated cockpit, brief and honest unknown', () => {
  const noCockpit = parseJarvisCommand('enter cockpit');
  assert.equal(noCockpit.ok, true);
  assert.match(noCockpit.say, /tracked aircraft/i);

  const follow = parseJarvisCommand('follow aircraft abc123');
  assert.equal(follow.ok, true);
  assert.deepEqual(follow.view.follow, { kind: 'aircraft', id: 'abc123' });
  assert.ok(follow.view.layers.includes('flights'));

  const cockpit = parseJarvisCommand('enter cockpit', follow.context);
  assert.equal(cockpit.cockpit, true);
  assert.deepEqual(cockpit.view.follow, { kind: 'aircraft', id: 'abc123', cockpit: true });
  assert.match(cockpit.say, /simulated cockpit/i);

  const exit = parseJarvisCommand('exit cockpit', cockpit.context);
  assert.equal(exit.view.follow, undefined);

  const brief = parseJarvisCommand('give me the intel briefing');
  assert.equal(brief.kind, 'brief');
  assert.equal(brief.effects.briefing, true);

  const unknown = parseJarvisCommand('make me a sandwich');
  assert.equal(unknown.ok, false);
  assert.equal(unknown.view, undefined);

  const fromContext = parseJarvisCommand('show weather', { lat: 30, lon: -97, layers: ['flights'], style: 'normal' });
  assert.equal(fromContext.view.camera.lat, 30);
  assert.ok(fromContext.view.layers.includes('flights'));
  assert.ok(fromContext.view.layers.includes('weather-radar'));
  assert.ok(fromContext.view.layers.includes('weather-cyclones'));
  assert.equal(DEFAULT_CONTEXT.map, 'esri-imagery');

  const speech = briefingSpeech({ lines: ['Quakes (USGS, live): 3 M2.5+ in the last day — top: M4.0 Test'] });
  assert.match(speech, /^Live intelligence brief\./);
});

test('jarvis engine: command spool persists sequence and reads after cursor', () => {
  const home = mkdtempSync(join(tmpdir(), 'nova-jarvis-engine-'));
  try {
    const code = `
      const eng = await import('./nova-jarvis-engine.mjs');
      const a = eng.appendCommand({ text: 'take me to Tokyo', parsed: { ok: true }, source: 'test', say: 'Flying to Tokyo.' });
      const b = eng.appendCommand({ text: 'show flights', parsed: { ok: true }, source: 'test', say: 'Layers on.' });
      const all = eng.readCommands(0);
      const afterA = eng.readCommands(a.seq);
      const h = await eng.healthEngine();
      const mcpUnknown = await eng.callMcpTool({ server: 'missing-server', tool: 'x' });
      console.log('ENGINE ' + JSON.stringify({ aSeq: a.seq, bSeq: b.seq, allCount: all.commands.length, allSeq: all.seq, afterCount: afterA.commands.length, afterText: afterA.commands[0]?.text, running: h.running, installed: h.installed, license: h.license, commitPinned: h.pinnedCommit, mcpUnknownOk: mcpUnknown.ok }));
    `;
    const r = spawnSync(process.execPath, ['--input-type=module', '-e', code], {
      cwd: new URL('..', import.meta.url), encoding: 'utf8', timeout: 60000,
      env: { ...process.env, HOME: home, USERPROFILE: home, NOVA_LINK_HOME: join(home, '.nova-cli') },
    });
    assert.equal(r.status, 0, r.stderr.slice(0, 1200));
    const line = r.stdout.split('\n').find((l) => l.startsWith('ENGINE '));
    assert.ok(line, r.stdout.slice(-500));
    const out = JSON.parse(line.slice(7));
    assert.equal(out.aSeq, 1);
    assert.equal(out.bSeq, 2);
    assert.equal(out.allCount, 2);
    assert.equal(out.allSeq, 2);
    assert.equal(out.afterCount, 1);
    assert.equal(out.afterText, 'show flights');
    assert.equal(out.running, false);
    assert.equal(out.installed, false);
    assert.equal(out.license, 'MIT');
    assert.ok(out.commitPinned && out.commitPinned.length === 40);
    assert.equal(out.mcpUnknownOk, false);
  } finally { rmSync(home, { recursive: true, force: true }); }
});
