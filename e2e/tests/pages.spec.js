// Every page of the back office and the owner console renders without a script error
import { test, expect } from '@playwright/test';
import { OWNER } from '../support/accounts.js';
import { signIn, trackRequests } from '../support/app.js';

export const PAGES = [
  ['dashboard', 'Overview'], ['approvals', 'Approvals'], ['orders', 'Orders'], ['customers', 'Customers'],
  ['stock', 'Stock'], ['purchases', 'Purchases'], ['products', 'Products'], ['categories', 'Categories'],
  ['reports', 'Sales report'], ['console', 'Console overview'], ['team', 'Team & roles'], ['rules', 'Approval rules'],
  ['audit', 'Audit log'], ['security', 'Security'],
];

test('the owner opens every page without a script error', async ({ page }) => {
  // Signing in starts with a refresh that has no cookie yet; its 401 is expected, so errors count from here on
  await signIn(page, OWNER);
  const errors = [];
  page.on('pageerror', (e) => errors.push(e.message));
  page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()); });
  const settled = trackRequests(page);
  for (const [route, heading] of PAGES) {
    await page.evaluate((hash) => { location.hash = hash; }, `#/${route}`);
    await expect(page.getByRole('heading', { level: 1, name: heading, exact: true })).toBeVisible();
    await settled();
    await expect(page.getByText('Could not load this page')).toHaveCount(0);
  }
  await page.evaluate(() => { location.hash = '#/stock'; });
  for (const tab of ['Shelf map', 'History', 'Levels']) {
    await page.getByRole('button', { name: tab, exact: true }).click();
    await expect(page.getByRole('button', { name: tab, exact: true })).toHaveClass(/on/);
    await settled();
  }
  await page.getByRole('button', { name: 'Your account' }).click();
  await page.getByRole('button', { name: 'My account and password' }).click();
  await expect(page.getByRole('dialog', { name: 'My account' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Signed-in devices' })).toBeVisible();
  expect(errors).toEqual([]);
});
