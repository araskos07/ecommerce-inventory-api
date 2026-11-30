// The global search in the header: pages, actions and records from the server.
import { get } from './api.js';
import { $, $$ } from './dom.js';
import { t } from './format.js';
import { debounce, esc } from './helpers.js';
import { I } from './icons.js';
import { CONSOLE_NAV, FLOOR_NAV } from './nav.js';
import { newStaff } from './pages/console.js';
import { editCustomer } from './pages/customers.js';
import { newOrder, openOrder } from './pages/orders.js';
import { editProduct } from './pages/products.js';
import { openProfile } from './pages/profile.js';
import { newPurchase } from './pages/purchases.js';
import { adjustStock } from './pages/stock.js';
import { can } from './session.js';
import { setLanguage, toggleTheme } from './shell.js';
import { closePop } from './ui.js';

// ---------- Global search ----------

export const searchInput = $('#gsearch-input');
export let searchState = { items: [], at: 0 };
export function searchPages(q) {
  const pages = [...FLOOR_NAV, ...CONSOLE_NAV].flatMap((g) => g.items)
    .filter((i, idx, all) => (!i.perm || can(i.perm)) && all.findIndex((x) => x.route === i.route) === idx)
    .map((i) => ({ group: t('Pages'), title: i.route === 'console' ? t('Owner console') : t(i.label), icon: I[i.icon || i.route], go: () => (location.hash = `#/${i.route}`) }));
  const actions = [
    can('ORDERS_CREATE') && { title: 'New order', icon: I.plus, go: () => newOrder() },
    can('PURCHASES_CREATE') && { title: 'Receive goods', icon: I.plus, go: () => newPurchase() },
    can('STOCK_ADJUST') && { title: 'Adjust stock', icon: I.stock, go: () => adjustStock() },
    can('CUSTOMERS_MANAGE') && { title: 'New customer', icon: I.plus, go: () => editCustomer(null) },
    can('PRODUCTS_MANAGE') && { title: 'New product', icon: I.plus, go: () => editProduct(null) },
    can('STAFF_MANAGE') && { title: 'Add team member', icon: I.team, go: async () => newStaff(await get('/api/staff/roles')) },
    { title: 'Change my password', icon: I.key, go: openProfile },
    { title: 'Switch light / dark theme', icon: I.moon, go: toggleTheme },
    ...I18N.LANGS.filter((l) => l.code !== I18N.lang).map((l) => ({ title: `${t('Language')}: ${l.label}`, raw: true, icon: I.page, go: () => setLanguage(l.code) })),
  ].filter(Boolean).map((a) => ({ ...a, group: t('Actions'), title: a.raw ? a.title : t(a.title) }));
  const all = [...pages, ...actions];
  return q ? all.filter((i) => i.title.toLowerCase().includes(q)) : all.slice(0, 8);
}
export const HIT = {
  order: { group: 'Orders', icon: I.orders, go: (h) => openOrder(h.id) },
  product: { group: 'Products', icon: I.products, go: (h) => editProduct(h.id) },
  customer: { group: 'Customers', icon: I.customers, go: (h) => editCustomer(h.id) },
};
export function paintSearch(items) {
  searchState = { items, at: 0 };
  let last = '';
  const html = items.length ? `<ul>${items.map((it, n) => {
    const head = it.group !== last ? `<li class="group">${it.group}</li>` : '';
    last = it.group;
    return `${head}<li data-i="${n}" class="${n === 0 ? 'on' : ''}">${it.icon}<div class="grow"><div>${esc(it.title)}</div>${it.sub ? `<small>${esc(it.sub)}</small>` : ''}</div></li>`;
  }).join('')}</ul>` : `<div class="empty-pop">${t('No matches')}</div>`;
  let pop = $('.search-pop');
  if (!pop) {
    closePop();
    pop = document.createElement('div');
    pop.className = 'pop search-pop';
    $('#gsearch').appendChild(pop);
  }
  pop.innerHTML = html + `<div class="pop-foot"><span><kbd>↑</kbd> <kbd>↓</kbd> ${t('to move')}</span><span><kbd>Enter</kbd> ${t('to open')}</span><span><kbd>Esc</kbd> ${t('to close')}</span></div>`;
  $$('[data-i]', pop).forEach((li) => {
    li.onmousedown = (e) => { e.preventDefault(); runSearch(Number(li.dataset.i)); };
    li.onmousemove = () => { searchState.at = Number(li.dataset.i); $$('[data-i]', pop).forEach((x) => x.classList.toggle('on', x === li)); };
  });
}
export const remoteSearch = debounce(async (q) => {
  if (q.length < 2 || searchInput.value.trim().toLowerCase() !== q) return;
  try {
    const hits = await get('/api/search?q=' + encodeURIComponent(q));
    if (searchInput.value.trim().toLowerCase() !== q) return;
    paintSearch([...hits.map((h) => ({ ...HIT[h.type], group: t(HIT[h.type].group), title: h.title, sub: h.subtitle, hit: h })), ...searchPages(q)]);
  } catch { /* keep local results */ }
}, 180);
export function updateSearch() {
  const q = searchInput.value.trim().toLowerCase();
  paintSearch(searchPages(q));
  remoteSearch(q);
}
export function runSearch(n) {
  const it = searchState.items[n];
  if (!it) return;
  closeSearch();
  searchInput.blur();
  it.hit ? it.go(it.hit) : it.go();
}
export function closeSearch() { $('.search-pop')?.remove(); searchInput.value = ''; }
searchInput.addEventListener('focus', updateSearch);
searchInput.addEventListener('input', updateSearch);
searchInput.addEventListener('blur', () => setTimeout(() => $('.search-pop')?.remove(), 120));
searchInput.addEventListener('keydown', (e) => {
  const lis = $$('.search-pop [data-i]');
  if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
    e.preventDefault();
    searchState.at = Math.max(0, Math.min(lis.length - 1, searchState.at + (e.key === 'ArrowDown' ? 1 : -1)));
    lis.forEach((li) => li.classList.toggle('on', Number(li.dataset.i) === searchState.at));
    lis[searchState.at]?.scrollIntoView({ block: 'nearest' });
  }
  if (e.key === 'Enter') { e.preventDefault(); runSearch(searchState.at); }
  if (e.key === 'Escape') { closeSearch(); searchInput.blur(); }
});
