// Small helpers without access to the page, so they can run and be tested outside a browser.
// Shortcut modifier label for a platform name: ⌘ on Apple devices, Ctrl elsewhere, both when unknown
export const modKey = (platform) => (/mac|iphone|ipad|ipod|ios|darwin/i.test(platform || '') ? '⌘'
  : /win|linux|android|cros|chrome os|x11|bsd/i.test(platform || '') ? 'Ctrl' : 'Ctrl/⌘');
export const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
export const debounce = (fn, ms = 250) => { let t; return (...a) => { clearTimeout(t); t = setTimeout(() => fn(...a), ms); }; };

// The access token lives in this page's memory only, never in storage a script could read later. It lasts
// 15 minutes; the refresh token is an HttpOnly cookie that only the /api/auth/session endpoints read.

/** The access token and when it runs out, in memory. */
export const createTokenStore = () => {
  let value = null;
  let expiresAt = 0;
  return {
    get: () => value,
    set(token, expires) { value = token || null; expiresAt = value ? Date.parse(expires) || 0 : 0; },
    clear() { value = null; expiresAt = 0; },
    expiresAt: () => expiresAt,
  };
};
/** Runs the task once for every caller that asks while it is running (one refresh for parallel requests). */
export const singleFlight = (task) => {
  let running = null;
  return () => (running ||= Promise.resolve().then(task).finally(() => { running = null; }));
};
/**
 * fetch with the access token. A 401 means the token has run out: renew it once (shared by parallel requests)
 * and send the request again with the new token. Returns the response of the last attempt.
 */
export const authorizedFetch = (store, refresh, fetchImpl) => async (url, init = {}) => {
  const send = () => {
    const headers = new Headers(init.headers || {});
    const token = store.get();
    if (token) headers.set('Authorization', 'Bearer ' + token);
    return fetchImpl(url, { ...init, headers });
  };
  const res = await send();
  if (res.status !== 401) return res;
  const renewed = await Promise.resolve().then(refresh).catch(() => null);
  return renewed ? send() : res;
};

/**
 * CSV text for rows already on screen. A BOM makes Excel read the accents correctly; cells that a spreadsheet
 * would run as a formula get a leading apostrophe.
 */
export const csvText = (header, rows) => {
  const cell = (v) => {
    let x = v === null || v === undefined ? '' : String(v);
    if (typeof v !== 'number' && /^[=+\-@\t\r]/.test(x)) x = "'" + x;
    return /[",;\n\r]/.test(x) ? `"${x.replace(/"/g, '""')}"` : x;
  };
  return '\uFEFF' + [header, ...rows].map((r) => r.map(cell).join(',')).join('\r\n');
};

// ---------- Assistant ----------
// A side panel that answers questions with read-only lookups. It exists only when the server has a model
// provider configured; the answer streams over a POST (fetch + ReadableStream), because EventSource cannot
// send the Authorization header. Nothing is kept on the server: the conversation lives in this page only.

/** Splits a text/event-stream into events. Handles LF, CRLF and CR line ends and chunks cut anywhere. */
export const sseParser = () => {
  let buffer = '';
  const parse = (block) => {
    let name = 'message';
    const data = [];
    for (const line of block.split('\n')) {
      if (!line || line.startsWith(':')) continue;
      const at = line.indexOf(':');
      const field = at < 0 ? line : line.slice(0, at);
      let value = at < 0 ? '' : line.slice(at + 1);
      if (value.startsWith(' ')) value = value.slice(1);
      if (field === 'event') name = value;
      else if (field === 'data') data.push(value);
    }
    return data.length ? { event: name, data: data.join('\n') } : null;
  };
  const drain = (final) => {
    const events = [];
    let at = buffer.indexOf('\n\n');
    while (at >= 0) {
      const ev = parse(buffer.slice(0, at));
      if (ev) events.push(ev);
      buffer = buffer.slice(at + 2);
      at = buffer.indexOf('\n\n');
    }
    if (final && buffer.trim()) {
      const ev = parse(buffer);
      if (ev) events.push(ev);
      buffer = '';
    }
    return events;
  };
  return {
    push(chunk) {
      buffer += chunk;
      // A CR at the very end may be the first half of a CRLF split across two chunks
      const tail = buffer.endsWith('\r') ? '\r' : '';
      buffer = buffer.slice(0, buffer.length - tail.length).replace(/\r\n?/g, '\n');
      if (buffer.length > 1000000) throw new Error('Answer too large');
      const events = drain(false);
      buffer += tail;
      return events;
    },
    flush() {
      buffer = buffer.replace(/\r\n?/g, '\n');
      return drain(true);
    },
  };
};

/**
 * Renders the small Markdown subset the assistant writes (paragraphs, bold, italics, code, lists, tables,
 * links to pages of this app). Everything is escaped first; only tags made here are ever added, and links
 * can only point to known #/ pages, so model text can never inject markup or send someone elsewhere.
 */
export const mdToHtml = (src) => {
  const escape = (v) => String(v ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const pages = ['dashboard', 'orders', 'customers', 'products', 'stock', 'purchases', 'categories', 'reports', 'approvals'];
  const inline = (raw) => {
    const codes = [];
    let s = escape(raw).replace(/`([^`]+)`/g, (m, code) => { codes.push(code); return `\u0000${codes.length - 1}\u0000`; });
    s = s.replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>')
      .replace(/(^|[^*\w])\*([^*\s][^*]*?)\*/g, '$1<em>$2</em>')
      .replace(/\[([^\]]+)\]\(([^\s\x29]+)\x29/g, (m, label, href) => {
        const page = /^#\/([a-z]+)(\/[A-Za-z0-9-]+)?$/.exec(href);
        return page && pages.includes(page[1]) ? `<a href="${href}">${label}</a>` : label;
      });
    return s.replace(/\u0000(\d+)\u0000/g, (m, i) => `<code>${codes[Number(i)]}</code>`);
  };
  const out = [];
  let para = [];
  let list = '';
  let table = null;
  let code = null;
  const flushPara = () => { if (para.length) out.push(`<p>${para.map(inline).join('<br>')}</p>`); para = []; };
  const flushList = () => { if (list) out.push(`</${list}>`); list = ''; };
  const flushTable = () => {
    if (!table) return;
    const [head, ...rows] = table;
    out.push(`<div class="md-table"><table><thead><tr>${head.map((c) => `<th>${inline(c)}</th>`).join('')}</tr></thead><tbody>${rows.map((r) => `<tr>${r.map((c) => `<td>${inline(c)}</td>`).join('')}</tr>`).join('')}</tbody></table></div>`);
    table = null;
  };
  const lines = String(src ?? '').replace(/\u0000/g, '').replace(/\r\n?/g, '\n').split('\n');
  for (const line of lines) {
    const text = line.trim();
    if (text.startsWith('```')) {
      if (code) { out.push(`<pre>${escape(code.join('\n'))}</pre>`); code = null; } else { flushPara(); flushList(); flushTable(); code = []; }
      continue;
    }
    if (code) { code.push(line); continue; }
    if (/^\|.*\|$/.test(text)) {
      flushPara(); flushList();
      if (!/^\|[\s:|-]+\|$/.test(text)) (table = table || []).push(text.slice(1, -1).split('|').map((c) => c.trim()));
      continue;
    }
    flushTable();
    const heading = /^#{1,6}\s+(.*)$/.exec(text);
    const bullet = /^[-*•]\s+(.*)$/.exec(text);
    const numbered = /^\d+[.\x29]\s+(.*)$/.exec(text);
    if (!text) { flushPara(); flushList(); } else if (heading) {
      flushPara(); flushList(); out.push(`<p class="md-h">${inline(heading[1])}</p>`);
    } else if (bullet || numbered) {
      const kind = bullet ? 'ul' : 'ol';
      flushPara();
      if (list !== kind) { flushList(); out.push(`<${kind}>`); list = kind; }
      out.push(`<li>${inline((bullet || numbered)[1])}</li>`);
    } else { flushList(); para.push(text); }
  }
  if (code) out.push(`<pre>${escape(code.join('\n'))}</pre>`);
  flushTable(); flushPara(); flushList();
  return out.join('');
};

// One customer's lifetime figures from /api/customers/stats, which covers every order (an order page holds at most 100)
export const customerTotals = (statRows, id) => statRows.find((r) => String(r.customerId) === String(id)) || { orders: 0, countedOrders: 0, spent: 0, lastOrderAt: null };

// Groups stock rows into aisles, one per category, sorted by name. A Map, so any category name works,
// including names like "constructor" or "__proto__" that a plain object already has
export const shelfAisles = (rows) => {
  const aisles = new Map();
  rows.forEach((s) => {
    const name = s.categoryName || 'Uncategorised';
    if (!aisles.has(name)) aisles.set(name, []);
    aisles.get(name).push(s);
  });
  return [...aisles].sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0));
};
