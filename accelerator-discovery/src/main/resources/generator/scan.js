/*
 * Page scanner used by PageGenerator. Runs inside the browser via executeScript.
 * arguments[0] = { scope: css|null, include: [...], max: number }
 * Returns { elements: [ { name, kind, locators: [..], quality, params, rules } ], title } or { error }.
 *
 * Every locator is checked to match exactly this element (or a node inside it) before it is returned,
 * and locators are ranked from most to least stable:
 *   test ids > stable id > name > label-linked > aria-label > visible text > placeholder > title
 *   > scoped attribute css > text-anchored xpath > positional css path (flagged "weak").
 */
// The script runs in the application's page, with the page's globals: some libraries replace Array.from (MooTools on
// Joomla sites wraps a Set in an array, Prototype.js turns it into []). Lists are copied with [...x], which no page
// can replace, and nothing here relies on Array.from.
const opts = arguments[0] || {};
const root = opts.scope ? document.querySelector(opts.scope) : document.body;
if (!root) {
  return { error: 'Scope element not found: ' + opts.scope };
}
const include = new Set(opts.include || ['fields', 'buttons', 'links', 'tables', 'headings', 'messages']);
// Message areas (flash, toast, error, result ...) are often empty/hidden until an action, but are what tests assert on.
const MESSAGE_WORDS = /(^|[-_\s])(message|messages|msg|alert|error|errors|notice|notification|flash|toast|result|status|success|warning|feedback|loading|loader|spinner|progress)([-_\s]|$)/i;
const MESSAGE_SELECTORS = ['[role=alert]', '[role=status]', '[aria-live]', '[id]', '[class]'];
const max = opts.max || 150;

// ------------------------------------------------------------------ what to collect
const selectors = [];
if (include.has('fields')) {
  selectors.push('input:not([type=hidden])', 'select', 'textarea', '[contenteditable=""]', '[contenteditable=true]',
    '[role=checkbox]', '[role=radio]', '[role=switch]', '[role=combobox]', '[role=textbox]');
}
if (include.has('buttons')) {
  selectors.push('button', '[role=button]', '[role=tab]', '[role=menuitem]');
}
if (include.has('links')) {
  selectors.push('a[href]', '[role=link]');
}
if (include.has('tables')) {
  selectors.push('table', '[role=grid]', '[role=table]', '[role=treegrid]');
}
if (include.has('headings')) {
  selectors.push('h1', 'h2', 'h3');
}
if (include.has('messages')) {
  selectors.push(...MESSAGE_SELECTORS);
}
if (!selectors.length) {
  return { error: 'Nothing to include' };
}

// ------------------------------------------------------------------ helpers
const clean = s => (s || '').replace(/\s+/g, ' ').trim().replace(/[:*\s]+$/, '').trim();
const normText = el => (el.textContent || '').replace(/\s+/g, ' ').trim();
const humanize = s => (s || '').replace(/[-_.]+/g, ' ').replace(/([a-z])([A-Z])/g, '$1 $2').trim();
const cap = s => s ? s.charAt(0).toUpperCase() + s.slice(1) : s;

// words a cut-off name can't end with: "Employee can change current time when"
const DANGLING = /\s+(a|an|and|are|as|at|be|before|by|can|for|from|if|in|into|is|its|of|on|or|than|that|the|their|this|to|when|where|which|while|who|with|your)$/i;
function shorten(s, n) {
  if (s.length <= n) return s;
  const cut = s.slice(0, n + 1);   // a word that ends right at the limit is whole
  const sp = cut.lastIndexOf(' ');
  let out = (sp > 10 ? cut.slice(0, sp) : s.slice(0, n)).trim();
  while (out.length > 10 && DANGLING.test(out)) out = out.replace(DANGLING, '');
  return out;
}

function stableId(id) {
  return !!id && id.length <= 40
    && !/\d{3,}|^[0-9a-f]{8}-|[:\s]|^(ember|ext-|ng-|react|mui-|rc_|j_id|gwt-|headlessui|radix|yui_)/i.test(id);
}

/**
 * An id that only counts (item0, item1, item2 ...): two or more other ids on the page have its text with another
 * number, so it belongs to a place in a list and finds another element when the list changes. Not for a field with a
 * label of its own among them (address1 "Street", address2 "Town").
 */
function counterId(el) {
  const m = (el.id || '').match(/^(.*?)(\d+)$/);
  if (!m) return false;
  const others = [...q(m[1] ? '[id^="' + m[1].replace(/["\\]/g, '\\$&') + '"]' : '[id]')]
    .filter(e => e !== el && e.id !== el.id && e.id.startsWith(m[1]) && /^\d+$/.test(e.id.slice(m[1].length)));
  if (others.length < 2) return false;
  const label = el.labels ? labelText(el) : '';
  return !label || others.some(e => labelText(e) === label);
}

/** The element's id can be used to find or name it. */
const goodId = el => stableId(el.id) && !counterId(el);

// Class names that say what an element is, not which one (button.button, a.link, div.card), and the project's own
// (generator.generic.classes).
const GENERIC_CLASSES = new Set(['button', 'btn', 'link', 'item', 'row', 'col', 'container', 'wrapper', 'content', 'box',
  'card', 'text', 'label', 'icon', 'input', 'field', ...(opts.generic || [])]);
const genericClass = (c, tag, kind) => [tag, ...kind.split(' ')].includes(c.toLowerCase()) || GENERIC_CLASSES.has(c.toLowerCase());
/** Roles that only repeat the kind: div[role='button'] is a button, not a certain one. */
const PLAIN_ROLES = ['button', 'link', 'tab', 'combobox', 'checkbox', 'switch', 'radio', 'textbox'];

function q(css) {
  try { return document.querySelectorAll(css); } catch (e) { return []; }
}

function uniqueCss(css, el) {
  const r = q(css);
  return r.length === 1 && (r[0] === el || el.contains(r[0]));
}

function xlit(s) {
  if (s.indexOf("'") < 0) return "'" + s + "'";
  if (s.indexOf('"') < 0) return '"' + s + '"';
  return "concat('" + s.replace(/'/g, "',\"'\",'") + "')";
}

function uniqueXpath(xp, el) {
  try {
    const r = document.evaluate(xp, document, null, XPathResult.ORDERED_NODE_SNAPSHOT_TYPE, null);
    if (r.snapshotLength !== 1) return false;
    const n = r.snapshotItem(0);
    return n === el || el.contains(n);
  } catch (e) {
    return false;
  }
}

function attrCss(tag, attr, val) {
  return tag + '[' + attr + "='" + val.replace(/\\/g, '\\\\').replace(/'/g, "\\'") + "']";
}

function isVisible(el) {
  const st = getComputedStyle(el);
  if (st.display === 'none' || st.visibility === 'hidden') return false;
  const r = el.getBoundingClientRect();
  return r.width > 0 && r.height > 0;
}

function kindOf(el) {
  const tag = el.tagName.toLowerCase();
  const type = (el.getAttribute('type') || '').toLowerCase();
  const role = (el.getAttribute('role') || '').toLowerCase();
  if (tag === 'table' || ['grid', 'table', 'treegrid'].includes(role)) return 'table';
  if (/^h[1-3]$/.test(tag)) return 'heading';
  if (tag === 'select' || role === 'combobox') return 'dropdown';
  if (type === 'checkbox' || role === 'checkbox' || role === 'switch') return 'checkbox';
  if (type === 'radio' || role === 'radio') return 'radio';
  if (type === 'file') return 'file input';
  if (tag === 'button' || ['submit', 'button', 'reset', 'image'].includes(type) || role === 'button' || role === 'menuitem') return 'button';
  if (role === 'tab') return 'tab';
  if (tag === 'a' || role === 'link') return 'link';
  if (isMessage(el)) return 'message';
  return 'field';
}

function isMessage(el) {
  const tag = el.tagName.toLowerCase();
  if (['input', 'select', 'textarea', 'button', 'a', 'label', 'form', 'body', 'html', 'script', 'style', 'svg', 'path', 'i'].includes(tag)) return false;
  const role = (el.getAttribute('role') || '').toLowerCase();
  if (role === 'alert' || role === 'status' || el.hasAttribute('aria-live')) return true;
  if (stableId(el.id) && MESSAGE_WORDS.test(humanize(el.id))) return true;
  return [...el.classList].some(c => stableClass(c) && MESSAGE_WORDS.test(humanize(c)));
}

function stableClass(c) {
  return /^[a-z][a-z0-9_-]{2,30}$/i.test(c) && !/\d{3,}/.test(c)
    && !/^(css|sc|jss|emotion|styled|makeStyles|tw|ng-|is-|has-)/i.test(c)
    && !/^(active|selected|open|show|hidden|visible|disabled|focus|hover|fade|in|out)$/i.test(c);
}

// What a control says with a symbol instead of a word.
const SYMBOLS = [['Add', '+＋➕'], ['Remove', '-−–—➖'], ['Close', '×✕✖✗✘⨯❌'], ['More', '…⋯⋮'], ['Next', '›>»→▶❯'],
  ['Previous', '‹<«←◀❮']];
const symbolOnly = s => !!s && !/[\p{L}\p{N}]/u.test(s);
/** "+" -> "Add", "..." -> "More"; '' for text with letters or digits, and for a symbol that isn't known. */
function symbolWord(s) {
  if (!symbolOnly(s)) return '';
  const chars = [...s.replace(/[\s\uFE0E\uFE0F]/g, '')];
  if (chars.length > 1 && chars.every(c => '.•·'.includes(c))) return 'More';
  const hit = SYMBOLS.find(([, all]) => chars.length && chars.every(c => all.includes(c)));
  return hit ? hit[0] : '';
}

/** The text on screen, but as the page wrote it when CSS puts it in capitals (text-transform: uppercase). */
function shownText(el) {
  const shown = clean(el.innerText);
  const written = clean(normText(el));
  return shown.toLowerCase() === written.toLowerCase() ? written : shown;
}

// Short words that are words, not abbreviations, when a page writes them in capitals (SIGN IN, but not ID or PNR).
const SHORT_WORDS = new Set(('add all and any are ask back book by call card cart copy date done down edit exit file find '
  + 'for form from get go help hide home in item join last less list load log mail main make menu more my name new next no '
  + 'not note now of off ok on open or our out page paid pay plan play post read role save see send show sign site skip '
  + 'sort stop task team text the then this time to top try type undo up user view with work yes you your').split(' '));
/** Words in capitals as in a sentence: "FORGOT PASSWORD" -> "Forgot password"; abbreviations (API, ID, FAQ) stay. */
function readable(name) {
  if (!/\p{Lu}{2}/u.test(name) || paramIn(name)) return name;
  return name.replace(/(?<![\p{L}\p{N}_-])\p{Lu}{2,}(?![\p{L}\p{N}_-])/gu, (w, at) => {
    const low = w.toLowerCase();
    return w.length < 5 && !SHORT_WORDS.has(low) ? w : at === 0 ? w[0] + low.slice(1) : low;
  });
}

/** Text right next to a field when there is no <label>, e.g. <input type=checkbox> checkbox 1 */
function adjacentText(el) {
  let n = el.nextSibling;
  while (n && n.nodeType === 3 && !n.textContent.trim()) n = n.nextSibling;
  if (n && n.nodeType === 3) return clean(n.textContent);
  n = el.previousSibling;
  while (n && n.nodeType === 3 && !n.textContent.trim()) n = n.previousSibling;
  if (n && n.nodeType === 3) return clean(n.textContent);
  return '';
}

function labelText(el) {
  const aria = el.getAttribute('aria-label');
  if (clean(aria)) return clean(aria);
  const by = el.getAttribute('aria-labelledby');
  const custom = isCustomDropdown(el);   // its own text is the option chosen now, not its name
  if (by) {
    const t = by.split(/\s+/).map(id => document.getElementById(id)).filter(e => e && !(custom && (e === el || el.contains(e))))
      .map(e => e.textContent).join(' ');
    if (clean(t)) return clean(t);
  }
  if (custom && el.closest('label')) return clean(textWithout(el.closest('label'), el));
  if (el.labels && el.labels.length) {
    const t = [...el.labels].map(l => l.textContent).join(' ');
    if (clean(t)) return clean(t);
  }
  return '';
}

/** The text of an element without that of a part of it. */
function textWithout(el, part) {
  if (el === part) return '';
  return el.nodeType === 3 ? el.textContent : [...el.childNodes].map(n => textWithout(n, part)).join(' ');
}

// ------------------------------------------------------------------ tables used for layout
// JSP, servlet and other older pages place forms and whole pages with <table>. Their fields are the page's own
// elements, not a data table's rows: they are scanned like any others, and the table itself is no element.
const TEXT_FIELDS = 'input:not([type=hidden]):not([type=checkbox]):not([type=radio]):not([type=submit]):not([type=button])'
  + ':not([type=reset]):not([type=image]), select, textarea';
const layoutTables = new Map();

function isLayoutTable(t) {
  if (!layoutTables.has(t)) layoutTables.set(t, looksLikeLayout(t));
  return layoutTables.get(t);
}

function looksLikeLayout(t) {
  if (t.tagName !== 'TABLE') return false;
  const role = (t.getAttribute('role') || '').toLowerCase();
  if (role) return role === 'presentation' || role === 'none';
  const rows = [...t.rows];
  // a header row: column names, so data (a form's <th>Name</th><td>..</td> has a td beside it)
  if (t.tHead && t.tHead.querySelector('th')) return false;
  if (rows.some(r => r.cells.length > 1 && [...r.cells].every(c => c.tagName === 'TH'))) return false;
  const own = css => [...t.querySelectorAll(css)].filter(e => e.closest('table') === t);
  if (own('input[type=password]').length === 1) return true;
  if (t.querySelector('table')) return true;
  // a form: every field is another one; the rows of a data table repeat theirs (qty, qty or amount1, amount2)
  const fields = own(TEXT_FIELDS);
  if (fields.length) {
    const keys = fields.map(f => (f.name || f.id || cellText(f)).replace(/\d+/g, '#').toLowerCase());
    return keys.every(Boolean) && new Set(keys).size === keys.length;
  }
  // one row with nothing but links or buttons: a menu or toolbar
  return rows.length === 1 && own('a[href], button, input').length > 0
    && [...rows[0].cells].every(c => !clean(c.textContent) || c.querySelector('a[href], button'));
}

/** The cell before the one a field is in, when it holds only text: <td>User name:</td><td><input></td>. */
function cellBefore(el) {
  const cell = el.closest('td, th');
  const before = cell && cell.previousElementSibling;
  if (!before || before.querySelector('input:not([type=hidden]), select, textarea, button, a[href], table')) return null;
  // the first field of its cell: a second one isn't what the text names
  return cell.querySelector(TEXT_FIELDS) === el && clean(before.textContent) ? before : null;
}

function cellText(el) {
  const before = cellBefore(el);
  const t = before ? clean(before.textContent).replace(/[\s:*]+$/, '').replace(/^[\s*]+/, '') : '';
  return t.length <= 40 ? t : '';
}

/** As cellText, but only in a layout table: in a data table the cell before is the row's data. */
function cellLabel(el) {
  const t = el.closest('table');
  return t && isLayoutTable(t) ? cellText(el) : '';
}

// ------------------------------------------------------------------ labels that aren't tied to their field
// <div><div><label>Employee Id</label></div><div><input></div></div>: no for=, no aria. The label counts only when the
// smallest block with a label has no other control, so it can't be another field's.
const CONTROLS = 'input:not([type=hidden]), select, textarea, [contenteditable=""], [contenteditable=true], [role=combobox],'
  + ' [role=checkbox], [role=switch], [role=radio], [role=textbox]';
const LISTED = 'li, tr, table, [role=row], [role=listitem], [role=table], [role=grid], [role=treegrid]';

/** The label (or, for a checkbox or switch, the text) in the field's own block: { el, text, raw }, or null. */
function ownLabel(el, kind) {
  if (!['field', 'dropdown', 'checkbox', 'file input'].includes(kind) || labelText(el)) return null;
  const listed = el.closest(LISTED);
  // in a list or a data table the text beside a control is the row's data
  if (listed && !(listed.closest('table') && isLayoutTable(listed.closest('table')))) return null;
  const before = x => !!(el.compareDocumentPosition(x) & Node.DOCUMENT_POSITION_PRECEDING);
  for (let n = el.parentElement, i = 0; n && n !== document.body && i < 6; n = n.parentElement, i++) {
    if ([...n.querySelectorAll(CONTROLS), ...customDropdowns().filter(d => n.contains(d))].some(c => c !== el && !c.contains(el) && !el.contains(c) && isVisible(c))) return null;
    const usable = x => !x.contains(el) && before(x) && isVisible(x) && clean(x.textContent)
      // what a checkbox or switch is for is often a sentence; the name is shortened, the locator has all of it
      && clean(x.textContent).length <= (kind === 'checkbox' ? 120 : 40) && !hasDataIn(clean(x.textContent));
    const labels = [...n.querySelectorAll('label, legend')].filter(x => usable(x) && !(x.control && x.control !== el));
    if (labels.length > 1) return null;
    if (labels.length) return { el: labels[0], text: clean(labels[0].textContent), raw: normText(labels[0]) };
    if (kind === 'checkbox') {
      const texts = [...n.querySelectorAll('*')].filter(x => !x.children.length && normText(x) && !el.contains(x));
      if (texts.length > 1) return null;
      if (texts.length) return usable(texts[0]) ? { el: texts[0], text: clean(normText(texts[0])), raw: normText(texts[0]) } : null;
    }
  }
  return null;
}
const hasDataIn = s => dataAt(s) >= 0 || !!paramIn(s);

/** The first control after its label: (//label[.='Employee Id']/following::input)[1]; '' when that finds another one. */
function afterLabel(el, label) {
  const tag = el.tagName.toLowerCase();
  const start = '(//' + label.el.tagName.toLowerCase() + '[normalize-space()=' + xlit(label.raw) + ']/following::' + tag;
  const cls = [...el.classList].find(stableClass);
  const type = (el.getAttribute('type') || '').toLowerCase();
  const says = ['role', 'aria-haspopup'].find(a => ['combobox', 'listbox'].includes(el.getAttribute(a)));
  return [['input', 'select', 'textarea'].includes(tag) ? (type === 'checkbox' ? "[@type='checkbox']" : '') : null,
    says ? '[@' + says + "='" + el.getAttribute(says) + "']" : null,
    cls ? '[contains(concat(" ", normalize-space(@class), " "), " ' + cls + ' ")]' : null]
    .filter(p => p !== null).map(p => start + p + ')[1]').find(xp => uniqueXpath(xp, el)) || '';
}

// ------------------------------------------------------------------ dropdowns that aren't a <select>
// Component libraries build them from div and button elements. A class name alone is no proof (menus are "dropdowns"
// too), so it needs keyboard focus or a label of its own; the wrappers around the box a person clicks are left out.
let boxes = [];
let boxesAt = -1e9;     // the helpers outlive one scan in the picker and the recorder: the page can have changed
let findingBoxes = false;

function customDropdowns() {
  if (findingBoxes || performance.now() - boxesAt < 500) return boxes;
  findingBoxes = true;
  try {
    const opensList = el => (el.getAttribute('aria-haspopup') || '').toLowerCase() === 'listbox';
    const focusable = el => el.hasAttribute('tabindex') && el.tabIndex >= 0;
    const words = el => [...el.classList].flatMap(c => c.toLowerCase().split(/[-_]+/));
    const plain = el => !/^(button|t[dhr]|table|nav|ul|ol|form|h\d)$/i.test(el.tagName) && !el.getAttribute('role');
    const found = [...document.querySelectorAll('[aria-haspopup=listbox i], [class*=select i], [class*=dropdown i], [class*=combobox i]')]
      .filter(el => isCustomDropdown(el) && isVisible(el)
        && !el.closest('[role=listbox], [role=menu], [role=menubar], [role=option], [role=menuitem]')
        // around a field, which is the element itself (a <select> with a styled wrapper, a search box with a list)
        && ![...el.querySelectorAll('input:not([type=hidden]), select, textarea, [role=combobox]')].some(isVisible));
    const operated = found.filter(el => opensList(el) || plain(el) && focusable(el)
      && words(el).some(w => ['select', 'combobox', 'multiselect'].includes(w)) && !words(el).includes('all'));
    const strong = operated.filter(el => !operated.some(o => o !== el && el.contains(o)));
    const loose = found.filter(el => plain(el) && !strong.some(s => s.contains(el) || el.contains(s))
      && ![...el.querySelectorAll('button, a[href], [role=button], [role=link], [role=menu]')].some(isVisible));
    // of a box in its wrappers, the layer a scan takes when it can be used: a read-only one (tabindex=-1, or none) must
    // not get another locator than it has once the form can be edited
    const layer = el => {
      const inside = loose.filter(o => el.contains(o));
      return inside.find(o => o.hasAttribute('tabindex')) || inside.filter(o => normText(o) && normText(o) === normText(el)).pop() || el;
    };
    const outer = loose.filter(el => !loose.some(o => o !== el && o.contains(el))).map(layer);
    boxes = [...strong, ...outer];
    const labelled = outer.filter(el => labelText(el) || ownLabel(el, 'dropdown'));
    boxes = [...strong, ...labelled];
  } finally {
    findingBoxes = false;
    boxesAt = performance.now();
  }
  return boxes;
}

/** A dropdown in a row of a data table: the table steps and Pick are for those. */
function inDataRow(el) {
  const row = el.closest('tr, [role=row]');
  return !!row && !(row.closest('table') && isLayoutTable(row.closest('table')));
}

// Text that repeats what a form field holds (the person's name as the heading of their profile) is data: it changes
// with the record, so it is used neither for the element's name nor for its locator.
let dataFields = null;
function dataField(el) {
  if (!['heading', 'button', 'link', 'tab', 'message'].includes(kindOf(el))) return null;
  if (!dataFields) {
    dataFields = new Map();
    for (const f of document.querySelectorAll('input, textarea, select')) {
      if (!isVisible(f)) continue;
      const t = f.tagName === 'SELECT'
        ? (f.value && f.selectedOptions[0] ? normText(f.selectedOptions[0]) : '')
        : ['checkbox', 'radio', 'button', 'submit', 'reset', 'hidden', 'file', 'password'].includes(f.type) ? ''
          : (f.value || '').replace(/\s+/g, ' ').trim();
      if (t.length >= 3 && !dataFields.has(t)) dataFields.set(t, f);
    }
  }
  return dataFields.get(normText(el)) || null;
}

// Record numbers (EC-2026-00002, 17, a UUID) and counts (a badge saying 13) change from record to record and from
// day to day: { stable } is the text without them ("ClientVisit", "In progress"), or null when the text has none.
const RECORD_WORD = /^(\d+|[0-9a-fA-F-]{16,}|[A-Z]{2,}-\d[\d-]*)$/;

// Values that belong to one record or one day, not to the page. Record numbers, known values (opts.dataValues:
// people, customers ... from generator.data.values, or learned by comparing two records) and e-mail addresses
// become a ${...} parameter of the element; amounts, dates, times, phone numbers, ages and percentages are only
// kept out of names and locators.
const KNOWN = (opts.dataValues || []).map(v => String(v).replace(/\s+/g, ' ').trim()).filter(v => v.length >= 3)
  .sort((a, b) => b.length - a.length);
const PARAM_PATTERNS = [
  ['record', /\b[A-Z]{2,}-\d[\d-]*\b|\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\b/],
  ['email', /[\w.+-]+@[\w-]+(\.[\w-]+)+/]
];
const DATA_PATTERNS = [
  /(₹|\$|€|£|¥)\s?\d[\d,]*(\.\d+)?|\b(INR|USD|EUR|GBP|AUD|CAD|SGD|AED|JPY)\s?\d[\d,]*(\.\d+)?|\b\d[\d,]*(\.\d+)?\s?(INR|USD|EUR|GBP)\b/,
  /\b\d{1,2}(st|nd|rd|th)?\s(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Sept|Oct|Nov|Dec)[a-z]*\b|\b(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Sept|Oct|Nov|Dec)[a-z]*\.?\s\d{1,2}\b|\b\d{4}-\d{2}-\d{2}\b|\b\d{1,2}[\/.]\d{1,2}[\/.]\d{2,4}\b/i,
  /\b\d{1,2}:\d{2}(\s?[ap]\.?m\.?)?\b/i,
  /\+\d[\d\s-]{7,}\d|\b\d{3}[\s-]\d{3}[\s-]\d{4}\b/,
  /\b\d+\s?(d|h|min|mins|days?|hours?|weeks?|months?|years?)\b(\s(late|ago|left|overdue))?/i,
  /\b\d+(\.\d+)?\s?%/
];
/** The first value in the text that becomes a parameter: { param, value }, or null. */
function paramIn(text) {
  if (!text) return null;
  // a record number says which row best ("TR-2026-50058 ... Priya Nair"), then e-mail, then known values
  for (const [param, re] of PARAM_PATTERNS) {
    const m = text.match(re);
    if (m) return { param, value: m[0] };
  }
  for (const v of KNOWN) if (text.includes(v)) return { param: 'name', value: v };
  return null;
}
/** Where the first amount, date, time, phone number, age or percentage starts in the text, or -1. */
function dataAt(text) {
  let at = -1;
  for (const re of DATA_PATTERNS) {
    const m = (text || '').match(re);
    if (m && (at < 0 || m.index < at)) at = m.index;
  }
  return at;
}

/** A button, link or tab showing progress: aria-busy, or disabled / in a busy region with "…" text ("Signing in…"). */
function isBusy(el, kind) {
  if (!['button', 'link', 'tab'].includes(kind)) return false;
  if (el.getAttribute('aria-busy') === 'true' || el.closest('[aria-busy=true]')) return true;
  const text = normText(el);
  if (!/(…|\.\.\.)$/.test(text)) return false;
  return el.disabled || el.getAttribute('aria-disabled') === 'true' || /^\S+ing\b/i.test(text);
}

/** The parameter of an element in a list: a record number, known value or e-mail in its text or label. */
function paramOf(el, kind) {
  if (['heading', 'message', 'table'].includes(kind)) return null;
  const texts = [['button', 'link', 'tab'].includes(kind) ? normText(el) : '',
    el.getAttribute('aria-label'), el.getAttribute('title'), el.getAttribute('value')];
  for (const t of texts) {
    const p = paramIn(t);
    if (p) return p;
  }
  return null;
}

function recordText(el) {
  if (!['heading', 'button', 'link', 'tab'].includes(kindOf(el))) return null;
  const counts = [...el.querySelectorAll('*')].filter(c => /^\d+$/.test(normText(c)));
  let text = normText(el);
  if (counts.length) {
    const copy = el.cloneNode(true);
    [...copy.querySelectorAll('*')].filter(c => /^\d+$/.test(normText(c))).forEach(c => c.remove());
    text = normText(copy);
  }
  const words = text.split(' ');
  const at = words.findIndex(w => RECORD_WORD.test(w.replace(/^[^\w]+|[^\w]+$/g, '')));
  let cut = at < 0 ? -1 : words.slice(0, at).join(' ').length;
  const p = paramIn(text);
  if (p && (cut < 0 || text.indexOf(p.value) < cut)) cut = text.indexOf(p.value);
  const d = dataAt(text);
  if (d >= 0 && (cut < 0 || d < cut)) cut = d;
  if (!counts.length && cut < 0) return null;
  return { stable: clean(cut < 0 ? text : text.slice(0, cut)).replace(/[·•|,:;–-]+$/, '').trim() };
}

// ------------------------------------------------------------------ page numbers below a list
const PAGER = '[class*=paginat i], [class*=pager i], [aria-label*=paginat i], nav[aria-label*=page i], [role=navigation][aria-label*=page i]';

/**
 * A page number, or a next / previous control without a word of its own, in a pager: { name, locator, value } with
 * ${page} in the locator of the numbers (one element for all of them), or null.
 */
function pagerControl(el, kind) {
  if (!['button', 'link'].includes(kind)) return null;
  let box = null;
  for (let n = el.parentElement; n && n !== document.body; n = n.parentElement) if (n.matches(PAGER)) box = n;
  if (!box) return null;
  const isNumber = e => /^\d{1,5}$/.test(normText(e));
  const controls = [...box.querySelectorAll('button, a, [role=button], [role=link]')].filter(isVisible);
  const numbers = controls.filter(isNumber);
  if (numbers.length < 2 || !controls.includes(el)) return null;
  const tag = '//' + el.tagName.toLowerCase();
  const label = box.getAttribute('aria-label');
  const boxTag = '//' + box.tagName.toLowerCase();
  const inBox = [label && boxTag + '[@aria-label=' + xlit(label) + ']',
    ...[...box.classList].filter(stableClass).map(c => boxTag + '[contains(concat(" ", normalize-space(@class), " "), " ' + c + ' ")]')]
    .filter(Boolean).find(xp => uniqueXpath(xp, box));
  if (!inBox) return null;
  if (isNumber(el)) {
    const find = v => inBox + tag + '[normalize-space()=' + xlit(v) + ']';
    const alike = numbers.filter(n => n.tagName === el.tagName);
    // the page that is open is often no link: the others still are one element
    if (!alike.every(n => uniqueXpath(find(normText(n)), n))) return null;
    return { name: 'Page ' + kind, locator: 'xpath=' + find('${page}'), value: normText(alike.find(n => normText(n) !== '1') || el) };
  }
  if (/[\p{L}\p{N}]/u.test([normText(el), el.getAttribute('aria-label'), el.getAttribute('title')].join(''))) return null;
  const after = controls.filter(c => numbers.every(n => n.compareDocumentPosition(c) & Node.DOCUMENT_POSITION_FOLLOWING));
  const first = controls.filter(c => numbers.every(n => n.compareDocumentPosition(c) & Node.DOCUMENT_POSITION_PRECEDING)).reverse();
  const word = ['Next', 'Last'][after.indexOf(el)] || ['Previous', 'First'][first.indexOf(el)];
  if (!word) return null;
  const icon = iconOf(el);
  const text = normText(el);
  const xp = text ? inBox + tag + '[normalize-space()=' + xlit(text) + ']' : icon ? inBox + tag + '[' + icon.cond + ']' : '';
  return { name: word + ' page ' + kind, locator: xp && uniqueXpath(xp, el) ? 'xpath=' + xp : '' };
}

// How sites that pages link to with only a logo write their names
const SITES = { linkedin: 'LinkedIn', youtube: 'YouTube', github: 'GitHub', gitlab: 'GitLab', tiktok: 'TikTok', whatsapp: 'WhatsApp',
  wa: 'WhatsApp', t: 'Telegram', fb: 'Facebook', youtu: 'YouTube' };

/** The site a link without a text goes to ("LinkedIn"), '' for one on this site. */
function siteOf(el) {
  if (el.tagName !== 'A' || !/^https?:$/.test(el.protocol) || el.hostname === location.hostname) return '';
  const parts = el.hostname.split('.');
  if (parts.length < 2 || /^[\d.]+$/.test(el.hostname)) return '';
  const cut = parts.length > 2 && parts[parts.length - 1].length === 2 && /^(com?|org|net|gov|ac|edu)$/.test(parts[parts.length - 2]) ? 3 : 2;
  const site = parts[parts.length - cut];
  return SITES[site] || cap(site.replace(/-/g, ' '));
}

function baseName(el, kind) {
  const attr = a => clean(el.getAttribute(a));
  const fromIdOrName = () => humanize(attr('name')) || (goodId(el) ? humanize(el.id) : '');
  let name = '';
  switch (kind) {
    case 'button': case 'link': case 'tab': {
      const paging = pagerControl(el, kind);
      if (paging) return paging.name;
      if (dataField(el)) {
        name = baseName(dataField(el), 'field');
        break;
      }
      if (recordText(el)) {
        name = recordText(el).stable;
        break;
      }
      const img = el.querySelector('img[alt]');
      const text = textNoIcon(el) || attr('value');
      const says = [labelText(el), text, attr('title'), img ? clean(img.alt) : ''].filter(Boolean);
      name = says.find(s => !symbolOnly(s)) || says.map(symbolWord).find(Boolean) || fromIdOrName()
        || (iconOf(el) || { name: '' }).name || clean(el.innerText) || siteOf(el);
      break;
    }
    case 'table': {
      const caption = el.querySelector('caption');
      name = (caption ? clean(caption.textContent) : '') || labelText(el) || fromIdOrName();
      if (!name && el.matches('[role=table], [role=treegrid]')) name = (sectionTitle(el) || { text: '' }).text;
      break;
    }
    case 'heading': {
      const field = dataField(el);
      const record = !field && recordText(el);
      name = el.tagName === 'H1' && (field || record) ? 'Page'
        : field ? baseName(field, 'field') : record ? record.stable : shownText(el);
      break;
    }
    case 'message': {
      const cls = [...el.classList].find(c => stableClass(c) && MESSAGE_WORDS.test(humanize(c)));
      name = labelText(el) || (goodId(el) ? humanize(el.id) : '') || humanize(cls || '');
      break;
    }
    default:
      name = labelText(el) || (ownLabel(el, kind) || { text: '' }).text || attr('placeholder') || (isCustomDropdown(el) && attr('title') === clean(normText(el)) ? '' : attr('title')) || adjacentText(el) || cellLabel(el) || fromIdOrName();
  }
  if (!name) name = kind === 'field' ? (el.getAttribute('type') || el.tagName.toLowerCase()) : '';
  // what a checkbox is for is often a sentence, and its end tells it from the next one
  name = cap(shorten(readable(name), ['checkbox', 'radio'].includes(kind) ? 60 : 40));
  const suffix = kind === 'field' ? '' : kind;
  if (suffix && !new RegExp('\\b' + suffix.split(' ')[0] + '(e?s)?\\b', 'i').test(name)) {
    name = name ? name + ' ' + suffix : cap(suffix);
  }
  return name || cap(kind);
}

/**
 * A button, link or tab whose text the page has more than once (a Save under each part of a form), from the heading of
 * its section: (//h6[.='Custom Fields']/following::button[.='Save'])[1]; '' when there is no lasting heading.
 */
function inSection(el, text) {
  const title = sectionTitle(el);
  if (!title || !title.whole || hasDataIn(title.text)) return '';
  // the record's name as a heading, whole ("Asha Verma" in one field) or in parts (first name, last name)
  const held = new Set([...q('input, textarea')].map(f => (f.value || '').replace(/\s+/g, ' ').trim()).filter(Boolean));
  if (held.has(title.text) || title.text.split(' ').every(w => held.has(w))) return '';
  const xp = '(//' + title.el.tagName.toLowerCase() + '[normalize-space()=' + xlit(title.text) + ']/following::'
    + el.tagName.toLowerCase() + '[normalize-space()=' + xlit(text) + '])[1]';
  return uniqueXpath(xp, el) ? xp : '';
}

/**
 * The CSS for a link's address. An id that the page's own address has too (/contactDetails/empNumber/7 on
 * /viewPersonalDetails/empNumber/7) is the record shown now: only what is around it is used; '' when that is nothing.
 */
function hrefCss(href) {
  const ids = new Set((location.pathname + '/' + location.search + '/' + location.hash).split(/[/?&=#]+/).filter(s => RECORD_WORD.test(s)));
  const parts = href.split(/([/?&=#]+)/);
  const own = parts.map((s, i) => ids.has(s) ? i : -1).filter(i => i >= 0);
  if (!own.length) return attrCss('a', 'href', href);
  const quoted = s => "'" + s.replace(/\\/g, '\\\\').replace(/'/g, "\\'") + "'";
  const before = parts.slice(0, own[0]).join('');
  const after = parts.slice(own[own.length - 1] + 1).join('');
  return /[a-z]/i.test(before) ? 'a[href^=' + quoted(before) + ']' + (after ? '[href$=' + quoted(after) + ']' : '') : '';
}

/** The one link or button that is all a tab holds (<div role=tab><a>Contact details</a></div>), or null. */
function insideTab(el) {
  const inner = [...el.querySelectorAll('a[href], button')].filter(isVisible);
  return inner.length === 1 && normText(inner[0]) && normText(inner[0]) === normText(el)
    && include.has(inner[0].tagName === 'A' ? 'links' : 'buttons') ? inner[0] : null;
}

/** Nearest page region that names itself: aria-label, a landmark element (aside, nav, header, main, footer) or a role. */
function landmark(el) {
  for (let n = el.parentElement; n && n !== document.body; n = n.parentElement) {
    const tag = n.tagName.toLowerCase();
    const label = n.getAttribute('aria-label');
    if (label && label.length <= 40) {
      return { css: attrCss(tag, 'aria-label', label), xpath: '//' + tag + '[@aria-label=' + xlit(label) + ']' };
    }
    if (['aside', 'nav', 'header', 'main', 'footer', 'dialog'].includes(tag) && q(tag).length === 1) {
      return { css: tag, xpath: '//' + tag };
    }
    const role = n.getAttribute('role');
    if (['dialog', 'navigation', 'banner', 'main', 'tablist', 'toolbar', 'group'].includes(role) && q('[role=' + role + ']').length === 1) {
      return { css: '[role=' + role + ']', xpath: '//*[@role=' + xlit(role) + ']' };
    }
  }
  return null;
}

/**
 * Cards, rows and list items holding records (3+ siblings alike, text with a number such as "TR-2026-50059")
 * are data, not page structure. Navigation (sidebar, nav, header, tabs, menus) is never treated as data.
 */
function isRepeatedItem(el) {
  if (el.closest('aside, nav, header, footer, [role=navigation], [role=tablist], [role=menu], [role=menubar]')) return false;
  const par = el.parentElement;
  if (!par) return false;
  const sig = n => n.tagName + '.' + [...n.classList].filter(c => !/^(active|selected|on|is-)/.test(c)).sort().join('.');
  const mine = sig(el);
  let alike = [...par.children].filter(c => sig(c) === mine);
  // the same card class elsewhere on the page counts too (kanban columns with one card each)
  const classes = [...el.classList].filter(stableClass);
  if (alike.length < 3 && classes.length) {
    alike = [...q(el.tagName.toLowerCase() + classes.map(c => '.' + CSS.escape(c)).join(''))].filter(c => sig(c) === mine);
  }
  return alike.length >= 3 && alike.filter(c => /\d/.test(c.textContent || '')).length >= alike.length / 2;
}

function cssPath(el) {
  const parts = [];
  let n = el;
  let anchored = false;
  while (n && n.nodeType === 1 && n !== document.body && n !== document.documentElement) {
    // SPA mount points (#root, #app, #__next) are on every page: anchor on something more specific when possible
    const mountPoint = /^(root|app|__next|__nuxt)$/.test(n.id);
    if (n !== el && !mountPoint && goodId(n) && uniqueCss('#' + CSS.escape(n.id), n)) {
      parts.unshift('#' + CSS.escape(n.id));
      anchored = true;
      break;
    }
    const tagName = n.tagName.toLowerCase();
    if (n !== el && ['aside', 'nav', 'header', 'main', 'footer'].includes(tagName) && q(tagName).length === 1) {
      parts.unshift(tagName);
      anchored = true;
      break;
    }
    if (n !== el && mountPoint) {
      parts.unshift('#' + CSS.escape(n.id));
      anchored = true;
      break;
    }
    let p = n.tagName.toLowerCase();
    const par = n.parentElement;
    if (par) {
      const same = [...par.children].filter(c => c.tagName === n.tagName);
      if (same.length > 1) p += ':nth-of-type(' + (same.indexOf(n) + 1) + ')';
    }
    parts.unshift(p);
    n = par;
  }
  return (anchored ? '' : 'body > ') + parts.join(' > ');
}

// ------------------------------------------------------------------ rules
/**
 * What a field accepts, as the page declares it: required, minLength, maxLength, pattern, min, max, the options of a
 * dropdown and readonly. Only what is declared; {} when nothing is. Read by test data generation and rule checks.
 */
function rulesOf(el, kind) {
  if (!['field', 'dropdown', 'checkbox', 'radio', 'file input'].includes(kind)) return {};
  const r = {};
  if (el.required || el.getAttribute('aria-required') === 'true') r.required = true;
  if (['field'].includes(kind)) {
    if (el.minLength > 0) r.minLength = el.minLength;
    if (el.maxLength > 0 && el.maxLength < 524288) r.maxLength = el.maxLength;
    const pattern = el.getAttribute('pattern');
    if (pattern) {
      try { new RegExp('^(?:' + pattern + ')$'); r.pattern = pattern; } catch (e) { /* the browser ignores it too */ }
    }
    for (const a of ['min', 'max']) {
      const v = el.getAttribute(a);
      if (v !== null && v.trim() !== '') r[a] = v.trim();
    }
    if (el.readOnly || el.getAttribute('aria-readonly') === 'true') r.readonly = true;
  }
  if (kind === 'dropdown' && el.tagName === 'SELECT') {
    // the options a person can pick: not a disabled or empty "Choose ..." prompt
    const options = [...el.options].filter(o => !o.disabled && o.value !== '').map(o => normText(o)).filter(Boolean);
    if (options.length && options.length <= 50) r.options = options;
  }
  return r;
}

// ------------------------------------------------------------------ locator candidates
function candidates(el, kind) {
  const tag = el.tagName.toLowerCase();
  const out = [];
  const add = (strategy, locator, quality) => out.push({ strategy, locator, quality });

  for (const a of ['data-testid', 'data-test-id', 'data-test', 'data-qa', 'data-cy']) {
    const v = el.getAttribute(a);
    if (v && uniqueCss(attrCss('', a, v), el)) add('testid', 'css=' + attrCss('', a, v), 'strong');
  }
  if (goodId(el) && uniqueCss('[id="' + el.id.replace(/"/g, '\\"') + '"]', el)) {
    add('id', 'id=' + el.id, 'strong');
  }
  const name = el.getAttribute('name');
  if (name && kind !== 'radio') {
    if (uniqueCss(attrCss('', 'name', name), el)) add('name', 'name=' + name, 'strong');
    else if (uniqueCss(attrCss(tag, 'name', name), el)) add('name', 'css=' + attrCss(tag, 'name', name), 'strong');
  }
  if (name && kind === 'radio' && el.value && uniqueCss(attrCss(tag, 'name', name) + attrCss('', 'value', el.value), el)) {
    add('name', 'css=' + attrCss(tag, 'name', name) + attrCss('', 'value', el.value), 'strong');
  }
  const shown = isCustomDropdown(el) ? normText(el) : '';   // the option chosen now: in no locator
  if (el.labels && el.labels.length && el.labels[0].htmlFor && !(shown && el.labels[0].contains(el))) {
    const t = normText(el.labels[0]);
    const xp = '//*[@id=//label[normalize-space()=' + xlit(t) + ']/@for]';
    if (t && uniqueXpath(xp, el)) add('label', 'xpath=' + xp, 'good');
  }
  if (cellLabel(el)) {
    const before = cellBefore(el);
    const xp = '//' + before.tagName.toLowerCase() + '[normalize-space()=' + xlit(normText(before)) + ']/following-sibling::*[1]//' + tag;
    if (uniqueXpath(xp, el)) add('cell-label', 'xpath=' + xp, 'good');
  }
  const above = cellLabel(el) ? null : ownLabel(el, kind);
  if (above && afterLabel(el, above)) add('group-label', 'xpath=' + afterLabel(el, above), 'good');
  const aria = el.getAttribute('aria-label');
  if (aria && uniqueCss(attrCss(tag, 'aria-label', aria), el)) add('aria', 'css=' + attrCss(tag, 'aria-label', aria), 'good');

  const record = recordText(el);
  const isData = !!dataField(el) || !!record;
  if (record && record.stable) {
    // "ClientVisit EC-2026-00002", "In progress 13", "1 Trip and business case": find it by the part that stays
    const xp = '//' + tag + '[contains(normalize-space(), ' + xlit(record.stable) + ')]';
    if (uniqueXpath(xp, el)) add('text-start', 'xpath=' + xp, 'good');
  }
  if (isData && kind === 'heading') {
    // the record's own text can't find it on another record: use its place, e.g. css=main h1
    const scope = landmark(el);
    if (uniqueCss(tag, el)) add('tag', 'css=' + tag, 'ok');
    else if (scope && uniqueCss(scope.css + ' ' + tag, el)) add('tag', 'css=' + scope.css + ' ' + tag, 'ok');
  }
  if (!isData && ['button', 'link', 'tab', 'heading'].includes(kind)) {
    const t = normText(el);
    if (t && t.length <= 50) {
      const xp = '//*[normalize-space()=' + xlit(t) + ' and not(*[normalize-space()=' + xlit(t) + '])]';
      if (uniqueXpath(xp, el)) {
        add('text', 'text=' + t, 'good');
      } else {
        // Same text elsewhere (a heading and a link both saying "My trips"): qualify by tag, then by landmark.
        const tagXp = '//' + tag + '[normalize-space()=' + xlit(t) + ']';
        if (uniqueXpath(tagXp, el)) {
          add('tag-text', 'xpath=' + tagXp, 'good');
        } else {
          const scope = landmark(el);
          if (scope && uniqueXpath(scope.xpath + tagXp, el)) add('scoped-text', 'xpath=' + scope.xpath + tagXp, 'good');
          else if (kind !== 'heading' && inSection(el, t)) add('section-text', 'xpath=' + inSection(el, t), 'good');
        }
      }
    }
  }
  const ph = el.getAttribute('placeholder');
  if (ph && uniqueCss(attrCss(tag, 'placeholder', ph), el)) add('placeholder', 'css=' + attrCss(tag, 'placeholder', ph), 'good');
  // a tooltip names an icon button; one with a record or a person in it says which row, not which control
  const title = el.getAttribute('title');
  if (title && title.trim() && title.length <= 60 && title.trim() !== shown && !isData && !paramIn(title) && uniqueCss(attrCss(tag, 'title', title), el)) {
    add('title', 'css=' + attrCss(tag, 'title', title), 'good');
  }

  // scoped attribute css, e.g. #login button[type='submit'] or a[href='/logout']
  if (tag === 'a') {
    const href = el.getAttribute('href');
    const css = href && !/^(javascript:|#$)/i.test(href) ? hrefCss(href) : '';
    if (css && css.length <= 100 && !/[0-9a-f]{8}-[0-9a-f]{4}-/i.test(css)) {
      if (uniqueCss(css, el)) {
        add('href', 'css=' + css, 'ok');
      } else {
        const scope = landmark(el);
        if (scope && uniqueCss(scope.css + ' ' + css, el)) {
          add('href', 'css=' + scope.css + ' ' + css, 'ok');
        }
      }
    }
  }
  // text-anchored xpath for fields without a usable label (wrapping label, or loose text next to it)
  const wrap = el.closest('label');
  if (wrap && !shown) {
    const t = normText(wrap);
    const xp = '//label[normalize-space()=' + xlit(t) + ']//' + tag;
    if (t && uniqueXpath(xp, el)) add('label-text', 'xpath=' + xp, 'ok');
  }
  const adj = adjacentText(el);
  if (adj && kind !== 'button' && kind !== 'link') {
    const xp = '//' + tag + '[following-sibling::text()[1][normalize-space()=' + xlit(adj) + ']]';
    if (uniqueXpath(xp, el)) add('adjacent-text', 'xpath=' + xp, 'ok');
  }

  // after the texts: the only checkbox of a page is soon one of two
  const type = el.getAttribute('type');
  if (type) {
    let css = attrCss(tag, 'type', type);
    const form = el.closest('form');
    const scope = form && goodId(form) ? '#' + CSS.escape(form.id) + ' '
      : form && form.getAttribute('name') ? attrCss('form', 'name', form.getAttribute('name')) + ' ' : '';
    if (uniqueCss(scope + css, el)) add('css', 'css=' + scope + css, 'ok');
    else if (el.value && ['submit', 'button', 'reset'].includes(type) && uniqueCss(scope + css + attrCss('', 'value', el.value), el)) {
      add('css', 'css=' + scope + css + attrCss('', 'value', el.value), 'ok');
    }
  }

  for (const c of [...el.classList].filter(c => stableClass(c) && !genericClass(c, tag, kind))) {
    const css = tag + '.' + CSS.escape(c);
    if (uniqueCss(css, el)) {
      add('class', 'css=' + css, 'ok');
      break;
    }
  }
  const role = el.getAttribute('role');
  if (role && !PLAIN_ROLES.includes(role.toLowerCase()) && uniqueCss(attrCss(tag, 'role', role), el)) add('role', 'css=' + attrCss(tag, 'role', role), 'ok');

  const path = cssPath(el);
  if (uniqueCss(path, el)) add('position', 'css=' + path, 'weak');
  return out;
}

/** Primary + up to 2 fallbacks, each using a different strategy so one UI change rarely breaks all of them. */
function pick(cands) {
  const seen = new Set();
  const chosen = [];
  for (const c of cands) {
    const family = c.strategy === 'position' ? 'position' : c.locator.split('=')[0] + ':' + c.strategy;
    if (seen.has(family) || chosen.some(x => x.locator === c.locator)) continue;
    seen.add(family);
    chosen.push(c);
    if (chosen.length === 3) break;
  }
  // a positional path is only worth keeping as a fallback when nothing better exists
  if (chosen.length === 3 && chosen[2].strategy === 'position' && chosen[1].quality !== 'weak') chosen.pop();
  return chosen;
}

// ------------------------------------------------------------------ picked elements (pick.js)
// The person pointed at these, so they are kept even where a scan leaves elements out (inside a table, a repeated
// card, plain text). Also used by pick.js to show what a picked element will be called.

/**
 * A dropdown that isn't a <select>: role combobox or listbox, aria-haspopup=listbox, or a class word select,
 * dropdown, combobox or multiselect (oxd-select-text, react-select__control). Not its options, not a form field.
 */
function isCustomDropdown(el) {
  const tag = el.tagName.toLowerCase();
  if (['input', 'select', 'textarea', 'a', 'label', 'option', 'li'].includes(tag)) return false;
  const role = (el.getAttribute('role') || '').toLowerCase();
  if (role === 'option' || role === 'menuitem') return false;
  if (role === 'combobox' || role === 'listbox' || (el.getAttribute('aria-haspopup') || '').toLowerCase() === 'listbox') return true;
  const words = [...el.classList].filter(stableClass).flatMap(c => c.toLowerCase().split(/[-_]+/));
  if (words.some(w => ['option', 'options', 'item', 'menu', 'list', 'listbox'].includes(w))) return false;
  return words.some(w => ['select', 'dropdown', 'combobox', 'multiselect'].includes(w));
}

/**
 * The control a click inside a custom dropdown means: the nearest focusable or ARIA dropdown around the text or icon
 * clicked (OrangeHRM: div.oxd-select-text around "-- Select --"), else the element itself. A form control, a link, a
 * button or an option of an open list is left as it is.
 */
function dropdownBox(el) {
  if (el.matches('input, select, textarea, option, a, button, [role=option], [role=menuitem], [role=listbox]')
    || el.closest('[role=option], [role=listbox], option')) {
    return el.matches('button') && el.closest('[role=combobox]') ? el.closest('[role=combobox]') : el;
  }
  const optionWord = n => [...n.classList].some(c => /(^|[-_])options?([-_]|$)/i.test(c));
  for (let n = el, i = 0; n && i < 3; n = n.parentElement, i++) if (optionWord(n)) return el;
  const aria = el.closest('[role=combobox], [aria-haspopup=listbox]');
  if (aria) return aria;
  for (let n = el, i = 0; n && n !== document.body && i < 4; n = n.parentElement, i++) {
    if (!isCustomDropdown(n)) continue;
    const focusable = n.closest('[tabindex]');
    return focusable && isCustomDropdown(focusable) ? focusable : n;
  }
  return el;
}

/** The kind of a picked element: as kindOf, with custom dropdowns as dropdowns and plain text (not a field) a message. */
function kindOfPicked(el) {
  if (isCustomDropdown(el)) return 'dropdown';
  const kind = kindOf(el);
  if (kind !== 'field') return kind;
  const tag = el.tagName.toLowerCase();
  const role = (el.getAttribute('role') || '').toLowerCase();
  if (['input', 'select', 'textarea'].includes(tag) || el.isContentEditable
    || ['textbox', 'searchbox', 'combobox', 'spinbutton', 'slider'].includes(role)) return 'field';
  if (/^h[4-6]$/.test(tag)) return 'heading';
  return tag === 'img' || iconWord(el) ? 'image' : 'message';
}

/** What a bare icon shows (<i class="fa fa-filter"> -> "Filter"), or '' when the element isn't one. */
function iconWord(el) {
  if (isIcon(el)) return cap(normText(el).replace(/_/g, ' ')) || 'Icon';
  const drawn = ['i', 'svg'].includes(el.tagName.toLowerCase());
  if (normText(el) || el.children.length && !drawn) return '';
  const icon = iconOf(el);
  if (icon && (drawn || /^(bi|fa|mdi|icon|anticon|glyphicon|ti|ri|la|pi|lucide|feather)-/i.test(icon.token))) return icon.name || cap(humanize(icon.token.replace(/^[a-z]+-/i, '').replace(/Icon$/, ''))) || 'Icon';
  return drawn ? 'Icon' : '';
}

/**
 * The text of the label of the group a control is in, when it isn't tied to it (<label> without for=, a label
 * element in a sibling wrapper): OrangeHRM's "User Role" above its dropdown. The label element and its text, or null.
 */
function groupLabel(el) {
  let n = el.parentElement;
  for (let i = 0; i < 5 && n && n !== document.body; i++, n = n.parentElement) {
    const l = [...n.querySelectorAll('label, legend')].find(x => !x.contains(el) && clean(x.textContent)
      && clean(x.textContent).length <= 40);
    if (l) return { el: l, text: clean(l.textContent) };
  }
  return null;
}

/** The part of a text that stays the same ("Total: 42.50" -> "Total"), or '' when there is none or it is long. */
function stableTextOf(el) {
  const t = normText(el);
  if (!t || t.length > 80) return '';
  const other = paramIn(t);
  const cuts = [dataAt(t), other ? t.indexOf(other.value) : -1, t.search(/\d/)].filter(i => i >= 0);
  const kept = (cuts.length ? t.slice(0, Math.min(...cuts)) : t).replace(/[\s·•|,:;–(=-]+$/, '').trim();
  return kept.length >= 2 ? kept : '';
}

/** The kinds a typed name can end with, as the scanner names them. */
const KIND_WORDS = ['file input', 'button', 'link', 'tab', 'dropdown', 'checkbox', 'radio', 'heading', 'message',
  'table', 'field'];

/** The kind word a typed name ends with ("Account status dropdown" -> dropdown), or ''. */
function typedKind(el) {
  const typed = clean(el.getAttribute('data-acc-pick-name')).toLowerCase();
  return KIND_WORDS.find(k => typed === k || typed.endsWith(' ' + k)) || '';
}

/**
 * The name typed for a picked element (data-acc-pick-name), kept as typed; '' when none. Its kind is added only when
 * the name doesn't end with a kind of its own.
 */
function typedName(el, kind) {
  const typed = clean(el.getAttribute('data-acc-pick-name'));
  if (!typed) return '';
  const suffix = kind === 'field' ? '' : kind;
  if (kind === 'image' && /\bicon$/i.test(typed)) return typed;
  return suffix && !typedKind(el) ? typed + ' ' + suffix : typed;
}

/** What a picked element is called: the typed name, else the scanner's, else its group's label or lasting text. */
function pickedName(el, kind) {
  const typed = typedName(el, kind);
  if (typed) return typed;
  const word = kind === 'image' ? iconWord(el) : '';
  if (word) return word === 'Icon' ? word : shorten(word, 40) + ' icon';
  const name = baseName(el, kind);
  if (name.toLowerCase() === kind) {
    const group = kind === 'dropdown' || kind === 'field' ? groupLabel(el) : null;
    if (group) return cap(shorten(group.text, 40)) + (kind === 'field' ? '' : ' ' + kind);
    const s = kind === 'message' ? stableTextOf(el) : '';
    if (s) return cap(shorten(s, 40)) + ' message';
  }
  return name;
}

/**
 * The scanner's locators for a picked element. With nothing better: a control found from its group's label
 * ((//label[.='User Role']/following::div[contains(@class, 'oxd-select-text')])[1]), and plain text by its lasting text.
 */
function pickedCandidates(el, kind) {
  const out = candidates(el, kind);
  if (out.some(c => c.quality !== 'weak')) return out;
  const tag = el.tagName.toLowerCase();
  const group = ['dropdown', 'field', 'checkbox', 'radio'].includes(kind) ? groupLabel(el) : null;
  if (group) {
    const cls = [...el.classList].find(stableClass);
    const pred = cls ? '[contains(concat(" ", normalize-space(@class), " "), " ' + cls + ' ")]' : '';
    const xp = '(//' + group.el.tagName.toLowerCase() + '[normalize-space()=' + xlit(group.text) + ']/following::'
      + tag + pred + ')[1]';
    if (uniqueXpath(xp, el)) out.unshift({ strategy: 'group-label', locator: 'xpath=' + xp, quality: 'good' });
  }
  if (kind === 'message') {
    const t = normText(el);
    const s = stableTextOf(el);
    if (s) {
      const xp = s === t ? '//' + tag + '[normalize-space()=' + xlit(t) + ']'
        : '//' + tag + '[starts-with(normalize-space(), ' + xlit(s) + ')]';
      if (uniqueXpath(xp, el)) out.unshift({ strategy: 'text-start', locator: 'xpath=' + xp, quality: 'good' });
    }
  }
  return out;
}

/*ROWS*/

// ------------------------------------------------------------------ scan
// [id]/[class] were only added to find message areas: drop everything else they matched
const interesting = selectors.filter(s => s !== '[id]' && s !== '[class]');
// opts.picked: only the elements the person picked in --watch (marked with that css), whatever a scan leaves out.
// opts.withRoot: the scope element itself counts too (a picked container that is itself, say, a table).
const picking = !!opts.picked;
const all = picking ? [...document.querySelectorAll(opts.picked)]
  : [...root.querySelectorAll(selectors.join(','))].filter(e => isMessage(e) || interesting.some(s => e.matches(s)));
if (!picking && opts.withRoot && opts.scope && (isMessage(root) || interesting.some(s => root.matches(s)))) all.unshift(root);
// rows, cards and list items with the same controls: one element per control (see rows.js)
const rows = findRows(picking ? document.body : root);
const customs = new Set(picking || !include.has('fields') ? []
  : customDropdowns().filter(e => (root.contains(e) && (e !== root || opts.withRoot)) && !inDataRow(e) && !rows.itemOf(e)));
for (const e of customs) if (!all.includes(e)) all.push(e);
all.sort((a, b) => a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_PRECEDING ? 1 : a === b ? 0 : -1);
const tables = all.filter(e => e.matches('table, [role=grid]') && !isLayoutTable(e));
const clickables = all.filter(e => ['button', 'link'].includes(kindOf(e)));
const messages = all.filter(e => kindOf(e) === 'message');
const pageNumbers = new Set();
if (opts.rowItems) {
  // --hover: the first rows of each list, for the mouse to go over before the scan
  return { rowItems: rows.list.flatMap(c => c.items.slice(0, 3)) };
}
const written = new Set();
const elements = [];
const notes = [];   // printed by the scanner: what couldn't be lined up in rows
for (const el of all) {
  if (elements.length >= max) break;
  // a kind word at the end of a typed name says what it is ("Account status dropdown")
  const kind = picking ? (typedKind(el) || kindOfPicked(el)) : customs.has(el) ? 'dropdown' : kindOf(el);
  const paging = isVisible(el) ? pagerControl(el, kind) : null;
  if (paging && paging.value) {
    // 1 2 3 4 5: one element, whichever numbers are shown today
    if (!picking && pageNumbers.has(paging.locator)) continue;
    pageNumbers.add(paging.locator);
    elements.push({ name: picking && typedName(el, kind) || paging.name, kind, locators: [paging.locator], strategies: ['text-param'],
      quality: 'good', params: { page: paging.value }, rules: {}, pick: picking ? el.getAttribute('data-acc-pick') : undefined,
      key: paging.name + '|' + paging.locator });
    continue;
  }
  if (!picking) {
    if (kind === 'message' && !include.has('messages')) continue;
    if (kind === 'table' && isLayoutTable(el)) continue;
    const at = rows.at(el);
    if (at && !foundByParam(at, el, kind)) {
      if (!written.has(at.slot)) {
        written.add(at.slot);
        at.slot.one = slotElement(at);
        if (at.slot.one) elements.push(at.slot.one);
        else notes.push(unlinedNote(at));
      }
      // no locator finds the control in every row: each one stays an element of its own, as without rows
      if (at.slot.one) continue;
    }
    // a tab around a link with the same text: the link is what takes the click
    if (kind === 'tab' && insideTab(el)) continue;
    // a heading or message of a card is the card's data
    if (['heading', 'message'].includes(kind) && rows.itemOf(el)) continue;
    // what else is inside a data table is handled by the table steps, not as single elements
    if (kind !== 'table' && !rows.headerOf(el) && tables.some(t => t !== el && t.contains(el))) continue;
    // e.g. <a role=button><span role=button>..</span></a>: keep only the outer one
    if (clickables.some(c => c !== el && c.contains(el) && ['button', 'link'].includes(kind))) continue;
    // nested message areas (div.alert > p.alert-text): keep the outer one
    if (kind === 'message' && messages.some(m => m !== el && m.contains(el))) continue;
  }
  if (picking) {
    // the same control in every row: one element for all of them, whichever row it was picked in
    const one = pickedRow(el, kindOf(el), rows);
    if (one) {
      const mine = Object.assign({}, one, { kind, name: typedName(el, kind) || one.name, pick: el.getAttribute('data-acc-pick') });
      if (kind === one.kind) mine.review = typedName(el, kind) ? undefined : one.review;
      elements.push(mine);
      continue;
    }
  }
  const param = paramOf(el, kind);
  // repeated cards / rows are data; one with a record number or known value becomes a ${...} element below,
  // the rest are left to a ${placeholder} locator written by hand
  if (!picking && !param && !paging && ['button', 'link', 'heading', 'message'].includes(kind) && isRepeatedItem(el)) continue;
  const labelled = el.labels && el.labels.length && [...el.labels].some(isVisible);
  // message areas are kept even while hidden or empty: they fill in after an action
  if (kind !== 'message' && !isVisible(el) && !(['checkbox', 'radio', 'file input'].includes(kind) && labelled)) continue;
  // a control in the middle of an action ("Signing in…", "Saving...", aria-busy): it changes back in a moment
  if (isBusy(el, kind)) continue;
  let cands = picking ? pickedCandidates(el, kind) : candidates(el, kind);
  if (paging && paging.locator) cands.unshift({ strategy: 'icon', locator: paging.locator, quality: 'good' });
  if (param) {
    // one element for every row: the value becomes ${record}, ${name} or ${email}
    const role = el.getAttribute('role');
    const own = '//' + el.tagName.toLowerCase() + (role ? '[@role=' + xlit(role) + ']' : '');
    const xp = own + '[contains(normalize-space(), ' + xlit(param.value) + ')]';
    // first: it is the same for every row, so the rows collapse into one element
    if (normText(el).includes(param.value) && uniqueXpath(xp, el)) cands.unshift({ strategy: 'text-param', locator: 'xpath=' + xp, quality: 'good' });
    const holder = '${' + param.param + '}';
    cands = cands.filter(c => c.strategy !== 'position')
      .map(c => c.locator.includes(param.value) ? { ...c, locator: c.locator.split(param.value).join(holder) } : c)
      .filter(c => c.locator.includes(holder));
  }
  // a locator with data in it only finds this record, or only today
  cands = cands.filter(c => {
    const rest = param ? c.locator.split('${' + param.param + '}').join('') : c.locator;
    return c.strategy === 'position' || (dataAt(rest) < 0 && !paramIn(rest.replace(/^css=|^xpath=|^id=|^name=/, '').replace(/@[\w-]+/g, '')));
  });
  const head = !picking && kind === 'checkbox' ? rows.headerOf(el) : null;
  if (head && !cands.some(c => ['strong', 'good'].includes(c.quality))) {
    // the select-all checkbox: the one in the header row
    const type = el.getAttribute('type');
    const self = '//' + el.tagName.toLowerCase() + (type ? '[@type=' + xlit(type) + ']' : '');
    for (const a of containerXpaths(head.container, head.items)) {
      const xp = a + (el.closest('thead') ? '//thead' : el.closest('th') ? '//th' : "//*[@role='columnheader']") + self;
      if (uniqueXpath(xp, el)) {
        cands.unshift({ strategy: 'header', locator: 'xpath=' + xp, quality: 'good' });
        break;
      }
    }
  }
  const chosen = pick(cands);
  if (!chosen.length) continue;
  const typed = picking ? typedName(el, kind) : '';
  let name = picking ? pickedName(el, kind) : baseName(el, kind);
  const inHeader = !picking && kind === 'checkbox' && !labelText(el) ? rows.headerOf(el) : null;
  if (typed) {
    // the person's own name for it stays as typed
  } else if (inHeader) {
    name = 'Select all checkbox';
  } else if (param) {
    name = ['button', 'link', 'tab'].includes(kind) && normText(el).includes(param.value)
      ? cap(param.param) + ' ' + kind
      : name.split(param.value).join(param.param).replace(/\s+/g, ' ').trim();
  } else {
    // a name from a label or placeholder with data in it ("Add a note for Priya Nair"): keep the part before it
    const word = kind === 'field' ? '' : kind;
    const hasWord = word && name.toLowerCase().endsWith(' ' + word);
    const bare = hasWord ? name.slice(0, -(word.length + 1)) : name;
    const other = paramIn(bare);
    const cuts = [dataAt(bare), other ? bare.indexOf(other.value) : -1].filter(i => i >= 0);
    if (cuts.length) {
      const kept = bare.slice(0, Math.min(...cuts)).replace(/[\s·•|,:;–(-]+$/, '').trim();
      name = kept ? kept + (hasWord ? ' ' + word : '') : cap(kind);
    }
    name = readable(name);
  }
  const key = name + '|' + chosen[0].locator;
  if (param && elements.some(e => e.key === key)) continue;   // another row of the same list
  elements.push({
    name,
    kind,
    locators: chosen.map(c => c.locator),
    strategies: chosen.map(c => c.strategy),
    quality: chosen[0].quality,
    params: param ? { [param.param]: param.value } : {},
    rules: rulesOf(el, kind),
    pick: picking ? el.getAttribute('data-acc-pick') : undefined,
    key
  });
}
// ------------------------------------------------------------------ shadow DOM
// Web components (Lit, Stencil, LWC, Ionic ...) keep their content in shadow roots, which querySelectorAll on the
// page doesn't enter. Open shadow roots are walked here; each element found becomes
// shadow=<host> >> <host inside it> >> <element>, every part a CSS selector unique inside its own root.

/** A CSS selector that finds exactly {@code el} inside {@code scope} (the document or a shadow root), best first. */
function cssIn(scope, el) {
  const tag = el.tagName.toLowerCase();
  const only = css => {
    try {
      const r = scope.querySelectorAll(css);
      return r.length === 1 && r[0] === el;
    } catch (e) {
      return false;
    }
  };
  const tries = [];
  for (const a of ['data-testid', 'data-test-id', 'data-test', 'data-qa', 'data-cy']) {
    const v = el.getAttribute(a);
    if (v) tries.push([attrCss('', a, v), 'strong']);
  }
  if (stableId(el.id) && !(scope === document && counterId(el))) tries.push(['#' + CSS.escape(el.id), 'strong']);
  const name = el.getAttribute('name');
  if (name) tries.push([attrCss(tag, 'name', name), 'strong']);
  const aria = el.getAttribute('aria-label');
  if (aria) tries.push([attrCss(tag, 'aria-label', aria), 'good']);
  const ph = el.getAttribute('placeholder');
  if (ph) tries.push([attrCss(tag, 'placeholder', ph), 'good']);
  const title = el.getAttribute('title');
  if (title && title.trim() && title.length <= 60 && !paramIn(title)) tries.push([attrCss(tag, 'title', title), 'good']);
  tries.push([tag, 'good']);
  const type = el.getAttribute('type');
  if (type) tries.push([attrCss(tag, 'type', type), 'ok']);
  for (const c of [...el.classList].filter(stableClass)) tries.push([tag + '.' + CSS.escape(c), 'ok']);
  for (const [css, quality] of tries) {
    if (only(css)) return { css, quality };
  }
  // position inside this root
  const parts = [];
  for (let n = el; n && n.nodeType === 1; n = n.parentElement) {
    const par = n.parentElement;
    const siblings = par ? [...par.children] : [...(n.parentNode ? n.parentNode.children : [])];
    const same = siblings.filter(c => c.tagName === n.tagName);
    parts.unshift(n.tagName.toLowerCase() + (same.length > 1 ? ':nth-of-type(' + (same.indexOf(n) + 1) + ')' : ''));
    if (!par) break;
  }
  const path = parts.join(' > ');
  return only(path) ? { css: path, quality: 'weak' } : null;
}

const QUALITY_ORDER = ['strong', 'good', 'ok', 'weak'];
const worse = (a, b) => QUALITY_ORDER.indexOf(a) >= QUALITY_ORDER.indexOf(b) ? a : b;

/**
 * Walks the open shadow roots of the hosts in {@code scope}; {@code uniqueIn} is the root a host's selector must be
 * unique in (the document for the first host: the search starts there, even when --scope limits the scan).
 */
function walkShadow(scope, uniqueIn, hosts, depth) {
  if (depth > 5) return;
  for (const host of scope.querySelectorAll('*')) {
    if (!host.shadowRoot) continue;
    const hostCss = cssIn(uniqueIn, host);
    if (!hostCss) continue;
    const chain = hosts.concat([hostCss]);
    const shadow = host.shadowRoot;
    const found = [...shadow.querySelectorAll(selectors.join(','))]
      .filter(e => isMessage(e) || interesting.some(s => e.matches(s)));
    for (const el of found) {
      if (elements.length >= max) return;
      const kind = kindOf(el);
      if (kind === 'message' && !include.has('messages')) continue;
      if (kind === 'table' && isLayoutTable(el)) continue;
      if (kind !== 'table' && found.some(t => t !== el && kindOf(t) === 'table' && !isLayoutTable(t) && t.contains(el))) continue;
      if (['button', 'link'].includes(kind) && found.some(c => c !== el && c.contains(el) && ['button', 'link'].includes(kindOf(c)))) continue;
      if (kind !== 'message' && !isVisible(el)) continue;
      if (isBusy(el, kind)) continue;
      const own = cssIn(shadow, el);
      if (!own) continue;
      const locator = 'shadow=' + chain.map(h => h.css).concat([own.css]).join(' >> ');
      elements.push({
        name: baseName(el, kind),
        kind,
        locators: [locator],
        strategies: ['shadow'],
        quality: chain.map(h => h.quality).concat([own.quality]).reduce(worse),
        params: {},
        rules: rulesOf(el, kind),
        key: locator
      });
    }
    walkShadow(shadow, shadow, chain, depth + 1);
  }
}
if (opts.shadow !== false && !picking) walkShadow(opts.scope ? root : document, document, [], 0);

elements.forEach(e => delete e.key);
// opts.rowsOf: for each of these elements (of a page file's entries), the element of the page file that covers it
const rowsOf = (opts.rowsOf || []).map(el => {
  const at = el ? rows.at(el) : null;
  return at && (at.c.table || !paramOf(el, kindOf(el))) ? slotElement(at) : null;
});
return { title: document.title, url: location.href, elements, rowsOf, notes };
