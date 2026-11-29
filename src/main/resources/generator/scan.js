/*
 * Page scanner used by PageGenerator. Runs inside the browser via executeScript.
 * arguments[0] = { scope: css|null, include: [...], max: number }
 * Returns { elements: [ { name, kind, locators: [..], quality } ], title } or { error }.
 *
 * Every locator is checked to match exactly this element (or a node inside it) before it is returned,
 * and locators are ranked from most to least stable:
 *   test ids > stable id > name > label-linked > aria-label > visible text > placeholder
 *   > scoped attribute css > text-anchored xpath > positional css path (flagged "weak").
 */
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
  selectors.push('table', '[role=grid]');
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

function shorten(s, n) {
  if (s.length <= n) return s;
  const cut = s.slice(0, n);
  const sp = cut.lastIndexOf(' ');
  return (sp > 10 ? cut.slice(0, sp) : cut).trim();
}

function stableId(id) {
  return !!id && id.length <= 40
    && !/\d{3,}|^[0-9a-f]{8}-|[:\s]|^(ember|ext-|ng-|react|mui-|rc_|j_id|gwt-|headlessui|radix|yui_)/i.test(id);
}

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
  if (tag === 'table' || role === 'grid') return 'table';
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
  return Array.from(el.classList).some(c => stableClass(c) && MESSAGE_WORDS.test(humanize(c)));
}

function stableClass(c) {
  return /^[a-z][a-z0-9_-]{2,30}$/i.test(c) && !/\d{3,}/.test(c)
    && !/^(css|sc|jss|emotion|styled|makeStyles|tw|ng-|is-|has-)/i.test(c)
    && !/^(active|selected|open|show|hidden|visible|disabled|focus|hover|fade|in|out)$/i.test(c);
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
  if (by) {
    const t = by.split(/\s+/).map(id => document.getElementById(id)).filter(Boolean).map(e => e.textContent).join(' ');
    if (clean(t)) return clean(t);
  }
  if (el.labels && el.labels.length) {
    const t = Array.from(el.labels).map(l => l.textContent).join(' ');
    if (clean(t)) return clean(t);
  }
  return '';
}

function baseName(el, kind) {
  const attr = a => clean(el.getAttribute(a));
  const fromIdOrName = () => humanize(attr('name')) || (stableId(el.id) ? humanize(el.id) : '');
  let name = '';
  switch (kind) {
    case 'button': case 'link': case 'tab': {
      const img = el.querySelector('img[alt]');
      name = labelText(el) || clean(el.innerText) || attr('value') || attr('title') || (img ? clean(img.alt) : '') || fromIdOrName();
      break;
    }
    case 'table': {
      const caption = el.querySelector('caption');
      name = (caption ? clean(caption.textContent) : '') || labelText(el) || fromIdOrName();
      break;
    }
    case 'heading':
      name = clean(el.innerText);
      break;
    case 'message': {
      const cls = Array.from(el.classList).find(c => stableClass(c) && MESSAGE_WORDS.test(humanize(c)));
      name = labelText(el) || (stableId(el.id) ? humanize(el.id) : '') || humanize(cls || '');
      break;
    }
    default:
      name = labelText(el) || attr('placeholder') || attr('title') || adjacentText(el) || fromIdOrName();
  }
  if (!name) name = kind === 'field' ? (el.getAttribute('type') || el.tagName.toLowerCase()) : '';
  name = cap(shorten(name, 40));
  const suffix = kind === 'field' ? '' : kind;
  if (suffix && !name.toLowerCase().includes(suffix.split(' ')[0])) {
    name = name ? name + ' ' + suffix : cap(suffix);
  }
  return name || cap(kind);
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
  const sig = n => n.tagName + '.' + Array.from(n.classList).filter(c => !/^(active|selected|on|is-)/.test(c)).sort().join('.');
  const mine = sig(el);
  let alike = Array.from(par.children).filter(c => sig(c) === mine);
  // the same card class elsewhere on the page counts too (kanban columns with one card each)
  const classes = Array.from(el.classList).filter(stableClass);
  if (alike.length < 3 && classes.length) {
    alike = Array.from(q(el.tagName.toLowerCase() + classes.map(c => '.' + CSS.escape(c)).join(''))).filter(c => sig(c) === mine);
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
    if (n !== el && !mountPoint && stableId(n.id) && uniqueCss('#' + CSS.escape(n.id), n)) {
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
      const same = Array.from(par.children).filter(c => c.tagName === n.tagName);
      if (same.length > 1) p += ':nth-of-type(' + (same.indexOf(n) + 1) + ')';
    }
    parts.unshift(p);
    n = par;
  }
  return (anchored ? '' : 'body > ') + parts.join(' > ');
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
  if (stableId(el.id) && uniqueCss('[id="' + el.id.replace(/"/g, '\\"') + '"]', el)) {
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
  if (el.labels && el.labels.length && el.labels[0].htmlFor) {
    const t = normText(el.labels[0]);
    const xp = '//*[@id=//label[normalize-space()=' + xlit(t) + ']/@for]';
    if (t && uniqueXpath(xp, el)) add('label', 'xpath=' + xp, 'good');
  }
  const aria = el.getAttribute('aria-label');
  if (aria && uniqueCss(attrCss(tag, 'aria-label', aria), el)) add('aria', 'css=' + attrCss(tag, 'aria-label', aria), 'good');

  if (['button', 'link', 'tab', 'heading'].includes(kind)) {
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
        }
      }
    }
  }
  const ph = el.getAttribute('placeholder');
  if (ph && uniqueCss(attrCss(tag, 'placeholder', ph), el)) add('placeholder', 'css=' + attrCss(tag, 'placeholder', ph), 'good');

  // scoped attribute css, e.g. #login button[type='submit'] or a[href='/logout']
  if (tag === 'a') {
    const href = el.getAttribute('href');
    if (href && href.length <= 80 && !/^(javascript:|#$)/i.test(href) && !/[0-9a-f]{8}-[0-9a-f]{4}-/i.test(href)) {
      if (uniqueCss(attrCss('a', 'href', href), el)) {
        add('href', 'css=' + attrCss('a', 'href', href), 'ok');
      } else {
        const scope = landmark(el);
        if (scope && uniqueCss(scope.css + ' ' + attrCss('a', 'href', href), el)) {
          add('href', 'css=' + scope.css + ' ' + attrCss('a', 'href', href), 'ok');
        }
      }
    }
  }
  const type = el.getAttribute('type');
  if (type) {
    let css = attrCss(tag, 'type', type);
    const form = el.closest('form');
    const scope = form && stableId(form.id) ? '#' + CSS.escape(form.id) + ' '
      : form && form.getAttribute('name') ? attrCss('form', 'name', form.getAttribute('name')) + ' ' : '';
    if (uniqueCss(scope + css, el)) add('css', 'css=' + scope + css, 'ok');
    else if (el.value && ['submit', 'button', 'reset'].includes(type) && uniqueCss(scope + css + attrCss('', 'value', el.value), el)) {
      add('css', 'css=' + scope + css + attrCss('', 'value', el.value), 'ok');
    }
  }

  // text-anchored xpath for fields without a usable label (wrapping label, or loose text next to it)
  const wrap = el.closest('label');
  if (wrap) {
    const t = normText(wrap);
    const xp = '//label[normalize-space()=' + xlit(t) + ']//' + tag;
    if (t && uniqueXpath(xp, el)) add('label-text', 'xpath=' + xp, 'ok');
  }
  const adj = adjacentText(el);
  if (adj && kind !== 'button' && kind !== 'link') {
    const xp = '//' + tag + '[following-sibling::text()[1][normalize-space()=' + xlit(adj) + ']]';
    if (uniqueXpath(xp, el)) add('adjacent-text', 'xpath=' + xp, 'ok');
  }

  for (const c of Array.from(el.classList).filter(stableClass)) {
    const css = tag + '.' + CSS.escape(c);
    if (uniqueCss(css, el)) {
      add('class', 'css=' + css, 'ok');
      break;
    }
  }
  const role = el.getAttribute('role');
  if (role && uniqueCss(attrCss(tag, 'role', role), el)) add('role', 'css=' + attrCss(tag, 'role', role), 'ok');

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

// ------------------------------------------------------------------ scan
// [id]/[class] were only added to find message areas: drop everything else they matched
const interesting = new Set(selectors.filter(s => s !== '[id]' && s !== '[class]'));
const all = Array.from(root.querySelectorAll(selectors.join(',')))
  .filter(e => isMessage(e) || Array.from(interesting).some(s => e.matches(s)));
const tables = all.filter(e => kindOf(e) === 'table');
const clickables = all.filter(e => ['button', 'link'].includes(kindOf(e)));
const messages = all.filter(e => kindOf(e) === 'message');
const elements = [];
for (const el of all) {
  if (elements.length >= max) break;
  const kind = kindOf(el);
  if (kind === 'message' && !include.has('messages')) continue;
  // rows inside data tables repeat; they are handled by the table steps, not as single elements
  if (kind !== 'table' && tables.some(t => t !== el && t.contains(el))) continue;
  // e.g. <a role=button><span role=button>..</span></a>: keep only the outer one
  if (clickables.some(c => c !== el && c.contains(el) && ['button', 'link'].includes(kind))) continue;
  // nested message areas (div.alert > p.alert-text): keep the outer one
  if (kind === 'message' && messages.some(m => m !== el && m.contains(el))) continue;
  // repeated cards / rows are data; target them with a ${placeholder} locator instead
  if (['button', 'link', 'heading', 'message'].includes(kind) && isRepeatedItem(el)) continue;
  const labelled = el.labels && el.labels.length && Array.from(el.labels).some(isVisible);
  // message areas are kept even while hidden or empty: they fill in after an action
  if (kind !== 'message' && !isVisible(el) && !(['checkbox', 'radio', 'file input'].includes(kind) && labelled)) continue;
  const chosen = pick(candidates(el, kind));
  if (!chosen.length) continue;
  elements.push({
    name: baseName(el, kind),
    kind,
    locators: chosen.map(c => c.locator),
    strategies: chosen.map(c => c.strategy),
    quality: chosen[0].quality
  });
}
return { title: document.title, url: location.href, elements };
