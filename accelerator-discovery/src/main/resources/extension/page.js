// Runs in the page (apart from the page's own scripts) when the person picks or captures. The scanner, the frame and
// dialog scripts and pick mode are put in by ExtensionWriter from the ones --watch uses. Results go to the panel.
(() => {
  if (globalThis.__accPage) return;
  const SETTINGS = /*SETTINGS*/;
  const EVERYTHING = { include: SETTINGS.include, max: SETTINGS.max, rows: SETTINGS.rows, generic: SETTINGS.generic, dataValues: [] };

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
        return { kindOf, candidates, pick, baseName, kindOfPicked, pickedName, pickedCandidates, dropdownBox, findRows, pickedRow, isLayoutTable, placeholderOf };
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

  /** Text as XPath's normalize-space() gives it: what the page's source has, before any CSS upper case. */
  const spaced = el => el.textContent.replace(/[ \t\r\n]+/g, ' ').trim();
  const usable = t => !!t && t.length <= 80 && !/[\\\u00a0]|\$\{/.test(t) && !(t.includes("'") && t.includes('"'));

  /** The text a cell's row can be found by: all of it, or in a cell with several lines its link or first real text. */
  function rowText(cell) {
    if (cell.querySelector('input, select, textarea')) return '';
    const oneLine = el => !!el.innerText.trim() && !/[\n\t]/.test(el.innerText.trim()) && usable(spaced(el));
    if (oneLine(cell)) return spaced(cell);
    const seen = [...cell.querySelectorAll('*')].filter(e => e instanceof HTMLElement && e.getClientRects().length && oneLine(e) && /\p{L}{2}/u.test(spaced(e)));
    const leaves = seen.filter(e => !e.children.length);
    // not the initials beside a name
    const best = seen.find(e => e.tagName === 'A') || leaves.find(e => spaced(e).length > 3) || leaves[0];
    return best ? spaced(best) : '';
  }

  // columns that say which record a row is, before those that only happen to differ now, such as a role
  const IDENTIFIES = /\b(name|id|code|number|no|e-?mail|reference|ref|title|subject)\b/i;

  /**
   * The cell a person clicked in a table: { element }, an element for the list whose locator is plain XPath: the row
   * by a text in it (${...}), the column by its header. null when no such locator finds the cell and only it. Null
   * for a header, and in a layout table. picked: the table's own element.
   */
  function cellOf(table, cell, picked) {
    if (cell.closest('table, [role=grid]') !== table || S().isLayoutTable(table)) return null;
    const native = table.tagName === 'TABLE';
    const isHead = r => r.cells.length > 0 && (!!r.closest('thead') || [...r.cells].every(c => c.tagName === 'TH'));
    const row = native ? cell.parentElement : cell.closest('[role=row]');
    if (native && isHead(row)) return null;
    const none = { element: null };
    if (!row) return none;

    let heads, rows, under;
    let attr = null;   // in a grid: what says which column a cell is in
    if (native) {
      const all = [...table.rows];
      const first = all.findIndex(r => !isHead(r));
      const top = all[first - 1];
      const plain = r => r.cells.length === top.cells.length && [...r.cells].every(c => c.colSpan === 1);
      if (!top || !plain(top) || !plain(row)) return none;   // cells that span others shift the columns
      heads = [...top.cells];
      rows = all.slice(first).filter(r => !isHead(r) && plain(r));
      under = (r, i) => r.cells[i];
    } else {
      heads = [...table.querySelectorAll('[role=columnheader]')];
      attr = ['aria-colindex', 'col-id'].find(a => cell.hasAttribute(a) && heads.some(h => h.getAttribute(a) === cell.getAttribute(a)));
      const cells = r => [...r.querySelectorAll('[role=gridcell], [role=cell]')];
      rows = [...table.querySelectorAll('[role=row]')].filter(r => cells(r).length);
      under = (r, i) => (attr ? cells(r).find(c => c.getAttribute(attr) === heads[i].getAttribute(attr)) : cells(r)[i]);
    }
    const at = heads.findIndex((h, i) => under(row, i) === cell);
    if (at < 0 || !usable(spaced(heads[at])) || (native && heads[at].tagName !== 'TH')) return none;

    const keys = heads.map((h, i) => {
      const own = i === at ? null : under(row, i);
      const text = own && rowText(own);
      if (!text) return null;
      const column = rows.map(r => { const c = under(r, i); return c ? rowText(c) : ''; });
      if (rows.length > 1 && column.every((t, n) => t === String(n + 1))) return null;   // row numbers: they say nothing about the row
      const repeats = new Set(column.filter(Boolean)).size < column.filter(Boolean).length;
      return { text, name: S().placeholderOf(spaced(h)) || 'row',
        rank: (repeats ? 4 : /\p{L}/u.test(text) ? 0 : 2) + (IDENTIFIES.test(spaced(h)) || own.querySelector('a') ? 0 : 1) };
    }).filter(Boolean).sort((a, b) => a.rank - b.rank);

    const any = native ? '//table' : "//*[@role='grid']";
    const bases = picked.locators.map((l, i) => ({ weak: picked.strategies[i] === 'position',
      path: l.startsWith('id=') ? (native ? '//table' : '//*') + '[@id=' + accXpathText(l.slice(3)) + ']' : /^(xpath=|\/\/)/.test(l) ? l.replace(/^xpath=/, '') : '' }))
      .filter(b => b.path);
    if (table.getAttribute('aria-label')) bases.push({ path: any + '[@aria-label=' + accXpathText(table.getAttribute('aria-label')) + ']' });
    bases.push({ path: any });
    bases.sort((a, b) => !!a.weak - !!b.weak);

    const is = '[normalize-space()=' + accXpathText(spaced(heads[at])) + ']';
    const head = native ? '//th' + is : "//*[@role='columnheader']" + is;
    const own = native ? 'ancestor::table[1]' : "ancestor::*[@role='grid'][1]";
    const column = attr ? "//*[@role='gridcell' or @role='cell'][@" + attr + '=' + own + head + '/@' + attr + ']'
      : '/*[count(' + own + head + '/preceding-sibling::*)+1]';
    for (const key of keys) {
      const quote = key.text.includes("'") ? '"' : "'";
      const params = { [key.name]: key.text };
      for (const base of bases) {
        // the table must have the header: without it the count would be 0, and the first column would be read
        const locator = base.path + '[.' + head + ']' + (native ? '//tr' : "//*[@role='row']")
          + '[.//*[normalize-space()=' + quote + '${' + key.name + '}' + quote + ']]' + column;
        const found = accFindAll(locator, params);
        if (found.length !== 1 || found[0] !== cell) continue;
        return { element: { name: spaced(heads[at]) + ' cell', kind: 'cell', tag: cell.tagName.toLowerCase(), locators: [locator],
          strategies: [base.weak ? 'position' : 'cell'], quality: base.weak ? 'weak' : 'ok', params, rules: {} } };
      }
    }
    return none;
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
          try {
            result = picked([item]);
            const cell = item.cell && result.elements.length === 1 ? cellOf(item.cell.closest('table, [role=grid]'), item.cell, result.elements[0]) : null;
            if (cell) result.cell = cell;
          } catch (e) { result = Object.assign(about(), { elements: [], notes: [String(e.message || e)] }); }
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
