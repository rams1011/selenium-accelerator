// How an element is described: put before fingerprint.js, which stores the description, and heal.js, which compares
// candidates with it. Both must read an element the same way.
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
