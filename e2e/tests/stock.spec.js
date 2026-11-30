// The stock adjustment panel previews the level the change leads to
import { test, expect } from '@playwright/test';
import { MANAGER } from '../support/accounts.js';
import { signIn, pickProduct } from '../support/app.js';

test('the adjustment panel shows the stock after the change as it is typed', async ({ page }) => {
  await signIn(page, MANAGER);
  await page.evaluate(() => { location.hash = '#/stock'; });
  await page.getByRole('button', { name: 'Adjust stock' }).click();
  const panel = page.getByRole('dialog', { name: 'Adjust stock' });
  await expect(panel).toContainText('Choose a product');
  await pickProduct(panel, 'Flex Yoga Mat');
  const quantity = panel.getByLabel('Quantity change');
  await quantity.fill('-100000');
  const preview = panel.locator('[data-result]');
  await expect(preview).toContainText(/^\d+ → \s*-\d+\s* on hand$/);
  await expect(preview.locator('strong.danger-text')).toHaveCount(1);
  await quantity.fill('3');
  await expect(preview.locator('strong.danger-text')).toHaveCount(0);
  await expect(preview.locator('strong')).toHaveText(/^\s*\d+\s*$/);
});
