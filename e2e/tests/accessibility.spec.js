// Automated accessibility checks (axe-core) on every main page, and keyboard use of the dialogs
import { test, expect } from '@playwright/test';
import { OWNER, SALES } from '../support/accounts.js';
import { signIn, trackRequests } from '../support/app.js';
import { expectNoSeriousViolations } from '../support/axe.js';
import { PAGES } from '../support/pages.js';

test('the sign-in page has no serious accessibility problems', async ({ page }) => {
  await page.goto('/');
  await expect(page.getByRole('heading', { name: 'Sign in', exact: true })).toBeVisible();
  await expectNoSeriousViolations(page, 'sign-in');
});

for (const theme of ['light', 'dark']) {
  test(`every page has no serious accessibility problems (${theme} theme)`, async ({ page }) => {
    await page.addInitScript((t) => { try { localStorage.setItem('depotly.theme', t); } catch { /* ignore */ } }, theme);
    await signIn(page, OWNER);
    const settled = trackRequests(page);
    for (const [route, heading] of PAGES) {
      await page.evaluate((hash) => { location.hash = hash; }, `#/${route}`);
      await expect(page.getByRole('heading', { level: 1, name: heading, exact: true })).toBeVisible();
      await settled();
      await expectNoSeriousViolations(page, `${route} (${theme})`);
    }
  });
}

test('the side panels and the shortcut help have no serious accessibility problems', async ({ page }) => {
  await signIn(page, SALES);
  const settled = trackRequests(page);
  await page.evaluate(() => { location.hash = '#/orders'; });
  await page.getByRole('button', { name: 'New order' }).click();
  await expect(page.getByRole('dialog', { name: 'New order' })).toBeVisible();
  await settled();
  await expectNoSeriousViolations(page, 'new order panel');
  await page.keyboard.press('Escape');

  await page.getByRole('row', { name: /ORD-/ }).first().click();
  await expect(page.getByRole('dialog', { name: /^ORD-/ })).toBeVisible();
  await settled();
  await expectNoSeriousViolations(page, 'order panel');
  await page.keyboard.press('Escape');

  await page.getByRole('button', { name: 'Your account' }).click();
  await page.getByRole('button', { name: 'My account and password' }).click();
  await expect(page.getByRole('dialog', { name: 'My account' })).toBeVisible();
  await settled();
  await expectNoSeriousViolations(page, 'account panel');
  await page.keyboard.press('Escape');

  await page.keyboard.press('?');
  await expect(page.getByRole('dialog', { name: 'Keyboard shortcuts' })).toBeVisible();
  await expectNoSeriousViolations(page, 'shortcut help');
});

test('a side panel keeps the focus inside and gives it back when it closes', async ({ page }) => {
  await signIn(page, SALES);
  await page.evaluate(() => { location.hash = '#/orders'; });
  const opener = page.getByRole('button', { name: 'New order' });
  await opener.click();
  const panel = page.getByRole('dialog', { name: 'New order' });
  await expect(panel).toBeVisible();
  await expect(panel.getByLabel('Customer')).toBeFocused();
  // Tabbing forward from the last control and backward from the first stays in the panel
  for (let i = 0; i < 25; i++) {
    await page.keyboard.press('Tab');
    expect(await panel.evaluate((el) => el.contains(document.activeElement))).toBe(true);
  }
  await panel.getByRole('button', { name: 'Close panel' }).focus();
  await page.keyboard.press('Shift+Tab');
  expect(await panel.evaluate((el) => el.contains(document.activeElement))).toBe(true);
  // The page behind is inert while the panel is open
  expect(await page.evaluate(() => document.getElementById('app').inert)).toBe(true);
  await page.getByRole('searchbox', { name: 'Search everything' }).focus().catch(() => {});
  expect(await panel.evaluate((el) => el.contains(document.activeElement))).toBe(true);
  await page.keyboard.press('Escape');
  await expect(panel).toBeHidden();
  await expect(opener).toBeFocused();
});

test('the shortcut help keeps the focus and gives it back when it closes', async ({ page }) => {
  await signIn(page, SALES);
  const search = page.getByRole('searchbox', { name: 'Search everything' });
  await page.getByRole('button', { name: 'Your account' }).focus();
  await page.keyboard.press('?');
  const help = page.getByRole('dialog', { name: 'Keyboard shortcuts' });
  await expect(help).toBeVisible();
  await expect(help.getByRole('button', { name: 'Close' })).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(help.getByRole('button', { name: 'Close' })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(help).toBeHidden();
  await expect(page.getByRole('button', { name: 'Your account' })).toBeFocused();
  await expect(search).not.toBeFocused();
});

test('controls show where the keyboard focus is', async ({ page }) => {
  await signIn(page, SALES);
  await page.evaluate(() => { location.hash = '#/orders'; });
  await expect(page.getByRole('heading', { level: 1, name: 'Orders' })).toBeVisible();
  for (const name of ['New order', 'Export CSV']) {
    const control = page.getByRole('button', { name }).first();
    if (!(await control.count())) continue;
    await control.focus();
    const outline = await control.evaluate((el) => { const s = getComputedStyle(el); return `${s.outlineStyle} ${s.outlineWidth} ${s.boxShadow}`; });
    expect(outline, name).not.toMatch(/^none 0px none$/);
  }
});
