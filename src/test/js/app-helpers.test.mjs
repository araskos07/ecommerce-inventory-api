// Runs small helpers of the browser app (src/main/resources/static/js/app.js) with sample data.
// Usage: node app-helpers.test.mjs <path to app.js> [check name]
// Started by BrowserHelpersTests; prints one line per check and exits with 1 when any check fails.
import { readFileSync } from 'node:fs';
import assert from 'node:assert/strict';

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
};

let failed = 0;
for (const [name, check] of Object.entries(checks)) {
  if (only && name !== only) continue;
  try {
    check();
    console.log(`ok ${name}`);
  } catch (e) {
    failed++;
    console.log(`not ok ${name}: ${e.message}`);
  }
}
process.exit(failed ? 1 : 0);
