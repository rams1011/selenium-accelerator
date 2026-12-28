// The list of elements the panel keeps for a page. No browser or extension functions: names and addresses follow
// Scanner, PageFiles and Urls, so a page file from here looks like one from the command line.

/** "name", or "name 2", "name 3" ... when it is taken (case ignored). */
function accUniqueName(name, taken) {
  let candidate = name;
  for (let i = 2; taken.has(candidate.toLowerCase()); i++) candidate = name + ' ' + i;
  taken.add(candidate.toLowerCase());
  return candidate;
}

const ACC_RULES = ['required', 'minLength', 'maxLength', 'pattern', 'min', 'max', 'options', 'readonly'];

/** An element as the panel keeps it: rules and ${...} values in the page file's order. file: its name in the project's page file. */
function accElement(e, frame) {
  const params = {};
  Object.keys(e.params || {}).sort((a, b) => e.locators[0].indexOf('${' + a + '}') - e.locators[0].indexOf('${' + b + '}'))
    .forEach(k => { params[k] = e.params[k]; });
  const rules = {};
  ACC_RULES.forEach(k => { if (e.rules && e.rules[k] !== undefined && e.rules[k] !== null) rules[k] = e.rules[k]; });
  if (rules.minLength > rules.maxLength) delete rules.minLength;
  const out = { name: e.name, kind: e.kind, tag: e.tag || '', locators: [...e.locators], strategies: [...(e.strategies || [])],
    quality: e.quality, params, rules, review: e.review || null, frame: frame || null, first: e.locators[0] };
  if (e.file) out.file = e.file;
  return out;
}

/** The list's entry for a scanned element: the same frame and the same first locator when it was added. */
const accSame = (list, e, frame) => list.find(o => o.first === e.locators[0] && (o.frame || null) === (frame || null));

/** Adds what isn't in the list yet; returns how many were added. pick: the id of the pick they came with. */
function accAdd(list, elements, frame, pick) {
  const names = new Set(list.map(e => e.name.toLowerCase()));
  let added = 0;
  for (const raw of elements) {
    if (accSame(list, raw, frame)) continue;
    const e = accElement(raw, frame);
    if (pick) e.pick = pick;
    e.name = accUniqueName(e.name, names);
    list.push(e);
    added++;
  }
  return added;
}

/** Makes the n-th locator the first one. */
function accPrefer(e, n) {
  e.quality = { strong: 'good', fair: 'ok', weak: 'weak' }[accStrength(e, n)];
  e.locators.unshift(...e.locators.splice(n, 1));
  e.strategies.unshift(...e.strategies.splice(n, 1));
}

// How the scanner found a locator: what the panel calls it, and those that hold less well than an id, a name or a text
const ACC_FOUND_BY = { testid: 'Test id', id: 'Id', name: 'Name', label: 'Label', 'cell-label': 'Text of the cell before', aria: 'Accessible name',
  'text-start': 'Start of its text', tag: 'Only one of its kind', text: 'Text', 'tag-text': 'Text', 'scoped-text': 'Text in its section', 'section-text': 'Text in its section',
  placeholder: 'Placeholder', title: 'Tooltip', href: 'Link address', css: 'Attributes', 'label-text': 'Text beside it', 'adjacent-text': 'Text beside it',
  class: 'CSS class', role: 'Role', position: 'Position', 'group-label': 'Group label', 'text-param': 'Text of its row',
  header: 'Column header', shadow: 'Web component', row: 'Row', 'key-text': 'Text of its row', icon: 'Icon', type: 'Input type',
  cell: 'Cell in its row', place: 'Place in its row', 'aria-label-key': 'Accessible name', 'title-key': 'Tooltip' };
const ACC_FAIR = ['tag', 'href', 'css', 'label-text', 'adjacent-text', 'class', 'role', 'type', 'cell', 'place'];

const accFoundBy = (e, n) => ACC_FOUND_BY[e.strategies[n]] || (/^(xpath=|[/(])/.test(e.locators[n]) ? 'XPath' : 'CSS');

/** 'strong', 'fair' or 'weak' (found by its position): how well the n-th locator holds when the page changes. */
function accStrength(e, n) {
  // a row found by its number: every locator in it is weak
  if (e.strategies[n] === 'position' || (e.quality === 'weak' && (n === 0 || Object.keys(e.params).length))) return 'weak';
  return ACC_FAIR.includes(e.strategies[n]) || (n === 0 && e.quality === 'ok') ? 'fair' : 'strong';
}

/** <input#email>: the element's tag, with its id when that is one of its locators. */
function accTag(e) {
  const id = e.locators.find(l => l.startsWith('id='));
  return e.tag ? '<' + e.tag + (id ? '#' + id.slice(3) : '') + '>' : '';
}

const accId = settings => new RegExp('^(?:' + settings.id + ')$');

/** The address without its #fragment, unless that is a route ("#/orders"). */
function accClean(url) {
  const i = url.indexOf('#');
  return i < 0 || /^!?\//.test(url.slice(i + 1)) ? url : url.slice(0, i);
}

/** "/orders/17" -> "Orders Details"; the name of the project's page file for the address, where there is one (settings.pages). */
function accPageName(url, settings) {
  const has = (settings.pages || {})[accPagePattern(url, settings).replace(/\?.*$/, '')];
  if (has) return has;
  const c = accClean(url);
  const hash = c.indexOf('#');
  const path = hash >= 0 ? c.slice(hash + 1).replace(/^!/, '').replace(/\?.*$/, '') : decodeURI(new URL(c).pathname);
  const all = path.split('/').filter(s => s.trim());
  const front = all.map(s => s.toLowerCase()).lastIndexOf('index.php');   // /web/index.php/pim/addEmployee
  const parts = all.slice(front < all.length - 1 ? front + 1 : 0).map(s => s.replace(/\.(html?|aspx?|php|jsp)$/, ''))
    .filter(s => s.toLowerCase() !== 'index');
  const split = p => p.replace(/([a-z\d])([A-Z])|([A-Z])(?=[A-Z][a-z])/g, (m, a, b, c) => a ? a + ' ' + b : c + ' ').split(/[-_\s]+/).filter(Boolean);
  // as Urls.pageName: /viewPersonalDetails/empNumber/7 is View Personal Details
  const isId = s => s !== undefined && accId(settings).test(s);
  const says = w => w.length > 0 && (w[w.length - 1].toLowerCase() === 'id' || w.length > 1 && /^(number|num|no|code|key|ref|uuid)$/i.test(w[w.length - 1]));
  const words = [];
  parts.forEach((p, i) => {
    if (!isId(p)) words.push(...(isId(parts[i + 1]) && says(split(p)) ? [] : split(p)));
    else if (!/^details?$/i.test(words[words.length - 1] || '')) words.push('details');
  });
  return words.map(w => w[0].toUpperCase() + w.slice(1).toLowerCase()).join(' ') || 'Home';
}

/** The url a page file gets: after the site, record ids as {id}. */
function accPagePattern(url, settings) {
  const rel = accClean(url).slice(new URL(url).origin.length) || '/';
  const q = rel.indexOf('?');
  let n = 0;
  return (q < 0 ? rel : rel.slice(0, q)).split('/')
    .map(s => s && accId(settings).test(s) ? (++n === 1 ? '{id}' : '{id' + n + '}') : s).join('/') + (q < 0 ? '' : rel.slice(q));
}

/** "Orders Details" -> "orders-details", as page files are named. */
const accFileName = name => name.trim().toLowerCase().replace(/[^\p{L}\p{N}]+/gu, '-').replace(/^-|-$/g, '') || 'page';
