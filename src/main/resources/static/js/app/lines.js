// Line items for orders and purchases: a searchable product picker and a live total.
import { $$ } from './dom.js';
import { money, t } from './format.js';
import { numOrNull } from './forms.js';
import { esc } from './helpers.js';
import { I } from './icons.js';
import { thumb } from './widgets.js';

let comboCount = 0;

/**
 * Searchable product picker. Type a name or SKU; arrows and Enter pick. It follows the ARIA combobox pattern: the
 * input owns a listbox, and the highlighted option is announced through aria-activedescendant.
 */
export function combo(products, { withStock = true } = {}) {
  const id = `combo-${++comboCount}`;
  const wrap = document.createElement('div');
  wrap.className = 'combo';
  wrap.innerHTML = `<input placeholder="${t('Search product or SKU')}" aria-label="${t('Product')}" autocomplete="off" data-product-input
    role="combobox" aria-autocomplete="list" aria-expanded="false" aria-controls="${id}">`;
  const inp = wrap.querySelector('input');
  let list = null, at = 0, shown = [];
  wrap.value = null;
  const close = () => { list?.remove(); list = null; inp.setAttribute('aria-expanded', 'false'); inp.removeAttribute('aria-activedescendant'); };
  const pick = (p) => { wrap.value = p; inp.value = p.name; close(); wrap.dispatchEvent(new CustomEvent('pick', { detail: p })); };
  const paint = () => {
    const q = inp.value.trim().toLowerCase();
    shown = products.filter((p) => !q || p.name.toLowerCase().includes(q) || p.sku.toLowerCase().includes(q)).slice(0, 40);
    at = Math.min(at, Math.max(shown.length - 1, 0));
    if (!list) {
      list = document.createElement('ul');
      list.className = 'combo-list';
      list.id = id;
      list.setAttribute('role', 'listbox');
      list.setAttribute('aria-label', t('Products'));
      wrap.appendChild(list);
    }
    list.innerHTML = shown.length ? shown.map((p, i) => `<li data-i="${i}" id="${id}-${i}" role="option" aria-selected="${i === at}" class="${i === at ? 'on' : ''}">${thumb(p)}<div class="grow"><div>${esc(p.name)}</div><div>${esc(p.sku)}, ${money(p.price)}${withStock ? `, ${t('{n} on hand', { n: p.stockQuantity })}` : ''}</div></div></li>`).join('') : `<li class="none" role="option" aria-disabled="true" aria-selected="false">${t('No product matches')}</li>`;
    inp.setAttribute('aria-expanded', 'true');
    if (shown.length) inp.setAttribute('aria-activedescendant', `${id}-${at}`); else inp.removeAttribute('aria-activedescendant');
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
