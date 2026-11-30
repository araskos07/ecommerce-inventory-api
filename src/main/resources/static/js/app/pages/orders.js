// Orders: the list, one order's panel and the new-order form.
import { api, download, get } from '../api.js';
import { $, $$, view } from '../dom.js';
import { MOD, dateTime, money, plural, t } from '../format.js';
import { field, numOrNull, onSubmit, orNull, saved, select, textarea } from '../forms.js';
import { debounce, esc } from '../helpers.js';
import { I } from '../icons.js';
import { linesEditor } from '../lines.js';
import { sentForApproval } from './approvals.js';
import { editCustomer } from './customers.js';
import { claimView, route } from '../router.js';
import { can, lookups, rules } from '../session.js';
import { stillHere } from '../stay.js';
import { drawer, toast } from '../ui.js';
import { cell, grid, loading, pageHead, statusPill } from '../widgets.js';

export const orderQuery = { status: '', search: '', sort: 'created_desc', page: 0 };
export const orderSelection = new Set();

export async function renderOrders(live = claimView('orders')) {
  // A control of a page that is no longer shown draws nothing
  if (!live()) return;
  const filters = [['', 'All'], ['PENDING', 'Pending'], ['COMPLETED', 'Shipped'], ['CANCELLED', 'Cancelled']];
  view.innerHTML = pageHead('Orders', '', [can('REPORTS_VIEW') && `<button class="btn" data-export>${I.download}${t('Export CSV')}</button>`,
    can('ORDERS_CREATE') && `<button class="btn btn-primary" data-new>${I.plus}${t('New order')}</button>`].filter(Boolean).join(''), 'Sales') + `
    <div class="toolbar">
      <label class="search">${I.search}<input type="search" placeholder="${t('Order number, customer, email')}" aria-label="${t('Search orders')}" value="${esc(orderQuery.search)}" data-search></label>
      <div class="seg" role="group" aria-label="${t('Status')}">${filters.map(([v, l]) => `<button data-status="${v}" class="${v === orderQuery.status ? 'on' : ''}">${t(l)}</button>`).join('')}</div>
    </div><div id="list">${loading()}</div>`;
  view.querySelector('[data-export]')?.addEventListener('click', () => download('/api/reports/sales.csv', 'sales.csv'));
  view.querySelector('[data-new]')?.addEventListener('click', () => newOrder());
  $$('[data-status]', view).forEach((b) => b.addEventListener('click', () => { orderQuery.status = b.dataset.status; orderQuery.page = 0; orderSelection.clear(); renderOrders(); }));
  const load = async () => {
    // Paging, sorting and the search run later; they draw nothing once the page has been left
    if (!live()) return;
    const qs = new URLSearchParams({ page: orderQuery.page, size: 25, sort: orderQuery.sort });
    if (orderQuery.status) qs.set('status', orderQuery.status);
    if (orderQuery.search) qs.set('search', orderQuery.search);
    const page = await get('/api/orders?' + qs);
    if (!live()) return;
    grid($('#list', view), {
      rows: page.content, key: (o) => o.id, onRow: (o) => openOrder(o.id), emptyTitle: 'No orders found', emptyText: 'Try another filter or search.',
      selected: can('ORDERS_FULFIL') ? orderSelection : null, canSelect: (o) => o.status === 'PENDING',
      selectionBar: (sel) => `<span class="grow">${t('{n} selected', { n: plural(sel.size, 'pending order') })}</span><button class="btn btn-sm btn-primary" data-bulk-ship>${I.truck}${t('Mark as shipped')}</button><button class="btn btn-sm btn-ghost" data-bulk-clear>${t('Clear')}</button>`,
      afterSelectionDraw: (c) => {
        c.querySelector('[data-bulk-clear]')?.addEventListener('click', () => { orderSelection.clear(); load(); });
        c.querySelector('[data-bulk-ship]')?.addEventListener('click', async (e) => {
          e.target.disabled = true;
          let ok = 0;
          for (const id of [...orderSelection]) { try { await api('POST', `/api/orders/${id}/complete`); ok++; orderSelection.delete(id); } catch (err) { toast(err.message, 'error'); } }
          toast(t('{n} marked as shipped', { n: plural(ok, 'order') })); load();
        });
      },
      server: { ...page, sortKey: orderQuery.sort, onSort: (s) => { orderQuery.sort = s; orderQuery.page = 0; load(); }, onPage: (n) => { orderQuery.page = n; load(); } },
      pageSize: 25,
      columns: [
        { key: 'orderNumber', label: 'Order', render: (o) => `<span class="strong">${esc(o.orderNumber)}</span>` },
        { key: 'customer', label: 'Customer', render: (o) => cell(esc(o.customerName), esc(o.customerEmail)) },
        { key: 'created', label: 'Placed', sort: 'created', render: (o) => `<span class="muted nowrap">${dateTime(o.createdAt)}</span>` },
        { key: 'items', label: 'Units', cls: 'num', render: (o) => o.itemCount },
        { key: 'status', label: 'Status', render: (o) => statusPill(o.status) },
        { key: 'total', label: 'Total', cls: 'num', sort: 'total', render: (o) => `<span class="strong">${money(o.totalAmount)}</span>` },
      ],
    });
  };
  view.querySelector('[data-search]').addEventListener('input', debounce((e) => { orderQuery.search = e.target.value.trim(); orderQuery.page = 0; load(); }));
  await load();
}

export async function openOrder(id) {
  const [o, r] = await Promise.all([get(`/api/orders/${id}`), rules()]);
  const cancelNeedsApproval = r.orderCancelNeedsApproval && !can('APPROVALS_DECIDE');
  const canComplete = o.status === 'PENDING' && can('ORDERS_FULFIL');
  const canCancel = o.status === 'PENDING' && can('ORDERS_CANCEL');
  drawer.open(o.orderNumber, `
    <div class="kv-strip"><div><span>${t('Status')}</span>${statusPill(o.status)}</div><div><span>${t('Total')}</span><strong>${money(o.totalAmount)}</strong></div><div><span>${t('Units')}</span><strong>${o.itemCount}</strong></div><div><span>${t('Placed')}</span><strong style="font-size:13px">${dateTime(o.createdAt)}</strong></div></div>
    <dl class="facts">
      <dt>${t('Customer')}</dt><dd>${can('CUSTOMERS_VIEW') ? `<a href="#" data-customer>${esc(o.customerName)}</a>` : esc(o.customerName)} <span class="faint">${esc(o.customerEmail)}</span></dd>
      <dt>${t('Ship to')}</dt><dd>${esc(o.shippingAddress || t('No address'))}</dd>
      ${o.note ? `<dt>${t('Note')}</dt><dd>${esc(o.note)}</dd>` : ''}
    </dl>
    <div class="section"><h3>${t('Items')}</h3>
      <div class="grid-wrap"><table><thead><tr><th>${t('Product')}</th><th class="num">${t('Qty')}</th><th class="num">${t('Unit price')}</th><th class="num">${t('Line total')}</th></tr></thead>
      <tbody>${o.items.map((i) => `<tr><td>${cell(esc(i.productName), esc(i.sku))}</td><td class="num">${i.quantity}</td><td class="num">${money(i.unitPrice)}</td><td class="num strong">${money(i.lineTotal)}</td></tr>`).join('')}</tbody>
      <tfoot><tr><td colspan="3">${t('Order total')}</td><td class="num">${money(o.totalAmount)}</td></tr></tfoot></table></div></div>
    <div class="section"><h3>${t('Progress')}</h3><ul class="steps">
      <li class="done"><span>${t('Order placed')}</span><span class="faint small">${dateTime(o.createdAt)}</span></li>
      <li class="${o.status === 'COMPLETED' ? 'done' : o.status === 'CANCELLED' ? 'bad' : ''}"><span>${o.status === 'CANCELLED' ? t('Cancelled, stock returned') : o.status === 'COMPLETED' ? t('Shipped') : t('Waiting to be shipped')}</span><span class="faint small">${o.status === 'PENDING' ? '' : dateTime(o.updatedAt)}</span></li>
    </ul></div>
    ${canComplete || canCancel ? `<div class="drawer-foot">
      ${canCancel ? `<button class="btn btn-danger" data-cancel>${I.x}${cancelNeedsApproval ? t('Request cancellation') : t('Cancel order')}</button>` : ''}<span class="spacer"></span>
      ${canComplete ? `<button class="btn btn-primary" data-complete>${I.truck}${t('Mark as shipped')}</button>` : ''}</div><div data-confirm></div>` : ''}`, (body) => {
    body.querySelector('[data-customer]')?.addEventListener('click', (e) => { e.preventDefault(); editCustomer(o.customerId); });
    body.querySelector('[data-complete]')?.addEventListener('click', async () => {
      const here = stillHere();
      try { await api('POST', `/api/orders/${id}/complete`); saved(t('{n} marked as shipped', { n: o.orderNumber }), here); } catch (e) { toast(e.message, 'error'); }
    });
    body.querySelector('[data-cancel]')?.addEventListener('click', () => {
      const box = body.querySelector('[data-confirm]');
      box.innerHTML = `<div class="confirm"><p>${cancelNeedsApproval ? t('Cancelling needs approval from a manager. {o} stays pending until they decide.', { o: esc(o.orderNumber) }) : t('Cancel {o}? Its {n} go back into stock.', { o: esc(o.orderNumber), n: plural(o.itemCount, 'unit') })}</p>
        <input data-reason maxlength="300" aria-label="${t('Reason')}" placeholder="${t('Reason, e.g. customer changed their mind')}" style="margin-bottom:8px">
        <div class="actions"><button class="btn btn-sm btn-danger" data-yes>${cancelNeedsApproval ? t('Send request') : t('Cancel order')}</button><button class="btn btn-sm" data-no>${t('Keep order')}</button></div></div>`;
      box.querySelector('[data-no]').onclick = () => { box.innerHTML = ''; };
      box.querySelector('[data-yes]').onclick = async (e) => {
        e.target.disabled = true;
        const here = stillHere();
        try {
          const res = await api('POST', `/api/orders/${id}/cancel`, { reason: orNull(box.querySelector('[data-reason]').value.trim()) });
          if (here()) drawer.close(true);
          if (res.approval) sentForApproval(res.approval); else toast(t('{o} cancelled, stock returned', { o: o.orderNumber }));
          if (here()) route();
        } catch (err) { toast(err.message, 'error'); e.target.disabled = false; }
      };
      box.querySelector('[data-reason]').focus();
    });
  }, { tools: `<button class="btn btn-sm btn-ghost no-print" type="button" data-print title="${t('Print packing slip')}">${I.print}${t('Print')}</button>` });
}

export async function newOrder() {
  const [customers, products] = await Promise.all([lookups.customers(), lookups.products()]);
  drawer.open('New order', `
    <form novalidate id="order-form">
      <div class="row">
        ${field('customerId', 'Customer', select('customerId', [{ value: '', label: 'Choose a customer…' }, ...customers.map((c) => ({ value: c.id, label: `${c.fullName} (${c.email})` }))], ''))}
        ${field('addressId', 'Ship to', select('addressId', [{ value: '', label: 'Choose a customer first' }], ''))}
      </div>
      <div class="field" data-field="items"><label>${t('Items')}</label><div class="lines"></div>
        <div class="lines-foot"><button type="button" class="btn btn-sm" data-add-line>${I.plus}${t('Add line')}</button><span>${t('Total')} <strong data-total></strong></span></div></div>
      ${field('note', 'Note (optional)', textarea('note', '', 'maxlength="500" rows="2"'))}
      <div class="drawer-foot"><span class="small faint">${t('Prices come from the catalogue.')} <kbd style="border-color:var(--line-2);color:var(--ink-2)">${MOD} Enter</kbd> ${t('saves')}.</span><span class="spacer"></span><button type="submit" class="btn btn-primary">${t('Create order')}</button></div>
    </form>`, (body) => {
    const form = body.querySelector('form');
    const read = linesEditor(form, products, false);
    form.querySelector('#f-customerId').addEventListener('change', async (e) => {
      const sel = form.querySelector('#f-addressId');
      if (!e.target.value) { sel.innerHTML = `<option value="">${t('Choose a customer first')}</option>`; return; }
      const addresses = await get(`/api/customers/${e.target.value}/addresses`);
      sel.innerHTML = addresses.length ? addresses.map((a) => `<option value="${a.id}">${esc(a.title)}: ${esc(a.addressLine)}, ${esc(a.city)}</option>`).join('') : `<option value="">${t('No saved address')}</option>`;
    });
    onSubmit(form, async (v, here) => {
      const items = read().map((l) => ({ productId: l.productId, quantity: l.quantity }));
      const created = await api('POST', '/api/orders', { customerId: numOrNull(v.customerId), addressId: numOrNull(v.addressId), note: orNull(v.note), items });
      toast(t('{o} created for {a}', { o: created.orderNumber, a: money(created.totalAmount) }));
      // The new order is shown in the list, unless the person has gone somewhere else meanwhile
      if (!here()) return;
      drawer.close(true);
      if (location.hash !== '#/orders') location.hash = '#/orders'; else route();
    });
  });
}
