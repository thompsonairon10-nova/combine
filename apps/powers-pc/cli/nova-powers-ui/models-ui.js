(() => {
  const form = document.querySelector('#form');
  const prompt = document.querySelector('#prompt');
  if (!form || !prompt) return;

  const panel = document.createElement('div');
  panel.style.cssText = 'border:1px solid #2d3036;background:#0c0e11;padding:10px 12px;margin:0 0 10px';

  const head = document.createElement('div');
  head.style.cssText = 'display:flex;justify-content:space-between;align-items:center;gap:8px;flex-wrap:wrap;margin-bottom:8px';
  const title = document.createElement('div');
  title.textContent = 'Choose a model — click one:';
  title.style.cssText = 'color:#e8e8eb;font-size:13px';
  const using = document.createElement('div');
  using.style.cssText = 'color:#7ee787;font-size:13px';
  head.append(title, using);

  function mkBtn(text) {
    const b = document.createElement('button');
    b.type = 'button';
    b.textContent = text;
    b.style.cssText = 'background:#17191d;border:1px solid #3b3d42;color:#d7dde5;padding:6px 10px;font:inherit;font-size:12px;cursor:pointer';
    return b;
  }
  function paintBtn(b, active) {
    b.style.borderColor = active ? '#33b4fa' : '#3b3d42';
    b.style.color = active ? '#ffffff' : '#d7dde5';
    b.style.background = active ? '#123043' : '#17191d';
  }

  const provRow = document.createElement('div');
  provRow.style.cssText = 'display:flex;gap:6px;margin-bottom:8px;flex-wrap:wrap';
  const btnOR = mkBtn('OpenRouter (cloud)');
  const btnExp = mkBtn('Experiential Labs');
  const btnLocal = mkBtn('Local (this PC)');
  provRow.append(btnOR, btnExp, btnLocal);

  const picksRow = document.createElement('div');
  picksRow.style.cssText = 'display:flex;gap:6px;flex-wrap:wrap;margin-bottom:8px';

  const row2 = document.createElement('div');
  row2.style.cssText = 'display:flex;gap:8px;flex-wrap:wrap;align-items:center;margin-bottom:8px';
  const search = document.createElement('input');
  search.type = 'search';
  search.placeholder = 'Search models (try: free, coder, gemini, claude)';
  search.setAttribute('aria-label', 'Search OpenRouter models');
  search.style.cssText = 'flex:1;min-width:160px;background:#17191d;border:1px solid #3b3d42;color:#eee;padding:8px;font:inherit';
  search.addEventListener('keydown', e => { if (e.key === 'Enter') e.preventDefault(); });
  const levelLabel = document.createElement('span');
  levelLabel.textContent = 'Thinking:';
  levelLabel.style.cssText = 'color:#aab2bd;font-size:12px';
  const levelBtns = {};
  for (const v of ['low', 'medium', 'high']) {
    const b = mkBtn(v);
    b.onclick = () => { level = v; renderAll(); };
    levelBtns[v] = b;
  }
  row2.append(search, levelLabel, levelBtns.low, levelBtns.medium, levelBtns.high);

  const list = document.createElement('div');
  list.style.cssText = 'max-height:240px;overflow-y:auto;border:1px solid #23262b;background:#0a0b0d';
  const more = document.createElement('div');
  more.style.cssText = 'color:#8b9098;font-size:11px;margin-top:4px';

  panel.append(head, provRow, picksRow, row2, list, more);
  prompt.before(panel);

  let models = [], localName = 'local model', selected = 'z-ai/glm-5.3-flash', level = 'low', mode = 'openrouter', serverPicks = [];

  function rowBtn(mainText, badges, subText, sel) {
    const b = document.createElement('button');
    b.type = 'button';
    b.style.cssText = 'display:block;width:100%;text-align:left;background:' + (sel ? '#123043' : 'transparent') + ';border:0;border-bottom:1px solid #1b1f24;color:#e8e8eb;padding:7px 10px;font:inherit;font-size:12px;cursor:pointer';
    const top = document.createElement('div');
    const t = document.createElement('span');
    t.textContent = (sel ? '✓ ' : '') + mainText;
    top.append(t);
    for (const badge of badges) {
      const s = document.createElement('span');
      s.textContent = badge;
      s.style.cssText = badge === 'FREE'
        ? 'background:#14532d;color:#7ee787;padding:1px 6px;margin-left:8px;font-size:10px'
        : 'background:#1b1f24;border:1px solid #3b3d42;color:#d7dde5;padding:1px 6px;margin-left:8px;font-size:10px';
      top.append(s);
    }
    const s2 = document.createElement('div');
    s2.textContent = subText;
    s2.style.cssText = 'color:#8b9098;font-size:11px;margin-top:2px';
    b.append(top, s2);
    return b;
  }

  function renderUsing() {
    using.textContent = mode === 'local' ? ('Using: Local | ' + localName) : ('Using: ' + (selected || 'z-ai/glm-5.3-flash'));
    paintBtn(btnOR, mode === 'openrouter');
    paintBtn(btnExp, mode === 'experiential');
    paintBtn(btnLocal, mode === 'local');
    for (const v of ['low', 'medium', 'high']) paintBtn(levelBtns[v], level === v);
  }

  function renderPicks() {
    picksRow.replaceChildren();
    const lbl = document.createElement('span');
    lbl.textContent = 'Easy picks:';
    lbl.style.cssText = 'color:#aab2bd;font-size:12px;align-self:center';
    picksRow.append(lbl);
    const listP = (serverPicks && serverPicks.length ? serverPicks : [{ id: 'z-ai/glm-5.3-flash', name: 'GLM 5.3 Flash' }]).slice(0, 4);
    for (const p of listP) {
      const b = mkBtn(p.id === 'z-ai/glm-5.3-flash' ? '★ GLM 5.3 Flash (default)' : p.id === 'openrouter/free' ? 'openrouter/free' : p.id);
      if (mode === 'openrouter' && selected === p.id) paintBtn(b, true);
      b.onclick = () => {
        mode = 'openrouter';
        selected = p.id;
        const m = models.find(x => x.id === selected);
        /* keep chosen level (default low) */
        renderAll();
      };
      picksRow.append(b);
    }
  }

  function renderList() {
    list.replaceChildren();
    if (mode === 'local') {
      const localList = [
        { id: localName, name: localName, sub: 'default local model (Ollama)' },
        ...models.filter(m => m.local && m.id !== localName).map(m => ({ id: m.id, name: m.name || m.id, sub: m.id + ' | Ollama local' })),
      ];
      for (const lm of localList) {
        const sel = lm.id === localName;
        const b = rowBtn('Local — ' + lm.name, [], lm.sub + (sel ? ' | selected' : ''), sel);
        b.onclick = () => { localName = lm.id; renderAll(); };
        list.append(b);
      }
      more.textContent = 'Click a local Ollama model above to select it, or click OpenRouter for cloud models.';
      return;
    }
    const q = search.value.trim().toLowerCase();
    const pool = mode === 'experiential' ? models.filter(x => /\(Experiential Labs\)/i.test(x.name || '')) : models;
    const filtered = pool.filter(x => !q || (x.id + ' ' + (x.name || '')).toLowerCase().includes(q) || (q === 'free' && x.isFree));
    const shown = filtered.slice(0, 150);
    if (!shown.length) {
      const d = document.createElement('div');
      d.textContent = 'No models match — try a different search (e.g. free, coder, gemini).';
      d.style.cssText = 'padding:10px;color:#aab2bd;font-size:12px';
      list.append(d);
    }
    for (const m of shown) {
      const sel = m.id === selected;
      const badges = [];
      if (m.isFree) badges.push('FREE');
      if (m.recommended) badges.push('★ recommended');
      const ctx = m.context ? (' | ' + Math.round(m.context / 1024) + 'k context') : '';
      const b = rowBtn(m.name || m.id, badges, m.id + ' | ' + (m.level || 'low') + ' thinking' + ctx, sel);
      b.onclick = () => {
        selected = m.id;
        /* keep chosen level (default low) */
        renderAll();
      };
      list.append(b);
    }
    more.textContent = filtered.length > shown.length
      ? ('Showing ' + shown.length + ' of ' + filtered.length + ' — type in the search box to narrow down.')
      : 'Click a model above, then type your message and press Send.';
  }

  function renderAll() {
    renderUsing();
    renderPicks();
    renderList();
  }

  btnOR.onclick = () => { mode = 'openrouter'; renderAll(); };
  btnExp.onclick = () => { mode = 'experiential'; renderAll(); };
  btnLocal.onclick = () => { mode = 'local'; renderAll(); };
  search.addEventListener('input', renderList);

  renderAll();
  fetch('/api/models').then(async r => {
    const d = await r.json();
    if (!r.ok) throw Error(d.error || 'Model list unavailable');
    models = d.models || [];
    localName = d.local || localName;
    selected = d.selected || 'z-ai/glm-5.3-flash';
    serverPicks = d.picks || [];
    renderAll();
  }).catch(e => {
    models = [{ id: 'z-ai/glm-5.3-flash', name: 'GLM 5.3 Flash', level: 'low', context: 0 }];
    renderAll();
    const state = document.querySelector('#state');
    if (state) state.textContent = e.message;
  });

  window.__novaUiModelSelection = () => ({ model: mode === 'local' ? 'local' : selected, level });
})();
