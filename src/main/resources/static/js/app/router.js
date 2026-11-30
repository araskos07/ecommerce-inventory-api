// Hash routes: which page renders for #/name, and whether the person may see it.
import { get } from './api.js';
import { $$, drawerEl, view } from './dom.js';
import { t } from './format.js';
import { esc } from './helpers.js';
import { CONSOLE_ROUTES, renderNav } from './nav.js';
import { renderApprovals } from './pages/approvals.js';
import { renderCategories } from './pages/categories.js';
import { newStaff, renderAudit, renderConsole, renderRules, renderTeam } from './pages/console.js';
import { renderCustomers } from './pages/customers.js';
import { renderDashboard } from './pages/dashboard.js';
import { newOrder, renderOrders } from './pages/orders.js';
import { renderProducts } from './pages/products.js';
import { newPurchase, renderPurchases } from './pages/purchases.js';
import { renderReports } from './pages/reports.js';
import { renderSecurity } from './pages/security.js';
import { adjustStock, renderStock } from './pages/stock.js';
import { can, session } from './session.js';
import { closePop, drawer } from './ui.js';
import { empty, loading, pageHead } from './widgets.js';

export const ROUTES = {
  dashboard: { render: renderDashboard, perm: 'DASHBOARD_VIEW', title: 'Overview' },
  approvals: { render: renderApprovals, perm: null, title: 'Approvals' },
  orders: { render: renderOrders, perm: 'ORDERS_VIEW', title: 'Orders', actions: { new: [newOrder, 'ORDERS_CREATE'] } },
  customers: { render: renderCustomers, perm: 'CUSTOMERS_VIEW', title: 'Customers' },
  products: { render: renderProducts, perm: 'PRODUCTS_VIEW', title: 'Products' },
  stock: { render: renderStock, perm: 'STOCK_VIEW', title: 'Stock', actions: { adjust: [() => adjustStock(), 'STOCK_ADJUST'] } },
  purchases: { render: renderPurchases, perm: 'PURCHASES_VIEW', title: 'Purchases', actions: { new: [() => newPurchase(), 'PURCHASES_CREATE'] } },
  categories: { render: renderCategories, perm: 'CATEGORIES_VIEW', title: 'Categories' },
  reports: { render: renderReports, perm: 'REPORTS_VIEW', title: 'Reports' },
  console: { render: renderConsole, perm: 'STAFF_MANAGE', title: 'Owner console' },
  team: { render: renderTeam, perm: 'STAFF_MANAGE', title: 'Team & roles', actions: { new: [async () => newStaff(await get('/api/staff/roles')), 'STAFF_MANAGE'] } },
  rules: { render: renderRules, perm: 'SETTINGS_MANAGE', title: 'Approval rules' },
  audit: { render: renderAudit, perm: 'AUDIT_VIEW', title: 'Audit log' },
  security: { render: renderSecurity, perm: 'AUDIT_VIEW', title: 'Security' },
};

export let current = '';
export let space = '';

// A page render claims the view; a render that has lost it to a later one (the person moved on, or the same page
// was drawn again) stops before it touches the page, so late answers never draw over what is on screen now
let viewClaims = 0;
/**
 * Takes the view for a render of the page named and returns a check that stays true until another render takes it.
 * A page that is no longer the current route gets no claim: a control of the page being left, clicked while the
 * next page loads, cannot take the view back from it.
 */
export function claimView(page) {
  if (page !== current) return () => false;
  const mine = ++viewClaims;
  return () => mine === viewClaims;
}
/** The next route() draws the navigation again (after a language change). */
export function repaintNav() { space = ''; }
/** The next route() treats the page as new (after signing in). */
export function resetRoute() { current = ''; space = ''; }

export async function route() {
  if (!drawerEl.hidden) drawer.hide();
  closePop();
  const [page = 'dashboard', action] = location.hash.replace(/^#\/?/, '').split('/');
  const name = ROUTES[page] ? page : 'dashboard';
  const def = ROUTES[name];
  const allowed = !def.perm || can(def.perm);
  const nextSpace = CONSOLE_ROUTES.has(name) && allowed ? 'console' : name === 'approvals' ? (space || 'floor') : 'floor';
  if (nextSpace !== space) { space = nextSpace; renderNav(space); }
  $$('#nav a').forEach((a) => a.classList.toggle('active', a.dataset.route === name));
  document.title = `${t(def.title)} · Depotly`;
  const changed = name !== current;
  current = name;
  const live = claimView(name);
  if (!allowed) {
    view.innerHTML = `<div class="denied"><h1>${t('This page is not part of your role')}</h1><p class="muted">${t('You are signed in as {role}. Ask the owner if you need access.', { role: esc(t(session.user.roleLabel)) })}</p><a class="btn" href="#/dashboard">${t('Back to the overview')}</a></div>`;
    return;
  }
  // The page being left goes at once, so none of its controls stays on screen while the next page loads
  if (changed) view.innerHTML = loading();
  try {
    await def.render(live);
    if (!live()) return;
    if (changed) { view.focus({ preventScroll: true }); window.scrollTo(0, 0); }
    const act = action && def.actions?.[action];
    if (act) { history.replaceState(null, '', `#/${name}`); if (can(act[1])) act[0](); }
  } catch (err) {
    if (err.silent || !live()) return;
    console.error(err);
    view.innerHTML = pageHead('Could not load this page', '') + `<div class="grid-wrap">${empty(err.message || 'The server did not respond.', 'Check that the application and PostgreSQL are running, then reload.')}</div>`;
  }
}
