// Depotly back office: a dependency-free single page app on top of the REST API.
// What each person sees is driven by the permissions the server returns at sign-in. This entry module starts it.
import { ApiError, SESSION_HEADERS, api, get, renewSession, tokens } from './app/api.js';
import { assistant } from './app/assistant.js';
import { $, $$, backdrop, drawerEl, view } from './app/dom.js';
import { MOD, ago, dateTime, t } from './app/format.js';
import { field, input, onSubmit } from './app/forms.js';
import { esc } from './app/helpers.js';
import { I } from './app/icons.js';
import { refreshCounts } from './app/nav.js';
import { consoleNotice } from './app/pages/console.js';
import { resetRoute, route } from './app/router.js';
import { can, session } from './app/session.js';
import { langPicker, mountLangPicker, toggleTheme } from './app/shell.js';
import { closePop, confirmInline, copyText, drawer, toast } from './app/ui.js';
import { avatar, cell, grid, loading, pageHead, pill, roleChip } from './app/widgets.js';

// ---------- Security (owner console) ----------

/** "Chrome on macOS" in the reader's language. */
export const deviceLabel = (d) => { const m = /^(.+) on (.+)$/.exec(d || ''); return m ? t('{browser} on {system}', { browser: m[1], system: m[2] }) : t(d || 'Unknown device'); };

export const SIGN_IN_RESULT = {
  SUCCESS: ['Signed in', 'ok'], WRONG_PASSWORD: ['Wrong password', 'warn'], UNKNOWN_ACCOUNT: ['Unknown account', 'warn'],
  NOT_STAFF: ['No back-office access', 'warn'], LOCKED: ['Blocked: too many attempts', 'danger'], WRONG_CODE: ['Wrong code', 'warn'],
};
export const signInQuery = { failedOnly: false, page: 0 };

export async function renderSecurity() {
  view.innerHTML = pageHead('Security', '', '', 'Owner console') + loading();
  const o = await get('/api/security/overview');
  const fig = (label, value, foot = '', cls = '') => `<div class="figure ${cls}"><div class="label">${t(label)}</div><div class="value">${value}</div><div class="foot">${t(foot)}</div></div>`;
  view.innerHTML = pageHead('Security', 'Who is signed in, on which device, and every sign-in attempt.', '', 'Owner console') + consoleNotice() + `
    <section class="figures">
      ${fig('Active now', o.activeUsers, 'People active in the last 15 minutes')}
      ${fig('Signed-in devices', o.activeSessions, 'Open sessions')}
      ${fig('Sign-ins, 24 h', o.signInsLast24h)}
      ${fig('Failed sign-ins, 24 h', o.failedLast24h, '', o.failedLast24h ? 'alert' : '')}
      ${fig('Blocked now', o.locked.length, 'Locked for 15 minutes after wrong passwords', o.locked.length ? 'alert' : '')}
    </section>
    ${o.locked.length ? `<section class="panel" style="margin-bottom:10px"><div class="panel-head"><h2>${t('Blocked after too many wrong passwords')}</h2></div>
      <div class="grid-wrap flush"><table><tbody>${o.locked.map((l) => `<tr><td>${pill(t(l.kind === 'IP' ? 'IP address' : 'Email'), 'warn')} ${esc(l.value)}</td><td class="num muted">${esc(t('Until {time}', { time: dateTime(l.until) }))}</td></tr>`).join('')}</tbody></table></div></section>` : ''}
    <section class="panel" style="margin-bottom:10px"><div class="panel-head"><h2>${t('Signed-in devices')}</h2></div><div id="sessions"></div><div id="session-confirm"></div></section>
    <section class="panel"><div class="panel-head"><h2>${t('Sign-in history')}</h2>
      <div class="seg" role="group" aria-label="${t('Filter')}">${[[false, 'All'], [true, 'Failed only']].map(([v, l]) => `<button data-failed="${v}" class="${v === signInQuery.failedOnly ? 'on' : ''}">${t(l)}</button>`).join('')}</div></div>
      <div id="attempts"></div></section>`;
  const manage = can('STAFF_MANAGE');
  grid($('#sessions', view), {
    rows: o.sessions, key: (x) => x.id, pageSize: 10, emptyTitle: 'Nobody is signed in',
    columns: [
      { key: 'who', label: 'Person', value: (x) => x.name, render: (x) => `<div class="person">${avatar(x.name)}${cell(esc(x.name), x.role ? esc(t(x.role.charAt(0) + x.role.slice(1).toLowerCase())) : '')}</div>` },
      { key: 'device', label: 'Device', value: (x) => x.device, render: (x) => esc(deviceLabel(x.device)) },
      { key: 'ip', label: 'IP address', value: (x) => x.ipAddress || '', render: (x) => `<span class="muted">${esc(x.ipAddress || '—')}</span>` },
      { key: 'since', label: 'Signed in', value: (x) => x.signedInAt, render: (x) => `<span class="muted nowrap">${dateTime(x.signedInAt)}</span>` },
      { key: 'seen', label: 'Last active', value: (x) => x.lastSeenAt, render: (x) => `<span class="nowrap">${ago(x.lastSeenAt)}</span>` },
      { key: 'act', label: '', cls: 'actions-cell', render: (x) => (x.current ? pill(t('This device'), 'ok')
        : manage ? `<button class="btn btn-sm" data-end="${esc(x.id)}" data-name="${esc(x.name)}">${t('End session')}</button>` : '') },
    ],
  });
  $$('[data-end]', view).forEach((b) => b.onclick = (e) => {
    e.stopPropagation();
    confirmInline($('#session-confirm', view), t('{name} will have to sign in again on this device.', { name: b.dataset.name }), 'End session', async () => {
      await api('DELETE', `/api/security/sessions/${b.dataset.end}`);
      toast(t('Session ended'));
      renderSecurity();
    });
  });
  $$('[data-failed]', view).forEach((b) => b.onclick = () => { signInQuery.failedOnly = b.dataset.failed === 'true'; signInQuery.page = 0; renderSecurity(); });
  const loadAttempts = async () => {
    const page = await get(`/api/security/sign-ins?failedOnly=${signInQuery.failedOnly}&page=${signInQuery.page}&size=25`);
    grid($('#attempts', view), {
      rows: page.content, key: (a) => a.id, pageSize: 25, emptyTitle: 'No sign-in attempts',
      server: { ...page, onPage: (n) => { signInQuery.page = n; loadAttempts(); }, onSort: () => {} },
      columns: [
        { key: 'at', label: 'When', render: (a) => `<span class="muted nowrap">${dateTime(a.at)}</span>` },
        { key: 'who', label: 'Account', render: (a) => cell(esc(a.name || a.email), a.name ? esc(a.email) : '') },
        { key: 'result', label: 'Result', render: (a) => { const [l, c] = SIGN_IN_RESULT[a.result] || [a.result, '']; return pill(t(l), c) + (a.count > 1 ? ` <span class="muted">×${Number(a.count)}</span>` : ''); } },
        { key: 'device', label: 'Device', render: (a) => esc(deviceLabel(a.device)) },
        { key: 'ip', label: 'IP address', render: (a) => `<span class="muted">${esc(a.ipAddress || '—')}</span>` },
      ],
    });
  };
  await loadAttempts();
}

// ---------- Sign in ----------

export const loginEl = $('#login');
export const appEl = $('#app');
export const DEMO = [
  { role: 'OWNER', label: 'Owner', email: 'admin@ecommerce.local', pw: 'Admin123!', note: 'Everything, plus the owner console' },
  { role: 'MANAGER', label: 'Manager', email: 'manager@ecommerce.local', pw: 'Manager123!', note: 'Whole back office, decides approvals' },
  { role: 'WAREHOUSE', label: 'Warehouse', email: 'warehouse@ecommerce.local', pw: 'Warehouse123!', note: 'Stock, purchases, shipping' },
  { role: 'SALES', label: 'Sales', email: 'sales@ecommerce.local', pw: 'Sales123!', note: 'Orders and customers' },
];

export const loginBrand = () => `<div class="brand"><span class="brand-mark"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 4h6.5a8 8 0 0 1 0 16H5z"/><path d="M8.5 9h4.5M8.5 12h7M8.5 15h3"/></svg></span><span><b>Depotly</b><small style="display:block">${t('Back office')}</small></span></div>`;

export function showLogin(message) {
  session.user = null;
  session.permissions = new Set();
  session.rules = null;
  assistant.reset();
  appEl.hidden = true;
  drawerEl.hidden = true; backdrop.hidden = true;
  closePop();
  loginEl.hidden = false;
  loginEl.className = 'login';
  document.title = `${t('Sign in')} · Depotly`;
  loginEl.innerHTML = `
    <section class="login-form">
      ${loginBrand()}
      <h1>${t('Sign in')}</h1>
      <p>${esc(message || t('Inventory, purchasing and sales. What you see depends on your role.'))}</p>
      <form novalidate>
        ${field('email', 'Work email', input('email', '', 'type="email" autocomplete="username"'))}
        ${field('password', 'Password', input('password', '', 'type="password" autocomplete="current-password"'))}
        <button type="submit" class="btn btn-primary">${t('Sign in')}</button>
      </form>
    </section>
    <section class="login-side">
      <div class="login-theme actions">${langPicker()}<button class="icon-btn" type="button" data-theme-toggle aria-label="${t('Switch between light and dark theme')}" title="${t('Light / dark')}">${I.moon}</button></div>
      <h2>${t('Demo accounts')}</h2>
      <p>${t('A demo shop with five months of history. Each role sees a different back office; click a row to fill in the form.')}</p>
      <div class="grid-wrap" style="max-width:780px"><table><thead><tr><th>${t('Role')}</th><th>${t('Email')}</th><th>${t('Password')}</th><th>${t('Can do')}</th></tr></thead><tbody>
        ${DEMO.map((d) => `<tr class="clickable" tabindex="0" data-demo="${d.email}"><td>${roleChip(d.role, d.label)}</td><td>${esc(d.email)}</td><td class="muted">${esc(d.pw)}</td><td class="muted">${esc(t(d.note))}</td></tr>`).join('')}
      </tbody></table></div>
    </section>`;
  const form = loginEl.querySelector('form');
  $$('[data-demo]', loginEl).forEach((tr) => {
    const fill = () => { const d = DEMO.find((x) => x.email === tr.dataset.demo); form.email.value = d.email; form.password.value = d.pw; form.querySelector('[type=submit]').focus(); };
    tr.onclick = fill; tr.onkeydown = (e) => { if (e.key === 'Enter') fill(); };
  });
  loginEl.querySelector('[data-theme-toggle]').onclick = toggleTheme;
  mountLangPicker(loginEl);
  onSubmit(form, async (v) => afterPassword(await api('POST', '/api/auth/login', { email: v.email, password: v.password })));
  form.email.focus();
}

/** Replaces the form side of the sign-in page with another step; the demo accounts stay beside it. */
export function loginStep(title, intro, inner) {
  const box = loginEl.querySelector('.login-form');
  box.innerHTML = `${loginBrand()}<h1>${esc(title)}</h1>${intro ? `<p>${esc(intro)}</p>` : ''}${inner}
    <p class="login-back"><button type="button" class="btn btn-sm" data-back>${t('Back to sign-in')}</button></p>`;
  box.querySelector('[data-back]').onclick = () => { leaveReset(); showLogin(); };
  return box;
}

/** The password was right: signed in, or a second step follows. */
export function afterPassword(auth) {
  if (auth.twoFactor === 'CODE') showCodeStep(auth.challenge);
  else if (auth.twoFactor === 'ENROL') showEnrolStep(auth.challenge);
  else signedIn(auth);
}

export function signedIn(auth) {
  tokens.set(auth.token, auth.expiresAt);
  if (!auth.recoveryCodes?.length) { enterApp(auth); return; }
  // An owner who has just set up the authenticator sees the recovery codes once before entering
  const box = loginStep(t('Save your recovery codes'), '', `${recoveryCodesBlock(auth.recoveryCodes)}
    <button type="button" class="btn btn-primary" data-continue>${t('I have saved them')}</button>`);
  box.querySelector('.login-back').remove();
  mountRecoveryCodes(box, auth.recoveryCodes);
  box.querySelector('[data-continue]').onclick = () => enterApp(auth);
}

export const codeInput = () => input('code', '', 'inputmode="numeric" autocomplete="one-time-code" maxlength="7" spellcheck="false"');

export function showCodeStep(challenge, recovery = false) {
  const box = loginStep(t('Two-step sign-in'), recovery ? t('Enter one of your recovery codes. Each code works once.')
    : t('Enter the 6-digit code from your authenticator app.'), `
    <form novalidate>
      ${recovery ? field('recoveryCode', 'Recovery code', input('recoveryCode', '', 'autocomplete="off" spellcheck="false" maxlength="40"')) : field('code', 'Code', codeInput())}
      <button type="submit" class="btn btn-primary">${t('Verify')}</button>
    </form>
    <p><button type="button" class="btn btn-sm" data-switch>${recovery ? t('Use the authenticator app') : t('Use a recovery code instead')}</button></p>`);
  box.querySelector('[data-switch]').onclick = () => showCodeStep(challenge, !recovery);
  const form = box.querySelector('form');
  onSubmit(form, async (v) => signedIn(await api('POST', '/api/auth/login/two-factor',
    recovery ? { challenge, recoveryCode: v.recoveryCode } : { challenge, code: v.code })));
  form.querySelector('input').focus();
}

/** Owners must have an authenticator: it is set up here, and its first code completes the sign-in. */
export async function showEnrolStep(challenge) {
  const box = loginStep(t('Set up two-step sign-in'), t('Owners sign in with their password and a code from an authenticator app.'), `<div data-setup>${loading()}</div>`);
  const slot = box.querySelector('[data-setup]');
  let setup;
  try { setup = await api('POST', '/api/auth/login/two-factor/setup', { challenge }); } catch (err) { slot.innerHTML = `<p class="danger-text">${esc(err.message)}</p>`; return; }
  slot.innerHTML = `${setupBlock(setup)}<form novalidate>${field('code', 'Code from the app', codeInput())}
    <button type="submit" class="btn btn-primary">${t('Turn on and sign in')}</button></form>`;
  const form = slot.querySelector('form');
  // The setup answer carries a challenge bound to this secret; only that one completes the sign-in
  onSubmit(form, async (v) => signedIn(await api('POST', '/api/auth/login/two-factor', { challenge: setup.challenge, code: v.code })));
  form.querySelector('input').focus();
}

/** The QR code, drawn by the server as an image, and the key to type in by hand. */
export const setupBlock = (s) => `<div class="totp-setup">
    <img src="${esc(s.qrCode)}" width="168" height="168" alt="${esc(t('QR code for your authenticator app'))}">
    <div><p>${t('Scan the QR code with an authenticator app, then enter the code it shows.')}</p>
      <p class="small muted">${t('Cannot scan it? Enter this key in the app:')}</p>
      <code class="totp-key">${esc(s.secret.replace(/(.{4})(?=.)/g, '$1 '))}</code></div></div>`;
export const recoveryCodesBlock = (codes) => `<div class="notice">${I.info}<span>${t('Keep these recovery codes somewhere safe. Each one signs you in once if you lose your phone. They are shown only now.')}</span></div>
    <ol class="recovery-codes">${codes.map((c) => `<li><code>${esc(c)}</code></li>`).join('')}</ol>
    <p><button type="button" class="btn btn-sm" data-copy-codes>${t('Copy codes')}</button></p>`;
export const mountRecoveryCodes = (root, codes) => { root.querySelector('[data-copy-codes]').onclick = () => copyText(codes.join('\n')); };

/** The page behind a password reset link (#/reset/<token>); it works without signing in. */
export async function showReset(token) {
  showLogin();
  const box = loginStep(t('Choose a new password'), '', `<div data-reset>${loading()}</div>`);
  const slot = box.querySelector('[data-reset]');
  let who;
  try { who = await api('POST', '/api/auth/password-reset/check', { token }); } catch (err) { slot.innerHTML = `<p class="danger-text">${esc(err.message)}</p>`; return; }
  slot.innerHTML = `<p>${esc(t('Hello {name}. Choose a new password for {email}.', { name: who.name, email: who.email }))}</p>
    <form novalidate>
      ${field('password', 'New password', input('password', '', 'type="password" autocomplete="new-password"'), 'At least 8 characters')}
      ${field('repeat', 'Repeat new password', input('repeat', '', 'type="password" autocomplete="new-password"'))}
      <button type="submit" class="btn btn-primary">${t('Set new password')}</button>
    </form>`;
  const form = slot.querySelector('form');
  onSubmit(form, async (v) => {
    if (v.password !== v.repeat) throw new ApiError(t('The two new passwords do not match'), 400, { repeat: t('Does not match the new password') });
    await api('POST', '/api/auth/password-reset', { token, password: v.password });
    leaveReset();
    showLogin(t('Your password was changed and every device was signed out. Sign in with the new password.'));
  });
  form.password.focus();
}
export const resetToken = () => /^#\/reset\/([A-Za-z0-9_-]{20,100})$/.exec(location.hash)?.[1];
// The token sits in the address fragment, which browsers never send to a server; it is dropped once used
export const leaveReset = () => { if (location.hash.startsWith('#/reset/')) history.replaceState(null, '', location.pathname + location.search); };

export function enterApp(auth) {
  session.user = auth.user;
  session.permissions = new Set(auth.permissions);
  $('#api-docs').hidden = !auth.apiDocs;
  loginEl.hidden = true;
  loginEl.innerHTML = '';
  appEl.hidden = false;
  paintUser();
  $('#space-switch').hidden = !can('STAFF_MANAGE');
  if (MOD !== 'Ctrl/⌘') $('#gsearch-key').textContent = MOD === '⌘' ? '⌘K' : 'Ctrl K';
  resetRoute();
  refreshCounts();
  assistant.load();
  route();
}

export function paintUser() {
  const user = session.user;
  $('#me-btn').innerHTML = `${avatar(user.fullName)}<span class="name">${esc(user.fullName)}</span>`;
  $('#side-role').innerHTML = `${t('Signed in as')} ${roleChip(user.role, user.roleLabel)}`;
}

export function signOut() {
  tokens.clear();
  // Ends the session on the server and removes the refresh cookie, so no copy of either token works any more
  fetch('/api/auth/session/logout', { method: 'POST', headers: SESSION_HEADERS, credentials: 'same-origin' }).catch(() => {});
  toast(t('Signed out'));
  showLogin();
}

window.addEventListener('hashchange', () => {
  if (session.user) route();
  else if (resetToken()) showReset(resetToken());
});
window.addEventListener('beforeunload', (e) => { if (drawer.dirty) { e.preventDefault(); e.returnValue = ''; } });
setInterval(() => { if (session.user && document.visibilityState === 'visible') refreshCounts(); }, 30000);

(async () => {
  // Earlier versions kept the token in localStorage; remove any that is left there
  try { localStorage.removeItem('depotly.token'); } catch { /* private mode */ }
  if (resetToken()) { showReset(resetToken()); return; }
  // A reload starts without a token: the refresh cookie, if there is a session, gives a new one
  const auth = await renewSession().catch(() => null);
  if (auth) enterApp(auth); else showLogin();
})();
