// A delivery worth more than the approval limit is held until a manager approves it
import { test, expect } from '@playwright/test';
import { MANAGER, WAREHOUSE, unique } from '../support/accounts.js';
import { signedInPage, pickProduct, toast } from '../support/app.js';
import { apiAs } from '../support/api.js';

test('a purchase above the approval limit waits for a manager and then enters stock', async ({ browser, request }) => {
  const rules = await (await apiAs(request, MANAGER)).get('/api/settings/approval-rules');
  const supplier = `E2E Supplier ${unique()}`;

  const warehouse = await signedInPage(browser, WAREHOUSE);
  await warehouse.goto('/#/purchases');
  await warehouse.getByRole('button', { name: 'Receive goods' }).click();
  const panel = warehouse.getByRole('dialog', { name: 'Receive goods' });
  await expect(panel).toContainText('are held until a manager approves them');
  await panel.getByLabel('Supplier').fill(supplier);
  await pickProduct(panel, 'Flex Yoga Mat');
  const unitCost = 20;
  await panel.getByLabel('Unit cost').fill(String(unitCost));
  await panel.getByLabel('Quantity').fill(String(Math.ceil(Number(rules.purchaseThreshold) / unitCost) + 5));
  await expect(panel).toContainText('Over the limit: this goes to a manager');
  await panel.getByRole('button', { name: 'Send for approval' }).click();
  await expect(toast(warehouse, `Purchase from ${supplier} sent for approval`)).toBeVisible();

  await warehouse.getByRole('searchbox', { name: 'Search purchases' }).fill(supplier);
  await expect(warehouse.getByRole('row', { name: new RegExp(supplier) })).toContainText('Awaiting approval');

  const manager = await signedInPage(browser, MANAGER);
  await manager.goto('/#/approvals');
  const row = manager.getByRole('row', { name: new RegExp(supplier) });
  await row.getByRole('button', { name: 'Approve' }).click();
  await expect(toast(manager, /^Approved:/)).toBeVisible();

  await warehouse.reload();
  await warehouse.getByRole('searchbox', { name: 'Search purchases' }).fill(supplier);
  await expect(warehouse.getByRole('row', { name: new RegExp(supplier) })).toContainText('Received');
  await warehouse.context().close();
  await manager.context().close();
});
