// What identifies an element besides its locator: attributes, text, label, surroundings and position.
// arguments[0] = the element. Values of fields are never recorded (they may be personal data or secrets).
var el = arguments[0];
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
