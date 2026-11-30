// Depotly back office: a dependency-free single page app on top of the REST API.
// What each person sees is driven by the permissions the server returns at sign-in. This entry module starts it.
import { ApiError, SESSION_HEADERS, api, download, get, renewSession, saveCsv, tokens } from './app/api.js';
import { assistant } from './app/assistant.js';
import { barChart, delta, hbars, sparkline } from './app/charts.js';
import { $, $$, backdrop, drawerEl, view } from './app/dom.js';
import { MOD, ago, date, dateTime, money, moneyShort, plural, t, today } from './app/format.js';
import { field, input, numOrNull, onSubmit, orNull, saved, select, textarea } from './app/forms.js';
import { customerTotals, debounce, esc, shelfAisles } from './app/helpers.js';
import { I } from './app/icons.js';
import { refreshCounts } from './app/nav.js';
import { resetRoute, route } from './app/router.js';
import { can, lookups, rules, session } from './app/session.js';
import { langPicker, mountLangPicker, toggleTheme } from './app/shell.js';
import { closePop, confirmInline, copyText, drawer, toast } from './app/ui.js';
import { RANK, avatar, cell, empty, grid, loading, meter, movePill, pageHead, pill, productImage, roleChip, sentForApproval, statusPill, thumb } from './app/widgets.js';

// ---------- Overview ----------

export async function renderDashboard() {
  view.innerHTML = pageHead('Overview', '') + loading();
  const [d, pending] = await Promise.all([get('/api/dashboard'), get('/api/approvals?status=PENDING')]);
  const quick = [
    can('ORDERS_CREATE') && `<button class="btn btn-primary" data-act="order">${I.plus}${t('New order')}</button>`,
    can('PURCHASES_CREATE') && `<button class="btn" data-act="purchase">${I.truck}${t('Receive goods')}</button>`,
    can('STOCK_ADJUST') && `<button class="btn" data-act="adjust">${I.stock}${t('Adjust stock')}</button>`,
  ].filter(Boolean).join('');
  const fig = (label, value, foot = '', cls = '') => `<div class="figure ${cls}"><div class="label">${t(label)}</div><div class="value">${value}</div><div class="foot">${t(foot)}</div></div>`;
  const decider = can('APPROVALS_DECIDE');
  const hasRevenue = d.revenueLast30Days != null;
  view.innerHTML = pageHead('Overview', `${new Date().toLocaleDateString(I18N.locale, { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' })}. ${t('Last 30 days unless stated.')}`, quick) +
    (pending.length ? `<div class="notice warn">${I.clock}<span class="grow">${decider ? t('<strong>{n}</strong> waiting for your decision.', { n: plural(pending.length, 'request') }) : t('{n} of yours waiting for a manager.', { n: plural(pending.length, 'request') })}</span><a class="btn btn-sm" href="#/approvals">${decider ? t('Review') : t('See status')}</a></div>` : '') + `
    <section class="figures">
      ${hasRevenue ? fig('Revenue', moneyShort(d.revenueLast30Days), `${sparkline((d.salesLast14Days || []).map((x) => Number(x.total)))}${delta(d.revenueLast30Days, d.revenuePrevious30Days)}`) : ''}
      ${fig('Orders', d.ordersLast30Days, delta(d.ordersLast30Days, d.ordersPrevious30Days))}
      ${hasRevenue ? fig('Average order', d.ordersLast30Days ? money(Number(d.revenueLast30Days) / d.ordersLast30Days) : '—', 'Revenue ÷ orders') : ''}
      ${d.inventoryValue != null ? fig('Stock value', moneyShort(d.inventoryValue), 'At selling price') : ''}
      ${fig('Below reorder level', d.lowStockCount, d.lowStockCount ? (can('STOCK_VIEW') ? `<a href="#/stock">${t('Open stock')}</a>` : '') : t('All healthy'), d.lowStockCount ? 'alert' : '')}
      ${fig('Customers', d.customerCount, t('{n} orders all time', { n: d.orderCount }))}
    </section>
    <div class="cols">
      <div class="stack">
        ${d.salesLast14Days != null ? `<section class="panel"><div class="panel-head"><h2>${t('Sales, last 14 days')}</h2>${can('REPORTS_VIEW') ? `<a href="#/reports">${t('Reports')}</a>` : ''}</div><div class="panel-body">${barChart(d.salesLast14Days)}</div></section>` : ''}
        ${can('ORDERS_VIEW') ? `<section class="panel"><div class="panel-head"><h2>${t('Latest orders')}</h2><a href="#/orders">${t('All orders')}</a></div><div id="dash-orders"></div></section>` : ''}
      </div>
      <div class="stack">
        <section class="panel"><div class="panel-head"><h2>${t('Below reorder level')}</h2>${can('PURCHASES_CREATE') && d.lowStockProducts.length ? `<button class="btn btn-sm" data-act="reorder">${t('Reorder all')}</button>` : ''}</div>
          <div class="panel-body" style="padding-top:4px">${d.lowStockProducts.length ? `<table><tbody>${d.lowStockProducts.map((s) => `<tr><td style="padding-left:0">${cell(esc(s.productName), `${esc(s.sku)}, ${t('reorder at {n}', { n: s.lowStockThreshold })}`)}</td><td style="width:150px;padding-right:0">${meter(s.quantity, s.lowStockThreshold)}</td></tr>`).join('')}</tbody></table>`
            : `<p class="muted" style="margin:6px 0 0">${t('Every product is above its reorder level.')}</p>`}</div></section>
        ${d.topProducts != null ? `<section class="panel"><div class="panel-head"><h2>${t('Best sellers')}</h2></div>
          <div class="panel-body" style="padding-top:4px">${d.topProducts.length ? `<table><tbody>${d.topProducts.map((tp, i) => `<tr><td style="padding-left:0;width:18px" class="faint">${i + 1}</td><td>${cell(esc(tp.name), t('{n} sold', { n: tp.quantity }))}</td><td class="num strong" style="padding-right:0">${tp.revenue != null ? money(tp.revenue) : ''}</td></tr>`).join('')}</tbody></table>`
            : `<p class="muted" style="margin:6px 0 0">${t('No sales in the last 30 days.')}</p>`}</div></section>` : ''}
      </div>
    </div>`;
  const act = (n, fn) => view.querySelector(`[data-act=${n}]`)?.addEventListener('click', fn);
  act('order', () => newOrder());
  act('purchase', () => newPurchase());
  act('adjust', () => adjustStock());
  act('reorder', () => newPurchase(reorderLines(d.lowStockProducts)));
  const dashOrders = $('#dash-orders', view);
  if (dashOrders) {
    grid(dashOrders, {
      rows: d.recentOrders, key: (o) => o.id, pageSize: 8, onRow: (o) => openOrder(o.id),
      columns: [
        { key: 'orderNumber', label: 'Order', render: (o) => `<span class="strong">${esc(o.orderNumber)}</span>` },
        { key: 'customerName', label: 'Customer', render: (o) => esc(o.customerName) },
        { key: 'createdAt', label: 'Placed', render: (o) => `<span class="muted">${dateTime(o.createdAt)}</span>` },
        { key: 'status', label: 'Status', render: (o) => statusPill(o.status) },
        ...(hasRevenue ? [{ key: 'totalAmount', label: 'Total', cls: 'num', render: (o) => `<span class="strong">${money(o.totalAmount)}</span>` }] : []),
      ],
    });
    dashOrders.querySelector('.grid-wrap').style.border = '0';
  }
}

/** Suggested reorder: enough to reach three times the reorder level. */
export const reorderLines = (stocks) => stocks.map((s) => ({ productId: s.productId, quantity: Math.max(1, s.lowStockThreshold * 3 - s.quantity) }));

// ---------- Approvals ----------

export const APPROVAL_TYPES = { PURCHASE: ['Purchase', I.purchases], STOCK_ADJUSTMENT: ['Stock correction', I.stock], ORDER_CANCEL: ['Cancellation', I.orders] };
export const approvalState = { tab: 'PENDING', grid: {} };

export async function renderApprovals() {
  const decider = can('APPROVALS_DECIDE');
  const r = await rules();
  view.innerHTML = pageHead(decider ? t('Approvals') : t('My requests'),
    decider ? t('Approving carries the action out immediately. Nobody can decide their own request.') : t('Actions over the limits wait here until a manager decides.')) + `
    <div class="toolbar"><div class="seg" role="group" aria-label="${t('Filter')}">${[['PENDING', 'Waiting'], ['APPROVED', 'Approved'], ['REJECTED', 'Rejected'], ['', 'All']].map(([v, l]) => `<button data-tab="${v}" class="${v === approvalState.tab ? 'on' : ''}">${t(l)}</button>`).join('')}</div>
      <span class="grow"></span><span class="small muted">${t('Limits: purchases over {a}, corrections over {n} units', { a: money(r.purchaseThreshold), n: r.stockAdjustmentThreshold })}${r.orderCancelNeedsApproval ? t(', all staff cancellations') : ''}${r.cumulativeThresholds ? t(', counted over 24 hours') : ''}${can('SETTINGS_MANAGE') ? ` &nbsp;<a href="#/rules">${t('Change')}</a>` : ''}</span></div>
    <div id="list">${loading()}</div>`;
  $$('[data-tab]', view).forEach((b) => b.onclick = () => { approvalState.tab = b.dataset.tab; renderApprovals(); });
  const items = await get('/api/approvals' + (approvalState.tab ? `?status=${approvalState.tab}` : ''));
  const me = session.user.fullName;
  grid($('#list', view), {
    rows: items, key: (a) => a.id, state: approvalState.grid, emptyTitle: approvalState.tab === 'PENDING' ? t('Nothing is waiting') : t('No requests here'),
    columns: [
      { key: 'type', label: 'Type', value: (a) => a.type, render: (a) => `<span class="person">${APPROVAL_TYPES[a.type][1]}${t(APPROVAL_TYPES[a.type][0])}</span>` },
      { key: 'summary', label: 'Request', value: (a) => a.summary, render: (a) => `${cell(esc(I18N.server(a.summary)), a.reason ? `${t('Reason')}: ${esc(a.reason)}` : '')}${a.status !== 'PENDING' ? `<div class="cell-sub">${t(a.status === 'APPROVED' ? 'Approved by {name}' : 'Rejected by {name}', { name: esc(a.decidedByName) })} ${ago(a.decidedAt)}${a.decisionNote ? `: “${esc(a.decisionNote)}”` : ''}</div>` : ''}` },
      { key: 'requestedByName', label: 'Asked by', value: (a) => a.requestedByName, render: (a) => cell(esc(a.requestedByName), ago(a.createdAt)) },
      { key: 'amount', label: 'Value', cls: 'num', value: (a) => Number(a.amount ?? a.quantity ?? 0), render: (a) => `<span class="strong">${a.amount ? money(a.amount) : a.type === 'STOCK_ADJUSTMENT' ? `${a.quantity > 0 ? '+' : ''}${plural(a.quantity, 'unit')}` : '—'}</span>` },
      { key: 'status', label: 'Status', value: (a) => a.status, render: (a) => statusPill(a.status) },
      ...(decider ? [{ key: 'decide', label: 'Decision', render: (a) => a.status !== 'PENDING' ? '' : a.requestedByName === me ? `<span class="small faint">${t('Your own request')}</span>`
        : `<div class="decide" data-decide="${a.id}"><input maxlength="300" placeholder="${t('Note (optional)')}" aria-label="${t('Decision note')}"><button class="btn btn-sm btn-ok" data-v="approve">${I.check}${t('Approve')}</button><button class="btn btn-sm btn-danger" data-v="reject">${I.x}${t('Reject')}</button></div>` }] : []),
    ],
    afterDraw: (c) => $$('[data-decide]', c).forEach((box) => $$('[data-v]', box).forEach((b) => b.onclick = async () => {
      $$('button', box).forEach((x) => { x.disabled = true; });
      try {
        const res = await api('POST', `/api/approvals/${box.dataset.decide}/${b.dataset.v}`, { note: orNull(box.querySelector('input').value.trim()) });
        toast(`${b.dataset.v === 'approve' ? t('Approved') : t('Rejected')}: ${I18N.server(res.summary)}`);
        session.rules = null; refreshCounts(); renderApprovals();
      } catch (e) { toast(e.message, 'error'); $$('button', box).forEach((x) => { x.disabled = false; }); }
    })),
  });
}

// ---------- Orders ----------

export const orderQuery = { status: '', search: '', sort: 'created_desc', page: 0 };
export const orderSelection = new Set();

export async function renderOrders() {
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
    const qs = new URLSearchParams({ page: orderQuery.page, size: 25, sort: orderQuery.sort });
    if (orderQuery.status) qs.set('status', orderQuery.status);
    if (orderQuery.search) qs.set('search', orderQuery.search);
    const page = await get('/api/orders?' + qs);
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
      try { await api('POST', `/api/orders/${id}/complete`); saved(t('{n} marked as shipped', { n: o.orderNumber })); } catch (e) { toast(e.message, 'error'); }
    });
    body.querySelector('[data-cancel]')?.addEventListener('click', () => {
      const box = body.querySelector('[data-confirm]');
      box.innerHTML = `<div class="confirm"><p>${cancelNeedsApproval ? t('Cancelling needs approval from a manager. {o} stays pending until they decide.', { o: esc(o.orderNumber) }) : t('Cancel {o}? Its {n} go back into stock.', { o: esc(o.orderNumber), n: plural(o.itemCount, 'unit') })}</p>
        <input data-reason maxlength="300" placeholder="${t('Reason, e.g. customer changed their mind')}" style="margin-bottom:8px">
        <div class="actions"><button class="btn btn-sm btn-danger" data-yes>${cancelNeedsApproval ? t('Send request') : t('Cancel order')}</button><button class="btn btn-sm" data-no>${t('Keep order')}</button></div></div>`;
      box.querySelector('[data-no]').onclick = () => { box.innerHTML = ''; };
      box.querySelector('[data-yes]').onclick = async (e) => {
        e.target.disabled = true;
        try {
          const res = await api('POST', `/api/orders/${id}/cancel`, { reason: orNull(box.querySelector('[data-reason]').value.trim()) });
          drawer.close(true);
          if (res.approval) sentForApproval(res.approval); else toast(t('{o} cancelled, stock returned', { o: o.orderNumber }));
          route();
        } catch (err) { toast(err.message, 'error'); e.target.disabled = false; }
      };
      box.querySelector('[data-reason]').focus();
    });
  }, { tools: `<button class="btn btn-sm btn-ghost no-print" type="button" data-print title="${t('Print packing slip')}">${I.print}${t('Print')}</button>` });
}

/** Searchable product picker. Type a name or SKU; arrows and Enter pick. */
export function combo(products, { withStock = true } = {}) {
  const wrap = document.createElement('div');
  wrap.className = 'combo';
  wrap.innerHTML = `<input placeholder="${t('Search product or SKU')}" aria-label="${t('Product')}" autocomplete="off" data-product-input>`;
  const inp = wrap.querySelector('input');
  let list = null, at = 0, shown = [];
  wrap.value = null;
  const close = () => { list?.remove(); list = null; };
  const pick = (p) => { wrap.value = p; inp.value = p.name; close(); wrap.dispatchEvent(new CustomEvent('pick', { detail: p })); };
  const paint = () => {
    const q = inp.value.trim().toLowerCase();
    shown = products.filter((p) => !q || p.name.toLowerCase().includes(q) || p.sku.toLowerCase().includes(q)).slice(0, 40);
    at = Math.min(at, Math.max(shown.length - 1, 0));
    if (!list) { list = document.createElement('ul'); list.className = 'combo-list'; wrap.appendChild(list); }
    list.innerHTML = shown.length ? shown.map((p, i) => `<li data-i="${i}" class="${i === at ? 'on' : ''}">${thumb(p)}<div class="grow"><div>${esc(p.name)}</div><div>${esc(p.sku)}, ${money(p.price)}${withStock ? `, ${t('{n} on hand', { n: p.stockQuantity })}` : ''}</div></div></li>`).join('') : `<li class="none">${t('No product matches')}</li>`;
    $$('[data-i]', list).forEach((li) => { li.onmousedown = (e) => { e.preventDefault(); pick(shown[li.dataset.i]); }; });
  };
  inp.addEventListener('focus', () => { inp.select(); paint(); });
  inp.addEventListener('input', () => { wrap.value = null; at = 0; paint(); });
  inp.addEventListener('blur', () => setTimeout(() => { close(); if (wrap.value) inp.value = wrap.value.name; }, 120));
  inp.addEventListener('keydown', (e) => {
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') { e.preventDefault(); if (!list) paint(); at = Math.max(0, Math.min(shown.length - 1, at + (e.key === 'ArrowDown' ? 1 : -1))); paint(); list.children[at]?.scrollIntoView({ block: 'nearest' }); }
    if (e.key === 'Enter' && list && shown[at]) { e.preventDefault(); pick(shown[at]); }
    if (e.key === 'Escape' && list) { e.stopPropagation(); close(); }
  });
  wrap.set = (p) => { wrap.value = p; inp.value = p ? p.name : ''; };
  return wrap;
}

/** Line items for orders and purchases, with a live total. */
export function linesEditor(container, products, withCost, initial = []) {
  const byId = Object.fromEntries(products.map((p) => [String(p.id), p]));
  const lines = container.querySelector('.lines');
  const totalEl = container.querySelector('[data-total]');
  lines.innerHTML = `<div class="line line-head ${withCost ? '' : 'no-cost'}"><span>${t('Product')}</span><span class="num">${t('Qty')}</span>${withCost ? `<span class="num">${t('Unit cost')}</span>` : ''}<span class="num">${t('Line total')}</span><span></span></div>`;
  const read = () => $$('.line[data-row]', lines).map((r) => ({
    productId: r.picker.value?.id ?? null,
    quantity: numOrNull(r.querySelector('[data-qty]').value),
    unitCost: withCost ? numOrNull(r.querySelector('[data-cost]').value) : undefined,
    product: r.picker.value,
  })).filter((l) => l.productId);
  const recalc = () => {
    let total = 0;
    $$('.line[data-row]', lines).forEach((r) => {
      const p = r.picker.value, qty = Number(r.querySelector('[data-qty]').value || 0);
      const unit = withCost ? Number(r.querySelector('[data-cost]').value || 0) : p ? Number(p.price) : 0;
      const sum = p ? unit * qty : 0;
      total += sum;
      r.querySelector('.sum').textContent = p ? money(sum) : '';
      const over = !withCost && p && qty > p.stockQuantity;
      r.querySelector('[data-qty]').title = over ? t('Only {n} on hand', { n: p.stockQuantity }) : '';
      r.querySelector('[data-qty]').setAttribute('aria-invalid', over ? 'true' : 'false');
    });
    totalEl.textContent = money(total);
    container.dispatchEvent(new CustomEvent('lines', { detail: { total } }));
  };
  const add = (init) => {
    const row = document.createElement('div');
    row.className = 'line' + (withCost ? '' : ' no-cost');
    row.dataset.row = '1';
    row.picker = combo(products, { withStock: !withCost });
    row.appendChild(row.picker);
    row.insertAdjacentHTML('beforeend', `<input type="number" min="1" value="${init?.quantity || 1}" aria-label="${t('Quantity')}" data-qty class="num">
      ${withCost ? `<input class="cost-in num" type="number" min="0" step="0.01" placeholder="0.00" aria-label="${t('Unit cost')}" data-cost>` : ''}
      <span class="sum"></span><button type="button" class="icon-btn" aria-label="${t('Remove line')}" title="${t('Remove line')}">${I.trash}</button>`);
    row.querySelector('button').onclick = () => { row.remove(); if (!$$('.line[data-row]', lines).length) add(); recalc(); };
    row.addEventListener('input', recalc);
    row.picker.addEventListener('pick', (e) => {
      if (withCost && !row.querySelector('[data-cost]').value) row.querySelector('[data-cost]').value = (e.detail.price * 0.62).toFixed(2);
      recalc(); row.querySelector('[data-qty]').focus(); row.querySelector('[data-qty]').select();
    });
    if (init?.productId && byId[init.productId]) {
      row.picker.set(byId[init.productId]);
      if (withCost) row.querySelector('[data-cost]').value = (byId[init.productId].price * 0.62).toFixed(2);
    }
    lines.appendChild(row);
    return row;
  };
  container.querySelector('[data-add-line]').onclick = () => { add().picker.querySelector('input').focus(); };
  (initial.length ? initial : [null]).forEach((l) => add(l));
  recalc();
  return read;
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
    onSubmit(form, async (v) => {
      const items = read().map((l) => ({ productId: l.productId, quantity: l.quantity }));
      const created = await api('POST', '/api/orders', { customerId: numOrNull(v.customerId), addressId: numOrNull(v.addressId), note: orNull(v.note), items });
      drawer.close(true);
      toast(t('{o} created for {a}', { o: created.orderNumber, a: money(created.totalAmount) }));
      if (location.hash !== '#/orders') location.hash = '#/orders'; else route();
    });
  });
}

// ---------- Customers ----------

export const customerState = { search: '', grid: { sort: 'name', dir: 'asc' } };

export async function renderCustomers() {
  view.innerHTML = pageHead('Customers', '', [`<button class="btn" data-export>${I.download}${t('Export CSV')}</button>`,
    can('CUSTOMERS_MANAGE') && `<button class="btn btn-primary" data-new>${I.plus}${t('New customer')}</button>`].filter(Boolean).join(''), 'Sales') + `
    <div class="toolbar"><label class="search">${I.search}<input type="search" placeholder="${t('Name, email or phone')}" aria-label="${t('Search customers')}" value="${esc(customerState.search)}" data-search></label></div>
    <div id="list">${loading()}</div>`;
  view.querySelector('[data-new]')?.addEventListener('click', () => editCustomer(null));
  const [users, statRows] = await Promise.all([lookups.customers(), get('/api/customers/stats')]);
  const stats = new Map(statRows.map((r) => [r.customerId, r]));
  const st = (u) => stats.get(u.id) || { orders: 0, spent: 0, lastOrderAt: null };
  let shown = users;
  view.querySelector('[data-export]').onclick = () => saveCsv('customers.csv',
    [t('Name'), t('Email'), t('Phone'), t('Orders'), t('Lifetime value'), t('Last order'), t('Customer since')],
    shown.map((u) => [u.fullName, u.email, u.phone || '', st(u).orders, Number(st(u).spent).toFixed(2), (st(u).lastOrderAt || '').slice(0, 10), (u.createdAt || '').slice(0, 10)]));
  const paint = () => {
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
  onSubmit(form, async (v) => {
    const res = await api(id ? 'PUT' : 'POST', id ? `/api/customers/${id}` : '/api/customers', { firstName: v.firstName, lastName: v.lastName, email: v.email, phone: orNull(v.phone) });
    drawer.dirty = false;
    toast(id ? t('{name} saved', { name: res.fullName }) : t('{name} added. Add an address next.', { name: res.fullName }));
    route();
    if (!id) editCustomer(res.id);
  });
  const addr = body.querySelector('[data-address]');
  if (addr) onSubmit(addr, async (v) => {
    await api('POST', `/api/customers/${id}/addresses`, { title: v.title, addressLine: v.addressLine, city: v.city, postalCode: orNull(v.postalCode), country: v.country, district: null });
    toast('Address added'); editCustomer(id);
  });
  $$('[data-del-address]', body).forEach((b) => b.onclick = async () => {
    try { await api('DELETE', `/api/customers/${id}/addresses/${b.dataset.delAddress}`); toast('Address removed'); editCustomer(id); } catch (e) { toast(e.message, 'error'); }
  });
  body.querySelector('[data-delete]')?.addEventListener('click', () => confirmInline(body.querySelector('[data-confirm]'),
    t('Remove {name}? Past orders stay on record.', { name: u.fullName }), 'Remove customer', async () => { await api('DELETE', `/api/customers/${id}`); saved(t('{name} removed', { name: u.fullName })); }));
}

// ---------- Products ----------

export const productQuery = { search: '', categoryId: '', sort: 'name_asc', page: 0 };

export async function renderProducts() {
  const categories = await lookups.categories();
  view.innerHTML = pageHead('Products', '', [can('PRODUCTS_MANAGE') && `<button class="btn" data-export>${I.download}${t('Export CSV')}</button>`,
    can('PRODUCTS_MANAGE') && `<button class="btn btn-primary" data-new>${I.plus}${t('New product')}</button>`].filter(Boolean).join(''), 'Inventory') + `
    <div class="toolbar">
      <label class="search">${I.search}<input type="search" placeholder="${t('Name or SKU')}" aria-label="${t('Search products')}" value="${esc(productQuery.search)}" data-search></label>
      ${select('categoryFilter', [{ value: '', label: 'All categories' }, ...categories.map((c) => ({ value: c.id, label: c.parentId ? `   ${c.name}` : c.name }))], productQuery.categoryId, `aria-label="${t('Filter by category')}" data-category`)}
    </div><div id="list">${loading()}</div>`;
  view.querySelector('[data-new]')?.addEventListener('click', () => editProduct(null, categories));
  view.querySelector('[data-export]')?.addEventListener('click', () => download('/api/products/export.csv', 'products.csv'));
  const load = async () => {
    const qs = new URLSearchParams({ page: productQuery.page, size: 25, sort: productQuery.sort });
    if (productQuery.search) qs.set('search', productQuery.search);
    if (productQuery.categoryId) qs.set('categoryId', productQuery.categoryId);
    const page = await get('/api/products?' + qs);
    grid($('#list', view), {
      rows: page.content, key: (p) => p.id, onRow: (p) => editProduct(p.id, categories), emptyTitle: 'No products match', pageSize: 25,
      server: { ...page, sortKey: productQuery.sort, onSort: (s) => { productQuery.sort = s; productQuery.page = 0; load(); }, onPage: (n) => { productQuery.page = n; load(); } },
      columns: [
        { key: 'name', label: 'Product', sort: 'name', render: (p) => `<div class="person">${thumb(p)}<div class="grow">${cell(esc(p.name), esc(p.sku))}</div></div>` },
        { key: 'category', label: 'Category', render: (p) => `<span class="muted">${esc(p.categoryName || 'Uncategorised')}</span>` },
        { key: 'price', label: 'Price', cls: 'num', sort: 'price', render: (p) => `<span class="strong">${money(p.price)}</span>` },
        { key: 'stock', label: 'On hand', render: (p) => meter(p.stockQuantity, p.lowStockThreshold) },
        { key: 'value', label: 'Stock value', cls: 'num', render: (p) => money(p.price * p.stockQuantity) },
        { key: 'created', label: 'Added', sort: 'created', render: (p) => `<span class="muted">${date(p.createdAt)}</span>` },
      ],
    });
  };
  view.querySelector('[data-search]').addEventListener('input', debounce((e) => { productQuery.search = e.target.value.trim(); productQuery.page = 0; load(); }));
  view.querySelector('[data-category]').addEventListener('change', (e) => { productQuery.categoryId = e.target.value; productQuery.page = 0; load(); });
  await load();
}

export async function editProduct(id, categories) {
  categories = categories || await lookups.categories();
  const edit = can('PRODUCTS_MANAGE');
  if (!id) { drawer.open('New product', productForm({}, categories, true), (body) => mountProductForm(body, null, categories)); return; }
  const p = await get(`/api/products/${id}`);
  drawer.open(p.name, '', null, { tabs: [
    { id: 'details', label: 'Details', render: () => `<div class="kv-strip"><div><span>${t('Price')}</span><strong>${money(p.price)}</strong></div><div><span>${t('On hand')}</span><strong>${p.stockQuantity}</strong></div><div><span>${t('Reorder at')}</span><strong>${p.lowStockThreshold}</strong></div><div><span>${t('Stock value')}</span><strong>${money(p.price * p.stockQuantity)}</strong></div></div>${productForm(p, categories, edit)}${edit ? photoHtml(p) : ''}`, mount: (body) => mountProductForm(body, p, categories) },
    ...(can('STOCK_VIEW') ? [{ id: 'moves', label: 'Stock history', render: async () => {
      const moves = (await get(`/api/stock/movements?productId=${id}&size=100`)).content;
      return `<div class="grid-wrap"><table><thead><tr><th>${t('When')}</th><th>${t('Type')}</th><th class="num">${t('Quantity change')}</th><th class="num">${t('After')}</th><th>${t('Reference')}</th></tr></thead><tbody>
        ${moves.map((m) => `<tr><td class="muted nowrap">${dateTime(m.createdAt)}</td><td>${movePill(m.type)}</td><td class="num strong ${m.quantityChange > 0 ? 'ok-text' : ''}">${m.quantityChange > 0 ? '+' : ''}${m.quantityChange}</td><td class="num">${m.quantityAfter}</td><td class="small muted">${esc(m.reference || '')}</td></tr>`).join('') || `<tr><td colspan="5" class="muted">${t('No movements yet')}</td></tr>`}
        </tbody></table></div>`;
    } }] : []),
    { id: 'prices', label: 'Price history', render: async () => {
      const prices = await get(`/api/products/${id}/prices`);
      return `<div class="grid-wrap"><table><thead><tr><th>${t('Valid from')}</th><th class="num">${t('Price')}</th><th class="num">${t('Price change')}</th></tr></thead><tbody>
        ${prices.map((h, i) => { const prev = prices[i + 1]; const ch = prev ? ((h.price - prev.price) / prev.price) * 100 : null;
          return `<tr><td class="muted">${dateTime(h.validFrom)}${i === 0 ? ` <span class="pill info">${t('current')}</span>` : ''}</td><td class="num strong">${money(h.price)}</td><td class="num ${ch > 0 ? 'ok-text' : ch < 0 ? 'danger-text' : 'faint'}">${ch === null ? t('first price') : `${ch > 0 ? '+' : ''}${ch.toFixed(1)}%`}</td></tr>`; }).join('')}
        </tbody></table></div>`;
    } },
  ] });
}
export const productForm = (p, categories, edit) => {
  const ro = edit ? '' : 'disabled';
  return `<form novalidate id="product-form">
    ${field('name', 'Name', input('name', p.name, `maxlength="150" ${ro}`))}
    <div class="row-3">
      ${field('sku', 'SKU', input('sku', p.sku, `maxlength="40" ${ro}`))}
      ${field('price', 'Price (EUR)', input('price', p.price, `type="number" min="0" step="0.01" ${ro}`))}
      ${field('lowStockThreshold', 'Reorder level', input('lowStockThreshold', p.lowStockThreshold ?? 5, `type="number" min="0" ${ro}`))}
    </div>
    ${field('categoryId', 'Category', select('categoryId', [{ value: '', label: 'Uncategorised' }, ...categories.map((c) => ({ value: c.id, label: c.name }))], p.categoryId, ro))}
    ${field('description', 'Description', textarea('description', p.description, `maxlength="1000" rows="3" ${ro}`))}
    ${!p.id ? `<p class="small muted">${t('New products start with zero stock; receive a purchase to fill the shelf.')}</p>` : ''}
    ${edit ? `<div class="actions">${p.id ? `<button type="button" class="btn btn-sm btn-danger" data-delete>${I.trash}${t('Delete product')}</button>` : ''}<span class="grow"></span><button type="submit" class="btn btn-primary">${p.id ? t('Save changes') : t('Create product')}</button></div><div data-confirm></div>` : ''}
  </form>`;
};
export const photoHtml = (p) => `<div class="section"><h3>${t('Photo')}</h3><div class="photo"><div class="photo-pic">${productImage(p)}</div>
  <div><p class="small muted" style="margin:0 0 8px">${p.imageUrl ? t('Uploaded photo.') : t('No photo yet, so a drawing is shown.')} ${t('JPG, PNG or WebP up to 3 MB.')}</p>
  <div class="actions"><label class="btn btn-sm">${I.plus}${p.imageUrl ? t('Replace') : t('Upload photo')}<input type="file" accept="image/jpeg,image/png,image/webp" data-photo hidden></label>
  ${p.imageUrl ? `<button type="button" class="btn btn-sm btn-danger" data-remove-photo>${t('Remove')}</button>` : ''}</div></div></div></div>`;
export function mountProductForm(body, p, categories) {
  if (!can('PRODUCTS_MANAGE')) return;
  const id = p?.id;
  onSubmit(body.querySelector('#product-form'), async (v) => {
    const payload = { name: v.name, sku: v.sku, description: orNull(v.description), categoryId: numOrNull(v.categoryId), price: numOrNull(v.price), lowStockThreshold: numOrNull(v.lowStockThreshold) };
    const res = await api(id ? 'PUT' : 'POST', id ? `/api/products/${id}` : '/api/products', payload);
    saved(t(id ? '{name} saved' : '{name} created', { name: res.name }));
  });
  body.querySelector('[data-photo]')?.addEventListener('change', async (e) => {
    const file = e.target.files[0];
    if (!file) return;
    const data = new FormData(); data.append('file', file);
    try { await api('POST', `/api/products/${id}/image`, data, true); toast('Photo uploaded'); drawer.dirty = false; editProduct(id, categories); route(); } catch (err) { toast(err.message, 'error'); }
  });
  body.querySelector('[data-remove-photo]')?.addEventListener('click', async () => {
    try { await api('DELETE', `/api/products/${id}/image`); toast('Photo removed'); editProduct(id, categories); route(); } catch (err) { toast(err.message, 'error'); }
  });
  body.querySelector('[data-delete]')?.addEventListener('click', () => confirmInline(body.querySelector('[data-confirm]'),
    t('Delete {name}? It leaves the catalogue; past orders keep it.', { name: p.name }), 'Delete product', async () => { await api('DELETE', `/api/products/${id}`); saved(t('{name} deleted', { name: p.name })); }));
}

// ---------- Stock ----------

export const stockState = { tab: 'levels', search: '', onlyLow: false, sort: 'quantity_asc', page: 0, movesPage: 0 };
export const stockSelection = new Set();
// Rows seen on any page, so a purchase can be made for products selected on several pages
export const stockSeen = new Map();
export const SHELF_MAP_LIMIT = 500;

export async function renderStock() {
  view.innerHTML = pageHead('Stock', '', [can('STOCK_ADJUST') && `<button class="btn" data-adjust>${I.stock}${t('Adjust stock')}</button>`,
    can('PURCHASES_CREATE') && `<button class="btn btn-primary" data-receive>${I.truck}${t('Receive goods')}</button>`].filter(Boolean).join(''), 'Inventory') + `
    <div id="stock-figs"></div>
    <div class="toolbar">
      <div class="seg" role="group" aria-label="${t('View')}">${[['levels', 'Levels'], ['map', 'Shelf map'], ['movements', 'History']].map(([v, l]) => `<button data-tab="${v}" class="${v === stockState.tab ? 'on' : ''}">${t(l)}</button>`).join('')}</div>
      <span class="sep"></span>
      <label class="search">${I.search}<input type="search" placeholder="${t('Product or SKU')}" aria-label="${t('Filter products')}" value="${esc(stockState.search)}" data-search></label>
      ${stockState.tab !== 'movements' ? `<label class="small" style="display:flex;gap:6px;align-items:center"><input type="checkbox" data-low ${stockState.onlyLow ? 'checked' : ''}>${t('Only at or below reorder level')}</label>` : ''}
    </div><div id="list">${loading()}</div>`;
  $$('[data-tab]', view).forEach((b) => b.addEventListener('click', () => { stockState.tab = b.dataset.tab; renderStock(); }));
  view.querySelector('[data-adjust]')?.addEventListener('click', () => adjustStock());
  view.querySelector('[data-receive]')?.addEventListener('click', () => newPurchase());
  const list = $('#list', view);
  // Figures over every product are summed by the server; the lists below load one page at a time
  const figures = await get('/api/stock/summary');
  $('#stock-figs', view).innerHTML = `<section class="figures">
    <div class="figure"><div class="label">${t('Products tracked')}</div><div class="value">${figures.products}</div></div>
    <div class="figure"><div class="label">${t('Units on hand')}</div><div class="value">${figures.units}</div></div>
    <div class="figure ${figures.lowStock ? 'alert' : ''}"><div class="label">${t('At or below reorder level')}</div><div class="value">${figures.lowStock}</div><div class="foot">${t('{n} out of stock', { n: figures.outOfStock })}</div></div>
    <div class="figure"><div class="label">${t('Value at selling price')}</div><div class="value">${moneyShort(Number(figures.value))}</div></div></section>`;
  const query = (params, withLow = true) => {
    const qs = new URLSearchParams(params);
    if (stockState.search) qs.set('search', stockState.search);
    if (withLow && stockState.onlyLow) qs.set('lowOnly', 'true');
    return qs;
  };
  let paint;
  if (stockState.tab === 'levels') {
    paint = async () => {
      const page = await get('/api/stock?' + query({ page: stockState.page, size: 25, sort: stockState.sort }));
      page.content.forEach((s) => stockSeen.set(s.productId, s));
      grid(list, {
        rows: page.content, key: (s) => s.productId, onRow: (s) => editProduct(s.productId), pageSize: 25, emptyTitle: 'No products match',
        selected: can('PURCHASES_CREATE') ? stockSelection : null, canSelect: () => true,
        selectionBar: (sel) => `<span class="grow">${t('{n} selected', { n: plural(sel.size, 'product') })}</span><button class="btn btn-sm btn-primary" data-po>${I.truck}${t('Create purchase for selected')}</button><button class="btn btn-sm btn-ghost" data-clear>${t('Clear')}</button>`,
        afterSelectionDraw: (c) => {
          c.querySelector('[data-clear]')?.addEventListener('click', () => { stockSelection.clear(); paint(); });
          c.querySelector('[data-po]')?.addEventListener('click', () => newPurchase(reorderLines([...stockSelection].map((id) => stockSeen.get(id)).filter(Boolean))));
        },
        server: { ...page, sortKey: stockState.sort, onSort: (s) => { stockState.sort = s; stockState.page = 0; paint(); }, onPage: (n) => { stockState.page = n; paint(); } },
        footer: (rows) => `<td colspan="4">${plural(rows.length, 'product')}</td><td class="num">${money(rows.reduce((s, x) => s + Number(x.stockValue), 0))}</td><td></td>`,
        columns: [
          { key: 'name', label: 'Product', sort: 'name', render: (s) => cell(esc(s.productName), `${esc(s.sku)}, ${esc(s.categoryName || 'Uncategorised')}`) },
          { key: 'level', label: 'On hand', sort: 'quantity', render: (s) => meter(s.quantity, s.lowStockThreshold) },
          { key: 'threshold', label: 'Reorder at', cls: 'num', sort: 'threshold', render: (s) => s.lowStockThreshold },
          { key: 'price', label: 'Unit price', cls: 'num', sort: 'price', render: (s) => money(s.unitPrice) },
          { key: 'value', label: 'Value', cls: 'num', render: (s) => `<span class="strong">${money(s.stockValue)}</span>` },
          { key: 'act', label: '', cls: 'actions-cell', render: (s) => can('STOCK_ADJUST') ? `<button class="btn btn-sm btn-ghost" data-adjust-id="${s.productId}">${t('Adjust')}</button>` : '' },
        ],
        afterDraw: (c) => $$('[data-adjust-id]', c).forEach((b) => b.onclick = () => adjustStock(b.dataset.adjustId)),
      });
    };
  } else if (stockState.tab === 'map') {
    // A top-down view of the shelves: one aisle per category, one bin per product, filled to its level
    paint = async () => {
      const page = await get('/api/stock?' + query({ size: SHELF_MAP_LIMIT, sort: 'name_asc' }));
      const rows = page.content;
      const aisles = shelfAisles(rows);
      list.innerHTML = rows.length ? `<div class="legend" style="margin:8px 2px 10px"><span><i style="background:color-mix(in srgb,var(--ok) 35%,transparent)"></i>${t('Healthy')}</span><span><i style="background:color-mix(in srgb,var(--warn) 40%,transparent)"></i>${t('At or below reorder level')}</span><span><i style="border:1.5px solid var(--danger)"></i>${t('Empty')}</span><span class="faint">${t('Fill height shows stock against three times the reorder level. Click a bin to open the product.')}</span>${page.totalElements > rows.length ? `<span class="faint">${t('{a}–{b} of {n}', { a: 1, b: rows.length, n: page.totalElements })}</span>` : ''}</div>
        <div class="map">${aisles.map(([name, items], i) => `<section class="aisle"><div class="aisle-head">${t('Aisle {a}: {name}', { a: String.fromCharCode(65 + i), name: esc(name) })}<small>${plural(items.length, 'bin')}</small></div>
          <div class="bins">${items.map((s) => { const pct = Math.min(100, (s.quantity / Math.max(s.lowStockThreshold * 3, 1)) * 100);
            return `<button class="bin ${s.quantity === 0 ? 'out' : s.lowStock ? 'low' : ''}" data-bin="${s.productId}" title="${esc(s.productName)}: ${esc(t('{q} on hand, reorder at {r}', { q: s.quantity, r: s.lowStockThreshold }))}"><i class="fill" style="height:${pct}%"></i><span>${esc(s.productName)}</span><b>${s.quantity}</b></button>`; }).join('')}</div></section>`).join('')}</div>`
        : `<div class="grid-wrap">${empty('No products match')}</div>`;
      $$('[data-bin]', list).forEach((b) => b.onclick = () => editProduct(b.dataset.bin));
    };
  } else {
    paint = async () => {
      const page = await get('/api/stock/movements?' + query({ page: stockState.movesPage, size: 50 }, false));
      grid(list, {
        rows: page.content, key: (m) => m.id, pageSize: 50, emptyTitle: 'No stock changes yet',
        server: { ...page, onPage: (n) => { stockState.movesPage = n; paint(); }, onSort: () => {} },
        columns: [
          { key: 'when', label: 'When', render: (m) => `<span class="muted nowrap">${dateTime(m.createdAt)}</span>` },
          { key: 'product', label: 'Product', render: (m) => `<span class="cell-title">${esc(m.productName)}</span>` },
          { key: 'type', label: 'Type', render: (m) => movePill(m.type) },
          { key: 'change', label: 'Quantity change', cls: 'num', render: (m) => `<span class="strong ${m.quantityChange > 0 ? 'ok-text' : ''}">${m.quantityChange > 0 ? '+' : ''}${m.quantityChange}</span>` },
          { key: 'after', label: 'After', cls: 'num', render: (m) => m.quantityAfter },
          { key: 'ref', label: 'Reference', render: (m) => `<span class="small muted">${esc(m.reference || '')}</span>` },
        ],
      });
    };
  }
  view.querySelector('[data-search]').addEventListener('input', debounce((e) => { stockState.search = e.target.value.trim(); stockState.page = 0; stockState.movesPage = 0; paint(); }));
  view.querySelector('[data-low]')?.addEventListener('change', (e) => { stockState.onlyLow = e.target.checked; stockState.page = 0; paint(); });
  await paint();
}

export async function adjustStock(productId) {
  const [products, r] = await Promise.all([lookups.products(), rules()]);
  const limited = !can('APPROVALS_DECIDE');
  drawer.open('Adjust stock', `
    ${limited ? `<div class="notice">${I.info}<span>${t('Changes of more than <strong>{n} units</strong> go to a manager before the stock moves.', { n: r.stockAdjustmentThreshold })}</span></div>` : ''}
    <form novalidate id="adjust-form">
      <div class="field" data-field="productId"><label>${t('Product')}</label><div data-picker></div></div>
      <div class="row">${field('quantityChange', 'Quantity change', input('quantityChange', '', `type="number" step="1" placeholder="${t('e.g. -2 or 10')}"`), 'Negative removes, positive adds')}
        <div class="field"><label>${t('Result')}</label><div style="height:30px;display:flex;align-items:center" data-result class="muted">${t('Choose a product')}</div></div></div>
      ${field('reason', 'Reason', input('reason', '', `maxlength="120" placeholder="${t('e.g. Damaged in transit, annual count')}"`))}
      <div class="drawer-foot"><span class="spacer"></span><button type="submit" class="btn btn-primary">${t('Save adjustment')}</button></div>
    </form>`, (body) => {
    const form = body.querySelector('form');
    const picker = combo(products);
    body.querySelector('[data-picker]').appendChild(picker);
    const pre = products.find((p) => String(p.id) === String(productId));
    if (pre) picker.set(pre);
    const btn = form.querySelector('[type=submit]');
    const result = body.querySelector('[data-result]');
    const update = () => {
      const p = picker.value, ch = Number(form.quantityChange.value || 0);
      result.innerHTML = p ? `${p.stockQuantity} → <strong class="${p.stockQuantity + ch < 0 ? 'danger-text' : ''}">&nbsp;${p.stockQuantity + ch}&nbsp;</strong> ${t('on hand')}` : t('Choose a product');
      btn.textContent = limited && Math.abs(ch) > r.stockAdjustmentThreshold ? t('Send for approval') : t('Save adjustment');
    };
    picker.addEventListener('pick', () => { update(); form.quantityChange.focus(); });
    form.quantityChange.addEventListener('input', update);
    update();
    if (pre) setTimeout(() => form.quantityChange.focus(), 0);
    onSubmit(form, async (v) => {
      const res = await api('POST', '/api/stock/adjustments', { productId: picker.value?.id ?? null, quantityChange: numOrNull(v.quantityChange), reason: v.reason });
      drawer.close(true);
      if (res.approval) sentForApproval(res.approval);
      else toast(`${res.movement.productName}: ${res.movement.quantityChange > 0 ? '+' : ''}${res.movement.quantityChange}, ${t('now {n} on hand', { n: res.movement.quantityAfter })}`);
      route();
    });
  });
}

// ---------- Purchases ----------

export const purchaseState = { status: '', search: '', sort: 'date_desc', page: 0 };

export async function renderPurchases() {
  view.innerHTML = pageHead('Purchases', '', [`<button class="btn" data-export>${I.download}${t('Export CSV')}</button>`,
    can('PURCHASES_CREATE') && `<button class="btn btn-primary" data-new>${I.truck}${t('Receive goods')}</button>`].filter(Boolean).join(''), 'Inventory') + `
    <div class="toolbar">
      <label class="search">${I.search}<input type="search" placeholder="${t('Supplier or invoice')}" aria-label="${t('Search purchases')}" value="${esc(purchaseState.search)}" data-search></label>
      <div class="seg" role="group" aria-label="${t('Status')}">${[['', 'All'], ['RECEIVED', 'Received'], ['PENDING_APPROVAL', 'Awaiting approval'], ['REJECTED', 'Rejected']].map(([v, l]) => `<button data-status="${v}" class="${v === purchaseState.status ? 'on' : ''}">${t(l)}</button>`).join('')}</div>
    </div><div id="list">${loading()}</div>`;
  view.querySelector('[data-new]')?.addEventListener('click', () => newPurchase());
  $$('[data-status]', view).forEach((b) => b.onclick = () => { purchaseState.status = b.dataset.status; purchaseState.page = 0; renderPurchases(); });
  const query = (params) => {
    const qs = new URLSearchParams(params);
    if (purchaseState.status) qs.set('status', purchaseState.status);
    if (purchaseState.search) qs.set('search', purchaseState.search);
    return qs;
  };
  // The server writes every purchase matching the current filter, not only the page on screen
  view.querySelector('[data-export]').onclick = () => download('/api/purchases/export.csv?' + query({}), 'purchases.csv');
  const load = async () => {
    const page = await get('/api/purchases?' + query({ page: purchaseState.page, size: 25, sort: purchaseState.sort }));
    grid($('#list', view), {
      rows: page.content, key: (p) => p.id, onRow: (p) => openPurchase(p.id), emptyTitle: 'No purchases match', pageSize: 25,
      server: { ...page, sortKey: purchaseState.sort, onSort: (s) => { purchaseState.sort = s; purchaseState.page = 0; load(); }, onPage: (n) => { purchaseState.page = n; load(); } },
      footer: (rows) => `<td colspan="4">${plural(rows.length, 'purchase')}</td><td class="num">${rows.reduce((s, x) => s + x.itemCount, 0)}</td><td class="num">${money(rows.reduce((s, x) => s + Number(x.totalAmount), 0))}</td>`,
      columns: [
        { key: 'date', label: 'Date', sort: 'date', render: (p) => `<span class="muted">${date(p.purchaseDate)}</span>` },
        { key: 'supplier', label: 'Supplier', sort: 'supplier', render: (p) => `<span class="cell-title">${esc(p.supplierName)}</span>` },
        { key: 'invoice', label: 'Invoice', render: (p) => `<span class="muted">${esc(p.invoiceNumber || '—')}</span>` },
        { key: 'status', label: 'Status', sort: 'status', render: (p) => statusPill(p.status) },
        { key: 'units', label: 'Units', cls: 'num', render: (p) => p.itemCount },
        { key: 'total', label: 'Total cost', cls: 'num', sort: 'total', render: (p) => `<span class="strong">${money(p.totalAmount)}</span>` },
      ],
    });
  };
  view.querySelector('[data-search]').addEventListener('input', debounce((e) => { purchaseState.search = e.target.value.trim(); purchaseState.page = 0; load(); }));
  await load();
}

export async function openPurchase(id) {
  const p = await get(`/api/purchases/${id}`);
  drawer.open(`${p.supplierName}`, `
    <div class="kv-strip"><div><span>${t('Status')}</span>${statusPill(p.status)}</div><div><span>${t('Total cost')}</span><strong>${money(p.totalAmount)}</strong></div><div><span>${t('Units')}</span><strong>${p.itemCount}</strong></div><div><span>${t('Date')}</span><strong style="font-size:13px">${date(p.purchaseDate)}</strong></div></div>
    ${p.status === 'PENDING_APPROVAL' ? `<div class="notice warn">${I.clock}<span>${t('Not in stock yet: a manager has to approve this purchase first.')}${can('APPROVALS_DECIDE') ? ` <a href="#/approvals">${t('Open approvals')}</a>` : ''}</span></div>` : ''}
    ${p.status === 'REJECTED' ? `<div class="notice warn">${I.x}<span>${t('A manager rejected this purchase, so nothing was added to stock.')}</span></div>` : ''}
    <dl class="facts"><dt>${t('Invoice')}</dt><dd>${esc(p.invoiceNumber || '—')}</dd><dt>${t('Booked')}</dt><dd>${dateTime(p.createdAt)}</dd>${p.note ? `<dt>${t('Note')}</dt><dd>${esc(p.note)}</dd>` : ''}</dl>
    <div class="section"><h3>${t('Items')}</h3><div class="grid-wrap"><table><thead><tr><th>${t('Product')}</th><th class="num">${t('Qty')}</th><th class="num">${t('Unit cost')}</th><th class="num">${t('Line total')}</th></tr></thead>
      <tbody>${p.items.map((i) => `<tr><td>${cell(esc(i.productName), esc(i.sku))}</td><td class="num">${i.quantity}</td><td class="num">${money(i.unitCost)}</td><td class="num strong">${money(i.lineTotal)}</td></tr>`).join('')}</tbody>
      <tfoot><tr><td colspan="3">${t('Total cost')}</td><td class="num">${money(p.totalAmount)}</td></tr></tfoot></table></div></div>`,
  null, { tools: `<button class="btn btn-sm btn-ghost no-print" type="button" data-print>${I.print}${t('Print')}</button>` });
}

export async function newPurchase(initialLines = []) {
  const [products, r] = await Promise.all([lookups.products(), rules()]);
  const limited = !can('APPROVALS_DECIDE');
  drawer.open('Receive goods', `
    ${limited ? `<div class="notice">${I.info}<span>${t('Purchases over <strong>{a}</strong> are held until a manager approves them.', { a: money(r.purchaseThreshold) })}</span></div>` : ''}
    ${initialLines.length ? `<div class="notice">${I.info}<span>${t('Suggested quantities bring each product up to three times its reorder level. Change them as needed.')}</span></div>` : ''}
    <form novalidate id="purchase-form">
      <div class="row-3">${field('supplierName', 'Supplier', input('supplierName', '', 'maxlength="120" list="suppliers"'))}${field('invoiceNumber', 'Invoice number', input('invoiceNumber', '', 'maxlength="40"'))}${field('purchaseDate', 'Date received', input('purchaseDate', today(), `type="date" max="${today()}"`))}</div>
      <datalist id="suppliers"></datalist>
      <div class="field" data-field="items"><label>${t('Items')}</label><div class="lines"></div>
        <div class="lines-foot"><button type="button" class="btn btn-sm" data-add-line>${I.plus}${t('Add line')}</button><span>${t('Total cost')} <strong data-total></strong></span></div></div>
      ${field('note', 'Note (optional)', textarea('note', '', 'maxlength="500" rows="2"'))}
      <div class="drawer-foot"><span class="small warn-text" data-hint></span><span class="spacer"></span><button type="submit" class="btn btn-primary">${t('Save purchase')}</button></div>
    </form>`, (body) => {
    const form = body.querySelector('form');
    get('/api/purchases/suppliers').then((names) => { body.querySelector('#suppliers').innerHTML = names.map((s) => `<option value="${esc(s)}">`).join(''); }).catch(() => {});
    const hint = body.querySelector('[data-hint]');
    const btn = form.querySelector('[type=submit]');
    form.addEventListener('lines', (e) => {
      const over = limited && e.detail.total > Number(r.purchaseThreshold);
      hint.textContent = over ? t('Over the limit: this goes to a manager') : '';
      btn.textContent = over ? t('Send for approval') : t('Save purchase');
    });
    const read = linesEditor(form, products, true, initialLines);
    if (initialLines.length) drawer.dirty = true;
    onSubmit(form, async (v) => {
      const items = read().map((l) => ({ productId: l.productId, quantity: l.quantity, unitCost: l.unitCost }));
      const res = await api('POST', '/api/purchases', { supplierName: v.supplierName, invoiceNumber: orNull(v.invoiceNumber), purchaseDate: orNull(v.purchaseDate), note: orNull(v.note), items });
      drawer.close(true);
      stockSelection.clear();
      if (res.status === 'PENDING_APPROVAL') { toast(t('Purchase from {s} sent for approval', { s: res.supplierName }), 'wait'); refreshCounts(); }
      else toast(t('Received: {n} added to stock', { n: plural(res.itemCount, 'unit') }));
      route();
    });
  });
}

// ---------- Categories ----------

export async function renderCategories() {
  const edit = can('CATEGORIES_MANAGE');
  view.innerHTML = pageHead('Categories', '', edit ? `<button class="btn btn-primary" data-new>${I.plus}${t('New category')}</button>` : '', 'Inventory') + `<div id="list">${loading()}</div>`;
  const cats = await lookups.categories();
  const children = (pid) => cats.filter((c) => (c.parentId ?? null) === pid);
  // A parent shows everything beneath it, so "Electronics" is not reported as empty
  const total = (c) => c.productCount + children(c.id).reduce((sum, ch) => sum + total(ch), 0);
  const node = (c) => `<li><div class="tree-node">
      <div class="grow"><span class="name">${esc(c.name)}</span>${c.description ? ` <span class="small faint">${esc(c.description)}</span>` : ''}</div>
      <span class="pill" title="${children(c.id).length ? esc(t('{n} directly in this category', { n: c.productCount })) : ''}">${plural(total(c), 'product')}</span>
      ${edit ? `<div class="actions"><button class="icon-btn" data-sub="${c.id}" title="${t('Add sub-category')}" aria-label="${esc(t('Add a sub-category to {name}', { name: c.name }))}">${I.sub}</button><button class="icon-btn" data-edit="${c.id}" title="${t('Edit')}" aria-label="${esc(t('Edit {name}', { name: c.name }))}">${I.edit}</button></div>` : ''}
    </div>${children(c.id).length ? `<ul>${children(c.id).map(node).join('')}</ul>` : ''}</li>`;
  const list = $('#list', view);
  list.innerHTML = `<div class="grid-wrap">${cats.length ? `<ul class="tree">${children(null).map(node).join('')}</ul>` : empty('No categories yet')}</div>`;
  view.querySelector('[data-new]')?.addEventListener('click', () => editCategory(null, cats));
  $$('[data-edit]', list).forEach((b) => b.onclick = () => editCategory(Number(b.dataset.edit), cats));
  $$('[data-sub]', list).forEach((b) => b.onclick = () => editCategory(null, cats, Number(b.dataset.sub)));
}

export function editCategory(id, cats, parentId = null) {
  const c = id ? cats.find((x) => x.id === id) : { parentId };
  const blocked = new Set(id ? [id] : []);
  let grew = true;
  while (grew) { grew = false; cats.forEach((x) => { if (blocked.has(x.parentId) && !blocked.has(x.id)) { blocked.add(x.id); grew = true; } }); }
  drawer.open(id ? t('Edit {name}', { name: c.name }) : t('New category'), `
    <form novalidate id="category-form">
      ${field('name', 'Name', input('name', c.name, 'maxlength="100"'))}
      ${field('parentId', 'Parent category', select('parentId', [{ value: '', label: 'None (top level)' }, ...cats.filter((x) => !blocked.has(x.id)).map((x) => ({ value: x.id, label: x.name }))], c.parentId))}
      ${field('description', 'Description', textarea('description', c.description, 'maxlength="500" rows="3"'))}
      <div class="drawer-foot">${id ? `<button type="button" class="btn btn-danger" data-delete>${I.trash}${t('Delete')}</button>` : ''}<span class="spacer"></span><button type="submit" class="btn btn-primary">${id ? t('Save changes') : t('Create category')}</button></div>
      <div data-confirm></div>
    </form>`, (body) => {
    onSubmit(body.querySelector('form'), async (v) => {
      const res = await api(id ? 'PUT' : 'POST', id ? `/api/categories/${id}` : '/api/categories', { name: v.name, description: orNull(v.description), parentId: numOrNull(v.parentId) });
      saved(t(id ? '{name} saved' : '{name} created', { name: res.name }));
    });
    body.querySelector('[data-delete]')?.addEventListener('click', () => confirmInline(body.querySelector('[data-confirm]'),
      t('Delete {name}? Categories that still hold products or sub-categories cannot be deleted.', { name: c.name }), 'Delete category', async () => { await api('DELETE', `/api/categories/${id}`); saved(t('{name} deleted', { name: c.name })); }));
  });
}

// ---------- Reports ----------

export const reportRange = { preset: '90', from: '', to: '' };
export const isoDay = (d) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
export function rangeOf(preset) {
  if (preset === 'custom' && reportRange.from && reportRange.to) return { from: reportRange.from, to: reportRange.to };
  const to = new Date();
  const from = new Date(to);
  if (preset === 'year') from.setMonth(0, 1); else from.setDate(to.getDate() - Number(preset === 'custom' ? 90 : preset) + 1);
  return { from: isoDay(from), to: isoDay(to) };
}

export async function renderReports() {
  const presets = [['30', '30 days'], ['90', '90 days'], ['365', '12 months'], ['year', 'This year'], ['custom', 'Custom']];
  const { from, to } = rangeOf(reportRange.preset);
  view.innerHTML = pageHead('Sales report', t('{a} to {b}. Cancelled orders are excluded.', { a: date(from), b: date(to) }), `<button class="btn" data-export>${I.download}${t('Download CSV')}</button>`, 'Analysis') + `
    <div class="toolbar"><div class="seg" role="group" aria-label="${t('Period')}">${presets.map(([v, l]) => `<button data-preset="${v}" class="${v === reportRange.preset ? 'on' : ''}">${t(l)}</button>`).join('')}</div>
      ${reportRange.preset === 'custom' ? `<span class="sep"></span><input type="date" data-from value="${from}" max="${today()}" style="width:150px" aria-label="${t('From')}"><span class="muted">–</span><input type="date" data-to value="${to}" max="${today()}" style="width:150px" aria-label="${t('To')}"><button class="btn btn-sm" data-apply>${t('Apply')}</button>` : ''}
    </div><div id="report" style="margin-top:10px">${loading()}</div>`;
  $$('[data-preset]', view).forEach((b) => b.onclick = () => { reportRange.preset = b.dataset.preset; if (b.dataset.preset === 'custom') { reportRange.from = from; reportRange.to = to; } renderReports(); });
  view.querySelector('[data-apply]')?.addEventListener('click', () => { reportRange.from = view.querySelector('[data-from]').value; reportRange.to = view.querySelector('[data-to]').value; renderReports(); });
  view.querySelector('[data-export]').onclick = () => download(`/api/reports/sales.csv?from=${from}&to=${to}`, 'sales.csv');
  const r = await get(`/api/reports/sales?from=${from}&to=${to}`);
  const fig = (label, value) => `<div class="figure"><div class="label">${t(label)}</div><div class="value">${value}</div></div>`;
  const months = r.byMonth.map((m) => ({ total: m.revenue, label: new Date(m.label + '-01').toLocaleDateString(I18N.locale, { month: 'short', year: '2-digit' }) }));
  const totalRev = Number(r.revenue) || 1;
  $('#report', view).innerHTML = `
    <section class="figures">${fig('Revenue', money(r.revenue))}${fig('Orders', r.orders)}${fig('Average order', money(r.averageOrderValue))}${fig('Units sold', r.unitsSold)}${fig('Cancelled orders', r.cancelledOrders)}</section>
    <div class="cols">
      <div class="stack">
        <section class="panel"><div class="panel-head"><h2>${t('Revenue by month')}</h2></div><div class="panel-body">${r.orders ? barChart(months, { monthly: true }) : `<p class="muted">${t('No sales in this period.')}</p>`}</div></section>
        <section class="panel"><div class="panel-head"><h2>${t('By category')}</h2></div><div class="grid-wrap flush"><table><thead><tr><th>${t('Category')}</th><th class="num">${t('Units')}</th><th class="num">${t('Revenue')}</th><th class="num">${t('Share')}</th></tr></thead><tbody>
          ${r.byCategory.map((c) => `<tr><td class="cell-title">${esc(c.label)}</td><td class="num">${c.units}</td><td class="num strong">${money(c.revenue)}</td><td class="num muted">${((Number(c.revenue) / totalRev) * 100).toFixed(1)}%</td></tr>`).join('') || `<tr><td colspan="4" class="muted">${t('No sales')}</td></tr>`}
        </tbody></table></div></section>
      </div>
      <div class="stack">
        <section class="panel"><div class="panel-head"><h2>${t('Revenue share')}</h2></div><div class="panel-body">${r.byCategory.length ? hbars(r.byCategory, (s) => Number(s.revenue), (s) => money(s.revenue)) : `<p class="muted">${t('No sales.')}</p>`}</div></section>
        <section class="panel"><div class="panel-head"><h2>${t('Top customers')}</h2></div><div class="grid-wrap flush"><table><thead><tr><th>${t('Customer')}</th><th class="num">${t('Orders')}</th><th class="num">${t('Revenue')}</th></tr></thead><tbody>
          ${r.topCustomers.map((c) => `<tr class="${can('CUSTOMERS_VIEW') ? 'clickable' : ''}" data-cust="${c.customerId}"><td>${cell(esc(c.name), esc(c.email))}</td><td class="num">${c.orders}</td><td class="num strong">${money(c.revenue)}</td></tr>`).join('') || `<tr><td colspan="3" class="muted">${t('No customers in this period')}</td></tr>`}
        </tbody></table></div></section>
      </div>
    </div>`;
  if (can('CUSTOMERS_VIEW')) $$('[data-cust]', view).forEach((tr) => tr.onclick = () => editCustomer(tr.dataset.cust));
}

// ---------- Owner console ----------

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

export async function renderConsole() {
  view.innerHTML = pageHead('Console overview', '', '', 'Owner console') + loading();
  const o = await get('/api/console/overview');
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

export async function renderTeam() {
  view.innerHTML = pageHead('Team & roles', '', '', 'Owner console') + loading();
  const [staff, roles, withTwoFactor] = await Promise.all([get('/api/staff'), get('/api/staff/roles'), get('/api/staff/two-factor')]);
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
    </form>`, (body) => onSubmit(body.querySelector('form'), async (v) => {
    const res = await api('POST', '/api/staff', { firstName: v.firstName, lastName: v.lastName, email: v.email, role: v.role, password: v.password });
    saved(t('{name} added as {role}', { name: res.fullName, role: t(res.roleLabel) }));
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
    onSubmit(body.querySelector('[data-role]'), async (v) => { const s = await api('PUT', `/api/staff/${u.id}/role`, { role: v.role }); saved(t('{name} is now {role}', { name: s.fullName, role: t(s.roleLabel) })); });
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
      t('Reset two-step sign-in for {name}? They are signed out everywhere.', { name: u.fullName }), 'Reset', async () => {
        await api('POST', `/api/staff/${u.id}/two-factor/reset`);
        saved(t('Two-step sign-in reset for {name}', { name: u.fullName }));
      }));
    body.querySelector('[data-deactivate]').addEventListener('click', () => confirmInline(body.querySelector('[data-confirm]'),
      t('Deactivate {name}? They lose access immediately.', { name: u.fullName }), 'Deactivate', async () => { await api('DELETE', `/api/staff/${u.id}`); saved(t('{name} deactivated', { name: u.fullName })); }));
  });
}

export async function renderRules() {
  const r = await get('/api/settings/approval-rules');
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

export async function renderAudit() {
  const filters = [['', 'Everything'], ['approval', 'Approvals'], ['stock', 'Stock'], ['purchase', 'Purchases'], ['order', 'Orders'], ['product', 'Catalogue'], ['staff', 'Team'], ['auth', 'Sign-ins'], ['security', 'Security']];
  view.innerHTML = pageHead('Audit log', 'Entries cannot be edited or deleted.', `<button class="btn" data-export>${I.download}${t('Export CSV')}</button>`, 'Owner console') + `
    <div class="toolbar"><label class="search">${I.search}<input type="search" placeholder="${t('Person or detail')}" aria-label="${t('Search the audit log')}" value="${esc(auditQuery.search)}" data-search></label>
      <div class="seg" role="group" aria-label="${t('Area')}">${filters.map(([v, l]) => `<button data-action="${v}" class="${v === auditQuery.action ? 'on' : ''}">${t(l)}</button>`).join('')}</div></div>
    <div id="list">${loading()}</div>`;
  $$('[data-action]', view).forEach((b) => b.onclick = () => { auditQuery.action = b.dataset.action; auditQuery.page = 0; renderAudit(); });
  const load = async () => {
    const qs = new URLSearchParams({ page: auditQuery.page, size: 50 });
    if (auditQuery.action) qs.set('action', auditQuery.action);
    if (auditQuery.search) qs.set('search', auditQuery.search);
    const page = await get('/api/audit?' + qs);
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

// ---------- Security (owner console) ----------

/** "Chrome on macOS" in the reader's language. */
export const deviceLabel = (d) => { const m = /^(.+) on (.+)$/.exec(d || ''); return m ? t('{browser} on {system}', { browser: m[1], system: m[2] }) : t(d || 'Unknown device'); };

export const SIGN_IN_RESULT = {
  SUCCESS: ['Signed in', 'ok'], WRONG_PASSWORD: ['Wrong password', 'warn'], UNKNOWN_ACCOUNT: ['Unknown account', 'warn'],
  NOT_STAFF: ['No back-office access', 'warn'], LOCKED: ['Blocked: too many attempts', 'danger'], WRONG_CODE: ['Wrong code', 'warn'],
};
export const signInQuery = { failedOnly: false, page: 0 };

export async function renderSecurity() {
  view.innerHTML = pageHead('Security', '', '', 'Owner console') + loading();
  const o = await get('/api/security/overview');
  const fig = (label, value, foot = '', cls = '') => `<div class="figure ${cls}"><div class="label">${t(label)}</div><div class="value">${value}</div><div class="foot">${t(foot)}</div></div>`;
  view.innerHTML = pageHead('Security', 'Who is signed in, on which device, and every sign-in attempt.', '', 'Owner console') + consoleNotice() + `
    <section class="figures">
      ${fig('Active now', o.activeUsers, 'People active in the last 15 minutes')}
      ${fig('Signed-in devices', o.activeSessions, 'Open sessions')}
      ${fig('Sign-ins, 24 h', o.signInsLast24h)}
      ${fig('Failed sign-ins, 24 h', o.failedLast24h, '', o.failedLast24h ? 'alert' : '')}
      ${fig('Blocked now', o.locked.length, 'Locked for 15 minutes after wrong passwords', o.locked.length ? 'alert' : '')}
    </section>
    ${o.locked.length ? `<section class="panel" style="margin-bottom:10px"><div class="panel-head"><h2>${t('Blocked after too many wrong passwords')}</h2></div>
      <div class="grid-wrap flush"><table><tbody>${o.locked.map((l) => `<tr><td>${pill(t(l.kind === 'IP' ? 'IP address' : 'Email'), 'warn')} ${esc(l.value)}</td><td class="num muted">${esc(t('Until {time}', { time: dateTime(l.until) }))}</td></tr>`).join('')}</tbody></table></div></section>` : ''}
    <section class="panel" style="margin-bottom:10px"><div class="panel-head"><h2>${t('Signed-in devices')}</h2></div><div id="sessions"></div><div id="session-confirm"></div></section>
    <section class="panel"><div class="panel-head"><h2>${t('Sign-in history')}</h2>
      <div class="seg" role="group" aria-label="${t('Filter')}">${[[false, 'All'], [true, 'Failed only']].map(([v, l]) => `<button data-failed="${v}" class="${v === signInQuery.failedOnly ? 'on' : ''}">${t(l)}</button>`).join('')}</div></div>
      <div id="attempts"></div></section>`;
  const manage = can('STAFF_MANAGE');
  grid($('#sessions', view), {
    rows: o.sessions, key: (x) => x.id, pageSize: 10, emptyTitle: 'Nobody is signed in',
    columns: [
      { key: 'who', label: 'Person', value: (x) => x.name, render: (x) => `<div class="person">${avatar(x.name)}${cell(esc(x.name), x.role ? esc(t(x.role.charAt(0) + x.role.slice(1).toLowerCase())) : '')}</div>` },
      { key: 'device', label: 'Device', value: (x) => x.device, render: (x) => esc(deviceLabel(x.device)) },
      { key: 'ip', label: 'IP address', value: (x) => x.ipAddress || '', render: (x) => `<span class="muted">${esc(x.ipAddress || '—')}</span>` },
      { key: 'since', label: 'Signed in', value: (x) => x.signedInAt, render: (x) => `<span class="muted nowrap">${dateTime(x.signedInAt)}</span>` },
      { key: 'seen', label: 'Last active', value: (x) => x.lastSeenAt, render: (x) => `<span class="nowrap">${ago(x.lastSeenAt)}</span>` },
      { key: 'act', label: '', cls: 'actions-cell', render: (x) => (x.current ? pill(t('This device'), 'ok')
        : manage ? `<button class="btn btn-sm" data-end="${esc(x.id)}" data-name="${esc(x.name)}">${t('End session')}</button>` : '') },
    ],
  });
  $$('[data-end]', view).forEach((b) => b.onclick = (e) => {
    e.stopPropagation();
    confirmInline($('#session-confirm', view), t('{name} will have to sign in again on this device.', { name: b.dataset.name }), 'End session', async () => {
      await api('DELETE', `/api/security/sessions/${b.dataset.end}`);
      toast(t('Session ended'));
      renderSecurity();
    });
  });
  $$('[data-failed]', view).forEach((b) => b.onclick = () => { signInQuery.failedOnly = b.dataset.failed === 'true'; signInQuery.page = 0; renderSecurity(); });
  const loadAttempts = async () => {
    const page = await get(`/api/security/sign-ins?failedOnly=${signInQuery.failedOnly}&page=${signInQuery.page}&size=25`);
    grid($('#attempts', view), {
      rows: page.content, key: (a) => a.id, pageSize: 25, emptyTitle: 'No sign-in attempts',
      server: { ...page, onPage: (n) => { signInQuery.page = n; loadAttempts(); }, onSort: () => {} },
      columns: [
        { key: 'at', label: 'When', render: (a) => `<span class="muted nowrap">${dateTime(a.at)}</span>` },
        { key: 'who', label: 'Account', render: (a) => cell(esc(a.name || a.email), a.name ? esc(a.email) : '') },
        { key: 'result', label: 'Result', render: (a) => { const [l, c] = SIGN_IN_RESULT[a.result] || [a.result, '']; return pill(t(l), c) + (a.count > 1 ? ` <span class="muted">×${Number(a.count)}</span>` : ''); } },
        { key: 'device', label: 'Device', render: (a) => esc(deviceLabel(a.device)) },
        { key: 'ip', label: 'IP address', render: (a) => `<span class="muted">${esc(a.ipAddress || '—')}</span>` },
      ],
    });
  };
  await loadAttempts();
}

// ---------- Sign in ----------

export const loginEl = $('#login');
export const appEl = $('#app');
export const DEMO = [
  { role: 'OWNER', label: 'Owner', email: 'admin@ecommerce.local', pw: 'Admin123!', note: 'Everything, plus the owner console' },
  { role: 'MANAGER', label: 'Manager', email: 'manager@ecommerce.local', pw: 'Manager123!', note: 'Whole back office, decides approvals' },
  { role: 'WAREHOUSE', label: 'Warehouse', email: 'warehouse@ecommerce.local', pw: 'Warehouse123!', note: 'Stock, purchases, shipping' },
  { role: 'SALES', label: 'Sales', email: 'sales@ecommerce.local', pw: 'Sales123!', note: 'Orders and customers' },
];

export const loginBrand = () => `<div class="brand"><span class="brand-mark"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 4h6.5a8 8 0 0 1 0 16H5z"/><path d="M8.5 9h4.5M8.5 12h7M8.5 15h3"/></svg></span><span><b>Depotly</b><small style="display:block">${t('Back office')}</small></span></div>`;

export function showLogin(message) {
  session.user = null;
  session.permissions = new Set();
  session.rules = null;
  assistant.reset();
  appEl.hidden = true;
  drawerEl.hidden = true; backdrop.hidden = true;
  closePop();
  loginEl.hidden = false;
  loginEl.className = 'login';
  document.title = `${t('Sign in')} · Depotly`;
  loginEl.innerHTML = `
    <section class="login-form">
      ${loginBrand()}
      <h1>${t('Sign in')}</h1>
      <p>${esc(message || t('Inventory, purchasing and sales. What you see depends on your role.'))}</p>
      <form novalidate>
        ${field('email', 'Work email', input('email', '', 'type="email" autocomplete="username"'))}
        ${field('password', 'Password', input('password', '', 'type="password" autocomplete="current-password"'))}
        <button type="submit" class="btn btn-primary">${t('Sign in')}</button>
      </form>
    </section>
    <section class="login-side">
      <div class="login-theme actions">${langPicker()}<button class="icon-btn" type="button" data-theme-toggle aria-label="${t('Switch between light and dark theme')}" title="${t('Light / dark')}">${I.moon}</button></div>
      <h2>${t('Demo accounts')}</h2>
      <p>${t('A demo shop with five months of history. Each role sees a different back office; click a row to fill in the form.')}</p>
      <div class="grid-wrap" style="max-width:780px"><table><thead><tr><th>${t('Role')}</th><th>${t('Email')}</th><th>${t('Password')}</th><th>${t('Can do')}</th></tr></thead><tbody>
        ${DEMO.map((d) => `<tr class="clickable" tabindex="0" data-demo="${d.email}"><td>${roleChip(d.role, d.label)}</td><td>${esc(d.email)}</td><td class="muted">${esc(d.pw)}</td><td class="muted">${esc(t(d.note))}</td></tr>`).join('')}
      </tbody></table></div>
    </section>`;
  const form = loginEl.querySelector('form');
  $$('[data-demo]', loginEl).forEach((tr) => {
    const fill = () => { const d = DEMO.find((x) => x.email === tr.dataset.demo); form.email.value = d.email; form.password.value = d.pw; form.querySelector('[type=submit]').focus(); };
    tr.onclick = fill; tr.onkeydown = (e) => { if (e.key === 'Enter') fill(); };
  });
  loginEl.querySelector('[data-theme-toggle]').onclick = toggleTheme;
  mountLangPicker(loginEl);
  onSubmit(form, async (v) => afterPassword(await api('POST', '/api/auth/login', { email: v.email, password: v.password })));
  form.email.focus();
}

/** Replaces the form side of the sign-in page with another step; the demo accounts stay beside it. */
export function loginStep(title, intro, inner) {
  const box = loginEl.querySelector('.login-form');
  box.innerHTML = `${loginBrand()}<h1>${esc(title)}</h1>${intro ? `<p>${esc(intro)}</p>` : ''}${inner}
    <p class="login-back"><button type="button" class="btn btn-sm" data-back>${t('Back to sign-in')}</button></p>`;
  box.querySelector('[data-back]').onclick = () => { leaveReset(); showLogin(); };
  return box;
}

/** The password was right: signed in, or a second step follows. */
export function afterPassword(auth) {
  if (auth.twoFactor === 'CODE') showCodeStep(auth.challenge);
  else if (auth.twoFactor === 'ENROL') showEnrolStep(auth.challenge);
  else signedIn(auth);
}

export function signedIn(auth) {
  tokens.set(auth.token, auth.expiresAt);
  if (!auth.recoveryCodes?.length) { enterApp(auth); return; }
  // An owner who has just set up the authenticator sees the recovery codes once before entering
  const box = loginStep(t('Save your recovery codes'), '', `${recoveryCodesBlock(auth.recoveryCodes)}
    <button type="button" class="btn btn-primary" data-continue>${t('I have saved them')}</button>`);
  box.querySelector('.login-back').remove();
  mountRecoveryCodes(box, auth.recoveryCodes);
  box.querySelector('[data-continue]').onclick = () => enterApp(auth);
}

export const codeInput = () => input('code', '', 'inputmode="numeric" autocomplete="one-time-code" maxlength="7" spellcheck="false"');

export function showCodeStep(challenge, recovery = false) {
  const box = loginStep(t('Two-step sign-in'), recovery ? t('Enter one of your recovery codes. Each code works once.')
    : t('Enter the 6-digit code from your authenticator app.'), `
    <form novalidate>
      ${recovery ? field('recoveryCode', 'Recovery code', input('recoveryCode', '', 'autocomplete="off" spellcheck="false" maxlength="40"')) : field('code', 'Code', codeInput())}
      <button type="submit" class="btn btn-primary">${t('Verify')}</button>
    </form>
    <p><button type="button" class="btn btn-sm" data-switch>${recovery ? t('Use the authenticator app') : t('Use a recovery code instead')}</button></p>`);
  box.querySelector('[data-switch]').onclick = () => showCodeStep(challenge, !recovery);
  const form = box.querySelector('form');
  onSubmit(form, async (v) => signedIn(await api('POST', '/api/auth/login/two-factor',
    recovery ? { challenge, recoveryCode: v.recoveryCode } : { challenge, code: v.code })));
  form.querySelector('input').focus();
}

/** Owners must have an authenticator: it is set up here, and its first code completes the sign-in. */
export async function showEnrolStep(challenge) {
  const box = loginStep(t('Set up two-step sign-in'), t('Owners sign in with their password and a code from an authenticator app.'), `<div data-setup>${loading()}</div>`);
  const slot = box.querySelector('[data-setup]');
  let setup;
  try { setup = await api('POST', '/api/auth/login/two-factor/setup', { challenge }); } catch (err) { slot.innerHTML = `<p class="danger-text">${esc(err.message)}</p>`; return; }
  slot.innerHTML = `${setupBlock(setup)}<form novalidate>${field('code', 'Code from the app', codeInput())}
    <button type="submit" class="btn btn-primary">${t('Turn on and sign in')}</button></form>`;
  const form = slot.querySelector('form');
  // The setup answer carries a challenge bound to this secret; only that one completes the sign-in
  onSubmit(form, async (v) => signedIn(await api('POST', '/api/auth/login/two-factor', { challenge: setup.challenge, code: v.code })));
  form.querySelector('input').focus();
}

/** The QR code, drawn by the server as an image, and the key to type in by hand. */
export const setupBlock = (s) => `<div class="totp-setup">
    <img src="${esc(s.qrCode)}" width="168" height="168" alt="${esc(t('QR code for your authenticator app'))}">
    <div><p>${t('Scan the QR code with an authenticator app, then enter the code it shows.')}</p>
      <p class="small muted">${t('Cannot scan it? Enter this key in the app:')}</p>
      <code class="totp-key">${esc(s.secret.replace(/(.{4})(?=.)/g, '$1 '))}</code></div></div>`;
export const recoveryCodesBlock = (codes) => `<div class="notice">${I.info}<span>${t('Keep these recovery codes somewhere safe. Each one signs you in once if you lose your phone. They are shown only now.')}</span></div>
    <ol class="recovery-codes">${codes.map((c) => `<li><code>${esc(c)}</code></li>`).join('')}</ol>
    <p><button type="button" class="btn btn-sm" data-copy-codes>${t('Copy codes')}</button></p>`;
export const mountRecoveryCodes = (root, codes) => { root.querySelector('[data-copy-codes]').onclick = () => copyText(codes.join('\n')); };

/** The page behind a password reset link (#/reset/<token>); it works without signing in. */
export async function showReset(token) {
  showLogin();
  const box = loginStep(t('Choose a new password'), '', `<div data-reset>${loading()}</div>`);
  const slot = box.querySelector('[data-reset]');
  let who;
  try { who = await api('POST', '/api/auth/password-reset/check', { token }); } catch (err) { slot.innerHTML = `<p class="danger-text">${esc(err.message)}</p>`; return; }
  slot.innerHTML = `<p>${esc(t('Hello {name}. Choose a new password for {email}.', { name: who.name, email: who.email }))}</p>
    <form novalidate>
      ${field('password', 'New password', input('password', '', 'type="password" autocomplete="new-password"'), 'At least 8 characters')}
      ${field('repeat', 'Repeat new password', input('repeat', '', 'type="password" autocomplete="new-password"'))}
      <button type="submit" class="btn btn-primary">${t('Set new password')}</button>
    </form>`;
  const form = slot.querySelector('form');
  onSubmit(form, async (v) => {
    if (v.password !== v.repeat) throw new ApiError(t('The two new passwords do not match'), 400, { repeat: t('Does not match the new password') });
    await api('POST', '/api/auth/password-reset', { token, password: v.password });
    leaveReset();
    showLogin(t('Your password was changed and every device was signed out. Sign in with the new password.'));
  });
  form.password.focus();
}
export const resetToken = () => /^#\/reset\/([A-Za-z0-9_-]{20,100})$/.exec(location.hash)?.[1];
// The token sits in the address fragment, which browsers never send to a server; it is dropped once used
export const leaveReset = () => { if (location.hash.startsWith('#/reset/')) history.replaceState(null, '', location.pathname + location.search); };

export function enterApp(auth) {
  session.user = auth.user;
  session.permissions = new Set(auth.permissions);
  $('#api-docs').hidden = !auth.apiDocs;
  loginEl.hidden = true;
  loginEl.innerHTML = '';
  appEl.hidden = false;
  paintUser();
  $('#space-switch').hidden = !can('STAFF_MANAGE');
  if (MOD !== 'Ctrl/⌘') $('#gsearch-key').textContent = MOD === '⌘' ? '⌘K' : 'Ctrl K';
  resetRoute();
  refreshCounts();
  assistant.load();
  route();
}

export function paintUser() {
  const user = session.user;
  $('#me-btn').innerHTML = `${avatar(user.fullName)}<span class="name">${esc(user.fullName)}</span>`;
  $('#side-role').innerHTML = `${t('Signed in as')} ${roleChip(user.role, user.roleLabel)}`;
}

export function signOut() {
  tokens.clear();
  // Ends the session on the server and removes the refresh cookie, so no copy of either token works any more
  fetch('/api/auth/session/logout', { method: 'POST', headers: SESSION_HEADERS, credentials: 'same-origin' }).catch(() => {});
  toast(t('Signed out'));
  showLogin();
}

window.addEventListener('hashchange', () => {
  if (session.user) route();
  else if (resetToken()) showReset(resetToken());
});
window.addEventListener('beforeunload', (e) => { if (drawer.dirty) { e.preventDefault(); e.returnValue = ''; } });
setInterval(() => { if (session.user && document.visibilityState === 'visible') refreshCounts(); }, 30000);

(async () => {
  // Earlier versions kept the token in localStorage; remove any that is left there
  try { localStorage.removeItem('depotly.token'); } catch { /* private mode */ }
  if (resetToken()) { showReset(resetToken()); return; }
  // A reload starts without a token: the refresh cookie, if there is a session, gives a new one
  const auth = await renewSession().catch(() => null);
  if (auth) enterApp(auth); else showLogin();
})();
