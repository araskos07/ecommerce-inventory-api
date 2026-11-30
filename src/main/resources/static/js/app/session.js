// The signed-in person, their permissions and data several pages look up.
import { get } from './api.js';

export const session = {
  user: null,
  permissions: new Set(),
  rules: null,
};
export const can = (p) => session.permissions.has(p);

export async function rules() {
  if (!session.rules) session.rules = await get('/api/settings/approval-rules');
  return session.rules;
}

export const lookups = {
  categories: () => get('/api/categories'),
  products: async () => (await get('/api/products?size=500&sort=name_asc')).content,
  customers: () => get('/api/customers'),
};
