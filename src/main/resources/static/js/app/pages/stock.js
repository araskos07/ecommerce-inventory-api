// Stock: levels, the shelf map, the movement history and stock adjustments.
import { api, get } from '../api.js';
import { $, $$, view } from '../dom.js';
import { dateTime, money, moneyShort, plural, t } from '../format.js';
import { field, input, numOrNull, onSubmit } from '../forms.js';
import { debounce, esc, shelfAisles } from '../helpers.js';
import { I } from '../icons.js';
import { combo } from '../lines.js';
import { sentForApproval } from './approvals.js';
import { reorderLines } from './dashboard.js';
import { editProduct } from './products.js';
import { newPurchase } from './purchases.js';
import { claimView, route } from '../router.js';
import { can, lookups, rules } from '../session.js';
import { drawer, toast } from '../ui.js';
import { cell, empty, grid, loading, meter, movePill, pageHead } from '../widgets.js';

export const stockState = { tab: 'levels', search: '', onlyLow: false, sort: 'quantity_asc', page: 0, movesPage: 0 };
export const stockSelection = new Set();
// Rows seen on any page, so a purchase can be made for products selected on several pages
export const stockSeen = new Map();
export const SHELF_MAP_LIMIT = 500;

export async function renderStock(live = claimView('stock')) {
  // A control of a page that is no longer shown draws nothing
  if (!live()) return;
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
  if (!live()) return;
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
      // Paging, sorting and the search run later; they draw nothing once the page has been left
      if (!live()) return;
      const page = await get('/api/stock?' + query({ page: stockState.page, size: 25, sort: stockState.sort }));
      if (!live()) return;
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
      // Paging, sorting and the search run later; they draw nothing once the page has been left
      if (!live()) return;
      const page = await get('/api/stock?' + query({ size: SHELF_MAP_LIMIT, sort: 'name_asc' }));
      if (!live()) return;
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
      // Paging, sorting and the search run later; they draw nothing once the page has been left
      if (!live()) return;
      const page = await get('/api/stock/movements?' + query({ page: stockState.movesPage, size: 50 }, false));
      if (!live()) return;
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
      // Built from nodes: the number comes from what was typed, so it never passes through HTML
      if (p) {
        const after = document.createElement('strong');
        if (p.stockQuantity + ch < 0) after.className = 'danger-text';
        after.textContent = ` ${p.stockQuantity + ch} `;
        result.replaceChildren(`${p.stockQuantity} → `, after, ` ${t('on hand')}`);
      } else {
        result.textContent = t('Choose a product');
      }
      btn.textContent = limited && Math.abs(ch) > r.stockAdjustmentThreshold ? t('Send for approval') : t('Save adjustment');
    };
    picker.addEventListener('pick', () => { update(); form.quantityChange.focus(); });
    form.quantityChange.addEventListener('input', update);
    update();
    if (pre) setTimeout(() => form.quantityChange.focus(), 0);
    onSubmit(form, async (v, here) => {
      const res = await api('POST', '/api/stock/adjustments', { productId: picker.value?.id ?? null, quantityChange: numOrNull(v.quantityChange), reason: v.reason });
      if (here()) drawer.close(true);
      if (res.approval) sentForApproval(res.approval);
      else toast(`${res.movement.productName}: ${res.movement.quantityChange > 0 ? '+' : ''}${res.movement.quantityChange}, ${t('now {n} on hand', { n: res.movement.quantityAfter })}`);
      if (here()) route();
    });
  });
}
