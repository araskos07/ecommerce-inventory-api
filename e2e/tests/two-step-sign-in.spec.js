// An owner account other than the shared demo owner has to use two-step sign-in, also in demo mode
import { test, expect } from '@playwright/test';
import { OWNER, unique } from '../support/accounts.js';
import { signIn, submitSignIn, signOut, openPage, toast } from '../support/app.js';
import { totp, stepAt } from '../support/totp.js';

test('a new owner enrols an authenticator at the first sign-in and needs a code afterwards', async ({ browser, page }) => {
  const owner = { email: `owner-${unique()}@e2e.local`, password: `Owner-${unique()}-pass` };

  // The demo owner adds a second owner
  await signIn(page, OWNER);
  await page.getByRole('link', { name: 'Owner console' }).click();
  await openPage(page, 'Team & roles');
  await page.getByRole('button', { name: 'Add owner' }).click();
  const form = page.getByRole('dialog', { name: 'Add team member' });
  await form.getByLabel('First name').fill('Second');
  await form.getByLabel('Last name').fill('Owner');
  await form.getByLabel('Work email').fill(owner.email);
  await expect(form.getByLabel('Role')).toHaveValue('OWNER');
  await form.getByLabel('Starting password').fill(owner.password);
  await form.getByRole('button', { name: 'Add to the team' }).click();
  await expect(toast(page, 'Second Owner added as Owner')).toBeVisible();

  // First sign-in: the password is right, so the authenticator is set up with the key shown on the page
  const context = await browser.newContext();
  const second = await context.newPage();
  await submitSignIn(second, owner);
  await expect(second.getByRole('heading', { name: 'Set up two-step sign-in' })).toBeVisible();
  const secret = (await second.getByRole('code').textContent()).replace(/\s/g, '');
  expect(secret).toMatch(/^[A-Z2-7]{32}$/);
  let step = stepAt();
  await second.getByLabel('Code from the app').fill(totp(secret, step));
  await second.getByRole('button', { name: 'Turn on and sign in' }).click();
  await expect(second.getByRole('heading', { name: 'Save your recovery codes' })).toBeVisible();
  await expect(second.getByRole('listitem')).toHaveCount(10);
  await second.getByRole('button', { name: 'I have saved them' }).click();
  await expect(second.getByRole('link', { name: 'Owner console' })).toBeVisible();
  await signOut(second);

  // Next sign-in: password, then a code. The code just used is refused (no replay); the server accepts one step
  // ahead, so the next step's code works without waiting for the clock.
  await submitSignIn(second, owner);
  await expect(second.getByRole('heading', { name: 'Two-step sign-in' })).toBeVisible();
  await second.getByLabel('Code', { exact: true }).fill(totp(secret, step));
  await second.getByRole('button', { name: 'Verify' }).click();
  await expect(second.locator('#toasts')).toContainText(/code/i);
  step = Math.max(step + 1, stepAt());
  await second.getByLabel('Code', { exact: true }).fill(totp(secret, step));
  await second.getByRole('button', { name: 'Verify' }).click();
  await expect(second.getByRole('button', { name: 'Your account' })).toBeVisible();
  await second.getByRole('link', { name: 'Owner console' }).click();
  await expect(second.getByRole('heading', { level: 1, name: 'Console overview' })).toBeVisible();
  await context.close();
});
