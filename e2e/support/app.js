// Steps through the user interface that several specs share
import { expect } from '@playwright/test';

/** Fills in the sign-in form and submits it; the next step depends on the account. */
export async function submitSignIn(page, account) {
  await page.goto('/');
  await page.getByLabel('Work email').fill(account.email);
  await page.getByLabel('Password', { exact: true }).fill(account.password);
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
}

/** Signs in with the password alone (the demo accounts) and waits for the back office. */
export async function signIn(page, account) {
  await submitSignIn(page, account);
  await expect(page.getByRole('button', { name: 'Your account' })).toBeVisible();
}

export async function signOut(page) {
  await page.getByRole('button', { name: 'Your account' }).click();
  await page.getByRole('button', { name: 'Sign out' }).click();
  await expect(page.getByRole('heading', { name: 'Sign in', exact: true })).toBeVisible();
}

/** A fresh browser context (its own cookies) signed in as the account, for flows between several people. */
export async function signedInPage(browser, account) {
  const context = await browser.newContext();
  const page = await context.newPage();
  await signIn(page, account);
  return page;
}

export const mainNav = (page) => page.getByRole('navigation');

/** Opens a page through the side navigation and waits for its heading. */
export async function openPage(page, link, heading = link) {
  await mainNav(page).getByRole('link', { name: link, exact: true }).click();
  await expect(page.getByRole('heading', { level: 1, name: heading, exact: true })).toBeVisible();
}

/** Picks a product in a line-item picker by typing its name. */
export async function pickProduct(scope, name) {
  const picker = scope.getByLabel('Product', { exact: true });
  await picker.fill(name);
  await picker.press('Enter');
  await expect(picker).toHaveValue(name);
}

export const toast = (page, text) => page.locator('#toasts').getByText(text);

/** Finds an order through the search on the orders page and opens its panel. */
export async function openOrder(page, orderNumber) {
  await page.goto('/#/orders');
  await page.getByRole('searchbox', { name: 'Search orders' }).fill(orderNumber);
  await page.getByRole('row', { name: new RegExp(orderNumber) }).click();
  const panel = page.getByRole('dialog', { name: orderNumber });
  await expect(panel).toBeVisible();
  return panel;
}

/**
 * Counts the API requests the page has in flight. The returned function waits until none is left, so a test can
 * move on only after a page has finished loading.
 */
export function trackRequests(page) {
  const pending = new Set();
  const api = (request) => new URL(request.url()).pathname.startsWith('/api/');
  page.on('request', (r) => { if (api(r)) pending.add(r); });
  const done = (r) => pending.delete(r);
  page.on('requestfinished', done);
  page.on('requestfailed', done);
  return () => expect.poll(() => [...pending].map((r) => r.url())).toEqual([]);
}
