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

test('a control of the page being left cannot cancel the navigation to the next page', async ({ page }) => {
  await signIn(page, MANAGER);
  const settled = trackRequests(page);
  await go(page, '#/orders');
  await expect(page.getByRole('heading', { level: 1, name: 'Orders' })).toBeVisible();
  await settled();

  // Products waits for its categories; meanwhile a filter of the orders page is clicked. The page may already have
  // taken the filter off the screen, so the click goes to the button found before leaving (a click that lands
  // just as the view changes)
  const filter = await page.getByRole('button', { name: 'Pending', exact: true }).elementHandle();
  const release = await holdResponses(page, /\/api\/categories/);
  const loading = page.waitForRequest(/\/api\/categories/);
  await page.getByRole('navigation').getByRole('link', { name: 'Products', exact: true }).click();
  await loading;
  await filter.evaluate((button) => button.click());
  release();
  await settled();

  await expect(page).toHaveURL(/#\/products$/);
  await expect(page.getByRole('heading', { level: 1, name: 'Products' })).toBeVisible();
  await expect(page.getByRole('heading', { level: 1, name: 'Orders' })).toHaveCount(0);
});

test('a control of the page being left draws nothing while the next page loads', async ({ page }) => {
  await signIn(page, MANAGER);
  const settled = trackRequests(page);
  await go(page, '#/orders');
  await expect(page.getByRole('heading', { level: 1, name: 'Orders' })).toBeVisible();
  await settled();

  // Customers draws its page at once and waits for its rows; the stale orders filter is clicked meanwhile
  const filter = await page.getByRole('button', { name: 'Pending', exact: true }).elementHandle();
  const release = await holdResponses(page, /\/api\/customers/);
  const loading = page.waitForRequest(/\/api\/customers/);
  await page.getByRole('navigation').getByRole('link', { name: 'Customers', exact: true }).click();
  await loading;
  await filter.evaluate((button) => button.click());
  release();
  await settled();

  await expect(page).toHaveURL(/#\/customers$/);
  await expect(page.getByRole('heading', { level: 1, name: 'Customers' })).toBeVisible();
  await expect(page.getByRole('heading', { level: 1, name: 'Orders' })).toHaveCount(0);
  await expect(page.getByRole('columnheader', { name: 'Lifetime value' })).toBeVisible();
});

test('a search typed just before leaving does not fill the next page', async ({ page }) => {
  await signIn(page, MANAGER);
  const settled = trackRequests(page);
  await go(page, '#/customers');
  await expect(page.getByRole('columnheader', { name: 'Lifetime value' })).toBeVisible();
  await settled();

  // The search waits a moment before filtering; the clock stands still until the orders page is fully on screen
  await page.clock.install();
  await page.clock.pauseAt(Date.now() + 1000);
  await page.getByRole('searchbox', { name: 'Search customers' }).fill('a');
  await go(page, '#/orders');
  await expect(page.getByRole('columnheader', { name: 'Units' })).toBeVisible();
  await settled();
  await page.clock.runFor(1000);
  await settled();

  await expect(page.getByRole('heading', { level: 1, name: 'Orders' })).toBeVisible();
  await expect(page.getByRole('columnheader', { name: 'Units' })).toBeVisible();
  await expect(page.getByRole('columnheader', { name: 'Lifetime value' })).toHaveCount(0);
});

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
