// Runs small helpers of the browser app (src/main/resources/static/js/app.js) with sample data.
// Usage: node app-helpers.test.mjs <path to app.js> [check name]
// Started by BrowserHelpersTests; prints one line per check and exits with 1 when any check fails.
import { readFileSync } from 'node:fs';
import assert from 'node:assert/strict';
import vm from 'node:vm';

const src = readFileSync(process.argv[2], 'utf8');
const only = process.argv[3];

// Cuts "const <name> = ...;" out of app.js (up to the first ';' outside brackets) and evaluates it
function helper(name) {
  const start = src.indexOf(`const ${name} = `);
  assert.ok(start >= 0, `app.js has no helper named ${name}`);
  let depth = 0;
  let end = start;
  for (; end < src.length; end++) {
    const c = src[end];
    if ('([{'.includes(c)) depth++;
    else if (')]}'.includes(c)) depth--;
    else if (c === ';' && depth === 0) break;
  }
  return new Function(`${src.slice(start, end + 1)}\nreturn ${name};`)();
}

const checks = {
  'customer-totals': () => {
    // A customer with 101 orders: the order page holds only 100 of them, the stats cover all
    const statRows = [
      { customerId: 7, orders: 102, countedOrders: 101, spent: '1010.00', lastOrderAt: '2026-11-30T10:00:00' },
      { customerId: 8, orders: 1, countedOrders: 1, spent: '5.00', lastOrderAt: '2026-11-01T10:00:00' },
    ];
    const customerTotals = helper('customerTotals');
    assert.equal(Number(customerTotals(statRows, '7').spent), 1010);
    assert.equal(customerTotals(statRows, 7).countedOrders, 101);
    assert.equal(Number(customerTotals(statRows, 9).spent), 0);
    // The customer's order tab takes its lifetime value from the stats, not from the order page
    assert.match(src, /customerTotals\(statRows, id\)/);
    assert.doesNotMatch(src, /page\.content\.filter\(\(o\) => o\.status !== 'CANCELLED'\)/);
  },
  'shelf-aisles': () => {
    const shelfAisles = helper('shelfAisles');
    const names = ['Tools', 'constructor', '__proto__', 'toString', 'hasOwnProperty', null, 'Tools'];
    const rows = names.map((categoryName, i) => ({ productName: `P${i}`, categoryName }));
    const aisles = shelfAisles(rows);
    assert.deepEqual(aisles.map(([name, items]) => [name, items.map((r) => r.productName)]), [
      ['Tools', ['P0', 'P6']],
      ['Uncategorised', ['P5']],
      ['__proto__', ['P2']],
      ['constructor', ['P1']],
      ['hasOwnProperty', ['P4']],
      ['toString', ['P3']],
    ]);
    // The shelf map view draws its aisles with this helper
    assert.match(src, /const aisles = shelfAisles\(rows\);/);
  },
  'shortcut-modifier': () => {
    const modKey = helper('modKey');
    // navigator.userAgentData.platform values first, then navigator.platform values
    for (const p of ['macOS', 'iOS', 'MacIntel', 'iPhone', 'iPad']) assert.equal(modKey(p), '⌘', p);
    for (const p of ['Windows', 'Linux', 'Android', 'Chrome OS', 'Win32', 'Linux x86_64', 'X11']) assert.equal(modKey(p), 'Ctrl', p);
    for (const p of ['', undefined, null, 'Unknown']) assert.equal(modKey(p), 'Ctrl/⌘', String(p));
    // Every shortcut label in the app uses the platform modifier instead of a fixed ⌘
    assert.match(src, /const MOD = modKey\(navigator\.userAgentData\?\.platform \|\| navigator\.platform\);/);
    assert.doesNotMatch(src, /\['⌘ |>⌘ Enter</);
    assert.equal(src.match(/\$\{MOD\} (K|Enter)/g)?.length, 3);
  },
  'csv-cells': async () => {
    // Runs the real saveCsv with a fake document and reads back the file it would download
    const start = src.indexOf('function saveCsv(');
    const end = src.indexOf('async function rules()', start);
    assert.ok(start >= 0 && end > start, 'app.js has no saveCsv function');
    let blob;
    const sandbox = {
      Blob,
      URL: { createObjectURL(value) { blob = value; return 'blob:test'; }, revokeObjectURL() {} },
      document: { createElement() { return { click() {}, remove() {} }; }, body: { appendChild() {} } },
      setTimeout() {}, toast() {}, t: (x) => x,
    };
    vm.createContext(sandbox);
    vm.runInContext(`${src.slice(start, end)}\nthis.saveCsv = saveCsv;`, sandbox);
    sandbox.saveCsv('test.csv', ['value'], [
      ['=1+1'], ['+SUM(1)'], ['-formula'], ['@SUM(1)'], ['\tformula'], ['\rformula'],
      [-12], [12], ['plain'], ['a,b'], ['a"b'], ['a;b'], ['a\nb'], [null], [undefined],
    ]);
    const text = Buffer.from(await blob.arrayBuffer()).toString('utf8');
    assert.equal(text, '﻿' + [
      'value', "'=1+1", "'+SUM(1)", "'-formula", "'@SUM(1)", "'\tformula", "\"'\rformula\"",
      '-12', '12', 'plain', '"a,b"', '"a""b"', '"a;b"', '"a\nb"', '', '',
    ].join('\r\n'));
  },
  'sse-parser': () => {
    const sseParser = helper('sseParser');
    const stream = 'event: start\ndata: {"model":"m"}\n\n: keep-alive\n\nevent: delta\r\ndata: {"text":"Hel"}\r\n\r\n'
      + 'event: delta\rdata: {"text":"lo"}\r\revent: done\ndata: {"a":1}\ndata: {"b":2}\n\n';
    const whole = sseParser().push(stream);
    assert.deepEqual(whole.map((e) => e.event), ['start', 'delta', 'delta', 'done']);
    assert.equal(whole[1].data, '{"text":"Hel"}');
    // Several data lines join with a newline
    assert.equal(whole[3].data, '{"a":1}\n{"b":2}');
    // Cut at every possible point (including between CR and LF), the events are the same
    for (let cut = 1; cut < stream.length; cut++) {
      const parser = sseParser();
      const events = [...parser.push(stream.slice(0, cut)), ...parser.push(stream.slice(cut)), ...parser.flush()];
      assert.deepEqual(events, whole, `cut at ${cut}`);
    }
    // One character at a time
    const slow = sseParser();
    const one = [];
    for (const ch of stream) one.push(...slow.push(ch));
    one.push(...slow.flush());
    assert.deepEqual(one, whole);
    // An event without the closing blank line is delivered when the stream ends; comments and empty blocks are not events
    const tail = sseParser();
    assert.deepEqual(tail.push('event: error\ndata: {"code":"x"}'), []);
    assert.deepEqual(tail.flush(), [{ event: 'error', data: '{"code":"x"}' }]);
    assert.deepEqual(sseParser().push(': ping\n\nevent: nothing\n\n'), []);
    // Unnamed events default to "message"; a data line without a space keeps its value
    assert.deepEqual(sseParser().push('data:raw\n\n'), [{ event: 'message', data: 'raw' }]);
    // The panel reads the stream with this parser and never with EventSource
    assert.match(src, /const parser = sseParser\(\);/);
    assert.doesNotMatch(src, /new EventSource/);
  },
  'assistant-refusal': () => {
    // Earlier context is the person's own questions only, never answers the browser could have changed
    assert.match(src, /return assistant\.turns\.filter\(\(x\) => x\.role === 'user' && !x\.refused\)/);
    assert.match(src, /map\(\(x\) => \(\{ role: 'user', text: x\.text \}\)\)/);
    // A refusal replaces whatever was shown with the fixed, translated text and keeps that question out of the context
    assert.match(src, /ev\.event === 'refusal'\) \{ answer\.text = t\(REFUSAL_LABEL\[data\.code\] \|\| REFUSAL_LABEL\.out_of_scope\); answer\.steps = \[\]; mine\.refused = true;/);
    for (const code of ['out_of_scope', 'blocked']) assert.match(src, new RegExp(`${code}: '`));
  },
  'markdown-safe': () => {
    const md = helper('mdToHtml');
    // Everything the model writes is escaped: no tags, attributes or entities survive
    const evil = md('<script>alert(1)</script> <img src=x onerror=alert(1)> "quoted" & \'single\'');
    assert.doesNotMatch(evil, /<script|<img|onerror=alert\(1\)>/i);
    assert.match(evil, /&lt;script&gt;alert\(1\)&lt;\/script&gt;/);
    assert.match(evil, /&quot;quoted&quot; &amp; &#39;single&#39;/);
    // Formatting inside names stays text
    assert.equal(md('**<b>x</b>**'), '<p><strong>&lt;b&gt;x&lt;/b&gt;</strong></p>');
    assert.equal(md('`<i>`'), '<p><code>&lt;i&gt;</code></p>');
    // Links only to pages of the app; anything else becomes plain text
    assert.equal(md('[Stock](#/stock)'), '<p><a href="#/stock">Stock</a></p>');
    assert.equal(md('[Order](#/orders/ORD-1042)'), '<p><a href="#/orders/ORD-1042">Order</a></p>');
    for (const bad of ['[x](javascript:alert(1))', '[x](https://evil.example)', '[x](#/admin)', '[x](#/stock" onclick="a)',
      '[x](//evil.example)', '[x](data:text/html,hi)', '[x](#/stock/../../x)']) {
      assert.doesNotMatch(md(bad), /<a /, bad);
    }
    assert.doesNotMatch(md('[x](#/stock" onclick="alert(1))'), /onclick="/);
    // Lists, numbered lists, headings and tables
    assert.equal(md('- one\n- **two**'), '<ul><li>one</li><li><strong>two</strong></li></ul>');
    assert.equal(md('1. a\n2) b'), '<ol><li>a</li><li>b</li></ol>');
    assert.equal(md('## Low stock\ntext'), '<p class="md-h">Low stock</p><p>text</p>');
    assert.equal(md('| Product | Qty |\n|---|---:|\n| <x> | 3 |'),
      '<div class="md-table"><table><thead><tr><th>Product</th><th>Qty</th></tr></thead><tbody><tr><td>&lt;x&gt;</td><td>3</td></tr></tbody></table></div>');
    assert.equal(md('```\n<b>raw</b>\n```'), '<pre>&lt;b&gt;raw&lt;/b&gt;</pre>');
    assert.equal(md('line one\nline two\n\nnext'), '<p>line one<br>line two</p><p>next</p>');
    assert.equal(md('*em* and 2*3*4'), '<p><em>em</em> and 2*3*4</p>');
    // A NUL in the text cannot forge a code placeholder
    assert.equal(md('a\u00000\u0000b'), '<p>a0b</p>');
    assert.equal(md(null), '');
    // The panel renders answers only through this function
    assert.match(src, /<div class="md">\$\{mdToHtml\(turn\.text\)\}<\/div>/);
    assert.match(src, /turn\.el\.textContent = turn\.text;/);
  },
};

let failed = 0;
for (const [name, check] of Object.entries(checks)) {
  if (only && name !== only) continue;
  try {
    await check();
    console.log(`ok ${name}`);
  } catch (e) {
    failed++;
    console.log(`not ok ${name}: ${e.message}`);
  }
}
process.exit(failed ? 1 : 0);
