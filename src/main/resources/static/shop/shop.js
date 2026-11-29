/* Stockroom Shop — customer storefront: browse, cart, sign in, checkout and order history. */
(() => {
  'use strict';

  const app = document.getElementById('app');
  const { productImage } = window.StockroomArt;
  const TOKEN_KEY = 'stockroom.shop.token';
  const CART_KEY = 'stockroom.shop.cart';

  // ---------- Helpers ----------
  const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const fmt = new Intl.NumberFormat('en-IE', { style: 'currency', currency: 'EUR' });
  const money = (v) => fmt.format(Number(v ?? 0));
  const dateFmt = new Intl.DateTimeFormat('en-GB', { day: 'numeric', month: 'long', year: 'numeric' });
  const date = (v) => (v ? dateFmt.format(new Date(v)) : '');
  const store = {
    get(k, fallback) { try { return JSON.parse(localStorage.getItem(k)) ?? fallback; } catch { return fallback; } },
    set(k, v) { try { localStorage.setItem(k, JSON.stringify(v)); } catch { /* private mode */ } },
    del(k) { try { localStorage.removeItem(k); } catch { /* ignore */ } },
  };
  const icon = {
    plus: '<svg viewBox="0 0 24 24"><path d="M12 5v14M5 12h14"/></svg>',
    check: '<svg viewBox="0 0 24 24"><path d="M5 12l5 5L20 7"/></svg>',
    alert: '<svg viewBox="0 0 24 24"><path d="M12 8v5M12 17h.01M10.3 3.9L2 18a2 2 0 0 0 1.7 3h16.6a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0z"/></svg>',
    trash: '<svg viewBox="0 0 24 24"><path d="M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3"/></svg>',
    truck: '<svg viewBox="0 0 24 24"><path d="M3 7h12v10H3zM15 10h3l3 3v4h-6"/><circle cx="7" cy="18" r="2"/><circle cx="18" cy="18" r="2"/></svg>',
    return: '<svg viewBox="0 0 24 24"><path d="M9 14L4 9l5-5"/><path d="M4 9h11a5 5 0 0 1 0 10h-3"/></svg>',
    shield: '<svg viewBox="0 0 24 24"><path d="M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6z"/><path d="M9 12l2 2 4-4"/></svg>',
  };

  // ---------- State ----------
  let token = store.get(TOKEN_KEY, null);
  let me = null;
  let cart = store.get(CART_KEY, []); // [{ id, name, price, imageUrl, categoryName, qty, max }]
  let categories = [];

  // ---------- API ----------
  class ApiError extends Error { constructor(m, s, f) { super(m); this.status = s; this.fields = f || {}; } }
  async function api(method, url, body) {
    const headers = {};
    if (body) headers['Content-Type'] = 'application/json';
    if (token) headers.Authorization = 'Bearer ' + token;
    const res = await fetch(url, { method, headers, body: body ? JSON.stringify(body) : undefined });
    if (res.status === 204) return null;
    const data = await res.json().catch(() => null);
    if (res.status === 401 && token) { signOut(true); }
    if (!res.ok) throw new ApiError(data?.detail || 'Something went wrong', res.status, data?.errors);
    return data;
  }

  function toast(message, type = 'ok') {
    const el = document.createElement('div');
    el.className = 'toast' + (type === 'error' ? ' error' : '');
    el.innerHTML = (type === 'error' ? icon.alert : icon.check) + `<span>${esc(message)}</span>`;
    document.getElementById('toasts').appendChild(el);
    setTimeout(() => el.remove(), type === 'error' ? 5000 : 2600);
  }

  // ---------- Session ----------
  async function loadMe() {
    if (!token) { me = null; renderAccountLink(); return; }
    try { me = await api('GET', '/api/auth/me'); } catch { me = null; }
    renderAccountLink();
  }
  function signIn(auth) {
    token = auth.token; me = auth.user;
    store.set(TOKEN_KEY, token);
    renderAccountLink();
  }
  function signOut(expired) {
    token = null; me = null;
    store.del(TOKEN_KEY);
    renderAccountLink();
    if (expired) toast('Your session expired. Please sign in again.', 'error');
  }
  function renderAccountLink() {
    const link = document.getElementById('account-link');
    link.querySelector('span').textContent = me ? me.firstName : 'Sign in';
    link.href = me ? '#/orders' : '#/account';
  }

  // ---------- Cart ----------
  const cartCount = () => cart.reduce((s, l) => s + l.qty, 0);
  const cartTotal = () => cart.reduce((s, l) => s + l.qty * Number(l.price), 0);
  function saveCart() {
    store.set(CART_KEY, cart);
    const badge = document.getElementById('cart-count');
    badge.textContent = cartCount();
    badge.hidden = cartCount() === 0;
  }
  function addToCart(p, qty = 1) {
    const line = cart.find((l) => l.id === p.id);
    const max = p.maxQuantity ?? line?.max ?? 10;
    if (line) line.qty = Math.min(max, line.qty + qty);
    else cart.push({ id: p.id, name: p.name, price: p.price, imageUrl: p.imageUrl, categoryName: p.categoryName, qty: Math.min(qty, max), max });
    saveCart();
    const btn = document.getElementById('cart-btn');
    btn.classList.remove('bump'); void btn.offsetWidth; btn.classList.add('bump');
    toast(`${p.name} added to your cart`);
  }
  function setQty(id, qty) {
    const line = cart.find((l) => l.id === id);
    if (!line) return;
    if (qty <= 0) cart = cart.filter((l) => l.id !== id);
    else line.qty = Math.min(qty, line.max);
    saveCart();
    renderCart();
  }

  const scrim = document.getElementById('scrim');
  const panel = document.getElementById('cart-panel');
  let lastFocus;
  function openCart() {
    lastFocus = document.activeElement;
    renderCart();
    panel.hidden = false; scrim.hidden = false;
    panel.querySelector('[data-close-cart]').focus();
  }
  function closeCart() { panel.hidden = true; scrim.hidden = true; lastFocus?.focus(); }
  document.getElementById('cart-btn').onclick = openCart;
  scrim.onclick = closeCart;
  panel.querySelector('[data-close-cart]').onclick = closeCart;
  document.addEventListener('keydown', (e) => { if (e.key === 'Escape' && !panel.hidden) closeCart(); });

  function renderCart() {
    const body = document.getElementById('cart-body');
    if (!cart.length) {
      body.innerHTML = `<div class="empty" style="margin-top:20px"><strong>Your cart is empty</strong>Find something you like and add it here.</div>
        <div class="summary"><button class="btn btn-block" data-browse>Continue shopping</button></div>`;
      body.querySelector('[data-browse]').onclick = () => { closeCart(); location.hash = '#/'; };
      return;
    }
    body.innerHTML = cart.map((l) => `
      <div class="line">
        <a class="thumb" href="#/p/${l.id}">${productImage({ name: l.name, categoryName: l.categoryName, imageUrl: l.imageUrl })}</a>
        <div><div class="name">${esc(l.name)}</div><div class="meta">${money(l.price)} each</div></div>
        <div class="right">
          <strong>${money(l.qty * l.price)}</strong>
          <div class="qty" role="group" aria-label="Quantity of ${esc(l.name)}">
            <button data-dec="${l.id}" aria-label="One less">−</button><output>${l.qty}</output><button data-inc="${l.id}" aria-label="One more" ${l.qty >= l.max ? 'disabled' : ''}>+</button>
          </div>
        </div>
      </div>`).join('') + `
      <div class="summary">
        <div class="row-line"><span>Items</span><span>${cartCount()}</span></div>
        <div class="row-line"><span>Shipping</span><span>Free</span></div>
        <div class="total"><span>Total</span><strong>${money(cartTotal())}</strong></div>
        <button class="btn btn-primary btn-block" data-checkout>Go to checkout</button>
      </div>`;
    body.querySelectorAll('[data-dec]').forEach((b) => b.onclick = () => setQty(Number(b.dataset.dec), cart.find((l) => l.id === Number(b.dataset.dec)).qty - 1));
    body.querySelectorAll('[data-inc]').forEach((b) => b.onclick = () => setQty(Number(b.dataset.inc), cart.find((l) => l.id === Number(b.dataset.inc)).qty + 1));
    body.querySelector('[data-checkout]').onclick = () => { closeCart(); location.hash = '#/checkout'; };
  }

  // ---------- Pieces ----------
  const availability = (p) => ({
    IN_STOCK: '<span class="availability">In stock, ships today</span>',
    LOW_STOCK: '<span class="availability low">Only a few left</span>',
    OUT_OF_STOCK: '<span class="availability out">Out of stock</span>',
  }[p.availability]);

  function card(p) {
    const out = p.availability === 'OUT_OF_STOCK';
    return `<a class="card" href="#/p/${p.id}">
      ${p.availability === 'LOW_STOCK' ? '<span class="ribbon">Only a few left</span>' : ''}${out ? '<span class="ribbon out">Sold out</span>' : ''}
      <div class="pic">${productImage(p)}</div>
      <div class="body">
        <span class="cat">${esc(p.categoryName || '')}</span>
        <span class="name">${esc(p.name)}</span>
        <div class="card-foot"><span class="price">${money(p.price)}</span>
          <button class="add" data-add="${p.id}" aria-label="Add ${esc(p.name)} to cart" ${out ? 'disabled' : ''}>${icon.plus}</button></div>
      </div></a>`;
  }

  function bindAdd(root, products) {
    root.querySelectorAll('[data-add]').forEach((b) => b.addEventListener('click', (e) => {
      e.preventDefault();
      addToCart(products.find((p) => p.id === Number(b.dataset.add)));
    }));
  }

  function renderCats(active) {
    const top = categories.filter((c) => !c.parentId);
    document.getElementById('cats').innerHTML =
      `<a href="#/" class="${active ? '' : 'on'}">All products</a>` +
      top.map((c) => `<a href="#/c/${c.id}" class="${String(active) === String(c.id) ? 'on' : ''}">${esc(c.name)}</a>`).join('');
  }

  // ---------- Pages ----------
  let browse = { sort: '', page: 0 };

  async function pageCatalogue(categoryId) {
    const search = document.getElementById('search').value.trim();
    const cat = categories.find((c) => String(c.id) === String(categoryId));
    renderCats(cat ? (cat.parentId || cat.id) : null);
    const showWelcome = !categoryId && !search && browse.page === 0;
    app.innerHTML = `<div class="grid">${'<div class="skeleton-card"></div>'.repeat(8)}</div>`;
    const qs = new URLSearchParams({ page: browse.page, size: 12 });
    if (browse.sort) qs.set('sort', browse.sort);
    if (categoryId) qs.set('categoryId', categoryId);
    if (search) qs.set('search', search);
    const [data, featured] = await Promise.all([
      api('GET', '/api/shop/products?' + qs),
      showWelcome ? api('GET', '/api/shop/products?sort=price_desc&size=6') : Promise.resolve(null),
    ]);
    const subs = cat ? categories.filter((c) => c.parentId === cat.id) : [];
    const title = search ? `Results for “${search}”` : cat ? cat.name : 'Everything in stock';
    const sub = search ? `${data.totalElements} product${data.totalElements === 1 ? '' : 's'} found.`
      : cat ? (cat.description || '') : 'Hand-picked electronics, coffee gear and outdoor equipment.';
    app.innerHTML = `
      ${showWelcome ? `
      <section class="welcome">
        <div class="welcome-copy">
          <h1>Straight from our shelves to your door.</h1>
          <p>Everything you see is in our Poznań stockroom right now. Order before 14:00 and it leaves the same day.</p>
          <a class="btn" href="#/c/${categories.find((c) => !c.parentId)?.id || ''}">Shop electronics</a>
        </div>
        <div class="welcome-shelf">${featured.content.map((p) => `<a href="#/p/${p.id}" aria-label="${esc(p.name)}">${productImage(p)}</a>`).join('')}</div>
      </section>
      <section class="perks" aria-label="Why shop with us">
        <div>${icon.truck}<p style="margin:0"><strong>Free delivery</strong><span>On every order, no minimum</span></p></div>
        <div>${icon.return}<p style="margin:0"><strong>30-day returns</strong><span>Changed your mind? Send it back</span></p></div>
        <div>${icon.shield}<p style="margin:0"><strong>2-year warranty</strong><span>On all electronics</span></p></div>
      </section>` : ''}
      <div class="shelf-head">
        <div><h1>${esc(title)}</h1>${sub ? `<p>${esc(sub)}</p>` : ''}</div>
        <label class="sort">Sort by
          <select id="sort">
            ${[['', 'Newest'], ['price_asc', 'Price: low to high'], ['price_desc', 'Price: high to low'], ['name_asc', 'Name: A to Z']]
              .map(([v, l]) => `<option value="${v}" ${v === browse.sort ? 'selected' : ''}>${l}</option>`).join('')}
          </select></label>
      </div>
      ${subs.length ? `<nav class="cats" style="padding:0;margin:-8px 0 18px" aria-label="Sub-categories">${subs.map((s) => `<a href="#/c/${s.id}">${esc(s.name)}</a>`).join('')}</nav>` : ''}
      ${data.content.length ? `<div class="grid">${data.content.map(card).join('')}</div>`
        : `<div class="empty"><strong>Nothing matches that</strong>Try a different word or browse all products.</div>`}
      ${data.totalPages > 1 ? `<nav class="pager" aria-label="Pages">
        <button class="btn btn-sm" data-page="${data.page - 1}" ${data.page === 0 ? 'disabled' : ''}>Previous</button>
        <span>Page ${data.page + 1} of ${data.totalPages}</span>
        <button class="btn btn-sm" data-page="${data.page + 1}" ${data.page + 1 >= data.totalPages ? 'disabled' : ''}>Next</button></nav>` : ''}`;
    bindAdd(app, data.content.concat(featured ? featured.content : []));
    app.querySelector('#sort').onchange = (e) => { browse = { sort: e.target.value, page: 0 }; route(); };
    app.querySelectorAll('[data-page]').forEach((b) => b.onclick = () => { browse.page = Number(b.dataset.page); route(); window.scrollTo(0, 0); });
  }

  async function pageProduct(id) {
    const p = await api('GET', `/api/shop/products/${id}`);
    const cat = categories.find((c) => c.id === p.categoryId);
    const parent = cat?.parentId ? categories.find((c) => c.id === cat.parentId) : null;
    renderCats(parent ? parent.id : cat?.id);
    document.title = `${p.name} · Stockroom Shop`;
    let qty = 1;
    const out = p.availability === 'OUT_OF_STOCK';
    app.innerHTML = `
      <nav class="crumbs" aria-label="Breadcrumb"><a href="#/">Shop</a>${parent ? ` / <a href="#/c/${parent.id}">${esc(parent.name)}</a>` : ''}${cat ? ` / <a href="#/c/${cat.id}">${esc(cat.name)}</a>` : ''}</nav>
      <article class="product">
        <div class="pic">${productImage(p)}</div>
        <div>
          <span class="sku">${esc(p.sku)}</span>
          <h1>${esc(p.name)}</h1>
          ${availability(p)}
          <span class="price">${money(p.price)}</span>
          <p class="desc">${esc(p.description || 'A dependable pick from our stockroom.')}</p>
          <div class="buy">
            <div class="qty" role="group" aria-label="Quantity"><button data-q="-1" aria-label="One less" disabled>−</button><output id="qty">1</output><button data-q="1" aria-label="One more" ${out || p.maxQuantity <= 1 ? 'disabled' : ''}>+</button></div>
            <button class="btn btn-primary" data-add ${out ? 'disabled' : ''} style="flex:1">${out ? 'Out of stock' : 'Add to cart'}</button>
          </div>
          <ul class="facts">
            <li>${icon.truck}Free delivery in 1–3 working days</li>
            <li>${icon.return}30-day returns</li>
            <li>${icon.shield}2-year warranty</li>
          </ul>
        </div>
      </article>`;
    const [dec, inc] = app.querySelectorAll('[data-q]');
    const update = () => { app.querySelector('#qty').textContent = qty; dec.disabled = qty <= 1; inc.disabled = qty >= p.maxQuantity; };
    dec.onclick = () => { qty = Math.max(1, qty - 1); update(); };
    inc.onclick = () => { qty = Math.min(p.maxQuantity, qty + 1); update(); };
    app.querySelector('[data-add]').onclick = () => addToCart(p, qty);
  }

  function field(name, label, attrs = '', value = '') {
    return `<div class="field" data-field="${name}"><label for="f-${name}">${esc(label)}</label><input id="f-${name}" name="${name}" value="${esc(value)}" ${attrs}></div>`;
  }
  function showErrors(form, err) {
    form.querySelectorAll('.error').forEach((e) => e.remove());
    form.querySelectorAll('[aria-invalid]').forEach((e) => e.removeAttribute('aria-invalid'));
    let placed = false;
    Object.entries(err.fields || {}).forEach(([k, msg]) => {
      const f = form.querySelector(`[data-field="${k}"]`);
      if (!f) return;
      placed = true;
      f.querySelector('input')?.setAttribute('aria-invalid', 'true');
      f.insertAdjacentHTML('beforeend', `<span class="error">${esc(msg)}</span>`);
    });
    if (!placed) toast(err.message, 'error');
  }
  const values = (form) => Object.fromEntries([...new FormData(form)].map(([k, v]) => [k, String(v).trim()]));
  function submit(form, handler) {
    form.addEventListener('submit', async (e) => {
      e.preventDefault();
      const btn = form.querySelector('[type=submit]');
      btn.disabled = true;
      try { await handler(values(form)); } catch (err) { if (err instanceof ApiError) showErrors(form, err); else toast('Something went wrong', 'error'); }
      finally { btn.disabled = false; }
    });
  }

  let accountTab = 'signin';
  function pageAccount(next) {
    renderCats(-1);
    if (me) { location.hash = '#/orders'; return; }
    const signin = accountTab === 'signin';
    app.innerHTML = `<div class="narrow"><div class="panel">
      <h1>${signin ? 'Welcome back' : 'Create your account'}</h1>
      <p>${signin ? 'Sign in to check out and follow your orders.' : 'It takes a minute and keeps all your orders in one place.'}</p>
      <div class="tabs" role="tablist"><button role="tab" data-tab="signin" class="${signin ? 'on' : ''}">Sign in</button><button role="tab" data-tab="register" class="${signin ? '' : 'on'}">Create account</button></div>
      <form novalidate>
        ${signin ? '' : `<div class="row">${field('firstName', 'First name', 'autocomplete="given-name"')}${field('lastName', 'Last name', 'autocomplete="family-name"')}</div>`}
        ${field('email', 'Email', 'type="email" autocomplete="email"')}
        ${signin ? '' : field('phone', 'Phone (optional)', 'type="tel" autocomplete="tel" placeholder="+48 501 234 567"')}
        ${field('password', 'Password', `type="password" autocomplete="${signin ? 'current-password' : 'new-password'}"`)}
        <button class="btn btn-primary btn-block" type="submit">${signin ? 'Sign in' : 'Create account'}</button>
      </form>
      ${signin ? '<div class="hint-box">Trying the demo? Sign in as <strong>anna.nowak@example.com</strong> with the password <strong>Customer123!</strong></div>' : ''}
    </div></div>`;
    app.querySelectorAll('[data-tab]').forEach((b) => b.onclick = () => { accountTab = b.dataset.tab; pageAccount(next); });
    submit(app.querySelector('form'), async (v) => {
      const auth = signin
        ? await api('POST', '/api/auth/login', { email: v.email, password: v.password })
        : await api('POST', '/api/auth/register', { firstName: v.firstName, lastName: v.lastName, email: v.email, phone: v.phone || null, password: v.password });
      signIn(auth);
      toast(signin ? `Welcome back, ${auth.user.firstName}` : `Account created. Welcome, ${auth.user.firstName}!`);
      const target = next || '#/';
      if (location.hash === target) route(); else location.hash = target;
    });
  }

  async function pageCheckout() {
    renderCats(-1);
    if (!cart.length) { app.innerHTML = '<div class="empty"><strong>Your cart is empty</strong><a href="#/">Browse products</a></div>'; return; }
    if (!me) { accountTab = 'signin'; pageAccount('#/checkout'); return; }
    const addresses = await api('GET', '/api/shop/me/addresses');
    app.innerHTML = `
      <div class="shelf-head"><div><h1>Checkout</h1><p>Signed in as ${esc(me.email)}</p></div></div>
      <div class="checkout">
        <div class="panel">
          <section class="step"><h2>Delivery address</h2>
            <div id="addresses">${addresses.map((a, i) => `<label class="choice"><input type="radio" name="address" value="${a.id}" ${i === 0 ? 'checked' : ''}><span><strong>${esc(a.title)}</strong><small>${esc(a.addressLine)}, ${esc(a.postalCode || '')} ${esc(a.city)}, ${esc(a.country)}</small></span></label>`).join('')}</div>
            <details ${addresses.length ? '' : 'open'}><summary class="btn btn-sm" style="list-style:none;margin:6px 0 14px">${icon.plus}Add a new address</summary>
              <form novalidate id="address-form">
                <div class="row">${field('title', 'Label', 'placeholder="Home, Office…"', addresses.length ? '' : 'Home')}${field('country', 'Country', '', 'Poland')}</div>
                ${field('addressLine', 'Street and number', 'autocomplete="street-address"')}
                <div class="row">${field('city', 'City', 'autocomplete="address-level2"')}${field('postalCode', 'Postal code', 'autocomplete="postal-code"')}</div>
                <button class="btn" type="submit">Save address</button>
              </form></details>
          </section>
          <section class="step"><h2>Note for the courier</h2><textarea id="note" maxlength="500" placeholder="Optional, e.g. leave with the neighbour"></textarea></section>
        </div>
        <aside class="panel sticky">
          <h2>Order summary</h2>
          ${cart.map((l) => `<div class="mini-line"><span>${l.qty} × ${esc(l.name)}</span><span>${money(l.qty * l.price)}</span></div>`).join('')}
          <div class="mini-line"><span>Shipping</span><span>Free</span></div>
          <div class="summary" style="padding-top:0"><div class="total"><span>Total</span><strong>${money(cartTotal())}</strong></div></div>
          <button class="btn btn-primary btn-block" id="place">Place order</button>
          <p style="font-size:13px;color:var(--ink-soft);margin:12px 0 0">This is a demo shop: no payment is taken.</p>
        </aside>
      </div>`;
    submit(app.querySelector('#address-form'), async (v) => {
      await api('POST', '/api/shop/me/addresses', { title: v.title, addressLine: v.addressLine, city: v.city, postalCode: v.postalCode || null, country: v.country, district: null });
      toast('Address saved');
      pageCheckout();
    });
    app.querySelector('#place').onclick = async (e) => {
      const address = app.querySelector('input[name=address]:checked');
      if (!address) { toast('Add a delivery address first', 'error'); return; }
      e.target.disabled = true;
      try {
        const order = await api('POST', '/api/shop/me/orders', {
          addressId: Number(address.value), note: app.querySelector('#note').value.trim() || null,
          items: cart.map((l) => ({ productId: l.id, quantity: l.qty })),
        });
        cart = []; saveCart();
        location.hash = `#/orders/${order.id}/thanks`;
      } catch (err) {
        toast(err.message, 'error');
        e.target.disabled = false;
      }
    };
  }

  const statusLabel = (s) => ({ PENDING: 'Being prepared', COMPLETED: 'Delivered', CANCELLED: 'Cancelled' }[s]);
  const stamp = (s) => `<span class="stamp ${s.toLowerCase()}">${statusLabel(s)}</span>`;

  async function pageOrders() {
    renderCats(-1);
    if (!me) { pageAccount('#/orders'); return; }
    const orders = await api('GET', '/api/shop/me/orders');
    app.innerHTML = `<div class="narrow" style="max-width:780px">
      <div class="shelf-head"><div><h1>Your orders</h1><p>Hello ${esc(me.firstName)}. Here is everything you have ordered.</p></div><button class="btn btn-sm" id="signout">Sign out</button></div>
      ${orders.length ? `<div class="orders">${orders.map((o) => `
        <a class="order-card" href="#/orders/${o.id}">
          <div><div class="num">${esc(o.orderNumber)}</div><div class="when">${date(o.createdAt)} · ${o.itemCount} item${o.itemCount === 1 ? '' : 's'} · ${money(o.totalAmount)}</div></div>
          ${stamp(o.status)}
          <div class="thumbs">${o.items.slice(0, 6).map((i) => `<span>${productImage({ name: i.productName, categoryName: '' })}</span>`).join('')}</div>
        </a>`).join('')}</div>`
        : '<div class="empty"><strong>No orders yet</strong>When you place an order it will show up here.</div>'}
    </div>`;
    app.querySelector('#signout').onclick = () => { signOut(); toast('Signed out'); location.hash = '#/'; };
  }

  async function pageOrder(id, thanks) {
    renderCats(-1);
    if (!me) { pageAccount(`#/orders/${id}`); return; }
    const o = await api('GET', `/api/shop/me/orders/${id}`);
    const cancelled = o.status === 'CANCELLED';
    app.innerHTML = `<div class="narrow" style="max-width:780px">
      ${thanks ? `<div class="panel thanks" style="margin-bottom:22px"><div class="tick">${icon.check}</div><h1>Thank you, ${esc(me.firstName)}!</h1><p style="margin:0;color:var(--ink-soft)">Your order ${esc(o.orderNumber)} is confirmed. We will let you know when it ships.</p></div>` : ''}
      <nav class="crumbs"><a href="#/orders">Your orders</a> / ${esc(o.orderNumber)}</nav>
      <div class="panel">
        <div style="display:flex;justify-content:space-between;align-items:center;gap:12px;flex-wrap:wrap"><h1 style="margin:0">${esc(o.orderNumber)}</h1>${stamp(o.status)}</div>
        <p style="margin:6px 0 0">Placed on ${date(o.createdAt)}${o.shippingAddress ? `, delivering to ${esc(o.shippingAddress.split(': ').slice(1).join(': '))}` : ''}</p>
        <div class="track">
          <div class="done"><strong>Order placed</strong>${date(o.createdAt)}</div>
          <div class="${cancelled ? 'stop' : o.status === 'COMPLETED' ? 'done' : ''}"><strong>${cancelled ? 'Cancelled' : 'Packed and shipped'}</strong>${cancelled ? date(o.updatedAt) : o.status === 'COMPLETED' ? 'Done' : 'Next step'}</div>
          <div class="${o.status === 'COMPLETED' ? 'done' : ''}"><strong>Delivered</strong>${o.status === 'COMPLETED' ? date(o.updatedAt) : cancelled ? '—' : '1–3 working days'}</div>
        </div>
        ${o.items.map((i) => `<div class="line" style="grid-template-columns:72px 1fr auto"><a class="thumb" href="#/p/${i.productId}">${productImage({ name: i.productName, categoryName: '' })}</a><div><div class="name">${esc(i.productName)}</div><div class="meta">${i.quantity} × ${money(i.unitPrice)}</div></div><strong>${money(i.lineTotal)}</strong></div>`).join('')}
        <div class="summary"><div class="total"><span>Total</span><strong>${money(o.totalAmount)}</strong></div></div>
        ${o.status === 'PENDING' ? '<button class="btn btn-sm" id="cancel">Cancel this order</button>' : ''}
      </div></div>`;
    app.querySelector('#cancel')?.addEventListener('click', async (e) => {
      if (e.target.dataset.armed !== '1') { e.target.dataset.armed = '1'; e.target.textContent = 'Tap again to confirm cancellation'; return; }
      try { await api('POST', `/api/shop/me/orders/${id}/cancel`); toast('Order cancelled'); pageOrder(id); } catch (err) { toast(err.message, 'error'); }
    });
  }

  // ---------- Router ----------
  async function route() {
    const parts = location.hash.replace(/^#\/?/, '').split('/').filter(Boolean);
    document.title = 'Stockroom Shop';
    try {
      if (!parts.length) await pageCatalogue(null);
      else if (parts[0] === 'c') await pageCatalogue(parts[1]);
      else if (parts[0] === 'p') await pageProduct(parts[1]);
      else if (parts[0] === 'account') pageAccount();
      else if (parts[0] === 'checkout') await pageCheckout();
      else if (parts[0] === 'orders' && parts[1]) await pageOrder(parts[1], parts[2] === 'thanks');
      else if (parts[0] === 'orders') await pageOrders();
      else await pageCatalogue(null);
    } catch (err) {
      console.error(err);
      app.innerHTML = `<div class="empty"><strong>${esc(err.status === 404 ? 'We could not find that page' : 'Something went wrong')}</strong><a href="#/">Back to the shop</a></div>`;
    }
  }

  let lastPath = '';
  window.addEventListener('hashchange', () => {
    const path = location.hash.split('/').slice(0, 2).join('/');
    if (path !== lastPath) { browse.page = 0; window.scrollTo(0, 0); }
    lastPath = path;
    route();
  });
  document.getElementById('search-form').addEventListener('submit', (e) => {
    e.preventDefault();
    browse = { sort: browse.sort, page: 0 };
    if (location.hash === '#/' || location.hash === '') route(); else location.hash = '#/';
  });

  (async () => {
    saveCart();
    categories = await api('GET', '/api/shop/categories').catch(() => []);
    await loadMe();
    route();
  })();
})();
