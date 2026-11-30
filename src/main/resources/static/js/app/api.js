// The API client: the access token in memory, its renewal through the refresh cookie, downloads.
import { showLogin } from '../app.js';
import { t } from './format.js';
import { authorizedFetch, createTokenStore, csvText, singleFlight } from './helpers.js';
import { toast } from './ui.js';

// ---------- API & session ----------

export class ApiError extends Error {
  constructor(message, status, fields) { super(message); this.status = status; this.fields = fields || {}; }
}

// The cookie endpoints refuse requests without this header, so another site cannot use the cookie
export const SESSION_HEADERS = { 'X-Requested-By': 'depotly' };
export const tokens = createTokenStore();
// Tabs share one refresh cookie. The lock lets them renew one after another, so no tab presents a token that
// another tab has just used up. Browsers without the lock API rely on the server, which accepts a token replaced
// a moment ago once more (an access token without a new cookie); any other repeat ends the session as stolen.
export const withRefreshLock = (task) => (navigator.locks?.request ? navigator.locks.request('depotly-refresh', task) : task());
export const renewSession = singleFlight(() => withRefreshLock(async () => {
  const res = await fetch('/api/auth/session/refresh', { method: 'POST', headers: SESSION_HEADERS, credentials: 'same-origin' });
  if (!res.ok) { tokens.clear(); return null; }
  const auth = await res.json();
  tokens.set(auth.token, auth.expiresAt);
  return auth;
}));
export const authFetch = authorizedFetch(tokens, renewSession, (url, init) => fetch(url, init));
// Sign-in steps and reset links work without a session; their 401s are answers, not expired tokens
export const PUBLIC_API = /^\/api\/auth\/(login|password-reset)/;

export async function api(method, url, body, isForm) {
  const headers = {};
  if (body && !isForm) headers['Content-Type'] = 'application/json';
  const init = { method, headers, body: isForm ? body : body ? JSON.stringify(body) : undefined };
  const res = PUBLIC_API.test(url) ? await fetch(url, init) : await authFetch(url, init);
  if (res.status === 204) return null;
  const text = await res.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch { data = null; }
  if (res.status === 401 && !PUBLIC_API.test(url)) {
    tokens.clear();
    showLogin(t('Your session has ended. Please sign in again.'));
    const expired = new ApiError('Signed out', 401);
    expired.silent = true; // the sign-in page already explains it
    throw expired;
  }
  if (res.status === 403) throw new ApiError(t('Your role does not allow this action.'), 403);
  if (!res.ok) {
    // Server messages are in English; known ones are shown in the chosen language
    const fields = Object.fromEntries(Object.entries(data?.errors || {}).map(([k, v]) => [k, I18N.server(v)]));
    throw new ApiError(data?.detail ? I18N.server(data.detail) : t('Request failed ({n})', { n: res.status }), res.status, fields);
  }
  return data;
}
export const get = (url) => api('GET', url);

export async function download(url, fallbackName) {
  const localizedUrl = new URL(url, window.location.origin);
  localizedUrl.searchParams.set('lang', I18N.lang);
  url = localizedUrl.toString();
  const res = await authFetch(url);
  if (!res.ok) { toast(t('Export failed'), 'error'); return; }
  const name = /filename="([^"]+)"/.exec(res.headers.get('Content-Disposition') || '')?.[1] || fallbackName;
  const link = Object.assign(document.createElement('a'), { href: URL.createObjectURL(await res.blob()), download: name });
  document.body.appendChild(link); link.click(); link.remove();
  setTimeout(() => URL.revokeObjectURL(link.href), 1000);
  toast(t('{name} downloaded', { name }));
}
/** Downloads the rows as a CSV file built in the browser. */
export function saveCsv(name, header, rows) {
  const text = csvText(header, rows);
  const link = Object.assign(document.createElement('a'), { href: URL.createObjectURL(new Blob([text], { type: 'text/csv;charset=utf-8' })), download: name });
  document.body.appendChild(link); link.click(); link.remove();
  setTimeout(() => URL.revokeObjectURL(link.href), 1000);
  toast(t('{name} downloaded', { name }));
}
