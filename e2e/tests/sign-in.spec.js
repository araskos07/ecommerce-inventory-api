// Each demo role signs in and sees the back office its permissions allow
import { test, expect } from '@playwright/test';
import { OWNER, MANAGER, WAREHOUSE, SALES } from '../support/accounts.js';
import { signIn, signOut, mainNav } from '../support/app.js';

const FLOOR = ['Overview', 'Approvals', 'Orders', 'Customers', 'Stock', 'Purchases', 'Products', 'Categories', 'Reports'];

const ROLES = [
  { account: OWNER, label: 'Owner', pages: FLOOR, console: true },
  { account: MANAGER, label: 'Manager', pages: FLOOR, console: false },
  { account: WAREHOUSE, label: 'Warehouse', pages: ['Overview', 'Approvals', 'Orders', 'Stock', 'Purchases', 'Products', 'Categories'], console: false },
  { account: SALES, label: 'Sales', pages: ['Overview', 'Approvals', 'Orders', 'Customers', 'Stock', 'Products', 'Categories'], console: false },
];

for (const role of ROLES) {
  test(`${role.label} signs in and sees only their pages`, async ({ page }) => {
    await signIn(page, role.account);
    await expect(page.getByRole('heading', { level: 1, name: 'Overview' })).toBeVisible();
    await expect(page.getByRole('complementary', { name: 'Main navigation' })).toContainText(`Signed in as ${role.label}`);
    const nav = mainNav(page);
    for (const name of FLOOR) {
      // Approvals carries the number of waiting requests for those who decide them
      const link = nav.getByRole('link', { name: new RegExp(`^${name}( \\d+)?$`) });
      if (role.pages.includes(name)) await expect(link).toBeVisible();
      else await expect(link).toHaveCount(0);
    }
    const consoleLink = page.getByRole('link', { name: 'Owner console' });
    if (role.console) await expect(consoleLink).toBeVisible();
    else await expect(consoleLink).toBeHidden();
  });
}

test('a reload keeps the session through the refresh cookie, signing out ends it', async ({ page, context }) => {
  await signIn(page, MANAGER);
  // The access token lives in memory only; the HttpOnly __Host- cookie brings the session back after a reload
  const cookies = await context.cookies();
  expect(cookies.map((c) => [c.name, c.httpOnly, c.secure, c.sameSite])).toContainEqual(['__Host-depotly-refresh', true, true, 'Strict']);
  expect(await page.evaluate(() => JSON.stringify({ ...localStorage }))).not.toMatch(/eyJ/);
  await page.reload();
  await expect(page.getByRole('button', { name: 'Your account' })).toBeVisible();

  await signOut(page);
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Sign in', exact: true })).toBeVisible();
});

test('a wrong password is refused on the sign-in page', async ({ page }) => {
  await page.goto('/');
  await page.getByLabel('Work email').fill(SALES.email);
  await page.getByLabel('Password', { exact: true }).fill('not-the-password');
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  await expect(page.locator('#toasts')).toContainText(/password/i);
  await expect(page.getByRole('heading', { name: 'Sign in', exact: true })).toBeVisible();
});

test('a role that lacks a page is told so instead of seeing it', async ({ page }) => {
  await signIn(page, WAREHOUSE);
  await page.goto('/#/reports');
  await expect(page.getByRole('heading', { name: 'This page is not part of your role' })).toBeVisible();
});
