import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';

function runScript(code, home) {
  const r = spawnSync(process.execPath, ['--input-type=module', '-e', code], {
    cwd: new URL('..', import.meta.url), encoding: 'utf8', timeout: 60000,
    env: { ...process.env, HOME: home, USERPROFILE: home, NOVA_LINK_HOME: join(home, '.nova-cli') },
  });
  assert.equal(r.status, 0, `${r.stderr.slice(0, 1200)}\n${r.stdout.slice(-500)}`);
  return r.stdout;
}

test('jarvis: feeds parse, attribute, cache with TTL and recover from one failure', () => {
  const home = mkdtempSync(join(tmpdir(), 'nova-jarvis-'));
  try {
    const out = runScript(`
      let calls = 0;
      const quake = { metadata: { generated: Date.now() }, features: [ { properties: { mag: 4.2, place: 'Test Ridge', time: Date.now(), url: 'https://example.test/q' }, geometry: { coordinates: [1,2,10] } } ] };
      global.fetch = async (url, opts) => {
        calls++;
        const u = String(url);
        if (u.includes('earthquake.usgs.gov')) return new Response(JSON.stringify(quake), { status: 200 });
        if (u.includes('nhc.noaa.gov')) return new Response(JSON.stringify({ activeStorms: [ { id: 'al012026', name: 'Testy', classification: 'HU', intensity: '80', pressure: '970', latitude: '20.0N', longitude: '60.0W', lastUpdate: '2026-12-21T00:00:00Z' } ] }), { status: 200 });
        if (u.includes('adsb.lol')) return new Response(JSON.stringify({ now: Date.now(), ac: [ { hex: 'abc123', flight: 'NOV1  ', lat: 40.7, lon: -74.0, alt_baro: 30000, gs: 450, track: 90 } ] }), { status: 200 });
        if (u.includes('open-meteo.com')) return new Response(JSON.stringify({ current: { time: '2026-12-21T00:00', temperature_2m: 12.5, wind_speed_10m: 8, weather_code: 1, is_day: 1 } }), { status: 200 });
        if (u.includes('bbci.co.uk')) return new Response('<rss><channel><item><title><![CDATA[World headline one]]></title><link>https://bbc.test/1</link><pubDate>Mon, 21 Dec 2026 00:00:00 GMT</pubDate></item></channel></rss>', { status: 200 });
        if (u.includes('celestrak.org')) return new Response(JSON.stringify([ { OBJECT_NAME: 'ISS (ZARYA)', NORAD_CAT_ID: 25544, EPOCH: '2026-12-21T00:00:00', INCLINATION: 51.6, MEAN_MOTION: 15.5, ECCENTRICITY: 0.0005 } ]), { status: 200 });
        return new Response('nope', { status: 404 });
      };
      const { jarvisAction } = await import('./nova-jarvis.mjs');
      const q1 = await jarvisAction({ action: 'quakes' });
      const q2 = await jarvisAction({ action: 'quakes' });
      const flights = await jarvisAction({ action: 'flights', lat: 40.7, lon: -74.0, radiusNm: 100 });
      const flightsBad = await jarvisAction({ action: 'flights' });
      const weather = await jarvisAction({ action: 'weather', lat: 40.7, lon: -74.0 });
      const news = await jarvisAction({ action: 'news' });
      const sats = await jarvisAction({ action: 'satellites' });
      const storms = await jarvisAction({ action: 'storms' });
      const brief = await jarvisAction({ action: 'brief' });
      const sources = await jarvisAction({ action: 'sources' });
      const status = await jarvisAction({ action: 'status' });
      console.log('JARVIS ' + JSON.stringify({ calls, q1, q2, flights, flightsBad, weather, news, sats, storms, briefLines: brief.lines, briefOk: brief.ok, sourceCount: sources.sources.length, statusOk: status.ok }));
    `, home);
    const line = out.split('\n').find(l => l.startsWith('JARVIS '));
    assert.ok(line, out.slice(-800));
    const r = JSON.parse(line.slice(7));
    assert.equal(r.q1.ok, true);
    assert.equal(r.q1.items[0].mag, 4.2);
    assert.match(r.q1.source.name, /USGS/);
    assert.match(r.q1.source.license, /public domain/i);
    assert.ok(r.q1.fetchedAt && /T/.test(r.q1.fetchedAt));
    assert.equal(r.q1.cached, false);
    assert.equal(r.q2.cached, true, 'second call served from TTL cache');
    assert.equal(r.flights.ok, true);
    assert.equal(r.flights.items[0].flight, 'NOV1');
    assert.equal(r.flightsBad.ok, false, 'flights without coords is rejected honestly');
    assert.equal(r.weather.ok, true);
    assert.equal(r.weather.current.temperatureC, 12.5);
    assert.equal(r.news.items[0].title, 'World headline one');
    assert.equal(r.sats.items[0].name, 'ISS (ZARYA)');
    assert.equal(r.storms.items[0].name, 'Testy');
    assert.equal(r.briefOk, true);
    assert.ok(Array.isArray(r.briefLines) && r.briefLines.length === 3);
    assert.equal(r.sourceCount, 6);
    assert.equal(r.statusOk, true);
    // 6 feeds fetched once each (quakes deduped by cache; brief reuses cache)
    assert.equal(r.calls, 6, 'each feed fetched once — cache prevents duplicate requests');
  } finally { rmSync(home, { recursive: true, force: true }); }
});

test('jarvis: bounded 2-attempt retry, stale-cache fallback reported as stale, unavailable feed reported', () => {
  const home = mkdtempSync(join(tmpdir(), 'nova-jarvis-err-'));
  try {
    const out = runScript(`
      let calls = 0; let fail = false;
      const quake = { features: [ { properties: { mag: 3.0, place: 'X', time: Date.now(), url: 'u' }, geometry: { coordinates: [0,0,5] } } ] };
      global.fetch = async (url) => {
        calls++;
        if (fail) throw new Error('network down');
        if (String(url).includes('earthquake.usgs.gov')) return new Response(JSON.stringify(quake), { status: 200 });
        return new Response('missing', { status: 503 });
      };
      const { jarvisAction } = await import('./nova-jarvis.mjs');
      const first = await jarvisAction({ action: 'quakes' });              // populates cache
      const missing = await jarvisAction({ action: 'storms' });            // unavailable, no cache
      const callsBefore = calls;
      fail = true;
      // make the cache stale by rewriting its fetchedAt (same cache dir the adapter uses)
      const fs = await import('node:fs'); const path = await import('node:path');
      const dir = path.join(process.env.HOME, '.nova-cli', 'cache', 'jarvis');
      for (const f of fs.readdirSync(dir)) {
        const p = path.join(dir, f); const j = JSON.parse(fs.readFileSync(p, 'utf8')); j.fetchedAt = Date.now() - 10 * 60 * 1000; fs.writeFileSync(p, JSON.stringify(j));
      }
      const stale = await jarvisAction({ action: 'quakes' });
      const callsAfter = calls - callsBefore;
      console.log('JARVIS2 ' + JSON.stringify({ firstOk: first.ok, missing, stale, callsAfter }));
    `, home);
    const line = out.split('\n').find(l => l.startsWith('JARVIS2 '));
    assert.ok(line, out.slice(-700));
    const r = JSON.parse(line.slice(8));
    assert.equal(r.firstOk, true);
    assert.equal(r.missing.ok, false);
    assert.match(String(r.missing.error), /503/);
    assert.equal(r.stale.ok, true);
    assert.equal(r.stale.stale, true, 'expired cache served on failure must be flagged stale');
    assert.match(String(r.stale.error), /network down/);
    assert.equal(r.callsAfter, 2, 'exactly two attempts per failed fetch (bounded retry)');
  } finally { rmSync(home, { recursive: true, force: true }); }
});
