// Customers: the list, one customer's panel with addresses and orders.
import { api, get, saveCsv } from '../api.js';
import { $, $$, view } from '../dom.js';
import { ago, date, dateTime, money, t } from '../format.js';
import { field, input, onSubmit, orNull, saved } from '../forms.js';
import { customerTotals, debounce, esc } from '../helpers.js';
import { I } from '../icons.js';
import { openOrder } from './orders.js';
import { claimView, route } from '../router.js';
import { can, lookups } from '../session.js';
import { stillHere } from '../stay.js';
import { confirmInline, drawer, toast } from '../ui.js';
import { avatar, grid, loading, pageHead, statusPill } from '../widgets.js';

export const customerState = { search: '', grid: { sort: 'name', dir: 'asc' } };

export async function renderCustomers(live = claimView('customers')) {
  // A control of a page that is no longer shown draws nothing
  if (!live()) return;
  view.innerHTML = pageHead('Customers', '', [`<button class="btn" data-export>${I.download}${t('Export CSV')}</button>`,
    can('CUSTOMERS_MANAGE') && `<button class="btn btn-primary" data-new>${I.plus}${t('New customer')}</button>`].filter(Boolean).join(''), 'Sales') + `
    <div class="toolbar"><label class="search">${I.search}<input type="search" placeholder="${t('Name, email or phone')}" aria-label="${t('Search customers')}" value="${esc(customerState.search)}" data-search></label></div>
    <div id="list">${loading()}</div>`;
  view.querySelector('[data-new]')?.addEventListener('click', () => editCustomer(null));
  const [users, statRows] = await Promise.all([lookups.customers(), get('/api/customers/stats')]);
  if (!live()) return;
  const stats = new Map(statRows.map((r) => [r.customerId, r]));
  const st = (u) => stats.get(u.id) || { orders: 0, spent: 0, lastOrderAt: null };
  let shown = users;
  view.querySelector('[data-export]').onclick = () => saveCsv('customers.csv',
    [t('Name'), t('Email'), t('Phone'), t('Orders'), t('Lifetime value'), t('Last order'), t('Customer since')],
    shown.map((u) => [u.fullName, u.email, u.phone || '', st(u).orders, Number(st(u).spent).toFixed(2), (st(u).lastOrderAt || '').slice(0, 10), (u.createdAt || '').slice(0, 10)]));
  const paint = () => {
    // Paging, sorting and the search run later; they draw nothing once the page has been left
    if (!live()) return;
    const q = customerState.search.toLowerCase();
    shown = users.filter((u) => !q || `${u.fullName} ${u.email} ${u.phone || ''}`.toLowerCase().includes(q));
    grid($('#list', view), {
      rows: shown, key: (u) => u.id, state: customerState.grid,
      onRow: (u) => editCustomer(u.id), emptyTitle: 'No customers found',
      columns: [
        { key: 'name', label: 'Name', value: (u) => `${u.lastName} ${u.firstName}`, render: (u) => `<div class="person">${avatar(u.fullName)}<span class="cell-title">${esc(u.fullName)}</span></div>` },
        { key: 'email', label: 'Email', value: (u) => u.email, render: (u) => esc(u.email) },
        { key: 'phone', label: 'Phone', value: (u) => u.phone || '', render: (u) => `<span class="muted">${esc(u.phone || '—')}</span>` },
        { key: 'orders', label: 'Orders', cls: 'num', value: (u) => st(u).orders, render: (u) => st(u).orders || `<span class="muted">0</span>` },
        { key: 'spent', label: 'Lifetime value', cls: 'num', value: (u) => Number(st(u).spent), render: (u) => `<span class="strong">${money(st(u).spent)}</span>` },
        { key: 'last', label: 'Last order', value: (u) => st(u).lastOrderAt || '', render: (u) => `<span class="muted">${st(u).lastOrderAt ? ago(st(u).lastOrderAt) : '—'}</span>` },
        { key: 'since', label: 'Customer since', value: (u) => u.createdAt, render: (u) => `<span class="muted">${date(u.createdAt)}</span>` },
      ],
    });
  };
  view.querySelector('[data-search]').addEventListener('input', debounce((e) => { customerState.search = e.target.value.trim(); customerState.grid.page = 0; paint(); }, 120));
  paint();
}

export async function editCustomer(id) {
  const edit = can('CUSTOMERS_MANAGE');
  if (!id) {
    drawer.open('New customer', customerForm({}, true), (body) => mountCustomerForm(body, null));
    return;
  }
  const u = await get(`/api/customers/${id}`);
  drawer.open(u.fullName, '', null, { tabs: [
    { id: 'details', label: 'Details', render: async () => customerForm(u, edit) + await addressesHtml(id, edit), mount: (body) => mountCustomerForm(body, u) },
    ...(can('ORDERS_VIEW') ? [{ id: 'orders', label: 'Orders', render: async () => {
      const [page, statRows] = await Promise.all([get(`/api/orders?customerId=${id}&size=100&sort=created_desc`), get('/api/customers/stats')]);
      const totals = customerTotals(statRows, id);
      const spent = Number(totals.spent);
      return `<div class="kv-strip"><div><span>${t('Orders')}</span><strong>${page.totalElements}</strong></div><div><span>${t('Lifetime value')}</span><strong>${money(spent)}</strong></div>
        <div><span>${t('Average order')}</span><strong>${totals.countedOrders ? money(spent / totals.countedOrders) : '—'}</strong></div><div><span>${t('Last order')}</span><strong style="font-size:13px">${page.content[0] ? date(page.content[0].createdAt) : '—'}</strong></div></div>
        <div class="grid-wrap"><table><thead><tr><th>${t('Order')}</th><th>${t('Placed')}</th><th>${t('Status')}</th><th class="num">${t('Total')}</th></tr></thead><tbody>
        ${page.content.map((o) => `<tr class="clickable" data-order="${o.id}"><td class="strong">${esc(o.orderNumber)}</td><td class="muted">${dateTime(o.createdAt)}</td><td>${statusPill(o.status)}</td><td class="num strong">${money(o.totalAmount)}</td></tr>`).join('') || `<tr><td colspan="4" class="muted">${t('No orders yet')}</td></tr>`}
        </tbody></table></div>`;
    }, mount: (body) => $$('[data-order]', body).forEach((tr) => tr.onclick = () => openOrder(tr.dataset.order)) }] : []),
  ] });
}

export const customerForm = (u, edit) => {
  const ro = edit ? '' : 'readonly';
  return `<form novalidate data-user id="customer-form">
    <div class="row">${field('firstName', 'First name', input('firstName', u.firstName, `maxlength="60" ${ro}`))}${field('lastName', 'Last name', input('lastName', u.lastName, `maxlength="60" ${ro}`))}</div>
    <div class="row">${field('email', 'Email', input('email', u.email, `type="email" maxlength="120" ${ro}`))}${field('phone', 'Phone', input('phone', u.phone, `type="tel" placeholder="+48 501 234 567" ${ro}`))}</div>
    ${edit ? `<div class="actions">${u.id ? `<button type="button" class="btn btn-danger btn-sm" data-delete>${I.trash}${t('Remove customer')}</button>` : ''}<span class="grow"></span><button type="submit" class="btn btn-primary">${u.id ? t('Save changes') : t('Add customer')}</button></div><div data-confirm></div>` : ''}
  </form>`;
};
export async function addressesHtml(id, edit) {
  const addresses = await get(`/api/customers/${id}/addresses`);
  return `<div class="section"><h3>${t('Addresses')}</h3>
    <div class="grid-wrap"><table><tbody>${addresses.map((a) => `<tr><td class="strong" style="width:90px">${esc(a.title)}</td><td>${esc(a.addressLine)}, ${esc(a.postalCode || '')} ${esc(a.city)}, ${esc(a.country)}</td>
      <td class="actions-cell">${edit ? `<button class="icon-btn" data-del-address="${a.id}" aria-label="${esc(t('Remove {name}', { name: a.title }))}">${I.trash}</button>` : ''}</td></tr>`).join('') || `<tr><td class="muted">${t('No addresses saved')}</td></tr>`}</tbody></table></div>
    ${edit ? `<form novalidate data-address data-clean style="margin-top:10px">
      <div class="row-3">${field('title', 'Label', input('title', '', `placeholder="${t('Home, Office…')}" maxlength="50"`))}${field('city', 'City', input('city', '', 'maxlength="80"'))}${field('postalCode', 'Postal code', input('postalCode', '', 'maxlength="15"'))}</div>
      <div class="row">${field('addressLine', 'Street and number', input('addressLine', '', 'maxlength="255"'))}${field('country', 'Country', input('country', 'Poland', 'maxlength="60"'))}</div>
      <button type="submit" class="btn btn-sm">${I.plus}${t('Add address')}</button></form>` : ''}</div>`;
}
export function mountCustomerForm(body, u) {
  const id = u?.id;
  const form = body.querySelector('[data-user]');
  if (!can('CUSTOMERS_MANAGE')) return;
  onSubmit(form, async (v, here) => {
    const res = await api(id ? 'PUT' : 'POST', id ? `/api/customers/${id}` : '/api/customers', { firstName: v.firstName, lastName: v.lastName, email: v.email, phone: orNull(v.phone) });
    toast(id ? t('{name} saved', { name: res.fullName }) : t('{name} added. Add an address next.', { name: res.fullName }));
    if (!here()) return;
    drawer.dirty = false;
    route();
    if (!id) editCustomer(res.id);
  });
  const addr = body.querySelector('[data-address]');
  if (addr) onSubmit(addr, async (v, here) => {
    await api('POST', `/api/customers/${id}/addresses`, { title: v.title, addressLine: v.addressLine, city: v.city, postalCode: orNull(v.postalCode), country: v.country, district: null });
    toast('Address added');
    if (here()) editCustomer(id);
  });
  $$('[data-del-address]', body).forEach((b) => b.onclick = async () => {
    const here = stillHere();
    try { await api('DELETE', `/api/customers/${id}/addresses/${b.dataset.delAddress}`); toast('Address removed'); if (here()) editCustomer(id); } catch (e) { toast(e.message, 'error'); }
  });
  body.querySelector('[data-delete]')?.addEventListener('click', () => confirmInline(body.querySelector('[data-confirm]'),
    t('Remove {name}? Past orders stay on record.', { name: u.fullName }), 'Remove customer', async (here) => { await api('DELETE', `/api/customers/${id}`); saved(t('{name} removed', { name: u.fullName }), here); }));
}
