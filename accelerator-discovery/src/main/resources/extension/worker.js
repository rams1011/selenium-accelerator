// The icon: a click gives the extension access to this tab (activeTab) and opens the panel, which does the rest.
chrome.action.onClicked.addListener(tab => {
  const at = Date.now();
  // for the tab, not the window: another extension's panel may be open for this tab only, and would stay in front
  chrome.sidePanel.open({ tabId: tab.id }).catch(e => console.warn('The panel did not open:', e));
  // a panel that was open already closes, or looks at a tab it couldn't read until now
  chrome.runtime.sendMessage({ type: 'acc-access', windowId: tab.windowId, at }).catch(() => {});
});
