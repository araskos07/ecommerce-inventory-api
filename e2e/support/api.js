// Direct API calls for test setup, so a flow does not depend on what earlier runs left in the shared database
import { expect } from '@playwright/test';

export async function apiAs(request, account) {
  const login = await request.post('/api/auth/login', { data: { email: account.email, password: account.password } });
  expect(login.ok(), `sign-in of ${account.email}`).toBeTruthy();
  const { token } = await login.json();
  const headers = { Authorization: `Bearer ${token}` };
  const call = async (method, url, data) => {
    const res = await request.fetch(url, { method, headers, data });
    expect(res.ok(), `${method} ${url}: ${res.status()}`).toBeTruthy();
    return res.status() === 204 ? null : res.json();
  };
  return { get: (url) => call('GET', url), post: (url, data) => call('POST', url, data), put: (url, data) => call('PUT', url, data) };
}

/** Tops up a product's stock to at least `minimum` units (the account must act without approval). */
export async function ensureStock(api, sku, minimum) {
  const page = await api.get(`/api/stock?search=${encodeURIComponent(sku)}&size=5`);
  const row = page.content.find((s) => s.sku === sku);
  expect(row, `stock row of ${sku}`).toBeTruthy();
  if (row.quantity < minimum) {
    await api.post('/api/stock/adjustments', { productId: row.productId, quantityChange: minimum - row.quantity, reason: 'End-to-end test restock' });
  }
  return row;
}
