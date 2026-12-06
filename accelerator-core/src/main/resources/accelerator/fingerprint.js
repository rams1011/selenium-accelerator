// What identifies an element besides its locator: attributes, text, label, surroundings and position.
// arguments[0] = the element. Values of fields are never recorded (they may be personal data or secrets).
var el = arguments[0];
function clean(s, max) { return String(s || '').replace(/\s+/g, ' ').trim().slice(0, max || 120); }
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
function text(e) { return clean(shown(e)); }
function labelOf(e) {
  try {
    if (e.id) { var l = document.querySelector('label[for="' + CSS.escape(e.id) + '"]'); if (l) { return text(l); } }
  } catch (x) { }
  var wrap = e.closest && e.closest('label'); if (wrap) { return text(wrap); }
  var by = e.getAttribute('aria-labelledby');
  if (by) { var t = document.getElementById(by.split(' ')[0]); if (t) { return text(t); } }
  return '';
}
function near(e) {
  var p = e.parentElement;
  for (var i = 0; i < 3 && p; i++, p = p.parentElement) {
    var t = text(p);
    if (t && t.length <= 200) { return t; }
  }
  return '';
}
var attrs = {};
['id', 'name', 'type', 'role', 'placeholder', 'aria-label', 'title', 'alt', 'href', 'for',
 'data-testid', 'data-test', 'data-test-id', 'data-qa', 'data-cy'].forEach(function (a) {
  var v = el.getAttribute(a);
  if (v) { attrs[a] = clean(v, 200); }
});
var type = (el.getAttribute('type') || '').toLowerCase();
if (['submit', 'button', 'reset'].indexOf(type) >= 0 && el.value) { attrs.value = clean(el.value, 80); }
var r = el.getBoundingClientRect();
var parent = el.parentElement;
return {
  tag: el.tagName.toLowerCase(),
  attrs: attrs,
  classes: Array.prototype.slice.call(el.classList, 0, 20),
  text: ['input', 'select', 'textarea'].indexOf(el.tagName.toLowerCase()) >= 0 ? '' : text(el),
  label: labelOf(el),
  near: clean(near(el), 200),
  x: Math.round(r.left + window.scrollX), y: Math.round(r.top + window.scrollY),
  w: Math.round(r.width), h: Math.round(r.height),
  parent: parent ? parent.tagName.toLowerCase() + (parent.id ? '#' + parent.id : '') : '',
  index: parent ? Array.prototype.indexOf.call(parent.children, el) : 0
};
