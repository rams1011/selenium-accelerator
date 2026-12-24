// All pages in one file. No browser or extension functions.

/**
 * The pages as they are exported together: two with the same name (or file, or class) become "Orders" and "Orders 2".
 * Copies: the lists keep their names.
 */
function accExportPages(pages, settings) {
  const taken = new Set();
  return pages.map(p => {
    for (let i = 1; ; i++) {
      const copy = Object.assign({}, p, { name: i === 1 ? p.name : p.name + ' ' + i });
      const file = 'pages/' + accFileName(copy.name) + '.yaml';
      const java = 'java/' + accIdentifier(copy.name, new Set(), true).replace(/Page$/, '') + 'Page.java';
      if ([file, java].some(f => taken.has(f.toLowerCase()))) continue;
      [file, java].forEach(f => taken.add(f.toLowerCase()));
      return { page: copy, file, java, renamed: i > 1 };
    }
  });
}

const ACC_CRC = Array.from({ length: 256 }, (_, n) => {
  for (let k = 0; k < 8; k++) n = n & 1 ? 0xEDB88320 ^ (n >>> 1) : n >>> 1;
  return n >>> 0;
});

/** A zip of text files [{ name, text }], stored as they are; returns its bytes. */
function accZip(files, now) {
  const utf8 = new TextEncoder();
  const time = now.getHours() << 11 | now.getMinutes() << 5 | now.getSeconds() >> 1;
  const date = now.getFullYear() - 1980 << 9 | now.getMonth() + 1 << 5 | now.getDate();
  const parts = [];
  const index = [];
  let at = 0;
  const numbers = list => {   // [value, bytes], little-endian
    const out = [];
    for (const [v, n] of list) for (let i = 0; i < n; i++) out.push(v >>> 8 * i & 255);
    return Uint8Array.from(out);
  };
  for (const f of files) {
    const name = utf8.encode(f.name);
    const data = utf8.encode(f.text);
    let crc = 0xFFFFFFFF;
    for (const b of data) crc = ACC_CRC[(crc ^ b) & 255] ^ crc >>> 8;
    // version 2.0, names in UTF-8, stored
    const about = [[20, 2], [0x0800, 2], [0, 2], [time, 2], [date, 2], [(crc ^ 0xFFFFFFFF) >>> 0, 4], [data.length, 4], [data.length, 4], [name.length, 2], [0, 2]];
    const head = numbers([[0x04034B50, 4], ...about]);
    parts.push(head, name, data);
    index.push(numbers([[0x02014B50, 4], [20, 2], ...about, [0, 2], [0, 2], [0, 2], [0, 4], [at, 4]]), name);
    at += head.length + name.length + data.length;
  }
  const size = index.reduce((n, p) => n + p.length, 0);
  parts.push(...index, numbers([[0x06054B50, 4], [0, 2], [0, 2], [files.length, 2], [files.length, 2], [size, 4], [at, 4], [0, 2]]));
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let o = 0;
  for (const p of parts) { out.set(p, o); o += p.length; }
  return out;
}
