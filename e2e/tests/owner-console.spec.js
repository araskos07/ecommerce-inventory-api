// The owner console: the team list, and a password reset link handed to a new team member
import { test, expect } from '@playwright/test';
import { OWNER, MANAGER, WAREHOUSE, SALES, unique } from '../support/accounts.js';
import { signIn, openPage, toast } from '../support/app.js';

test('the owner sees the team and creates a reset link that sets a new password', async ({ browser, page }) => {
  await signIn(page, OWNER);
  await page.getByRole('link', { name: 'Owner console' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Console overview' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Recent activity' })).toBeVisible();

  await openPage(page, 'Team & roles');
  // The chain of command lists everyone; the account table below pages through them by role and name
  for (const person of [OWNER, MANAGER, WAREHOUSE, SALES]) {
    await expect(page.getByRole('button', { name: new RegExp(`^${person.fullName}`) })).toBeVisible();
  }
  const accounts = page.getByRole('table').filter({ has: page.getByRole('columnheader', { name: 'Last sign-in' }) });
  await expect(accounts.getByRole('cell', { name: MANAGER.email, exact: true })).toBeVisible();
  await expect(accounts.getByRole('cell', { name: OWNER.email, exact: true })).toBeVisible();

  // A new staff member, then a reset link for them
  const id = unique();
  const email = `staff-${id}@e2e.local`;
  const name = `Reset Tester${id}`;
  await page.getByRole('button', { name: 'Add staff' }).click();
  const form = page.getByRole('dialog', { name: 'Add team member' });
  await form.getByLabel('First name').fill('Reset');
  await form.getByLabel('Last name').fill(`Tester${id}`);
  await form.getByLabel('Work email').fill(email);
  await form.getByLabel('Starting password').fill('Starting-pass-1');
  await form.getByRole('button', { name: 'Add to the team' }).click();
  await expect(toast(page, `${name} added as Warehouse`)).toBeVisible();

  // Earlier runs leave their own test accounts behind, so the person is picked from the chain of command
  await page.getByRole('button', { name: new RegExp(`^${name}`) }).click();
  const panel = page.getByRole('dialog', { name });
  await panel.getByRole('button', { name: 'Create reset link' }).click();
  const link = panel.getByRole('textbox', { name: 'Password reset link' });
  await expect(link).toHaveValue(/\/#\/reset\/[A-Za-z0-9_-]{20,}$/);
  const url = await link.inputValue();

  // The link works without signing in, once
  const context = await browser.newContext();
  const visitor = await context.newPage();
  await visitor.goto(url);
  await expect(visitor.getByRole('heading', { name: 'Choose a new password' })).toBeVisible();
  await expect(visitor.getByText(`Choose a new password for ${email}`)).toBeVisible();
  await visitor.getByLabel('New password', { exact: true }).fill('Chosen-pass-22');
  await visitor.getByLabel('Repeat new password').fill('Chosen-pass-22');
  await visitor.getByRole('button', { name: 'Set new password' }).click();
  await expect(visitor.getByText('Your password was changed')).toBeVisible();
  await expect(visitor).not.toHaveURL(/reset/);

  await signIn(visitor, { email, password: 'Chosen-pass-22' });
  await visitor.goto(url);
  await expect(visitor.getByRole('heading', { level: 1, name: 'Overview' })).toBeVisible();
  await context.close();
});
