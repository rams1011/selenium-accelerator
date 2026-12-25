// Runs in the page (apart from the page's own scripts) when the person picks or captures. The scanner, the frame and
// dialog scripts and pick mode are put in by ExtensionWriter from the ones --watch uses. Results go to the panel.
(() => {
  if (globalThis.__accPage) return;
  const SETTINGS = /*SETTINGS*/;
  const EVERYTHING = { include: SETTINGS.include, max: SETTINGS.max, rows: SETTINGS.rows, dataValues: [] };

  function scanner() {
    /*SCANNER*/
  }
  function framesIn() {
    /*FRAMES*/
  }
  function markDialog() {
    /*DIALOG*/
  }

  let helpers;
  const S = () => {
    if (!helpers) {
      helpers = (() => {
        /*SCAN*/
        return { kindOf, candidates, pick, baseName, kindOfPicked, pickedName, pickedCandidates, dropdownBox, findRows, pickedRow };
      })();
    }
    return helpers;
  };

  /*PICK*/

  /** Runs the scan and keeps the locators that find exactly one element, as Scanner.verify does. */
  function scan(options, dropped) {
    const found = scanner(Object.assign({}, EVERYTHING, options));
    if (found.error) return { elements: [], notes: [found.error] };
    const elements = found.elements.filter(e => {
      const strategies = [];
      e.locators = e.locators.filter((l, i) => {
        const at = accFindAll(l, e.params);
        if (at.length !== 1) return false;
        if (!e.tag) e.tag = at[0].tagName.toLowerCase();
        strategies.push((e.strategies || [])[i] || '');
        return true;
      });
      e.strategies = strategies;
      if (!e.locators.length && dropped) dropped.push(e.name);
      return e.locators.length > 0;
    });
    return { elements, notes: found.notes || [] };
  }

  /** Web components whose content the browser hides from page scripts: tests couldn't find anything in them either. */
  function closedComponents() {
    const read = typeof chrome !== 'undefined' && chrome.dom && chrome.dom.openOrClosedShadowRoot;
    if (!read) return [];
    const names = [...document.querySelectorAll('*')].filter(e => {
      if (!e.localName.includes('-') || e.localName.startsWith('acc-') || e.shadowRoot) return false;
      try { return !!read(e); } catch (x) { return false; }
    }).map(e => e.localName);
    return [...new Set(names)];
  }

  // Which frame of the page this is: the page tells each frame its number, so its elements get the frame's name
  let frameNo = -1;
  if (window !== window.top) {
    window.addEventListener('message', e => {
      if (window.parent === window.top && e.source === window.parent && e.data && Number.isInteger(e.data.accFrame)) frameNo = e.data.accFrame;
    });
  }

  const about = () => ({ url: location.href, title: document.title, picking: !!picker && picker.on() });

  /** Everything on the page, or in its open dialog. */
  function capture() {
    if (picker) picker.stop();
    const dialog = markDialog(SETTINGS.dialogs);
    try {
      const scope = dialog ? '[data-acc-explore]' : null;
      const dropped = [];
      const found = scan({ scope }, dropped);
      const frames = (framesIn(scope) || []).map((f, i) => {
        const locator = f.locators.find(l => accFindAll(l).length === 1);
        const el = locator && accFindAll(locator)[0];
        if (!el) return null;
        try { el.contentWindow.postMessage({ accFrame: i }, '*'); } catch (e) { }
        let origin = '';
        try { origin = new URL(el.src || 'about:blank', location.href).origin; } catch (e) { }
        return { no: i, name: f.name, locator, origin: origin === 'null' ? '' : origin };
      }).filter(Boolean);
      return Object.assign(about(), { dialog, frames, dropped, closed: closedComponents() }, found);
    } finally {
      document.querySelectorAll('[data-acc-explore]').forEach(e => e.removeAttribute('data-acc-explore'));
    }
  }

  /** In a frame of the page: its elements, with the number the page gave it. Null in the page itself. */
  async function captureFrame() {
    if (window === window.top || window.parent !== window.top) return null;
    for (let i = 0; i < 20 && frameNo < 0; i++) await new Promise(r => setTimeout(r, 25));
    return frameNo < 0 ? null : Object.assign({ no: frameNo }, scan({ shadow: true }));
  }

  /** What the person picked (marked by pick mode), scanned as Capture.addPicked does; takes the marks off. */
  function picked(items) {
    const notes = [];
    try {
      const elements = items.some(i => !i.all) ? scan({ picked: '[data-acc-pick]', shadow: false }).elements : [];
      for (const i of items.filter(x => x.all)) {
        const inside = scan({ scope: '[data-acc-pick-all="' + i.n + '"]', withRoot: true }).elements;
        inside.forEach(e => { e.pick = 'all:' + i.n; });
        elements.push(...inside);
      }
      const firsts = new Set();
      const kept = elements.filter(e => !firsts.has(e.locators[0]) && firsts.add(e.locators[0]));
      for (const i of items) {
        if (!elements.some(e => e.pick === (i.all ? 'all:' + i.n : i.n))) {
          notes.push("'" + i.label + "' was not added: no locator finds only it" + (i.all ? ', or anything in it' : ''));
        }
      }
      return Object.assign(about(), { elements: kept, notes });
    } finally {
      ['data-acc-pick', 'data-acc-pick-all', 'data-acc-pick-name'].forEach(a =>
        document.querySelectorAll('[' + a + ']').forEach(e => e.removeAttribute(a)));
    }
  }

  let picker;
  const tell = async message => chrome.runtime.sendMessage(message);   // rejects when the panel is closed

  /** Starts or stops picking. Each pick goes to the panel at once, which answers with the name it got. */
  function pick(on) {
    if (!picker) {
      document.querySelectorAll('acc-picker').forEach(e => e.remove());   // left by an earlier version of the extension
      const host = document.createElement('acc-picker');
      host.style.cssText = 'position:fixed;right:12px;bottom:12px;z-index:2147483647;display:block;pointer-events:none;';   // the label covers nothing: clicks go to what is under it
      const root = host.attachShadow({ mode: 'closed' });
      const style = new CSSStyleSheet();   // not a <style>: a page's security policy can forbid those
      style.replaceSync(':host{all:initial}.status{padding:4px 10px;border-radius:6px;background:#1f2328;color:#fff;'
        + 'font:12px/1.4 system-ui,sans-serif}.status[hidden]{display:none}' + PICK_CSS);
      root.adoptedStyleSheets = [style];
      const marks = document.createElement('div');
      marks.className = 'marks';
      marks.setAttribute('aria-hidden', 'true');
      const status = document.createElement('div');
      status.className = 'status';
      status.setAttribute('role', 'status');
      root.append(marks, status);
      document.documentElement.appendChild(host);
      picker = pickMode({
        host, marks, helpers: S, hold: true,
        blocked: () => false,
        status: text => { status.hidden = false; status.textContent = text; },
        hideStatus: () => { status.hidden = true; },
        changed: now => { tell({ type: 'acc-picking', on: now }).catch(() => {}); },
        remove: id => { tell({ type: 'acc-unpicked', pick: id }).catch(() => {}); },
        add: async item => {
          let result;
          try { result = picked([item]); } catch (e) { result = Object.assign(about(), { elements: [], notes: [String(e.message || e)] }); }
          let answer;
          try { answer = await tell({ type: 'acc-picked', pick: item.id, result }); } catch (e) { }
          if (!answer) { picker.stop(); return ''; }   // no panel to put it in: give the page back
          if (picker.on()) status.textContent = answer.name ? 'Picking, Esc to stop' : answer.why + ' · Esc to stop';
          return answer.name;
        }
      });
    }
    if (on) picker.start(); else picker.stop();
    return picker.on();
  }

  /** The panel renamed or removed something picked: the outlines follow. */
  function pickChanged(id, name) {
    if (picker) picker.change(id, name);
  }

  let pointers = [];

  /** Outlines these elements for a moment, the first one scrolled to; returns how many of them can be seen. */
  function outline(elements) {
    pointers.forEach(p => p.remove());
    if (elements.length) elements[0].scrollIntoView({ block: 'center', inline: 'nearest' });
    const boxes = elements.map(e => e.getBoundingClientRect()).filter(r => r.width > 0 && r.height > 0);
    const mine = boxes.slice(0, 200).map(r => {
      const host = document.createElement('acc-pointer');
      host.style.cssText = 'position:fixed;z-index:2147483647;pointer-events:none;box-sizing:border-box;border:3px solid #4f46e5;'
        + 'border-radius:4px;background:rgba(79,70,229,.12);left:' + (r.left - 4) + 'px;top:' + (r.top - 4) + 'px;width:' + (r.width + 8)
        + 'px;height:' + (r.height + 8) + 'px';
      document.documentElement.appendChild(host);
      return host;
    });
    pointers = mine;
    setTimeout(() => mine.forEach(p => p.remove()), 2000);
    return boxes.length;
  }

  /** Shows where an element is, for a moment. False when it isn't on the page now. */
  const point = (locator, params) => outline(accFindAll(locator, params).slice(0, 1)) > 0;

  /** Outlines everything a typed locator finds: { found, seen }, or { error } when it can't be read. */
  function test(typed) {
    try {
      const found = accFind(/^\.\.?\//.test(typed) ? 'xpath=' + typed : typed).filter(e => e instanceof Element && !e.localName.startsWith('acc-'));
      return { found: found.length, seen: outline(found) };
    } catch (e) {
      return { error: true };
    }
  }

  /** How many elements each locator finds now. */
  const count = (locators, params) => locators.map(l => accFindAll(l, params).length);

  globalThis.__accPage = { about, capture, captureFrame, pick, pickChanged, point, test, count, picker: () => picker };
})();
