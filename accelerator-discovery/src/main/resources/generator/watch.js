// --watch: a "Capture" button (bottom right) and Alt+Shift+C, so the person navigating can ask for what is on screen
// now (an open dialog, tab or panel) to be added to the page file, and a "Pick" button (Alt+Shift+P) to choose the
// elements to add one by one. The buttons live in a closed shadow root: the page scanner never sees them. With
// WebDriver BiDi a request goes straight to the generator over a channel (__accSend); without it requests are kept
// here and collected by the generator (window.__accWatchTake, window.__accWatchTakePicks).
(() => {
  if (window.__accWatch || window !== window.top) return;   // the top page only, not its frames
  window.__accWatch = true;
  let requests = 0;
  let flash = () => {};
  window.__accWatchTake = () => { const n = requests; requests = 0; return n; };
  window.__accWatchCapture = () => {
    if (typeof __accSend === 'function') __accSend('capture'); else requests++;
    flash();
  };

  // While the generator scans or captures, the page takes no clicks or typing: a change in the middle of a scan
  // would mix two states in one page file. Set by __accWatchStatus (busy); lifted after 30 s whatever happens.
  let blocked = false;
  let liftTimer;
  const swallow = e => { if (blocked) { e.preventDefault(); e.stopImmediatePropagation(); } };
  ['keydown', 'keypress', 'keyup', 'beforeinput', 'paste', 'drop'].forEach(t => window.addEventListener(t, swallow, true));

  // The page scanner's naming and locator helpers, made once on first use (the page has a body by then)
  let helpers;
  const S = () => {
    if (!helpers || !helpers.kindOf) {
      helpers = (() => {
        /*SCAN*/
        return { kindOf, candidates, pick, baseName, kindOfPicked, pickedName, pickedCandidates, dropdownBox,
          findRows, slotElement, paramOf };
      })();
    }
    return helpers;
  };

  // The element you click, named as the page files name it, so a click that opens another page becomes a step of a
  // navigation test ('flows'). Only clicks: nothing typed and no field value is read. With BiDi it goes straight to the
  // generator; it is also kept in sessionStorage, so the click that loads the next page survives that load.
  function describe(target) {
    const s = S();
    const kind = s.kindOf(target);
    // in a row: the row's element ("Edit row button") and the values that say which row it was
    const at = s.findRows(document.body).at(target);
    const row = at && (at.c.table || !s.paramOf(target, kind))
      ? s.slotElement(at, at.slot.members.find(m => m.el === target).row) : null;
    if (row) return { name: row.name, kind: kind, locators: row.locators, values: row.params };
    const chosen = s.pick(s.candidates(target, kind));
    return { name: s.baseName(target, kind), kind: kind, locators: chosen.map(c => c.locator) };
  }
  const CLICK_KEY = '__acc_watch_click';
  window.__accWatchClick = () => {
    try { const v = sessionStorage.getItem(CLICK_KEY); sessionStorage.removeItem(CLICK_KEY); return v; } catch (x) { return null; }
  };
  document.addEventListener('click', e => {
    if (blocked || picking || !(e.target instanceof Element)) return;
    const el = e.target.closest('a, button, summary, [role=button], [role=link], [role=tab], [role=menuitem], '
      + '[role=option], [role=treeitem]');
    if (!el) return;
    let d;
    try { d = describe(el); } catch (x) { return; }
    if (!d.locators.length) return;
    const click = JSON.stringify({ name: d.name, kind: d.kind, locators: d.locators, values: d.values || {}, url: location.href, time: Date.now() });
    try { sessionStorage.setItem(CLICK_KEY, click); } catch (x) { }
    if (typeof __accSend === 'function') __accSend('click:' + click);
  }, true);

  const host = document.createElement('acc-watch');
  host.style.cssText = 'position:fixed;right:12px;bottom:12px;z-index:2147483647;display:block;';
  const root = host.attachShadow({ mode: 'closed' });
  root.innerHTML = '<style>'
    + ':host{all:initial}'
    + '.bar{display:flex;align-items:center;gap:8px;font:13px/1.3 system-ui,sans-serif}'
    + '.status{max-width:340px;padding:7px 12px;border-radius:6px;background:#1f2328;color:#fff;'
    + 'box-shadow:0 2px 8px rgba(0,0,0,.25);opacity:0;transform:translateY(4px);transition:opacity .2s,transform .2s}'
    + '.status.show{opacity:1;transform:none}'
    + '.status.busy::before{content:"";display:inline-block;width:9px;height:9px;margin-right:7px;border-radius:50%;'
    + 'border:2px solid #fff;border-right-color:transparent;vertical-align:-1px;animation:spin .8s linear infinite}'
    + '.status.done{background:#1a7f37}.status.info{background:#1f2328}.status.warn{background:#9a6700}'
    + '@keyframes spin{to{transform:rotate(360deg)}}'
    + '@media (prefers-reduced-motion:reduce){.status{transition:none}.status.busy::before{animation:none}}'
    + 'button{font:600 13px system-ui,sans-serif;padding:8px 14px;border-radius:6px;border:1px solid #1a7f37;'
    + 'background:#fff;color:#1a7f37;box-shadow:0 2px 8px rgba(0,0,0,.25);cursor:pointer}'
    + 'button.on{background:#1a7f37;color:#fff}'
    + 'button:focus-visible{outline:2px solid #0969da;outline-offset:2px}'
    + '.shield{display:none;position:fixed;inset:0;cursor:progress;background:rgba(255,255,255,.08)}'
    + '.shield.on{display:block}'
    + '.marks{position:fixed;inset:0;pointer-events:none}'
    + '.box{position:fixed;box-sizing:border-box;border:2px solid #0969da;background:rgba(9,105,218,.08);border-radius:3px}'
    + '.box.sel{border-color:#1a7f37;background:rgba(26,127,55,.10)}.box.all{border-style:dashed}'
    + '.tag{position:absolute;left:-2px;bottom:100%;margin-bottom:2px;white-space:nowrap;padding:2px 6px;border-radius:4px;'
    + 'font:600 12px/1.3 system-ui,sans-serif;background:#0969da;color:#fff}'
    + '.box.sel .tag{background:#1a7f37}.tag .weak{color:#ffd33d;font-weight:400}'
    + '.box.below .tag{bottom:auto;top:100%;margin:2px 0 0}'
    + '.list{display:none;position:absolute;right:0;bottom:100%;margin-bottom:8px;min-width:280px;max-height:50vh;overflow:auto;'
    + 'padding:8px;border-radius:6px;background:#fff;color:#1f2328;box-shadow:0 2px 12px rgba(0,0,0,.3);font:13px/1.3 system-ui,sans-serif}'
    + '.list.on{display:block}.list p{margin:0 0 6px;color:#57606a}'
    + '.row{display:flex;align-items:center;gap:6px;margin:4px 0}.row b{min-width:18px;color:#1a7f37}'
    + '.row input{flex:1;font:13px system-ui,sans-serif;padding:3px 6px;border:1px solid #d0d7de;border-radius:4px}'
    + '.row small{color:#57606a}.row button{padding:2px 7px;box-shadow:none;border-color:#d0d7de;color:#57606a}'
    + '</style>'
    + '<div class="shield" aria-hidden="true"></div>'
    + '<div class="marks" aria-hidden="true"></div>'
    + '<div class="list" role="dialog" aria-label="Picked elements"></div>'
    + '<div class="bar"><div class="status" role="status" aria-live="polite"></div>'
    + '<button type="button" class="pick" title="Choose the elements to add: click an element, Shift+click a container for'
    + ' everything in it, Enter to add, Esc to cancel. Shortcut: Alt+Shift+P">Pick</button>'
    + '<button type="button" class="capture" title="Page generator (--watch). New pages, forms and dialogs are added by themselves;'
    + ' click to add anything else on screen now. Shortcut: Alt+Shift+C">Capture</button></div>';
  const button = root.querySelector('button.capture');
  const pickButton = root.querySelector('button.pick');
  const status = root.querySelector('.status');
  const shield = root.querySelector('.shield');
  const marks = root.querySelector('.marks');
  const list = root.querySelector('.list');
  const block = on => {
    blocked = on;
    shield.classList.toggle('on', on);
    clearTimeout(liftTimer);
    if (on) liftTimer = setTimeout(() => block(false), 30000);
  };
  // The generator's step is over: the page takes input again, and a busy message without an outcome goes away
  window.__accWatchIdle = () => {
    block(false);
    if (status.classList.contains('busy')) status.className = 'status';
  };
  let hideTimer;
  // Set by the generator: what it is doing (busy) or has done (done / info / warn). Done messages fade after a while.
  window.__accWatchStatus = (text, kind) => {
    block(kind === 'busy');
    clearTimeout(hideTimer);
    window.__accWatchLast = text;
    status.textContent = text;
    status.className = 'status show ' + (kind || 'info');
    if (kind !== 'busy' && !picking) hideTimer = setTimeout(() => status.classList.remove('show'), 4500);
  };
  // Keep the click to ourselves: a dialog that closes on "click outside" stays open while it is captured. Keys typed
  // in the list of picks stay here too.
  ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click', 'keydown', 'keypress', 'keyup', 'input']
    .forEach(t => host.addEventListener(t, e => e.stopPropagation()));
  button.addEventListener('click', () => window.__accWatchCapture());
  // The generator collects the request within half a second and then reports what it added
  flash = () => window.__accWatchStatus('Page generator: capture requested…', 'busy');

  // ------------------------------------------------------------------ pick mode
  // Point at elements to add only those. Hovering outlines the element with the name it will get; a click selects it
  // (the page doesn't get the click), Shift+click selects a container (everything in it), ↑/↓ choose the parent or go
  // back down, Space selects what is outlined (for menus opened with the keyboard), Enter adds, Esc cancels. Sent as
  // pick:{url, items: [{n, all, label}]}; each element is marked data-acc-pick(-all)=n (and data-acc-pick-name when
  // renamed) for the generator to scan, which removes the marks.
  let picking = false;
  let picks = [];        // { el, all, label, name (typed or ''), suggested }
  let hovered = null;    // the element under the pointer (or focused), before ↑/↓
  let up = 0;            // how many parents above it
  let frame = 0;
  const PICK_QUEUE = [];
  window.__accWatchTakePicks = () => PICK_QUEUE.splice(0, PICK_QUEUE.length);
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
    try { el = S().dropdownBox(el); } catch (x) { }
    for (let i = 0; i < up && el.parentElement && el.parentElement !== document.body; i++) el = el.parentElement;
    return el === document.body || el === document.documentElement ? null : el;
  }

  /** What the element will be called and whether it has only a positional locator. */
  function look(el, all) {
    try {
      const s = S();
      if (all) return { label: s.baseName(el, s.kindOf(el)).replace(/ field$/, '') || el.tagName.toLowerCase(), weak: false };
      const kind = s.kindOfPicked(el);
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
    picks.forEach((p, i) => {
      if (p.el.isConnected) box(p.el, 'sel' + (p.all ? ' all' : ''), (i + 1) + '. ' + (p.name || p.label) + (p.all ? ' · all inside' : ''), p.weak);
    });
    const el = targetOf(hovered);
    if (el && !picks.some(p => p.el === el)) {
      const l = look(el, shiftDown);
      box(el, shiftDown ? 'all' : '', l.label + (shiftDown ? ' · all inside' : ''), l.weak);
    }
    frame = requestAnimationFrame(draw);
  }

  function showList() {
    list.textContent = '';
    list.classList.toggle('on', picking && picks.length > 0);
    if (!picks.length) return;
    const p = document.createElement('p');
    p.textContent = 'Picked: rename if you like, then Add (Enter). Esc cancels.';
    list.appendChild(p);
    picks.forEach((item, i) => {
      const row = document.createElement('div');
      row.className = 'row';
      const n = document.createElement('b');
      n.textContent = (i + 1) + '.';
      row.appendChild(n);
      if (item.all) {
        const s = document.createElement('small');
        s.textContent = 'everything inside ' + item.label;
        s.style.flex = '1';
        row.appendChild(s);
      } else {
        const input = document.createElement('input');
        input.value = item.name || item.label;
        input.setAttribute('aria-label', 'Name of pick ' + (i + 1));
        input.addEventListener('input', () => { item.name = input.value.trim() === item.label ? '' : input.value.trim(); });
        row.appendChild(input);
      }
      const x = document.createElement('button');
      x.type = 'button';
      x.textContent = '×';
      x.title = 'Remove';
      x.addEventListener('click', () => { picks.splice(i, 1); showList(); countOnButton(); });
      row.appendChild(x);
      list.appendChild(row);
    });
  }

  const countOnButton = () => {
    pickButton.textContent = picking ? (picks.length ? 'Add (' + picks.length + ')' : 'Cancel') : 'Pick';
    pickButton.classList.toggle('on', picking);
  };

  function startPicking() {
    if (picking || blocked) return;
    picking = true;
    picks = [];
    up = 0;
    document.documentElement.style.setProperty('cursor', 'crosshair', 'important');
    window.__accWatchStatus('Pick: click elements, Shift+click a container, ↑/↓ parent, Enter adds, Esc cancels', 'info');
    countOnButton();
    showList();
    frame = requestAnimationFrame(draw);
  }

  function stopPicking() {
    picking = false;
    hovered = null;
    cancelAnimationFrame(frame);
    marks.textContent = '';
    document.documentElement.style.removeProperty('cursor');
    countOnButton();
    showList();
    status.classList.remove('show');
  }

  function send() {
    const chosen = picks.filter(p => p.el.isConnected);
    stopPicking();
    if (!chosen.length) return;
    document.querySelectorAll('[data-acc-pick], [data-acc-pick-all], [data-acc-pick-name]').forEach(e => {
      e.removeAttribute('data-acc-pick'); e.removeAttribute('data-acc-pick-all'); e.removeAttribute('data-acc-pick-name');
    });
    const items = chosen.map((p, i) => {
      const n = String(i + 1);
      p.el.setAttribute(p.all ? 'data-acc-pick-all' : 'data-acc-pick', n);
      if (p.name && !p.all) p.el.setAttribute('data-acc-pick-name', p.name);
      return { n, all: p.all, label: p.name || p.label };
    });
    const message = JSON.stringify({ url: location.href, items });
    if (typeof __accSend === 'function') __accSend('pick:' + message); else PICK_QUEUE.push(message);
    window.__accWatchStatus('Page generator: adding ' + items.length + ' picked element(s)…', 'busy');
  }

  function toggle(el, all) {
    if (!el) return;
    const i = picks.findIndex(p => p.el === el);
    if (i >= 0) picks.splice(i, 1);
    else picks.push(Object.assign({ el, all, name: '' }, look(el, all)));
    up = 0;
    showList();
    countOnButton();
  }

  window.__accWatchPick = startPicking;
  // For scripts and tests (the list is in a closed shadow root): what is picked so far, and renaming the n-th pick
  window.__accWatchPicked = () => picks.map(p => ({ label: p.name || p.label, all: p.all, weak: !!p.weak }));
  window.__accWatchRename = (n, name) => {
    const p = picks[n - 1];
    if (p && !p.all) { p.name = String(name || '').trim() === p.label ? '' : String(name || '').trim(); showList(); }
  };
  pickButton.addEventListener('click', () => {
    if (!picking) startPicking();
    else if (picks.length) send();
    else stopPicking();
  });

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
    if (e.type === 'click') toggle(targetOf(e.target), e.shiftKey);
  };
  ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click', 'dblclick', 'auxclick', 'contextmenu', 'submit']
    .forEach(t => window.addEventListener(t, take, true));

  window.addEventListener('keydown', e => {
    if (e.altKey && e.shiftKey && e.code === 'KeyC') {
      e.preventDefault();
      e.stopPropagation();
      if (picking) stopPicking();
      window.__accWatchCapture();
      return;
    }
    if (e.altKey && e.shiftKey && e.code === 'KeyP') {
      e.preventDefault();
      e.stopPropagation();
      if (!picking) startPicking(); else if (picks.length) send(); else stopPicking();
      return;
    }
    shiftDown = e.shiftKey;
    if (!picking) return;
    const inList = ours(e);
    if (e.key === 'Escape') { e.preventDefault(); e.stopImmediatePropagation(); stopPicking(); return; }
    if (e.key === 'Enter') { e.preventDefault(); e.stopImmediatePropagation(); if (picks.length) send(); return; }
    if (inList) return;   // typing a name
    if (e.key === 'ArrowUp' || e.key === 'ArrowDown') {
      e.preventDefault();
      e.stopImmediatePropagation();
      up = Math.max(0, up + (e.key === 'ArrowUp' ? 1 : -1));
    } else if (e.key === ' ') {
      e.preventDefault();
      e.stopImmediatePropagation();
      toggle(targetOf(hovered || document.activeElement), e.shiftKey);
    }
  }, true);
  window.addEventListener('keyup', e => { shiftDown = e.shiftKey; }, true);

  // Outside <body>, so apps that replace the body keep the button; put back if something removes it
  const place = () => {
    if (document.documentElement && !document.documentElement.contains(host)) {
      document.documentElement.appendChild(host);
    }
  };
  place();
  setInterval(place, 1000);
})();
