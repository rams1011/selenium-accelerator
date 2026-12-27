// Lets the browser extension's panel (extension/panel.js) run in watch and pick: stands in for the extension
// functions it uses, by asking the running command (PickPanel), which works in the application's page.
(() => {
  const BASE = window.accBase || '';   // where the command listens (connect.js), when it didn't serve this page itself
  const listeners = { message: [], updated: [] };
  const none = { addListener() {} };
  const GONE = 'The command has ended. Start it again to go on.';

  async function call(op, more) {
    let answer;
    try {
      const r = await fetch(BASE + 'call', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(Object.assign({ op }, more)) });
      answer = await r.json();
    } catch (e) {
      throw new Error(GONE);
    }
    if (answer.error) throw new Error(answer.error);
    return answer.result;
  }

  const stand = {
    runtime: { onMessage: { addListener: f => listeners.message.push(f) } },
    permissions: { request: async () => false },
    tabs: { query: async () => [{ id: 1 }], onActivated: none, onUpdated: { addListener: f => listeners.updated.push(f) } },
    storage: { local: {
      get: async key => { const all = await call('kept'); return key === null ? all : key in all ? { [key]: all[key] } : {}; },
      set: items => call('keep', { items }),
      remove: keys => call('forget', { keys: [].concat(keys) })
    } },
    scripting: { executeScript: async o => (o.files ? [] : call('run', { name: o.args[0], args: o.args[1], frames: !!o.target.allFrames })) }
  };
  Object.defineProperty(window, 'chrome', { configurable: true, value: stand });

  /** What the panel does differently here: page files go into the project. wrote: set by the panel, takes what watch wrote; early: what came before. */
  window.accHost = { save: pages => call('save', { pages }), drop: (page, element) => call('drop', { page, element }), wrote: null, early: [] };

  // What happens in the application's window: another page, or a message of page.js
  (async () => {
    for (;;) {
      let events;
      try { events = await (await fetch(BASE + 'events')).json(); } catch (e) { document.getElementById('status').textContent = GONE; return; }
      for (const e of events) {
        if (e.type === 'wrote') { if (accHost.wrote) accHost.wrote(e.page); else accHost.early.push(e.page); }
        else if (e.type === 'page') listeners.updated.forEach(f => f(1, { status: 'complete' }));
        else listeners.message.forEach(f => f(e.message, { tab: { id: 1 } }, value => { call('answer', { id: e.id, value }).catch(() => {}); }));
      }
    }
  })();
})();
