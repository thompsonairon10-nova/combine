// Natural-language command router for JARVIS / God's Eye View.
// Pure: no I/O, no network, no Android. Turns a spoken or typed
// command plus the current map context into a God's Eye View
// "view" (the upstream share-link / embed-view schema) and a plain
// spoken reply. Shared by the Nova-Powers adapter, the stream server
// and tests; the Android HUD mirrors its behaviour through the same
// stream endpoints.

export const UPSTREAM = Object.freeze({
  repo: 'https://github.com/bilawalsidhu/gods-eye-view.git',
  commit: 'ffd7681239ae39d5937a8f438c713c06a8f23fac',
  license: 'MIT',
});

export const SIMULATED_LABELS = Object.freeze({
  surveillance: 'SIMULATED — Night vision (NVG) visual filter',
  thermal: 'SIMULATED — Thermal (FLIR) visual filter',
  noir: 'SIMULATED — Noir visual filter',
  retro: 'SIMULATED — Retro CRT visual filter',
  anime: 'SIMULATED — Stylised visual filter',
});

export const DEFAULT_CONTEXT = Object.freeze({
  lat: 20, lon: 0, altitude_m: 15_000_000, heading_deg: 0, pitch_deg: -90,
  layers: [], style: 'normal', map: 'esri-imagery', follow: null,
});

export const PLACES = Object.freeze({
  tokyo: [35.6762, 139.6503], london: [51.5074, -0.1278], paris: [48.8566, 2.3522],
  'new york': [40.7128, -74.006], nyc: [40.7128, -74.006], 'los angeles': [34.0522, -118.2437],
  austin: [30.2672, -97.7431], 'san francisco': [37.7749, -122.4194], chicago: [41.8781, -87.6298],
  miami: [25.7617, -80.1918], houston: [29.7604, -95.3698], dallas: [32.7767, -96.797],
  washington: [38.9072, -77.0369], 'washington dc': [38.9072, -77.0369], boston: [42.3601, -71.0589],
  seattle: [47.6062, -122.3321], atlanta: [33.749, -84.388], denver: [39.7392, -104.9903],
  toronto: [43.6532, -79.3832], mexico: [19.4326, -99.1332], 'mexico city': [19.4326, -99.1332],
  'sao paulo': [-23.5505, -46.6333], 'rio': [-22.9068, -43.1729], 'buenos aires': [-34.6037, -58.3816],
  berlin: [52.52, 13.405], madrid: [40.4168, -3.7038], rome: [41.9028, 12.4964],
  moscow: [55.7558, 37.6173], istanbul: [41.0082, 28.9784], cairo: [30.0444, 31.2357],
  lagos: [6.5244, 3.3792], nairobi: [-1.2921, 36.8219], johannesburg: [-26.2041, 28.0473],
  dubai: [25.2048, 55.2708], mumbai: [19.076, 72.8777], delhi: [28.6139, 77.209],
  'new delhi': [28.6139, 77.209], singapore: [1.3521, 103.8198], beijing: [39.9042, 116.4074],
  shanghai: [31.2304, 121.4737], 'hong kong': [22.3193, 114.1694], seoul: [37.5665, 126.978],
  sydney: [-33.8688, 151.2093], melbourne: [-37.8136, 144.9631], auckland: [-36.8485, 174.7633],
  taipei: [25.033, 121.5654], bangkok: [13.7563, 100.5018], karachi: [24.8607, 67.0011],
  kyiv: [50.4501, 30.5234], kiev: [50.4501, 30.5234], tehran: [35.6892, 51.389],
  baghdad: [33.3152, 44.3661], jerusalem: [31.7683, 35.2137], 'tel aviv': [32.0853, 34.7818],
  'cape town': [-33.9249, 18.4241], reykjavik: [64.1466, -21.9426], honolulu: [21.3069, -157.8583],
  anchorage: [61.2181, -149.9003], lima: [-12.0464, -77.0428], bogota: [4.711, -74.0721],
  santiago: [-33.4489, -70.6693], havana: [23.1136, -82.3666],
});

// layer aliases: ordered, longest-first matching later.
const LAYER_ALIASES = [
  ['weather-radar', ['weather radar', 'rain radar', 'radar', 'precipitation']],
  ['weather-cyclones', ['weather cyclones', 'cyclones', 'hurricanes', 'typhoons', 'tropical storms', 'storms']],
  ['weather-satellite', ['weather satellite', 'satellite clouds', 'clouds']],
  ['weather-lightning', ['lightning']],
  ['weather-radar', ['weather']],
  ['flights', ['flights', 'aircraft', 'planes', 'air traffic']],
  ['military', ['military flights', 'military aircraft', 'military']],
  ['satellites', ['satellites', 'satellite track', 'orbit', 'orbital']],
  ['earthquakes', ['earthquakes', 'quakes', 'earthquake', 'seismic']],
  ['fire-perimeters', ['fire perimeters', 'wildfires', 'fires', 'fire']],
  ['news', ['live news', 'world news', 'news']],
  ['recent-imagery', ['recent imagery', 'latest imagery']],
  ['wind', ['wind']],
  ['cctv', ['public cameras', 'cameras', 'cctv']],
  ['ais-live-vessels', ['ships', 'vessels', 'boats']],
  ['air-quality', ['air quality']],
  ['rocket-launches', ['rocket launches', 'launches']],
];

const STYLE_ALIASES = [
  ['surveillance', ['night vision', 'night-vision', 'nightvision', 'nvg', 'surveillance mode', 'surveillance']],
  ['thermal', ['thermal vision', 'thermal mode', 'thermal', 'flir', 'infrared', 'heat vision']],
  ['noir', ['noir mode', 'noir', 'black and white', 'monochrome']],
  ['retro', ['retro mode', 'retro', 'crt']],
  ['normal', ['normal vision', 'normal mode', 'normal style', 'visible light', 'normal']],
];

const removePunct = (s) => String(s || '').toLowerCase().replace(/[!?.,;:]+$/g, '').trim();
const clamp = (v, lo, hi) => Math.max(lo, Math.min(hi, v));

export function normalizeContext(context = {}) {
  const c = context && typeof context === 'object' ? context : {};
  const lat = Number(c.lat); const lon = Number(c.lon);
  const alt = Number(c.altitude_m ?? c.altitudeM ?? c.altitude);
  const heading = Number(c.heading_deg ?? c.headingDeg);
  const pitch = Number(c.pitch_deg ?? c.pitchDeg);
  const layers = Array.isArray(c.layers) ? [...new Set(c.layers.filter((x) => typeof x === 'string'))] : [];
  const style = typeof c.style === 'string' && c.style ? c.style : DEFAULT_CONTEXT.style;
  const map = typeof c.map === 'string' && c.map ? c.map : DEFAULT_CONTEXT.map;
  let follow = null;
  if (c.follow && typeof c.follow === 'object' && typeof c.follow.kind === 'string' && typeof c.follow.id === 'string') {
    follow = { kind: c.follow.kind, id: c.follow.id.toLowerCase(), ...(c.follow.cockpit === true ? { cockpit: true } : {}) };
  } else if (typeof c.followKind === 'string' && typeof c.followId === 'string' && c.followId) {
    follow = { kind: c.followKind, id: c.followId.toLowerCase(), ...(c.cockpit === true ? { cockpit: true } : {}) };
  }
  return {
    lat: Number.isFinite(lat) ? clamp(lat, -90, 90) : DEFAULT_CONTEXT.lat,
    lon: Number.isFinite(lon) ? clamp(lon, -180, 180) : DEFAULT_CONTEXT.lon,
    altitude_m: Number.isFinite(alt) ? clamp(alt, 2000, 15_000_000) : DEFAULT_CONTEXT.altitude_m,
    heading_deg: Number.isFinite(heading) ? ((heading % 360) + 360) % 360 : DEFAULT_CONTEXT.heading_deg,
    pitch_deg: Number.isFinite(pitch) ? clamp(pitch, -90, 0) : DEFAULT_CONTEXT.pitch_deg,
    layers, style, map, follow,
  };
}

export function buildView(ctx) {
  const c = normalizeContext(ctx);
  const out = {
    camera: {
      lat: Number(c.lat.toFixed(4)), lon: Number(c.lon.toFixed(4)),
      altitude_m: Math.round(c.altitude_m), heading_deg: Math.round(c.heading_deg), pitch_deg: Math.round(c.pitch_deg),
    },
    layers: c.layers,
    style: c.style,
    map: c.map,
  };
  if (c.follow) out.follow = c.follow;
  return out;
}

function findPlaces(text) {
  const hits = [];
  for (const [name, coords] of Object.entries(PLACES)) {
    const re = new RegExp('(^|\\b)' + name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '(\\b|$)', 'i');
    if (re.test(text)) hits.push({ name, coords, len: name.length });
  }
  hits.sort((a, b) => b.len - a.len);
  return hits;
}

function findLayers(text) {
  const out = [];
  const low = String(text || '').toLowerCase();
  for (const [id, aliases] of LAYER_ALIASES) {
    for (const alias of aliases) {
      if (alias === 'weather' && /\bweather (satellite|lightning)\b/.test(low)) continue;
      const re = new RegExp('(^|\\b)' + alias.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '(\\b|$)', 'i');
      if (re.test(low)) { if (!out.includes(id)) out.push(id); break; }
    }
  }
  if (/\bweather\b/.test(low) && !/\bweather (satellite|lightning)\b/.test(low) && !out.includes('weather-cyclones')) out.push('weather-cyclones');
  return out;
}

const PLACE_VERB = /\b(take me to|fly to|fly me to|go to|navigate to|center on|centre on|zoom to|focus on|look at|show me|where is|locate)\b/;
const ADD_VERB = /\b(show|turn on|switch on|enable|display|load|open|add|bring up|overlay|put on)\b/;
const REMOVE_VERB = /\b(hide|turn off|switch off|disable|remove|clear|stop showing|drop|close)\b/;

function applyClause(rawClause, ctx, state) {
  const clause = removePunct(rawClause);
  if (!clause) return false;
  let matched = false;

  // reset globe
  if (/\b(reset globe|reset the globe|reset view|reset map|whole earth|globe view|global view)\b/.test(clause)) {
    Object.assign(ctx, { lat: DEFAULT_CONTEXT.lat, lon: DEFAULT_CONTEXT.lon, altitude_m: 15_000_000, heading_deg: 0, pitch_deg: -90, layers: [], follow: null });
    state.notes.push('Reset to the whole Earth.');
    state.changed = true;
    return true;
  }

  if (/\b(help|what can you do|commands)\b/.test(clause) && clause.split(/\s+/).length <= 5) {
    state.help = true;
    return true;
  }
  if (/\b(brief me|briefing|intel brief|intelligence brief|sitrep|what'?s happening|status report)\b/.test(clause)) {
    state.brief = true;
    return true;
  }

  // cockpit
  if (/\b(enter|open|start|show|switch to|go to)?\s*(the\s+)?cockpit( view)?\b/.test(clause) && !/\b(exit|leave|stop|close|end)\b/.test(clause)) {
    if (ctx.follow && ctx.follow.kind !== 'satellite') {
      ctx.follow = { ...ctx.follow, cockpit: true };
      state.notes.push(`Entering cockpit view (simulated cockpit HUD) — following ${ctx.follow.kind} ${ctx.follow.id}.`);
      state.changed = true; state.cockpit = true;
      return true;
    }
    state.errors.push('Cockpit view needs a tracked aircraft — say "follow aircraft <hex>" first.');
    matched = true;
  }
  if (/\b(exit|leave|stop|close|end)\s+(the\s+)?cockpit\b/.test(clause) || /\b(stop following|unfollow|release (the )?target)\b/.test(clause)) {
    ctx.follow = null;
    state.notes.push('Following cleared.');
    state.changed = true; state.cockpit = false;
    return true;
  }

  // follow/track an entity
  const followRe = /\b(?:follow|track|lock on(?: to)?|lock onto)\s+(aircraft|plane|flight|military aircraft|military|satellite)\s+([0-9a-z~_-]{1,16})\b/;
  const fm = clause.match(followRe);
  if (fm) {
    const rawKind = fm[1];
    const kind = rawKind === 'satellite' ? 'satellite' : rawKind === 'military' || rawKind === 'military aircraft' ? 'military_aircraft' : 'aircraft';
    const id = fm[2].toLowerCase();
    ctx.follow = { kind, id };
    const need = kind === 'satellite' ? 'satellites' : kind === 'military_aircraft' ? 'military' : 'flights';
    if (!ctx.layers.includes(need)) ctx.layers.push(need);
    state.notes.push(`Following ${kind.replace('_', ' ')} ${id}.`);
    state.changed = true; state.follow = ctx.follow;
    return true;
  }

  // places
  const explicitCoord = clause.match(/(-?\d{1,2}(?:\.\d+)?)\s*,\s*(-?\d{1,3}(?:\.\d+)?)/);
  const placeVerb = PLACE_VERB.test(clause);
  if (explicitCoord && (placeVerb || /^(?:to\s+)?-?\d/.test(clause))) {
    const lat = Number(explicitCoord[1]); const lon = Number(explicitCoord[2]);
    if (Math.abs(lat) <= 90 && Math.abs(lon) <= 180) {
      ctx.lat = lat; ctx.lon = lon; ctx.altitude_m = 600_000; ctx.heading_deg = 0; ctx.pitch_deg = -90;
      state.notes.push(`Flying to ${lat}, ${lon}.`);
      state.changed = true;
      return true;
    }
  }
  const places = findPlaces(clause);
  if (places.length && (placeVerb || clause.split(/\s+/).length <= 3)) {
    const p = places[0];
    ctx.lat = p.coords[0]; ctx.lon = p.coords[1]; ctx.altitude_m = 600_000; ctx.heading_deg = 0; ctx.pitch_deg = -90;
    const pretty = p.name.replace(/\b\w/g, (c) => c.toUpperCase());
    state.notes.push(`Flying to ${pretty}.`);
    state.changed = true;
    return true;
  }

  // zoom
  if (/\b(zoom in|closer|move in|get closer)\b/.test(clause)) {
    ctx.altitude_m = clamp(ctx.altitude_m * 0.5, 2000, 15_000_000);
    state.notes.push(`Zoomed in — altitude ${Math.round(ctx.altitude_m / 1000)} km.`);
    state.changed = true; return true;
  }
  if (/\b(zoom out|farther|further|move out|pull back|wider)\b/.test(clause)) {
    ctx.altitude_m = clamp(ctx.altitude_m * 2, 2000, 15_000_000);
    state.notes.push(`Zoomed out — altitude ${Math.round(ctx.altitude_m / 1000)} km.`);
    state.changed = true; return true;
  }

  // map imagery
  if (/\b(satellite imagery|satellite view|satellite map|esri imagery|aerial imagery)\b/.test(clause)) {
    ctx.map = 'esri-imagery';
    state.notes.push('Satellite imagery on.');
    state.changed = true; return true;
  }
  if (/\b(photoreal|3d map|google earth|satellite 3d)\b/.test(clause)) {
    ctx.map = 'photoreal';
    state.notes.push('Photoreal 3D map requested.');
    state.changed = true; return true;
  }
  if (/\b(street map|osm map|openstreetmap)\b/.test(clause)) {
    ctx.map = 'osm';
    state.notes.push('Street map on.');
    state.changed = true; return true;
  }

  // visual styles
  for (const [style, aliases] of STYLE_ALIASES) {
    for (const alias of aliases) {
      const re = new RegExp('(^|\\b)' + alias.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '(\\b|$)', 'i');
      if (re.test(clause)) {
        ctx.style = style;
        state.style = style;
        if (SIMULATED_LABELS[style]) state.simulated = SIMULATED_LABELS[style];
        state.notes.push(style === 'normal' ? 'Normal vision restored.'
          : style === 'surveillance' ? 'Night vision on — simulated NVG visual filter.'
          : style === 'thermal' ? 'Thermal on — simulated FLIR visual filter.'
          : `${style} visual filter on (simulated).`);
        state.changed = true;
        return true;
      }
    }
  }

  // layer clear
  if (/\b(clear|remove|hide|turn off)\s+(all\s+)?(the\s+)?(layers|overlays)\b/.test(clause) || /\b(clear (the )?map)\b/.test(clause)) {
    ctx.layers = [];
    state.notes.push('All data layers cleared.');
    state.changed = true; return true;
  }

  // layer remove
  if (REMOVE_VERB.test(clause)) {
    const ls = findLayers(clause);
    if (ls.length) {
      ctx.layers = ctx.layers.filter((x) => !ls.includes(x));
      state.notes.push(`Layers off: ${ls.join(', ')}.`);
      state.changed = true; return true;
    }
  }
  // layer add
  if (ADD_VERB.test(clause)) {
    const ls = findLayers(clause);
    if (ls.length) {
      for (const l of ls) if (!ctx.layers.includes(l)) ctx.layers.push(l);
      state.notes.push(`Layers on: ${ls.join(', ')}.`);
      state.changed = true; return true;
    }
  }
  // bare layer names / "flights on" / "flights off"
  const bare = clause.replace(/\b(on|off)\b/g, '').trim();
  const bareLayers = findLayers(bare);
  if (bareLayers.length && clause.split(/\s+/).length <= 4) {
    const off = /\boff\b/.test(clause);
    if (off) ctx.layers = ctx.layers.filter((x) => !bareLayers.includes(x));
    else for (const l of bareLayers) if (!ctx.layers.includes(l)) ctx.layers.push(l);
    state.notes.push(off ? `Layers off: ${bareLayers.join(', ')}.` : `Layers on: ${bareLayers.join(', ')}.`);
    state.changed = true; return true;
  }

  if (/^(rotate|spin)\b/.test(clause)) {
    state.errors.push('Continuous rotation is not a view command in the embedded engine — drag the globe or ask me to fly somewhere.');
    return true;
  }
  return matched;
}

export function parseJarvisCommand(input, context = {}) {
  const raw = String(input ?? '').trim().slice(0, 600);
  const ctx = normalizeContext(context);
  const state = { notes: [], errors: [], changed: false, brief: false, help: false, simulated: null, style: ctx.style, cockpit: false, follow: null };
  if (!raw) {
    return { ok: false, kind: 'unknown', say: 'Give me a command — for example: take me to Tokyo, show flights, night vision, cockpit, or brief me.', error: 'empty command', context: ctx };
  }
  const clauses = raw.split(/\s*(?:,|;|\band then\b|\bthen\b|\band\b)\s*/i).map((c) => c.trim()).filter(Boolean);
  let any = false;
  for (const clause of clauses) {
    const r = applyClause(clause, ctx, state);
    if (r) any = true;
  }
  if (!any && state.help === false && state.brief === false) {
    return {
      ok: false, kind: 'unknown',
      say: 'I did not catch a map command in that. Try: "take me to Tokyo", "show flights", "show satellites", "night vision", "thermal", "satellite imagery", "cockpit", "zoom in", "brief me".',
      error: 'no recognized command', context: ctx,
    };
  }
  const sayParts = [...state.notes, ...state.errors];
  if (state.brief) sayParts.unshift('Pulling the live intelligence brief.');
  if (state.help && sayParts.length === 0) {
    sayParts.push('I can fly anywhere ("take me to Tokyo"), toggle live layers (flights, satellites, military, earthquakes, weather, storms, news, fires), switch visual modes (night vision, thermal, noir, normal), toggle satellite imagery, enter a simulated aircraft cockpit, zoom, follow an aircraft or satellite, and pull a live intelligence brief.');
  }
  const kind = state.brief ? 'brief' : state.help && !state.changed ? 'help' : 'command';
  return {
    ok: true, kind, say: sayParts.join(' '),
    view: state.changed || kind === 'command' ? buildView(ctx) : null,
    context: ctx,
    effects: state.brief ? { briefing: true } : {},
    simulated: state.simulated || (SIMULATED_LABELS[ctx.style] || null),
    cockpit: state.cockpit || Boolean(ctx.follow && ctx.follow.cockpit),
    layers: ctx.layers, style: ctx.style, map: ctx.map, follow: ctx.follow,
  };
}

/** Spoken text for the live intelligence brief (adapter 'brief' result). */
export function briefingSpeech(brief) {
  const lines = Array.isArray(brief?.lines) ? brief.lines : [];
  if (!lines.length) return 'The live intelligence brief is unavailable right now.';
  return 'Live intelligence brief. ' + lines.map((l) => String(l).replace(/\s+/g, ' ').trim()).join('. ').replace(/\.\.+/g, '.');
}

/** Plain text for the on-screen briefing panel. */
export function briefingText(brief) {
  const lines = Array.isArray(brief?.lines) ? brief.lines : [];
  return lines.length ? lines.join('\n') : 'The live intelligence brief is unavailable right now.';
}
