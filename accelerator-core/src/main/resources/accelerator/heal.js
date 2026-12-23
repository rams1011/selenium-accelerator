// Finds the element that best matches a stored fingerprint, and a locator for it.
// arguments[0] = fingerprint (see fingerprint.js); arguments[1] = what this project's heals taught (healing-history.json):
// a multiplier per part, e.g. {id: 0.4, text: 1.8}. Returns {element, score, second, locator, why, compared} or null.
var fp = arguments[0];
var LEARNED = arguments[1] || {};
var A = fp.attrs || {};

function norm(s) { return String(s || '').toLowerCase().replace(/\s+/g, ' ').trim(); }
function bigrams(s) { var out = {}; for (var i = 0; i < s.length - 1; i++) { var b = s.substr(i, 2); out[b] = (out[b] || 0) + 1; } return out; }
function sim(a, b) {                                   // Dice coefficient on character pairs, 0..1
  a = norm(a); b = norm(b);
  if (!a && !b) { return 1; }
  if (!a || !b) { return 0; }
  if (a === b) { return 1; }
  if (a.length < 2 || b.length < 2) { return 0; }
  var x = bigrams(a), y = bigrams(b), both = 0, n = 0, k;
  for (k in x) { n += x[k]; if (y[k]) { both += Math.min(x[k], y[k]); } }
  for (k in y) { n += y[k]; }
  return 2 * both / n;
}
function jaccard(a, b) {
  if (!a.length && !b.length) { return 1; }
  var s = {}, inter = 0, union = {}, i;
  for (i = 0; i < a.length; i++) { s[a[i]] = 1; union[a[i]] = 1; }
  for (i = 0; i < b.length; i++) { if (s[b[i]]) { inter++; } union[b[i]] = 1; }
  return inter / Object.keys(union).length;
}
function visible(e) { var r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0 && getComputedStyle(e).visibility !== 'hidden'; }
// The text a person sees. innerText leaves out <script> and <style>, but only while the element is rendered; for a
// hidden one (a closed menu) it gives the raw text, scripts included, so that is read from the text nodes instead.
function shown(e) {
  if (e.getClientRects().length) { return e.innerText || ''; }
  var out = [], w = document.createTreeWalker(e, NodeFilter.SHOW_TEXT, null), n;
  while ((n = w.nextNode())) {
    if (!(n.parentElement && n.parentElement.closest('script, style, noscript, template'))) { out.push(n.nodeValue); }
  }
  return out.join(' ');
}
function text(e) { return norm(shown(e)).slice(0, 120); }
function labelOf(e) {
  try { if (e.id) { var l = document.querySelector('label[for="' + CSS.escape(e.id) + '"]'); if (l) { return text(l); } } } catch (x) { }
  var wrap = e.closest && e.closest('label'); if (wrap) { return text(wrap); }
  var by = e.getAttribute('aria-labelledby');
  if (by) { var t = document.getElementById(by.split(' ')[0]); if (t) { return text(t); } }
  return '';
}
function near(e) {
  var p = e.parentElement;
  for (var i = 0; i < 3 && p; i++, p = p.parentElement) { var t = text(p); if (t && t.length <= 200) { return t; } }
  return '';
}

// Candidates: same tag, plus elements with the same role (a <div role=button> that became a <button>).
var set = Array.prototype.slice.call(document.getElementsByTagName(fp.tag));
if (A.role) { set = set.concat(Array.prototype.slice.call(document.querySelectorAll('[role="' + A.role + '"]'))); }
if (fp.tag === 'button' || A.role === 'button') {
  set = set.concat(Array.prototype.slice.call(document.querySelectorAll('input[type=submit],input[type=button],a[role=button]')));
}
set = set.filter(function (e, i) { return set.indexOf(e) === i && visible(e); });

var TEST_IDS = ['data-testid', 'data-test', 'data-test-id', 'data-qa', 'data-cy'];
// An identifier that no element has any more is usually what broke the locator: it only counts by similarity,
// with a low weight, instead of pulling every candidate down.
function stillExists(attr) {
  for (var i = 0; i < set.length; i++) { if (set[i].getAttribute(attr) === A[attr]) { return true; } }
  return false;
}
var W = {};
TEST_IDS.concat(['id', 'name']).forEach(function (a) {
  if (A[a]) { W[a] = stillExists(a) ? (a === 'name' ? 2 : 3) : 1; }
});
function score(e) {
  var got = 0, total = 0, why = [], compared = [];
  function add(weight, value, label) {
    weight = weight * (LEARNED[label] || 1);
    total += weight; got += weight * value; compared.push(label);
    if (value >= 0.8) { why.push(label); }
  }
  // What the user sees and what identifies the element weigh most.
  TEST_IDS.forEach(function (t) { if (A[t]) { add(W[t], e.getAttribute(t) === A[t] ? 1 : sim(e.getAttribute(t), A[t]) * 0.6, t); } });
  if (A.id) { add(W.id, e.id === A.id ? 1 : sim(e.id, A.id) * 0.7, 'id'); }
  if (A.name) { add(W.name, e.getAttribute('name') === A.name ? 1 : sim(e.getAttribute('name'), A.name) * 0.7, 'name'); }
  if (A['aria-label']) { add(2, sim(e.getAttribute('aria-label'), A['aria-label']), 'aria-label'); }
  if (fp.text) { add(3, sim(text(e), fp.text), 'text'); }
  if (fp.label) { add(2.5, sim(labelOf(e), fp.label), 'label'); }
  if (A.placeholder) { add(1.5, sim(e.getAttribute('placeholder'), A.placeholder), 'placeholder'); }
  if (A.href) { add(1.5, sim(e.getAttribute('href'), A.href), 'href'); }
  if (A.title) { add(1, sim(e.getAttribute('title'), A.title), 'title'); }
  if (A.alt) { add(1, sim(e.getAttribute('alt'), A.alt), 'alt'); }
  if (A.value) { add(1.5, sim(e.value, A.value), 'value'); }
  if (fp.classes && fp.classes.length) { add(1, jaccard(Array.prototype.slice.call(e.classList), fp.classes), 'classes'); }
  // Context that neighbours share: weak, so a look-alike sibling can't win on it.
  if (A.type) { add(0.5, (e.getAttribute('type') || '').toLowerCase() === A.type.toLowerCase() ? 1 : 0, 'type'); }
  if (fp.near) { add(0.5, sim(near(e), fp.near), 'surroundings'); }
  var r = e.getBoundingClientRect();
  var dx = r.left + window.scrollX - fp.x, dy = r.top + window.scrollY - fp.y;
  add(0.5, Math.max(0, 1 - Math.sqrt(dx * dx + dy * dy) / 600), 'position');
  add(0.25, e.tagName.toLowerCase() === fp.tag ? 1 : 0, 'tag');
  return { score: total ? got / total : 0, why: why, compared: compared };
}

var best = null, second = 0;
set.forEach(function (e) {
  var s = score(e);
  if (!best || s.score > best.score) { second = best ? best.score : second; best = { element: e, score: s.score, why: s.why, compared: s.compared }; }
  else if (s.score > second) { second = s.score; }
});
if (!best) { return null; }

// A locator for the new element, most stable first, unique on the page.
function q(v) { return '"' + String(v).replace(/\\/g, '\\\\').replace(/"/g, '\\"') + '"'; }
function unique(css) { try { return document.querySelectorAll(css).length === 1; } catch (x) { return false; } }
function generated(v) { return /\d{4,}|[0-9a-f]{8,}|^(ember|react|mui|css|ng|jsx)-?\w*\d/i.test(v); }
var e = best.element, tag = e.tagName.toLowerCase(), loc = null, i;
for (i = 0; i < TEST_IDS.length && !loc; i++) {
  var tv = e.getAttribute(TEST_IDS[i]);
  if (tv && unique('[' + TEST_IDS[i] + '=' + q(tv) + ']')) { loc = 'css=[' + TEST_IDS[i] + '=' + q(tv) + ']'; }
}
if (!loc && e.id && !generated(e.id) && unique('#' + CSS.escape(e.id))) { loc = 'id=' + e.id; }
if (!loc && e.getAttribute('name') && unique(tag + '[name=' + q(e.getAttribute('name')) + ']')) { loc = 'name=' + e.getAttribute('name'); }
if (!loc && e.getAttribute('aria-label') && unique(tag + '[aria-label=' + q(e.getAttribute('aria-label')) + ']')) {
  loc = 'css=' + tag + '[aria-label=' + q(e.getAttribute('aria-label')) + ']';
}
if (!loc && e.getAttribute('placeholder') && unique(tag + '[placeholder=' + q(e.getAttribute('placeholder')) + ']')) {
  loc = 'css=' + tag + '[placeholder=' + q(e.getAttribute('placeholder')) + ']';
}
var t = norm(shown(e));
if (!loc && t && t.length <= 40 && ['input', 'select', 'textarea'].indexOf(tag) < 0) { loc = 'text=' + shown(e).trim().replace(/\s+/g, ' '); }
if (!loc) {                                            // structural path as a last resort
  var parts = [], n = e;
  while (n && n.nodeType === 1 && n !== document.body && parts.length < 6) {
    if (n.id && !generated(n.id)) { parts.unshift('#' + CSS.escape(n.id)); break; }
    var same = Array.prototype.filter.call(n.parentElement ? n.parentElement.children : [], function (c) { return c.tagName === n.tagName; });
    parts.unshift(n.tagName.toLowerCase() + (same.length > 1 ? ':nth-of-type(' + (same.indexOf(n) + 1) + ')' : ''));
    n = n.parentElement;
  }
  loc = 'css=' + parts.join(' > ');
}
return { element: e, score: Math.round(best.score * 100) / 100, second: Math.round(second * 100) / 100, locator: loc, why: best.why.join(', '), compared: best.compared };
