// ------------------------------------------------------------------ rows
// Rows, cards and list items that hold the same controls become one element per control ("slot"), found by the row's
// key: the text that tells rows apart ("Delete row button" for ${name}). Part of scan.js (put in at its ROWS comment),
// and through it of watch.js, which names the row and the control of a click with it.
//   collection = { container, table, items, header, headers, key, rowX, slots, slotOf }
//   key        = { parts: [{ name, values (one per item) }], index: true when it is only the row's number }
//   slot       = { kind, members: [{ el, item, row, hidden, shown, label, same, icon }], value, number }
const ROWS = Object.assign({ on: true, min: 2, max: 25, hover: false, icons: [] }, opts.rows || {});
const ROW_CONTROLS = 'a[href], button, input:not([type=hidden]), select, textarea, [contenteditable=""], '
  + '[contenteditable=true], [role=button], [role=link], [role=checkbox], [role=radio], [role=switch], [role=combobox], '
  + '[role=textbox], [role=tab], [role=menuitem]';
const ROWS_ALL = 500;   // more rows than this in one list: the rest are left as they are
const ROW_TABLES = 'table, [role=table], [role=grid], [role=treegrid]';
const NOT_ROWS = 'aside, nav, header, footer, [role=navigation], [role=tablist], [role=menu], [role=menubar]';
const ROW_STATE = new RegExp('^(active|selected|on|off|is-.*|has-.*|odd|even|first|last|checked|current|expanded|collapsed|'
  + 'highlight(ed)?|disabled|hover(ed)?|focus(ed)?|'
  + '.*[-_]+(active|selected|odd|even|first|last|checked|current|expanded|collapsed|disabled|hover))$', 'i');
const FIELD_KINDS = ['field', 'dropdown', 'checkbox', 'radio', 'file input'];
const KEY_HEADERS = ['name', 'id', 'title', 'number', 'code', 'email', 'username'];
const ACTION_HEADER = /^(actions?|options?|operations?)$/i;
const TEST_IDS = ['data-testid', 'data-test-id', 'data-test', 'data-qa', 'data-cy'];

function xAll(xp, ctx) {
  try {
    const r = document.evaluate(xp, ctx || document, null, XPathResult.ORDERED_NODE_SNAPSHOT_TYPE, null);
    const out = [];
    for (let i = 0; i < r.snapshotLength; i++) out.push(r.snapshotItem(i));
    return out;
  } catch (e) {
    return [];
  }
}

/** An XPath condition for a class: the short form when it finds the same elements on this page. */
function classX(cls) {
  return q("[class*='" + cls + "']").length === q('.' + CSS.escape(cls)).length ? "contains(@class, '" + cls + "')"
    : "contains(concat(' ', normalize-space(@class), ' '), ' " + cls + " ')";
}

const rowClasses = el => [...el.classList].filter(c => stableClass(c) && !ROW_STATE.test(c));
const rowSig = el => el.tagName + '|' + (el.getAttribute('role') || '') + '|' + rowClasses(el).sort().join('.');
/** Text with data in it (a date, an amount, a record number): not for a locator or a name. */
const hasData = s => dataAt(s) >= 0 || !!paramIn(s);
const wordsOf = s => (s || '').replace(/([a-z])([A-Z])/g, '$1 $2').toLowerCase().split(/[^a-z]+/).filter(Boolean);

// ---------------------------------------------------------------- icons

const ICON_FONT = /(^|\s)(material-icons|material-symbols|mat-icon)/i;
const ICON_NOISE = new RegExp('^(bi|fa|fas|far|fab|fal|fad|mdi|icon|icons|anticon|glyphicon|oxd-icon|ti|ri|la|pi|'
  + 'fa-(solid|regular|light|brands|fw|lg|sm|xs|xl|\\dx)|svg-inline--fa|.*(small|medium|large|root|svgicon).*)$', 'i');
const isIcon = el => el.tagName.toLowerCase() === 'mat-icon' || ICON_FONT.test(el.getAttribute('class') || '');

/** The icon of a button or link: { name (from the dictionary, '' if unknown), token, cond (an XPath condition) }. */
function iconOf(el) {
  const sources = [];
  const inside = [...el.querySelectorAll('i, svg, use, span, img, mat-icon, title, [data-icon], [data-lucide]')];
  for (const n of inside) {
    const tag = n.tagName.toLowerCase();
    const step = n.namespaceURI === 'http://www.w3.org/1999/xhtml' ? './/' + tag : './/*';
    if (tag === 'title') {
      const t = normText(n);
      if (t) sources.push([t, ".//*[local-name()='title'][normalize-space()=" + xlit(t) + ']']);
      continue;
    }
    if (tag === 'use') {
      const href = (n.getAttribute('href') || n.getAttribute('xlink:href') || '').split('#').pop();
      if (href) sources.push([href, ".//*[local-name()='use'][@*[contains(., " + xlit('#' + href) + ')]]']);
      continue;
    }
    for (const a of ['data-icon', 'data-lucide', ...TEST_IDS]) {
      const v = n.getAttribute(a);
      if (v) sources.push([v, step + '[@' + a + '=' + xlit(v) + ']']);
    }
    if (isIcon(n) && normText(n)) {
      sources.push([normText(n).replace(/_/g, ' '), step + '[normalize-space()=' + xlit(normText(n)) + ']']);
    }
    if (tag === 'img') {
      const file = (n.getAttribute('src') || '').split(/[?#]/)[0].split('/').pop();
      if (file && file.length <= 40) sources.push([file.replace(/\.\w+$/, ''), './/img[contains(@src, ' + xlit(file) + ')]']);
      continue;
    }
    for (const c of n.classList) {
      if (c.length <= 40 && !ICON_NOISE.test(c) && /^[\w-]+$/.test(c)) sources.push([c, step + '[' + classX(c) + ']']);
    }
  }
  // the control's own classes: what it is when nothing inside says it (a "remove" button around a plain drawing)
  const own = [...el.classList].filter(c => stableClass(c) && !ICON_NOISE.test(c)).map(c => [c, classX(c)]);
  if (!inside.length) sources.push(...own);
  for (const list of [sources, own]) {
    for (const [word, name] of ROWS.icons) {
      const hit = list.find(s => wordsOf(s[0]).includes(word));
      if (hit) return { name, token: hit[0], cond: hit[1] };
    }
  }
  const token = sources.find(s => /^(bi|fa|mdi|icon|anticon|glyphicon|ti|ri|la|pi|lucide|feather)-/i.test(s[0]) || /Icon$/.test(s[0]));
  return token ? { name: '', token: token[0], cond: token[1] } : null;
}

/**
 * What a control's icon looks like: its icon class, a sprite's id, else the shapes it draws; '' without one. Pictures
 * (photos, avatars) are left out: they differ from row to row in real data too.
 */
function iconLook(el) {
  const svg = el.querySelector('svg');
  const use = svg && svg.querySelector('use');
  const drawn = !svg ? '' : use ? use.getAttribute('href') || use.getAttribute('xlink:href') || ''
    : [...svg.querySelectorAll('path, circle, rect, ellipse, polygon, polyline, line')]
      .map(n => n.getAttribute('d') || n.getAttribute('points') || n.tagName).join('|').slice(0, 400);
  if (drawn) return drawn;
  const icon = [...el.querySelectorAll('*')].length ? iconOf(el) : null;   // an icon font's class, not the control's
  return icon ? icon.token : '';
}

// ---------------------------------------------------------------- what is in a row

/** The text of a control without a ligature icon's ("delete" in a Material icon font). */
function textNoIcon(el) {
  if (![...el.querySelectorAll('*')].some(isIcon)) return isIcon(el) ? '' : shownText(el);
  const copy = el.cloneNode(true);
  [...copy.querySelectorAll('*')].filter(isIcon).forEach(n => n.remove());
  return clean(copy.textContent);
}

/** What a control in a row calls itself: its label, text, title ...; '' for an icon or a bare checkbox. */
function rowLabel(el, kind) {
  const attr = a => clean(el.getAttribute(a));
  if (FIELD_KINDS.includes(kind)) return labelText(el) || attr('placeholder') || attr('title');
  const img = el.querySelector('img[alt]');
  const text = textNoIcon(el);
  // "R" or "x" with a title: the title says it
  if ((text.length < 2 || symbolOnly(text)) && !labelText(el) && attr('title')) return attr('title');
  return labelText(el) || symbolWord(text) || text || (el.tagName === 'INPUT' ? attr('value') : '') || attr('title')
    || (img ? clean(img.alt) : '');
}

/** Where an element is inside its item, without plain wrappers: label/input with or without a div around it. */
function loosePlaceIn(item, el) {
  const parts = [];
  for (let n = el; n && n !== item; n = n.parentElement) {
    if (n !== el && /^(DIV|SPAN)$/.test(n.tagName) && !n.getAttribute('role')) continue;
    parts.unshift(n.tagName.toLowerCase());
  }
  return parts.join('/');
}

/** Where an element is inside its item: td[2]/div[1]/span[1]; '' for the item itself. */
function placeIn(item, el) {
  const parts = [];
  for (let n = el; n && n !== item; n = n.parentElement) {
    const same = [...n.parentElement.children].filter(c => c.tagName === n.tagName);
    parts.unshift(n.tagName.toLowerCase() + '[' + (same.indexOf(n) + 1) + ']');
  }
  return parts.join('/');
}

const kindIncluded = kind => include.has(FIELD_KINDS.includes(kind) ? 'fields' : kind === 'link' ? 'links' : 'buttons');
/** Can be used: on screen, or a styled checkbox whose label is. */
const usable = (el, kind) => isVisible(el)
  || ['checkbox', 'radio', 'file input'].includes(kind) && !!el.labels && [...el.labels].some(isVisible);

/** The controls of an item, the outermost only: { el, kind, item, hidden, shown (the mouse over the row shows it) }. */
function rowControls(item) {
  const found = [...item.querySelectorAll(ROW_CONTROLS)];
  if (item.matches(ROW_CONTROLS)) found.unshift(item);
  const out = [];
  for (const el of found) {
    const kind = kindOf(el);
    if (!kindIncluded(kind) || kind === 'message' || kind === 'table') continue;
    if (['button', 'link'].includes(kind) && out.some(c => c.el.contains(el) && ['button', 'link'].includes(c.kind))) continue;
    out.push({ el, kind, item, hidden: !usable(el, kind), shown: el.getAttribute('data-acc-hover') === 'yes' });
  }
  return out;
}

/** The texts of an item that could tell it apart: { el, place, value, own (a text node beside others), cell, inLabel }. */
function rowTexts(item, cells) {
  const out = [];
  const skip = 'button, select, textarea, option, script, style, svg, [role=button], [role=combobox], [role=listbox]';
  for (const el of [item, ...item.querySelectorAll('*')]) {
    const node = [...el.childNodes].find(n => n.nodeType === 3 && /[\p{L}\p{N}]/u.test(n.textContent));
    if (!node || isIcon(el)) continue;
    const box = el.closest(skip);
    if (box && box !== item && item.contains(box)) continue;
    // React writes "{number} · {type}" as several text nodes: together they are the text
    const value = (el.children.length ? node : el).textContent.replace(/\s+/g, ' ').trim();
    if (value.length > 100 || !isVisible(el)) continue;
    out.push({
      el, place: placeIn(item, el), value, own: normText(el) !== value,
      cell: cells.findIndex(c => c === el || c.contains(el)), inLabel: !!el.closest('label, legend')
    });
  }
  return out;
}

function cellsOf(row) {
  if (row.tagName === 'TR') return [...row.cells];
  const cells = [...row.querySelectorAll('[role=cell], [role=gridcell], [role=rowheader], [role=columnheader]')]
    .filter(c => c.closest('[role=row]') === row.closest('[role=row]'));
  return cells.length ? cells : [...row.children];
}

/** The column number of a cell: aria-colindex, else its place in the row. */
const colOf = (cells, i) => Number(cells[i] && cells[i].getAttribute('aria-colindex')) || i + 1;

/** The header row's texts by column number. */
function headerTexts(row) {
  const out = {};
  if (!row) return out;
  const cells = cellsOf(row);
  cells.forEach((c, i) => {
    const t = clean((c.innerText || '').split('\n').map(s => s.trim()).find(Boolean) || c.getAttribute('aria-label'));
    if (t && t.length <= 40 && /\p{L}/u.test(t)) out[colOf(cells, i)] = t;
  });
  return out;
}

function isHeaderRow(r) {
  if (r.tagName === 'TR' && (r.closest('thead') || r.cells.length && [...r.cells].every(x => x.tagName === 'TH'))) return true;
  return !!r.querySelector('[role=columnheader]');
}

// ---------------------------------------------------------------- the key

/** A column header as a placeholder name ("Employee Id" -> employeeId); '' when it can't be one. */
function placeholderOf(header) {
  const words = (header || '').replace(/[^A-Za-z0-9]+/g, ' ').trim().split(' ').filter(Boolean);
  const id = words.map((w, i) => i ? w.charAt(0).toUpperCase() + w.slice(1).toLowerCase() : w.toLowerCase()).join('');
  // value, option and ticked are parameters of the generated methods; today is a value of its own
  return /^[a-z]\w{0,29}$/.test(id) && !['value', 'option', 'ticked', 'today'].includes(id) ? id : '';
}

/** The texts at the same place in every item, the best key first; {@code cards}: the items are controls themselves. */
function keyColumns(texts, headers, cellLists, cards) {
  const out = [];
  texts[0].forEach((first, order) => {
    const same = texts.map(list => list.find(t => t.place === first.place));
    if (same.some(t => !t)) return;
    const values = same.map(t => t.value);
    const header = first.cell >= 0 ? headers[colOf(cellLists[0], first.cell)] || '' : '';
    const h = header.toLowerCase();
    const pattern = values.map(v => { const p = paramIn(v); return p && p.value === v ? p.param : ''; });
    const all = p => pattern.every(x => x === p);
    const exact = KEY_HEADERS.indexOf(h);
    const word = KEY_HEADERS.findIndex(k => h.split(/\W+/).includes(k));
    const heading = /^(H[1-6]|A|STRONG|B)$/.test(first.el.tagName) || !!first.el.closest('h1, h2, h3, h4, h5, h6');
    // a record number says which row best, then the column's header; dates, amounts and counts only when nothing else does
    // on a card a title with the record number in it ("TR-12 · Hotel") is better than a person's name
    const titled = cards && values.every(v => (paramIn(v) || {}).param === 'record');
    const score = all('record') ? 0 : titled ? 5 : exact >= 0 ? 10 + exact : word >= 0 ? 20 + word : all('email') ? 30
      : all('name') ? 31 : values.some(v => dataAt(v) >= 0 || /^[^\p{L}]*$/u.test(v)) ? 60 : heading ? 35 : 40;
    out.push({
      texts: same, values, header, score: score + order / 1000,
      unique: new Set(values).size === values.length,
      name: ['record', 'email', 'name'].find(all) || placeholderOf(header) || 'row'
    });
  });
  return out.sort((a, b) => a.score - b.score);
}

/** The XPath conditions that find a row by a key column: by the text's own tag, or in the cell's place. */
function keyConditions(col, holder, cells) {
  const t = col.texts[0];
  const tag = t.el.tagName.toLowerCase();
  const is = col.texts.some(x => x.own) ? 'text()[normalize-space()=' + holder + ']' : 'normalize-space()=' + holder;
  if (t.el === t.el.ownerDocument.body || col.texts[0].place === '') return ['[' + is + ']'];
  const out = ['[.//' + tag + '[' + is + ']]'];
  if (t.cell >= 0 && cells.length) {
    const cell = cells[t.cell];
    const peers = [...cell.parentElement.children].filter(c => c.tagName === cell.tagName);
    const step = cell.tagName.toLowerCase() + '[' + (peers.indexOf(cell) + 1) + ']';
    out.push('[' + step + (cell === t.el ? '' : '//' + tag) + '[' + is + ']]');
  }
  return out;
}

/** A locator with the values of item {@code i} in place of its ${...}; null when a value can't be quoted in it. */
function fillRow(locator, key, i) {
  let out = locator;
  for (const p of key.parts) {
    const holder = '${' + p.name + '}';
    out = out.split("'" + holder + "'").join(xlit(p.values[i]));
    if (out.includes(holder)) {
      if (/['"\\]/.test(p.values[i])) return null;
      out = out.split(holder).join(p.values[i]);
    }
  }
  return out;
}

// ---------------------------------------------------------------- where the rows are

/**
 * The title of the section an element is in: the last heading before it, looking further and further out:
 * { el, text (without counts), whole (the heading has no other text), within (the element around both) }, or null.
 */
function sectionTitle(el, items) {
  // "header" classes are on bars too: what a button or link in one says (Add) is no title
  const ACTS = 'button, a[href], [role=button], input';
  const says = x => {
    const lines = (x.innerText || '').split('\n').map(clean);
    if (/^(H[1-6]|LEGEND|CAPTION)$/.test(x.tagName)) return lines[0] || '';
    if (x.closest(ACTS)) return '';
    const actions = [...x.querySelectorAll(ACTS)].flatMap(a => (a.innerText || '').split('\n').map(clean));
    return lines.find(l => l && !actions.includes(l)) || '';
  };
  const start = items && items.length ? items[0] : el;
  for (let n = el, i = 0; n && n !== document.documentElement && i < 7; n = n.parentElement, i++) {
    for (const css of ['h1, h2, h3, h4, h5, h6, legend, caption', '[class*=title i], [class*=header i], [class*=heading i]']) {
      const h = [...n.querySelectorAll(css)].filter(x => !x.contains(start) && isVisible(x)
        && (start.compareDocumentPosition(x) & Node.DOCUMENT_POSITION_PRECEDING)
        && !(items || []).some(item => item.contains(x)) && !x.closest('[role=columnheader], thead') && !x.querySelector('[role=columnheader]') && says(x)).pop();
      const text = h ? says(h) : '';
      const stable = hasData(text) || /\d/.test(text) ? clean(text.split(/\s*[\d(]/)[0]) : text;
      if (stable && stable.length <= 40) return { el: h, text: stable, whole: normText(h) === stable, within: n };
    }
  }
  return null;
}

/** XPaths that find only the container of the rows, the most stable first; '' (no anchor) last. */
function containerXpaths(container, items) {
  const out = [];
  const add = xp => {
    const r = out.includes(xp) ? [] : xAll(xp);
    if (r.length === 1 && r[0] === container) out.push(xp);
  };
  const ownSteps = n => {
    const t = '//' + n.tagName.toLowerCase();
    const role = n.getAttribute('role');
    return [...(role ? [t + '[@role=' + xlit(role) + ']'] : []), ...rowClasses(n).map(c => t + '[' + classX(c) + ']'), t];
  };
  const idOf = n => {
    for (const a of TEST_IDS) {
      const v = n.getAttribute(a);
      if (v && !hasData(v) && q(attrCss('', a, v)).length === 1) return '//*[@' + a + '=' + xlit(v) + ']';
    }
    return goodId(n) && !/^(root|app|__next|__nuxt)$/.test(n.id) && q('#' + CSS.escape(n.id)).length === 1
      ? '//*[@id=' + xlit(n.id) + ']' : '';
  };
  if (idOf(container)) add(idOf(container));
  const label = container.getAttribute('aria-label');
  if (clean(label) && !hasData(label)) add('//' + container.tagName.toLowerCase() + '[@aria-label=' + xlit(label) + ']');
  ownSteps(container).forEach(add);
  for (let n = container.parentElement, i = 0; n && n !== document.body && i < 6; n = n.parentElement, i++) {
    const id = idOf(n);
    if (id) ownSteps(container).forEach(s => add(id + s));
  }
  const title = sectionTitle(container, items);
  if (title) {
    const is = title.whole ? 'normalize-space()=' + xlit(title.text) : 'starts-with(normalize-space(), ' + xlit(title.text) + ')';
    const cond = '[.//' + title.el.tagName.toLowerCase() + '[' + is + ']]';
    for (const s of ownSteps(title.within)) {
      if (title.within === container) add(s + cond);
      else ownSteps(container).forEach(c => add(s + cond + c));
    }
  }
  return [...out, ''];
}

/** XPath steps from the container to an item, the most telling first. */
function itemSteps(items, table) {
  const item = items[0];
  const tag = item.tagName.toLowerCase();
  if (tag === 'tr') return ['//tr'];
  const role = item.getAttribute('role');
  const steps = role ? ['//' + tag + '[@role=' + xlit(role) + ']'] : [];
  if (table) return steps;
  rowClasses(item).filter(c => items.every(x => x.classList.contains(c))).slice(0, 4)
    .forEach(c => steps.push('//' + tag + '[' + classX(c) + ']'));
  return [...steps, '/' + tag];
}

// ---------------------------------------------------------------- one collection

/** The header row of rows that aren't a table: a sibling before them, or the block before, with as many cells. */
function looseHeader(container, items) {
  const cells = items[0].children.length;
  if (cells < 2) return null;
  const before = [...container.children].filter(c => !items.includes(c)
    && (items[0].compareDocumentPosition(c) & Node.DOCUMENT_POSITION_PRECEDING));
  const prev = container.previousElementSibling;
  return [...before, prev, prev && prev.firstElementChild].find(r => r && r.children.length === cells && isVisible(r)
    && rowTexts(r, []).length) || null;
}

/** The first of alike items is their header: texts without numbers, and none of the buttons and links the others have. */
function looksLikeHeader(items) {
  const acts = x => rowControls(x).some(c => ['button', 'link'].includes(c.kind) && !c.hidden);
  return items.length > 2 && !acts(items[0]) && items.slice(1, ROWS.max).every(acts)
    && !/\d/.test(items[0].innerText || '') && rowTexts(items[0], []).length > 1;
}

// ---------------------------------------------------------------- cards that are one button or link

const CARD_NOISE = new RegExp('^(a|btn|button|link|item|items|list|group|root|base|wrapper|wrap|container|inner|outer|box|block|'
  + 'content|clickable|action|actions|mui|ant|chakra|mantine|js|ui|el|component|element|nav|row|col|column)$');
const CSS_UTILITY = new RegExp('^(flex|grid|inline|relative|absolute|fixed|sticky|static|border|rounded|shadow|text|font|bg|'
  + 'items|justify|gap|space|hover|transition|cursor|overflow|group|peer|min|max|full|left|right|top|bottom|center|start|end|'
  + 'mt|mb|ml|mr|mx|my|pt|pb|pl|pr|px|py|small|large|muted|primary|secondary|default|light|dark|truncate|leading|tracking|'
  + 'ring|outline|opacity|duration|ease|divide|select|pointer|align|self|order|between|stretch|animate)$');

/** What a clickable card is, from the class every one has: ticket -> "ticket", product-card__link -> "product card"; or "card". */
function cardNoun(items) {
  for (const c of rowClasses(items[0]).filter(k => items.every(x => x.classList.contains(k)))) {
    const words = wordsOf(c);
    if (/\d/.test(c) || words.some(w => CSS_UTILITY.test(w))) continue;
    const kept = words.filter(w => !CARD_NOISE.test(w));
    if (kept.length && kept.length <= 3 && kept.join('').length > 2) return kept.join(' ');
  }
  return 'card';
}

const isAct = el => el.matches(ROW_CONTROLS) && ['button', 'link'].includes(kindOf(el));

/** Links to records of one kind (/products/11, /docs?id=7), not to the pages of a menu. */
function recordLinks(links) {
  if (links.some(a => !a.pathname || a.origin !== location.origin)) return false;
  const dir = a => a.pathname.replace(/[^/]*\/?$/, '');
  const sameDir = new Set(links.map(dir)).size === 1;
  const samePath = new Set(links.map(a => a.pathname)).size === 1 && links.every(a => a.search);
  const numbers = links.filter(a => /\d/.test(a.pathname.slice(dir(a).length) + a.search)).length >= links.length / 2;
  return samePath || sameDir && (dir(links[0]) !== '/' || numbers);
}

/**
 * Each item is one button or link with several texts, and they are data: a number, amount or date in every one, or a
 * text that some share (the person a ticket is for). The tiles of a settings page and tabs with a count are neither.
 */
function areCards(items, texts, columns) {
  if (!items.every(isAct) || !texts.every(l => l.filter(t => /\p{L}{2}/u.test(t.value) || dataAt(t.value) >= 0).length > 1)) return false;
  if (items.every(x => x.tagName === 'A')) return recordLinks(items);
  return columns.some(c => c.values.every(v => /\d/.test(v)) || !c.unique && new Set(c.values).size > 1);
}

/**
 * The cards of a whole board, when this card is in one of several alike columns: one element finds a card in any of
 * them, also in a column that holds a single card, and after it moved to another. Null when it isn't on a board.
 */
function boardOf(card) {
  const lane = card.parentElement;
  const board = lane.parentElement;
  if (!board || !isAct(card)) return null;
  const lanes = [...board.children].filter(x => rowSig(x) === rowSig(lane) && isVisible(x));
  const cards = lanes.map(l => [...l.children].filter(x => rowSig(x) === rowSig(card) && isVisible(x)));
  return cards.filter(l => l.length).length > 1 ? { board, cards: cards.flat() } : null;
}

/**
 * Reads items as rows: their key, and the controls that line up. Null when they aren't data: nothing tells them
 * apart, or they are parts of a form or a menu.
 */
function readRows(container, found, table) {
  let items = found;
  let header = null;
  if (table) {
    header = items.filter(isHeaderRow).sort((a, b) => cellsOf(b).length - cellsOf(a).length)[0] || null;
    items = items.filter(r => !isHeaderRow(r) && !r.closest('tfoot'));
    const counts = new Map();
    items.forEach(r => counts.set(cellsOf(r).length, (counts.get(cellsOf(r).length) || 0) + 1));
    const most = [...counts].sort((a, b) => b[1] - a[1] || b[0] - a[0])[0];   // as many detail rows: the ones with more cells
    items = most ? items.filter(r => cellsOf(r).length === most[0]) : [];   // not a detail row that spans the columns
  } else {
    if (isHeaderRow(items[0]) || looksLikeHeader(items)) {
      header = items[0];
      items = items.slice(1);
    }
    if (items.length < ROWS.min || items.some(x => x.querySelector(ROW_TABLES + ', h1') || x.matches('main, form'))) return null;
    header = header || (items.every(isAct) ? null : looseHeader(container, items));
  }
  // one row of a table: enough when its header says which column names it (File name, Id)
  const single = !!table && !!header && items.length === 1 && ROWS.min <= 2;
  if (items.length < ROWS.min && !single) return null;
  // every row is lined up; checking a key's locator costs a search per row, so only the first rows.max are checked
  items = items.slice(0, ROWS_ALL);
  const controls = items.map(rowControls);
  if (!controls.some(c => c.length)) return null;
  const cellLists = items.map(r => table ? cellsOf(r) : header ? [...r.children] : []);
  const headers = table ? headerTexts(header) : header ? headerTexts(header) : {};
  const texts = items.map((x, i) => rowTexts(x, cellLists[i]));
  const c = { container, table, items, header, headers, cellLists, controls, columns: keyColumns(texts, headers, cellLists) };
  c.cards = !table && areCards(items, texts, c.columns);
  if (c.cards) {
    c.noun = cardNoun(items);
    c.columns = keyColumns(texts, headers, cellLists, true);
    c.columns.filter(x => x.name === 'row').forEach(x => { x.name = placeholderOf(c.noun) || 'card'; });
  }
  if (single) {
    c.single = true;
    c.columns = c.columns.filter(x => x.header && !ACTION_HEADER.test(x.header));
  }
  if (!chooseKey(c)) return null;
  lineUp(c);
  return isFormOrMenu(c, texts) ? null : c;
}

/**
 * The record number in a link that every row has, when only that differs ("...request?id=1702"): { parts, cond }, or
 * null. For rows whose texts repeat.
 */
function linkKey(items) {
  const links = items.map(x => [...x.querySelectorAll('a[href]')].map(a => a.getAttribute('href')));
  for (let n = 0; n < 3 && links.every(l => l.length > n); n++) {
    const all = links.map(l => l[n]);
    let from = 0;
    while (all.every(h => from < h.length && h[from] === all[0][from])) from++;
    let to = 0;
    while (all.every(h => to < h.length - from && h[h.length - 1 - to] === all[0][all[0].length - 1 - to])) to++;
    // whole numbers: 1702 and 1701 differ in more than their last digit
    const before = all[0].slice(0, from).replace(/[\w-]+$/, '');
    const after = all[0].slice(all[0].length - to).replace(/^[\w-]+/, '');
    const values = all.map(h => h.slice(before.length, h.length - after.length));
    if (!values.every(v => /^(\d+|[0-9a-f-]{16,}|[A-Z]{2,}-\d[\d-]*)$/i.test(v)) || new Set(values).size < values.length) continue;
    if (/['"$]/.test(before + after) || hasData(before) || hasData(after)) continue;
    const asked = (/[?&]([a-z]\w*)=$/i.exec(before) || [])[1];
    const name = !asked || asked === 'index' ? 'record' : asked;
    return { parts: [{ name, values, inLabel: false }], cond: "[.//a[@href='" + before + '${' + name + '}' + after + "']]" };
  }
  return null;
}

/**
 * Finds the key and the XPath of a row for it: one column, two together, else (tables only) the record number in the
 * row's link, else the row's number.
 */
function chooseKey(c) {
  const anchors = containerXpaths(c.container, c.items);
  const steps = itemSteps(c.items, c.table);
  if (c.items[0].parentElement !== c.container && !c.table) steps.push('//' + c.items[0].tagName.toLowerCase());   // a board's cards
  const finds = (rowX, key) => c.items.slice(0, ROWS.max).every((x, i) => {
    const r = xAll(fillRow(rowX, key, i));
    return r.length === 1 && r[0] === x;
  });
  const works = (key, conditions) => {
    for (const anchor of anchors) {
      for (const step of steps) {
        if (!anchor && !step.startsWith('//')) continue;
        for (const cond of conditions) {
          if (finds(anchor + step + cond, key)) {
            Object.assign(c, { rowX: anchor + step + cond, key });
            return true;
          }
        }
      }
    }
    return false;
  };
  const part = (col, name) => ({ name, values: col.values, inLabel: col.texts.some(t => t.inLabel) });
  // with one row every text is unique: only a column that names rows, or a record number or e-mail, is the key
  const unique = c.columns.filter(x => x.unique && (!c.single || x.score < 32));
  for (const col of unique.slice(0, 5)) {
    if (works({ parts: [part(col, col.name)] }, keyConditions(col, "'${" + col.name + "}'", c.cellLists[0]))) return true;
  }
  const some = unique.length ? [] : c.columns.filter(x => new Set(x.values).size > 1).slice(0, 6);
  for (let i = 0; i < some.length; i++) {
    for (let j = i + 1; j < some.length; j++) {
      const [a, b] = [some[i], some[j]];
      if (new Set(a.values.map((v, n) => v + '\u0001' + b.values[n])).size < c.items.length) continue;
      const second = b.name === a.name || b.name === 'row' ? a.name + '2' : b.name;
      const ca = keyConditions(a, "'${" + a.name + "}'", c.cellLists[0]);
      const cb = keyConditions(b, "'${" + second + "}'", c.cellLists[0]);
      if (works({ parts: [part(a, a.name), part(b, second)] }, ca.map((x, n) => x + (cb[n] || cb[0])))) return true;
    }
  }
  if (!c.table || c.single) return false;
  const link = linkKey(c.items);
  if (link && works({ parts: link.parts }, [link.cond])) return true;
  // nothing tells the rows apart: their number
  const key = { parts: [{ name: 'index', values: c.items.map((x, i) => String(i + 1)) }], index: true };
  for (const anchor of anchors.filter(Boolean)) {
    for (const step of steps) {
      // the second one leaves out the detail rows between them
      const only = step === '//tr' ? ['[td]', '[td][count(td|th)=' + c.cellLists[0].length + ']'] : ["[not(.//*[@role='columnheader'])]"];
      for (const cond of only) {
        const rowX = '(' + anchor + step + cond + ')[${index}]';
        if (finds(rowX, key)) {
          Object.assign(c, { rowX, key });
          return true;
        }
      }
    }
  }
  return false;
}

/** Puts the controls that mean the same in every item together: c.slots and c.slotOf (element -> slot). */
function lineUp(c) {
  const all = [];
  c.controls.forEach((list, i) => {
    const varying = c.columns.filter(x => x.unique).map(x => clean(x.values[i])).filter(v => v.length > 1)
      .sort((a, b) => b.length - a.length);
    const key = c.key.index ? '' : clean(c.key.parts[0].values[i]);
    list.forEach(m => {
      m.row = i;
      m.label = rowLabel(m.el, m.kind);
      // what stays of the label from row to row: "Edit Freelance" -> "Edit §"
      m.same = key ? m.label.split(key).join('§') : m.label;
      varying.forEach(v => { m.same = m.same.split(v).join('~'); });
      m.same = m.same.replace(/\d+/g, '#');
      m.icon = !m.label && ['button', 'link'].includes(m.kind) ? iconOf(m.el) : null;
      m.place = placeIn(m.item, m.el);
      m.cell = c.cellLists[i].findIndex(x => x.contains(m.el));
      all.push(m);
    });
  });
  // a link whose text is a value (a status, a manager): the one control of its cell, with another text in other rows
  const byPlace = new Map();
  all.forEach(m => byPlace.set(m.place, [...(byPlace.get(m.place) || []), m]));
  const values = new Set();
  byPlace.forEach(list => {
    if (list[0].kind !== 'link' || list.length < 2 || new Set(list.map(m => m.same)).size < 2) return;
    if (list.every(m => m.cell >= 0 && c.controls[m.row].filter(o => o.cell === m.cell).length === 1)) list.forEach(m => values.add(m));
  });
  if (c.single) all.filter(m => m.kind === 'link' && m.same === '~').forEach(m => values.add(m));
  const groups = new Map();
  const seen = new Map();
  for (const m of all) {
    // a control with no name: by its column in a table, else by its place without plain wrappers, as one row may
    // wrap it differently (a box the user can't tick, a tooltip around a disabled button)
    const what = c.cards && m.el === m.item ? 'card' : values.has(m) ? 'at ' + m.place : m.same ? 'is ' + m.same
      : m.icon ? 'icon ' + (m.icon.name || m.icon.token)
      : c.table && m.cell >= 0 ? 'column ' + colOf(c.cellLists[m.row], m.cell) + ' ' + m.el.tagName
      : 'within ' + loosePlaceIn(m.item, m.el);
    const once = m.row + '|' + m.kind + '|' + what;
    const nth = (seen.get(once) || 0) + 1;
    seen.set(once, nth);
    const id = m.kind + '|' + what + '|' + nth;
    if (!groups.has(id)) groups.set(id, { kind: m.kind, members: [], value: values.has(m), nth });
    groups.get(id).members.push(m);
  }
  c.slots = [...groups.values()].filter(s => {
    if (s.nth > 1 && s.members[0].same === '§') return false;   // a picture and a title with the same link: once is enough
    if (c.single) return s.members.some(m => !m.hidden || m.shown);
    // a different icon in every item: different actions side by side (a launcher's tiles), not one action per row
    if (['button', 'link'].includes(s.kind)) {
      const looks = s.members.map(m => iconLook(m.el));
      if (looks.every(Boolean) && new Set(looks).size === looks.length) return false;
    }
    const seenNow = s.members.filter(m => !m.hidden).length;
    return seenNow >= 2 || s.members.length >= 2 && s.members.some(m => m.shown);
  });
  c.slotOf = new Map();
  c.slots.forEach(s => s.members.forEach(m => c.slotOf.set(m.el, s)));
}

/** Form fields, option lists and menus look repeated too, but each of their controls is its own element. */
function isFormOrMenu(c, texts) {
  // firstName, lastName: different fields, not one field per row (todo-milk in the row "Milk" is)
  const named = c.slots.filter(s => FIELD_KINDS.includes(s.kind)).some(s => ['id', 'name'].some(a => {
    const v = s.members.map(m => m.el.getAttribute(a) || '');
    const ofRow = m => texts[m.row].some(t => wordsOf(t.value).some(w => w.length > 2 && wordsOf(m.el.getAttribute(a)).includes(w)));
    return v.every(x => x && !/\d/.test(x) && stableId(x)) && new Set(v).size === v.length && !s.members.every(ofRow);
  }));
  if (named) return true;
  if (c.table) return c.key.index && !c.slots.length;   // a calendar or a layout
  const fieldLike = m => FIELD_KINDS.includes(m.kind);
  const anyField = c.controls.some(list => list.some(fieldLike));
  // sections of a form, each with its own heading or its own number of fields: parts of one form, not rows
  if (anyField && c.container.closest('form, [role=form]') && (new Set(c.controls.map(l => l.length)).size > 1
    || c.items.some(x => x.querySelector('h1, h2, h3, h4, h5, h6, legend, [role=heading]')))) return true;
  if (anyField && c.key.parts.some(p => p.inLabel)) return true;
  if (anyField && c.controls.every(list => list.every(fieldLike)) && texts.some(t => t.length < 2)) return true;
  // only a link in the item, with one text: a menu, unless the addresses are records of one kind
  c.bare = c.items.every((x, i) => c.controls[i].length === 1 && normText(x) === normText(c.controls[i][0].el) && texts[i].length < 2);
  if (!c.bare || c.container.matches('[role=listbox], [role=feed]')) return false;
  return !recordLinks(c.controls.map(l => l[0].el));
}

// ---------------------------------------------------------------- names and locators of a slot

const ROW_KEY_WORDS = { record: 'Record', email: 'Email' };

/** A label without what changes from row to row: "Edit §" -> "Edit". */
function bareLabel(same) {
  const label = same.replace(/[§~#]/g, ' ').replace(/\s+/g, ' ').replace(/^[^\p{L}]+|[\s(\[:,;–-]+$/gu, '').trim();
  return dataAt(label) >= 0 ? clean(label.slice(0, dataAt(label))) : label;
}

/** Nothing on the page says what it does: no text, no icon the dictionary knows. */
const namelessSlot = s => s.members[0].el !== s.members[0].item && !FIELD_KINDS.includes(s.kind) && (s.value || !bareLabel(s.members[0].same)
  && !s.members[0].same.includes('§') && !(s.members[0].icon && s.members[0].icon.name));

/** What a slot is called: { name, review }. {@code title}: the list's own, when the page has several alike. */
function slotName(c, s, title) {
  const first = s.members[0];
  const suffix = s.kind === 'field' ? '' : ' ' + s.kind;
  if (c.cards && first.el === first.item) return { name: cap((title ? title + ' ' : '') + c.noun) + suffix };
  const header = first.cell >= 0 ? c.headers[colOf(c.cellLists[first.row], first.cell)] || '' : '';
  const full = label => {
    let l = label;
    if (suffix && l.toLowerCase().endsWith(suffix)) l = l.slice(0, -suffix.length).trim();
    l = cap(shorten(readable(l), 40));
    return l + (title ? ' ' + title + ' row' : /\brow$/i.test(l) ? '' : ' row') + suffix;
  };
  if (!s.value) {
    const label = bareLabel(first.same);
    if (label) return { name: full(label) };
    if (first.same.includes('§')) {
      const word = ROW_KEY_WORDS[c.key.parts[0].name];
      return { name: (title ? title + ' ' + (word ? word.toLowerCase() : 'row') : word || 'Row') + suffix };
    }
    if (first.icon && first.icon.name) return { name: full(first.icon.name) };
    if (s.kind === 'checkbox') return { name: full(header || 'Select') };
  }
  const alone = c.controls[first.row].filter(o => o.cell === first.cell).length === 1;
  if (header && alone && !ACTION_HEADER.test(header)) return { name: full(header) };
  if (FIELD_KINDS.includes(s.kind)) return { name: full(header || (s.kind === 'field' ? 'Field in' : 'Choose')) };
  return { name: full('Action ' + s.number), review: 'no name' };
}

/** The locators of a slot, best first, each checked to find this control in every row that has it and none elsewhere. */
function slotCandidates(c, s) {
  const first = s.members[0];
  const tag = first.el.tagName.toLowerCase();
  const els = s.members.map(m => m.el);
  const holder = '${' + c.key.parts[0].name + '}';
  const field = FIELD_KINDS.includes(s.kind);
  const memberOf = c.items.map((x, i) => s.members.find(m => m.row === i));
  // with one row nothing shows what changes from row to row: a value with a number or a text of the row in it does
  const ofRow = v => c.single && (/\d/.test(v) || c.columns.some(x => x.values[0].length > 1 && v.includes(x.values[0])));
  const varies = c.single && /[§~#]/.test(first.same);
  const same = a => {
    const v = first.el.getAttribute(a);
    return v && !ofRow(v) && v.trim() && els.every(e => e.getAttribute(a) === v) && !hasData(v) ? v : '';
  };
  const found = [];
  const tried = new Set();
  const add = (strategy, step, quality) => {
    if (found.length >= 3 || found.some(f => f.strategy === strategy) || tried.has(step)) return;
    tried.add(step);
    const nth = step.startsWith('(');   // (//button)[2]: counted over the whole row
    const ok = c.items.every((x, i) => {
      const filled = fillRow(step, c.key, i);
      const r = step === '' ? [x] : xAll(nth ? '(.' + filled.slice(1) : '.' + filled, x);
      return memberOf[i] ? r.length === 1 && r[0] === memberOf[i].el : r.length === 0;
    });
    if (!ok) return;
    const locator = 'xpath=' + (nth ? '(' + c.rowX + step.slice(1) : c.rowX + step);
    found.push({ strategy, locator, quality: c.key.index ? 'weak' : quality });
  };
  if (first.el === first.item) {
    add('row', '', 'good');
    return found;
  }
  for (const a of TEST_IDS) if (same(a)) add('testid', '//' + tag + '[@' + a + '=' + xlit(same(a)) + ']', 'strong');
  // "Edit Freelance" in an attribute finds the control by itself
  for (const a of c.key.index || c.key.parts.length > 1 ? [] : ['aria-label', 'title']) {
    const v = s.members.map(m => m.el.getAttribute(a) || '');
    const kv = s.members.map(m => c.key.parts[0].values[m.row]);
    if (!v.every((x, i) => x.includes(kv[i]) && !/['"\\]/.test(x))) continue;
    const css = new Set(v.map((x, i) => attrCss(tag, a, x.split(kv[i]).join(holder))));
    if (css.size === 1 && v.every((x, i) => { const r = q(attrCss(tag, a, x)); return r.length === 1 && r[0] === els[i]; })) {
      found.push({ strategy: a + '-key', locator: 'css=' + [...css][0], quality: 'good' });
      break;
    }
  }
  const text = normText(first.el);
  if (!field && text) {
    const part = first.same.split(/[§~#]/)[0].trim();
    if (first.same === '§') add('key-text', '//' + tag + "[normalize-space()='" + holder + "']", 'good');
    else if (!varies && text.length <= 50 && !hasData(text) && els.every(e => normText(e) === text)) {
      add('text', '//' + tag + '[normalize-space()=' + xlit(text) + ']', 'good');
    } else if (part.length > 1 && !hasData(part)) {
      add('text-start', '//' + tag + '[starts-with(normalize-space(), ' + xlit(part) + ')]', 'good');
    }
  }
  for (const a of ['aria-label', 'title', 'placeholder', 'name']) {
    if (same(a) && !(a === 'name' && /\d/.test(same(a)))) add(a, '//' + tag + '[@' + a + '=' + xlit(same(a)) + ']', 'good');
  }
  const wrap = first.el.closest('label');
  if (field && wrap && first.label && !varies && s.members.every(m => m.label === first.label)) {
    add('label', '//label[normalize-space()=' + xlit(normText(wrap)) + ']//' + tag, 'good');
  }
  const icon = field ? null : first.icon || iconOf(first.el);
  if (icon) add('icon', '//' + tag + '[' + icon.cond + ']', 'good');
  if (tag === 'input' && same('type')) add('type', '//input[@type=' + xlit(same('type')) + ']', field ? 'good' : 'ok');
  for (const k of rowClasses(first.el)) if (els.every(e => e.classList.contains(k))) add('class', '//' + tag + '[' + classX(k) + ']', 'ok');
  if (same('role')) add('role', '//' + tag + '[@role=' + xlit(same('role')) + ']', 'ok');
  add('tag', '//' + tag, 'ok');
  const cell = first.cell >= 0 ? c.cellLists[first.row][first.cell] : null;
  if (cell && cell !== first.el && cell.parentElement === first.item) {
    const peers = [...first.item.children].filter(x => x.tagName === cell.tagName);
    const step = '/' + cell.tagName.toLowerCase() + '[' + (peers.indexOf(cell) + 1) + ']//' + tag;
    add('cell', step, 'ok');
    const inCell = [...cell.querySelectorAll(tag)];
    if (new Set(inCell.map(x => x.parentElement)).size === 1) add('cell', step + '[' + (inCell.indexOf(first.el) + 1) + ']', 'ok');
  }
  add('place', '(//' + tag + ')[' + ([...first.item.querySelectorAll(tag)].indexOf(first.el) + 1) + ']', 'ok');
  return found;
}

// ---------------------------------------------------------------- all collections of the page

/**
 * The rows, cards and list items inside {@code within}. Tables and ARIA grids first; then, for each control, the
 * nearest alike siblings around it that are data.
 */
function findRows(within) {
  const list = [];
  if (!ROWS.on) return { list, at: () => null, itemOf: () => null, headerOf: () => null };
  const tables = [...(within.matches(ROW_TABLES) ? [within] : []), ...within.querySelectorAll(ROW_TABLES)]
    .filter(t => isVisible(t) && !isLayoutTable(t));
  const belongs = new Map();   // control -> its collection
  for (const t of tables) {
    const aria = [...t.querySelectorAll('[role=row]')].filter(r => r.parentElement.closest(ROW_TABLES) === t);
    const rows = (aria.length ? aria : t.tagName === 'TABLE' ? [...t.rows] : []).filter(isVisible);
    const c = readRows(t, rows, true);
    if (!c) continue;
    list.push(c);
    c.controls.forEach(l => l.forEach(m => belongs.set(m.el, c)));
  }
  const cache = new Map();
  const rowsAround = item => {
    const p = item.parentElement;
    const sig = p.matches('ul, ol') ? 'LI' : rowSig(item);
    if (!cache.has(p)) cache.set(p, new Map());
    const known = cache.get(p);
    if (!known.has(sig)) {
      const alike = [...p.children].filter(x => (sig === 'LI' ? x.tagName === 'LI' : rowSig(x) === sig) && isVisible(x));
      known.set(sig, alike.length >= ROWS.min ? readRows(p, alike, false) : null);
    }
    return known.get(sig);
  };
  const boards = new Map();   // a board -> its cards, by what they look like
  const boardAround = card => {
    const board = card.parentElement.parentElement;
    if (!boards.has(board)) boards.set(board, new Map());
    const known = boards.get(board);
    const sig = rowSig(card.parentElement) + ' > ' + rowSig(card);
    if (!known.has(sig)) {
      const b = boardOf(card);
      const c = b && readRows(b.board, b.cards, false);
      known.set(sig, c && c.cards ? c : null);
    }
    return known.get(sig);
  };
  const loose = new Set();
  for (const el of within.querySelectorAll(ROW_CONTROLS)) {
    if (belongs.has(el) || inDataTable(el)) continue;
    const menu = el.closest(NOT_ROWS);
    if (menu || !ROWS.hover && !usable(el, kindOf(el))) continue;
    const around = [];
    for (let n = el, i = 0; n !== within && n.parentElement && i < 14; n = n.parentElement, i++) {
      if (n.matches('td, th, [role=cell], [role=gridcell], [role=row], option, body, label')) continue;
      const c = n === el && boardAround(n) || rowsAround(n);
      if (c && c.controls.some(l => l.some(m => m.el === el))) around.push(c);
    }
    // the innermost rows, but not a bare list of links inside a card, nor the small lists of many cards
    const c = around.find((x, i) => !around[i + 1] || !x.bare && around[i + 1].items.length <= 8);
    if (c) {
      belongs.set(el, c);
      loose.add(c);
    }
  }
  list.push(...loose);

  // names, once every list is known: alike lists (the columns of a board) are told apart by their titles
  const owners = new Map();
  const nameKey = s => s.named.name.toLowerCase();
  list.forEach(c => {
    c.slots = c.slots.filter(s => s.members.some(m => belongs.get(m.el) === c));
    c.slots.filter(namelessSlot).forEach((s, i) => { s.number = i + 1; });
    c.slots.forEach(s => {
      s.named = slotName(c, s, '');
      owners.set(nameKey(s), (owners.get(nameKey(s)) || new Set()).add(c));
    });
  });
  const shared = s => owners.get(nameKey(s)).size > 1;
  const titles = new Map();
  list.filter(c => c.slots.some(shared)).forEach(c => titles.set(c, (sectionTitle(c.container, c.items) || { text: '' }).text));
  titles.forEach((t, c) => {
    if (!t || [...titles.values()].filter(x => x === t).length > 1) return;
    c.slots.filter(shared).forEach(s => { s.titled = slotName(c, s, t); });
  });
  list.forEach(c => c.slots.forEach(s => { s.named = s.titled || s.named; }));
  return {
    list,
    /** { c, slot } of a control in a row, or null. */
    at: el => {
      const c = belongs.get(el);
      const slot = c && c.slotOf.get(el);
      return slot && c.slots.includes(slot) ? { c, slot } : null;
    },
    /** The collection with an item that holds the element. */
    itemOf: el => list.find(c => c.slots.length && c.items.some(x => x !== el && x.contains(el))) || null,
    /** The collection with a header row that holds the element. */
    headerOf: el => list.find(c => c.slots.length && c.header && c.header.contains(el)) || null
  };
}

/**
 * A slot as an element of the page file, with the values of the row number {@code row} (default: the first row whose
 * values hold no quotes, which a locator can't take). Null when no locator finds it.
 */
function slotElement(at, row) {
  const { c, slot } = at;
  if (slot.found === undefined) {
    slot.found = pick(slotCandidates(c, slot).filter(cand => {
      let rest = cand.locator.replace(/^(css|xpath)=/, '').replace(/@[\w-]+/g, '');
      c.key.parts.forEach(p => { rest = rest.split('${' + p.name + '}').join(''); });
      return !hasData(rest);
    }));
  }
  if (!slot.found.length) return null;
  const quoted = i => c.key.parts.some(p => /['"]/.test(p.values[i]));
  const on = slot.members.filter(m => !m.hidden || m.shown);
  const i = row !== undefined ? row : (on.find(m => !quoted(m.row)) || on[0] || slot.members[0]).row;
  const params = {};
  c.key.parts.forEach(p => { params[p.name] = p.values[i]; });
  return {
    name: slot.named.name, kind: slot.kind, locators: slot.found.map(x => x.locator),
    strategies: slot.found.map(x => x.strategy), quality: slot.found[0].quality, params,
    rules: rulesOf(slot.members[0].el, slot.kind), slot: true, review: slot.named.review, rows: rowsTitle(c)
  };
}

/**
 * Outside tables a control with a record number, e-mail or known name in its text is found by that alone; not a card
 * whose title says more ("TR-12 · Hotel"), or whose number other cards have too.
 */
function foundByParam(at, el, kind) {
  const { c } = at;
  const param = !c.table && paramOf(el, kind);
  if (!param || !c.cards || !c.items.includes(el)) return !!param;
  const own = c.items.map(x => (paramIn(normText(x)) || {}).value);
  return new Set(own).size === own.length && !c.key.parts[0].values.some((v, i) => v !== own[i] && v.includes(own[i]));
}

/**
 * A picked control that every row has, as the one element for all of them, with the values of its own row; null when
 * it isn't one. {@code lines}: findRows of the page.
 */
function pickedRow(el, kind, lines) {
  const at = lines.at(el);
  if (!at || at.slot.members.length < 2 && !at.c.single || foundByParam(at, el, kind)) return null;
  const mine = at.slot.members.find(m => m.el === el);
  const quoted = at.c.key.parts.some(p => /['"]/.test(p.values[mine.row]));
  return slotElement(at, quoted ? undefined : mine.row);
}

/** In a table or grid of data, not only in tables that lay the page out. */
function inDataTable(el) {
  for (let t = el.closest('table, [role=grid], [role=treegrid]'); t; t = t.parentElement && t.parentElement.closest('table, [role=grid], [role=treegrid]')) {
    if (!isLayoutTable(t)) return true;
  }
  return false;
}

/** Why a control of the rows is not one element: no locator finds it in every row. */
function unlinedNote(at) {
  const { c, slot } = at;
  const n = slot.members.length;
  const kept = !inDataTable(c.container);
  return "'" + slot.named.name + "' in " + rowsTitle(c) + ': no locator finds it in every row, so its ' + n
    + (kept ? ' controls are written one per row' : ' controls are left to the table steps')
    + ' (rows ' + [...new Set(slot.members.map(m => m.row + 1))].slice(0, 6).join(', ') + (n > 6 ? ', ...' : '') + ')';
}

/** What the rows are called in messages: the table's caption or label, else the title above it. */
function rowsTitle(c) {
  const caption = c.container.querySelector('caption');
  const own = (caption ? clean(caption.textContent) : '') || clean(c.container.getAttribute('aria-label'));
  return own || (sectionTitle(c.container, c.items) || { text: c.table ? 'Table' : 'List' }).text;
}
