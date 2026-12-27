// --watch: tells the generator what the person did (the click that opened a page, the user name typed in a sign-in form)
// and shows on the page what the generator is doing. Picking and capturing are the panel's (PickPanel). With WebDriver
// BiDi a message goes straight to the generator over a channel (__accSend); clicks and the user name are kept in
// sessionStorage too, for the generator to collect. What it shows is in a closed shadow root: the scanner never sees it.
(() => {
  if (window.__accWatch || window !== window.top) return;   // the top page only, not its frames
  window.__accWatch = true;
  // the panel's own page, in the side of the window or in a window of its own, is none of the application's
  if (location.protocol === 'chrome-extension:' || /^\/[0-9a-f]{32}\/(panel|start)\.html$/.test(location.pathname)) return;
  // While the generator scans or captures, the page takes no clicks or typing: a change in the middle of a scan
  // would mix two states in one page file. Set by __accWatchStatus (busy); lifted after 30 s whatever happens.
  let blocked = false;
  let liftTimer;
  const swallow = e => { if (blocked) { e.preventDefault(); e.stopImmediatePropagation(); } };
  ['keydown', 'keypress', 'keyup', 'beforeinput', 'paste', 'drop'].forEach(t => window.addEventListener(t, swallow, true));

  /** The person is picking elements (page.js): those clicks aren't the application's. */
  const picking = () => {
    const picker = globalThis.__accPage && globalThis.__accPage.picker();
    return !!picker && picker.on();
  };

  // The page scanner's naming and locator helpers, made once on first use (the page has a body by then)
  let helpers;
  const S = () => {
    if (!helpers || !helpers.kindOf) {
      helpers = (() => {
        /*SCAN*/
        return { kindOf, candidates, pick, baseName, findRows, slotElement, paramOf };
      })();
    }
    return helpers;
  };

  // The element you click, named as the page files name it, so a click that opens another page becomes a step of a
  // navigation test ('flows'). Only clicks: nothing typed is read here. With BiDi it goes straight to the
  // generator; it is also kept in sessionStorage, so the click that loads the next page survives that load.
  function describe(target) {
    const s = S();
    const kind = s.kindOf(target);
    // in a row: the row's element ("Edit row button") and the values that say which row it was
    const at = s.findRows(document.body).at(target);
    const row = at && (at.c.table || !s.paramOf(target, kind))
      ? s.slotElement(at, at.slot.members.find(m => m.el === target).row) : null;
    if (row) return { name: row.name, kind: kind, locators: row.locators, values: row.params };
    const chosen = s.pick(s.candidates(target, kind));
    return { name: s.baseName(target, kind), kind: kind, locators: chosen.map(c => c.locator) };
  }
  const CLICK_KEY = '__acc_watch_click';
  window.__accWatchClick = () => {
    try { const v = sessionStorage.getItem(CLICK_KEY); sessionStorage.removeItem(CLICK_KEY); return v; } catch (x) { return null; }
  };
  document.addEventListener('click', e => {
    if (blocked || picking() || !(e.target instanceof Element)) return;
    const el = e.target.closest('a, button, summary, [role=button], [role=link], [role=tab], [role=menuitem], '
      + '[role=option], [role=treeitem]');
    if (!el) return;
    let d;
    try { d = describe(el); } catch (x) { return; }
    if (!d.locators.length) return;
    const click = JSON.stringify({ name: d.name, kind: d.kind, locators: d.locators, values: d.values || {}, url: location.href, time: Date.now() });
    try { sessionStorage.setItem(CLICK_KEY, click); } catch (x) { }
    if (typeof __accSend === 'function') __accSend('click:' + click);
  }, true);

  // The sign-in form shown now: its user name field, password field and button, and whether it has another field.
  const shown = e => { const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0 && getComputedStyle(e).visibility !== 'hidden'; };
  const signIn = window.__accWatchSignIn = () => {
    const passwords = [...document.querySelectorAll('input[type=password]')].filter(shown);
    if (passwords.length !== 1) return null;
    const password = passwords[0], box = password.form || document;
    const texts = [...box.querySelectorAll('input')].filter(e => /^(text|email|tel|number|search|url)$/.test(e.type) && shown(e));
    if (texts.length > 2) return null;
    const user = texts.find(e => /\busername\b/.test(e.autocomplete))
      || texts.filter(e => e.compareDocumentPosition(password) & Node.DOCUMENT_POSITION_FOLLOWING).pop() || null;
    const says = e => (e.innerText || e.value || e.getAttribute('aria-label') || '').trim();
    const sends = [...box.querySelectorAll('button, input[type=submit], input[type=image], [role=button]')].filter(shown);
    const real = sends.filter(e => password.form && e.type === 'submit' || e.type === 'image');
    const named = e => /\b(sign|log)[\s-]?(in|on)\b|\blogin\b/i.test(says(e)) && !/\b(with|using|via|sso)\b/i.test(says(e));
    return { user, password, submit: real.find(named) || sends.find(named) || real[0] || null, more: texts.length > 1 };
  };
  // The user name typed there, when the form is sent, for the project's sign-in settings. The password is never read.
  const USER_KEY = '__acc_watch_user';
  window.__accWatchUser = () => {
    try { const v = sessionStorage.getItem(USER_KEY); sessionStorage.removeItem(USER_KEY); return v; } catch (x) { return null; }
  };
  const noteUser = () => {
    if (blocked || picking()) return;
    const form = signIn();
    const user = form && form.user ? form.user.value.trim() : '';
    if (!user) return;
    try { sessionStorage.setItem(USER_KEY, user); } catch (x) { }
    if (typeof __accSend === 'function') __accSend('user:' + user);
  };
  document.addEventListener('submit', noteUser, true);
  document.addEventListener('keydown', e => { if (e.key === 'Enter') noteUser(); }, true);
  document.addEventListener('click', e => {
    if (e.target instanceof Element && e.target.closest('button, input[type=submit], input[type=image], [role=button]')) noteUser();
  }, true);

  const host = document.createElement('acc-watch');
  host.style.cssText = 'position:fixed;right:12px;bottom:44px;z-index:2147483647;display:block;pointer-events:none;';
  const root = host.attachShadow({ mode: 'closed' });
  root.innerHTML = '<style>'
    + ':host{all:initial}'
    + '.status{max-width:340px;font:13px/1.3 system-ui,sans-serif;padding:7px 12px;border-radius:6px;background:#1f2328;color:#fff;'
    + 'box-shadow:0 2px 8px rgba(0,0,0,.25);opacity:0;transform:translateY(4px);transition:opacity .2s,transform .2s}'
    + '.status.show{opacity:1;transform:none}'
    + '.status.busy::before{content:"";display:inline-block;width:9px;height:9px;margin-right:7px;border-radius:50%;'
    + 'border:2px solid #fff;border-right-color:transparent;vertical-align:-1px;animation:spin .8s linear infinite}'
    + '.status.done{background:#1a7f37}.status.info{background:#1f2328}.status.warn{background:#9a6700}'
    + '@keyframes spin{to{transform:rotate(360deg)}}'
    + '@media (prefers-reduced-motion:reduce){.status{transition:none}.status.busy::before{animation:none}}'
    + '.shield{display:none;position:fixed;inset:0;pointer-events:auto;cursor:progress;background:rgba(255,255,255,.08)}'
    + '.shield.on{display:block}'
    + '</style>'
    + '<div class="shield" aria-hidden="true"></div>'
    + '<div class="status" role="status" aria-live="polite"></div>';
  const status = root.querySelector('.status');
  const shield = root.querySelector('.shield');
  const block = on => {
    blocked = on;
    shield.classList.toggle('on', on);
    clearTimeout(liftTimer);
    if (on) liftTimer = setTimeout(() => block(false), 30000);
  };
  // The generator's step is over: the page takes input again, and a busy message without an outcome goes away
  window.__accWatchIdle = () => {
    block(false);
    if (status.classList.contains('busy')) status.className = 'status';
  };
  let hideTimer;
  // Set by the generator: what it is doing (busy) or has done (done / info / warn). Done messages fade after a while.
  window.__accWatchStatus = (text, kind) => {
    block(kind === 'busy');
    clearTimeout(hideTimer);
    window.__accWatchLast = text;
    status.textContent = text;
    status.className = 'status show ' + (kind || 'info');
    if (kind !== 'busy') hideTimer = setTimeout(() => status.classList.remove('show'), 4500);
  };
  // Outside <body>, so apps that replace the body keep it; put back if something removes it
  const place = () => {
    if (document.documentElement && !document.documentElement.contains(host)) {
      document.documentElement.appendChild(host);
    }
  };
  place();
  setInterval(place, 1000);
})();
