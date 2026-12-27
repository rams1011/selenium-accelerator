// watch and pick: opens the panel (panel.html) in the side of the browser window, from its button on the page
// (panel-open.js) or the extension's icon.
chrome.sidePanel.setPanelBehavior({ openPanelOnActionClick: true }).catch(() => {});
chrome.runtime.onMessage.addListener((m, sender, answer) => {
  if (m.type === 'acc-open') chrome.sidePanel.open({ windowId: sender.tab.windowId }).catch(() => {});
  if (m.type !== 'acc-side') return;
  chrome.runtime.getContexts({ contextTypes: ['SIDE_PANEL'] }).then(c => answer({ open: c.length > 0 }), () => answer({ open: true }));
  return true;   // answered later
});
