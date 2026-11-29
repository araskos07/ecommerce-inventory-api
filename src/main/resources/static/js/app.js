/* Stockroom admin — a dependency-free single page app on top of the REST API. */
(() => {
  'use strict';

  const view = document.getElementById('view');
  const drawerEl = document.getElementById('drawer');
  const backdrop = document.getElementById('backdrop');

  // ---------- Helpers ----------

  const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const moneyFmt = new Intl.NumberFormat('en-IE', { style: 'currency', currency: 'EUR' });
  const money = (v) => moneyFmt.format(Number(v ?? 0));
  const moneyShort = (v) => {
    const n = Number(v ?? 0);
    return n >= 10000 ? '€' + (n / 1000).toFixed(n >= 100000 ? 0 : 1) + 'k' : money(n);
  };
  const dateFmt = new Intl.DateTimeFormat('en-GB', { day: 'numeric', month: 'short', year: 'numeric' });
  const dateTimeFmt = new Intl.DateTimeFormat('en-GB', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' });
  const date = (v) => (v ? dateFmt.format(new Date(v)) : '—');
  const dateTime = (v) => (v ? dateTimeFmt.format(new Date(v)) : '—');
  const today = () => new Date().toISOString().slice(0, 10);
  const debounce = (fn, ms = 250) => { let t; return (...a) => { clearTimeout(t); t = setTimeout(() => fn(...a), ms); }; };
  const icon = {
    plus: '<svg viewBox="0 0 24 24"><path d="M12 5v14M5 12h14"/></svg>',
    search: '<svg viewBox="0 0 24 24"><circle cx="11" cy="11" r="7"/><path d="M20 20l-3.5-3.5"/></svg>',
    edit: '<svg viewBox="0 0 24 24"><path d="M4 20h4L19 9l-4-4L4 16z"/></svg>',
    trash: '<svg viewBox="0 0 24 24"><path d="M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3"/></svg>',
    x: '<svg viewBox="0 0 24 24"><path d="M6 6l12 12M18 6L6 18"/></svg>',
    check: '<svg viewBox="0 0 24 24"><path d="M5 12l5 5L20 7"/></svg>',
    alert: '<svg viewBox="0 0 24 24"><path d="M12 8v5M12 17h.01M10.3 3.9L2 18a2 2 0 0 0 1.7 3h16.6a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0z"/></svg>',
    sub: '<svg viewBox="0 0 24 24"><path d="M6 4v9a3 3 0 0 0 3 3h9M14 12l4 4-4 4"/></svg>',
  };

  // ---------- API ----------

  class ApiError extends Error {
    constructor(message, status, fields) { super(message); this.status = status; this.fields = fields || {}; }
  }

  const TOKEN_KEY = 'stockroom.admin.token';
  const session = {
    get token() { try { return localStorage.getItem(TOKEN_KEY); } catch { return null; } },
    set token(v) { try { v ? localStorage.setItem(TOKEN_KEY, v) : localStorage.removeItem(TOKEN_KEY); } catch { /* private mode */ } },
    user: null,
  };

  async function api(method, url, body, isForm) {
    const headers = {};
    if (body && !isForm) headers['Content-Type'] = 'application/json';
    if (session.token) headers.Authorization = 'Bearer ' + session.token;
    const res = await fetch(url, { method, headers, body: isForm ? body : body ? JSON.stringify(body) : undefined });
    if (res.status === 204) return null;
    const text = await res.text();
    let data = null;
    try { data = text ? JSON.parse(text) : null; } catch { data = null; }
    if (res.status === 401 && !url.startsWith('/api/auth/login')) {
      session.token = null;
      showLogin('Your session has ended. Please sign in again.');
      throw new ApiError('Signed out', 401);
    }
    if (!res.ok) {
      throw new ApiError(data?.detail || `Request failed (${res.status})`, res.status, data?.errors);
    }
    return data;
  }
  const get = (url) => api('GET', url);

  /** Downloads a protected file (CSV export) with the current token. */
  async function download(url, fallbackName) {
    const res = await fetch(url, { headers: { Authorization: 'Bearer ' + session.token } });
    if (!res.ok) { toast('Export failed', 'error'); return; }
    const name = /filename="([^"]+)"/.exec(res.headers.get('Content-Disposition') || '')?.[1] || fallbackName;
    const link = Object.assign(document.createElement('a'), { href: URL.createObjectURL(await res.blob()), download: name });
    document.body.appendChild(link); link.click(); link.remove();
    setTimeout(() => URL.revokeObjectURL(link.href), 1000);
    toast(`${name} downloaded`);
  }

  // ---------- Toasts ----------

  function toast(message, type = 'ok') {
    const el = document.createElement('div');
    el.className = 'toast' + (type === 'error' ? ' error' : '');
    el.innerHTML = (type === 'error' ? icon.alert : icon.check) + `<span>${esc(message)}</span>`;
    document.getElementById('toasts').appendChild(el);
    setTimeout(() => el.remove(), type === 'error' ? 6000 : 3200);
  }

  // ---------- Drawer ----------

  let lastFocus = null;
  const drawer = {
    open(title, html, onMount) {
      lastFocus = document.activeElement;
      document.getElementById('drawer-title').textContent = title;
      const body = document.getElementById('drawer-body');
      body.innerHTML = html;
      drawerEl.hidden = false;
      backdrop.hidden = false;
      if (onMount) onMount(body);
      const first = body.querySelector('input, select, textarea, button');
      (first || drawerEl.querySelector('[data-close]')).focus();
    },
    close() {
      drawerEl.hidden = true;
      backdrop.hidden = true;
      if (lastFocus) lastFocus.focus();
    },
  };
  backdrop.addEventListener('click', drawer.close);
  drawerEl.querySelector('[data-close]').addEventListener('click', drawer.close);
  document.addEventListener('keydown', (e) => { if (e.key === 'Escape' && !drawerEl.hidden) drawer.close(); });

  // ---------- Forms ----------

  const field = (name, label, input, hint = '') => `
    <div class="field" data-field="${name}">
      <label for="f-${name}">${esc(label)}</label>
      ${input}
      ${hint ? `<span class="hint">${esc(hint)}</span>` : ''}
    </div>`;
  const input = (name, value = '', attrs = '') => `<input id="f-${name}" name="${name}" value="${esc(value)}" ${attrs}>`;
  const textarea = (name, value = '', attrs = '') => `<textarea id="f-${name}" name="${name}" ${attrs}>${esc(value)}</textarea>`;
  const select = (name, options, selected, attrs = '') => `
    <select id="f-${name}" name="${name}" ${attrs}>
      ${options.map((o) => `<option value="${esc(o.value)}" ${String(o.value) === String(selected ?? '') ? 'selected' : ''}>${esc(o.label)}</option>`).join('')}
    </select>`;

  function formValues(form) {
    const out = {};
    new FormData(form).forEach((v, k) => { out[k] = typeof v === 'string' ? v.trim() : v; });
    return out;
  }
  const orNull = (v) => (v === '' || v === undefined ? null : v);
  const numOrNull = (v) => (v === '' || v === undefined || v === null ? null : Number(v));

  function clearErrors(form) {
    form.querySelectorAll('.field .error').forEach((e) => e.remove());
    form.querySelectorAll('[aria-invalid]').forEach((e) => e.removeAttribute('aria-invalid'));
  }

  function showErrors(form, err) {
    clearErrors(form);
    let placed = false;
    Object.entries(err.fields || {}).forEach(([name, msg]) => {
      const wrap = form.querySelector(`[data-field="${name}"]`);
      if (!wrap) return;
      placed = true;
      wrap.querySelector('input, select, textarea')?.setAttribute('aria-invalid', 'true');
      wrap.insertAdjacentHTML('beforeend', `<span class="error">${esc(msg)}</span>`);
    });
    if (!placed || err.status !== 400) toast(err.message, 'error');
  }

  /** Wires a form: disables the button while saving and shows server-side validation errors next to fields. */
  function onSubmit(form, handler) {
    form.addEventListener('submit', async (e) => {
      e.preventDefault();
      const btn = form.querySelector('button[type="submit"]');
      btn && (btn.disabled = true);
      try {
        clearErrors(form);
        await handler(formValues(form));
      } catch (err) {
        if (err instanceof ApiError) showErrors(form, err);
        else { console.error(err); toast('Something went wrong. Check the server log.', 'error'); }
      } finally {
        btn && (btn.disabled = false);
      }
    });
  }

  /** Two-step delete inside the drawer instead of a blocking browser dialog. */
  function confirmInline(container, message, actionLabel, onConfirm) {
    container.innerHTML = `
      <div class="confirm-box">
        <p>${esc(message)}</p>
        <div class="page-actions">
          <button class="btn btn-danger" data-yes>${esc(actionLabel)}</button>
          <button class="btn" data-no>Keep it</button>
        </div>
      </div>`;
    container.querySelector('[data-no]').onclick = () => { container.innerHTML = ''; };
    container.querySelector('[data-yes]').onclick = async (e) => {
      e.target.disabled = true;
      try { await onConfirm(); } catch (err) { toast(err.message, 'error'); e.target.disabled = false; }
    };
  }

  // ---------- Shared bits ----------

  const pageHead = (title, sub, actions = '') => `
    <header class="page-head">
      <div><h1>${esc(title)}</h1>${sub ? `<p>${esc(sub)}</p>` : ''}</div>
      <div class="page-actions">${actions}</div>
    </header>`;

  const loading = () => `<div class="ledger"><div class="panel-body" style="display:grid;gap:14px;padding:24px">${'<div class="skeleton"></div>'.repeat(5)}</div></div>`;

  const empty = (title, text) => `<div class="empty"><strong>${esc(title)}</strong>${esc(text)}</div>`;

  const statusStamp = (s) => `<span class="stamp ${s.toLowerCase()}">${s.charAt(0) + s.slice(1).toLowerCase()}</span>`;

  const movementStamp = (t) => {
    const map = { PURCHASE: ['in', 'Purchase'], SALE: ['out', 'Sale'], SALE_CANCEL: ['in', 'Sale cancelled'], ADJUSTMENT: ['adjust', 'Adjustment'] };
    const [cls, label] = map[t] || ['out', t];
    return `<span class="stamp ${cls}">${label}</span>`;
  };

  function gauge(qty, threshold) {
    const scale = Math.max(threshold * 4, qty, 10);
    const fill = Math.min(100, (qty / scale) * 100);
    const mark = Math.min(100, (threshold / scale) * 100);
    const cls = qty === 0 ? 'low out' : qty <= threshold ? 'low' : '';
    return `<div class="gauge ${cls}" title="${qty} in stock, reorder at ${threshold}">
      <div class="gauge-bar"><div class="gauge-fill" style="width:${fill}%"></div><div class="gauge-mark" style="left:${mark}%"></div></div>
      <span class="gauge-qty">${qty}</span></div>`;
  }

  function table(headers, rows, opts = {}) {
    if (!rows.length) return `<div class="ledger">${empty(opts.emptyTitle || 'Nothing here yet', opts.emptyText || '')}</div>`;
    return `<div class="ledger"><div class="ledger-scroll"><table>
      <thead><tr>${headers.map((h) => `<th class="${h.cls || ''}">${esc(h.label)}</th>`).join('')}</tr></thead>
      <tbody>${rows.join('')}</tbody></table></div></div>`;
  }

  const { productImage } = window.StockroomArt;
  const thumb = (p) => `<span class="thumb">${productImage(p, { label: false })}</span>`;
  const initials = (name) => (name || '?').split(/\s+/).map((w) => w[0]).slice(0, 2).join('').toUpperCase();
  const avatar = (name) => `<span class="avatar" aria-hidden="true">${esc(initials(name))}</span>`;

  /** Pagination bar under a table: "1-20 of 54" with previous/next. */
  function pager(page, onPage) {
    if (!page || page.totalElements === 0) return '';
    const from = page.page * page.size + 1;
    const to = Math.min(page.totalElements, from + page.content.length - 1);
    const el = document.createElement('div');
    el.className = 'pager';
    el.innerHTML = `<span>${from}–${to} of ${page.totalElements}</span>
      <div class="page-actions"><button class="btn btn-sm" data-prev ${page.page === 0 ? 'disabled' : ''}>Previous</button>
      <button class="btn btn-sm" data-next ${page.page + 1 >= page.totalPages ? 'disabled' : ''}>Next</button></div>`;
    el.querySelector('[data-prev]').onclick = () => onPage(page.page - 1);
    el.querySelector('[data-next]').onclick = () => onPage(page.page + 1);
    return el;
  }

  function trend(now, before) {
    const a = Number(now), b = Number(before);
    if (!b) return a ? '<span class="trend up">New this period</span>' : '';
    const pct = Math.round(((a - b) / b) * 100);
    if (pct === 0) return '<span class="trend">Same as the 30 days before</span>';
    return `<span class="trend ${pct > 0 ? 'up' : 'down'}">${pct > 0 ? '▲' : '▼'} ${Math.abs(pct)}% vs. previous 30 days</span>`;
  }

  function sparkline(values) {
    const w = 120, h = 34, max = Math.max(...values, 1);
    const pts = values.map((v, i) => `${(i / (values.length - 1)) * w},${h - 3 - (v / max) * (h - 6)}`).join(' ');
    return `<svg class="spark" viewBox="0 0 ${w} ${h}" preserveAspectRatio="none" aria-hidden="true"><polyline points="${pts}"/></svg>`;
  }

  function bindRows(root, handler) {
    root.querySelectorAll('tr[data-id]').forEach((tr) => {
      tr.tabIndex = 0;
      tr.addEventListener('click', (e) => { if (!e.target.closest('button')) handler(tr.dataset.id); });
      tr.addEventListener('keydown', (e) => { if (e.key === 'Enter') handler(tr.dataset.id); });
    });
  }

  // Simple caches for dropdowns
  const lookups = {
    async categories() { return get('/api/categories'); },
    async products() { return (await get('/api/products?size=500&sort=name_asc')).content; },
    async customers() { return get('/api/users?role=CUSTOMER'); },
  };

  // ---------- Overview ----------

  function salesChart(days, monthly = false) {
    const w = 640, h = 230, padL = 46, padB = 26, padT = 18;
    const max = Math.max(...days.map((d) => Number(d.total)), 1);
    const nice = Math.ceil(max / 1000) * 1000 || 1000;
    const bw = (w - padL) / days.length;
    const y = (v) => padT + (h - padT - padB) * (1 - v / nice);
    const grid = [0, 0.5, 1].map((f) => {
      const v = nice * f;
      return `<line class="grid" x1="${padL}" x2="${w}" y1="${y(v)}" y2="${y(v)}"/><text class="axis" x="${padL - 8}" y="${y(v) + 4}" text-anchor="end">${moneyShort(v).replace('.00', '')}</text>`;
    }).join('');
    const bars = days.map((d, i) => {
      const x = padL + i * bw + bw * 0.18;
      const bh = Math.max(Number(d.total) > 0 ? 2 : 0, (h - padT - padB) * (Number(d.total) / nice));
      const label = monthly ? d.label : new Date(d.date).toLocaleDateString('en-GB', { day: 'numeric', month: 'short' });
      const isToday = !monthly && i === days.length - 1;
      return `<g>
        <rect class="bar${isToday ? ' today' : ''}" style="--i:${i}" x="${x}" y="${h - padB - bh}" width="${bw * 0.64}" height="${bh}" rx="2"><title>${label}: ${money(d.total)}${monthly ? `, ${d.orders} units` : ` from ${d.orders} order(s)`}</title></rect>
        <text class="tip" x="${x + bw * 0.32}" y="${h - padB - bh - 6}" text-anchor="middle">${moneyShort(d.total).replace('.00', '')}</text>
        ${!monthly && i % 2 === days.length % 2 ? '' : `<text class="axis" x="${x + bw * 0.32}" y="${h - 6}" text-anchor="middle">${isToday ? 'Today' : label}</text>`}
      </g>`;
    }).join('');
    return `<svg class="chart" viewBox="0 0 ${w} ${h}" role="img" aria-label="${monthly ? 'Revenue by month' : 'Sales for the last 14 days'}">${grid}${bars}</svg>`;
  }

  async function renderDashboard() {
    view.innerHTML = pageHead('Overview', 'How the shop is doing over the last 30 days.') + loading();
    const d = await get('/api/dashboard');
    const hour = new Date().getHours();
    const hello = `${hour < 5 ? 'Working late' : hour < 12 ? 'Good morning' : hour < 18 ? 'Good afternoon' : 'Good evening'}, ${session.user?.firstName || 'there'}`;
    const kpi = (label, value, extra = '', foot = '') => `<div class="kpi ${extra}"><div class="label">${label}</div><div class="value">${value}</div>${foot}</div>`;
    view.innerHTML = pageHead(hello, `${new Date().toLocaleDateString('en-GB', { weekday: 'long', day: 'numeric', month: 'long' })}. Here is how the shop did over the last 30 days.`,
      `<a class="btn" href="#/purchases/new">Record a purchase</a><a class="btn btn-primary" href="#/orders/new">${icon.plus}New order</a>`) + `
      <section class="kpis" aria-label="Key figures">
        ${kpi('Revenue, 30 days', moneyShort(d.revenueLast30Days), 'lead', `${sparkline(d.salesLast14Days.map((x) => Number(x.total)))}${trend(d.revenueLast30Days, d.revenuePrevious30Days)}`)}
        ${kpi('Orders, 30 days', d.ordersLast30Days, '', trend(d.ordersLast30Days, d.ordersPrevious30Days))}
        ${kpi('Customers', d.customerCount, '', `<span class="trend">${d.orderCount} orders all time</span>`)}
        ${kpi('Stock value', moneyShort(d.inventoryValue), '', '<span class="trend">At selling price</span>')}
        ${kpi('Running low', d.lowStockCount, d.lowStockCount ? 'alert' : '', `<span class="trend">${d.lowStockCount ? '<a href="#/stock">Review stock</a>' : 'All shelves healthy'}</span>`)}
      </section>
      <div class="board">
        <div class="stack">
          <section class="panel">
            <div class="panel-head"><h2>Sales, last 14 days</h2></div>
            <div class="panel-body">${salesChart(d.salesLast14Days)}</div>
          </section>
          <section class="panel">
            <div class="panel-head"><h2>Latest orders</h2><a href="#/orders">All orders</a></div>
            <div class="panel-body" style="padding:8px 0 0"></div>
            ${d.recentOrders.length ? `<div class="ledger"><div class="ledger-scroll"><table><tbody>
              ${d.recentOrders.map((o) => `<tr class="clickable" data-id="${o.id}">
                <td><div class="strong">${esc(o.customerName)}</div><div class="sku">${esc(o.orderNumber)}</div></td>
                <td class="muted small">${dateTime(o.createdAt)}</td>
                <td>${statusStamp(o.status)}</td>
                <td class="num strong">${money(o.totalAmount)}</td></tr>`).join('')}
            </tbody></table></div></div>` : empty('No orders yet', 'New orders will show up here.')}
          </section>
        </div>
        <div class="stack">
          <section class="panel">
            <div class="panel-head"><h2>Running low</h2><a href="#/stock">Stock levels</a></div>
            <div class="panel-body">
              ${d.lowStockProducts.length ? `<ul class="tape-list">${d.lowStockProducts.map((s) => `
                <li><span class="strong">${esc(s.productName)}</span><span class="muted small">reorder at ${s.lowStockThreshold}</span>${gauge(s.quantity, s.lowStockThreshold)}</li>`).join('')}</ul>`
                : '<p class="muted" style="margin:6px 0 0">Every product is above its reorder level.</p>'}
            </div>
          </section>
          <section class="panel">
            <div class="panel-head"><h2>Best sellers, 30 days</h2></div>
            <div class="panel-body">
              ${d.topProducts.length ? `<ol class="top-list">${d.topProducts.map((t) => `
                <li><span><span class="strong">${esc(t.name)}</span><br><span class="muted small">${t.quantity} sold</span></span><span class="strong num">${money(t.revenue)}</span></li>`).join('')}</ol>`
                : '<p class="muted" style="margin:6px 0 0">No sales in the last 30 days.</p>'}
            </div>
          </section>
        </div>
      </div>`;
    bindRows(view, (id) => openOrder(id));
    view.classList.remove('reveal'); void view.offsetWidth; view.classList.add('reveal');
  }

  // ---------- Orders ----------

  const orderQuery = { status: '', search: '', sort: 'created_desc', page: 0 };

  async function renderOrders() {
    const filters = [['', 'All'], ['PENDING', 'Pending'], ['COMPLETED', 'Completed'], ['CANCELLED', 'Cancelled']];
    view.innerHTML = pageHead('Orders', 'Every sale takes items out of stock. Cancelling a pending order puts them back.',
      `<button class="btn" data-export>Export sales CSV</button><a class="btn btn-primary" href="#/orders/new">${icon.plus}New order</a>`) + `
      <div class="toolbar">
        <div class="segmented" role="group" aria-label="Filter by status">
          ${filters.map(([v, l]) => `<button data-status="${v}" class="${v === orderQuery.status ? 'on' : ''}">${l}</button>`).join('')}
        </div>
        <label class="search">${icon.search}<input type="search" placeholder="Order number, customer or email" aria-label="Search orders" value="${esc(orderQuery.search)}" data-search></label>
        ${select('orderSort', [{ value: 'created_desc', label: 'Newest first' }, { value: 'created_asc', label: 'Oldest first' }, { value: 'total_desc', label: 'Highest total' }, { value: 'total_asc', label: 'Lowest total' }], orderQuery.sort, 'aria-label="Sort orders" data-sort')}
      </div><div id="list">${loading()}</div>`;
    view.querySelector('[data-export]').onclick = () => download('/api/reports/sales.csv', 'sales.csv');
    view.querySelectorAll('[data-status]').forEach((b) => b.addEventListener('click', () => { orderQuery.status = b.dataset.status; orderQuery.page = 0; renderOrders(); }));
    const load = async () => {
      const qs = new URLSearchParams({ page: orderQuery.page, size: 15, sort: orderQuery.sort });
      if (orderQuery.status) qs.set('status', orderQuery.status);
      if (orderQuery.search) qs.set('search', orderQuery.search);
      const page = await get('/api/orders?' + qs);
      const list = view.querySelector('#list');
      list.innerHTML = table(
        [{ label: 'Order' }, { label: 'Customer' }, { label: 'Date' }, { label: 'Items', cls: 'num' }, { label: 'Status' }, { label: 'Total', cls: 'num' }],
        page.content.map((o) => `<tr class="clickable" data-id="${o.id}">
          <td class="strong">${esc(o.orderNumber)}</td>
          <td><div class="person">${avatar(o.customerName)}<span>${esc(o.customerName)}<div class="muted small">${esc(o.customerEmail)}</div></span></div></td>
          <td class="muted">${dateTime(o.createdAt)}</td>
          <td class="num">${o.itemCount}</td>
          <td>${statusStamp(o.status)}</td>
          <td class="num strong">${money(o.totalAmount)}</td></tr>`),
        { emptyTitle: 'No orders found', emptyText: 'Try another filter or search, or create a new order.' });
      const bar = pager(page, (n) => { orderQuery.page = n; load(); });
      if (bar) list.appendChild(bar);
      bindRows(list, (id) => openOrder(id));
    };
    view.querySelector('[data-search]').addEventListener('input', debounce((e) => { orderQuery.search = e.target.value.trim(); orderQuery.page = 0; load(); }));
    view.querySelector('[data-sort]').addEventListener('change', (e) => { orderQuery.sort = e.target.value; orderQuery.page = 0; load(); });
    await load();
  }

  async function openOrder(id) {
    const o = await get(`/api/orders/${id}`);
    drawer.open(o.orderNumber, `
      <dl class="facts">
        <dt>Status</dt><dd>${statusStamp(o.status)}</dd>
        <dt>Customer</dt><dd>${esc(o.customerName)}<div class="muted small">${esc(o.customerEmail)}</div></dd>
        <dt>Ship to</dt><dd>${esc(o.shippingAddress || 'No address')}</dd>
        <dt>Placed</dt><dd>${dateTime(o.createdAt)}</dd>
        ${o.note ? `<dt>Note</dt><dd>${esc(o.note)}</dd>` : ''}
      </dl>
      <div class="drawer-section">
        <h3>Items</h3>
        ${table([{ label: 'Product' }, { label: 'Qty', cls: 'num' }, { label: 'Price', cls: 'num' }, { label: 'Total', cls: 'num' }],
          o.items.map((i) => `<tr><td>${esc(i.productName)}<div class="sku">${esc(i.sku)}</div></td><td class="num">${i.quantity}</td><td class="num">${money(i.unitPrice)}</td><td class="num strong">${money(i.lineTotal)}</td></tr>`))}
        <div class="total-row"><span>Order total</span><strong>${money(o.totalAmount)}</strong></div>
      </div>
      ${o.status === 'PENDING' ? `<div class="drawer-foot"><button class="btn btn-danger" data-cancel>${icon.x}Cancel order</button><button class="btn btn-primary" data-complete>${icon.check}Mark as completed</button></div><div data-confirm></div>` : ''}
    `, (body) => {
      const done = async (msg) => { drawer.close(); toast(msg); route(); };
      body.querySelector('[data-complete]')?.addEventListener('click', async () => {
        try { await api('POST', `/api/orders/${id}/complete`); done(`${o.orderNumber} completed`); } catch (e) { toast(e.message, 'error'); }
      });
      body.querySelector('[data-cancel]')?.addEventListener('click', () => confirmInline(body.querySelector('[data-confirm]'),
        `Cancel ${o.orderNumber}? Its ${o.itemCount} item(s) go back into stock.`, 'Cancel order',
        async () => { await api('POST', `/api/orders/${id}/cancel`); done(`${o.orderNumber} cancelled, stock restored`); }));
    });
  }

  function linesEditor(container, products, withCost, onChange) {
    const productOptions = [{ value: '', label: 'Choose a product…' }, ...products.map((p) => ({
      value: p.id, label: `${p.name} (${money(p.price)}${withCost ? '' : `, ${p.stockQuantity} in stock`})`,
    }))];
    const byId = Object.fromEntries(products.map((p) => [String(p.id), p]));
    const lines = container.querySelector('.lines');
    const add = () => {
      const row = document.createElement('div');
      row.className = 'line' + (withCost ? '' : ' no-cost');
      row.innerHTML = `
        <select aria-label="Product" data-product>${productOptions.map((o) => `<option value="${o.value}">${esc(o.label)}</option>`).join('')}</select>
        <input type="number" min="1" value="1" aria-label="Quantity" data-qty>
        ${withCost ? '<input class="cost" type="number" min="0" step="0.01" placeholder="Unit cost" aria-label="Unit cost" data-cost>' : ''}
        <button type="button" class="icon-btn" aria-label="Remove line">${icon.trash}</button>`;
      row.querySelector('button').onclick = () => { row.remove(); onChange(read()); };
      row.addEventListener('input', () => onChange(read()));
      row.querySelector('[data-product]').addEventListener('change', (e) => {
        const p = byId[e.target.value];
        if (withCost && p && !row.querySelector('[data-cost]').value) row.querySelector('[data-cost]').value = (p.price * 0.62).toFixed(2);
        onChange(read());
      });
      lines.appendChild(row);
    };
    const read = () => [...lines.querySelectorAll('.line')].map((r) => ({
      productId: numOrNull(r.querySelector('[data-product]').value),
      quantity: numOrNull(r.querySelector('[data-qty]').value),
      unitCost: withCost ? numOrNull(r.querySelector('[data-cost]').value) : undefined,
      product: byId[r.querySelector('[data-product]').value],
    })).filter((l) => l.productId);
    container.querySelector('[data-add-line]').onclick = add;
    add();
    return read;
  }

  async function newOrder() {
    const [customers, products] = await Promise.all([lookups.customers(), lookups.products()]);
    drawer.open('New order', `
      <form id="order-form" novalidate>
        ${field('customerId', 'Customer', select('customerId', [{ value: '', label: 'Choose a customer…' }, ...customers.map((c) => ({ value: c.id, label: `${c.fullName} (${c.email})` }))], ''))}
        ${field('addressId', 'Ship to', select('addressId', [{ value: '', label: 'Choose a customer first' }], ''))}
        <div class="drawer-section" data-field="items"><h3>Items</h3><div class="lines"></div>
          <button type="button" class="btn btn-sm" data-add-line>${icon.plus}Add another product</button></div>
        <div class="total-row"><span>Order total</span><strong data-total>${money(0)}</strong></div>
        ${field('note', 'Note (optional)', textarea('note', '', 'maxlength="500" rows="2"'))}
        <div class="drawer-foot"><button type="button" class="btn" data-close-form>Discard</button><button type="submit" class="btn btn-primary">Create order</button></div>
      </form>`, (body) => {
      const form = body.querySelector('form');
      const totalEl = body.querySelector('[data-total]');
      const read = linesEditor(form, products, false, (lines) => {
        totalEl.textContent = money(lines.reduce((s, l) => s + (l.product ? l.product.price * (l.quantity || 0) : 0), 0));
      });
      form.querySelector('[data-close-form]').onclick = drawer.close;
      form.querySelector('#f-customerId').addEventListener('change', async (e) => {
        const sel = form.querySelector('#f-addressId');
        if (!e.target.value) { sel.innerHTML = '<option value="">Choose a customer first</option>'; return; }
        const addresses = await get(`/api/users/${e.target.value}/addresses`);
        sel.innerHTML = addresses.length
          ? addresses.map((a) => `<option value="${a.id}">${esc(a.title)}: ${esc(a.addressLine)}, ${esc(a.city)}</option>`).join('')
          : '<option value="">No saved address, order ships without one</option>';
      });
      onSubmit(form, async (v) => {
        const items = read().map((l) => ({ productId: l.productId, quantity: l.quantity }));
        const created = await api('POST', '/api/orders', { customerId: numOrNull(v.customerId), addressId: numOrNull(v.addressId), note: orNull(v.note), items });
        drawer.close();
        toast(`${created.orderNumber} created for ${money(created.totalAmount)}`);
        location.hash = '#/orders';
        if (current === 'orders') route();
      });
    });
  }

  // ---------- Products ----------

  const productQuery = { search: '', categoryId: '', sort: 'created_desc', page: 0 };

  async function renderProducts() {
    const categories = await lookups.categories();
    view.innerHTML = pageHead('Products', 'Your catalogue with live prices and stock.',
      `<button class="btn" data-export>Export CSV</button><button class="btn btn-primary" data-new>${icon.plus}New product</button>`) + `
      <div class="toolbar">
        <label class="search">${icon.search}<input type="search" placeholder="Search by name or SKU" aria-label="Search products" value="${esc(productQuery.search)}" data-search></label>
        ${select('categoryFilter', [{ value: '', label: 'All categories' }, ...categories.map((c) => ({ value: c.id, label: c.parentId ? `  ${c.name}` : c.name }))], productQuery.categoryId, 'aria-label="Filter by category" data-category')}
        ${select('productSort', [{ value: 'created_desc', label: 'Newest first' }, { value: 'name_asc', label: 'Name A–Z' }, { value: 'price_asc', label: 'Price: low to high' }, { value: 'price_desc', label: 'Price: high to low' }], productQuery.sort, 'aria-label="Sort products" data-sort')}
      </div><div id="list">${loading()}</div>`;
    view.querySelector('[data-new]').onclick = () => editProduct(null, categories);
    view.querySelector('[data-export]').onclick = () => download('/api/products/export.csv', 'products.csv');
    const load = async () => {
      const qs = new URLSearchParams({ page: productQuery.page, size: 12, sort: productQuery.sort });
      if (productQuery.search) qs.set('search', productQuery.search);
      if (productQuery.categoryId) qs.set('categoryId', productQuery.categoryId);
      const page = await get('/api/products?' + qs);
      const list = view.querySelector('#list');
      list.innerHTML = table(
        [{ label: 'Product' }, { label: 'Category' }, { label: 'Price', cls: 'num' }, { label: 'In stock' }],
        page.content.map((p) => `<tr class="clickable" data-id="${p.id}">
          <td><div class="person">${thumb(p)}<span><div class="strong">${esc(p.name)}</div><div class="sku">${esc(p.sku)}</div></span></div></td>
          <td class="muted">${esc(p.categoryName || 'Uncategorised')}</td>
          <td class="num strong">${money(p.price)}</td>
          <td>${gauge(p.stockQuantity, p.lowStockThreshold)}</td></tr>`),
        { emptyTitle: 'No products match', emptyText: 'Change the search or add a new product.' });
      const bar = pager(page, (n) => { productQuery.page = n; load(); });
      if (bar) list.appendChild(bar);
      bindRows(list, (id) => editProduct(id, categories));
    };
    view.querySelector('[data-search]').addEventListener('input', debounce((e) => { productQuery.search = e.target.value.trim(); productQuery.page = 0; load(); }));
    view.querySelector('[data-category]').addEventListener('change', (e) => { productQuery.categoryId = e.target.value; productQuery.page = 0; load(); });
    view.querySelector('[data-sort]').addEventListener('change', (e) => { productQuery.sort = e.target.value; productQuery.page = 0; load(); });
    await load();
  }

  async function editProduct(id, categories) {
    const [p, prices] = id ? await Promise.all([get(`/api/products/${id}`), get(`/api/products/${id}/prices`)]) : [{}, []];
    categories = categories || await lookups.categories();
    drawer.open(id ? p.name : 'New product', `
      <form novalidate>
        ${field('name', 'Name', input('name', p.name, 'maxlength="150" required'))}
        <div class="row">
          ${field('sku', 'SKU', input('sku', p.sku, 'maxlength="40" required'), 'Letters, digits and dashes')}
          ${field('categoryId', 'Category', select('categoryId', [{ value: '', label: 'Uncategorised' }, ...categories.map((c) => ({ value: c.id, label: c.name }))], p.categoryId))}
        </div>
        <div class="row">
          ${field('price', 'Price (EUR)', input('price', p.price, 'type="number" min="0" step="0.01" required'))}
          ${field('lowStockThreshold', 'Reorder level', input('lowStockThreshold', p.lowStockThreshold ?? 5, 'type="number" min="0"'), 'Flag as low at or below this')}
        </div>
        ${field('description', 'Description', textarea('description', p.description, 'maxlength="1000" rows="3"'))}
        ${id ? '' : '<p class="muted small">New products start with zero stock. Record a purchase to add stock.</p>'}
        <div class="drawer-foot">${id ? `<button type="button" class="btn btn-danger" data-delete>${icon.trash}Delete</button>` : ''}<span style="flex:1"></span><button type="submit" class="btn btn-primary">${id ? 'Save changes' : 'Create product'}</button></div>
        <div data-confirm></div>
      </form>
      ${id ? `<div class="drawer-section"><h3>Photo</h3>
        <div class="photo">
          <div class="photo-pic">${productImage(p)}</div>
          <div class="photo-actions">
            <p class="muted small" style="margin:0 0 10px">${p.imageUrl ? 'Shown in the shop and the back office.' : 'No photo yet. The shop shows a drawing until you upload one.'} JPG, PNG or WebP, up to 3 MB.</p>
            <label class="btn btn-sm">${icon.plus}${p.imageUrl ? 'Replace photo' : 'Upload photo'}<input type="file" accept="image/jpeg,image/png,image/webp" data-photo hidden></label>
            ${p.imageUrl ? `<button type="button" class="btn btn-sm btn-danger" data-remove-photo>Remove</button>` : ''}
          </div>
        </div></div>
      <div class="drawer-section"><h3>Stock</h3>${gauge(p.stockQuantity, p.lowStockThreshold)}</div>
      <div class="drawer-section"><h3>Price history</h3>
        ${table([{ label: 'From' }, { label: 'Price', cls: 'num' }], prices.map((h, i) => `<tr><td class="muted">${dateTime(h.validFrom)}${i === 0 ? ' · current' : ''}</td><td class="num strong">${money(h.price)}</td></tr>`))}
      </div>` : ''}`, (body) => {
      const form = body.querySelector('form');
      onSubmit(form, async (v) => {
        const payload = { name: v.name, sku: v.sku, description: orNull(v.description), categoryId: numOrNull(v.categoryId), price: numOrNull(v.price), lowStockThreshold: numOrNull(v.lowStockThreshold) };
        const saved = await api(id ? 'PUT' : 'POST', id ? `/api/products/${id}` : '/api/products', payload);
        drawer.close(); toast(id ? `${saved.name} saved` : `${saved.name} created`); route();
      });
      body.querySelector('[data-photo]')?.addEventListener('change', async (e) => {
        const file = e.target.files[0];
        if (!file) return;
        const data = new FormData();
        data.append('file', file);
        try { await api('POST', `/api/products/${id}/image`, data, true); toast('Photo uploaded'); editProduct(id, categories); route(); }
        catch (err) { toast(err.message, 'error'); }
      });
      body.querySelector('[data-remove-photo]')?.addEventListener('click', async () => {
        try { await api('DELETE', `/api/products/${id}/image`); toast('Photo removed'); editProduct(id, categories); route(); }
        catch (err) { toast(err.message, 'error'); }
      });
      body.querySelector('[data-delete]')?.addEventListener('click', () => confirmInline(body.querySelector('[data-confirm]'),
        `Delete ${p.name}? It disappears from the catalogue, but past orders keep it.`, 'Delete product',
        async () => { await api('DELETE', `/api/products/${id}`); drawer.close(); toast(`${p.name} deleted`); route(); }));
    });
  }

  // ---------- Stock ----------

  let stockTab = 'levels';

  async function renderStock() {
    view.innerHTML = pageHead('Stock', 'Quantities on hand and every change behind them.',
      `<button class="btn" data-adjust>Adjust stock</button><a class="btn btn-primary" href="#/purchases/new">${icon.plus}Record a purchase</a>`) + `
      <div class="toolbar"><div class="segmented" role="group" aria-label="View">
        <button data-tab="levels" class="${stockTab === 'levels' ? 'on' : ''}">Levels</button>
        <button data-tab="movements" class="${stockTab === 'movements' ? 'on' : ''}">History</button>
      </div></div><div id="list">${loading()}</div>`;
    view.querySelectorAll('[data-tab]').forEach((b) => b.addEventListener('click', () => { stockTab = b.dataset.tab; renderStock(); }));
    view.querySelector('[data-adjust]').onclick = () => adjustStock();
    const list = view.querySelector('#list');
    if (stockTab === 'levels') {
      const stock = await get('/api/stock');
      const total = stock.reduce((s, x) => s + Number(x.stockValue), 0);
      list.innerHTML = table(
        [{ label: 'Product' }, { label: 'On hand' }, { label: 'Reorder at', cls: 'num' }, { label: 'Unit price', cls: 'num' }, { label: 'Value', cls: 'num' }, { label: '' }],
        stock.map((s) => `<tr>
          <td><div class="strong">${esc(s.productName)}</div><div class="sku">${esc(s.sku)} · ${esc(s.categoryName || 'Uncategorised')}</div></td>
          <td>${gauge(s.quantity, s.lowStockThreshold)}</td>
          <td class="num muted">${s.lowStockThreshold}</td>
          <td class="num">${money(s.unitPrice)}</td>
          <td class="num strong">${money(s.stockValue)}</td>
          <td class="cell-actions"><button class="btn btn-sm" data-adjust-id="${s.productId}">Adjust</button></td></tr>`),
        { emptyTitle: 'No products yet', emptyText: 'Add products to start tracking stock.' })
        + (stock.length ? `<div class="total-row" style="border-top-width:2px"><span>Total stock value at selling price</span><strong>${money(total)}</strong></div>` : '');
      list.querySelectorAll('[data-adjust-id]').forEach((b) => b.addEventListener('click', () => adjustStock(b.dataset.adjustId)));
    } else {
      const moves = await get('/api/stock/movements');
      list.innerHTML = table(
        [{ label: 'When' }, { label: 'Product' }, { label: 'Reason' }, { label: 'Change', cls: 'num' }, { label: 'After', cls: 'num' }, { label: 'Reference' }],
        moves.map((m) => `<tr>
          <td class="muted">${dateTime(m.createdAt)}</td>
          <td class="strong">${esc(m.productName)}</td>
          <td>${movementStamp(m.type)}</td>
          <td class="num strong" style="color:${m.quantityChange > 0 ? 'var(--go)' : 'var(--ink)'}">${m.quantityChange > 0 ? '+' : ''}${m.quantityChange}</td>
          <td class="num">${m.quantityAfter}</td>
          <td class="muted small">${esc(m.reference || '')}</td></tr>`),
        { emptyTitle: 'No stock changes yet', emptyText: 'Purchases, orders and adjustments are logged here.' });
    }
  }

  async function adjustStock(productId) {
    const products = await lookups.products();
    drawer.open('Adjust stock', `
      <p class="muted" style="margin-top:0">Use this for stock counts, damaged goods or losses. Purchases and orders update stock on their own.</p>
      <form novalidate>
        ${field('productId', 'Product', select('productId', [{ value: '', label: 'Choose a product…' }, ...products.map((p) => ({ value: p.id, label: `${p.name} (${p.stockQuantity} in stock)` }))], productId))}
        ${field('quantityChange', 'Change', input('quantityChange', '', 'type="number" step="1" placeholder="e.g. -2 or 10"'), 'Negative removes stock, positive adds it')}
        ${field('reason', 'Reason', input('reason', '', 'maxlength="120" placeholder="e.g. Damaged in transit"'))}
        <div class="drawer-foot"><button type="submit" class="btn btn-primary">Save adjustment</button></div>
      </form>`, (body) => {
      onSubmit(body.querySelector('form'), async (v) => {
        const m = await api('POST', '/api/stock/adjustments', { productId: numOrNull(v.productId), quantityChange: numOrNull(v.quantityChange), reason: v.reason });
        drawer.close(); toast(`${m.productName}: ${m.quantityChange > 0 ? '+' : ''}${m.quantityChange}, now ${m.quantityAfter} in stock`); route();
      });
    });
  }

  // ---------- Purchases ----------

  async function renderPurchases() {
    view.innerHTML = pageHead('Purchases', 'Goods received from suppliers. Each purchase adds to stock.',
      `<a class="btn btn-primary" href="#/purchases/new">${icon.plus}Record a purchase</a>`) + `<div id="list">${loading()}</div>`;
    const purchases = await get('/api/purchases');
    const list = view.querySelector('#list');
    list.innerHTML = table(
      [{ label: 'Date' }, { label: 'Supplier' }, { label: 'Invoice' }, { label: 'Units', cls: 'num' }, { label: 'Total cost', cls: 'num' }],
      purchases.map((p) => `<tr class="clickable" data-id="${p.id}">
        <td class="muted">${date(p.purchaseDate)}</td>
        <td class="strong">${esc(p.supplierName)}</td>
        <td class="muted">${esc(p.invoiceNumber || '—')}</td>
        <td class="num">${p.itemCount}</td>
        <td class="num strong">${money(p.totalAmount)}</td></tr>`),
      { emptyTitle: 'No purchases yet', emptyText: 'Record your first delivery to fill the shelves.' });
    bindRows(list, async (id) => {
      const p = await get(`/api/purchases/${id}`);
      drawer.open(p.supplierName, `
        <dl class="facts"><dt>Date</dt><dd>${date(p.purchaseDate)}</dd><dt>Invoice</dt><dd>${esc(p.invoiceNumber || '—')}</dd>${p.note ? `<dt>Note</dt><dd>${esc(p.note)}</dd>` : ''}</dl>
        <div class="drawer-section"><h3>Items</h3>
        ${table([{ label: 'Product' }, { label: 'Qty', cls: 'num' }, { label: 'Unit cost', cls: 'num' }, { label: 'Total', cls: 'num' }],
          p.items.map((i) => `<tr><td>${esc(i.productName)}<div class="sku">${esc(i.sku)}</div></td><td class="num">${i.quantity}</td><td class="num">${money(i.unitCost)}</td><td class="num strong">${money(i.lineTotal)}</td></tr>`))}
        <div class="total-row"><span>Total cost</span><strong>${money(p.totalAmount)}</strong></div></div>`);
    });
  }

  async function newPurchase() {
    const products = await lookups.products();
    drawer.open('Record a purchase', `
      <form novalidate>
        ${field('supplierName', 'Supplier', input('supplierName', '', 'maxlength="120"'))}
        <div class="row">
          ${field('invoiceNumber', 'Invoice number', input('invoiceNumber', '', 'maxlength="40"'))}
          ${field('purchaseDate', 'Date received', input('purchaseDate', today(), `type="date" max="${today()}"`))}
        </div>
        <div class="drawer-section" data-field="items"><h3>Items received</h3><div class="lines"></div>
          <button type="button" class="btn btn-sm" data-add-line>${icon.plus}Add another product</button></div>
        <div class="total-row"><span>Total cost</span><strong data-total>${money(0)}</strong></div>
        ${field('note', 'Note (optional)', textarea('note', '', 'maxlength="500" rows="2"'))}
        <div class="drawer-foot"><button type="submit" class="btn btn-primary">Save purchase</button></div>
      </form>`, (body) => {
      const form = body.querySelector('form');
      const totalEl = body.querySelector('[data-total]');
      const read = linesEditor(form, products, true, (lines) => {
        totalEl.textContent = money(lines.reduce((s, l) => s + (l.unitCost || 0) * (l.quantity || 0), 0));
      });
      onSubmit(form, async (v) => {
        const items = read().map((l) => ({ productId: l.productId, quantity: l.quantity, unitCost: l.unitCost }));
        const saved = await api('POST', '/api/purchases', { supplierName: v.supplierName, invoiceNumber: orNull(v.invoiceNumber), purchaseDate: orNull(v.purchaseDate), note: orNull(v.note), items });
        drawer.close(); toast(`Purchase saved: ${saved.itemCount} units added to stock`);
        location.hash = '#/purchases';
        if (current === 'purchases') route();
      });
    });
  }

  // ---------- Categories ----------

  async function renderCategories() {
    view.innerHTML = pageHead('Categories', 'Group products into a tree, for example Electronics → Smartphones.',
      `<button class="btn btn-primary" data-new>${icon.plus}New category</button>`) + `<div id="list">${loading()}</div>`;
    const cats = await lookups.categories();
    const children = (pid) => cats.filter((c) => (c.parentId ?? null) === pid);
    const node = (c) => `<li>
      <div class="tree-node">
        <div class="grow"><div class="name">${esc(c.name)}</div>${c.description ? `<div class="muted small">${esc(c.description)}</div>` : ''}</div>
        <span class="count" title="Products in this category">${c.productCount} product${c.productCount === 1 ? '' : 's'}</span>
        <div class="actions">
          <button class="icon-btn" data-sub="${c.id}" aria-label="Add a sub-category to ${esc(c.name)}" title="Add sub-category">${icon.sub}</button>
          <button class="icon-btn" data-edit="${c.id}" aria-label="Edit ${esc(c.name)}" title="Edit">${icon.edit}</button>
        </div>
      </div>
      ${children(c.id).length ? `<ul>${children(c.id).map(node).join('')}</ul>` : ''}</li>`;
    const list = view.querySelector('#list');
    list.innerHTML = cats.length ? `<div class="ledger"><ul class="tree">${children(null).map(node).join('')}</ul></div>` : `<div class="ledger">${empty('No categories yet', 'Create one to start organising products.')}</div>`;
    view.querySelector('[data-new]').onclick = () => editCategory(null, cats);
    list.querySelectorAll('[data-edit]').forEach((b) => b.onclick = () => editCategory(Number(b.dataset.edit), cats));
    list.querySelectorAll('[data-sub]').forEach((b) => b.onclick = () => editCategory(null, cats, Number(b.dataset.sub)));
  }

  function editCategory(id, cats, parentId = null) {
    const c = id ? cats.find((x) => x.id === id) : { parentId };
    // A category cannot be moved under itself or one of its own children
    const blocked = new Set(id ? [id] : []);
    let grew = true;
    while (grew) { grew = false; cats.forEach((x) => { if (blocked.has(x.parentId) && !blocked.has(x.id)) { blocked.add(x.id); grew = true; } }); }
    drawer.open(id ? `Edit ${c.name}` : 'New category', `
      <form novalidate>
        ${field('name', 'Name', input('name', c.name, 'maxlength="100"'))}
        ${field('parentId', 'Parent category', select('parentId', [{ value: '', label: 'None (top level)' }, ...cats.filter((x) => !blocked.has(x.id)).map((x) => ({ value: x.id, label: x.name }))], c.parentId))}
        ${field('description', 'Description', textarea('description', c.description, 'maxlength="500" rows="3"'))}
        <div class="drawer-foot">${id ? `<button type="button" class="btn btn-danger" data-delete>${icon.trash}Delete</button>` : ''}<span style="flex:1"></span><button type="submit" class="btn btn-primary">${id ? 'Save changes' : 'Create category'}</button></div>
        <div data-confirm></div>
      </form>`, (body) => {
      onSubmit(body.querySelector('form'), async (v) => {
        const saved = await api(id ? 'PUT' : 'POST', id ? `/api/categories/${id}` : '/api/categories', { name: v.name, description: orNull(v.description), parentId: numOrNull(v.parentId) });
        drawer.close(); toast(id ? `${saved.name} saved` : `${saved.name} created`); route();
      });
      body.querySelector('[data-delete]')?.addEventListener('click', () => confirmInline(body.querySelector('[data-confirm]'),
        `Delete ${c.name}? Categories with products or sub-categories cannot be deleted.`, 'Delete category',
        async () => { await api('DELETE', `/api/categories/${id}`); drawer.close(); toast(`${c.name} deleted`); route(); }));
    });
  }

  // ---------- Customers ----------

  async function renderCustomers() {
    view.innerHTML = pageHead('Customers', 'People who buy from you and where to deliver.',
      `<button class="btn btn-primary" data-new>${icon.plus}New customer</button>`) + `<div id="list">${loading()}</div>`;
    view.querySelector('[data-new]').onclick = () => editCustomer(null);
    const users = await get('/api/users');
    const list = view.querySelector('#list');
    list.innerHTML = table(
      [{ label: 'Name' }, { label: 'Email' }, { label: 'Phone' }, { label: 'Role' }, { label: 'Joined' }],
      users.map((u) => `<tr class="clickable" data-id="${u.id}">
        <td><div class="person">${avatar(u.fullName)}<span class="strong">${esc(u.fullName)}</span></div></td><td>${esc(u.email)}</td><td class="muted">${esc(u.phone || '—')}</td>
        <td>${u.role === 'ADMIN' ? '<span class="stamp adjust">Admin</span>' : '<span class="muted">Customer</span>'}</td>
        <td class="muted">${date(u.createdAt)}</td></tr>`),
      { emptyTitle: 'No customers yet', emptyText: 'Add a customer to take their first order.' });
    bindRows(list, (id) => editCustomer(id));
  }

  async function editCustomer(id) {
    const [u, addresses] = id ? await Promise.all([get(`/api/users/${id}`), get(`/api/users/${id}/addresses`)]) : [{ role: 'CUSTOMER' }, []];
    drawer.open(id ? u.fullName : 'New customer', `
      <form novalidate data-user>
        <div class="row">${field('firstName', 'First name', input('firstName', u.firstName, 'maxlength="60"'))}${field('lastName', 'Last name', input('lastName', u.lastName, 'maxlength="60"'))}</div>
        ${field('email', 'Email', input('email', u.email, 'type="email" maxlength="120"'))}
        <div class="row">
          ${field('phone', 'Phone', input('phone', u.phone, 'type="tel" placeholder="+48 501 234 567"'))}
          ${field('role', 'Role', select('role', [{ value: 'CUSTOMER', label: 'Customer' }, { value: 'ADMIN', label: 'Admin' }], u.role))}
        </div>
        ${id ? '' : field('password', 'Password', input('password', '', 'type="password" autocomplete="new-password"'), 'At least 8 characters. Stored as a BCrypt hash.')}
        <div class="drawer-foot">${id ? `<button type="button" class="btn btn-danger" data-delete>${icon.trash}Delete</button>` : ''}<span style="flex:1"></span><button type="submit" class="btn btn-primary">${id ? 'Save changes' : 'Create customer'}</button></div>
        <div data-confirm></div>
      </form>
      ${id ? `<div class="drawer-section"><h3>Addresses</h3>
        ${addresses.length ? `<ul class="tape-list">${addresses.map((a) => `<li><span><span class="strong">${esc(a.title)}</span><br><span class="muted small">${esc(a.addressLine)}, ${esc(a.postalCode || '')} ${esc(a.city)}, ${esc(a.country)}</span></span><button class="icon-btn" data-del-address="${a.id}" aria-label="Remove ${esc(a.title)} address">${icon.trash}</button></li>`).join('')}</ul>` : '<p class="muted">No addresses saved.</p>'}
        <form novalidate data-address style="margin-top:14px">
          <div class="row">${field('title', 'Label', input('title', '', 'placeholder="Home, Office…" maxlength="50"'))}${field('country', 'Country', input('country', 'Poland', 'maxlength="60"'))}</div>
          ${field('addressLine', 'Street and number', input('addressLine', '', 'maxlength="255"'))}
          <div class="row">${field('city', 'City', input('city', '', 'maxlength="80"'))}${field('postalCode', 'Postal code', input('postalCode', '', 'maxlength="15"'))}</div>
          <div class="drawer-foot"><button type="submit" class="btn">${icon.plus}Add address</button></div>
        </form></div>` : ''}`, (body) => {
      onSubmit(body.querySelector('[data-user]'), async (v) => {
        const payload = { firstName: v.firstName, lastName: v.lastName, email: v.email, phone: orNull(v.phone), role: v.role };
        if (!id) payload.password = v.password;
        const saved = await api(id ? 'PUT' : 'POST', id ? `/api/users/${id}` : '/api/users', payload);
        toast(id ? `${saved.fullName} saved` : `${saved.fullName} added`);
        if (id) { route(); } else { route(); editCustomer(saved.id); }
      });
      const addrForm = body.querySelector('[data-address]');
      if (addrForm) {
        onSubmit(addrForm, async (v) => {
          await api('POST', `/api/users/${id}/addresses`, { title: v.title, addressLine: v.addressLine, city: v.city, postalCode: orNull(v.postalCode), country: v.country, district: null });
          toast('Address added'); editCustomer(id);
        });
      }
      body.querySelectorAll('[data-del-address]').forEach((b) => b.onclick = async () => {
        try { await api('DELETE', `/api/users/${id}/addresses/${b.dataset.delAddress}`); toast('Address removed'); editCustomer(id); } catch (e) { toast(e.message, 'error'); }
      });
      body.querySelector('[data-delete]')?.addEventListener('click', () => confirmInline(body.querySelector('[data-confirm]'),
        `Delete ${u.fullName}? Their past orders stay in the records.`, 'Delete customer',
        async () => { await api('DELETE', `/api/users/${id}`); drawer.close(); toast(`${u.fullName} deleted`); route(); }));
    });
  }

  // ---------- Reports ----------

  const reportRange = { preset: '90' };

  function rangeOf(preset) {
    const to = new Date();
    const from = new Date(to);
    if (preset === 'year') { from.setMonth(0, 1); } else { from.setDate(to.getDate() - Number(preset) + 1); }
    const iso = (d) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
    return { from: iso(from), to: iso(to) };
  }

  function barList(slices, valueFn, labelFn) {
    const max = Math.max(...slices.map(valueFn), 1);
    return `<ul class="bars">${slices.map((s) => `<li>
      <div class="bar-label"><span>${esc(s.label)}</span><span class="strong">${labelFn(s)}</span></div>
      <div class="bar-track"><span style="--w:${(valueFn(s) / max) * 100}%"></span></div></li>`).join('')}</ul>`;
  }

  async function renderReports() {
    const presets = [['30', 'Last 30 days'], ['90', 'Last 90 days'], ['365', 'Last 12 months'], ['year', 'This year']];
    const { from, to } = rangeOf(reportRange.preset);
    view.innerHTML = pageHead('Reports', `Sales from ${date(from)} to ${date(to)}. Cancelled orders are not counted.`,
      `<button class="btn" data-export>Download CSV</button>`) + `
      <div class="toolbar"><div class="segmented" role="group" aria-label="Period">
        ${presets.map(([v, l]) => `<button data-preset="${v}" class="${v === reportRange.preset ? 'on' : ''}">${l}</button>`).join('')}
      </div></div><div id="report">${loading()}</div>`;
    view.querySelectorAll('[data-preset]').forEach((b) => b.onclick = () => { reportRange.preset = b.dataset.preset; renderReports(); });
    view.querySelector('[data-export]').onclick = () => download(`/api/reports/sales.csv?from=${from}&to=${to}`, 'sales.csv');
    const r = await get(`/api/reports/sales?from=${from}&to=${to}`);
    const kpi = (label, value) => `<div class="kpi"><div class="label">${label}</div><div class="value">${value}</div></div>`;
    const months = r.byMonth.map((m) => ({ ...m, label: new Date(m.label + '-01').toLocaleDateString('en-GB', { month: 'short', year: '2-digit' }) }));
    view.querySelector('#report').innerHTML = `
      <section class="kpis" aria-label="Report totals">
        ${kpi('Revenue', moneyShort(r.revenue))}${kpi('Orders', r.orders)}${kpi('Average order', money(r.averageOrderValue))}
        ${kpi('Units sold', r.unitsSold)}${kpi('Cancelled', r.cancelledOrders)}
      </section>
      <div class="board">
        <div class="stack">
          <section class="panel"><div class="panel-head"><h2>Revenue by month</h2></div>
            <div class="panel-body">${r.orders ? salesChart(months.map((m) => ({ date: m.label, total: m.revenue, orders: m.units, label: m.label })), true) : '<p class="muted">No sales in this period.</p>'}</div></section>
          <section class="panel"><div class="panel-head"><h2>Top customers</h2></div>
            ${table([{ label: 'Customer' }, { label: 'Orders', cls: 'num' }, { label: 'Revenue', cls: 'num' }],
              r.topCustomers.map((c) => `<tr><td><div class="person">${avatar(c.name)}<span><span class="strong">${esc(c.name)}</span><div class="muted small">${esc(c.email)}</div></span></div></td><td class="num">${c.orders}</td><td class="num strong">${money(c.revenue)}</td></tr>`),
              { emptyTitle: 'No customers in this period', emptyText: '' })}</section>
        </div>
        <div class="stack">
          <section class="panel"><div class="panel-head"><h2>Revenue by category</h2></div>
            <div class="panel-body">${r.byCategory.length ? barList(r.byCategory, (s) => Number(s.revenue), (s) => money(s.revenue)) : '<p class="muted">No sales in this period.</p>'}</div></section>
          <section class="panel"><div class="panel-head"><h2>Units by category</h2></div>
            <div class="panel-body">${r.byCategory.length ? barList([...r.byCategory].sort((a, b) => b.units - a.units), (s) => s.units, (s) => `${s.units} units`) : '<p class="muted">No sales in this period.</p>'}</div></section>
        </div>
      </div>`;
    view.classList.remove('reveal'); void view.offsetWidth; view.classList.add('reveal');
  }

  // ---------- Sign in ----------

  const loginEl = document.getElementById('login');
  const shellEl = document.querySelector('.shell');

  function showLogin(message) {
    session.user = null;
    shellEl.hidden = true;
    drawerEl.hidden = true; backdrop.hidden = true;
    loginEl.hidden = false;
    loginEl.innerHTML = `
      <div class="login-card">
        <div class="login-brand"><svg viewBox="0 0 32 32" aria-hidden="true"><path d="M6 11l10-5 10 5v11l-10 5-10-5z"/><path d="M6 11l10 5 10-5M16 16v11"/></svg>Stockroom</div>
        <h1>Sign in to the back office</h1>
        <p class="muted">${esc(message || 'Manage products, stock, purchases and orders.')}</p>
        <form novalidate>
          ${field('email', 'Email', input('email', '', 'type="email" autocomplete="username"'))}
          ${field('password', 'Password', input('password', '', 'type="password" autocomplete="current-password"'))}
          <button type="submit" class="btn btn-primary" style="width:100%">Sign in</button>
        </form>
        <div class="login-hint">Demo account: <strong>admin@ecommerce.local</strong> / <strong>Admin123!</strong></div>
        <a class="login-shop" href="/shop/">Looking for the shop? Go to the storefront</a>
      </div>
      <div class="login-art" aria-hidden="true">${['Barista One Espresso Machine', 'AeroBook 14 Laptop', 'Pulse ANC Headphones', 'Nova X1 Smartphone', 'Trail Runner Backpack', 'Boom Mini Speaker'].map((n, i) => `<span>${window.StockroomArt.art({ name: n, categoryName: ['Coffee', 'Laptops', 'Audio', 'Smartphones', 'Sports', 'Audio'][i] }, { label: false })}</span>`).join('')}</div>`;
    const form = loginEl.querySelector('form');
    onSubmit(form, async (v) => {
      const auth = await api('POST', '/api/auth/login', { email: v.email, password: v.password });
      if (auth.user.role !== 'ADMIN') {
        throw new ApiError('This account is a customer account. Use the shop instead, or sign in as an admin.', 403);
      }
      session.token = auth.token;
      enterApp(auth.user);
    });
    form.querySelector('input').focus();
  }

  function enterApp(user) {
    session.user = user;
    loginEl.hidden = true;
    loginEl.innerHTML = '';
    shellEl.hidden = false;
    document.getElementById('me').innerHTML = `${avatar(user.fullName)}<span><strong>${esc(user.fullName)}</strong><small>${esc(user.email)}</small></span>`;
    current = '';
    route();
  }

  document.getElementById('signout').addEventListener('click', () => {
    session.token = null;
    toast('Signed out');
    showLogin();
  });

  // ---------- Router ----------

  const routes = {
    dashboard: renderDashboard,
    orders: renderOrders,
    products: renderProducts,
    stock: renderStock,
    purchases: renderPurchases,
    categories: renderCategories,
    customers: renderCustomers,
    reports: renderReports,
  };
  let current = '';

  async function route() {
    // Navigating away always closes an open side panel
    if (!drawerEl.hidden) { drawerEl.hidden = true; backdrop.hidden = true; }
    const [page = 'dashboard', action] = location.hash.replace(/^#\/?/, '').split('/');
    const render = routes[page] || renderDashboard;
    const name = routes[page] ? page : 'dashboard';
    document.querySelectorAll('.rail nav a').forEach((a) => a.classList.toggle('active', a.dataset.route === name));
    const changed = name !== current;
    current = name;
    try {
      await render();
      if (changed) view.focus({ preventScroll: true });
      if (action === 'new') {
        history.replaceState(null, '', `#/${name}`);
        if (name === 'orders') newOrder();
        if (name === 'purchases') newPurchase();
      }
    } catch (err) {
      console.error(err);
      view.innerHTML = pageHead('Could not load this page', '') +
        `<div class="ledger">${empty(err.message || 'The server did not respond.', ' Check that the application and PostgreSQL are running, then reload.')}</div>`;
    }
  }

  window.addEventListener('hashchange', () => { if (session.user) route(); });

  (async () => {
    if (!session.token) { showLogin(); return; }
    try {
      const user = await get('/api/auth/me');
      if (user.role !== 'ADMIN') { session.token = null; showLogin(); return; }
      enterApp(user);
    } catch {
      if (!session.user) showLogin();
    }
  })();
})();
