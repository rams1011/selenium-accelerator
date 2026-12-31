// The side panel: puts the scripts in the page when asked to, keeps the list of elements for each page (in
// the browser's storage, until it is deleted) and exports it. Page text is only ever shown as text.
const $ = id => document.getElementById(id);
const host = window.accHost;   // set in watch and pick (panel-host.js): saves into the project
let tabId = null;
let windowId = null;
let shownAt = Date.now();   // since when the panel is in view; null while it is closed or behind another panel
let page = null;       // the one shown: { url, name, elements, frames, at: when it was last saved, watched: the name watch writes it under }
let front = null;      // the address of the page in the tab, when it can be read
let kept = [];         // every page with elements, the newest first
let other = null;      // another app chosen in All pages: { app, from: the app in the tab then }
let othersOpen = false;
let view = 'list';     // or 'yaml', 'java', 'pages'
let filter = 'all';    // or 'strong', 'fair', 'weak'
let opened = null;     // the element whose locators are shown
let rowOf = new Map();
let clicked = null;    // the table cell clicked last: { table: its element in the list, cell: from page.js }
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
  clicked = null;
  showCell();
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

/** Says what a click on a table's cell picked, with a locator for the cell alone, which can be added too. */
function showCell() {
  if (clicked && !(page && page.elements.includes(clicked.table))) clicked = null;
  $('cell').replaceChildren();
  if (!clicked) return;
  const { table, cell } = clicked;
  const found = cell.element;
  const there = found && accSame(page.elements, found, null);
  $('cell').append(make('p', '', "This is a cell in '" + table.name + "'. " + (there ? "The list has it as '" + there.name + "', for every row."
    : 'The list has the whole table, not the cell.' + (found ? ' This finds the cell:' : ''))));
  if (!found) return;
  const locator = accFill(found.locators[0], found.params);
  const line = make('div', 'found');
  line.append(make('code', '', locator), button('copy', 'Copy the locator of this cell', () => copyText(locator, 'Locator')));
  $('cell').append(line);
  if (!there) $('cell').append(button('Add this cell', 'Add this cell to the list, for every row', () => next(addCell)));
}

/** Adds the cell clicked last as an element of its own, its row's text as a value to give. */
function addCell() {
  if (!clicked || !clicked.cell.element || !accAdd(page.elements, [clicked.cell.element], null)) return;
  const e = page.elements[page.elements.length - 1];
  toList();
  opened = e;
  show();
  save();
  light([e]);
  say("'" + e.name + "' added");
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
    page = (await chrome.storage.local.get(key))[key] || newPage(url);
  }
  show();
}

/** The app a page belongs to: its site address. */
const appOf = p => new URL(p.url).origin;
const appName = app => app.replace('https://', '');

/** The app whose pages All pages shows: the one chosen there, until the tab shows another app; else the one in the tab. */
function shownApp() {
  const mine = front && new URL(front).origin;
  if (other && (other.from !== mine || !kept.some(p => appOf(p) === other.app))) other = null;   // for good, also when the tab comes back
  return other ? other.app : mine;
}

/** Its pages. In watch and pick every page is the project's, also those of a sign-in at another address. */
const appPages = () => host ? kept : kept.filter(p => appOf(p) === shownApp());

const isFront = p => !!front && keyOf(p.url) === keyOf(front);

/** Keeps the page shown; a page without elements isn't kept, unless watch gave it its name. */
async function save() {
  const key = keyOf(page.url);
  page.at = Date.now();
  showCell();   // the table may be renamed or removed
  try {
    await (page.elements.length || page.watched ? chrome.storage.local.set({ [key]: page }) : chrome.storage.local.remove(key));
  } catch (e) {
    say('There is no room to keep this page: download pages in All pages, then delete them there.', true);
  }
  await readKept();
}

/** Reads the kept pages again and shows how many there are. */
async function readKept() {
  const all = await chrome.storage.local.get(null);
  kept = Object.keys(all).filter(k => k.startsWith('page:') && all[k].elements.length).map(k => all[k]).sort((a, b) => (b.at || 0) - (a.at || 0));
  if (view === 'pages') show();
  else showViews();
}

function showViews() {
  const n = appPages().length;
  $('as-pages').textContent = 'All pages' + (n ? ' ' + n : '');
  $('views').hidden = !kept.length && !(page && page.elements.length);
}

/** Deletes kept pages, and offers them back until the next message. */
async function forget(pages) {
  const items = Object.fromEntries(pages.map(p => [keyOf(p.url), p]));
  const mine = page && items[keyOf(page.url)] ? page : null;
  await chrome.storage.local.remove(Object.keys(items));
  if (mine) {
    page = newPage(mine.url);
    if (mine.watched) {
      page.name = page.watched = mine.watched;
      await chrome.storage.local.set({ [keyOf(page.url)]: page });
    }
    if (isFront(mine)) tellPage(null, null);
  }
  await readKept();
  show();
  notes([]);
  say(pages.length === 1 ? "The list of '" + pages[0].name + "' is deleted." : pages.length + ' pages deleted.');
  const undo = button('Undo', 'Undo: put back what was deleted', () => next(async () => {
    await chrome.storage.local.set(items);
    if (mine && page && keyOf(page.url) === keyOf(mine.url)) page = mine;
    await readKept();
    show();
    say('Put back.');
  }));
  $('status').append(undo);
}

const unsaved = e => e.file !== e.name || !!e.changed;

/**
 * Lists what watch wrote to the page file of p.url, or only takes over the page's name. Another page at the same address
 * (the sign-in form before the page behind it) starts a list of its own.
 */
async function addWritten(p) {
  const key = keyOf(p.url);
  const mine = !!page && keyOf(page.url) === key;
  const at = mine ? page : (await chrome.storage.local.get(key))[key] || newPage(p.url);
  if (at.watched && at.watched !== p.name) {
    if (at.elements.some(unsaved)) await host.save([at]);
    at.elements = [];
    at.frames = {};
  }
  at.name = at.watched = p.name;
  const before = at.elements.length;
  for (const f of new Set(p.elements.map(e => e.frame || null))) {
    const raw = p.elements.filter(e => (e.frame || null) === f);
    let name = null;
    if (f) {
      name = Object.keys(at.frames).find(k => at.frames[k] === p.frames[f]) || accUniqueName(f, new Set(Object.keys(at.frames).map(k => k.toLowerCase())));
      at.frames[name] = p.frames[f];
    }
    accAdd(at.elements, raw, name);
    raw.forEach(e => { const o = accSame(at.elements, e, name); if (o && !o.file) o.file = e.file; });   // picked before it was written
  }
  if (mine) {
    show();
    await save();
    if (at.elements.length > before) {
      light(at.elements.slice(before));
      say(p.text);
    }
  } else {
    at.at = Date.now();
    await chrome.storage.local.set({ [key]: at });
    await readKept();
  }
}

/** Shows a kept page, also when another one is in the tab. */
async function openKept(p) {
  if (picking && !isFront(p)) await pick();
  view = 'list';
  filter = 'all';
  opened = null;
  await open(p.url);
  notes([]);
  say(isFront(p) ? '' : "'" + p.name + "' isn't the page in the tab. Pick and Capture add to the page in the tab.");
}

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
  if (tab) windowId = tab.windowId;
  try {
    const [r] = await inPage('about');
    pickingIs(r.result.picking);
    const same = isFront(r.result);
    front = r.result.url;
    if (page && same) return;   // looked at already: what is shown and said still holds
    await open(r.result.url);
    notes([]);
    say(page.elements.length ? '' : 'Pick elements, or capture the whole page.');
  } catch (e) {
    page = null;
    front = null;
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
    front = found.url;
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
  if (!picking) {
    if (front) await open(front);
    toList();
  }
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
  front = m.result.url;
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
  if (m.result.cell && rows.length === 1) {
    clicked = { table: rows[0], cell: m.result.cell };
    showCell();
    if (!n) return { name: '', why: "A cell in '" + rows[0].name + "': see the panel" };
  }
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

function inView(yes) {
  if (!yes) shownAt = null;
  else if (shownAt === null) shownAt = Date.now();
}

/** The icon was clicked: closes a panel that was in view, unless the click let it read a page it couldn't read before. */
async function iconClicked(wasOpen) {
  inView(true);
  if (!wasOpen || !front) {
    await look();
    if (!wasOpen || front) return;
  }
  if (picking) await inPage('pick', [false]).catch(() => {});
  window.close();
}

chrome.runtime.onMessage.addListener((m, sender, answer) => {
  if (m.type === 'acc-access') {
    const wasOpen = shownAt !== null && shownAt < m.at;
    next(() => m.windowId === windowId && iconClicked(wasOpen));   // known once the panel has looked at its tab
  }
  if (!sender.tab || sender.tab.id !== tabId) return;
  if (m.type === 'acc-command') $(m.command).click();   // Alt+Shift+P or C on the page, or p or c in the console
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
  copy: ['M9 9h11v11H9z', 'M5 15H4V4h11v1'],
  save: ['M12 4v11M7 11l5 5 5-5M5 20h14']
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
    li.querySelectorAll('.unsaved').forEach(b => { b.hidden = !unsaved(e); });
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
      if (host && e.file) offerDrop(page.name, e);
    }), toggle);
  const about = make('div', 'about');
  about.append(make('span', '', e.kind));
  const tag = accTag(e);
  if (tag) about.append(make('span', 'tag', tag));
  if (e.frame) about.append(make('span', '', 'in frame ' + e.frame));
  if (Object.keys(e.params).length) about.append(make('span', 'badge quiet', 'One for every row'));
  if (strength === 'weak') about.append(make('span', '', 'Found by its position: breaks when the page changes'));
  if (e.review) about.append(make('span', '', 'Review: ' + e.review));
  if (host) {
    const badge = make('span', 'badge quiet unsaved', 'Not saved');
    badge.hidden = !unsaved(e);
    about.append(badge);
  }
  li.append(top, about);
  if (opened === e) li.append(locatorsOf(e));
  return li;
}

/** An element that is in the project's page file was taken off the list: offers to take it out of the file too. */
function offerDrop(pageName, e) {
  const file = accFileName(pageName) + '.yaml';
  say("'" + e.name + "' is off the list; " + file + ' still has it.');
  $('status').append(button('Remove there too', 'Remove ' + e.file + ' from ' + file, () => next(async () => say(await host.drop(pageName, e.file)))));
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
        if (e.file) e.changed = true;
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

/** 2026-12-24 09:30 */
function timeOf(d) {
  const two = n => String(n).padStart(2, '0');
  return d.getFullYear() + '-' + two(d.getMonth() + 1) + '-' + two(d.getDate()) + ' ' + two(d.getHours()) + ':' + two(d.getMinutes());
}

const pageFile = p => ({ file: accFileName(p.name) + '.yaml', text: accYaml(p, ACC_SETTINGS, timeOf(new Date())) });

function output() {
  if (view !== 'java') return pageFile(page);
  const j = accJava(page, ACC_SETTINGS);
  return { file: j.className + '.java', text: j.text };
}

function download(file, content, type) {
  const a = document.createElement('a');
  a.href = URL.createObjectURL(new Blob([content], { type }));
  a.download = file;
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 10000);
  say('Downloaded ' + file);
}

/** In watch and pick: adds these pages to the project's page files, and says what each file got. */
async function saveToProject(pages) {
  say('Saving…');
  const mine = pages.map(p => (page && keyOf(p.url) === keyOf(page.url) ? page : p));
  const sent = mine.map(p => [...p.elements]);
  const done = await host.save(mine);
  done.forEach((d, i) => sent[i].forEach((e, n) => {   // the names they have in the file
    if (e.pick && e.name !== d.names[n] && mine[i] === page) tellPage(e.pick, d.names[n]);
    e.name = e.file = d.names[n];
    delete e.changed;
  }));
  await chrome.storage.local.set(Object.fromEntries(mine.map(p => [keyOf(p.url), p])));
  await readKept();
  show();
  const n = done.reduce((sum, d) => sum + d.added, 0);
  say(done.length === 1 ? done[0].file + ': ' + done[0].text : n + (n === 1 ? ' element' : ' elements') + ' added to ' + done.length + ' page files');
  notes([...(done.length > 1 ? done.map(d => d.file + ': ' + d.text) : []), ...done.flatMap(d => d.notes)]);
}

/** An app's pages in one zip: pages/*.yaml and java/*.java. */
function downloadAll(pages) {
  if (!pages.length) return;
  const now = new Date();
  const all = accExportPages([...pages].reverse(), ACC_SETTINGS);   // the oldest first: it keeps its name
  const files = all.flatMap(x => [{ name: x.file, text: accYaml(x.page, ACC_SETTINGS, timeOf(now)) }, { name: x.java, text: accJava(x.page, ACC_SETTINGS).text }]);
  download('accelerator-pages-' + new URL(pages[0].url).host.replace(/[^\w.-]+/g, '-') + '-' + timeOf(now).replace(/[ :]/g, '-') + '.zip', accZip(files, now), 'application/zip');
  notes(all.filter(x => x.renamed).map(x => "'" + x.page.name + "' (" + addressOf(x.page) + ') has the same name as another page: that is its name in the zip.'));
}

const addressOf = p => { const u = new URL(p.url); return u.host + u.pathname + (/^#!?\//.test(u.hash) ? u.hash.split('?')[0] : ''); };

/** A kept page's card: its name opens it. */
function pageCard(p) {
  const li = make('li', page && keyOf(page.url) === keyOf(p.url) ? 'shown' : '');
  const top = make('div', 'top');
  const name = button(p.name, 'Open ' + p.name, () => next(() => openKept(p)));
  name.className = 'name';
  top.append(name);
  if (isFront(p)) top.append(make('span', 'badge quiet', 'In the tab'));
  top.append(host ? button('save', 'Save to the project: ' + p.name, () => next(() => saveToProject([p])))
    : button('save', 'Download the page file of ' + p.name, () => { const o = pageFile(p); download(o.file, o.text, 'text/plain'); }),
    button('remove', 'Delete ' + p.name, () => next(() => forget([p]))));
  const about = make('div', 'about');
  const weak = p.elements.filter(e => accStrength(e, 0) === 'weak').length;
  about.append(make('span', '', p.elements.length + (p.elements.length === 1 ? ' element' : ' elements')));
  if (weak) about.append(make('span', 'badge weak', weak + ' weak'));
  if (p.at) about.append(make('span', '', timeOf(new Date(p.at))));
  about.append(make('span', 'tag', addressOf(p)));
  li.append(top, about);
  return li;
}

/** Another app with kept pages: its name shows them. */
function appCard(app) {
  const pages = kept.filter(p => appOf(p) === app);
  const li = make('li');
  const top = make('div', 'top');
  const name = button(appName(app), 'Show the pages of ' + appName(app), () => { other = { app, from: front && new URL(front).origin }; show(); });
  name.className = 'name';
  top.append(name, button('save', 'Download the pages of ' + appName(app), () => downloadAll(pages)),
    button('remove', 'Delete the pages of ' + appName(app), () => next(() => forget(pages))));
  const about = make('div', 'about');
  about.append(make('span', '', pages.length + (pages.length === 1 ? ' page' : ' pages')));
  li.append(top, about);
  return li;
}

/** All pages: those of one app, and below them the other apps. */
function showPages() {
  const pages = appPages();
  const cards = make('ol');
  cards.append(...pages.map(pageCard));
  $('export-all').hidden = !pages.length;
  if (host) {
    $('pages').replaceChildren(cards);
    return;
  }
  const app = shownApp();
  const parts = [];
  if (app) {
    const line = make('div', 'app');
    line.append(make('h2', '', appName(app)));
    if (other && other.app === app) line.append(button('Back', 'Back to the app in the tab', () => { other = null; show(); }));
    parts.push(line, pages.length ? cards : make('p', 'none', 'No pages of this app yet.'));
  }
  const others = [...new Set(kept.map(appOf))].filter(a => a !== app);
  if (others.length) {
    const list = make('ol');
    list.append(...others.map(appCard));
    const box = make('details');
    box.open = !app || othersOpen;   // nothing else to show when the page in the tab can't be read
    box.addEventListener('toggle', () => { if (app) othersOpen = box.open; });
    box.append(make('summary', '', (app ? 'Other apps (' : 'Apps (') + others.length + ')'), list);
    parts.push(box);
  }
  $('pages').replaceChildren(...parts);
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
  if (view === 'pages' ? !kept.length : !any) {
    view = 'list';
    filter = 'all';
  }
  const pages = view === 'pages';
  showViews();
  ['as-yaml', 'as-java'].forEach(id => { $(id).hidden = !any; });
  $('page-name').hidden = !any || pages;
  $('content').hidden = !any && !pages;
  $('export').hidden = !any || pages;
  ['pages', 'export-all'].forEach(id => { $(id).hidden = !pages; });
  ['list', 'yaml', 'java', 'pages'].forEach(v => $('as-' + v).setAttribute('aria-pressed', String(view === v)));
  if (!any || pages) {
    rowOf = new Map();
    $('elements').replaceChildren();
    ['list', 'output'].forEach(id => { $(id).hidden = true; });
    if (pages) showPages();
    else $('pages').replaceChildren();
    return;
  }
  $('page-name').value = page.name;
  $('page-name').readOnly = !!page.watched;
  $('page-name').title = page.watched ? 'The page file ' + accFileName(page.name) + '.yaml, which watch writes' : 'Page name';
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
  if (page) next(() => forget([page]));
});
$('page-name').addEventListener('change', () => { page.name = $('page-name').value.trim() || page.name; $('page-name').value = page.name; if (view !== 'list') show(); save(); });
['list', 'yaml', 'java', 'pages'].forEach(v => $('as-' + v).addEventListener('click', () => { view = v; other = null; show(); }));
$('copy').addEventListener('click', () => copyText(output().text, view === 'java' ? 'Java' : 'Page file'));
$('download').addEventListener('click', () => {
  if (host) { next(() => saveToProject([page])); return; }
  const o = output();
  download(o.file, o.text, 'text/plain');
});
$('download-all').addEventListener('click', () => next(() => (host ? saveToProject(kept) : downloadAll(appPages()))));
if (host) {
  host.wrote = p => next(() => addWritten(p));
  host.early.forEach(host.wrote);
  $('download').textContent = 'Save to project';
  $('download-all').textContent = 'Save all to project';
  $('download-all').title = 'Add the elements of every page to the page files of the project';
  ['download', 'download-all'].forEach(id => $(id).classList.add('main'));
}
$('clear-all').addEventListener('click', () => next(() => forget(appPages())));
chrome.tabs.onActivated.addListener(() => next(look));
// both are needed: only the second tells that another tab's panel is in front, only the first is there at once
const panels = chrome.sidePanel || {};   // onOpened: Chrome 141, onClosed: 142
if (panels.onOpened) panels.onOpened.addListener(i => { if (i.windowId === windowId) inView(true); });
if (panels.onClosed) panels.onClosed.addListener(i => { if (i.windowId === windowId) inView(false); });
document.addEventListener('visibilitychange', () => inView(document.visibilityState === 'visible'));
chrome.tabs.onUpdated.addListener((id, change) => { if (id === tabId && change.status === 'complete') next(look); });
next(readKept);
next(look);
