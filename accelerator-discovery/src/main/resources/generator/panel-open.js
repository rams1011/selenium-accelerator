// watch and pick: the button on the page that opens the panel, there only while the panel is closed.
(() => {
  const host = document.createElement('acc-side');
  host.style.cssText = 'all:initial;position:fixed;right:0;top:40%;z-index:2147483647;display:none';
  const button = document.createElement('button');
  button.type = 'button';
  button.textContent = 'Open panel';
  button.style.cssText = 'font:600 13px/1.3 system-ui,sans-serif;padding:10px 14px;border:0;border-radius:8px 0 0 8px;'
    + 'background:#4f46e5;color:#fff;box-shadow:0 2px 10px rgba(0,0,0,.3);cursor:pointer';
  host.attachShadow({ mode: 'closed' }).append(button);
  // the page doesn't hear it: a dialog that closes on a click outside stays open
  ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click'].forEach(t => host.addEventListener(t, e => e.stopPropagation()));
  button.addEventListener('click', e => { if (e.isTrusted) chrome.runtime.sendMessage({ type: 'acc-open' }).catch(() => {}); });
  let timer;
  const look = async () => {
    if (document.hidden) return;
    try {
      const { open } = await chrome.runtime.sendMessage({ type: 'acc-side' });
      if (!host.isConnected) document.documentElement.append(host);
      host.style.display = open ? 'none' : 'block';
    } catch (e) {   // the extension has gone
      clearInterval(timer);
      host.remove();
    }
  };
  timer = setInterval(look, 1000);
  look();
})();
