/* Stockroom back office: a dependency-free single page app on top of the REST API.
   What each person sees is driven by the permissions the server returns at sign-in. */
(() => {
  'use strict';

  const $ = (sel, root = document) => root.querySelector(sel);
  const $$ = (sel, root = document) => [...root.querySelectorAll(sel)];
  const view = $('#view');
  const drawerEl = $('#drawer');
  const backdrop = $('#backdrop');

  // ---------- Formatting ----------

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
  const ago = (v) => {
    if (!v) return 'never';
    const mins = Math.round((Date.now() - new Date(v).getTime()) / 60000);
    if (mins < 1) return 'just now';
    if (mins < 60) return `${mins} min ago`;
    const h = Math.round(mins / 60);
    if (h < 24) return `${h} h ago`;
    const d = Math.round(h / 24);
    return d < 30 ? `${d} day${d === 1 ? '' : 's'} ago` : date(v);
  };
  const today = () => new Date().toISOString().slice(0, 10);
  const debounce = (fn, ms = 250) => { let t; return (...a) => { clearTimeout(t); t = setTimeout(() => fn(...a), ms); }; };
  const plural = (n, word) => `${n} ${word}${n === 1 ? '' : 's'}`;

  const I = {
    plus: '<svg viewBox="0 0 24 24"><path d="M12 5v14M5 12h14"/></svg>',
    search: '<svg viewBox="0 0 24 24"><circle cx="11" cy="11" r="7"/><path d="M20 20l-3.5-3.5"/></svg>',
    edit: '<svg viewBox="0 0 24 24"><path d="M4 20h4L19 9l-4-4L4 16z"/></svg>',
    trash: '<svg viewBox="0 0 24 24"><path d="M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3"/></svg>',
    x: '<svg viewBox="0 0 24 24"><path d="M6 6l12 12M18 6L6 18"/></svg>',
    check: '<svg viewBox="0 0 24 24"><path d="M5 12l5 5L20 7"/></svg>',
    alert: '<svg viewBox="0 0 24 24"><path d="M12 8v5M12 17h.01M10.3 3.9L2 18a2 2 0 0 0 1.7 3h16.6a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0z"/></svg>',
    clock: '<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/></svg>',
    info: '<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="9"/><path d="M12 11v6M12 7.5h.01"/></svg>',
    sub: '<svg viewBox="0 0 24 24"><path d="M6 4v9a3 3 0 0 0 3 3h9M14 12l4 4-4 4"/></svg>',
    arrow: '<svg viewBox="0 0 24 24"><path d="M5 12h14M13 6l6 6-6 6"/></svg>',
    key: '<svg viewBox="0 0 24 24"><circle cx="8" cy="15" r="4"/><path d="M11 12l9-9M17 6l3 3M14 9l2 2"/></svg>',
    shield: '<svg viewBox="0 0 24 24"><path d="M12 3l8 3v6c0 4.5-3.4 8.3-8 9-4.6-.7-8-4.5-8-9V6z"/><path d="M9 12l2 2 4-4"/></svg>',
    login: '<svg viewBox="0 0 24 24"><path d="M14 4h4a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-4M10 16l4-4-4-4M14 12H4"/></svg>',
    // Navigation
    dashboard: '<svg viewBox="0 0 24 24"><path d="M4 13h6V4H4zm10 7h6v-9h-6zM4 20h6v-4H4zm10-11h6V4h-6z"/></svg>',
    orders: '<svg viewBox="0 0 24 24"><path d="M6 3h12l2 4v13a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7zm-2 4h16M9 11h6"/></svg>',
    customers: '<svg viewBox="0 0 24 24"><path d="M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM2 21a7 7 0 0 1 14 0M17 4a4 4 0 0 1 0 7M22 21a7 7 0 0 0-4-6.3"/></svg>',
    products: '<svg viewBox="0 0 24 24"><path d="M12 3l8 4.5v9L12 21l-8-4.5v-9zM12 12l8-4.5M12 12v9M12 12L4 7.5"/></svg>',
    stock: '<svg viewBox="0 0 24 24"><path d="M4 20V10M10 20V4M16 20v-7M22 20H2"/></svg>',
    purchases: '<svg viewBox="0 0 24 24"><path d="M3 7h13v10H3zM16 10h3l2 3v4h-5M7 20a2 2 0 1 0 0-4 2 2 0 0 0 0 4zm11 0a2 2 0 1 0 0-4 2 2 0 0 0 0 4z"/></svg>',
    categories: '<svg viewBox="0 0 24 24"><path d="M4 5h6v6H4zM14 13h6v6h-6zM7 11v5h7"/></svg>',
    reports: '<svg viewBox="0 0 24 24"><path d="M4 4v16h16"/><path d="M8 15l4-5 3 3 5-7"/></svg>',
    approvals: '<svg viewBox="0 0 24 24"><path d="M4 13h4l2 3h4l2-3h4"/><path d="M5.5 5h13L21 13v6H3v-6z"/></svg>',
    console: '<svg viewBox="0 0 24 24"><path d="M12 3l8 3v6c0 4.5-3.4 8.3-8 9-4.6-.7-8-4.5-8-9V6z"/></svg>',
    team: '<svg viewBox="0 0 24 24"><path d="M12 4v4M12 8H6v4M12 8h6v4"/><rect x="9" y="2" width="6" height="4" rx="1"/><rect x="3" y="12" width="6" height="4" rx="1"/><rect x="15" y="12" width="6" height="4" rx="1"/><path d="M6 16v3M18 16v3"/></svg>',
    rules: '<svg viewBox="0 0 24 24"><path d="M4 6h10M18 6h2M4 12h4M12 12h8M4 18h12M20 18h0"/><circle cx="16" cy="6" r="2"/><circle cx="10" cy="12" r="2"/><circle cx="18" cy="18" r="2"/></svg>',
    audit: '<svg viewBox="0 0 24 24"><path d="M7 3h8l4 4v14H7z"/><path d="M15 3v4h4M10 12h6M10 16h6"/><path d="M3 7v14h4" opacity=".6"/></svg>',
  };

  // ---------- Theme ----------

  const THEME_KEY = 'stockroom.theme';
  function setTheme(next) {
    document.documentElement.dataset.theme = next;
    try { localStorage.setItem(THEME_KEY, next); } catch { /* private mode */ }
  }
  const toggleTheme = () => setTheme(document.documentElement.dataset.theme === 'dark' ? 'light' : 'dark');
  $('#theme-btn').addEventListener('click', toggleTheme);

  // ---------- API & session ----------

  class ApiError extends Error {
    constructor(message, status, fields) { super(message); this.status = status; this.fields = fields || {}; }
  }

  const TOKEN_KEY = 'stockroom.token';
  const session = {
    get token() { try { return localStorage.getItem(TOKEN_KEY); } catch { return null; } },
    set token(v) { try { v ? localStorage.setItem(TOKEN_KEY, v) : localStorage.removeItem(TOKEN_KEY); } catch { /* private mode */ } },
    user: null,
    permissions: new Set(),
    rules: null,
  };
  const can = (p) => session.permissions.has(p);
  const isOwner = () => session.user?.role === 'OWNER';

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
    if (res.status === 403) throw new ApiError('Your role does not allow this action.', 403);
    if (!res.ok) throw new ApiError(data?.detail || `Request failed (${res.status})`, res.status, data?.errors);
    return data;
  }
  const get = (url) => api('GET', url);

  async function download(url, fallbackName) {
    const res = await fetch(url, { headers: { Authorization: 'Bearer ' + session.token } });
    if (!res.ok) { toast('Export failed', 'error'); return; }
    const name = /filename="([^"]+)"/.exec(res.headers.get('Content-Disposition') || '')?.[1] || fallbackName;
    const link = Object.assign(document.createElement('a'), { href: URL.createObjectURL(await res.blob()), download: name });
    document.body.appendChild(link); link.click(); link.remove();
    setTimeout(() => URL.revokeObjectURL(link.href), 1000);
    toast(`${name} downloaded`);
  }

  async function rules() {
    if (!session.rules) session.rules = await get('/api/settings/approval-rules');
    return session.rules;
  }

  // ---------- Toasts ----------

  function toast(message, type = 'ok') {
    const el = document.createElement('div');
    el.className = 'toast ' + type;
    el.innerHTML = (type === 'error' ? I.alert : type === 'wait' ? I.clock : I.check) + `<span>${esc(message)}</span>`;
    $('#toasts').appendChild(el);
    setTimeout(() => el.remove(), type === 'ok' ? 3200 : 6000);
  }

  // ---------- Drawer ----------

  let lastFocus = null;
  const drawer = {
    open(title, html, onMount) {
      lastFocus = document.activeElement;
      $('#drawer-title').textContent = title;
      const body = $('#drawer-body');
      body.innerHTML = html;
      body.scrollTop = 0;
      drawerEl.hidden = false;
      backdrop.hidden = false;
      if (onMount) onMount(body);
      const first = body.querySelector('input:not([type=hidden]), select, textarea, button');
      (first || drawerEl.querySelector('[data-close]')).focus();
    },
    close() {
      drawerEl.hidden = true;
      backdrop.hidden = true;
      if (lastFocus && document.contains(lastFocus)) lastFocus.focus();
    },
  };
  backdrop.addEventListener('click', drawer.close);
  drawerEl.querySelector('[data-close]').addEventListener('click', drawer.close);

  // ---------- Forms ----------

  const field = (name, label, control, hint = '') => `
    <div class="field" data-field="${name}">
      <label for="f-${name}">${esc(label)}</label>${control}${hint ? `<span class="hint">${hint}</span>` : ''}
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
    $$('.field .error', form).forEach((e) => e.remove());
    $$('[aria-invalid]', form).forEach((e) => e.removeAttribute('aria-invalid'));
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

  function onSubmit(form, handler) {
    form.addEventListener('submit', async (e) => {
      e.preventDefault();
      const btn = form.querySelector('button[type="submit"]');
      if (btn) btn.disabled = true;
      try {
        clearErrors(form);
        await handler(formValues(form));
      } catch (err) {
        if (err instanceof ApiError) { if (err.status !== 401) showErrors(form, err); }
        else { console.error(err); toast('Something went wrong. Check the server log.', 'error'); }
      } finally {
        if (btn) btn.disabled = false;
      }
    });
  }

  function confirmInline(container, message, actionLabel, onConfirm) {
    container.innerHTML = `<div class="confirm"><p>${esc(message)}</p>
      <div class="actions"><button class="btn btn-sm btn-danger" data-yes>${esc(actionLabel)}</button><button class="btn btn-sm btn-ghost" data-no>Keep it</button></div></div>`;
    container.querySelector('[data-no]').onclick = () => { container.innerHTML = ''; };
    container.querySelector('[data-yes]').onclick = async (e) => {
      e.target.disabled = true;
      try { await onConfirm(); } catch (err) { toast(err.message, 'error'); e.target.disabled = false; }
    };
  }

  // ---------- Building blocks ----------

  const pageHead = (title, sub, actions = '') => `
    <header class="page-head">
      <div><h1>${esc(title)}</h1>${sub ? `<p>${sub}</p>` : ''}</div>
      ${actions ? `<div class="actions">${actions}</div>` : ''}
    </header>`;
  const loading = () => `<div class="table-wrap" style="padding:22px;display:grid;gap:14px">${'<div class="skeleton"></div>'.repeat(5)}</div>`;
  const empty = (title, text = '') => `<div class="empty"><strong>${esc(title)}</strong>${esc(text)}</div>`;
  const pill = (label, tone = '') => `<span class="pill ${tone}">${esc(label)}</span>`;
  const STATUS = {
    PENDING: ['Pending', 'warn'], COMPLETED: ['Completed', 'ok'], CANCELLED: ['Cancelled', ''],
    RECEIVED: ['Received', 'ok'], PENDING_APPROVAL: ['Awaiting approval', 'warn'], REJECTED: ['Rejected', 'danger'],
    APPROVED: ['Approved', 'ok'],
  };
  const statusPill = (s) => pill(...(STATUS[s] || [s, '']));
  const MOVES = { PURCHASE: ['Purchase', 'ok'], SALE: ['Sale', 'accent'], SALE_CANCEL: ['Sale cancelled', ''], ADJUSTMENT: ['Adjustment', 'warn'] };
  const movePill = (t) => pill(...(MOVES[t] || [t, '']));

  const initials = (name) => (name || '?').split(/\s+/).map((w) => w[0]).slice(0, 2).join('').toUpperCase();
  const avatar = (name, cls = '') => `<span class="avatar ${cls}" aria-hidden="true">${esc(initials(name))}</span>`;
  const RANK = { OWNER: 3, MANAGER: 2, WAREHOUSE: 1, SALES: 1 };
  const rankPips = (role) => `<span class="rank" aria-hidden="true">${[1, 2, 3].map((n) => `<i class="${n <= (RANK[role] || 0) ? 'on' : ''}"></i>`).join('')}</span>`;
  const roleChip = (role, label) => `<span class="role-chip ${role === 'OWNER' ? 'owner' : ''}">${rankPips(role)}${esc(label || role)}</span>`;

  const { productImage } = window.StockroomArt;
  const thumb = (p) => `<span class="thumb">${productImage(p, { label: false })}</span>`;

  function meter(qty, threshold) {
    const scale = Math.max(threshold * 4, qty, 10);
    const cls = qty === 0 ? 'low out' : qty <= threshold ? 'low' : '';
    return `<div class="meter ${cls}" title="${qty} on hand, reorder at ${threshold}">
      <div class="meter-track"><div class="meter-fill" style="width:${Math.min(100, (qty / scale) * 100)}%"></div><div class="meter-mark" style="left:${Math.min(100, (threshold / scale) * 100)}%"></div></div>
      <span class="meter-qty">${qty}</span></div>`;
  }

  function table(headers, rows, opts = {}) {
    if (!rows.length) return `<div class="table-wrap">${empty(opts.emptyTitle || 'Nothing here yet', opts.emptyText || '')}</div>`;
    return `<div class="table-wrap"><div class="scroll"><table>
      <thead><tr>${headers.map((h) => `<th class="${h.cls || ''}">${esc(h.label)}</th>`).join('')}</tr></thead>
      <tbody>${rows.join('')}</tbody></table></div></div>`;
  }

  function pager(page, onPage) {
    if (!page || page.totalElements === 0) return null;
    const from = page.page * page.size + 1;
    const to = Math.min(page.totalElements, from + page.content.length - 1);
    const el = document.createElement('div');
    el.className = 'pager';
    el.innerHTML = `<span>${from}–${to} of ${page.totalElements}</span>
      <div class="actions"><button class="btn btn-sm" data-prev ${page.page === 0 ? 'disabled' : ''}>Previous</button>
      <button class="btn btn-sm" data-next ${page.page + 1 >= page.totalPages ? 'disabled' : ''}>Next</button></div>`;
    el.querySelector('[data-prev]').onclick = () => onPage(page.page - 1);
    el.querySelector('[data-next]').onclick = () => onPage(page.page + 1);
    return el;
  }

  function bindRows(root, handler) {
    $$('tr[data-id]', root).forEach((tr) => {
      tr.tabIndex = 0;
      tr.addEventListener('click', (e) => { if (!e.target.closest('button, a')) handler(tr.dataset.id); });
      tr.addEventListener('keydown', (e) => { if (e.key === 'Enter') handler(tr.dataset.id); });
    });
  }

  function delta(now, before) {
    const a = Number(now), b = Number(before);
    if (!b) return a ? '<span class="delta up">New</span>' : '';
    const pct = Math.round(((a - b) / b) * 100);
    if (pct === 0) return '<span>Flat vs. prior 30 days</span>';
    return `<span class="delta ${pct > 0 ? 'up' : 'down'}">${pct > 0 ? '+' : '−'}${Math.abs(pct)}%</span><span>vs. prior 30 days</span>`;
  }

  function sparkline(values) {
    const w = 84, h = 24, max = Math.max(...values, 1);
    const pts = values.map((v, i) => `${(i / Math.max(values.length - 1, 1)) * w},${h - 2 - (v / max) * (h - 4)}`).join(' ');
    return `<svg class="spark" viewBox="0 0 ${w} ${h}" preserveAspectRatio="none" aria-hidden="true"><polyline points="${pts}"/></svg>`;
  }

  function barChart(points, { monthly = false } = {}) {
    const w = 640, h = 220, padL = 44, padB = 24, padT = 22;
    const max = Math.max(...points.map((d) => Number(d.total)), 1);
    const step = max > 4000 ? 2000 : max > 1000 ? 500 : 250;
    const nice = Math.ceil(max / step) * step;
    const bw = (w - padL) / points.length;
    const y = (v) => padT + (h - padT - padB) * (1 - v / nice);
    const grid = [0, 0.5, 1].map((f) => `<line class="grid" x1="${padL}" x2="${w}" y1="${y(nice * f)}" y2="${y(nice * f)}"/>
      <text class="axis" x="${padL - 8}" y="${y(nice * f) + 4}" text-anchor="end">${moneyShort(nice * f).replace('.00', '')}</text>`).join('');
    const bars = points.map((d, i) => {
      const x = padL + i * bw + bw * 0.2;
      const bh = Math.max(Number(d.total) > 0 ? 2 : 0, (h - padT - padB) * (Number(d.total) / nice));
      const label = monthly ? d.label : new Date(d.date).toLocaleDateString('en-GB', { day: 'numeric', month: 'short' });
      const last = i === points.length - 1;
      const showAxis = monthly || i % 2 === (points.length - 1) % 2;
      return `<g><rect class="bar${last ? ' hot' : ''}" style="--i:${i}" x="${x}" y="${h - padB - bh}" width="${bw * 0.6}" height="${bh}" rx="3">
        <title>${label}: ${money(d.total)}${monthly ? '' : `, ${plural(d.orders, 'order')}`}</title></rect>
        <text class="tip" x="${x + bw * 0.3}" y="${h - padB - bh - 7}" text-anchor="middle">${moneyShort(d.total).replace('.00', '')}</text>
        ${showAxis ? `<text class="axis" x="${x + bw * 0.3}" y="${h - 5}" text-anchor="middle">${!monthly && last ? 'Today' : label}</text>` : ''}</g>`;
    }).join('');
    return `<svg class="chart" viewBox="0 0 ${w} ${h}" role="img" aria-label="${monthly ? 'Revenue by month' : 'Sales, last 14 days'}">${grid}${bars}</svg>`;
  }

  function hbars(slices, valueFn, labelFn) {
    const max = Math.max(...slices.map(valueFn), 1);
    return `<ul class="hbars">${slices.map((s) => `<li>
      <div class="lbl"><span>${esc(s.label)}</span><span class="strong">${labelFn(s)}</span></div>
      <div class="track"><span style="--w:${(valueFn(s) / max) * 100}%"></span></div></li>`).join('')}</ul>`;
  }

  const lookups = {
    categories: () => get('/api/categories'),
    products: async () => (await get('/api/products?size=500&sort=name_asc')).content,
    customers: () => get('/api/customers'),
  };

  /** A request that went to a manager instead of happening at once. */
  function sentForApproval(approval) {
    toast(`Sent to a manager for approval: ${approval.summary}`, 'wait');
    refreshInbox();
  }

  // ---------- Navigation model ----------

  const FLOOR_NAV = [
    { group: null, items: [
      { route: 'dashboard', label: 'Overview', perm: 'DASHBOARD_VIEW' },
      { route: 'approvals', label: 'Approvals', perm: null, badge: true },
    ] },
    { group: 'Selling', items: [
      { route: 'orders', label: 'Orders', perm: 'ORDERS_VIEW' },
      { route: 'customers', label: 'Customers', perm: 'CUSTOMERS_VIEW' },
    ] },
    { group: 'Warehouse', items: [
      { route: 'stock', label: 'Stock', perm: 'STOCK_VIEW' },
      { route: 'purchases', label: 'Purchases', perm: 'PURCHASES_VIEW' },
      { route: 'products', label: 'Products', perm: 'PRODUCTS_VIEW' },
      { route: 'categories', label: 'Categories', perm: 'CATEGORIES_VIEW' },
    ] },
    { group: 'Insight', items: [
      { route: 'reports', label: 'Reports', perm: 'REPORTS_VIEW' },
    ] },
  ];
  const CONSOLE_NAV = [
    { group: null, items: [
      { route: 'console', label: 'Overview', perm: 'STAFF_MANAGE', icon: 'console' },
      { route: 'team', label: 'Team & roles', perm: 'STAFF_MANAGE' },
      { route: 'rules', label: 'Approval rules', perm: 'SETTINGS_MANAGE' },
      { route: 'audit', label: 'Audit log', perm: 'AUDIT_VIEW' },
      { route: 'approvals', label: 'Approvals', perm: null, badge: true },
    ] },
  ];
  const CONSOLE_ROUTES = new Set(['console', 'team', 'rules', 'audit']);

  function renderNav(space) {
    const model = space === 'console' ? CONSOLE_NAV : FLOOR_NAV;
    $('#nav').innerHTML = model.map((g) => {
      const items = g.items.filter((i) => !i.perm || can(i.perm));
      if (!items.length) return '';
      return `<div class="nav-group">${g.group ? `<span>${g.group}</span>` : ''}
        ${items.map((i) => `<a href="#/${i.route}" data-route="${i.route}">${I[i.icon || i.route]}<span>${i.label}</span>${i.badge ? '<span class="badge warn" data-inbox hidden></span>' : ''}</a>`).join('')}</div>`;
    }).join('');
    document.body.classList.toggle('console-mode', space === 'console');
    $('#brand-sub').textContent = space === 'console' ? 'Owner console' : 'Back office';
    $$('#space-switch a').forEach((a) => a.classList.toggle('on', a.dataset.space === space));
    paintInbox();
  }

  let inboxCount = 0;
  async function refreshInbox() {
    if (!can('APPROVALS_DECIDE')) return;
    try { inboxCount = (await get('/api/approvals/pending-count')).pending; } catch { return; }
    paintInbox();
  }
  function paintInbox() {
    const show = can('APPROVALS_DECIDE') && inboxCount > 0;
    [$('#inbox-count'), ...$$('[data-inbox]')].forEach((b) => { b.hidden = !show; b.textContent = inboxCount; });
  }

  // ---------- Overview ----------

  async function renderDashboard() {
    view.innerHTML = pageHead('Overview', '') + loading();
    const [d, mine] = await Promise.all([get('/api/dashboard'), get('/api/approvals?status=PENDING')]);
    const hour = new Date().getHours();
    const hello = `${hour < 5 ? 'Working late' : hour < 12 ? 'Good morning' : hour < 18 ? 'Good afternoon' : 'Good evening'}, ${session.user.firstName}`;
    const quick = [
      can('ORDERS_CREATE') && `<a class="btn btn-primary" href="#/orders/new">${I.plus}New order</a>`,
      can('PURCHASES_CREATE') && `<a class="btn" href="#/purchases/new">Receive goods</a>`,
      can('STOCK_ADJUST') && `<a class="btn" href="#/stock/adjust">Adjust stock</a>`,
    ].filter(Boolean).join('');
    const fig = (label, value, foot = '', cls = '') => `<div class="figure ${cls}"><div class="label">${label}</div><div class="value">${value}</div><div class="foot">${foot}</div></div>`;
    const waiting = can('APPROVALS_DECIDE')
      ? mine.length ? `<div class="notice warn">${I.clock}<div class="grow"><strong>${plural(mine.length, 'request')} waiting for your decision.</strong> Purchases, large stock corrections and cancellations stay on hold until someone with approval rights signs them off.</div><a class="btn btn-sm" href="#/approvals">Review</a></div>` : ''
      : mine.length ? `<div class="notice">${I.clock}<div class="grow">${plural(mine.length, 'request')} of yours ${mine.length === 1 ? 'is' : 'are'} waiting for a manager.</div><a class="btn btn-sm" href="#/approvals">See status</a></div>` : '';

    view.innerHTML = pageHead(hello, `${new Date().toLocaleDateString('en-GB', { weekday: 'long', day: 'numeric', month: 'long' })}. You are signed in as ${esc(session.user.roleLabel.toLowerCase())}.`, quick) + waiting + `
      <section class="figures" aria-label="Key figures">
        ${fig('Revenue, 30 days', moneyShort(d.revenueLast30Days), `${sparkline(d.salesLast14Days.map((x) => Number(x.total)))}${delta(d.revenueLast30Days, d.revenuePrevious30Days)}`)}
        ${fig('Orders, 30 days', d.ordersLast30Days, delta(d.ordersLast30Days, d.ordersPrevious30Days))}
        ${fig('Stock value', moneyShort(d.inventoryValue), 'At selling price')}
        ${fig('Running low', d.lowStockCount, d.lowStockCount ? (can('STOCK_VIEW') ? '<a href="#/stock">Review stock levels</a>' : 'Below reorder level') : 'All shelves healthy', d.lowStockCount ? 'alert' : '')}
        ${fig('Customers', d.customerCount, `${d.orderCount} orders all time`)}
      </section>
      <div class="grid-2">
        <div class="stack">
          <section class="panel"><div class="panel-head"><h2>Sales, last 14 days</h2>${can('REPORTS_VIEW') ? '<a href="#/reports">Reports</a>' : ''}</div>
            <div class="panel-body">${barChart(d.salesLast14Days)}</div></section>
          ${can('ORDERS_VIEW') ? `<section class="panel"><div class="panel-head"><h2>Latest orders</h2><a href="#/orders">All orders</a></div>
            <div class="panel-body" style="padding:10px 0 0">
            ${d.recentOrders.length ? `<div class="table-wrap"><table><tbody>${d.recentOrders.map((o) => `<tr class="clickable" data-id="${o.id}">
                <td><div class="person">${avatar(o.customerName)}<div class="grow"><div class="strong">${esc(o.customerName)}</div><div class="sku">${esc(o.orderNumber)}</div></div></div></td>
                <td class="muted small">${dateTime(o.createdAt)}</td><td>${statusPill(o.status)}</td>
                <td class="num strong">${money(o.totalAmount)}</td></tr>`).join('')}</tbody></table></div>` : empty('No orders yet', 'New orders show up here.')}
            </div></section>` : ''}
        </div>
        <div class="stack">
          <section class="panel"><div class="panel-head"><h2>Running low</h2>${can('STOCK_VIEW') ? '<a href="#/stock">Stock</a>' : ''}</div>
            <div class="panel-body">${d.lowStockProducts.length ? `<ul class="list">${d.lowStockProducts.map((s) => `
              <li><div class="grow"><div class="strong">${esc(s.productName)}</div><div class="sku">Reorder at ${s.lowStockThreshold}</div></div>${meter(s.quantity, s.lowStockThreshold)}</li>`).join('')}</ul>`
              : '<p class="muted" style="margin:0">Every product is above its reorder level.</p>'}</div></section>
          <section class="panel"><div class="panel-head"><h2>Best sellers, 30 days</h2></div>
            <div class="panel-body">${d.topProducts.length ? `<ul class="list">${d.topProducts.map((t, i) => `
              <li><span class="faint strong" style="width:16px">${i + 1}</span><div class="grow"><div class="strong">${esc(t.name)}</div><div class="sku">${t.quantity} sold</div></div><span class="strong num">${money(t.revenue)}</span></li>`).join('')}</ul>`
              : '<p class="muted" style="margin:0">No sales in the last 30 days.</p>'}</div></section>
        </div>
      </div>`;
    bindRows(view, (id) => openOrder(id));
  }

  // ---------- Approvals ----------

  const APPROVAL_TYPES = {
    PURCHASE: { label: 'Purchase', icon: I.purchases },
    STOCK_ADJUSTMENT: { label: 'Stock correction', icon: I.stock },
    ORDER_CANCEL: { label: 'Order cancellation', icon: I.orders },
  };
  let approvalTab = 'PENDING';

  async function renderApprovals() {
    const decider = can('APPROVALS_DECIDE');
    const r = await rules();
    view.innerHTML = pageHead(decider ? 'Approvals' : 'My requests',
      decider ? 'Requests from your team that need a second pair of eyes. Approving carries the action out immediately; nobody can approve their own request.'
        : 'Things you asked for that need a manager to sign off. You will see the decision here.') + `
      <div class="toolbar"><div class="tabs" role="group" aria-label="Filter">
        ${[['PENDING', 'Waiting'], ['APPROVED', 'Approved'], ['REJECTED', 'Rejected'], ['', 'All']].map(([v, l]) => `<button data-tab="${v}" class="${v === approvalTab ? 'on' : ''}">${l}</button>`).join('')}
      </div><span class="grow"></span><span class="muted small">Current rules: purchases over ${money(r.purchaseThreshold)}, corrections over ${r.stockAdjustmentThreshold} units${r.orderCancelNeedsApproval ? ', every cancellation by sales or warehouse staff' : ''}.</span></div>
      <div id="list">${loading()}</div>`;
    $$('[data-tab]', view).forEach((b) => b.onclick = () => { approvalTab = b.dataset.tab; renderApprovals(); });
    const items = await get('/api/approvals' + (approvalTab ? `?status=${approvalTab}` : ''));
    const list = $('#list', view);
    if (!items.length) {
      list.innerHTML = `<div class="table-wrap">${empty(approvalTab === 'PENDING' ? 'Nothing is waiting' : 'No requests here', approvalTab === 'PENDING' ? 'When someone goes over a limit, their request lands here.' : '')}</div>`;
      return;
    }
    list.innerHTML = `<div class="queue">${items.map((a) => {
      const t = APPROVAL_TYPES[a.type];
      const mine = a.requestedByName === session.user.fullName;
      const qty = a.type === 'STOCK_ADJUSTMENT' ? `${a.quantity > 0 ? '+' : ''}${a.quantity} units` : a.type === 'PURCHASE' ? `${a.quantity} units` : plural(a.quantity || 0, 'line');
      return `<article class="ticket ${a.status === 'PENDING' ? 'pending' : ''}" data-ticket="${a.id}">
        <div class="ticket-icon">${t.icon}</div>
        <div>
          <h3>${esc(a.summary)}</h3>
          <div class="meta"><span>${t.label}</span><span>Asked by ${esc(a.requestedByName)}</span><span>${ago(a.createdAt)}</span></div>
          ${a.reason ? `<div class="reason"><b>Reason:</b> ${esc(a.reason)}</div>` : ''}
          ${a.status !== 'PENDING' ? `<div class="decision">${a.status === 'APPROVED' ? 'Approved' : 'Rejected'} by <strong>${esc(a.decidedByName)}</strong> ${ago(a.decidedAt)}${a.decisionNote ? `: “${esc(a.decisionNote)}”` : ''}</div>` : ''}
          ${a.status === 'PENDING' && decider && !mine ? `<form class="ticket-form" novalidate>
              <input name="note" maxlength="300" placeholder="Note for ${esc(a.requestedByName.split(' ')[0])} (optional)" aria-label="Decision note">
              <button type="button" class="btn btn-sm btn-ok" data-approve>${I.check}Approve</button>
              <button type="button" class="btn btn-sm btn-danger" data-reject>${I.x}Reject</button></form>` : ''}
          ${a.status === 'PENDING' && decider && mine ? '<div class="decision">This is your own request. Another manager or the owner has to decide it.</div>' : ''}
        </div>
        <div class="ticket-side">${statusPill(a.status)}${a.amount ? `<span class="ticket-amount">${money(a.amount)}</span>` : `<span class="ticket-amount">${qty}</span>`}</div>
      </article>`;
    }).join('')}</div>`;
    $$('[data-ticket]', list).forEach((el) => {
      const id = el.dataset.ticket;
      const decide = async (verb) => {
        $$('button', el).forEach((b) => { b.disabled = true; });
        try {
          const res = await api('POST', `/api/approvals/${id}/${verb}`, { note: orNull(el.querySelector('[name=note]').value.trim()) });
          toast(`${verb === 'approve' ? 'Approved' : 'Rejected'}: ${res.summary}`);
          await refreshInbox();
          renderApprovals();
        } catch (e) { toast(e.message, 'error'); $$('button', el).forEach((b) => { b.disabled = false; }); }
      };
      el.querySelector('[data-approve]')?.addEventListener('click', () => decide('approve'));
      el.querySelector('[data-reject]')?.addEventListener('click', () => decide('reject'));
    });
  }

  // ---------- Orders ----------

  const orderQuery = { status: '', search: '', sort: 'created_desc', page: 0 };

  async function renderOrders() {
    const filters = [['', 'All'], ['PENDING', 'Pending'], ['COMPLETED', 'Completed'], ['CANCELLED', 'Cancelled']];
    view.innerHTML = pageHead('Orders', 'Every sale takes items out of stock. Cancelling a pending order puts them back.',
      [can('REPORTS_VIEW') && '<button class="btn" data-export>Export CSV</button>',
        can('ORDERS_CREATE') && `<a class="btn btn-primary" href="#/orders/new">${I.plus}New order</a>`].filter(Boolean).join('')) + `
      <div class="toolbar">
        <div class="tabs" role="group" aria-label="Filter by status">${filters.map(([v, l]) => `<button data-status="${v}" class="${v === orderQuery.status ? 'on' : ''}">${l}</button>`).join('')}</div>
        <label class="search">${I.search}<input type="search" placeholder="Order number, customer or email" aria-label="Search orders" value="${esc(orderQuery.search)}" data-search></label>
        ${select('orderSort', [{ value: 'created_desc', label: 'Newest first' }, { value: 'created_asc', label: 'Oldest first' }, { value: 'total_desc', label: 'Highest total' }, { value: 'total_asc', label: 'Lowest total' }], orderQuery.sort, 'aria-label="Sort orders" data-sort')}
      </div><div id="list">${loading()}</div>`;
    view.querySelector('[data-export]')?.addEventListener('click', () => download('/api/reports/sales.csv', 'sales.csv'));
    $$('[data-status]', view).forEach((b) => b.addEventListener('click', () => { orderQuery.status = b.dataset.status; orderQuery.page = 0; renderOrders(); }));
    const load = async () => {
      const qs = new URLSearchParams({ page: orderQuery.page, size: 15, sort: orderQuery.sort });
      if (orderQuery.status) qs.set('status', orderQuery.status);
      if (orderQuery.search) qs.set('search', orderQuery.search);
      const page = await get('/api/orders?' + qs);
      const list = $('#list', view);
      list.innerHTML = table(
        [{ label: 'Order' }, { label: 'Customer' }, { label: 'Placed' }, { label: 'Items', cls: 'num' }, { label: 'Status' }, { label: 'Total', cls: 'num' }],
        page.content.map((o) => `<tr class="clickable" data-id="${o.id}">
          <td class="strong">${esc(o.orderNumber)}</td>
          <td><div class="person">${avatar(o.customerName)}<div class="grow"><div>${esc(o.customerName)}</div><div class="sku">${esc(o.customerEmail)}</div></div></div></td>
          <td class="muted">${dateTime(o.createdAt)}</td><td class="num">${o.itemCount}</td>
          <td>${statusPill(o.status)}</td><td class="num strong">${money(o.totalAmount)}</td></tr>`),
        { emptyTitle: 'No orders found', emptyText: 'Try another filter or search.' });
      const bar = pager(page, (n) => { orderQuery.page = n; load(); });
      if (bar) list.firstElementChild.appendChild(bar);
      bindRows(list, (id) => openOrder(id));
    };
    view.querySelector('[data-search]').addEventListener('input', debounce((e) => { orderQuery.search = e.target.value.trim(); orderQuery.page = 0; load(); }));
    view.querySelector('[data-sort]').addEventListener('change', (e) => { orderQuery.sort = e.target.value; orderQuery.page = 0; load(); });
    await load();
  }

  async function openOrder(id) {
    const [o, r] = await Promise.all([get(`/api/orders/${id}`), rules()]);
    const cancelNeedsApproval = r.orderCancelNeedsApproval && !can('APPROVALS_DECIDE');
    const canComplete = o.status === 'PENDING' && can('ORDERS_FULFIL');
    const canCancel = o.status === 'PENDING' && can('ORDERS_CANCEL');
    drawer.open(o.orderNumber, `
      <dl class="facts">
        <dt>Status</dt><dd>${statusPill(o.status)}</dd>
        <dt>Customer</dt><dd>${esc(o.customerName)}<div class="sku">${esc(o.customerEmail)}</div></dd>
        <dt>Ship to</dt><dd>${esc(o.shippingAddress || 'No address')}</dd>
        <dt>Placed</dt><dd>${dateTime(o.createdAt)}</dd>
        ${o.note ? `<dt>Note</dt><dd>${esc(o.note)}</dd>` : ''}
      </dl>
      <div class="drawer-section"><h3>Items</h3>
        ${table([{ label: 'Product' }, { label: 'Qty', cls: 'num' }, { label: 'Price', cls: 'num' }, { label: 'Total', cls: 'num' }],
          o.items.map((i) => `<tr><td>${esc(i.productName)}<div class="sku">${esc(i.sku)}</div></td><td class="num">${i.quantity}</td><td class="num">${money(i.unitPrice)}</td><td class="num strong">${money(i.lineTotal)}</td></tr>`))}
        <div class="total"><span class="muted">Order total</span><strong>${money(o.totalAmount)}</strong></div>
      </div>
      ${canComplete || canCancel ? `<div class="drawer-foot">
        ${canCancel ? `<button class="btn btn-danger" data-cancel>${I.x}${cancelNeedsApproval ? 'Request cancellation' : 'Cancel order'}</button>` : ''}
        <span class="spacer"></span>
        ${canComplete ? `<button class="btn btn-primary" data-complete>${I.check}Mark as shipped</button>` : ''}
      </div><div data-confirm></div>` : ''}`, (body) => {
      body.querySelector('[data-complete]')?.addEventListener('click', async () => {
        try { await api('POST', `/api/orders/${id}/complete`); drawer.close(); toast(`${o.orderNumber} completed`); route(); } catch (e) { toast(e.message, 'error'); }
      });
      body.querySelector('[data-cancel]')?.addEventListener('click', () => {
        const box = body.querySelector('[data-confirm]');
        box.innerHTML = `<div class="confirm"><p>${cancelNeedsApproval
          ? `Cancelling needs a manager's approval. Say why, and ${esc(o.orderNumber)} stays pending until they decide.`
          : `Cancel ${esc(o.orderNumber)}? Its ${o.itemCount} item(s) go back into stock.`}</p>
          <input data-reason maxlength="300" placeholder="Reason, e.g. customer changed their mind" style="margin-bottom:10px">
          <div class="actions"><button class="btn btn-sm btn-danger" data-yes>${cancelNeedsApproval ? 'Send request' : 'Cancel order'}</button><button class="btn btn-sm btn-ghost" data-no>Keep it</button></div></div>`;
        box.querySelector('[data-no]').onclick = () => { box.innerHTML = ''; };
        box.querySelector('[data-yes]').onclick = async (e) => {
          e.target.disabled = true;
          try {
            const res = await api('POST', `/api/orders/${id}/cancel`, { reason: orNull(box.querySelector('[data-reason]').value.trim()) });
            drawer.close();
            if (res.approval) sentForApproval(res.approval); else toast(`${o.orderNumber} cancelled, stock returned`);
            route();
          } catch (err) { toast(err.message, 'error'); e.target.disabled = false; }
        };
        box.querySelector('[data-reason]').focus();
      });
    });
  }

  function linesEditor(container, products, withCost, onChange) {
    const options = [{ value: '', label: 'Choose a product…' }, ...products.map((p) => ({
      value: p.id, label: `${p.name} (${money(p.price)}${withCost ? '' : `, ${p.stockQuantity} in stock`})`,
    }))];
    const byId = Object.fromEntries(products.map((p) => [String(p.id), p]));
    const lines = container.querySelector('.lines');
    const read = () => $$('.line', lines).map((r) => ({
      productId: numOrNull(r.querySelector('[data-product]').value),
      quantity: numOrNull(r.querySelector('[data-qty]').value),
      unitCost: withCost ? numOrNull(r.querySelector('[data-cost]').value) : undefined,
      product: byId[r.querySelector('[data-product]').value],
    })).filter((l) => l.productId);
    const add = () => {
      const row = document.createElement('div');
      row.className = 'line' + (withCost ? '' : ' no-cost');
      row.innerHTML = `
        <select aria-label="Product" data-product>${options.map((o) => `<option value="${o.value}">${esc(o.label)}</option>`).join('')}</select>
        <input type="number" min="1" value="1" aria-label="Quantity" data-qty>
        ${withCost ? '<input type="number" min="0" step="0.01" placeholder="Unit cost" aria-label="Unit cost" data-cost>' : ''}
        <button type="button" class="icon-btn" aria-label="Remove line">${I.trash}</button>`;
      row.querySelector('button').onclick = () => { row.remove(); onChange(read()); };
      row.addEventListener('input', () => onChange(read()));
      row.querySelector('[data-product]').addEventListener('change', (e) => {
        const p = byId[e.target.value];
        if (withCost && p && !row.querySelector('[data-cost]').value) row.querySelector('[data-cost]').value = (p.price * 0.62).toFixed(2);
        onChange(read());
      });
      lines.appendChild(row);
    };
    container.querySelector('[data-add-line]').onclick = add;
    add();
    return read;
  }

  async function newOrder() {
    const [customers, products] = await Promise.all([lookups.customers(), lookups.products()]);
    drawer.open('New order', `
      <form novalidate>
        ${field('customerId', 'Customer', select('customerId', [{ value: '', label: 'Choose a customer…' }, ...customers.map((c) => ({ value: c.id, label: `${c.fullName} (${c.email})` }))], ''))}
        ${field('addressId', 'Ship to', select('addressId', [{ value: '', label: 'Choose a customer first' }], ''))}
        <div class="drawer-section" data-field="items"><h3>Items</h3><div class="lines"></div>
          <button type="button" class="btn btn-sm" data-add-line>${I.plus}Add a product</button></div>
        <div class="total"><span class="muted">Order total</span><strong data-total>${money(0)}</strong></div>
        <div style="margin-top:16px">${field('note', 'Note (optional)', textarea('note', '', 'maxlength="500" rows="2"'))}</div>
        <div class="drawer-foot"><button type="button" class="btn btn-ghost" data-discard>Discard</button><span class="spacer"></span><button type="submit" class="btn btn-primary">Create order</button></div>
      </form>`, (body) => {
      const form = body.querySelector('form');
      const totalEl = body.querySelector('[data-total]');
      const read = linesEditor(form, products, false, (lines) => {
        totalEl.textContent = money(lines.reduce((s, l) => s + (l.product ? l.product.price * (l.quantity || 0) : 0), 0));
      });
      form.querySelector('[data-discard]').onclick = drawer.close;
      form.querySelector('#f-customerId').addEventListener('change', async (e) => {
        const sel = form.querySelector('#f-addressId');
        if (!e.target.value) { sel.innerHTML = '<option value="">Choose a customer first</option>'; return; }
        const addresses = await get(`/api/customers/${e.target.value}/addresses`);
        sel.innerHTML = addresses.length
          ? addresses.map((a) => `<option value="${a.id}">${esc(a.title)}: ${esc(a.addressLine)}, ${esc(a.city)}</option>`).join('')
          : '<option value="">No saved address</option>';
      });
      onSubmit(form, async (v) => {
        const items = read().map((l) => ({ productId: l.productId, quantity: l.quantity }));
        const created = await api('POST', '/api/orders', { customerId: numOrNull(v.customerId), addressId: numOrNull(v.addressId), note: orNull(v.note), items });
        drawer.close();
        toast(`${created.orderNumber} created for ${money(created.totalAmount)}`);
        if (location.hash !== '#/orders') location.hash = '#/orders'; else route();
      });
    });
  }

  // ---------- Customers ----------

  async function renderCustomers() {
    view.innerHTML = pageHead('Customers', 'People who buy from the shop and where their orders go.',
      can('CUSTOMERS_MANAGE') ? `<button class="btn btn-primary" data-new>${I.plus}New customer</button>` : '') + `
      <div class="toolbar"><label class="search">${I.search}<input type="search" placeholder="Name, email or phone" aria-label="Search customers" data-search></label></div>
      <div id="list">${loading()}</div>`;
    view.querySelector('[data-new]')?.addEventListener('click', () => editCustomer(null));
    const users = await lookups.customers();
    const paint = (q) => {
      const rows = users.filter((u) => !q || `${u.fullName} ${u.email} ${u.phone || ''}`.toLowerCase().includes(q));
      $('#list', view).innerHTML = table([{ label: 'Name' }, { label: 'Email' }, { label: 'Phone' }, { label: 'Customer since' }],
        rows.map((u) => `<tr class="clickable" data-id="${u.id}">
          <td><div class="person">${avatar(u.fullName)}<span class="strong">${esc(u.fullName)}</span></div></td>
          <td>${esc(u.email)}</td><td class="muted">${esc(u.phone || '—')}</td><td class="muted">${date(u.createdAt)}</td></tr>`),
        { emptyTitle: 'No customers found', emptyText: '' });
      bindRows($('#list', view), (id) => editCustomer(id));
    };
    view.querySelector('[data-search]').addEventListener('input', debounce((e) => paint(e.target.value.trim().toLowerCase()), 120));
    paint('');
  }

  async function editCustomer(id) {
    const [u, addresses] = id ? await Promise.all([get(`/api/customers/${id}`), get(`/api/customers/${id}/addresses`)]) : [{}, []];
    const edit = can('CUSTOMERS_MANAGE');
    const ro = edit ? '' : 'readonly';
    drawer.open(id ? u.fullName : 'New customer', `
      <form novalidate data-user>
        <div class="row">${field('firstName', 'First name', input('firstName', u.firstName, `maxlength="60" ${ro}`))}${field('lastName', 'Last name', input('lastName', u.lastName, `maxlength="60" ${ro}`))}</div>
        ${field('email', 'Email', input('email', u.email, `type="email" maxlength="120" ${ro}`))}
        ${field('phone', 'Phone', input('phone', u.phone, `type="tel" placeholder="+48 501 234 567" ${ro}`))}
        ${edit ? `<div class="drawer-foot">${id ? `<button type="button" class="btn btn-danger" data-delete>${I.trash}Remove</button>` : ''}<span class="spacer"></span><button type="submit" class="btn btn-primary">${id ? 'Save changes' : 'Add customer'}</button></div><div data-confirm></div>` : ''}
      </form>
      ${id ? `<div class="drawer-section"><h3>Addresses</h3>
        ${addresses.length ? `<ul class="list">${addresses.map((a) => `<li><div class="grow"><div class="strong">${esc(a.title)}</div><div class="sku">${esc(a.addressLine)}, ${esc(a.postalCode || '')} ${esc(a.city)}, ${esc(a.country)}</div></div>${edit ? `<button class="icon-btn" data-del-address="${a.id}" aria-label="Remove ${esc(a.title)} address">${I.trash}</button>` : ''}</li>`).join('')}</ul>` : '<p class="muted">No addresses saved.</p>'}
        ${edit ? `<form novalidate data-address style="margin-top:14px">
          <div class="row">${field('title', 'Label', input('title', '', 'placeholder="Home, Office…" maxlength="50"'))}${field('country', 'Country', input('country', 'Poland', 'maxlength="60"'))}</div>
          ${field('addressLine', 'Street and number', input('addressLine', '', 'maxlength="255"'))}
          <div class="row">${field('city', 'City', input('city', '', 'maxlength="80"'))}${field('postalCode', 'Postal code', input('postalCode', '', 'maxlength="15"'))}</div>
          <button type="submit" class="btn btn-sm">${I.plus}Add address</button>
        </form>` : ''}</div>` : ''}`, (body) => {
      if (!edit) return;
      onSubmit(body.querySelector('[data-user]'), async (v) => {
        const payload = { firstName: v.firstName, lastName: v.lastName, email: v.email, phone: orNull(v.phone) };
        const saved = await api(id ? 'PUT' : 'POST', id ? `/api/customers/${id}` : '/api/customers', payload);
        toast(id ? `${saved.fullName} saved` : `${saved.fullName} added`);
        route(); if (!id) editCustomer(saved.id);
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
        `Remove ${u.fullName}? Their past orders stay on record.`, 'Remove customer',
        async () => { await api('DELETE', `/api/customers/${id}`); drawer.close(); toast(`${u.fullName} removed`); route(); }));
    });
  }

  // ---------- Products ----------

  const productQuery = { search: '', categoryId: '', sort: 'created_desc', page: 0 };

  async function renderProducts() {
    const categories = await lookups.categories();
    view.innerHTML = pageHead('Products', 'The catalogue with live prices and stock.',
      [can('PRODUCTS_MANAGE') && '<button class="btn" data-export>Export CSV</button>',
        can('PRODUCTS_MANAGE') && `<button class="btn btn-primary" data-new>${I.plus}New product</button>`].filter(Boolean).join('')) + `
      <div class="toolbar">
        <label class="search">${I.search}<input type="search" placeholder="Name or SKU" aria-label="Search products" value="${esc(productQuery.search)}" data-search></label>
        ${select('categoryFilter', [{ value: '', label: 'All categories' }, ...categories.map((c) => ({ value: c.id, label: c.parentId ? `   ${c.name}` : c.name }))], productQuery.categoryId, 'aria-label="Filter by category" data-category')}
        ${select('productSort', [{ value: 'created_desc', label: 'Newest first' }, { value: 'name_asc', label: 'Name A–Z' }, { value: 'price_asc', label: 'Price: low to high' }, { value: 'price_desc', label: 'Price: high to low' }], productQuery.sort, 'aria-label="Sort products" data-sort')}
      </div><div id="list">${loading()}</div>`;
    view.querySelector('[data-new]')?.addEventListener('click', () => editProduct(null, categories));
    view.querySelector('[data-export]')?.addEventListener('click', () => download('/api/products/export.csv', 'products.csv'));
    const load = async () => {
      const qs = new URLSearchParams({ page: productQuery.page, size: 12, sort: productQuery.sort });
      if (productQuery.search) qs.set('search', productQuery.search);
      if (productQuery.categoryId) qs.set('categoryId', productQuery.categoryId);
      const page = await get('/api/products?' + qs);
      const list = $('#list', view);
      list.innerHTML = table([{ label: 'Product' }, { label: 'Category' }, { label: 'Price', cls: 'num' }, { label: 'On hand' }],
        page.content.map((p) => `<tr class="clickable" data-id="${p.id}">
          <td><div class="person">${thumb(p)}<div class="grow"><div class="strong">${esc(p.name)}</div><div class="sku">${esc(p.sku)}</div></div></div></td>
          <td class="muted">${esc(p.categoryName || 'Uncategorised')}</td>
          <td class="num strong">${money(p.price)}</td><td>${meter(p.stockQuantity, p.lowStockThreshold)}</td></tr>`),
        { emptyTitle: 'No products match', emptyText: 'Change the search or filter.' });
      const bar = pager(page, (n) => { productQuery.page = n; load(); });
      if (bar) list.firstElementChild.appendChild(bar);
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
    const edit = can('PRODUCTS_MANAGE');
    const ro = edit ? '' : 'disabled';
    drawer.open(id ? p.name : 'New product', `
      <form novalidate>
        ${field('name', 'Name', input('name', p.name, `maxlength="150" ${ro}`))}
        <div class="row">
          ${field('sku', 'SKU', input('sku', p.sku, `maxlength="40" ${ro}`), 'Letters, digits and dashes')}
          ${field('categoryId', 'Category', select('categoryId', [{ value: '', label: 'Uncategorised' }, ...categories.map((c) => ({ value: c.id, label: c.name }))], p.categoryId, ro))}
        </div>
        <div class="row">
          ${field('price', 'Price (EUR)', input('price', p.price, `type="number" min="0" step="0.01" ${ro}`))}
          ${field('lowStockThreshold', 'Reorder level', input('lowStockThreshold', p.lowStockThreshold ?? 5, `type="number" min="0" ${ro}`), 'Flagged as low at or below this')}
        </div>
        ${field('description', 'Description', textarea('description', p.description, `maxlength="1000" rows="3" ${ro}`))}
        ${!id ? '<p class="muted small">New products start with zero stock. Receive a purchase to fill the shelf.</p>' : ''}
        ${edit ? `<div class="drawer-foot">${id ? `<button type="button" class="btn btn-danger" data-delete>${I.trash}Delete</button>` : ''}<span class="spacer"></span><button type="submit" class="btn btn-primary">${id ? 'Save changes' : 'Create product'}</button></div><div data-confirm></div>` : ''}
      </form>
      ${id ? `${edit ? `<div class="drawer-section"><h3>Photo</h3><div class="photo">
          <div class="photo-pic">${productImage(p)}</div>
          <div><p class="muted small" style="margin:0 0 10px">${p.imageUrl ? 'Uploaded photo.' : 'No photo yet, so a drawing is shown.'} JPG, PNG or WebP up to 3 MB.</p>
            <div class="actions"><label class="btn btn-sm">${I.plus}${p.imageUrl ? 'Replace' : 'Upload photo'}<input type="file" accept="image/jpeg,image/png,image/webp" data-photo hidden></label>
            ${p.imageUrl ? '<button type="button" class="btn btn-sm btn-danger" data-remove-photo>Remove</button>' : ''}</div></div></div></div>` : ''}
        <div class="drawer-section"><h3>On hand</h3>${meter(p.stockQuantity, p.lowStockThreshold)}</div>
        <div class="drawer-section"><h3>Price history</h3>
          ${table([{ label: 'From' }, { label: 'Price', cls: 'num' }], prices.map((h, i) => `<tr><td class="muted">${dateTime(h.validFrom)}${i === 0 ? ' (current)' : ''}</td><td class="num strong">${money(h.price)}</td></tr>`))}
        </div>` : ''}`, (body) => {
      if (!edit) return;
      onSubmit(body.querySelector('form'), async (v) => {
        const payload = { name: v.name, sku: v.sku, description: orNull(v.description), categoryId: numOrNull(v.categoryId), price: numOrNull(v.price), lowStockThreshold: numOrNull(v.lowStockThreshold) };
        const saved = await api(id ? 'PUT' : 'POST', id ? `/api/products/${id}` : '/api/products', payload);
        drawer.close(); toast(id ? `${saved.name} saved` : `${saved.name} created`); route();
      });
      body.querySelector('[data-photo]')?.addEventListener('change', async (e) => {
        const file = e.target.files[0];
        if (!file) return;
        const data = new FormData(); data.append('file', file);
        try { await api('POST', `/api/products/${id}/image`, data, true); toast('Photo uploaded'); editProduct(id, categories); route(); } catch (err) { toast(err.message, 'error'); }
      });
      body.querySelector('[data-remove-photo]')?.addEventListener('click', async () => {
        try { await api('DELETE', `/api/products/${id}/image`); toast('Photo removed'); editProduct(id, categories); route(); } catch (err) { toast(err.message, 'error'); }
      });
      body.querySelector('[data-delete]')?.addEventListener('click', () => confirmInline(body.querySelector('[data-confirm]'),
        `Delete ${p.name}? It leaves the catalogue; past orders keep it.`, 'Delete product',
        async () => { await api('DELETE', `/api/products/${id}`); drawer.close(); toast(`${p.name} deleted`); route(); }));
    });
  }

  // ---------- Stock ----------

  let stockTab = 'levels';

  async function renderStock() {
    view.innerHTML = pageHead('Stock', 'What is on the shelves, and every change that got it there.',
      [can('STOCK_ADJUST') && '<button class="btn" data-adjust>Adjust stock</button>',
        can('PURCHASES_CREATE') && `<a class="btn btn-primary" href="#/purchases/new">${I.plus}Receive goods</a>`].filter(Boolean).join('')) + `
      <div class="toolbar"><div class="tabs" role="group" aria-label="View">
        <button data-tab="levels" class="${stockTab === 'levels' ? 'on' : ''}">Levels</button>
        <button data-tab="movements" class="${stockTab === 'movements' ? 'on' : ''}">History</button>
      </div></div><div id="list">${loading()}</div>`;
    $$('[data-tab]', view).forEach((b) => b.addEventListener('click', () => { stockTab = b.dataset.tab; renderStock(); }));
    view.querySelector('[data-adjust]')?.addEventListener('click', () => adjustStock());
    const list = $('#list', view);
    if (stockTab === 'levels') {
      const stock = await get('/api/stock');
      const total = stock.reduce((s, x) => s + Number(x.stockValue), 0);
      const low = stock.filter((s) => s.lowStock).length;
      list.innerHTML = `<section class="figures">
          <div class="figure"><div class="label">Products tracked</div><div class="value">${stock.length}</div></div>
          <div class="figure"><div class="label">Units on hand</div><div class="value">${stock.reduce((s, x) => s + x.quantity, 0)}</div></div>
          <div class="figure ${low ? 'alert' : ''}"><div class="label">At or below reorder level</div><div class="value">${low}</div></div>
          <div class="figure"><div class="label">Value at selling price</div><div class="value">${moneyShort(total)}</div></div>
        </section>` + table(
        [{ label: 'Product' }, { label: 'On hand' }, { label: 'Reorder at', cls: 'num' }, { label: 'Unit price', cls: 'num' }, { label: 'Value', cls: 'num' }, { label: '' }],
        stock.map((s) => `<tr>
          <td><div class="strong">${esc(s.productName)}</div><div class="sku">${esc(s.sku)}, ${esc(s.categoryName || 'Uncategorised')}</div></td>
          <td>${meter(s.quantity, s.lowStockThreshold)}</td><td class="num muted">${s.lowStockThreshold}</td>
          <td class="num">${money(s.unitPrice)}</td><td class="num strong">${money(s.stockValue)}</td>
          <td class="actions-cell">${can('STOCK_ADJUST') ? `<button class="btn btn-sm btn-ghost" data-adjust-id="${s.productId}">Adjust</button>` : ''}</td></tr>`),
        { emptyTitle: 'No products yet', emptyText: '' });
      $$('[data-adjust-id]', list).forEach((b) => b.addEventListener('click', () => adjustStock(b.dataset.adjustId)));
    } else {
      const moves = await get('/api/stock/movements');
      list.innerHTML = table(
        [{ label: 'When' }, { label: 'Product' }, { label: 'Type' }, { label: 'Change', cls: 'num' }, { label: 'After', cls: 'num' }, { label: 'Reference' }],
        moves.map((m) => `<tr><td class="muted">${dateTime(m.createdAt)}</td><td class="strong">${esc(m.productName)}</td><td>${movePill(m.type)}</td>
          <td class="num strong" style="color:${m.quantityChange > 0 ? 'var(--ok)' : 'var(--ink)'}">${m.quantityChange > 0 ? '+' : ''}${m.quantityChange}</td>
          <td class="num">${m.quantityAfter}</td><td class="muted small">${esc(m.reference || '')}</td></tr>`),
        { emptyTitle: 'No stock changes yet', emptyText: '' });
    }
  }

  async function adjustStock(productId) {
    const [products, r] = await Promise.all([lookups.products(), rules()]);
    const limited = !can('APPROVALS_DECIDE');
    drawer.open('Adjust stock', `
      <p class="muted" style="margin-top:0">For stock counts, damaged goods or losses. Purchases and orders update stock by themselves.</p>
      ${limited ? `<div class="notice">${I.info}<div>Changes of more than <strong>${r.stockAdjustmentThreshold} units</strong> go to a manager for approval before the stock moves.</div></div>` : ''}
      <form novalidate>
        ${field('productId', 'Product', select('productId', [{ value: '', label: 'Choose a product…' }, ...products.map((p) => ({ value: p.id, label: `${p.name} (${p.stockQuantity} on hand)` }))], productId))}
        ${field('quantityChange', 'Change', input('quantityChange', '', 'type="number" step="1" placeholder="e.g. -2 or 10"'), 'Negative removes stock, positive adds it')}
        ${field('reason', 'Reason', input('reason', '', 'maxlength="120" placeholder="e.g. Damaged in transit"'))}
        <div class="drawer-foot"><span class="spacer"></span><button type="submit" class="btn btn-primary">Save adjustment</button></div>
      </form>`, (body) => {
      const form = body.querySelector('form');
      const btn = form.querySelector('[type=submit]');
      form.querySelector('#f-quantityChange').addEventListener('input', (e) => {
        btn.textContent = limited && Math.abs(Number(e.target.value)) > r.stockAdjustmentThreshold ? 'Send for approval' : 'Save adjustment';
      });
      onSubmit(form, async (v) => {
        const res = await api('POST', '/api/stock/adjustments', { productId: numOrNull(v.productId), quantityChange: numOrNull(v.quantityChange), reason: v.reason });
        drawer.close();
        if (res.approval) sentForApproval(res.approval);
        else toast(`${res.movement.productName}: ${res.movement.quantityChange > 0 ? '+' : ''}${res.movement.quantityChange}, now ${res.movement.quantityAfter} on hand`);
        route();
      });
    });
  }

  // ---------- Purchases ----------

  async function renderPurchases() {
    view.innerHTML = pageHead('Purchases', 'Deliveries from suppliers. Received goods are added to stock; large orders wait for approval first.',
      can('PURCHASES_CREATE') ? `<a class="btn btn-primary" href="#/purchases/new">${I.plus}Receive goods</a>` : '') + `<div id="list">${loading()}</div>`;
    const purchases = await get('/api/purchases');
    const list = $('#list', view);
    list.innerHTML = table(
      [{ label: 'Date' }, { label: 'Supplier' }, { label: 'Invoice' }, { label: 'Status' }, { label: 'Units', cls: 'num' }, { label: 'Total cost', cls: 'num' }],
      purchases.map((p) => `<tr class="clickable" data-id="${p.id}">
        <td class="muted">${date(p.purchaseDate)}</td><td class="strong">${esc(p.supplierName)}</td>
        <td class="muted">${esc(p.invoiceNumber || '—')}</td><td>${statusPill(p.status)}</td>
        <td class="num">${p.itemCount}</td><td class="num strong">${money(p.totalAmount)}</td></tr>`),
      { emptyTitle: 'No purchases yet', emptyText: '' });
    bindRows(list, async (id) => {
      const p = await get(`/api/purchases/${id}`);
      drawer.open(p.supplierName, `
        <dl class="facts"><dt>Status</dt><dd>${statusPill(p.status)}</dd><dt>Date</dt><dd>${date(p.purchaseDate)}</dd><dt>Invoice</dt><dd>${esc(p.invoiceNumber || '—')}</dd>${p.note ? `<dt>Note</dt><dd>${esc(p.note)}</dd>` : ''}</dl>
        ${p.status === 'PENDING_APPROVAL' ? `<div class="notice warn" style="margin-top:16px">${I.clock}<div>These goods are not in stock yet. A manager has to approve the purchase first.${can('APPROVALS_DECIDE') ? ' <a href="#/approvals">Open approvals</a>' : ''}</div></div>` : ''}
        ${p.status === 'REJECTED' ? `<div class="notice warn" style="margin-top:16px">${I.x}<div>A manager rejected this purchase, so nothing was added to stock.</div></div>` : ''}
        <div class="drawer-section"><h3>Items</h3>
        ${table([{ label: 'Product' }, { label: 'Qty', cls: 'num' }, { label: 'Unit cost', cls: 'num' }, { label: 'Total', cls: 'num' }],
          p.items.map((i) => `<tr><td>${esc(i.productName)}<div class="sku">${esc(i.sku)}</div></td><td class="num">${i.quantity}</td><td class="num">${money(i.unitCost)}</td><td class="num strong">${money(i.lineTotal)}</td></tr>`))}
        <div class="total"><span class="muted">Total cost</span><strong>${money(p.totalAmount)}</strong></div></div>`);
    });
  }

  async function newPurchase() {
    const [products, r] = await Promise.all([lookups.products(), rules()]);
    const limited = !can('APPROVALS_DECIDE');
    drawer.open('Receive goods', `
      ${limited ? `<div class="notice">${I.info}<div>Purchases over <strong>${money(r.purchaseThreshold)}</strong> are held until a manager approves them.</div></div>` : ''}
      <form novalidate>
        ${field('supplierName', 'Supplier', input('supplierName', '', 'maxlength="120"'))}
        <div class="row">${field('invoiceNumber', 'Invoice number', input('invoiceNumber', '', 'maxlength="40"'))}${field('purchaseDate', 'Date received', input('purchaseDate', today(), `type="date" max="${today()}"`))}</div>
        <div class="drawer-section" data-field="items"><h3>Items</h3><div class="lines"></div>
          <button type="button" class="btn btn-sm" data-add-line>${I.plus}Add a product</button></div>
        <div class="total"><span class="muted">Total cost</span><strong data-total>${money(0)}</strong></div>
        <div style="margin-top:16px">${field('note', 'Note (optional)', textarea('note', '', 'maxlength="500" rows="2"'))}</div>
        <div class="drawer-foot"><span class="muted small" data-hint></span><span class="spacer"></span><button type="submit" class="btn btn-primary">Save purchase</button></div>
      </form>`, (body) => {
      const form = body.querySelector('form');
      const totalEl = body.querySelector('[data-total]');
      const hint = body.querySelector('[data-hint]');
      const read = linesEditor(form, products, true, (lines) => {
        const total = lines.reduce((s, l) => s + (l.unitCost || 0) * (l.quantity || 0), 0);
        totalEl.textContent = money(total);
        hint.textContent = limited && total > Number(r.purchaseThreshold) ? 'Over the limit: this goes to a manager' : '';
      });
      onSubmit(form, async (v) => {
        const items = read().map((l) => ({ productId: l.productId, quantity: l.quantity, unitCost: l.unitCost }));
        const saved = await api('POST', '/api/purchases', { supplierName: v.supplierName, invoiceNumber: orNull(v.invoiceNumber), purchaseDate: orNull(v.purchaseDate), note: orNull(v.note), items });
        drawer.close();
        if (saved.status === 'PENDING_APPROVAL') { toast(`Purchase from ${saved.supplierName} sent for approval`, 'wait'); refreshInbox(); }
        else toast(`Received: ${saved.itemCount} units added to stock`);
        if (location.hash !== '#/purchases') location.hash = '#/purchases'; else route();
      });
    });
  }

  // ---------- Categories ----------

  async function renderCategories() {
    const edit = can('CATEGORIES_MANAGE');
    view.innerHTML = pageHead('Categories', 'Products are grouped in a tree, for example Electronics, then Smartphones.',
      edit ? `<button class="btn btn-primary" data-new>${I.plus}New category</button>` : '') + `<div id="list">${loading()}</div>`;
    const cats = await lookups.categories();
    const children = (pid) => cats.filter((c) => (c.parentId ?? null) === pid);
    const node = (c) => `<li><div class="tree-node">
        <div class="grow"><div class="name">${esc(c.name)}</div>${c.description ? `<div class="sku">${esc(c.description)}</div>` : ''}</div>
        <span class="pill plain">${plural(c.productCount, 'product')}</span>
        ${edit ? `<div class="actions"><button class="icon-btn" data-sub="${c.id}" title="Add sub-category" aria-label="Add a sub-category to ${esc(c.name)}">${I.sub}</button>
          <button class="icon-btn" data-edit="${c.id}" title="Edit" aria-label="Edit ${esc(c.name)}">${I.edit}</button></div>` : ''}
      </div>${children(c.id).length ? `<ul>${children(c.id).map(node).join('')}</ul>` : ''}</li>`;
    const list = $('#list', view);
    list.innerHTML = `<div class="table-wrap">${cats.length ? `<ul class="tree">${children(null).map(node).join('')}</ul>` : empty('No categories yet')}</div>`;
    view.querySelector('[data-new]')?.addEventListener('click', () => editCategory(null, cats));
    $$('[data-edit]', list).forEach((b) => b.onclick = () => editCategory(Number(b.dataset.edit), cats));
    $$('[data-sub]', list).forEach((b) => b.onclick = () => editCategory(null, cats, Number(b.dataset.sub)));
  }

  function editCategory(id, cats, parentId = null) {
    const c = id ? cats.find((x) => x.id === id) : { parentId };
    const blocked = new Set(id ? [id] : []);
    let grew = true;
    while (grew) { grew = false; cats.forEach((x) => { if (blocked.has(x.parentId) && !blocked.has(x.id)) { blocked.add(x.id); grew = true; } }); }
    drawer.open(id ? `Edit ${c.name}` : 'New category', `
      <form novalidate>
        ${field('name', 'Name', input('name', c.name, 'maxlength="100"'))}
        ${field('parentId', 'Parent category', select('parentId', [{ value: '', label: 'None (top level)' }, ...cats.filter((x) => !blocked.has(x.id)).map((x) => ({ value: x.id, label: x.name }))], c.parentId))}
        ${field('description', 'Description', textarea('description', c.description, 'maxlength="500" rows="3"'))}
        <div class="drawer-foot">${id ? `<button type="button" class="btn btn-danger" data-delete>${I.trash}Delete</button>` : ''}<span class="spacer"></span><button type="submit" class="btn btn-primary">${id ? 'Save changes' : 'Create category'}</button></div>
        <div data-confirm></div>
      </form>`, (body) => {
      onSubmit(body.querySelector('form'), async (v) => {
        const saved = await api(id ? 'PUT' : 'POST', id ? `/api/categories/${id}` : '/api/categories', { name: v.name, description: orNull(v.description), parentId: numOrNull(v.parentId) });
        drawer.close(); toast(id ? `${saved.name} saved` : `${saved.name} created`); route();
      });
      body.querySelector('[data-delete]')?.addEventListener('click', () => confirmInline(body.querySelector('[data-confirm]'),
        `Delete ${c.name}? Categories that still hold products or sub-categories cannot be deleted.`, 'Delete category',
        async () => { await api('DELETE', `/api/categories/${id}`); drawer.close(); toast(`${c.name} deleted`); route(); }));
    });
  }

  // ---------- Reports ----------

  const reportRange = { preset: '90' };

  function rangeOf(preset) {
    const to = new Date();
    const from = new Date(to);
    if (preset === 'year') from.setMonth(0, 1); else from.setDate(to.getDate() - Number(preset) + 1);
    const iso = (d) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
    return { from: iso(from), to: iso(to) };
  }

  async function renderReports() {
    const presets = [['30', '30 days'], ['90', '90 days'], ['365', '12 months'], ['year', 'This year']];
    const { from, to } = rangeOf(reportRange.preset);
    view.innerHTML = pageHead('Reports', `Sales from ${date(from)} to ${date(to)}. Cancelled orders are left out.`,
      '<button class="btn" data-export>Download CSV</button>') + `
      <div class="toolbar"><div class="tabs" role="group" aria-label="Period">${presets.map(([v, l]) => `<button data-preset="${v}" class="${v === reportRange.preset ? 'on' : ''}">${l}</button>`).join('')}</div></div>
      <div id="report">${loading()}</div>`;
    $$('[data-preset]', view).forEach((b) => b.onclick = () => { reportRange.preset = b.dataset.preset; renderReports(); });
    view.querySelector('[data-export]').onclick = () => download(`/api/reports/sales.csv?from=${from}&to=${to}`, 'sales.csv');
    const r = await get(`/api/reports/sales?from=${from}&to=${to}`);
    const fig = (label, value) => `<div class="figure"><div class="label">${label}</div><div class="value">${value}</div></div>`;
    const months = r.byMonth.map((m) => ({ total: m.revenue, label: new Date(m.label + '-01').toLocaleDateString('en-GB', { month: 'short', year: '2-digit' }) }));
    $('#report', view).innerHTML = `
      <section class="figures">${fig('Revenue', moneyShort(r.revenue))}${fig('Orders', r.orders)}${fig('Average order', money(r.averageOrderValue))}${fig('Units sold', r.unitsSold)}${fig('Cancelled', r.cancelledOrders)}</section>
      <div class="grid-2">
        <div class="stack">
          <section class="panel"><div class="panel-head"><h2>Revenue by month</h2></div><div class="panel-body">${r.orders ? barChart(months, { monthly: true }) : '<p class="muted">No sales in this period.</p>'}</div></section>
          <section class="panel"><div class="panel-head"><h2>Top customers</h2></div><div class="panel-body" style="padding:10px 0 0">
            ${table([{ label: 'Customer' }, { label: 'Orders', cls: 'num' }, { label: 'Revenue', cls: 'num' }],
              r.topCustomers.map((c) => `<tr><td><div class="person">${avatar(c.name)}<div class="grow"><div class="strong">${esc(c.name)}</div><div class="sku">${esc(c.email)}</div></div></div></td><td class="num">${c.orders}</td><td class="num strong">${money(c.revenue)}</td></tr>`),
              { emptyTitle: 'No customers in this period' })}</div></section>
        </div>
        <div class="stack">
          <section class="panel"><div class="panel-head"><h2>Revenue by category</h2></div><div class="panel-body">${r.byCategory.length ? hbars(r.byCategory, (s) => Number(s.revenue), (s) => money(s.revenue)) : '<p class="muted">No sales.</p>'}</div></section>
          <section class="panel"><div class="panel-head"><h2>Units by category</h2></div><div class="panel-body">${r.byCategory.length ? hbars([...r.byCategory].sort((a, b) => b.units - a.units), (s) => s.units, (s) => `${s.units} units`) : '<p class="muted">No sales.</p>'}</div></section>
        </div>
      </div>`;
  }

  // ---------- Owner console ----------

  const AUDIT_KIND = (action) => {
    if (action.startsWith('approval')) return ['approval', I.shield];
    if (action.startsWith('stock') || action.startsWith('purchase')) return ['stock', I.stock];
    if (action.startsWith('order') || action.startsWith('customer')) return ['order', I.orders];
    if (action.startsWith('auth')) return ['auth', I.login];
    if (action.startsWith('staff') || action.startsWith('settings')) return ['', I.key];
    return ['', I.products];
  };
  const ACTION_LABEL = {
    'auth.login': 'Signed in', 'order.create': 'Created an order', 'order.complete': 'Shipped an order', 'order.cancel': 'Cancelled an order',
    'stock.adjust': 'Adjusted stock', 'purchase.create': 'Booked a purchase', 'approval.request': 'Asked for approval',
    'approval.approve': 'Approved a request', 'approval.reject': 'Rejected a request', 'product.create': 'Added a product',
    'product.price': 'Changed a price', 'product.delete': 'Deleted a product', 'category.create': 'Added a category',
    'category.update': 'Edited a category', 'category.delete': 'Deleted a category', 'customer.create': 'Added a customer',
    'customer.update': 'Edited a customer', 'customer.delete': 'Removed a customer', 'staff.create': 'Added a team member',
    'staff.role': 'Changed a role', 'staff.deactivate': 'Deactivated an account', 'staff.password': 'Reset a password',
    'settings.update': 'Changed approval rules',
  };
  const timeline = (entries) => `<ul class="timeline">${entries.map((e) => {
    const [kind, icon] = AUDIT_KIND(e.action);
    return `<li><time datetime="${esc(e.createdAt)}">${dateTime(e.createdAt)}</time><span class="dot ${kind}">${icon}</span>
      <div class="what"><b>${esc(e.actorName)}</b> ${esc((ACTION_LABEL[e.action] || e.action).toLowerCase())}${e.actorRole ? ` <span class="faint small">(${esc(e.actorRole.charAt(0) + e.actorRole.slice(1).toLowerCase())})</span>` : ''}
      ${e.details ? `<small>${esc(e.details)}</small>` : ''}</div></li>`;
  }).join('')}</ul>`;

  const consoleBanner = () => `<div class="console-banner">${I.shield}<span>Owner console. Changes here affect what everyone else can do, and every change is written to the audit log.</span></div>`;

  async function renderConsole() {
    view.innerHTML = consoleBanner() + pageHead('Console overview', '') + loading();
    const o = await get('/api/console/overview');
    const fig = (label, value, foot = '', cls = '') => `<div class="figure ${cls}"><div class="label">${label}</div><div class="value">${value}</div><div class="foot">${foot}</div></div>`;
    view.innerHTML = consoleBanner() + pageHead('Console overview', 'Your team, the approval chain and what happened recently.',
      `<a class="btn" href="#/rules">Approval rules</a><a class="btn btn-primary" href="#/team/new">${I.plus}Add team member</a>`) + `
      <section class="figures">
        ${fig('Team members', o.staffCount, Object.entries(o.staffByRole).map(([r, n]) => `${n} ${r.toLowerCase()}`).join(', '))}
        ${fig('Waiting for approval', o.pendingApprovals, o.pendingApprovals ? '<a href="#/approvals">Review now</a>' : 'Inbox is clear', o.pendingApprovals ? 'alert' : '')}
        ${fig('Decisions, 30 days', o.approvedLast30Days + o.rejectedLast30Days, `${o.approvedLast30Days} approved, ${o.rejectedLast30Days} rejected`)}
        ${fig('Audit events, 24 h', o.auditEventsLast24h, '<a href="#/audit">Open the log</a>')}
      </section>
      <div class="grid-2">
        <section class="panel"><div class="panel-head"><h2>Recent activity</h2><a href="#/audit">Full audit log</a></div>
          <div class="panel-body">${o.recentActivity.length ? timeline(o.recentActivity) : '<p class="muted">Nothing recorded yet.</p>'}</div></section>
        <div class="stack">
          <section class="panel"><div class="panel-head"><h2>Approval chain</h2><a href="#/rules">Change</a></div>
            <div class="panel-body"><ul class="list">
              <li><div class="grow">Purchases above</div><strong>${money(o.rules.purchaseThreshold)}</strong></li>
              <li><div class="grow">Stock corrections above</div><strong>${o.rules.stockAdjustmentThreshold} units</strong></li>
              <li><div class="grow">Order cancellations</div><strong>${o.rules.orderCancelNeedsApproval ? 'Need approval' : 'Free'}</strong></li>
            </ul><p class="muted small" style="margin:12px 0 0">Applies to warehouse and sales staff. Managers and owners act directly.</p></div></section>
          <section class="panel"><div class="panel-head"><h2>Last seen</h2><a href="#/team">Team</a></div>
            <div class="panel-body"><ul class="list">${o.staff.map((s) => `<li>${avatar(s.name)}<div class="grow"><div class="strong">${esc(s.name)}</div><div class="sku">${ago(s.lastLoginAt)}</div></div>${roleChip(s.role, s.roleLabel)}</li>`).join('')}</ul></div></section>
        </div>
      </div>`;
  }

  const TIERS = [
    { roles: ['OWNER'], step: 3, name: 'Owner', text: 'Runs the business. Manages the team, the approval rules and reads the audit log.' },
    { roles: ['MANAGER'], step: 2, name: 'Manager', text: 'Runs the floor. Can do everything in the back office and signs off requests.' },
    { roles: ['WAREHOUSE', 'SALES'], step: 1, name: 'Staff', text: 'Warehouse receives and counts goods; sales takes and looks after orders.' },
  ];
  const PERM_LABEL = {
    DASHBOARD_VIEW: 'Overview', ORDERS_VIEW: 'See orders', ORDERS_CREATE: 'Take orders', ORDERS_FULFIL: 'Ship orders', ORDERS_CANCEL: 'Cancel orders',
    CUSTOMERS_VIEW: 'See customers', CUSTOMERS_MANAGE: 'Edit customers', PRODUCTS_VIEW: 'See products', PRODUCTS_MANAGE: 'Edit products & prices',
    CATEGORIES_VIEW: 'See categories', CATEGORIES_MANAGE: 'Edit categories', STOCK_VIEW: 'See stock', STOCK_ADJUST: 'Adjust stock',
    PURCHASES_VIEW: 'See purchases', PURCHASES_CREATE: 'Receive goods', REPORTS_VIEW: 'Reports', APPROVALS_DECIDE: 'Decide approvals',
    STAFF_MANAGE: 'Manage team', AUDIT_VIEW: 'Audit log', SETTINGS_MANAGE: 'Approval rules',
  };

  async function renderTeam() {
    view.innerHTML = consoleBanner() + pageHead('Team & roles', '') + loading();
    const [staff, roles] = await Promise.all([get('/api/staff'), get('/api/staff/roles')]);
    const roleInfo = Object.fromEntries(roles.map((r) => [r.role, r]));
    view.innerHTML = consoleBanner() + pageHead('Team & roles', 'Three tiers. Each tier sees and does a bit less than the one above it. Click a person to change their role, reset their password or deactivate them.',
      `<button class="btn btn-primary" data-new>${I.plus}Add team member</button>`) + `
      <section class="panel"><div class="ladder">${TIERS.map((t) => {
        const people = staff.filter((u) => t.roles.includes(u.role));
        return `<div class="tier ${t.step === 3 ? 'top' : ''}">
          <div class="tier-name"><span class="tier-step">${t.step}</span><div><h3>${t.name}</h3><p>${t.text}</p></div></div>
          <div>
            <div class="tier-people">${people.map((u) => `<button class="member" data-member="${u.id}">${avatar(u.fullName)}<span><strong>${esc(u.fullName)}${u.id === session.user.id ? ' (you)' : ''}</strong><small>${esc(u.roleLabel)}, seen ${ago(u.lastLoginAt)}</small></span></button>`).join('')}
              <button class="member add" data-new-role="${t.roles[0]}">${I.plus} Add ${t.step === 1 ? 'staff' : t.name.toLowerCase()}</button></div>
            ${t.roles.map((r) => {
              // Higher tiers only list what they add on top of the tier below
              const below = t.step === 3 ? roleInfo.MANAGER.permissions : t.step === 2 ? [...roleInfo.WAREHOUSE.permissions, ...roleInfo.SALES.permissions] : [];
              const shown = roleInfo[r].permissions.filter((p) => !below.includes(p));
              const lead = t.step === 3 ? 'Everything a manager can, plus' : t.step === 2 ? 'Everything staff can, plus' : `${roleInfo[r].label}:`;
              return `<div class="tier-perms"><span class="perm" style="background:none;border:0;padding-left:0;font-weight:600;color:var(--ink)">${lead}</span>${shown.map((p) => `<span class="perm">${PERM_LABEL[p] || p}</span>`).join('')}</div>`;
            }).join('')}
          </div></div>`;
      }).join('')}</div></section>
      <section class="panel" style="margin-top:16px"><div class="panel-head"><h2>Who can do what</h2></div><div class="panel-body" style="padding:12px 0 0">
        <div class="table-wrap"><div class="scroll"><table class="matrix"><thead><tr><th>Permission</th>${roles.map((r) => `<th>${esc(r.label)}</th>`).join('')}</tr></thead>
        <tbody>${Object.keys(PERM_LABEL).map((p) => `<tr><td>${PERM_LABEL[p]}</td>${roles.map((r) => r.permissions.includes(p) ? `<td class="yes">${I.check}</td>` : '<td class="no">–</td>').join('')}</tr>`).join('')}</tbody></table></div></div>
      </div></section>`;
    view.querySelector('[data-new]').onclick = () => newStaff(roles);
    $$('[data-new-role]', view).forEach((b) => b.onclick = () => newStaff(roles, b.dataset.newRole));
    $$('[data-member]', view).forEach((b) => b.onclick = () => openStaff(staff.find((u) => String(u.id) === b.dataset.member), roles));
  }

  const roleOptions = (roles) => roles.map((r) => ({ value: r.role, label: r.label }));

  function newStaff(roles, role = 'SALES') {
    drawer.open('Add team member', `
      <form novalidate>
        <div class="row">${field('firstName', 'First name', input('firstName', '', 'maxlength="60"'))}${field('lastName', 'Last name', input('lastName', '', 'maxlength="60"'))}</div>
        ${field('email', 'Work email', input('email', '', 'type="email" maxlength="120"'), 'They sign in with this.')}
        ${field('role', 'Role', select('role', roleOptions(roles), role))}
        ${field('password', 'Starting password', input('password', '', 'type="password" autocomplete="new-password"'), 'At least 8 characters. Share it with them in person.')}
        <div class="drawer-foot"><span class="spacer"></span><button type="submit" class="btn btn-primary">Add to the team</button></div>
      </form>`, (body) => onSubmit(body.querySelector('form'), async (v) => {
      const saved = await api('POST', '/api/staff', { firstName: v.firstName, lastName: v.lastName, email: v.email, role: v.role, password: v.password });
      drawer.close(); toast(`${saved.fullName} added as ${saved.roleLabel.toLowerCase()}`); route();
    }));
  }

  function openStaff(u, roles) {
    const self = u.id === session.user.id;
    drawer.open(u.fullName, `
      <div class="person" style="margin-bottom:16px">${avatar(u.fullName, 'lg')}<div class="grow"><div class="strong">${esc(u.email)}</div><div class="sku">Joined ${date(u.createdAt)}, last signed in ${ago(u.lastLoginAt)}</div></div>${roleChip(u.role, u.roleLabel)}</div>
      ${self ? `<div class="notice">${I.info}<div>This is your own account. Another owner has to change your role or deactivate you.</div></div>` : `
      <form novalidate data-role>
        ${field('role', 'Role', select('role', roleOptions(roles), u.role), 'Takes effect the next time they sign in.')}
        <button type="submit" class="btn btn-sm">Change role</button>
      </form>`}
      <div class="drawer-section"><h3>Reset password</h3>
        <form novalidate data-password>${field('password', 'New password', input('password', '', 'type="password" autocomplete="new-password"'))}<button type="submit" class="btn btn-sm">${I.key}Set password</button></form>
      </div>
      ${self ? '' : `<div class="drawer-section"><h3>Access</h3><p class="muted small" style="margin:0 0 10px">Deactivated accounts can no longer sign in. Their history stays in the audit log.</p>
        <button class="btn btn-danger btn-sm" data-deactivate>Deactivate account</button><div data-confirm></div></div>`}`, (body) => {
      const roleForm = body.querySelector('[data-role]');
      if (roleForm) onSubmit(roleForm, async (v) => { const s = await api('PUT', `/api/staff/${u.id}/role`, { role: v.role }); drawer.close(); toast(`${s.fullName} is now ${s.roleLabel.toLowerCase()}`); route(); });
      onSubmit(body.querySelector('[data-password]'), async (v) => { await api('PUT', `/api/staff/${u.id}/password`, { password: v.password }); toast(`Password changed for ${u.fullName}`); body.querySelector('[data-password]').reset(); });
      body.querySelector('[data-deactivate]')?.addEventListener('click', () => confirmInline(body.querySelector('[data-confirm]'),
        `Deactivate ${u.fullName}? They are signed out at their next request.`, 'Deactivate',
        async () => { await api('DELETE', `/api/staff/${u.id}`); drawer.close(); toast(`${u.fullName} deactivated`); route(); }));
    });
  }

  async function renderRules() {
    const r = await get('/api/settings/approval-rules');
    view.innerHTML = consoleBanner() + pageHead('Approval rules', 'When does an action need a second person? These limits apply to warehouse and sales staff; managers and owners are trusted to act directly.') + `
      <form novalidate class="panel" id="rules-form">
        <div class="rule"><div><h3>Large purchases</h3><p>A delivery worth more than this is booked, but the goods only count as stock once a manager approves it.</p></div>
          <div data-field="purchaseThreshold"><div class="affix"><span class="pre">€</span><input name="purchaseThreshold" type="number" min="0" step="50" value="${r.purchaseThreshold}" aria-label="Purchase limit in euro"></div></div></div>
        <div class="rule"><div><h3>Large stock corrections</h3><p>Adding or removing more units than this in one adjustment needs approval. Small count fixes go straight through.</p></div>
          <div data-field="stockAdjustmentThreshold"><div class="affix"><input name="stockAdjustmentThreshold" type="number" min="0" step="1" value="${r.stockAdjustmentThreshold}" aria-label="Unit limit"><span class="post">units</span></div></div></div>
        <div class="rule"><div><h3>Order cancellations</h3><p>When on, staff can only request a cancellation. The order stays pending, with its stock reserved, until a manager decides.</p></div>
          <label class="switch"><input type="checkbox" name="orderCancelNeedsApproval" ${r.orderCancelNeedsApproval ? 'checked' : ''}><i></i><span data-switch-label>${r.orderCancelNeedsApproval ? 'Needs approval' : 'Staff cancel freely'}</span></label></div>
        <div class="rule" style="background:var(--sunken)"><div class="muted small">Every change is recorded in the audit log with the old and new values.</div>
          <div style="justify-self:end"><button type="submit" class="btn btn-primary">Save rules</button></div></div>
      </form>`;
    const form = $('#rules-form');
    const toggle = form.querySelector('[name=orderCancelNeedsApproval]');
    toggle.addEventListener('change', () => { form.querySelector('[data-switch-label]').textContent = toggle.checked ? 'Needs approval' : 'Staff cancel freely'; });
    onSubmit(form, async (v) => {
      session.rules = await api('PUT', '/api/settings/approval-rules', {
        purchaseThreshold: numOrNull(v.purchaseThreshold), stockAdjustmentThreshold: numOrNull(v.stockAdjustmentThreshold), orderCancelNeedsApproval: toggle.checked,
      });
      toast('Approval rules saved');
    });
  }

  const auditQuery = { action: '', search: '', page: 0 };

  async function renderAudit() {
    const filters = [['', 'Everything'], ['approval', 'Approvals'], ['stock', 'Stock'], ['purchase', 'Purchases'], ['order', 'Orders'], ['staff', 'Team'], ['auth', 'Sign-ins']];
    view.innerHTML = consoleBanner() + pageHead('Audit log', 'Who did what, and when. Entries cannot be edited or deleted.') + `
      <div class="toolbar"><div class="tabs" role="group" aria-label="Filter">${filters.map(([v, l]) => `<button data-action="${v}" class="${v === auditQuery.action ? 'on' : ''}">${l}</button>`).join('')}</div>
      <label class="search">${I.search}<input type="search" placeholder="Person or detail" aria-label="Search the audit log" value="${esc(auditQuery.search)}" data-search></label></div>
      <div id="list">${loading()}</div>`;
    $$('[data-action]', view).forEach((b) => b.onclick = () => { auditQuery.action = b.dataset.action; auditQuery.page = 0; renderAudit(); });
    const load = async () => {
      const qs = new URLSearchParams({ page: auditQuery.page, size: 25 });
      if (auditQuery.action) qs.set('action', auditQuery.action);
      if (auditQuery.search) qs.set('search', auditQuery.search);
      const page = await get('/api/audit?' + qs);
      const list = $('#list', view);
      list.innerHTML = page.content.length ? `<div class="table-wrap"><div class="panel-body">${timeline(page.content)}</div></div>` : `<div class="table-wrap">${empty('Nothing recorded', 'Try another filter.')}</div>`;
      const bar = pager(page, (n) => { auditQuery.page = n; load(); });
      if (bar) list.firstElementChild.appendChild(bar);
    };
    view.querySelector('[data-search]').addEventListener('input', debounce((e) => { auditQuery.search = e.target.value.trim(); auditQuery.page = 0; load(); }));
    await load();
  }

  // ---------- Command palette ----------

  function paletteItems() {
    const pages = [...FLOOR_NAV, ...CONSOLE_NAV].flatMap((g) => g.items)
      .filter((i, idx, all) => (!i.perm || can(i.perm)) && all.findIndex((x) => x.route === i.route) === idx)
      .map((i) => ({ group: 'Go to', label: i.label === 'Overview' && i.route === 'console' ? 'Owner console' : i.label, icon: I[i.icon || i.route], hash: `#/${i.route}` }));
    const actions = [
      can('ORDERS_CREATE') && { group: 'Do', label: 'New order', icon: I.plus, hash: '#/orders/new' },
      can('PURCHASES_CREATE') && { group: 'Do', label: 'Receive goods', icon: I.plus, hash: '#/purchases/new' },
      can('STOCK_ADJUST') && { group: 'Do', label: 'Adjust stock', icon: I.stock, hash: '#/stock/adjust' },
      can('STAFF_MANAGE') && { group: 'Do', label: 'Add team member', icon: I.team, hash: '#/team/new' },
      { group: 'Do', label: 'Switch light / dark theme', icon: I.info, run: toggleTheme },
      { group: 'Do', label: 'Sign out', icon: I.login, run: signOut },
    ].filter(Boolean);
    return [...pages, ...actions];
  }

  function openPalette() {
    if (!session.user || $('.palette-backdrop')) return;
    const wrap = document.createElement('div');
    wrap.className = 'palette-backdrop';
    wrap.innerHTML = `<div class="palette" role="dialog" aria-label="Command palette">
      <div class="palette-input">${I.search}<input placeholder="Type a page or an action" aria-label="Search pages and actions"></div><ul role="listbox"></ul></div>`;
    document.body.appendChild(wrap);
    const inp = wrap.querySelector('input');
    const ul = wrap.querySelector('ul');
    const all = paletteItems();
    let shown = all, at = 0;
    const close = () => wrap.remove();
    const run = (item) => { close(); if (item.run) item.run(); else if (location.hash === item.hash) route(); else location.hash = item.hash; };
    const paint = () => {
      const q = inp.value.trim().toLowerCase();
      shown = all.filter((i) => i.label.toLowerCase().includes(q));
      at = Math.min(at, Math.max(shown.length - 1, 0));
      let last = '';
      ul.innerHTML = shown.length ? shown.map((i, n) => {
        const head = i.group !== last ? `<li class="group">${i.group}</li>` : '';
        last = i.group;
        return `${head}<li data-n="${n}" class="${n === at ? 'on' : ''}" role="option">${i.icon}<span>${esc(i.label)}</span></li>`;
      }).join('') : '<li class="group">No match</li>';
      $$('[data-n]', ul).forEach((li) => { li.onclick = () => run(shown[li.dataset.n]); li.onmousemove = () => { at = Number(li.dataset.n); $$('[data-n]', ul).forEach((x) => x.classList.toggle('on', x === li)); }; });
    };
    inp.addEventListener('input', () => { at = 0; paint(); });
    inp.addEventListener('keydown', (e) => {
      if (e.key === 'ArrowDown') { at = Math.min(at + 1, shown.length - 1); paint(); e.preventDefault(); }
      if (e.key === 'ArrowUp') { at = Math.max(at - 1, 0); paint(); e.preventDefault(); }
      if (e.key === 'Enter' && shown[at]) run(shown[at]);
      if (e.key === 'Escape') close();
    });
    wrap.addEventListener('click', (e) => { if (e.target === wrap) close(); });
    paint();
    inp.focus();
  }
  $('#palette-open').addEventListener('click', openPalette);
  if (!/Mac|iPhone|iPad/.test(navigator.platform)) $('#palette-key').textContent = 'Ctrl K';
  document.addEventListener('keydown', (e) => {
    if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') { e.preventDefault(); openPalette(); }
    if (e.key === 'Escape' && !drawerEl.hidden && !$('.palette-backdrop')) drawer.close();
  });
  window.addEventListener('scroll', () => $('#topbar').classList.toggle('scrolled', window.scrollY > 4), { passive: true });

  // ---------- Sign in ----------

  const loginEl = $('#login');
  const shellEl = $('.shell');
  const DEMO = [
    { role: 'OWNER', step: 3, name: 'Aras Kos', label: 'Owner', email: 'admin@ecommerce.local', pw: 'Admin123!', note: 'Everything, plus the owner console' },
    { role: 'MANAGER', step: 2, name: 'Karolina Wrona', label: 'Manager', email: 'manager@ecommerce.local', pw: 'Manager123!', note: 'Runs the floor and decides approvals' },
    { role: 'WAREHOUSE', step: 1, name: 'Bartek Lis', label: 'Warehouse', email: 'warehouse@ecommerce.local', pw: 'Warehouse123!', note: 'Stock, purchases and shipping' },
    { role: 'SALES', step: 1, name: 'Ola Mazur', label: 'Sales', email: 'sales@ecommerce.local', pw: 'Sales123!', note: 'Orders and customers' },
  ];

  function showLogin(message) {
    session.user = null;
    session.permissions = new Set();
    session.rules = null;
    shellEl.hidden = true;
    drawerEl.hidden = true; backdrop.hidden = true;
    loginEl.hidden = false;
    loginEl.className = 'login';
    loginEl.innerHTML = `
      <section class="login-form">
        <a class="brand" href="#"><span class="brand-mark"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 8l8-4 8 4v8l-8 4-8-4z"/><path d="M4 8l8 4 8-4M12 12v8"/></svg></span><span class="brand-name">Stockroom<span class="brand-sub">Back office</span></span></a>
        <h1>Sign in to the back office</h1>
        <p>${esc(message || 'Inventory, purchasing and sales for the whole team. What you see depends on your role.')}</p>
        <form novalidate>
          ${field('email', 'Work email', input('email', '', 'type="email" autocomplete="username"'))}
          ${field('password', 'Password', input('password', '', 'type="password" autocomplete="current-password"'))}
          <button type="submit" class="btn btn-primary" style="width:100%;height:40px">Sign in</button>
        </form>
      </section>
      <section class="login-side" style="position:relative">
        <button class="icon-btn login-theme" type="button" data-theme-toggle aria-label="Switch between light and dark theme">${$('#theme-btn').innerHTML}</button>
        <h2>Try it as anyone on the team</h2>
        <p>This is a demo shop with five months of history. Pick a role to fill in the form; each one sees a different back office.</p>
        <div class="accounts">${DEMO.map((d) => `<button type="button" class="account ${d.role === 'OWNER' ? 'owner' : ''}" data-demo="${d.email}">
          <span class="tier-step">${d.step}</span><span><strong>${d.label}</strong><small>${esc(d.note)}</small></span><em>${esc(d.email)}</em></button>`).join('')}</div>
      </section>`;
    const form = loginEl.querySelector('form');
    $$('[data-demo]', loginEl).forEach((b) => b.onclick = () => {
      const d = DEMO.find((x) => x.email === b.dataset.demo);
      form.email.value = d.email; form.password.value = d.pw;
      form.querySelector('[type=submit]').focus();
    });
    loginEl.querySelector('[data-theme-toggle]').onclick = toggleTheme;
    onSubmit(form, async (v) => {
      const auth = await api('POST', '/api/auth/login', { email: v.email, password: v.password });
      session.token = auth.token;
      enterApp(auth.user, auth.permissions);
    });
    form.email.focus();
  }

  function enterApp(user, permissions) {
    session.user = user;
    session.permissions = new Set(permissions);
    loginEl.hidden = true;
    loginEl.innerHTML = '';
    shellEl.hidden = false;
    $('#who').innerHTML = `${avatar(user.fullName)}<div class="grow" title="${esc(user.email)}"><strong>${esc(user.fullName)}</strong>${roleChip(user.role, user.roleLabel)}</div>`;
    $('#space-switch').hidden = !can('STAFF_MANAGE');
    $('#inbox-btn').hidden = false;
    current = '';
    refreshInbox();
    route();
  }

  function signOut() {
    session.token = null;
    toast('Signed out');
    showLogin();
  }
  $('#signout').addEventListener('click', signOut);

  // ---------- Router ----------

  const ROUTES = {
    dashboard: { render: renderDashboard, perm: 'DASHBOARD_VIEW' },
    approvals: { render: renderApprovals, perm: null },
    orders: { render: renderOrders, perm: 'ORDERS_VIEW', actions: { new: [newOrder, 'ORDERS_CREATE'] } },
    customers: { render: renderCustomers, perm: 'CUSTOMERS_VIEW' },
    products: { render: renderProducts, perm: 'PRODUCTS_VIEW' },
    stock: { render: renderStock, perm: 'STOCK_VIEW', actions: { adjust: [adjustStock, 'STOCK_ADJUST'] } },
    purchases: { render: renderPurchases, perm: 'PURCHASES_VIEW', actions: { new: [newPurchase, 'PURCHASES_CREATE'] } },
    categories: { render: renderCategories, perm: 'CATEGORIES_VIEW' },
    reports: { render: renderReports, perm: 'REPORTS_VIEW' },
    console: { render: renderConsole, perm: 'STAFF_MANAGE' },
    team: { render: renderTeam, perm: 'STAFF_MANAGE', actions: { new: [async () => newStaff(await get('/api/staff/roles')), 'STAFF_MANAGE'] } },
    rules: { render: renderRules, perm: 'SETTINGS_MANAGE' },
    audit: { render: renderAudit, perm: 'AUDIT_VIEW' },
  };
  let current = '';
  let space = '';

  async function route() {
    if (!drawerEl.hidden) { drawerEl.hidden = true; backdrop.hidden = true; }
    const [page = 'dashboard', action] = location.hash.replace(/^#\/?/, '').split('/');
    const name = ROUTES[page] ? page : 'dashboard';
    const def = ROUTES[name];
    // Approvals belong to whichever space you came from
    const allowed = !def.perm || can(def.perm);
    const nextSpace = CONSOLE_ROUTES.has(name) && allowed ? 'console' : name === 'approvals' ? (space || 'floor') : 'floor';
    if (nextSpace !== space) { space = nextSpace; renderNav(space); }
    $$('#nav a').forEach((a) => a.classList.toggle('active', a.dataset.route === name));
    const changed = name !== current;
    current = name;
    if (!allowed) {
      view.innerHTML = `<div class="denied"><h1>This page is not part of your role</h1><p class="muted">You are signed in as ${esc(session.user.roleLabel.toLowerCase())}. Ask the owner if you need access.</p><a class="btn" href="#/dashboard">Back to the overview</a></div>`;
      return;
    }
    try {
      await def.render();
      if (changed) { view.focus({ preventScroll: true }); window.scrollTo(0, 0); }
      const act = action && def.actions?.[action];
      if (act) {
        history.replaceState(null, '', `#/${name}`);
        if (can(act[1])) act[0]();
      }
    } catch (err) {
      if (err.status === 401) return;
      console.error(err);
      view.innerHTML = pageHead('Could not load this page', '') +
        `<div class="table-wrap">${empty(err.message || 'The server did not respond.', ' Check that the application and PostgreSQL are running, then reload.')}</div>`;
    }
  }

  window.addEventListener('hashchange', () => { if (session.user) route(); });
  setInterval(() => { if (session.user && document.visibilityState === 'visible') refreshInbox(); }, 60000);

  (async () => {
    if (!session.token) { showLogin(); return; }
    try {
      const me = await get('/api/auth/me');
      enterApp(me.user, me.permissions);
    } catch {
      if (!session.user) showLogin();
    }
  })();
})();
