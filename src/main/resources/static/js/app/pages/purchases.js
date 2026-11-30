// Purchases: deliveries from suppliers and the receive-goods form.
import { api, download, get } from '../api.js';
import { $, $$, view } from '../dom.js';
import { date, dateTime, money, plural, t, today } from '../format.js';
import { field, input, onSubmit, orNull, textarea } from '../forms.js';
import { debounce, esc } from '../helpers.js';
import { I } from '../icons.js';
import { linesEditor } from '../lines.js';
import { refreshCounts } from '../nav.js';
import { stockSelection } from './stock.js';
import { claimView, route } from '../router.js';
import { can, lookups, rules } from '../session.js';
import { drawer, toast } from '../ui.js';
import { cell, grid, loading, pageHead, statusPill } from '../widgets.js';

export const purchaseState = { status: '', search: '', sort: 'date_desc', page: 0 };

export async function renderPurchases(live = claimView('purchases')) {
  // A control of a page that is no longer shown draws nothing
  if (!live()) return;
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
    // Paging, sorting and the search run later; they draw nothing once the page has been left
    if (!live()) return;
    const page = await get('/api/purchases?' + query({ page: purchaseState.page, size: 25, sort: purchaseState.sort }));
    if (!live()) return;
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
    onSubmit(form, async (v, here) => {
      const items = read().map((l) => ({ productId: l.productId, quantity: l.quantity, unitCost: l.unitCost }));
      const res = await api('POST', '/api/purchases', { supplierName: v.supplierName, invoiceNumber: orNull(v.invoiceNumber), purchaseDate: orNull(v.purchaseDate), note: orNull(v.note), items });
      if (here()) drawer.close(true);
      stockSelection.clear();
      if (res.status === 'PENDING_APPROVAL') { toast(t('Purchase from {s} sent for approval', { s: res.supplierName }), 'wait'); refreshCounts(); }
      else toast(t('Received: {n} added to stock', { n: plural(res.itemCount, 'unit') }));
      if (here()) route();
    });
  });
}
