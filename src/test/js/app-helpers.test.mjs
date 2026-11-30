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
