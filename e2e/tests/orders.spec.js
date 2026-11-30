// Sales takes orders, the warehouse ships them, a cancellation by sales waits for a manager's approval
import { test, expect } from '@playwright/test';
import { MANAGER, WAREHOUSE, SALES } from '../support/accounts.js';
import { signedInPage, pickProduct, toast, openOrder } from '../support/app.js';
import { apiAs, ensureStock } from '../support/api.js';

const PRODUCT = { name: 'Flex Yoga Mat', sku: 'SPT-YOG-MAT' };

/** Creates a one-line order through the "New order" panel and returns its number. */
async function createOrder(page) {
  await page.goto('/#/orders');
  await page.getByRole('button', { name: 'New order' }).click();
  const panel = page.getByRole('dialog', { name: 'New order' });
  await panel.getByLabel('Customer').selectOption({ index: 1 });
  await expect(panel.getByLabel('Ship to').locator('option').first()).not.toHaveText(/Choose a customer first/);
  await pickProduct(panel, PRODUCT.name);
  const response = page.waitForResponse((r) => r.request().method() === 'POST' && new URL(r.url()).pathname === '/api/orders');
  await panel.getByRole('button', { name: 'Create order' }).click();
  const { orderNumber } = await (await response).json();
  await expect(toast(page, `${orderNumber} created for`)).toBeVisible();
  await expect(panel).toBeHidden();
  return orderNumber;
}

test('an order is shipped, and a cancellation by sales is approved by a manager', async ({ browser, request }) => {
  await ensureStock(await apiAs(request, MANAGER), PRODUCT.sku, 10);

  const sales = await signedInPage(browser, SALES);
  const shipped = await createOrder(sales);
  const cancelled = await createOrder(sales);

  // Sales may only ask for a cancellation; the order stays pending with its stock reserved
  let panel = await openOrder(sales, cancelled);
  await panel.getByRole('button', { name: 'Request cancellation' }).click();
  await panel.getByRole('textbox', { name: /Reason/ }).fill('Customer changed their mind');
  await panel.getByRole('button', { name: 'Send request' }).click();
  await expect(toast(sales, /Sent to a manager for approval/)).toBeVisible();
  await expect(sales.getByRole('row', { name: new RegExp(cancelled) })).toContainText('Pending');

  // The warehouse ships the first order; the second cannot be shipped while its cancellation waits
  const warehouse = await signedInPage(browser, WAREHOUSE);
  panel = await openOrder(warehouse, shipped);
  await panel.getByRole('button', { name: 'Mark as shipped' }).click();
  await expect(toast(warehouse, `${shipped} marked as shipped`)).toBeVisible();
  await expect(warehouse.getByRole('row', { name: new RegExp(shipped) })).toContainText('Shipped');
  panel = await openOrder(warehouse, cancelled);
  await panel.getByRole('button', { name: 'Mark as shipped' }).click();
  await expect(warehouse.locator('#toasts .toast.error')).toBeVisible();

  // A manager approves the request, which cancels the order and returns its stock
  const manager = await signedInPage(browser, MANAGER);
  await manager.goto('/#/approvals');
  await expect(manager.getByRole('heading', { level: 1, name: 'Approvals' })).toBeVisible();
  const request_ = manager.getByRole('row', { name: new RegExp(cancelled) });
  await request_.getByRole('textbox', { name: 'Decision note' }).fill('Fine, cancel it');
  await request_.getByRole('button', { name: 'Approve' }).click();
  await expect(toast(manager, /^Approved:/)).toBeVisible();

  await openOrder(sales, cancelled);
  await expect(sales.getByRole('dialog', { name: cancelled })).toContainText('Cancelled, stock returned');
  for (const page of [sales, warehouse, manager]) await page.context().close();
});
