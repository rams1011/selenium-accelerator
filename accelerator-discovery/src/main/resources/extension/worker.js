// The icon: a click gives the extension access to this tab (activeTab) and opens the panel, which does the rest.
chrome.action.onClicked.addListener(tab => {
  chrome.sidePanel.open({ windowId: tab.windowId }).catch(() => {});
  // a panel that is open already looks at the tab again
  chrome.runtime.sendMessage({ type: 'acc-access', tabId: tab.id }).catch(() => {});
});
