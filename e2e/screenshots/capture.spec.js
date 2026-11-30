// Captures every screenshot of README.md (docs/screenshots/en) and README.tr.md (docs/screenshots/tr) from a
// fresh demo stack; see "Regenerating screenshots" in the README. Headless Chromium only. The language is set
// through the app's own language switch, the browser clock stands still so "x min ago" reads the same in both
// languages, and every picture waits until the page has loaded its data, images, fonts and animations.
import { test, expect, request as http } from '@playwright/test';
import { mkdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const BASE = process.env.E2E_BASE_URL || 'http://localhost:8080';
// The second instance of the screenshots stack, outside demo mode, whose assistant talks to the model stub
const ASSISTANT_BASE = process.env.SCREENSHOTS_ASSISTANT_URL || 'http://localhost:8081';
const OUT = fileURLToPath(new URL('../../docs/screenshots/', import.meta.url));
const LANGS = ['en', 'tr'];
const QUALITY = 70;

const OWNER = { email: 'admin@ecommerce.local', password: 'Admin123!' };
const MANAGER = { email: 'manager@ecommerce.local', password: 'Manager123!' };
const WAREHOUSE = { email: 'warehouse@ecommerce.local', password: 'Warehouse123!' };
const SALES = { email: 'sales@ecommerce.local', password: 'Sales123!' };

const UA = {
  windows: 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36',
  edge: 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0',
  linux: 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36',
  mac: 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36',
  android: 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36',
  iphone: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1',
};
// 2880 × 1800 and 780 × 1688 pixels, as the images in the READMEs
const DESKTOP = { viewport: { width: 1440, height: 900 }, deviceScaleFactor: 2, userAgent: UA.windows };
const PHONE = { viewport: { width: 390, height: 844 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, userAgent: UA.android };

test.describe.configure({ mode: 'serial' });

// The moment the browser clock stands still at, a minute after the sign-ins below
let now;
// The order shown in its panel: the newest pending one without a cancellation request
let orderNumber;

/** Signs in through the API from a device of its own, so the security pages list a realistic team. */
async function signInFrom(account, ua, ok = true) {
  const api = await http.newContext({ baseURL: BASE, extraHTTPHeaders: { 'User-Agent': ua } });
  const res = await api.post('/api/auth/login', { data: account });
  expect(res.ok(), `sign-in of ${account.email}`).toBe(ok);
  const token = ok ? (await res.json()).token : null;
  return { api, token };
}

test.beforeAll(async () => {
  for (const lang of LANGS) mkdirSync(`${OUT}${lang}`, { recursive: true });
  // A short sign-in history: three failed attempts, then the team on their own devices
  for (const [account, ua] of [[{ email: 'boss@ecommerce.local', password: 'Boss123!' }, UA.edge], [{ ...MANAGER, password: 'Manager12' }, UA.mac], [{ ...SALES, password: 'Sales12!' }, UA.iphone]]) {
    await (await signInFrom(account, ua, false)).api.dispose();
  }
  const owner = await signInFrom(OWNER, UA.linux);
  const auth = { headers: { Authorization: `Bearer ${owner.token}` } };
  const pending = await (await owner.api.get('/api/approvals/pending-count', auth)).json();
  expect(pending.pending, 'a fresh demo database (docker compose down -v, then up)').toBeGreaterThanOrEqual(3);
  const waiting = await (await owner.api.get('/api/approvals?status=PENDING', auth)).json();
  const orders = await (await owner.api.get('/api/orders?status=PENDING&size=20&sort=created_desc', auth)).json();
  orderNumber = orders.content.map((o) => o.orderNumber).find((n) => !JSON.stringify(waiting).includes(n));
  for (const [account, ua] of [[MANAGER, UA.edge], [SALES, UA.iphone], [WAREHOUSE, UA.android]]) await (await signInFrom(account, ua)).api.dispose();
  await owner.api.dispose();
  now = Date.now() + 60_000;
});

/** A browser of its own with the clock standing still; it counts the API requests still in flight. */
async function openBrowser(browser, { phone = false, base = BASE } = {}) {
  const context = await browser.newContext({ ...(phone ? PHONE : DESKTOP), baseURL: base, locale: 'en-GB', timezoneId: 'UTC', colorScheme: 'dark' });
  const page = await context.newPage();
  await page.clock.setFixedTime(now);
  const pending = new Set();
  const problems = [];
  const api = (r) => new URL(r.url()).pathname.startsWith('/api/');
  // The sign-in page first asks whether a session is left to renew; without one that answer is a 401, whose body
  // the page never reads (so the request does not count as finished either)
  const renewal = (r) => new URL(r.url()).pathname === '/api/auth/session/refresh';
  const noSession = (r) => r.status() === 401 && renewal(r);
  page.on('request', (r) => { if (api(r)) pending.add(r); });
  page.on('requestfinished', (r) => pending.delete(r));
  // That unread answer is cut off when the page is opened again
  page.on('requestfailed', (r) => { pending.delete(r); if (api(r) && !renewal(r)) problems.push(`failed: ${r.url()}`); });
  page.on('response', (r) => {
    if (noSession(r)) pending.delete(r.request());
    else if (api(r.request()) && r.status() >= 400) problems.push(`${r.status()}: ${r.url()}`);
  });
  page.on('pageerror', (e) => problems.push(e.message));
  page.on('console', (m) => { if (m.type() === 'error' && !(m.text().includes('401') && m.text().includes('Failed to load resource'))) problems.push(m.text()); });
  page.idle = () => expect.poll(() => [...pending].map((r) => r.url()), { message: 'API requests still running' }).toEqual([]);
  page.problems = problems;
  return page;
}

/** Waits until nothing on the page is still loading or moving. */
async function settle(page) {
  await page.idle();
  await expect(page.locator('#view .skeleton, #drawer-body .skeleton, .assistant .skeleton')).toHaveCount(0);
  await page.evaluate(async () => {
    await document.fonts.ready;
    await Promise.all([...document.images].filter((i) => !i.complete).map((i) => new Promise((r) => { i.onload = r; i.onerror = r; })));
    await Promise.all(document.getAnimations().filter((a) => a.effect?.getTiming().iterations !== Infinity).map((a) => a.finished.catch(() => null)));
  });
  await page.idle();
  // No error message on screen, and the confirmation of a language change has gone
  await expect(page.locator('#toasts .toast.error')).toHaveCount(0);
  await expect(page.locator('#toasts .toast')).toHaveCount(0);
}

async function shoot(page, lang, name) {
  await settle(page);
  expect(page.problems, `problems before ${lang}/${name}`).toEqual([]);
  await page.screenshot({ path: `${OUT}${lang}/${name}.jpg`, type: 'jpeg', quality: QUALITY, animations: 'disabled', caret: 'hide' });
}

/** The sign-in page in the language picked on it, with the dark theme switched on there. */
async function signInPage(page, lang) {
  await page.goto('/');
  await page.locator('[data-lang-picker]').selectOption(lang);
  await expect(page.locator('html')).toHaveAttribute('lang', lang);
  // On a phone the theme button of the sign-in page sits under the form; there it is switched after signing in
  if (page.viewportSize().width < 800) return;
  if ((await page.locator('html').getAttribute('data-theme')) !== 'dark') await page.locator('[data-theme-toggle]').click();
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark');
}

async function signIn(page, account, lang) {
  await signInPage(page, lang);
  await page.locator('#f-email').fill(account.email);
  await page.locator('#f-password').fill(account.password);
  await page.locator('.login-form button[type=submit]').click();
  await expect(page.locator('#me-btn')).toBeVisible();
  await settle(page);
  await setTheme(page, 'dark');
}

/** Switches the language with the globe button in the top bar. */
async function switchLanguage(page, lang) {
  await go(page, 'dashboard');
  await page.locator('#lang-btn').click();
  await page.locator(`.lang-pop [data-lang="${lang}"]`).click();
  await expect(page.locator('html')).toHaveAttribute('lang', lang);
}

/** Opens a page afresh (no panel, menu or earlier state left) and waits for it. */
async function go(page, route) {
  await page.goto('about:blank');
  await page.goto(`/#/${route}`);
  await expect(page.locator('#view h1')).toBeVisible();
  await settle(page);
}

/** Switches the theme with the button in the top bar, or from the account menu where the bar has no room for it. */
async function setTheme(page, theme) {
  if ((await page.locator('html').getAttribute('data-theme')) !== theme) {
    if (await page.locator('#theme-btn').isVisible()) await page.locator('#theme-btn').click();
    else {
      await page.locator('#me-btn').click();
      await page.locator('[data-act=theme]').click();
      await page.keyboard.press('Escape');
    }
  }
  await expect(page.locator('html')).toHaveAttribute('data-theme', theme);
}

const drawer = (page) => page.locator('#drawer');
const row = (page, text) => page.locator('#view tbody tr.clickable').filter({ hasText: text }).first();

async function openTab(page, tab) {
  await drawer(page).locator(`#drawer-tabs button[data-tab="${tab}"]`).click();
  await expect(drawer(page).locator(`#drawer-tabs button[data-tab="${tab}"]`)).toHaveClass(/\bon\b/);
}

/** What the owner sees on a desktop, in the language currently chosen. */
async function ownerScenes(page, lang) {
  await go(page, 'dashboard');
  await shoot(page, lang, 'overview');

  await go(page, 'dashboard');
  await page.locator('#notif-btn').click();
  await expect(page.locator('.notif-pop li').first()).toBeVisible();
  await shoot(page, lang, 'notifications');

  await go(page, 'dashboard');
  await page.locator('#gsearch-input').click();
  await page.locator('#gsearch-input').pressSequentially('aero');
  await expect(page.locator('.search-pop li[data-i]')).toHaveCount(3);
  await shoot(page, lang, 'search');

  await go(page, 'dashboard');
  await page.locator('#view').press('?');
  await expect(page.locator('.help [role=dialog]')).toBeVisible();
  await shoot(page, lang, 'shortcuts');

  await go(page, 'orders');
  await shoot(page, lang, 'orders');

  await go(page, 'orders');
  await row(page, orderNumber).click();
  await expect(drawer(page).locator('[data-complete]')).toBeVisible();
  await shoot(page, lang, 'order');

  await go(page, 'orders');
  await page.locator('#view [data-new]').click();
  await expect(drawer(page).locator('#f-customerId')).toBeFocused();
  await shoot(page, lang, 'new-order');

  await go(page, 'customers');
  await row(page, 'Emre Kaya').click();
  await openTab(page, 'orders');
  await expect(drawer(page).locator('[data-order]').first()).toBeVisible();
  await shoot(page, lang, 'customer-detail');

  for (const [tab, name] of [['levels', 'stock'], ['map', 'stock-map'], ['movements', 'stock-history']]) {
    await go(page, 'stock');
    await page.locator(`#view [data-tab="${tab}"]`).click();
    await expect(page.locator(`#view [data-tab="${tab}"]`)).toHaveClass(/\bon\b/);
    await shoot(page, lang, name);
  }

  await go(page, 'purchases');
  await shoot(page, lang, 'purchases');

  await go(page, 'products');
  await setTheme(page, 'light');
  await shoot(page, lang, 'products');
  await setTheme(page, 'dark');

  await go(page, 'products');
  await row(page, 'PHN-NX1-128').click();
  await openTab(page, 'prices');
  await expect(drawer(page).locator('tbody tr').nth(1)).toBeVisible();
  await shoot(page, lang, 'product-price-history');

  for (const [route, name] of [['categories', 'categories'], ['approvals', 'approvals'], ['console', 'console'], ['team', 'team'],
    ['rules', 'approval-rules'], ['audit', 'audit'], ['security', 'security']]) {
    await go(page, route);
    await shoot(page, lang, name);
  }

  await go(page, 'security');
  await page.locator('#me-btn').click();
  await page.locator('[data-act=profile]').click();
  await expect(drawer(page)).toBeVisible();
  await shoot(page, lang, 'my-account');

  await go(page, 'customers');
  await setTheme(page, 'light');
  await page.locator('#lang-btn').click();
  await expect(page.locator('.lang-pop')).toBeVisible();
  await shoot(page, lang, 'languages');
  await page.keyboard.press('Escape');

  await go(page, 'reports');
  await page.locator('#view [data-preset="90"]').click();
  await expect(page.locator('#view [data-preset="90"]')).toHaveClass(/\bon\b/);
  await shoot(page, lang, 'reports-light');
  await setTheme(page, 'dark');
}

/** The warehouse: its overview, and a delivery above the approval limit about to be sent for approval. */
async function warehouseScenes(page, lang) {
  await go(page, 'dashboard');
  await shoot(page, lang, 'warehouse-view');

  await go(page, 'purchases');
  await page.locator('#view [data-new]').click();
  const form = drawer(page);
  await form.locator('#f-supplierName').fill('TechSource Distribution');
  const day = new Date(now).toISOString().slice(0, 10).replaceAll('-', '');
  await form.locator('#f-invoiceNumber').fill(`INV-${day}-512`);
  const product = form.locator('[data-product-input]');
  await product.fill('Nova X1 Pro Smartphone 256 GB');
  await product.press('Enter');
  await expect(product).toHaveValue('Nova X1 Pro Smartphone 256 GB');
  await form.locator('[data-qty]').fill('6');
  await expect(form.locator('[data-hint]')).not.toBeEmpty();
  await form.locator('#f-note').focus();
  await shoot(page, lang, 'receive-goods');
}

/** The owner on a phone. */
async function phoneScenes(page, lang) {
  await go(page, 'dashboard');
  await shoot(page, lang, 'mobile');

  await go(page, 'orders');
  await shoot(page, lang, 'mobile-orders');

  await go(page, 'orders');
  await page.locator('#menu-toggle').click();
  await expect(page.locator('body')).toHaveClass(/\bnav-open\b/);
  await shoot(page, lang, 'mobile-menu');

  await go(page, 'orders');
  await row(page, orderNumber).click();
  await expect(drawer(page).locator('[data-complete]')).toBeVisible();
  await shoot(page, lang, 'mobile-order');

  await go(page, 'security');
  await shoot(page, lang, 'mobile-security');
}

/** The assistant answering a question about low stock, beside the stock page. */
async function assistantScene(page, lang, name) {
  await go(page, 'stock');
  await page.locator('#assistant-btn').click();
  await expect(page.locator('#assistant')).toBeVisible();
  await page.locator('#assistant [data-suggest]').first().click();
  await expect(page.locator('#assistant .from-assistant .md table')).toBeVisible();
  await expect(page.locator('#assistant [data-log]')).toHaveAttribute('aria-busy', 'false');
  await shoot(page, lang, name);
}

test('sign-in page', async ({ browser }) => {
  const page = await openBrowser(browser);
  for (const lang of LANGS) {
    await signInPage(page, lang);
    await page.locator('#f-email').focus();
    await shoot(page, lang, 'sign-in');
  }
  await page.context().close();
});

test('owner on a desktop', async ({ browser }) => {
  const page = await openBrowser(browser);
  await signIn(page, OWNER, 'en');
  await ownerScenes(page, 'en');
  await switchLanguage(page, 'tr');
  await ownerScenes(page, 'tr');
  await page.context().close();
});

test('warehouse on a desktop', async ({ browser }) => {
  const page = await openBrowser(browser);
  await signIn(page, WAREHOUSE, 'en');
  await warehouseScenes(page, 'en');
  await switchLanguage(page, 'tr');
  await warehouseScenes(page, 'tr');
  await page.context().close();
});

test('owner on a phone', async ({ browser }) => {
  const page = await openBrowser(browser, { phone: true });
  await signIn(page, OWNER, 'en');
  await phoneScenes(page, 'en');
  await switchLanguage(page, 'tr');
  await phoneScenes(page, 'tr');
  await page.context().close();
});

test('assistant', async ({ browser }) => {
  for (const lang of LANGS) {
    for (const phone of [false, true]) {
      // A conversation of its own per language, so the question is asked in that language
      const page = await openBrowser(browser, { phone, base: ASSISTANT_BASE });
      await signIn(page, MANAGER, lang);
      await assistantScene(page, lang, phone ? 'mobile-assistant' : 'assistant');
      await page.context().close();
    }
  }
});
