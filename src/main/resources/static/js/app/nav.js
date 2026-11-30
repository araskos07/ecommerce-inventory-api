// The side navigation and the counters on the approvals and notification buttons.
import { get } from './api.js';
import { $, $$ } from './dom.js';
import { t } from './format.js';
import { I } from './icons.js';
import { can } from './session.js';

export const FLOOR_NAV = [
  { group: null, items: [
    { route: 'dashboard', label: 'Overview', perm: 'DASHBOARD_VIEW', key: 'd' },
    { route: 'approvals', label: 'Approvals', perm: null, badge: true, key: 'a' },
  ] },
  { group: 'Sales', items: [
    { route: 'orders', label: 'Orders', perm: 'ORDERS_VIEW', key: 'o' },
    { route: 'customers', label: 'Customers', perm: 'CUSTOMERS_VIEW', key: 'c' },
  ] },
  { group: 'Inventory', items: [
    { route: 'stock', label: 'Stock', perm: 'STOCK_VIEW', key: 's' },
    { route: 'purchases', label: 'Purchases', perm: 'PURCHASES_VIEW', key: 'u' },
    { route: 'products', label: 'Products', perm: 'PRODUCTS_VIEW', key: 'p' },
    { route: 'categories', label: 'Categories', perm: 'CATEGORIES_VIEW' },
  ] },
  { group: 'Analysis', items: [{ route: 'reports', label: 'Reports', perm: 'REPORTS_VIEW', key: 'r' }] },
];
export const CONSOLE_NAV = [
  { group: 'Owner console', items: [
    { route: 'console', label: 'Overview', perm: 'STAFF_MANAGE', icon: 'console' },
    { route: 'team', label: 'Team & roles', perm: 'STAFF_MANAGE' },
    { route: 'rules', label: 'Approval rules', perm: 'SETTINGS_MANAGE' },
    { route: 'audit', label: 'Audit log', perm: 'AUDIT_VIEW' },
    { route: 'security', label: 'Security', perm: 'AUDIT_VIEW' },
    { route: 'approvals', label: 'Approvals', perm: null, badge: true },
  ] },
];
export const CONSOLE_ROUTES = new Set(['console', 'team', 'rules', 'audit', 'security']);

export function renderNav(space) {
  const model = space === 'console' ? CONSOLE_NAV : FLOOR_NAV;
  $('#nav').innerHTML = model.map((g) => {
    const items = g.items.filter((i) => !i.perm || can(i.perm));
    if (!items.length) return '';
    return `<div class="nav-group">${g.group ? `<span>${t(g.group)}</span>` : ''}
      ${items.map((i) => `<a href="#/${i.route}" data-route="${i.route}">${I[i.icon || i.route]}<span>${t(i.label)}</span>${i.badge ? `<span class="badge" data-inbox hidden></span>` : ''}</a>`).join('')}</div>`;
  }).join('');
  document.body.classList.toggle('console-mode', space === 'console');
  $('#brand-sub').textContent = space === 'console' ? t('Owner console') : t('Back office');
  $$('#space-switch a').forEach((a) => a.classList.toggle('on', a.dataset.space === space));
  paintCounts();
}

export const counts = { inbox: 0, notifications: 0 };
export async function refreshCounts() {
  try {
    const [n, a] = await Promise.all([get('/api/notifications'), can('APPROVALS_DECIDE') ? get('/api/approvals/pending-count') : null]);
    counts.notifications = n.unread;
    counts.inbox = a ? a.pending : 0;
    paintCounts();
  } catch { /* offline or signed out */ }
}
export function paintCounts() {
  [$('#inbox-count'), ...$$('[data-inbox]')].forEach((b) => { b.hidden = !counts.inbox; b.textContent = counts.inbox; });
  // The header buttons are named by their label; a count they show is part of the name, as it is on screen
  $('#inbox-btn').setAttribute('aria-label', counts.inbox ? `${t('Approvals')}: ${counts.inbox}` : t('Approvals'));
  const n = $('#notif-count');
  n.hidden = !counts.notifications; n.textContent = counts.notifications > 9 ? '9+' : counts.notifications;
  $('#notif-btn').setAttribute('aria-label', counts.notifications ? `${t('Notifications')}: ${n.textContent}` : t('Notifications'));
}
