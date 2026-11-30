// A page whose data arrives after the person has moved on must not draw over the page they moved to
import { test, expect } from '@playwright/test';
import { MANAGER } from '../support/accounts.js';
import { signIn, trackRequests } from '../support/app.js';

/** Holds the answers to requests matching `pattern` until the returned function is called. */
async function holdResponses(page, pattern) {
  let release;
  const held = new Promise((resolve) => { release = resolve; });
  await page.route(pattern, async (route) => { await held; await route.continue(); });
  return () => release();
}

const go = (page, hash) => page.evaluate((h) => { location.hash = h; }, hash);

for (const [next, heading] of [['dashboard', 'Overview'], ['customers', 'Customers']]) {
  test(`leaving the orders page for ${next} before the order list arrives`, async ({ page }) => {
    await signIn(page, MANAGER);
    const errors = [];
    page.on('pageerror', (e) => errors.push(e.message));
    page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()); });
    const settled = trackRequests(page);

    const release = await holdResponses(page, /\/api\/orders\?/);
    await go(page, '#/orders');
    await expect(page.getByRole('heading', { level: 1, name: 'Orders' })).toBeVisible();
    await go(page, `#/${next}`);
    await expect(page.getByRole('heading', { level: 1, name: heading })).toBeVisible();
    // Customers has a list of its own; the late order list must not land in it
    if (next === 'customers') await expect(page.getByRole('columnheader', { name: 'Lifetime value' })).toBeVisible();

    const late = page.waitForResponse(/\/api\/orders\?/);
    release();
    await late;
    await settled();

    await expect(page.getByRole('heading', { level: 1, name: heading })).toBeVisible();
    await expect(page.getByText('Could not load this page')).toHaveCount(0);
    await expect(page.getByRole('columnheader', { name: 'Units' })).toHaveCount(0);
    expect(errors).toEqual([]);
  });
}
