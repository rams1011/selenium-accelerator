// Can the element take an action right now? Run by Actionability with executeAsyncScript:
//   arguments[0] the element, arguments[1] the checks wanted ("visible stable inView receivesEvents enabled editable"),
//   arguments[last] the callback. Answers {ok: true} or {ok: false, reason, detail}.
// The checks are the ones Playwright makes before an action; "stable" compares the element's box in two animation
// frames, so it costs about two frames.
(function (el, wanted, done) {
  const want = new Set(String(wanted || '').split(/\s+/).filter(Boolean));
  const fail = (reason, detail) => done({ ok: false, reason, detail: detail || '' });
  if (!el || !el.isConnected) return fail('detached');

  const describe = n => {
    if (!n || !n.tagName) return String(n);
    let s = n.tagName.toLowerCase();
    if (n.id) s += '#' + n.id;
    const cls = [...n.classList].slice(0, 3);
    if (cls.length) s += '.' + cls.join('.');
    return '<' + s + '>';
  };

  // As Playwright: a non-empty box and not visibility:hidden (opacity 0 counts as visible: custom checkboxes)
  const visible = () => {
    const r = el.getBoundingClientRect();
    if ((r.width <= 0 || r.height <= 0) && getComputedStyle(el).display !== 'contents') return false;
    const v = getComputedStyle(el).visibility;
    return v !== 'hidden' && v !== 'collapse';
  };

  if ((want.has('visible') || want.has('stable') || want.has('receivesEvents')) && !visible()) return fail('hidden');

  if (want.has('enabled') || want.has('editable')) {
    const disabled = el.disabled === true || el.getAttribute('aria-disabled') === 'true'
      || !!(el.closest && el.closest('fieldset[disabled]') && !el.closest('legend'));
    if (disabled) return fail('disabled');
  }
  if (want.has('editable')) {
    const tag = el.tagName.toLowerCase();
    const textInput = tag === 'textarea' || (tag === 'input' && !/^(button|submit|reset|checkbox|radio|file|image|hidden|range|color)$/i
      .test(el.type || '')) || el.isContentEditable;
    if (!textInput && tag !== 'select') return fail('not editable', 'a ' + describe(el) + ' takes no typing');
    if (el.readOnly === true || el.getAttribute('aria-readonly') === 'true') return fail('read-only');
  }

  // the centre, where the click lands, must be in the window
  const inView = () => {
    const r = el.getBoundingClientRect();
    const x = r.left + r.width / 2, y = r.top + r.height / 2;
    return x >= 0 && y >= 0 && x < innerWidth && y < innerHeight;
  };
  if ((want.has('inView') || want.has('receivesEvents')) && !inView()) {
    el.scrollIntoView({ block: 'center', inline: 'center' });
  }

  const hitCheck = () => {
    if (!want.has('receivesEvents')) return null;
    const r = el.getBoundingClientRect();
    const x = r.left + r.width / 2, y = r.top + r.height / 2;
    let hit = document.elementFromPoint(x, y);
    // look into open shadow roots, to the innermost element at the point
    while (hit && hit.shadowRoot) {
      const inner = hit.shadowRoot.elementFromPoint(x, y);
      if (!inner || inner === hit) break;
      hit = inner;
    }
    if (!hit) return 'covered by nothing reachable (outside the window?)';
    // the element itself, something inside it, or (for a label's control) its label
    const contains = (a, b) => { for (let n = b; n; n = n.parentElement || (n.getRootNode() && n.getRootNode().host)) if (n === a) return true; return false; };
    if (contains(el, hit)) return null;
    if (el.labels && [...el.labels].some(l => contains(l, hit))) return null;
    return 'covered by ' + describe(hit);
  };

  if (!want.has('stable')) {
    const covered = hitCheck();
    return covered ? fail('covered', covered) : done({ ok: true });
  }
  const box = () => { const r = el.getBoundingClientRect(); return [r.left, r.top, r.width, r.height].map(v => Math.round(v * 10) / 10).join(','); };
  const first = box();
  // two animation frames later; a page in a background tab runs no frames, so at most 100 ms
  let answered = false;
  const after = () => {
    if (answered) return;
    answered = true;
    if (!el.isConnected) return fail('detached');
    if (box() !== first) return fail('moving');
    const covered = hitCheck();
    return covered ? fail('covered', covered) : done({ ok: true });
  };
  requestAnimationFrame(() => requestAnimationFrame(after));
  setTimeout(after, 100);
})(arguments[0], arguments[1], arguments[arguments.length - 1]);
