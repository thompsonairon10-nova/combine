// Shared JARVIS capability adapter for Nova-Powers (God's Eye / live public intel).
// Phase 2 of the JARVIS integration: free, keyless public feeds only, each result
// carries its source attribution + freshness, disk-cached with TTL per feed,
// bounded retry (2 attempts = Nova's two-failure rule) with stale-cache fallback.
// One shared service inside the existing Nova-Powers worker — nothing is duplicated.
import { mkdirSync, readFileSync, writeFileSync, renameSync, readdirSync, unlinkSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { homedir } from 'node:os';
import { createHash } from 'node:crypto';

const HOME = homedir();
const CACHE_DIR = join(HOME, '.nova-cli', 'cache', 'jarvis');
const UA = 'Nova-Jarvis/1.0 (nova-powers personal assistant)';

export const SOURCES = {
  quakes: {
    name: 'USGS Earthquake Hazards', url: 'https://earthquake.usgs.gov/earthquakes/feed/v1.0/summary/2.5_day.geojson',
    ttlMs: 5 * 60_000, license: 'USGS public domain',
  },
  storms: {
    name: 'NOAA NHC current storms', url: 'https://www.nhc.noaa.gov/CurrentStorms.json',
    ttlMs: 10 * 60_000, license: 'NOAA public domain',
  },
  flights: {
    name: 'adsb.lol point API', url: 'https://api.adsb.lol/v2/point/{lat}/{lon}/{radiusNm}',
    ttlMs: 30_000, license: 'adsb.lol open data (ODbL) — attribution required',
  },
  weather: {
    name: 'Open-Meteo', url: 'https://api.open-meteo.com/v1/forecast',
    ttlMs: 10 * 60_000, license: 'Open-Meteo CC BY 4.0 — attribution required',
  },
  news: {
    name: 'BBC News World RSS', url: 'https://feeds.bbci.co.uk/news/world/rss.xml',
    ttlMs: 10 * 60_000, license: 'BBC RSS — attribution to BBC News',
  },
  satellites: {
    name: 'CelesTrak GP (stations)', url: 'https://celestrak.org/NORAD/elements/gp.php?GROUP=stations&FORMAT=json',
    ttlMs: 6 * 3600_000, license: 'CelesTrak public data',
  },
};

const sha = (s) => createHash('sha256').update(String(s)).digest('hex').slice(0, 40);
const cacheFile = (key) => join(CACHE_DIR, sha(key) + '.json');

function readCache(key) {
  try { return JSON.parse(readFileSync(cacheFile(key), 'utf8')); } catch { return null; }
}
function writeCache(key, value) {
  try {
    mkdirSync(CACHE_DIR, { recursive: true, mode: 0o700 });
    const f = cacheFile(key);
    const tmp = f + '.' + process.pid + '.' + Date.now() + '.tmp';
    writeFileSync(tmp, JSON.stringify(value), { mode: 0o600 });
    renameSync(tmp, f);
  } catch {}
}

export async function fetchWithRetry(url, { attempts = 2, timeoutMs = 8000, fetchImpl = globalThis.fetch } = {}) {
  let lastErr;
  for (let i = 0; i < attempts; i++) {
    try {
      const res = await fetchImpl(url, { headers: { 'user-agent': UA, accept: 'application/json, text/xml, */*' }, signal: AbortSignal.timeout(timeoutMs) });
      if (!res.ok) throw new Error('HTTP ' + res.status);
      return await res.text();
    } catch (e) { lastErr = e; }
  }
  throw lastErr || new Error('fetch failed');
}

function sourceMeta(id, extra = {}) {
  const s = SOURCES[id];
  return { id, name: s.name, url: s.url, license: s.license, ...extra };
}

async function feed(id, key, url, parse, opts = {}) {
  const ttlMs = opts.ttlMs || SOURCES[id]?.ttlMs || 60_000;
  const cached = readCache(key);
  const now = Date.now();
  if (cached && now - cached.fetchedAt < ttlMs) {
    return { ...cached.payload, ok: true, cached: true, stale: false, fetchedAt: new Date(cached.fetchedAt).toISOString(), ageMs: now - cached.fetchedAt, source: sourceMeta(id, { url }) };
  }
  try {
    const text = await fetchWithRetry(url, opts);
    const payload = parse(text);
    writeCache(key, { fetchedAt: Date.now(), payload });
    return { ...payload, ok: true, cached: false, stale: false, fetchedAt: new Date().toISOString(), ageMs: 0, source: sourceMeta(id, { url }) };
  } catch (e) {
    const msg = String(e?.message || e).slice(0, 200);
    if (cached) {
      // stale-on-error fallback: report the cached read honestly as STALE.
      return { ...cached.payload, ok: true, cached: true, stale: true, error: msg, fetchedAt: new Date(cached.fetchedAt).toISOString(), ageMs: now - cached.fetchedAt, source: sourceMeta(id, { url }) };
    }
    return { ok: false, cached: false, stale: false, error: msg, source: sourceMeta(id, { url }) };
  }
}

function parseQuakes(text) {
  const j = JSON.parse(text);
  const feats = Array.isArray(j?.features) ? j.features : [];
  const items = feats.slice(0, 50).map((f) => ({
    mag: f?.properties?.mag, place: f?.properties?.place,
    time: f?.properties?.time ? new Date(f.properties.time).toISOString() : null,
    depthKm: Array.isArray(f?.geometry?.coordinates) ? f.geometry.coordinates[2] : null,
    url: f?.properties?.url || null,
  }));
  return { count: feats.length, items, feedUpdated: j?.metadata?.generated ? new Date(j.metadata.generated).toISOString() : null };
}

function parseStorms(text) {
  const j = JSON.parse(text);
  const arr = Array.isArray(j?.activeStorms) ? j.activeStorms : (Array.isArray(j) ? j : []);
  const items = arr.map((s) => ({
    id: s?.id ?? null, name: s?.name ?? null, classification: s?.classification ?? null,
    intensity: s?.intensity ?? null, pressure: s?.pressure ?? null,
    latitude: s?.latitude ?? null, longitude: s?.longitude ?? null,
    movementDir: s?.movementDir ?? null, movementSpeed: s?.movementSpeed ?? null,
    lastUpdate: s?.lastUpdate ?? null,
  }));
  return { count: items.length, items };
}

function parseFlights(text) {
  const j = JSON.parse(text);
  const ac = Array.isArray(j?.ac) ? j.ac : [];
  const items = ac.slice(0, 40).map((a) => ({
    hex: a?.hex ?? null, flight: String(a?.flight ?? '').trim() || null, lat: a?.lat ?? null, lon: a?.lon ?? null,
    altBaro: a?.alt_baro ?? null, groundSpeed: a?.gs ?? null, track: a?.track ?? null, squawk: a?.squawk ?? null,
    registered: a?.r ?? null, owner: a?.ownOp ?? null,
  }));
  return { count: ac.length, items, snapshotTime: j?.now ? new Date(j.now).toISOString() : null };
}

function parseWeather(text) {
  const j = JSON.parse(text);
  const c = j?.current || {};
  return {
    current: {
      time: c.time ?? null, temperatureC: c.temperature_2m ?? null, windSpeedKmh: c.wind_speed_10m ?? null,
      weatherCode: c.weather_code ?? null, isDay: c.is_day ?? null,
    },
  };
}

function parseNews(text) {
  const items = [];
  const re = /<item\b[\s\S]*?<\/item>/g;
  let m;
  const clean = (s) => String(s || '').replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g, '$1').replace(/<[^>]+>/g, '').trim();
  while ((m = re.exec(text)) && items.length < 20) {
    const item = m[0];
    const title = clean((item.match(/<title>([\s\S]*?)<\/title>/) || [])[1]);
    const link = clean((item.match(/<link>([\s\S]*?)<\/link>/) || [])[1]);
    const pub = clean((item.match(/<pubDate>([\s\S]*?)<\/pubDate>/) || [])[1]);
    if (title) items.push({ title: title.slice(0, 200), url: link || null, published: pub || null });
  }
  return { count: items.length, items };
}

function parseSatellites(text) {
  const j = JSON.parse(text);
  const arr = Array.isArray(j) ? j : [];
  const items = arr.slice(0, 80).map((s) => ({
    name: s?.OBJECT_NAME ?? null, noradId: s?.NORAD_CAT_ID ?? null, epoch: s?.EPOCH ?? null,
    inclinationDeg: s?.INCLINATION ?? null, meanMotion: s?.MEAN_MOTION ?? null, eccentricity: s?.ECCENTRICITY ?? null,
  }));
  return { count: arr.length, items };
}

function requireCoord(act) {
  const lat = Number(act.lat ?? act.latitude);
  const lon = Number(act.lon ?? act.lng ?? act.longitude);
  if (!Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) return null;
  return { lat, lon };
}

function cacheStats() {
  try {
    const files = readdirSync(CACHE_DIR).filter((f) => f.endsWith('.json'));
    let bytes = 0;
    for (const f of files) { try { bytes += statSync(join(CACHE_DIR, f)).size; } catch {} }
    return { entries: files.length, bytes };
  } catch { return { entries: 0, bytes: 0 }; }
}

/** Entry point used by executeAction({tool:'jarvis', action}) and the MCP bridge. */
export async function jarvisAction(act = {}) {
  const action = String(act.action || 'status').toLowerCase();
  try {
    if (action === 'sources') {
      return { ok: true, service: 'jarvis', sources: Object.entries(SOURCES).map(([id, s]) => ({ id, ...s })) };
    }
    if (action === 'status') {
      const gUrl = String(process.env.NOVA_GODSEYE_URL || '').trim();
      let godseye = { configured: Boolean(gUrl), reachable: false, note: gUrl ? '' : 'External God\'s Eye View upstream not configured (set NOVA_GODSEYE_URL). Nova does not bundle or spawn it.' };
      if (gUrl) {
        try {
          const r = await fetch(gUrl, { signal: AbortSignal.timeout(2500) });
          godseye.reachable = r.ok; godseye.status = r.status;
        } catch (e) { godseye.error = String(e?.message || e).slice(0, 120); }
      }
      return { ok: true, service: 'jarvis', adapter: 'nova-jarvis (shared, nova-powers worker)', feeds: Object.keys(SOURCES), cache: cacheStats(), godseye };
    }
    if (action === 'quakes') return await feed('quakes', 'quakes', SOURCES.quakes.url, parseQuakes);
    if (action === 'storms') return await feed('storms', 'storms', SOURCES.storms.url, parseStorms);
    if (action === 'news') return await feed('news', 'news', SOURCES.news.url, parseNews);
    if (action === 'satellites') return await feed('satellites', 'satellites', SOURCES.satellites.url, parseSatellites);
    if (action === 'flights') {
      const c = requireCoord(act);
      if (!c) return { ok: false, error: 'flights needs numeric lat and lon (and optional radiusNm 1-250).' };
      const radius = Math.max(5, Math.min(250, Math.round(Number(act.radiusNm ?? act.radius ?? 150)) || 150));
      const url = `https://api.adsb.lol/v2/point/${c.lat.toFixed(3)}/${c.lon.toFixed(3)}/${radius}`;
      return { ...(await feed('flights', `flights:${c.lat.toFixed(3)}:${c.lon.toFixed(3)}:${radius}`, url, parseFlights)), center: c, radiusNm: radius };
    }
    if (action === 'weather') {
      const c = requireCoord(act);
      if (!c) return { ok: false, error: 'weather needs numeric lat and lon.' };
      const url = `https://api.open-meteo.com/v1/forecast?latitude=${c.lat}&longitude=${c.lon}&current=temperature_2m,wind_speed_10m,weather_code,is_day`;
      return { ...(await feed('weather', `weather:${c.lat}:${c.lon}`, url, parseWeather)), center: c };
    }
    if (action === 'brief') {
      // Aggregated live briefing: honest about any feed that is unavailable/stale.
      const [q, s, n] = await Promise.all([
        feed('quakes', 'quakes', SOURCES.quakes.url, parseQuakes),
        feed('storms', 'storms', SOURCES.storms.url, parseStorms),
        feed('news', 'news', SOURCES.news.url, parseNews),
      ]);
      const lines = [];
      if (q.ok) lines.push(`Quakes (USGS, ${q.stale ? 'STALE' : 'live'}): ${q.count} M2.5+ in the last day — top: ${(q.items || []).slice(0, 3).map((x) => `M${x.mag} ${x.place}`).join('; ')}`);
      else lines.push(`Quakes unavailable: ${q.error}`);
      if (s.ok) lines.push(`Storms (NOAA, ${s.stale ? 'STALE' : 'live'}): ${s.count} active${s.count ? ' — ' + (s.items || []).map((x) => `${x.name || x.id} (${x.classification || 'storm'})`).join(', ') : ''}`);
      else lines.push(`Storms unavailable: ${s.error}`);
      if (n.ok) lines.push(`News (BBC World, ${n.stale ? 'STALE' : 'live'}): ${(n.items || []).slice(0, 3).map((x) => x.title).join(' | ')}`);
      else lines.push(`News unavailable: ${n.error}`);
      return { ok: true, action: 'brief', lines, feeds: { quakes: { ok: q.ok, stale: q.stale, fetchedAt: q.fetchedAt || null, error: q.error || null }, storms: { ok: s.ok, stale: s.stale, fetchedAt: s.fetchedAt || null, error: s.error || null }, news: { ok: n.ok, stale: n.stale, fetchedAt: n.fetchedAt || null, error: n.error || null } } };
    }
    if (action === 'clear_cache') {
      let n = 0;
      try { for (const f of readdirSync(CACHE_DIR)) { if (f.endsWith('.json') || f.endsWith('.tmp')) { try { unlinkSync(join(CACHE_DIR, f)); n++; } catch {} } } } catch {}
      return { ok: true, cleared: n };
    }
    return { ok: false, error: `Unknown jarvis action "${action}". Use status|sources|quakes|storms|flights|weather|news|satellites|brief|clear_cache.` };
  } catch (e) {
    return { ok: false, error: String(e?.message || e).slice(0, 300) };
  }
}
