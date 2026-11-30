// Owner console: overview, team and roles, approval rules and the audit log.
import { api, get, saveCsv } from '../api.js';
import { $, $$, view } from '../dom.js';
import { ago, date, dateTime, money, plural, t } from '../format.js';
import { field, input, numOrNull, onSubmit, saved, select } from '../forms.js';
import { debounce, esc } from '../helpers.js';
import { I } from '../icons.js';
import { claimView } from '../router.js';
import { session } from '../session.js';
import { confirmInline, copyText, drawer, toast } from '../ui.js';
import { RANK, avatar, cell, grid, loading, pageHead, roleChip } from '../widgets.js';

export const AUDIT_KIND = (action) => {
  if (action.startsWith('approval')) return ['approval', I.shield];
  if (action.startsWith('stock') || action.startsWith('purchase')) return ['stock', I.stock];
  if (action.startsWith('order') || action.startsWith('customer')) return ['order', I.orders];
  if (action.startsWith('auth')) return ['auth', I.login];
  if (action.startsWith('security')) return ['', I.security];
  if (action.startsWith('staff') || action.startsWith('settings')) return ['', I.key];
  return ['', I.products];
};
export const ACTION_LABEL = {
  'auth.login': 'Signed in', 'auth.password': 'Changed own password', 'order.create': 'Created an order', 'order.complete': 'Shipped an order', 'order.cancel': 'Cancelled an order',
  'stock.adjust': 'Adjusted stock', 'purchase.create': 'Booked a purchase', 'approval.request': 'Asked for approval',
  'approval.approve': 'Approved a request', 'approval.reject': 'Rejected a request', 'product.create': 'Added a product',
  'product.price': 'Changed a price', 'product.delete': 'Deleted a product', 'category.create': 'Added a category',
  'category.update': 'Edited a category', 'category.delete': 'Deleted a category', 'customer.create': 'Added a customer',
  'customer.update': 'Edited a customer', 'customer.delete': 'Removed a customer', 'staff.create': 'Added a team member',
  'staff.role': 'Changed a role', 'staff.deactivate': 'Deactivated an account', 'staff.password': 'Reset a password',
  'staff.password-link': 'Created a reset link', 'staff.two-factor': 'Reset two-step sign-in', 'auth.password-reset': 'Used a reset link',
  'auth.two-factor.on': 'Turned on two-step sign-in', 'auth.two-factor.off': 'Turned off two-step sign-in',
  'auth.two-factor.codes': 'Made new recovery codes', 'auth.recovery-code': 'Used a recovery code',
  'auth.refresh.reuse': 'Stolen session ended', 'auth.logout': 'Signed out',
  'settings.update': 'Changed approval rules', 'security.session': 'Ended sessions', 'assistant.ask': 'Asked the assistant',
  'assistant.pause': 'Assistant paused',
  'assistant.unavailable': 'Assistant provider unavailable',
};
export const PERM_LABEL = {
  DASHBOARD_VIEW: 'Overview', ORDERS_VIEW: 'See orders', ORDERS_CREATE: 'Take orders', ORDERS_FULFIL: 'Ship orders', ORDERS_CANCEL: 'Cancel orders',
  CUSTOMERS_VIEW: 'See customers', CUSTOMERS_MANAGE: 'Edit customers', PRODUCTS_VIEW: 'See products', PRODUCTS_MANAGE: 'Edit products & prices',
  CATEGORIES_VIEW: 'See categories', CATEGORIES_MANAGE: 'Edit categories', STOCK_VIEW: 'See stock', STOCK_ADJUST: 'Adjust stock',
  PURCHASES_VIEW: 'See purchases', PURCHASES_CREATE: 'Receive goods', REPORTS_VIEW: 'Reports', APPROVALS_DECIDE: 'Decide approvals',
  STAFF_MANAGE: 'Manage team', AUDIT_VIEW: 'Audit log', SETTINGS_MANAGE: 'Approval rules', ASSISTANT_USE: 'Ask the assistant',
};
export const auditColumns = [
  { key: 'when', label: 'When', render: (e) => `<span class="muted nowrap">${dateTime(e.createdAt)}</span>` },
  { key: 'kind', label: '', render: (e) => { const [k, icon] = AUDIT_KIND(e.action); return `<span class="log-kind ${k}">${icon}</span>`; } },
  { key: 'who', label: 'Person', render: (e) => cell(esc(e.actorName), e.actorRole ? esc(t(e.actorRole.charAt(0) + e.actorRole.slice(1).toLowerCase())) : '') },
  { key: 'what', label: 'Action', render: (e) => `<span class="nowrap">${esc(t(ACTION_LABEL[e.action] || e.action))}</span>` },
  { key: 'details', label: 'Details', render: (e) => `<span class="small muted">${esc(t(I18N.server(e.details || '')))}</span>` },
];
export const consoleNotice = () => `<div class="notice console">${I.shield}<span>${t('Owner console. Changes here affect what everyone else can do, and each one is written to the audit log.')}</span></div>`;

export async function renderConsole(live = claimView('console')) {
  // A control of a page that is no longer shown draws nothing
  if (!live()) return;
  view.innerHTML = pageHead('Console overview', '', '', 'Owner console') + loading();
  const o = await get('/api/console/overview');
  if (!live()) return;
  const fig = (label, value, foot = '', cls = '') => `<div class="figure ${cls}"><div class="label">${t(label)}</div><div class="value">${value}</div><div class="foot">${t(foot)}</div></div>`;
  view.innerHTML = pageHead('Console overview', '', `<a class="btn" href="#/rules">${I.rules}${t('Approval rules')}</a><button class="btn btn-primary" data-add>${I.plus}${t('Add team member')}</button>`, 'Owner console') + consoleNotice() + `
    <section class="figures">
      ${fig('Team members', o.staffCount, Object.entries(o.staffByRole).map(([r, n]) => `${n} ${t(r.charAt(0) + r.slice(1).toLowerCase()).toLowerCase()}`).join(', '))}
      ${fig('Waiting for approval', o.pendingApprovals, o.pendingApprovals ? `<a href="#/approvals">${t('Review now')}</a>` : t('Inbox is clear'), o.pendingApprovals ? 'alert' : '')}
      ${fig('Approved, 30 days', o.approvedLast30Days)}
      ${fig('Rejected, 30 days', o.rejectedLast30Days)}
      ${fig('Audit events, 24 h', o.auditEventsLast24h, `<a href="#/audit">${t('Open the log')}</a>`)}
    </section>
    <div class="cols">
      <section class="panel"><div class="panel-head"><h2>${t('Recent activity')}</h2><a href="#/audit">${t('Full audit log')}</a></div><div id="recent"></div></section>
      <div class="stack">
        <section class="panel"><div class="panel-head"><h2>${t('Approval limits')}</h2><a href="#/rules">${t('Change')}</a></div>
          <div class="grid-wrap flush"><table><tbody>
            <tr><td>${t('Purchases above')}</td><td class="num strong">${money(o.rules.purchaseThreshold)}</td></tr>
            <tr><td>${t('Stock corrections above')}</td><td class="num strong">${plural(o.rules.stockAdjustmentThreshold, 'unit')}</td></tr>
            <tr><td>${t('Cancellations by staff')}</td><td class="num strong">${o.rules.orderCancelNeedsApproval ? t('Need approval') : t('Allowed')}</td></tr>
            <tr><td>${t('24-hour totals')}</td><td class="num strong">${o.rules.cumulativeThresholds ? t('On') : t('Off')}</td></tr>
          </tbody></table></div></section>
        <section class="panel"><div class="panel-head"><h2>${t('Last sign-in')}</h2><a href="#/team">${t('Team')}</a></div>
          <div class="grid-wrap flush"><table><tbody>${o.staff.map((s) => `<tr><td><div class="person">${avatar(s.name)}<span class="cell-title">${esc(s.name)}</span></div></td><td>${roleChip(s.role, s.roleLabel)}</td><td class="num muted">${ago(s.lastLoginAt)}</td></tr>`).join('')}</tbody></table></div></section>
      </div>
    </div>`;
  view.querySelector('[data-add]').onclick = async () => newStaff(await get('/api/staff/roles'));
  grid($('#recent', view), { rows: o.recentActivity, key: (e) => e.id, columns: auditColumns, pageSize: 8 });
  $('#recent .grid-wrap', view).style.border = '0';
}

export const TIERS = [
  { roles: ['OWNER'], step: 3, name: 'Owner', text: 'Manages the team, the approval limits and reads the audit log.' },
  { roles: ['MANAGER'], step: 2, name: 'Manager', text: 'Runs the floor and signs off requests.' },
  { roles: ['WAREHOUSE', 'SALES'], step: 1, name: 'Staff', text: 'Warehouse receives and counts goods; sales takes orders.' },
];

export async function renderTeam(live = claimView('team')) {
  // A control of a page that is no longer shown draws nothing
  if (!live()) return;
  view.innerHTML = pageHead('Team & roles', '', '', 'Owner console') + loading();
  const [staff, roles, withTwoFactor] = await Promise.all([get('/api/staff'), get('/api/staff/roles'), get('/api/staff/two-factor')]);
  if (!live()) return;
  twoFactorOn = new Set(withTwoFactor);
  const roleInfo = Object.fromEntries(roles.map((r) => [r.role, r]));
  view.innerHTML = pageHead('Team & roles', 'Role changes and deactivations take effect immediately.', `<button class="btn btn-primary" data-new>${I.plus}${t('Add team member')}</button>`, 'Owner console') + `
    <section class="panel"><div class="panel-head"><h2>${t('Chain of command')}</h2></div>${TIERS.map((tier) => {
      const people = staff.filter((u) => tier.roles.includes(u.role));
      return `<div class="tier ${tier.step === 3 ? 'top' : ''}">
        <div class="tier-name"><span class="tier-step">${tier.step}</span><div><h3>${t(tier.name)}</h3><p>${t(tier.text)}</p></div></div>
        <div><div class="tier-people">${people.map((u) => `<button class="member" data-member="${u.id}">${avatar(u.fullName)}<span><strong>${esc(u.fullName)}${u.id === session.user.id ? ` (${t('you')})` : ''}</strong><small>${esc(t(u.roleLabel))}, ${t('signed in {t}', { t: ago(u.lastLoginAt) })}</small></span></button>`).join('')}
          <button class="member add" data-new-role="${tier.roles[0]}">${I.plus} ${t(tier.step === 1 ? 'Add staff' : tier.step === 2 ? 'Add manager' : 'Add owner')}</button></div>
          ${tier.roles.map((r) => {
            const below = tier.step === 3 ? roleInfo.MANAGER.permissions : tier.step === 2 ? [...roleInfo.WAREHOUSE.permissions, ...roleInfo.SALES.permissions] : [];
            const shown = roleInfo[r].permissions.filter((p) => !below.includes(p));
            const lead = tier.step === 3 ? t('Everything a manager can, plus') : tier.step === 2 ? t('Everything staff can, plus') : `${t(roleInfo[r].label)}:`;
            return `<div class="tier-perms"><span class="perm-lead">${lead}</span>${shown.map((p) => `<span class="perm">${t(PERM_LABEL[p] || p)}</span>`).join('')}</div>`;
          }).join('')}</div></div>`;
    }).join('')}</section>
    <section class="panel" style="margin-top:10px"><div class="panel-head"><h2>${t('All accounts')}</h2></div><div id="accounts"></div></section>
    <section class="panel" style="margin-top:10px"><div class="panel-head"><h2>${t('Permission matrix')}</h2></div>
      <div class="grid-wrap flush"><div class="scroll"><table class="matrix"><thead><tr><th>${t('Permission')}</th>${roles.map((r) => `<th>${esc(t(r.label))}</th>`).join('')}</tr></thead>
      <tbody>${Object.keys(PERM_LABEL).map((p) => `<tr><td>${t(PERM_LABEL[p])}</td>${roles.map((r) => r.permissions.includes(p) ? `<td class="yes">${I.check}</td>` : `<td class="no">–</td>`).join('')}</tr>`).join('')}</tbody></table></div></div></section>`;
  view.querySelector('[data-new]').onclick = () => newStaff(roles);
  $$('[data-new-role]', view).forEach((b) => b.onclick = () => newStaff(roles, b.dataset.newRole));
  $$('[data-member]', view).forEach((b) => b.onclick = () => openStaff(staff.find((u) => String(u.id) === b.dataset.member), roles));
  grid($('#accounts', view), {
    rows: staff, key: (u) => u.id, state: {}, onRow: (u) => openStaff(u, roles),
    columns: [
      { key: 'name', label: 'Name', value: (u) => u.lastName, render: (u) => `<div class="person">${avatar(u.fullName)}<span class="cell-title">${esc(u.fullName)}</span></div>` },
      { key: 'email', label: 'Email', value: (u) => u.email, render: (u) => esc(u.email) },
      { key: 'role', label: 'Role', value: (u) => RANK[u.role] * -1, render: (u) => roleChip(u.role, u.roleLabel) },
      { key: 'since', label: 'Joined', value: (u) => u.createdAt, render: (u) => `<span class="muted">${date(u.createdAt)}</span>` },
      { key: 'seen', label: 'Last sign-in', value: (u) => u.lastLoginAt || '', render: (u) => `<span class="muted">${ago(u.lastLoginAt)}</span>` },
    ],
  });
  $('#accounts .grid-wrap', view).style.border = '0';
}

export const roleOptions = (roles) => roles.map((r) => ({ value: r.role, label: r.label }));
// Staff members with two-step sign-in, as loaded by the team page
export let twoFactorOn = new Set();

export function newStaff(roles, role = 'SALES') {
  drawer.open('Add team member', `
    <form novalidate id="staff-form">
      <div class="row">${field('firstName', 'First name', input('firstName', '', 'maxlength="60"'))}${field('lastName', 'Last name', input('lastName', '', 'maxlength="60"'))}</div>
      <div class="row">${field('email', 'Work email', input('email', '', 'type="email" maxlength="120"'), 'They sign in with this')}${field('role', 'Role', select('role', roleOptions(roles), role))}</div>
      ${field('password', 'Starting password', input('password', '', 'type="password" autocomplete="new-password"'), 'At least 8 characters. They can change it under My account.')}
      <div class="drawer-foot"><span class="spacer"></span><button type="submit" class="btn btn-primary">${t('Add to the team')}</button></div>
    </form>`, (body) => onSubmit(body.querySelector('form'), async (v, here) => {
    const res = await api('POST', '/api/staff', { firstName: v.firstName, lastName: v.lastName, email: v.email, role: v.role, password: v.password });
    saved(t('{name} added as {role}', { name: res.fullName, role: t(res.roleLabel) }), here);
  }));
}

export function openStaff(u, roles) {
  const self = u.id === session.user.id;
  drawer.open(u.fullName, `
    <div class="person" style="margin-bottom:12px">${avatar(u.fullName, 'lg')}<div class="grow"><div class="strong">${esc(u.email)}</div><div class="small muted">${u.lastLoginAt ? t('Joined {date}, last signed in {ago}', { date: date(u.createdAt), ago: ago(u.lastLoginAt) }) : t('Joined {date}, never signed in', { date: date(u.createdAt) })}</div></div>${roleChip(u.role, u.roleLabel)}</div>
    ${self ? `<div class="notice">${I.info}<span>${t('This is your own account. Another owner has to change your role or deactivate you. Change your password under My account.')}</span></div>` : `
    <form novalidate data-role id="role-form"><div class="row">${field('role', 'Role', select('role', roleOptions(roles), u.role), 'Takes effect immediately')}<div class="field"><label>&nbsp;</label><button type="submit" class="btn">${t('Change role')}</button></div></div></form>
    <div class="section"><h3>${t('Reset password')}</h3>
      <p class="small muted" style="margin:0 0 8px">${t('Creates a link with which {name} chooses a new password. It works once, for one hour, and signs them out everywhere. Hand it over in person or through a channel you trust.', { name: esc(u.fullName) })}</p>
      <button type="button" class="btn btn-sm" data-reset-link>${I.key}${t('Create reset link')}</button><div data-link-out></div></div>
    <div class="section"><h3>${t('Two-step sign-in')}</h3>
      ${twoFactorOn.has(u.id) ? `<p class="small muted" style="margin:0 0 8px">${t('On. Resetting removes their authenticator and recovery codes and signs them out everywhere, for example after a lost phone.')}</p>
      <button type="button" class="btn btn-sm btn-danger" data-reset-2fa>${t('Reset two-step sign-in')}</button><div data-confirm-2fa></div>`
      : `<p class="small muted" style="margin:0">${u.role === 'OWNER' ? t('Off. Owners set it up at their next sign-in.') : t('Off.')}</p>`}</div>
    <div class="section"><h3>${t('Access')}</h3><p class="small muted" style="margin:0 0 8px">${t('Deactivated accounts can no longer sign in. Their history stays in the audit log.')}</p>
      <button class="btn btn-danger btn-sm" data-deactivate>${t('Deactivate account')}</button><div data-confirm></div></div>`}`, (body) => {
    if (self) return;
    onSubmit(body.querySelector('[data-role]'), async (v, here) => { const s = await api('PUT', `/api/staff/${u.id}/role`, { role: v.role }); saved(t('{name} is now {role}', { name: s.fullName, role: t(s.roleLabel) }), here); });
    body.querySelector('[data-reset-link]').addEventListener('click', async (e) => {
      e.target.disabled = true;
      try {
        const link = await api('POST', `/api/staff/${u.id}/password-reset-link`);
        const url = `${location.origin}/#/reset/${link.token}`;
        const out = body.querySelector('[data-link-out]');
        out.innerHTML = `<div class="reset-link"><input readonly value="${esc(url)}" aria-label="${esc(t('Password reset link'))}">
          <button type="button" class="btn btn-sm" data-copy-link>${t('Copy')}</button></div>
          <p class="small muted">${esc(t('Valid until {time}. It is shown only now; a new link replaces this one.', { time: dateTime(link.expiresAt) }))}</p>`;
        out.querySelector('[data-copy-link]').onclick = () => copyText(url);
        out.querySelector('input').select();
      } catch (err) { toast(err.message, 'error'); } finally { e.target.disabled = false; }
    });
    body.querySelector('[data-reset-2fa]')?.addEventListener('click', () => confirmInline(body.querySelector('[data-confirm-2fa]'),
      t('Reset two-step sign-in for {name}? They are signed out everywhere.', { name: u.fullName }), 'Reset', async (here) => {
        await api('POST', `/api/staff/${u.id}/two-factor/reset`);
        saved(t('Two-step sign-in reset for {name}', { name: u.fullName }), here);
      }));
    body.querySelector('[data-deactivate]').addEventListener('click', () => confirmInline(body.querySelector('[data-confirm]'),
      t('Deactivate {name}? They lose access immediately.', { name: u.fullName }), 'Deactivate', async (here) => { await api('DELETE', `/api/staff/${u.id}`); saved(t('{name} deactivated', { name: u.fullName }), here); }));
  });
}

export async function renderRules(live = claimView('rules')) {
  // A control of a page that is no longer shown draws nothing
  if (!live()) return;
  const r = await get('/api/settings/approval-rules');
  if (!live()) return;
  view.innerHTML = pageHead('Approval rules', 'Limits for warehouse and sales staff. Managers and owners act directly.', '', 'Owner console') + consoleNotice() + `
    <form novalidate class="panel" id="rules-form">
      <div class="rule"><div><h3>${t('Large purchases')}</h3><p>${t('A delivery worth more than this is booked, but the goods only count as stock once a manager approves.')}</p></div>
        <div data-field="purchaseThreshold"><div class="affix"><span class="pre">€</span><input name="purchaseThreshold" type="number" min="0" step="50" value="${r.purchaseThreshold}" aria-label="${t('Purchase limit in euro')}"></div></div></div>
      <div class="rule"><div><h3>${t('Large stock corrections')}</h3><p>${t('Adding or removing more units than this in one adjustment needs approval.')}</p></div>
        <div data-field="stockAdjustmentThreshold"><div class="affix"><input name="stockAdjustmentThreshold" type="number" min="0" step="1" value="${r.stockAdjustmentThreshold}" aria-label="${t('Unit limit')}"><span class="post">${esc(I18N.n(2, 'unit').replace(/^\S+\s*/, '') || t('pcs'))}</span></div></div></div>
      <div class="rule"><div><h3>${t('Order cancellations')}</h3><p>${t('When on, staff can only request a cancellation; the order stays pending, with its stock reserved, until a manager decides.')}</p></div>
        <label class="switch"><input type="checkbox" name="orderCancelNeedsApproval" ${r.orderCancelNeedsApproval ? 'checked' : ''}><i></i><span data-switch-label>${r.orderCancelNeedsApproval ? t('Need approval') : t('Allowed')}</span></label></div>
      <div class="rule"><div><h3>${t('24-hour totals')}</h3><p>${t('When on, the limits also apply to what one staff member did in the last 24 hours: corrections of the same product and purchases from the same supplier are added up, waiting requests included.')}</p></div>
        <label class="switch"><input type="checkbox" name="cumulativeThresholds" ${r.cumulativeThresholds ? 'checked' : ''}><i></i><span data-switch-label>${r.cumulativeThresholds ? t('On') : t('Off')}</span></label></div>
      <div class="drawer-foot" style="border-top:1px solid var(--line)"><span class="small muted">${t('Changes are recorded in the audit log with old and new values.')}</span><span class="spacer"></span><button type="submit" class="btn btn-primary">${t('Save rules')}</button></div>
    </form>`;
  const form = $('#rules-form');
  const toggle = form.querySelector('[name=orderCancelNeedsApproval]');
  const cumulative = form.querySelector('[name=cumulativeThresholds]');
  const label = (input, on, off) => input.addEventListener('change', () => { input.closest('.switch').querySelector('[data-switch-label]').textContent = input.checked ? t(on) : t(off); });
  label(toggle, 'Need approval', 'Allowed');
  label(cumulative, 'On', 'Off');
  onSubmit(form, async (v) => {
    session.rules = await api('PUT', '/api/settings/approval-rules', { purchaseThreshold: numOrNull(v.purchaseThreshold), stockAdjustmentThreshold: numOrNull(v.stockAdjustmentThreshold), orderCancelNeedsApproval: toggle.checked, cumulativeThresholds: cumulative.checked });
    toast('Approval rules saved');
  });
}

export const auditQuery = { action: '', search: '', page: 0 };

export async function renderAudit(live = claimView('audit')) {
  // A control of a page that is no longer shown draws nothing
  if (!live()) return;
  const filters = [['', 'Everything'], ['approval', 'Approvals'], ['stock', 'Stock'], ['purchase', 'Purchases'], ['order', 'Orders'], ['product', 'Catalogue'], ['staff', 'Team'], ['auth', 'Sign-ins'], ['security', 'Security']];
  view.innerHTML = pageHead('Audit log', 'Entries cannot be edited or deleted.', `<button class="btn" data-export>${I.download}${t('Export CSV')}</button>`, 'Owner console') + `
    <div class="toolbar"><label class="search">${I.search}<input type="search" placeholder="${t('Person or detail')}" aria-label="${t('Search the audit log')}" value="${esc(auditQuery.search)}" data-search></label>
      <div class="seg" role="group" aria-label="${t('Area')}">${filters.map(([v, l]) => `<button data-action="${v}" class="${v === auditQuery.action ? 'on' : ''}">${t(l)}</button>`).join('')}</div></div>
    <div id="list">${loading()}</div>`;
  $$('[data-action]', view).forEach((b) => b.onclick = () => { auditQuery.action = b.dataset.action; auditQuery.page = 0; renderAudit(); });
  const load = async () => {
    // Paging, sorting and the search run later; they draw nothing once the page has been left
    if (!live()) return;
    const qs = new URLSearchParams({ page: auditQuery.page, size: 50 });
    if (auditQuery.action) qs.set('action', auditQuery.action);
    if (auditQuery.search) qs.set('search', auditQuery.search);
    const page = await get('/api/audit?' + qs);
    if (!live()) return;
    grid($('#list', view), { rows: page.content, key: (e) => e.id, columns: auditColumns, pageSize: 50, emptyTitle: 'Nothing recorded',
      server: { ...page, onPage: (n) => { auditQuery.page = n; load(); }, onSort: () => {} } });
  };
  view.querySelector('[data-search]').addEventListener('input', debounce((e) => { auditQuery.search = e.target.value.trim(); auditQuery.page = 0; load(); }));
  // Exports every entry matching the current filter, not only the page on screen (at most 5,000)
  view.querySelector('[data-export]').onclick = async () => {
    const rows = [];
    for (let p = 0; p < 50; p++) {
      const qs = new URLSearchParams({ page: p, size: 100 });
      if (auditQuery.action) qs.set('action', auditQuery.action);
      if (auditQuery.search) qs.set('search', auditQuery.search);
      const page = await get('/api/audit?' + qs);
      rows.push(...page.content);
      if (p + 1 >= page.totalPages) break;
    }
    saveCsv('audit-log.csv', [t('When'), t('Person'), t('Role'), t('Action'), t('Details')],
      rows.map((e) => [e.createdAt.replace('T', ' ').slice(0, 19), e.actorName, e.actorRole ? t(e.actorRole.charAt(0) + e.actorRole.slice(1).toLowerCase()) : '', t(ACTION_LABEL[e.action] || e.action), t(I18N.server(e.details || ''))]));
  };
  await load();
}
