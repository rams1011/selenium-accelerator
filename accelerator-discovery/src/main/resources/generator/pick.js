// Pick mode: point at elements to add only those. Put into page.js, which the browser extension and the panel of watch
// and pick (PickPanel) run in the page. Hovering outlines the element with the name it will get; a click selects it (the
// page doesn't get the click), a second click takes it back, Shift+click selects a container (everything in it),
// up/down choose the parent or go back down, Space selects what is outlined (for menus opened with the keyboard), Esc
// stops. Each pick is handed over at once, marked data-acc-pick(-all)=n (and data-acc-pick-name when renamed) for the
// scan, which is followed by taking the marks off.
//
// ui: { host: the element our marks are in, marks, helpers: () => the scanner's helpers, blocked: () => boolean,
// status: text => shown, hideStatus }
// ui.add({n, all, label, id, cell}) gives (a promise of) the name it got, or '' when it wasn't added. cell: the cell
// clicked in a table; another cell of a table that is picked already is handed over too, with the table's id.
// ui.remove(id) takes a pick back; ui.changed(on) tells when picking starts or stops.
// The page doesn't hear that the pointer or the focus moved either: a menu its script opened stays open.
const PICK_CSS = ''
    + '.marks{position:fixed;inset:0;pointer-events:none}'
    + '.box{position:fixed;box-sizing:border-box;border:2px solid #0969da;background:rgba(9,105,218,.08);border-radius:3px}'
    + '.box.sel{border-color:#1a7f37;background:rgba(26,127,55,.10)}.box.all{border-style:dashed}'
    + '.tag{position:absolute;left:-2px;bottom:100%;margin-bottom:2px;white-space:nowrap;padding:2px 6px;border-radius:4px;'
    + 'font:600 12px/1.3 system-ui,sans-serif;background:#0969da;color:#fff}'
    + '.box.sel .tag{background:#1a7f37}.tag .weak{color:#ffd33d;font-weight:400}'
    + '.box.below .tag{bottom:auto;top:100%;margin:2px 0 0}';

function pickMode(ui) {
  const { host, marks, helpers: S } = ui;
  let picking = false;
  let picks = [];        // { el, all, label, name (typed or ''), suggested }
  let hovered = null;    // the element under the pointer (or focused), before ↑/↓
  let up = 0;            // how many parents above it
  let frame = 0;
  let lines = null;      // the page's rows, for the names of what is repeated: { rows, until }
  let given = 0;         // picks handed over, for their ids
  const ours = e => e.composedPath && e.composedPath().includes(host);
  const WORTH = 'a, button, summary, input, select, textarea, label, [role=button], [role=link], [role=tab], [role=menuitem],'
    + ' [role=option], [role=treeitem], [role=checkbox], [role=radio], [role=switch], [role=combobox], [role=textbox],'
    + ' h1, h2, h3, h4, h5, h6, table, [role=grid]';

  /**
   * The nearest element worth naming: a control, a heading or a table around the node, the box of a custom dropdown
   * (not the text or icon inside it), else the node itself.
   */
  function targetOf(node) {
    if (!(node instanceof Element) || node === host) return null;
    let el = node.closest(WORTH) || node;
    if (el.tagName === 'LABEL' && el.control) el = el.control;
    while (el.ownerSVGElement) el = el.ownerSVGElement;   // the drawing, not a line of it
    try { el = S().dropdownBox(el); } catch (x) { }
    for (let i = 0; i < up && el.parentElement && el.parentElement !== document.body; i++) el = el.parentElement;
    return el === document.body || el === document.documentElement ? null : el;
  }

  /** The rows of the page, looked at again after 2 s; less often on a page where that takes long. */
  function linesOf(s) {
    const now = performance.now();
    if (!lines || now > lines.until) {
      const rows = s.findRows(document.body);
      const done = performance.now();
      lines = { rows, until: done + Math.max(2000, 20 * (done - now)) };
    }
    return lines.rows;
  }

  /** What the element will be called and whether it has only a positional locator. */
  function look(el, all) {
    try {
      const s = S();
      if (all) return { label: s.baseName(el, s.kindOf(el)).replace(/ field$/, '') || el.tagName.toLowerCase(), weak: false };
      const kind = s.kindOfPicked(el);
      const row = s.pickedRow(el, s.kindOf(el), linesOf(s));
      if (row) return { label: row.name, weak: row.quality === 'weak' };
      const chosen = s.pick(s.pickedCandidates(el, kind));
      return { label: s.pickedName(el, kind), weak: !chosen.length || chosen[0].quality === 'weak' };
    } catch (x) {
      return { label: el.tagName.toLowerCase(), weak: true };
    }
  }

  function box(el, cls, text, weak) {
    const r = el.getBoundingClientRect();
    if (!r.width && !r.height) return;
    const b = document.createElement('div');
    b.className = 'box ' + cls + (r.top < 24 ? ' below' : '');
    b.style.cssText = 'left:' + r.left + 'px;top:' + r.top + 'px;width:' + r.width + 'px;height:' + r.height + 'px';
    const t = document.createElement('span');
    t.className = 'tag';
    t.textContent = text;
    if (weak) {
      const w = document.createElement('span');
      w.className = 'weak';
      w.textContent = ' · weak locator';
      t.appendChild(w);
    }
    b.appendChild(t);
    marks.appendChild(b);
  }

  function draw() {
    marks.textContent = '';
    if (!picking) return;
    picks.forEach(p => {
      if (p.el.isConnected) box(p.el, 'sel' + (p.all ? ' all' : ''), (p.name || p.label) + (p.all ? ' · all inside' : ''), p.weak);
    });
    const el = targetOf(hovered);
    if (el && !picks.some(p => p.el === el)) {
      const l = look(el, shiftDown);
      box(el, shiftDown ? 'all' : '', l.label + (shiftDown ? ' · all inside' : ''), l.weak);
    }
    frame = requestAnimationFrame(draw);
  }

  function startPicking() {
    if (picking || ui.blocked()) return;
    picking = true;
    picks = [];
    up = 0;
    lines = null;
    document.documentElement.style.setProperty('cursor', 'crosshair', 'important');
    ui.status('Picking, Esc to stop');
    ui.changed(true);
    frame = requestAnimationFrame(draw);
  }

  function stopPicking() {
    picking = false;
    hovered = null;
    cancelAnimationFrame(frame);
    marks.textContent = '';
    document.documentElement.style.removeProperty('cursor');
    ui.hideStatus();
    ui.changed(false);
  }

  /** Marks the elements for the scan, and says what was marked. */
  function mark(chosen) {
    document.querySelectorAll('[data-acc-pick], [data-acc-pick-all], [data-acc-pick-name]').forEach(e => {
      e.removeAttribute('data-acc-pick'); e.removeAttribute('data-acc-pick-all'); e.removeAttribute('data-acc-pick-name');
    });
    return chosen.map((p, i) => {
      const n = String(i + 1);
      p.el.setAttribute(p.all ? 'data-acc-pick-all' : 'data-acc-pick', n);
      if (p.name && !p.all) p.el.setAttribute('data-acc-pick-name', p.name);
      return { n, all: p.all, label: p.name || p.label };
    });
  }

  const drop = p => { picks = picks.filter(x => x !== p); };

  /** Hands a new pick over, or takes back one made since picking started. node: what was clicked. */
  function giveOrTake(el, all, node) {
    const at = !all && !up && el.matches('table, [role=grid]') && node instanceof Element
      ? node.closest('td, th, [role=gridcell], [role=cell]') : null;
    const cell = at && el.contains(at) ? at : null;
    up = 0;
    const known = picks.find(p => p.el === el);
    if (known && cell && known.cell !== cell) {   // the table stays: the person is asking about this cell
      known.cell = cell;
      Promise.resolve(ui.add(Object.assign({ id: known.id, cell }, mark([known])[0]))).catch(() => {});
      return;
    }
    if (known) {
      drop(known);
      ui.remove(known.id);
      return;
    }
    const p = Object.assign({ el, all, cell, name: '', id: Date.now() + '-' + (++given) }, look(el, all));
    picks.push(p);
    Promise.resolve(ui.add(Object.assign({ id: p.id, cell }, mark([p])[0])))
      .then(name => { if (!name) drop(p); else if (!all) p.name = name; }, () => drop(p));
  }

  const press = () => { if (picking) stopPicking(); else startPicking(); };

  let shiftDown = false;
  document.addEventListener('pointermove', e => {
    shiftDown = e.shiftKey;
    if (!picking || ours(e)) return;
    if (e.target !== hovered) up = 0;
    hovered = e.target;
  }, true);
  document.addEventListener('focusin', e => {
    if (picking && !ours(e) && e.target instanceof Element && e.target !== document.body) { hovered = e.target; up = 0; }
  }, true);
  // While picking, the page gets no clicks: hover menus stay open, links don't navigate, buttons don't act
  const take = e => {
    if (!picking || ours(e)) return;
    e.preventDefault();
    e.stopImmediatePropagation();
    if (e.detail > 1) return;   // a double click is one pick, not a pick taken back
    const el = e.type === 'click' && targetOf(e.target);
    if (el) giveOrTake(el, e.shiftKey, e.target);
  };
  ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click', 'dblclick', 'auxclick', 'contextmenu', 'submit']
    .forEach(t => window.addEventListener(t, take, true));

  ['pointerover', 'pointerout', 'pointerenter', 'pointerleave', 'mouseover', 'mouseout', 'mouseenter', 'mouseleave', 'blur', 'focusout']
    .forEach(t => window.addEventListener(t, e => { if (picking) e.stopImmediatePropagation(); }, true));

  window.addEventListener('keydown', e => {
    if (e.altKey && e.shiftKey && e.code === 'KeyP') {
      e.preventDefault();
      e.stopPropagation();
      press();
      return;
    }
    shiftDown = e.shiftKey;
    if (!picking) return;
    if (e.key === 'Escape') { e.preventDefault(); e.stopImmediatePropagation(); stopPicking(); return; }
    if (e.key === 'Enter') { e.preventDefault(); e.stopImmediatePropagation(); return; }
    if (e.key === 'ArrowUp' || e.key === 'ArrowDown') {
      e.preventDefault();
      e.stopImmediatePropagation();
      up = Math.max(0, up + (e.key === 'ArrowUp' ? 1 : -1));
    } else if (e.key === ' ') {
      e.preventDefault();
      e.stopImmediatePropagation();
      const node = hovered || document.activeElement;
      const el = targetOf(node);
      if (el) giveOrTake(el, e.shiftKey, node);
    }
  }, true);
  window.addEventListener('keyup', e => { shiftDown = e.shiftKey; }, true);

  return {
    start: startPicking,
    stop: () => { if (picking) stopPicking(); },
    on: () => picking,
    /** What is picked so far. */
    picked: () => picks.map(p => ({ label: p.name || p.label, all: p.all, weak: !!p.weak })),
    /** The list's owner renamed a pick, or removed it (no name); without an id, removed them all. */
    change: (id, name) => {
      const p = picks.find(x => x.id === id);
      if (!id) picks = [];
      else if (p && !name) drop(p);
      else if (p && !p.all) p.name = name;
    }
  };
}
