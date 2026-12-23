// Installed in every page by the accelerator (before the page's own scripts with WebDriver BiDi or on Chrome/Edge).
// Tracks requests in flight and DOM changes (for waits), and JavaScript errors and failed requests (for reports).
// Errors and requests are kept in sessionStorage so they survive navigation within the same site.
(function () {
  if (window.__acc) { return; }
  var IGNORE = /*IGNORE*/[];
  var HTTP_ERROR_FROM = /*HTTP_ERROR_FROM*/500;
  // true when the browser reports errors to the framework itself (WebDriver BiDi): only failed resources and unhandled
  // promise rejections are kept here (the browser would report a rejection as a plain exception)
  var NATIVE = /*NATIVE*/false;
  // true when installed before the page's own scripts (BiDi preload, DevTools): every request is counted from the
  // start, so the waits trust the count below over jQuery's own (which knows nothing of wait.ignore.urls)
  var EARLY = /*EARLY*/false;
  var acc = window.__acc = { pending: 0, requests: [], errors: [], lastMutation: Date.now(),
                             early: EARLY, since: Date.now(), ignore: IGNORE };
  var ERR_KEY = '__acc_errors', REQ_KEY = '__acc_requests';
  try { acc.errors = JSON.parse(sessionStorage.getItem(ERR_KEY) || '[]'); } catch (e) { }
  try { acc.requests = JSON.parse(sessionStorage.getItem(REQ_KEY) || '[]'); } catch (e) { }

  function save() {
    try {
      sessionStorage.setItem(ERR_KEY, JSON.stringify(acc.errors.slice(-200)));
      sessionStorage.setItem(REQ_KEY, JSON.stringify(acc.requests.slice(-300)));
    } catch (e) { }
  }
  function error(type, message, source) {
    if (NATIVE && type !== 'resource' && type !== 'rejection') { return; }
    acc.errors.push({ type: type, message: String(message).slice(0, 1000), source: source || location.href, time: Date.now() });
    save();
  }
  function ignored(url) {
    for (var i = 0; i < IGNORE.length; i++) { if (String(url).indexOf(IGNORE[i]) >= 0) { return true; } }
    return false;
  }

  window.addEventListener('error', function (e) {
    var t = e.target;
    if (t && t !== window && (t.src || t.href)) { error('resource', 'Failed to load ' + (t.src || t.href)); }
    else { error('exception', e.message + (e.error && e.error.stack ? '\n' + e.error.stack : ''), (e.filename || '') + ':' + (e.lineno || '')); }
  }, true);
  window.addEventListener('unhandledrejection', function (e) {
    var r = e.reason;
    if (NATIVE) { e.preventDefault(); }   // recorded here, so the browser doesn't report it as well
    error('rejection', r && (r.stack || r.message) || String(r));
  });
  var consoleError = console.error;
  if (!NATIVE) console.error = function () {
    try {
      error('console', Array.prototype.map.call(arguments, function (a) {
        return a && a.stack ? a.stack : (typeof a === 'object' ? JSON.stringify(a) : String(a));
      }).join(' '));
    } catch (x) { }
    return consoleError.apply(this, arguments);
  };

  function start(method, url) {
    var r = { method: String(method || 'GET').toUpperCase(), url: String(url), start: Date.now(), end: 0, status: 0 };
    acc.requests.push(r);
    if (acc.requests.length > 300) { acc.requests.shift(); }
    r.counted = !ignored(url);
    if (r.counted) { acc.pending++; }
    return r;
  }
  function end(r, status) {
    if (r.end) { return; }
    r.end = Date.now();
    r.status = status;
    if (r.counted) { acc.pending = Math.max(0, acc.pending - 1); }
    if (!ignored(r.url) && (status === 0 || status >= HTTP_ERROR_FROM)) {
      error('http', r.method + ' ' + r.url + ' -> ' + (status || 'network error'));
    }
    save();
  }

  if (window.fetch) {
    var originalFetch = window.fetch;
    window.fetch = function (input, init) {
      var r = start((init && init.method) || (input && input.method) || 'GET', (input && input.url) || input);
      return originalFetch.apply(this, arguments).then(
        function (res) { end(r, res.status); return res; },
        function (e) { end(r, 0); throw e; });
    };
  }
  var open = XMLHttpRequest.prototype.open, send = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.open = function (method, url) {
    this.__acc = { method: method, url: url };
    return open.apply(this, arguments);
  };
  XMLHttpRequest.prototype.send = function () {
    var xhr = this, info = xhr.__acc || {};
    var r = start(info.method, info.url);
    xhr.addEventListener('loadend', function () { end(r, xhr.status); });
    return send.apply(this, arguments);
  };

  var observer = new MutationObserver(function () { acc.lastMutation = Date.now(); });
  function observe() {
    observer.observe(document.documentElement, { subtree: true, childList: true, attributes: true, characterData: true });
  }
  if (document.documentElement) { observe(); } else { document.addEventListener('DOMContentLoaded', observe); }
})();
