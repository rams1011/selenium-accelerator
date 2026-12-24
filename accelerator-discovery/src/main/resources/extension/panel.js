// The side panel: puts the scripts in the page when asked to, keeps the list of elements for each page (until the
// browser closes) and exports it. Page text is only ever shown as text.
const $ = id => document.getElementById(id);
let tabId = null;
let page = null;       // { url, name, elements, frames }
let view = 'list';     // or 'yaml', 'java'
let filter = 'all';    // or 'strong', 'fair', 'weak'
let opened = null;     // the element whose locators are shown
let rowOf = new Map();
let countdown = 0;
let picking = false;
let work = Promise.resolve();

/** One thing after the other: a page that loads while another is being captured is looked at when that is done. */
const next = task => { work = work.then(task).catch(e => say(String(e.message || e), true)); };

const keyOf = url => { const u = new URL(url); return 'page:' + u.origin + u.pathname + (/^#!?\//.test(u.hash) ? u.hash.split('?')[0] : ''); };
const newPage = url => ({ url, name: accPageName(url, ACC_SETTINGS), elements: [], frames: {} });

function say(text, warn) {
  $('status').textContent = text;
  $('status').className = warn ? 'warn' : '';
}

function notes(list) {
  $('notes').replaceChildren(...list.map(n => {
    const li = document.createElement('li');
    if (typeof n === 'string') li.textContent = n;
    else {
      const b = document.createElement('button');
      b.type = 'button';
      b.textContent = 'Allow this site';
      b.addEventListener('click', async () => {
        if (await chrome.permissions.request({ origins: [n.origin + '/*'] })) next(capture);
      });
      li.append("Frame '" + n.name + "' is from " + n.origin + ' and was not read. ', b);
    }
    return li;
  }));
}

const NO_ACCESS = "Click the extension's icon in the toolbar to read this page.";

/** Runs a function of page.js in the page; throws with a message for the person when the page can't be read. */
async function inPage(name, args, target) {
  const where = Object.assign({ tabId }, target);
  let timer;
  const late = new Promise((ok, no) => { timer = setTimeout(() => no(new Error("The page didn't answer. Try again when it has loaded.")), 20000); });
  const run = async () => {
    await chrome.scripting.executeScript({ target: where, files: ['resolve.js', 'page.js'] });
    return chrome.scripting.executeScript({ target: where, func: (n, a) => globalThis.__accPage[n](...a), args: [name, args || []] });
  };
  try {
    return await Promise.race([run(), late]);
  } catch (e) {
    const m = String(e.message || e);
    throw new Error(/chrome:\/\/|edge:\/\/|extensions gallery|webstore|cannot be scripted/i.test(m) ? "Extensions can't read this page."
      : /access|permission/i.test(m) ? NO_ACCESS : m);
  } finally {
    clearTimeout(timer);
  }
}

async function open(url) {
  const key = keyOf(url);
  if (!page || keyOf(page.url) !== key) {
    page = (await chrome.storage.session.get(key))[key] || newPage(url);
  }
  show();
}

const save = () => chrome.storage.session.set({ [keyOf(page.url)]: page }).catch(() => say('This list is too large to keep: export it before you leave the page.', true));

function pickingIs(on) {
  picking = on;
  $('pick').textContent = on ? 'Stop picking' : 'Pick';
  if (on) waitNoMore();
}

/** Tells the page that an element picked there was renamed or removed, so its outline follows. */
function tellPage(id, name) {
  if (picking) inPage('pickChanged', [id, name]).catch(() => {});
}

/** Shows these elements of the list: scrolled to and lit up for a moment. */
function light(elements) {
  const rows = elements.map(e => rowOf.get(e)).filter(Boolean);
  rows.forEach(r => r.classList.add('new'));
  if (rows.length) rows[rows.length - 1].scrollIntoView({ block: 'center' });
}

/** Looks at the tab in front: its list if the page can be read, else what to do. */
async function look() {
  const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
  if (!tab || tab.id !== tabId) waitNoMore();
  tabId = tab ? tab.id : null;
  try {
    const [r] = await inPage('about');
    pickingIs(r.result.picking);
    if (page && keyOf(page.url) === keyOf(r.result.url)) return;   // shown already: what it says still holds
    await open(r.result.url);
    notes([]);
    say(page.elements.length ? '' : 'Pick elements, or capture the whole page.');
  } catch (e) {
    page = null;
    notes([]);
    pickingIs(false);
    show();
    say(e.message, true);
  }
}

function added(n, what) {
  say(n ? n + (n === 1 ? ' element' : ' elements') + ' added' + what : 'Nothing new' + what);
}

async function capture() {
  say('Reading the page…');
  notes([]);
  toList();
  try {
    // the script first in every frame: the page tells each frame its number while it is captured
    await inPage('about', [], { allFrames: true });
    const [top] = await inPage('capture');
    const found = top.result;
    await open(found.url);
    let n = accAdd(page.elements, found.elements, null);
    const more = [...found.notes];
    if (found.frames.length) {
      const answers = (await inPage('captureFrame', [], { allFrames: true })).map(r => r.result && Object.assign(r.result, { id: r.frameId })).filter(Boolean);
      const names = new Set(Object.keys(page.frames).map(f => f.toLowerCase()));
      for (const f of found.frames) {
        const inside = answers.find(a => a.no === f.no);
        if (!inside) {
          if (/^https?:/.test(f.origin) && f.origin !== new URL(found.url).origin) more.push({ name: f.name, origin: f.origin });
          else more.push("Frame '" + f.name + "' could not be read.");
          continue;
        }
        if (!inside.elements.length) continue;
        const known = Object.keys(page.frames).find(k => page.frames[k] === f.locator);
        const name = known || accUniqueName(f.name, names);
        page.frames[name] = f.locator;
        n += accAdd(page.elements, inside.elements, name);
      }
    }
    if (found.dropped.length) more.push('Left out, no locator finds only it: ' + found.dropped.join(', '));
    if (found.closed.length) more.push('Closed web components, which neither this nor tests can read: ' + found.closed.join(', '));
    page.url = found.url;
    added(n, found.dialog ? ' from the open dialog' : '');
    notes(more);
    show();
    save();
  } catch (e) {
    say(e.message, true);
  }
}

async function pick() {
  notes([]);
  waitNoMore();
  if (!picking) toList();
  try {
    const [r] = await inPage('pick', [!picking]);
    pickingIs(r.result);
    say(r.result ? 'Click elements on the page: each one is added here. Click it again to take it back; Shift+click adds everything in a container.' : 'Stopped picking.');
  } catch (e) {
    say(e.message, true);
  }
}

/** Adds what was picked on the page; the answer is the name for its outline, or why it wasn't added. */
async function addPick(m) {
  await open(m.result.url);
  const before = page.elements.length;
  const n = accAdd(page.elements, m.result.elements, null, m.pick);
  const rows = n ? page.elements.slice(before) : m.result.elements.map(e => accSame(page.elements, e, null)).filter(Boolean);
  notes([]);
  toList();
  if (rows.length === 1) opened = rows[0];
  show();
  if (n) save();
  light(rows);
  if (n) say(n === 1 ? "'" + rows[0].name + "' added" : n + ' elements added');
  else if (rows.length) say(rows.length === 1 ? "'" + rows[0].name + "' is already in the list" : 'All of it is already in the list');
  else say(m.result.notes[0] || 'Nothing to add there', true);
  return n ? { name: rows[0].name } : { name: '', why: rows.length ? 'Already in the list' : 'Not added: no locator finds only this' };
}

function removePick(id) {
  const gone = page ? page.elements.filter(e => e.pick === id) : [];
  if (!gone.length) return;
  page.elements = page.elements.filter(e => e.pick !== id);
  show();
  save();
  say(gone.length === 1 ? "'" + gone[0].name + "' removed" : gone.length + ' elements removed');
}

chrome.runtime.onMessage.addListener((m, sender, answer) => {
  if (m.type === 'acc-access') next(look);
  if (!sender.tab || sender.tab.id !== tabId) return;
  if (m.type === 'acc-picking') {
    pickingIs(m.on);
    if (!m.on) say('Stopped picking.');
  }
  if (m.type === 'acc-unpicked') next(() => removePick(m.pick));
  if (m.type === 'acc-picked') {
    next(() => addPick(m).then(answer, e => { answer(null); throw e; }));
    return true;   // answered later
  }
});

document.addEventListener('keydown', e => {
  if (e.key !== 'Escape') return;
  if (picking) next(pick);
  else if (countdown) { waitNoMore(); say(''); }
});

/** Pick in 3 s: time to open a menu, which picking then keeps open. */
function pickLater() {
  if (countdown) { waitNoMore(); say(''); return; }
  if (picking) { next(async () => { await pick(); pickLater(); }); return; }
  let left = 3;
  const tick = () => {
    if (!left) { waitNoMore(); next(pick); return; }
    $('later').textContent = 'Cancel (' + left-- + ')';
    countdown = setTimeout(tick, 1000);
  };
  say('Open the menu on the page now.');
  tick();
}

function waitNoMore() {
  clearTimeout(countdown);
  countdown = 0;
  $('later').textContent = 'Pick in 3 s';
}

/** Finds a typed locator in the page and the frames that can be read, and says how many elements it finds. */
async function tryLocator() {
  const told = (text, cls) => { $('matches').textContent = text; $('matches').className = cls || ''; };
  const typed = $('locator').value.trim();
  if (!typed) { told('Enter a locator first.', 'warn'); return; }
  try {
    const all = (await inPage('test', [typed], { allFrames: true })).filter(r => r.result);
    if (all.some(r => r.result.error)) { told("This isn't a CSS or XPath the browser can read.", 'warn'); return; }
    const sum = (rs, k) => rs.reduce((n, r) => n + r.result[k], 0);
    const found = sum(all, 'found');
    const seen = sum(all, 'seen');
    const inside = sum(all.filter(r => r.frameId), 'found');
    const where = inside ? (inside === found ? ', in a frame' : ', ' + inside + ' of them in a frame') : '';
    if (!found) told('No match on this page.', 'warn');
    else if (found === 1) told('1 match' + where + (seen ? '.' : ', but it is hidden.'), 'good');
    else told(found + ' matches' + where + (seen < found ? ', ' + (found - seen) + ' hidden' : '') + ': not unique.', 'warn');
  } catch (e) {
    told(e.message, 'warn');
  }
}

async function point(e) {
  try {
    // an element in a frame: every frame is asked, only its own has it
    const r = await inPage('point', [e.locators[0], e.params], e.frame ? { allFrames: true } : {});
    say(r.some(x => x.result) ? '' : "'" + e.name + "' isn't visible on the page now.", true);
  } catch (x) {
    say(x.message, true);
  }
}

const ICONS = {
  show: ['M2 12s4-7 10-7 10 7 10 7-4 7-10 7S2 12 2 12z', 'M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6z'],
  remove: ['M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3'],
  open: ['M6 9l6 6 6-6'],
  copy: ['M9 9h11v11H9z', 'M5 15H4V4h11v1']
};

function make(tag, cls, text) {
  const e = document.createElement(tag);
  if (cls) e.className = cls;
  if (text !== undefined) e.textContent = text;
  return e;
}

/** A button with a text, or with one of ICONS; label is what it does, for screen readers and as its tooltip. */
function button(face, label, act) {
  const b = make('button', ICONS[face] ? 'icon' : '', ICONS[face] ? undefined : face);
  b.type = 'button';
  b.title = label;
  b.setAttribute('aria-label', label);
  if (ICONS[face]) {
    const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('aria-hidden', 'true');
    ICONS[face].forEach(d => { const p = document.createElementNS('http://www.w3.org/2000/svg', 'path'); p.setAttribute('d', d); svg.append(p); });
    b.append(svg);
  }
  b.addEventListener('click', act);
  return b;
}

async function copyText(text, what) {
  try {
    await navigator.clipboard.writeText(text);
    say(what + ' copied.');
  } catch (e) {
    say('Could not copy: select the text instead.', true);
  }
}

const STRENGTH = { strong: 'Strong', fair: 'Fair', weak: 'Weak' };

/** An element's card: its name and strength, and all its locators when it is open. */
function row(e, i) {
  const strength = accStrength(e, 0);
  const li = make('li', strength);
  const top = make('div', 'top');
  const name = document.createElement('input');
  name.value = e.name;
  name.setAttribute('aria-label', 'Name of element ' + (i + 1));
  name.addEventListener('change', () => {
    const typed = name.value.trim();
    const old = e.name;
    if (typed) e.name = accUniqueName(typed, new Set(page.elements.filter(o => o !== e).map(o => o.name.toLowerCase())));
    name.value = e.name;
    // not show(): that would replace the button being clicked, and the click would be lost
    li.querySelectorAll('button').forEach(b => {
      if (!b.title.endsWith(old)) return;
      b.title = b.title.slice(0, -old.length) + e.name;
      b.setAttribute('aria-label', b.title);
    });
    save();
    if (e.pick) tellPage(e.pick, e.name);
  });
  const toggle = button('open', 'Locators of ' + e.name, () => {
    opened = opened === e ? null : e;
    show();
    const again = rowOf.get(e);
    if (again) again.querySelector('[aria-expanded]').focus();
  });
  toggle.setAttribute('aria-expanded', String(opened === e));
  top.append(name, make('span', 'badge ' + strength, STRENGTH[strength]), button('show', 'Show on the page: ' + e.name, () => point(e)),
    button('remove', 'Remove ' + e.name, () => {
      page.elements.splice(page.elements.indexOf(e), 1);
      show();
      save();
      if (e.pick && !page.elements.some(o => o.pick === e.pick)) tellPage(e.pick, null);
    }), toggle);
  const about = make('div', 'about');
  about.append(make('span', '', e.kind));
  const tag = accTag(e);
  if (tag) about.append(make('span', 'tag', tag));
  if (e.frame) about.append(make('span', '', 'in frame ' + e.frame));
  if (Object.keys(e.params).length) about.append(make('span', 'badge quiet', 'One for every row'));
  if (strength === 'weak') about.append(make('span', '', 'Found by its position: breaks when the page changes'));
  if (e.review) about.append(make('span', '', 'Review: ' + e.review));
  li.append(top, about);
  if (opened === e) li.append(locatorsOf(e));
  return li;
}

/** Every locator of an element: how it was found, how many elements it finds now, and which one is used first. */
function locatorsOf(e) {
  const list = make('ul', 'locators');
  const counts = e.locators.map((l, n) => {
    const li = make('li');
    const kind = make('div', 'kind');
    const matches = make('span', 'badge quiet');
    matches.hidden = true;
    kind.append(make('span', '', accFoundBy(e, n)), matches, make('span', 'gap'));
    if (n) {
      kind.append(button('Use first', 'Use first: ' + accFoundBy(e, n) + ' of ' + e.name, () => {
        accPrefer(e, n);
        show();
        save();
      }));
    } else if (e.locators.length > 1) kind.append(make('span', 'badge quiet', 'Used first'));
    kind.append(button('copy', 'Copy ' + accFoundBy(e, n) + ' of ' + e.name, () => copyText(l, 'Locator')));
    li.append(kind, make('code', '', l));
    list.append(li);
    return matches;
  });
  inPage('count', [e.locators, e.params], e.frame ? { allFrames: true } : {}).then(answers => {
    const of = answers.filter(a => a.result && (!e.frame || a.frameId));
    if (of.length) {
      counts.forEach((c, n) => {
        const found = Math.max(...of.map(a => a.result[n]));
        c.textContent = found === 1 ? '1 match' : found ? found + ' matches' : 'Not on the page now';
        c.className = 'badge ' + (found === 1 ? 'strong' : found ? 'weak' : 'quiet');
        c.hidden = false;
      });
    }
  }).catch(() => {});   // the page can't be read now: no counts
  return list;
}

function output() {
  if (view === 'java') {
    const j = accJava(page, ACC_SETTINGS);
    return { file: j.className + '.java', text: j.text };
  }
  const d = new Date();
  const two = n => String(n).padStart(2, '0');
  const now = d.getFullYear() + '-' + two(d.getMonth() + 1) + '-' + two(d.getDate()) + ' ' + two(d.getHours()) + ':' + two(d.getMinutes());
  return { file: accFileName(page.name) + '.yaml', text: accYaml(page, ACC_SETTINGS, now) };
}

/** Back to the elements, all of them: something is about to be added. */
function toList() {
  if (view === 'list' && filter === 'all') return;
  view = 'list';
  filter = 'all';
  show();
}

function show() {
  const any = !!page && page.elements.length > 0;
  ['content', 'views', 'export'].forEach(id => { $(id).hidden = !any; });
  if (!any) {
    view = 'list';
    filter = 'all';
    rowOf = new Map();
    $('elements').replaceChildren();
    return;
  }
  ['list', 'yaml', 'java'].forEach(v => $('as-' + v).setAttribute('aria-pressed', String(view === v)));
  $('page-name').value = page.name;
  $('list').hidden = view !== 'list';
  $('output').hidden = view === 'list';
  $('copy').textContent = view === 'java' ? 'Copy Java' : 'Copy page file';
  if (view !== 'list') {
    $('output').textContent = output().text;
    return;
  }
  const of = s => page.elements.filter(e => s === 'all' || accStrength(e, 0) === s);
  if (!of(filter).length) filter = 'all';
  $('filters').replaceChildren(...['all', 'strong', 'fair', 'weak'].filter(s => of(s).length).map(s => {
    const b = make('button', '', (STRENGTH[s] || 'All') + ' ' + of(s).length);
    b.type = 'button';
    b.setAttribute('aria-pressed', String(filter === s));
    b.addEventListener('click', () => { filter = s; show(); });
    return b;
  }));
  rowOf = new Map(of(filter).map(e => [e, row(e, page.elements.indexOf(e))]));
  $('elements').replaceChildren(...rowOf.values());
}

$('pick').addEventListener('click', () => next(pick));
$('capture').addEventListener('click', () => next(capture));
$('later').addEventListener('click', pickLater);
$('try').addEventListener('submit', e => { e.preventDefault(); next(tryLocator); });
$('locator').addEventListener('input', () => { $('matches').textContent = ''; });
$('clear').addEventListener('click', () => {
  if (!page) return;
  page = newPage(page.url);
  show();
  notes([]);
  say('The list is empty.');
  save();
  tellPage(null, null);
});
$('page-name').addEventListener('change', () => { page.name = $('page-name').value.trim() || page.name; $('page-name').value = page.name; if (view !== 'list') show(); save(); });
['list', 'yaml', 'java'].forEach(v => $('as-' + v).addEventListener('click', () => { view = v; show(); }));
$('copy').addEventListener('click', () => copyText(output().text, view === 'java' ? 'Java' : 'Page file'));
$('download').addEventListener('click', () => {
  const o = output();
  const a = document.createElement('a');
  a.href = URL.createObjectURL(new Blob([o.text], { type: 'text/plain' }));
  a.download = o.file;
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 1000);
  say('Downloaded ' + o.file);
});
chrome.tabs.onActivated.addListener(() => next(look));
chrome.tabs.onUpdated.addListener((id, change) => { if (id === tabId && change.status === 'complete') next(look); });
next(look);
