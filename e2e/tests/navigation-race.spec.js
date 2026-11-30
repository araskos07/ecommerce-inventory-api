// A page whose data arrives after the person has moved on must not draw over the page they moved to
import { test, expect } from '@playwright/test';
import { MANAGER, WAREHOUSE, unique } from '../support/accounts.js';
import { apiAs, ensureStock } from '../support/api.js';
import { openOrder, pickProduct, signIn, toast, trackRequests } from '../support/app.js';

/** Holds the answers to requests matching `pattern` until the returned function is called. */
async function holdResponses(page, pattern) {
  let release;
  const held = new Promise((resolve) => { release = resolve; });
  await page.route(pattern, async (route) => { await held; await route.continue(); });
  return () => release();
}

const go = (page, hash) => page.evaluate((h) => { location.hash = h; }, hash);

test('a control of the page being left cannot cancel the navigation to the next page', async ({ page }) => {
  await signIn(page, MANAGER);
  const settled = trackRequests(page);
  await go(page, '#/orders');
  await expect(page.getByRole('heading', { level: 1, name: 'Orders' })).toBeVisible();
  await settled();

  // Products waits for its categories; meanwhile a filter of the orders page is clicked. The page may already have
  // taken the filter off the screen, so the click goes to the button found before leaving (a click that lands
  // just as the view changes)
  const filter = await page.getByRole('button', { name: 'Pending', exact: true }).elementHandle();
  const release = await holdResponses(page, /\/api\/categories/);
  const loading = page.waitForRequest(/\/api\/categories/);
  await page.getByRole('navigation').getByRole('link', { name: 'Products', exact: true }).click();
  await loading;
  await filter.evaluate((button) => button.click());
  release();
  await settled();

  await expect(page).toHaveURL(/#\/products$/);
  await expect(page.getByRole('heading', { level: 1, name: 'Products' })).toBeVisible();
  await expect(page.getByRole('heading', { level: 1, name: 'Orders' })).toHaveCount(0);
});

test('a control of the page being left draws nothing while the next page loads', async ({ page }) => {
  await signIn(page, MANAGER);
  const settled = trackRequests(page);
  await go(page, '#/orders');
  await expect(page.getByRole('heading', { level: 1, name: 'Orders' })).toBeVisible();
  await settled();

  // Customers draws its page at once and waits for its rows; the stale orders filter is clicked meanwhile
  const filter = await page.getByRole('button', { name: 'Pending', exact: true }).elementHandle();
  const release = await holdResponses(page, /\/api\/customers/);
  const loading = page.waitForRequest(/\/api\/customers/);
  await page.getByRole('navigation').getByRole('link', { name: 'Customers', exact: true }).click();
  await loading;
  await filter.evaluate((button) => button.click());
  release();
  await settled();

  await expect(page).toHaveURL(/#\/customers$/);
  await expect(page.getByRole('heading', { level: 1, name: 'Customers' })).toBeVisible();
  await expect(page.getByRole('heading', { level: 1, name: 'Orders' })).toHaveCount(0);
  await expect(page.getByRole('columnheader', { name: 'Lifetime value' })).toBeVisible();
});

test('a search typed just before leaving does not fill the next page', async ({ page }) => {
  await signIn(page, MANAGER);
  const settled = trackRequests(page);
  await go(page, '#/customers');
  await expect(page.getByRole('columnheader', { name: 'Lifetime value' })).toBeVisible();
  await settled();

  // The search waits a moment before filtering; the clock stands still until the orders page is fully on screen
  await page.clock.install();
  await page.clock.pauseAt(Date.now() + 1000);
  await page.getByRole('searchbox', { name: 'Search customers' }).fill('a');
  await go(page, '#/orders');
  await expect(page.getByRole('columnheader', { name: 'Units' })).toBeVisible();
  await settled();
  await page.clock.runFor(1000);
  await settled();

  await expect(page.getByRole('heading', { level: 1, name: 'Orders' })).toBeVisible();
  await expect(page.getByRole('columnheader', { name: 'Units' })).toBeVisible();
  await expect(page.getByRole('columnheader', { name: 'Lifetime value' })).toHaveCount(0);
});

for (const [next, heading] of [['dashboard', 'Overview'], ['customers', 'Customers']]) {
  test(`leaving the orders page for ${next} before the order list arrives`, async ({ page }) => {
    await signIn(page, MANAGER);
    const errors = [];
    page.on('pageerror', (e) => errors.push(e.message));
    page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()); });
    const settled = trackRequests(page);

    const release = await holdResponses(page, /\/api\/orders\?/);
    await go(page, '#/orders');
    await expect(page.getByRole('heading', { level: 1, name: 'Orders' })).toBeVisible();
    await go(page, `#/${next}`);
    await expect(page.getByRole('heading', { level: 1, name: heading })).toBeVisible();
    // Customers has a list of its own; the late order list must not land in it
    if (next === 'customers') await expect(page.getByRole('columnheader', { name: 'Lifetime value' })).toBeVisible();

    const late = page.waitForResponse(/\/api\/orders\?/);
    release();
    await late;
    await settled();

    await expect(page.getByRole('heading', { level: 1, name: heading })).toBeVisible();
    await expect(page.getByText('Could not load this page')).toHaveCount(0);
    await expect(page.getByRole('columnheader', { name: 'Units' })).toHaveCount(0);
    expect(errors).toEqual([]);
  });
}

// Work that waits on the server must not take the person somewhere else, draw their page again or close the panel
// they opened, once they have moved on (the back button, a shortcut) before its answer arrives

const PRODUCT = { name: 'Flex Yoga Mat', sku: 'SPT-YOG-MAT' };
// A small valid PNG for the photo upload
const PIXEL = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==', 'base64');
// The badge counts in the header refresh on their own; nothing else may be fetched after a late answer
const COUNTS = /^\/api\/(notifications|approvals\/pending-count)$/;

/** Where the person goes while the answer is held: a page with a list, whose first record they open. */
const CUSTOMERS = { hash: '#/customers', heading: 'Customers', field: 'First name' };
const PRODUCTS = { hash: '#/products', heading: 'Products', field: 'SKU' };

/** Holds the answers to `method` requests whose path matches `path` until `release` is called. */
async function holdRequests(page, method, path) {
  let release;
  const held = new Promise((resolve) => { release = resolve; });
  const matches = (request) => request.method() === method && path.test(new URL(request.url()).pathname);
  await page.route((url) => path.test(url.pathname), async (route) => {
    if (matches(route.request())) await held;
    await route.continue();
  });
  return { matches, release: () => release() };
}

/**
 * Starts the work with `start`, holds its answer while the person goes to another page and opens its first record,
 * then lets the answer through. A toast may still report the work, but the person stays on the page they went to,
 * with the panel they opened, and nothing there is fetched or drawn again.
 */
async function leaveWhileWaiting(page, { method, path, start, done, away = CUSTOMERS }) {
  const settled = trackRequests(page);
  const fetched = [];
  page.on('request', (r) => { if (r.method() === 'GET' && new URL(r.url()).pathname.startsWith('/api/')) fetched.push(new URL(r.url()).pathname); });
  const hold = await holdRequests(page, method, path);
  const sent = page.waitForRequest(hold.matches);
  await start();
  await sent;

  await go(page, away.hash);
  await expect(page.getByRole('heading', { level: 1, name: away.heading, exact: true })).toBeVisible();
  await page.locator('#view tbody tr.clickable').first().click();
  const panel = page.getByRole('dialog');
  await expect(panel.getByLabel(away.field, { exact: true })).toBeVisible();
  const title = await page.locator('#drawer-title').textContent();
  const before = fetched.length;

  // What the work shows when it is done is awaited from before its answer, so it cannot be missed
  const answered = page.waitForResponse((r) => hold.matches(r.request()));
  const finished = done();
  hold.release();
  await answered;
  await finished;
  await settled();

  await expect(page).toHaveURL(new RegExp(`${away.hash}$`));
  await expect(page.getByRole('heading', { level: 1, name: away.heading, exact: true })).toBeVisible();
  await expect(panel).toBeVisible();
  await expect(page.locator('#drawer-title')).toHaveText(title);
  expect(fetched.slice(before).filter((p) => !COUNTS.test(p))).toEqual([]);
}

/** A customer of its own with one address, so the tests leave the demo customers as they are. */
async function freshCustomer(api) {
  const id = unique();
  const customer = await api.post('/api/customers', { firstName: 'Nora', lastName: `Wait ${id}`, email: `nora.${id}@example.com`, phone: null });
  const address = await api.post(`/api/customers/${customer.id}/addresses`, { title: 'Home', addressLine: 'Prosta 1', city: 'Warsaw', postalCode: '00-001', country: 'Poland', district: null });
  return { ...customer, addressId: address.id };
}

async function pendingOrder(api) {
  const customer = await freshCustomer(api);
  const stock = await ensureStock(api, PRODUCT.sku, 10);
  return api.post('/api/orders', { customerId: customer.id, addressId: customer.addressId, note: null, items: [{ productId: stock.productId, quantity: 1 }] });
}

const freshProduct = (api) => api.post('/api/products', { name: `Wait Lamp ${unique()}`, sku: `WAIT-${unique()}`, description: null, categoryId: null, price: 19.99, lowStockThreshold: 2 });

async function openCustomer(page, customer) {
  await go(page, '#/customers');
  await page.getByRole('searchbox', { name: 'Search customers' }).fill(customer.email);
  await page.getByRole('row', { name: new RegExp(customer.email) }).click();
  const panel = page.getByRole('dialog', { name: customer.fullName });
  await expect(panel.getByLabel('First name', { exact: true })).toBeVisible();
  return panel;
}

async function openProduct(page, product) {
  await go(page, '#/products');
  await page.getByRole('searchbox', { name: 'Search products' }).fill(product.sku);
  await page.getByRole('row', { name: new RegExp(product.sku) }).click();
  const panel = page.getByRole('dialog', { name: product.name });
  await expect(panel.getByLabel('SKU', { exact: true })).toBeVisible();
  return panel;
}

test('a new order created after the person moved on leaves them where they went', async ({ page, request }) => {
  await ensureStock(await apiAs(request, MANAGER), PRODUCT.sku, 10);
  await signIn(page, MANAGER);
  await go(page, '#/orders');
  await page.getByRole('button', { name: 'New order' }).click();
  const form = page.getByRole('dialog', { name: 'New order' });
  await form.getByLabel('Customer').selectOption({ index: 1 });
  await expect(form.getByLabel('Ship to').locator('option').first()).not.toHaveText(/Choose a customer first/);
  await pickProduct(form, PRODUCT.name);
  await leaveWhileWaiting(page, {
    method: 'POST', path: /^\/api\/orders$/,
    start: () => form.getByRole('button', { name: 'Create order' }).click(),
    done: () => expect(toast(page, /created for/)).toBeVisible(),
  });
});

test('a notification opened while it is marked as read does not pull the person back to its link', async ({ page, request }) => {
  // A change above the warehouse's limit asks the managers for approval, which notifies them. A product of its own
  // has no other request waiting, which would block a second one
  const manager = await apiAs(request, MANAGER);
  const rules = await manager.get('/api/settings/approval-rules');
  const product = await freshProduct(manager);
  await (await apiAs(request, WAREHOUSE)).post('/api/stock/adjustments', { productId: product.id, quantityChange: rules.stockAdjustmentThreshold + 1, reason: `Count ${unique()}` });

  await signIn(page, MANAGER);
  await page.getByRole('button', { name: /^Notifications/ }).click();
  const unread = page.locator('.notif-pop li.unread').filter({ hasText: 'needs your approval' }).first();
  await leaveWhileWaiting(page, {
    method: 'POST', path: /^\/api\/notifications\/\d+\/read$/,
    start: () => unread.click(),
    // Marking it read refreshes the badge in the header
    done: () => page.waitForRequest((r) => new URL(r.url()).pathname === '/api/notifications'),
  });
});

test('a stock adjustment saved after the person moved on leaves their page alone', async ({ page }) => {
  await signIn(page, MANAGER);
  await go(page, '#/stock');
  await page.getByRole('button', { name: 'Adjust stock' }).click();
  const form = page.getByRole('dialog', { name: 'Adjust stock' });
  await pickProduct(form, PRODUCT.name);
  await form.getByLabel('Quantity change').fill('1');
  await form.getByLabel('Reason').fill('Recount');
  await leaveWhileWaiting(page, {
    method: 'POST', path: /^\/api\/stock\/adjustments$/,
    start: () => form.getByRole('button', { name: 'Save adjustment' }).click(),
    done: () => expect(toast(page, /on hand$/)).toBeVisible(),
  });
});

test('a delivery saved after the person moved on leaves their page alone', async ({ page }) => {
  await signIn(page, MANAGER);
  await go(page, '#/purchases');
  await page.getByRole('button', { name: 'Receive goods' }).click();
  const form = page.getByRole('dialog', { name: 'Receive goods' });
  await form.getByLabel('Supplier').fill(`Wait Supplier ${unique()}`);
  await pickProduct(form, PRODUCT.name);
  await form.getByLabel('Unit cost').fill('5');
  await form.getByLabel('Quantity').fill('1');
  await leaveWhileWaiting(page, {
    method: 'POST', path: /^\/api\/purchases$/,
    start: () => form.getByRole('button', { name: 'Save purchase' }).click(),
    done: () => expect(toast(page, /^Received:/)).toBeVisible(),
  });
});

test('an order cancelled after the person moved on leaves their page alone', async ({ page, request }) => {
  const order = await pendingOrder(await apiAs(request, MANAGER));
  await signIn(page, MANAGER);
  const panel = await openOrder(page, order.orderNumber);
  await panel.getByRole('button', { name: 'Cancel order' }).click();
  await panel.getByRole('textbox', { name: 'Reason' }).fill('Customer changed their mind');
  await leaveWhileWaiting(page, {
    method: 'POST', path: /^\/api\/orders\/\d+\/cancel$/,
    start: () => panel.locator('[data-confirm]').getByRole('button', { name: 'Cancel order' }).click(),
    done: () => expect(toast(page, `${order.orderNumber} cancelled`)).toBeVisible(),
  });
});

test('an order shipped after the person moved on leaves their page alone', async ({ page, request }) => {
  const order = await pendingOrder(await apiAs(request, MANAGER));
  await signIn(page, MANAGER);
  const panel = await openOrder(page, order.orderNumber);
  await leaveWhileWaiting(page, {
    method: 'POST', path: /^\/api\/orders\/\d+\/complete$/,
    start: () => panel.getByRole('button', { name: 'Mark as shipped' }).click(),
    done: () => expect(toast(page, `${order.orderNumber} marked as shipped`)).toBeVisible(),
  });
});

test('a customer saved after the person moved on leaves their page alone', async ({ page, request }) => {
  const customer = await freshCustomer(await apiAs(request, MANAGER));
  await signIn(page, MANAGER);
  const panel = await openCustomer(page, customer);
  await leaveWhileWaiting(page, {
    method: 'PUT', path: /^\/api\/customers\/\d+$/, away: PRODUCTS,
    start: () => panel.getByRole('button', { name: 'Save changes' }).click(),
    done: () => expect(toast(page, `${customer.fullName} saved`)).toBeVisible(),
  });
});

test('an address added after the person moved on does not reopen the customer', async ({ page, request }) => {
  const customer = await freshCustomer(await apiAs(request, MANAGER));
  await signIn(page, MANAGER);
  const panel = await openCustomer(page, customer);
  await panel.getByLabel('Label').fill('Office');
  await panel.getByLabel('City').fill('Krakow');
  await panel.getByLabel('Street and number').fill('Dluga 2');
  await leaveWhileWaiting(page, {
    method: 'POST', path: /^\/api\/customers\/\d+\/addresses$/, away: PRODUCTS,
    start: () => panel.getByRole('button', { name: 'Add address' }).click(),
    done: () => expect(toast(page, 'Address added')).toBeVisible(),
  });
});

test('a product saved after the person moved on leaves their page alone', async ({ page, request }) => {
  const product = await freshProduct(await apiAs(request, MANAGER));
  await signIn(page, MANAGER);
  const panel = await openProduct(page, product);
  await leaveWhileWaiting(page, {
    method: 'PUT', path: /^\/api\/products\/\d+$/,
    start: () => panel.getByRole('button', { name: 'Save changes' }).click(),
    done: () => expect(toast(page, `${product.name} saved`)).toBeVisible(),
  });
});

test('a product photo uploaded after the person moved on does not reopen the product', async ({ page, request }) => {
  const product = await freshProduct(await apiAs(request, MANAGER));
  await signIn(page, MANAGER);
  const panel = await openProduct(page, product);
  await leaveWhileWaiting(page, {
    method: 'POST', path: /^\/api\/products\/\d+\/image$/,
    start: () => panel.locator('[data-photo]').setInputFiles({ name: 'lamp.png', mimeType: 'image/png', buffer: PIXEL }),
    done: () => expect(toast(page, 'Photo uploaded')).toBeVisible(),
  });
});

test('a category deleted after the person moved on leaves their page alone', async ({ page, request }) => {
  const category = await (await apiAs(request, MANAGER)).post('/api/categories', { name: `Wait Shelf ${unique()}`, description: null, parentId: null });
  await signIn(page, MANAGER);
  await go(page, '#/categories');
  await page.getByRole('button', { name: `Edit ${category.name}` }).click();
  const panel = page.getByRole('dialog', { name: `Edit ${category.name}` });
  await panel.getByRole('button', { name: 'Delete', exact: true }).click();
  await leaveWhileWaiting(page, {
    method: 'DELETE', path: /^\/api\/categories\/\d+$/,
    start: () => panel.getByRole('button', { name: 'Delete category' }).click(),
    done: () => expect(toast(page, `${category.name} deleted`)).toBeVisible(),
  });
});
