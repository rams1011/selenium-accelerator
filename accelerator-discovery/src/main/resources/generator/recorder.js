// Recorder: installed in every page while recording. Turns clicks, typing and selections into events with the
// element's name and locators (the same naming and ranking as the page scanner). With WebDriver BiDi each event
// goes straight to Java over a channel (__accSend); without it events are kept in sessionStorage, so the ones fired
// just before a navigation survive it, and the Java side drains them.
(function () {
  if (window.__accRec) { return; }
  window.__accRec = true;
  var KEY = '__acc_rec';

  function describe(target) {
    /*SCAN*/
    var kind = kindOf(target);
    var chosen = pick(candidates(target, kind));
    return { name: baseName(target, kind), kind: kind, locators: chosen.map(function (c) { return c.locator; }),
             quality: chosen.length ? chosen[0].quality : 'weak' };
  }
  function queue() { try { return JSON.parse(sessionStorage.getItem(KEY) || '[]'); } catch (e) { return []; } }
  function push(action, el, value) {
    var d;
    try { d = describe(el); } catch (e) { return; }
    if (!d.locators.length) { return; }
    var ev = { action: action, name: d.name, kind: d.kind, locators: d.locators, quality: d.quality,
               value: value == null ? null : String(value), path: location.pathname, url: location.href, time: Date.now() };
    if (typeof __accSend === 'function') { __accSend(JSON.stringify(ev)); return; }
    var q = queue();
    q.push(ev);
    try { sessionStorage.setItem(KEY, JSON.stringify(q)); } catch (e) { }
  }
  window.__accRecDrain = function () { var q = queue(); sessionStorage.setItem(KEY, '[]'); return q; };

  var TEXT = /^(text|email|password|search|tel|url|number|date|datetime-local|month|week|time|)$/;
  function isTextInput(el) {
    return (el.tagName === 'INPUT' && TEXT.test((el.getAttribute('type') || '').toLowerCase())) || el.tagName === 'TEXTAREA'
      || el.isContentEditable;
  }

  document.addEventListener('click', function (e) {
    var el = e.target.closest('button, a, input, select, textarea, summary, [role=button], [role=link], [role=tab], '
      + '[role=menuitem], [role=option], [role=checkbox], [role=radio], [role=switch], label') || e.target;
    if (el.tagName === 'LABEL' || el.tagName === 'SELECT' || el.tagName === 'OPTION' || isTextInput(el)) { return; }
    var type = (el.getAttribute('type') || '').toLowerCase();
    if (el.tagName === 'INPUT' && (type === 'checkbox' || type === 'radio')) {
      push(el.checked ? 'check' : 'uncheck', el);
    } else if (el.getAttribute('role') === 'checkbox' || el.getAttribute('role') === 'switch') {
      push(el.getAttribute('aria-checked') === 'true' ? 'uncheck' : 'check', el);   // state flips after this click
    } else {
      push('click', el);
    }
  }, true);

  document.addEventListener('change', function (e) {
    var el = e.target;
    if (el.tagName === 'SELECT') {
      var o = el.options[el.selectedIndex];
      push('select', el, o ? o.text.trim() : '');
    } else if (el.tagName === 'INPUT' && (el.type === 'file')) {
      push('upload', el, el.files.length ? el.files[0].name : '');
    } else if (isTextInput(el)) {
      push(el.type === 'password' ? 'secret' : 'type', el, el.type === 'password' ? '' : el.value);
    }
  }, true);
})();
