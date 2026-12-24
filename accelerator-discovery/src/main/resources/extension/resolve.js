// Finds elements by the locators the scanner writes, as the page file engine does (com.accelerator.model.Locator).
// Used in the page, to check each locator, and by the Java export.

function accXpathText(s) {
  if (!s.includes("'")) return "'" + s + "'";
  if (!s.includes('"')) return '"' + s + '"';
  return "concat('" + s.split("'").join("',\"'\",'") + "')";
}

/** { by: 'css' | 'xpath' | 'shadow', value, path } of a locator such as id=email or text=Sign in. */
function accCompile(raw) {
  const text = raw.trim();
  const m = /^(id|name|css|xpath|text|link|shadow)=([\s\S]*)$/.exec(text);
  const css = s => '"' + s.replace(/["\\]/g, '\\$&').replace(/\n/g, '\\a ').replace(/\r/g, '\\d ') + '"';
  if (!m) return /^[/(]/.test(text) ? { by: 'xpath', value: text } : { by: 'css', value: text };
  const v = m[2].trim();
  switch (m[1]) {
    case 'id': return { by: 'css', value: '*[id=' + css(v) + ']' };
    case 'name': return { by: 'css', value: '*[name=' + css(v) + ']' };
    case 'xpath': return { by: 'xpath', value: v };
    case 'text': {
      const is = 'normalize-space()=' + accXpathText(v);
      return { by: 'xpath', value: '//*[' + is + ' and not(*[' + is + '])]' };
    }
    case 'link': return { by: 'xpath', value: '//a[normalize-space()=' + accXpathText(v) + ']' };
    case 'shadow': return { by: 'shadow', value: v, path: v.split('>>').map(s => s.trim()) };
    default: return { by: 'css', value: v };
  }
}

/** The locator with ${name} replaced by the values seen on this page. */
function accFill(locator, params) {
  return Object.entries(params || {}).reduce((l, [k, v]) => l.split('${' + k + '}').join(v), locator);
}

/** Every element the locator finds now; [] when it can't be read. */
function accFindAll(locator, params) {
  try {
    return accFind(locator, params);
  } catch (e) {
    return [];
  }
}

/** The same, but throws when the locator can't be read. */
function accFind(locator, params) {
  const c = accCompile(accFill(locator, params));
  if (c.by === 'css') return [...document.querySelectorAll(c.value)];
  if (c.by === 'xpath') {
    const r = document.evaluate(c.value, document, null, XPathResult.ORDERED_NODE_SNAPSHOT_TYPE, null);
    const out = [];
    for (let i = 0; i < r.snapshotLength; i++) out.push(r.snapshotItem(i));
    return out;
  }
  let scopes = [document];
  for (const host of c.path.slice(0, -1)) {
    scopes = scopes.flatMap(s => [...s.querySelectorAll(host)]).map(h => h.shadowRoot).filter(Boolean);
  }
  return scopes.flatMap(s => [...s.querySelectorAll(c.path[c.path.length - 1])]);
}
