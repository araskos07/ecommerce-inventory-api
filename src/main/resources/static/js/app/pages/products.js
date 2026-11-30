// Products: the catalogue, one product's panel with photo, stock and price history.
import { api, download, get } from '../api.js';
import { $, view } from '../dom.js';
import { date, dateTime, money, t } from '../format.js';
import { field, input, numOrNull, onSubmit, orNull, saved, select, textarea } from '../forms.js';
import { debounce, esc } from '../helpers.js';
import { I } from '../icons.js';
import { claimView, route } from '../router.js';
import { can, lookups } from '../session.js';
import { stillHere } from '../stay.js';
import { confirmInline, drawer, toast } from '../ui.js';
import { cell, grid, loading, meter, movePill, pageHead, productImage, thumb } from '../widgets.js';

export const productQuery = { search: '', categoryId: '', sort: 'name_asc', page: 0 };

export async function renderProducts(live = claimView('products')) {
  // A control of a page that is no longer shown draws nothing
  if (!live()) return;
  const categories = await lookups.categories();
  if (!live()) return;
  view.innerHTML = pageHead('Products', '', [can('PRODUCTS_MANAGE') && `<button class="btn" data-export>${I.download}${t('Export CSV')}</button>`,
    can('PRODUCTS_MANAGE') && `<button class="btn btn-primary" data-new>${I.plus}${t('New product')}</button>`].filter(Boolean).join(''), 'Inventory') + `
    <div class="toolbar">
      <label class="search">${I.search}<input type="search" placeholder="${t('Name or SKU')}" aria-label="${t('Search products')}" value="${esc(productQuery.search)}" data-search></label>
      ${select('categoryFilter', [{ value: '', label: 'All categories' }, ...categories.map((c) => ({ value: c.id, label: c.parentId ? `   ${c.name}` : c.name }))], productQuery.categoryId, `aria-label="${t('Filter by category')}" data-category`)}
    </div><div id="list">${loading()}</div>`;
  view.querySelector('[data-new]')?.addEventListener('click', () => editProduct(null, categories));
  view.querySelector('[data-export]')?.addEventListener('click', () => download('/api/products/export.csv', 'products.csv'));
  const load = async () => {
    // Paging, sorting and the search run later; they draw nothing once the page has been left
    if (!live()) return;
    const qs = new URLSearchParams({ page: productQuery.page, size: 25, sort: productQuery.sort });
    if (productQuery.search) qs.set('search', productQuery.search);
    if (productQuery.categoryId) qs.set('categoryId', productQuery.categoryId);
    const page = await get('/api/products?' + qs);
    if (!live()) return;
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
  onSubmit(body.querySelector('#product-form'), async (v, here) => {
    const payload = { name: v.name, sku: v.sku, description: orNull(v.description), categoryId: numOrNull(v.categoryId), price: numOrNull(v.price), lowStockThreshold: numOrNull(v.lowStockThreshold) };
    const res = await api(id ? 'PUT' : 'POST', id ? `/api/products/${id}` : '/api/products', payload);
    saved(t(id ? '{name} saved' : '{name} created', { name: res.name }), here);
  });
  body.querySelector('[data-photo]')?.addEventListener('change', async (e) => {
    const file = e.target.files[0];
    if (!file) return;
    const data = new FormData(); data.append('file', file);
    const here = stillHere();
    try {
      await api('POST', `/api/products/${id}/image`, data, true);
      toast('Photo uploaded');
      if (here()) { drawer.dirty = false; editProduct(id, categories); route(); }
    } catch (err) { toast(err.message, 'error'); }
  });
  body.querySelector('[data-remove-photo]')?.addEventListener('click', async () => {
    const here = stillHere();
    try {
      await api('DELETE', `/api/products/${id}/image`);
      toast('Photo removed');
      if (here()) { editProduct(id, categories); route(); }
    } catch (err) { toast(err.message, 'error'); }
  });
  body.querySelector('[data-delete]')?.addEventListener('click', () => confirmInline(body.querySelector('[data-confirm]'),
    t('Delete {name}? It leaves the catalogue; past orders keep it.', { name: p.name }), 'Delete product', async (here) => { await api('DELETE', `/api/products/${id}`); saved(t('{name} deleted', { name: p.name }), here); }));
}
