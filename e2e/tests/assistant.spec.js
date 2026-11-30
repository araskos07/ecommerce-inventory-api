// Without a model provider (and always in demo mode) the assistant does not exist in the interface
import { test, expect } from '@playwright/test';
import { MANAGER } from '../support/accounts.js';
import { signIn } from '../support/app.js';
import { apiAs } from '../support/api.js';

test('the assistant panel stays hidden when no provider is configured', async ({ page, request }) => {
  const status = await (await apiAs(request, MANAGER)).get('/api/assistant/status');
  expect(status.available).toBe(false);

  await signIn(page, MANAGER);
  const button = page.getByRole('button', { name: 'Assistant', includeHidden: true });
  await expect(button).toHaveCount(1);
  await expect(button).toBeHidden();
  await page.keyboard.press('Control+j');
  await expect(page.getByRole('dialog', { name: 'Assistant' })).toBeHidden();
  await page.keyboard.press('?');
  await expect(page.getByRole('dialog', { name: 'Keyboard shortcuts' })).toBeVisible();
  await expect(page.getByRole('dialog', { name: 'Keyboard shortcuts' })).not.toContainText('Ask the assistant');
});
