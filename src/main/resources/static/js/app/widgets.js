// Page building blocks: headings, pills, avatars, stock meters and the data grid.
import { $, $$ } from './dom.js';
import { t } from './format.js';
import { esc } from './helpers.js';

export const pageHead = (title, sub, actions = '', crumbs = '') => `
  <header class="page-head"><div>${crumbs ? `<div class="crumbs">${esc(t(crumbs))}</div>` : ''}<h1>${esc(t(title))}</h1>${sub ? `<p>${t(sub)}</p>` : ''}</div>
    ${actions ? `<div class="actions">${actions}</div>` : ''}</header>`;
export const loading = () => `<div class="grid-wrap" style="padding:14px;display:grid;gap:10px">${`<div class="skeleton"></div>`.repeat(8)}</div>`;
export const empty = (title, text = '') => `<div class="empty"><strong>${esc(t(title))}</strong>${esc(t(text))}</div>`;
export const pill = (label, tone = '') => `<span class="pill ${tone}">${esc(label)}</span>`;
export const STATUS = {
  PENDING: ['Pending', 'warn'], COMPLETED: ['Shipped', 'ok'], CANCELLED: ['Cancelled', ''],
  RECEIVED: ['Received', 'ok'], PENDING_APPROVAL: ['Awaiting approval', 'warn'], REJECTED: ['Rejected', 'danger'], APPROVED: ['Approved', 'ok'],
};
export const statusPill = (s) => { const [l, c] = STATUS[s] || [s, '']; return pill(t(l), c); };
export const MOVES = { PURCHASE: ['Purchase', 'ok'], SALE: ['Sale', 'info'], SALE_CANCEL: ['Sale cancelled', ''], ADJUSTMENT: ['Adjustment', 'warn'] };
export const movePill = (m) => { const [l, c] = MOVES[m] || [m, '']; return pill(t(l), c); };
export const initials = (name) => (name || '?').split(/\s+/).map((w) => w[0]).slice(0, 2).join('').toUpperCase();
// The initials are drawn by CSS: they are decoration, not text that a name next to them has to repeat
export const avatar = (name, cls = '') => `<span class="avatar ${cls}" aria-hidden="true" data-initials="${esc(initials(name))}"></span>`;
export const RANK = { OWNER: 3, MANAGER: 2, WAREHOUSE: 1, SALES: 1 };
export const roleChip = (role, label) => `<span class="role-chip ${role === 'OWNER' ? 'owner' : ''}"><span class="rank" aria-hidden="true">${[1, 2, 3].map((n) => `<i class="${n <= (RANK[role] || 0) ? 'on' : ''}"></i>`).join('')}</span>${esc(t(label || role))}</span>`;
export const { productImage } = window.DepotlyArt;
export const thumb = (p) => `<span class="thumb">${productImage(p, { label: false })}</span>`;
export const cell = (title, sub) => `<div class="cell-title">${title}</div>${sub ? `<div class="cell-sub">${sub}</div>` : ''}`;

export function meter(qty, threshold) {
  const scale = Math.max(threshold * 4, qty, 10);
  const cls = qty === 0 ? 'low out' : qty <= threshold ? 'low' : '';
  const text = esc(t('{q} on hand, reorder at {r}', { q: qty, r: threshold }));
  // The bar is drawn for the eye; screen readers read the same sentence the tooltip shows
  return `<div class="meter ${cls}" title="${text}">
    <div class="meter-track" aria-hidden="true"><div class="meter-fill" style="width:${Math.min(100, (qty / scale) * 100)}%"></div><div class="meter-mark" style="left:${Math.min(100, (threshold / scale) * 100)}%"></div></div>
    <span class="meter-qty" aria-hidden="true">${qty}</span><span class="sr-only">${text}</span></div>`;
}

/**
 * A data grid: sortable headers, paging, optional row selection and a footer.
 * Client mode sorts and pages `rows` itself; server mode (opts.server) shows one page and reports clicks.
 * columns: [{ key, label, cls, value: row => sortable value, render: row => html, sort: 'server_key' }]
 */
export function grid(container, opts) {
  if (!container?.isConnected) return { redraw() {} };
  const st = opts.state || (opts.state = {});
  st.page ??= 0;
  const size = opts.pageSize || 25;
  const selected = opts.selected || null;
  const draw = () => {
    if (!container.isConnected) return;
    let rows = opts.rows;
    let total = rows.length;
    let pageRows = rows;
    if (!opts.server) {
      if (st.sort) {
        const col = opts.columns.find((c) => c.key === st.sort);
        const val = col?.value || ((r) => r[st.sort]);
        rows = [...rows].sort((a, b) => {
          const x = val(a), y = val(b);
          const r = typeof x === 'number' && typeof y === 'number' ? x - y : String(x ?? '').localeCompare(String(y ?? ''), I18N.locale, { numeric: true });
          return st.dir === 'desc' ? -r : r;
        });
      }
      st.page = Math.min(st.page, Math.max(0, Math.ceil(total / size) - 1));
      pageRows = rows.slice(st.page * size, st.page * size + size);
    } else {
      total = opts.server.totalElements;
    }
    const sortableCol = (c) => (opts.server ? c.sort : c.value || c.sortable);
    const sortedNow = (c) => (opts.server ? opts.server.sortKey?.startsWith(c.sort + '_') : st.sort === c.key);
    const dirNow = opts.server ? (opts.server.sortKey?.endsWith('_desc') ? 'desc' : 'asc') : st.dir;
    const selectable = selected && opts.canSelect;
    const pageSelectable = selectable ? pageRows.filter(opts.canSelect) : [];
    const allOn = pageSelectable.length && pageSelectable.every((r) => selected.has(opts.key(r)));
    if (!pageRows.length) {
      container.innerHTML = `<div class="grid-wrap">${empty(opts.emptyTitle || t('Nothing here'), opts.emptyText || '')}</div>`;
      return;
    }
    container.innerHTML = `${selectable && selected.size ? `<div class="selection-bar">${opts.selectionBar(selected)}</div>` : ''}
      <div class="grid-wrap"><div class="scroll"><table class="cards">
      <thead><tr>${selectable ? `<th class="check"><input type="checkbox" data-all ${allOn ? 'checked' : ''} aria-label="${t('Select all on this page')}"></th>` : ''}
        ${opts.columns.map((c) => `<th class="${c.cls || ''} ${sortableCol(c) ? 'sortable' : ''}" ${sortableCol(c) ? `data-sort="${c.key}" tabindex="0" aria-sort="${sortedNow(c) ? (dirNow === 'desc' ? 'descending' : 'ascending') : 'none'}"` : ''}>${esc(t(c.label))}${sortedNow(c) ? `<span class="arrow">${dirNow === 'desc' ? '↓' : '↑'}</span>` : ''}</th>`).join('')}</tr></thead>
      <tbody>${pageRows.map((r) => {
        const k = opts.key ? opts.key(r) : '';
        const on = selected?.has(k);
        return `<tr data-key="${esc(k)}" class="${opts.onRow ? 'clickable' : ''} ${on ? 'selected' : ''}" ${opts.onRow ? 'tabindex="0"' : ''}>
          ${selectable ? `<td class="check" data-label="">${opts.canSelect(r) ? `<input type="checkbox" data-pick ${on ? 'checked' : ''} aria-label="${t('Select row')}">` : ''}</td>` : ''}
          ${opts.columns.map((c) => `<td class="${c.cls || ''}" data-label="${esc(c.label ? t(c.label) : '')}">${c.render ? c.render(r) : esc(r[c.key])}</td>`).join('')}</tr>`;
      }).join('')}</tbody>
      ${opts.footer ? `<tfoot><tr>${selectable ? `<td></td>` : ''}${opts.footer(rows)}</tr></tfoot>` : ''}
      </table></div>
      <div class="grid-foot"><span>${total ? t('{a}–{b} of {n}', { a: (opts.server ? opts.server.page : st.page) * size + 1, b: (opts.server ? opts.server.page : st.page) * size + pageRows.length, n: total }) : ''}${opts.footNote ? ` &nbsp; ${opts.footNote}` : ''}</span>
        <div class="actions"><button class="btn btn-sm" data-prev>${t('Previous')}</button><button class="btn btn-sm" data-next>${t('Next')}</button></div></div></div>`;
    const page = opts.server ? opts.server.page : st.page;
    const pages = opts.server ? opts.server.totalPages : Math.ceil(total / size);
    const prev = $('[data-prev]', container), next = $('[data-next]', container);
    prev.disabled = page === 0; next.disabled = page + 1 >= pages;
    prev.onclick = () => { if (opts.server) opts.server.onPage(page - 1); else { st.page--; draw(); } };
    next.onclick = () => { if (opts.server) opts.server.onPage(page + 1); else { st.page++; draw(); } };
    $$('th[data-sort]', container).forEach((th) => {
      const go = () => {
        const c = opts.columns.find((x) => x.key === th.dataset.sort);
        if (opts.server) {
          const desc = opts.server.sortKey === `${c.sort}_asc`;
          opts.server.onSort(`${c.sort}_${desc ? 'desc' : 'asc'}`);
        } else {
          st.dir = st.sort === c.key && st.dir === 'asc' ? 'desc' : 'asc';
          st.sort = c.key; st.page = 0; draw();
        }
      };
      th.onclick = go;
      th.onkeydown = (e) => { if (e.key === 'Enter') go(); };
    });
    if (opts.onRow) {
      $$('tbody tr', container).forEach((tr) => {
        tr.addEventListener('click', (e) => { if (!e.target.closest('button, a, input')) opts.onRow(rows.find((r) => String(opts.key(r)) === tr.dataset.key) || pageRows.find((r) => String(opts.key(r)) === tr.dataset.key)); });
        tr.addEventListener('keydown', (e) => { if (e.key === 'Enter' && e.target === tr) tr.click(); });
      });
    }
    if (selectable) {
      $$('[data-pick]', container).forEach((cb) => cb.onchange = () => {
        const k = cb.closest('tr').dataset.key;
        const key = pageRows.map(opts.key).find((x) => String(x) === k);
        cb.checked ? selected.add(key) : selected.delete(key);
        draw();
      });
      const all = $('[data-all]', container);
      if (all) all.onchange = () => { pageSelectable.forEach((r) => (all.checked ? selected.add(opts.key(r)) : selected.delete(opts.key(r)))); draw(); };
      opts.afterSelectionDraw?.(container);
    }
    opts.afterDraw?.(container);
  };
  draw();
  return { redraw: draw };
}
