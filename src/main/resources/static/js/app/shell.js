// The header around every page: theme, language, notifications and the account menu.
import { codeInput, mountRecoveryCodes, paintUser, recoveryCodesBlock, setupBlock, showLogin, signOut } from '../app.js';
import { ApiError, api, get } from './api.js';
import { $, $$ } from './dom.js';
import { ago, buildFormats, date, t } from './format.js';
import { field, input, onSubmit } from './forms.js';
import { esc } from './helpers.js';
import { I } from './icons.js';
import { refreshCounts } from './nav.js';
import { PERM_LABEL } from './pages/console.js';
import { deviceLabel } from './pages/security.js';
import { repaintNav, route } from './router.js';
import { session } from './session.js';
import { showHelp } from './shortcuts.js';
import { closePop, drawer, openPop, popover, toast } from './ui.js';
import { avatar, cell, loading, pill, roleChip } from './widgets.js';

// ---------- Theme ----------

export function setTheme(next) {
  document.documentElement.dataset.theme = next;
  try { localStorage.setItem('depotly.theme', next); } catch { /* private mode */ }
}
export const toggleTheme = () => setTheme(document.documentElement.dataset.theme === 'dark' ? 'light' : 'dark');
$('#theme-btn').addEventListener('click', toggleTheme);

// ---------- Language ----------
// English, Polish, Turkish, German and Spanish. The choice is remembered in the browser.

/** Fills the fixed parts of index.html: data-i18n sets the text, data-i18n-attr="placeholder" etc. an attribute. */
export function localizeStatic() {
  document.documentElement.lang = I18N.lang;
  const code = document.getElementById('lang-code');
  if (code) code.textContent = I18N.lang.toUpperCase();
  $$('[data-i18n]').forEach((el) => {
    const key = el.dataset.i18nKey || (el.dataset.i18nKey = el.dataset.i18n);
    if (el.dataset.i18nAttr) el.setAttribute(el.dataset.i18nAttr, t(key)); else el.textContent = t(key);
    // Screen readers read aria-label: keep it in the same language as the visible text
    const aria = el.dataset.i18nAria || (el.hasAttribute('aria-label') ? (el.dataset.i18nAria = el.getAttribute('aria-label')) : null);
    if (aria) el.setAttribute('aria-label', t(aria));
  });
}
export const langPicker = () => `<label class="lang-select" title="${t('Language')}">${I.globe}<select data-lang-picker aria-label="${t('Language')}">${I18N.LANGS.map((l) => `<option value="${l.code}" ${l.code === I18N.lang ? 'selected' : ''}>${l.label}</option>`).join('')}</select></label>`;
export const mountLangPicker = (root) => root.querySelector('[data-lang-picker]')?.addEventListener('change', (e) => setLanguage(e.target.value));

export function setLanguage(code) {
  I18N.set(code);
  buildFormats();
  localizeStatic();
  if (!session.user) { showLogin(); return; }
  paintUser();
  repaintNav();
  route();
  toast(t('Language changed'));
}
localizeStatic();

/** Notifications are stored with what happened, so they can be worded in the reader's language. */
export const NOTIFICATION_KINDS = { REQUEST_NEW: '{name} needs your approval', REQUEST_APPROVED: '{name} approved your request', REQUEST_REJECTED: '{name} rejected your request' };
export const notificationTitle = (n) => (NOTIFICATION_KINDS[n.kind] ? t(NOTIFICATION_KINDS[n.kind], { name: n.actorName }) : n.title);

$('#notif-btn').addEventListener('click', async () => {
  const btn = $('#notif-btn');
  if (openPop?.btn === btn) { closePop(); return; }
  const inbox = await get('/api/notifications');
  popover(btn, 'notif-pop', `<div class="pop-head">${t('Notifications')}${inbox.unread ? `<button type="button" data-all>${t('Mark all as read')}</button>` : ''}</div>
    ${inbox.items.length ? `<ul>${inbox.items.map((n) => `<li class="${n.read ? '' : 'unread'}" data-n="${n.id}" data-link="${esc(n.link || '')}">
      <div class="grow"><div>${esc(notificationTitle(n))}</div><small>${esc(I18N.server(n.body || ''))}</small><small>${ago(n.createdAt)}</small></div></li>`).join('')}</ul>`
      : `<div class="empty-pop">${t('Nothing new. You will hear here when someone decides your request or needs your approval.')}</div>`}`, (el) => {
    el.querySelector('[data-all]')?.addEventListener('click', async () => { await api('POST', '/api/notifications/read-all'); closePop(); refreshCounts(); });
    $$('[data-n]', el).forEach((li) => li.onclick = async () => {
      closePop();
      if (li.classList.contains('unread')) { await api('POST', `/api/notifications/${li.dataset.n}/read`); refreshCounts(); }
      if (li.dataset.link) { if (location.hash === li.dataset.link) route(); else location.hash = li.dataset.link; }
    });
  });
});

$('#lang-btn').addEventListener('click', () => {
  popover($('#lang-btn'), 'user-pop lang-pop', `<div class="pop-head">${t('Language')}</div>
    <ul style="padding:4px">${I18N.LANGS.map((l) => `<li style="padding:0"><button class="item" data-lang="${l.code}" lang="${l.code}" aria-current="${l.code === I18N.lang}">${l.code === I18N.lang ? I.check : '<svg viewBox="0 0 24 24"></svg>'}<span class="grow">${l.label}</span><small class="muted">${l.code.toUpperCase()}</small></button></li>`).join('')}</ul>`, (el) => {
    $$('[data-lang]', el).forEach((b) => b.onclick = () => { closePop(); if (b.dataset.lang !== I18N.lang) setLanguage(b.dataset.lang); });
  });
});

$('#me-btn').addEventListener('click', () => {
  const u = session.user;
  popover($('#me-btn'), 'user-pop', `<div class="who"><strong>${esc(u.fullName)}</strong><div class="small muted">${esc(u.email)}</div><div style="margin-top:6px">${roleChip(u.role, u.roleLabel)}</div></div>
    <ul style="padding:4px">
      <li style="padding:0"><button class="item" data-act="profile">${I.user}${t('My account and password')}</button></li>
      <li style="padding:0"><button class="item" data-act="theme">${I.moon}${t('Switch light / dark')}</button></li>
      <li style="padding:0"><button class="item" data-act="keys">${I.keyboard}${t('Keyboard shortcuts')}</button></li>
      <li class="group">${t('Language')}</li>
      ${I18N.LANGS.map((l) => `<li style="padding:0"><button class="item" data-lang="${l.code}" lang="${l.code}">${l.code === I18N.lang ? I.check : `<svg viewBox="0 0 24 24"></svg>`}${l.label}</button></li>`).join('')}
      <li style="padding:0;border-top:1px solid var(--line);margin-top:4px;padding-top:4px"><button class="item" data-act="out">${I.logout}${t('Sign out')}</button></li>
    </ul>`, (el) => {
    $$('[data-lang]', el).forEach((b) => b.onclick = () => { closePop(); setLanguage(b.dataset.lang); });
    el.querySelector('[data-act=profile]').onclick = () => { closePop(); openProfile(); };
    el.querySelector('[data-act=theme]').onclick = () => { toggleTheme(); };
    el.querySelector('[data-act=keys]').onclick = () => { closePop(); showHelp(); };
    el.querySelector('[data-act=out]').onclick = () => { closePop(); signOut(); };
  });
});

export function openProfile() {
  const u = session.user;
  drawer.open(t('My account'), `
    <div class="person" style="margin-bottom:12px">${avatar(u.fullName, 'lg')}<div class="grow"><div class="strong">${esc(u.fullName)}</div><div class="small muted">${esc(u.email)}</div></div>${roleChip(u.role, u.roleLabel)}</div>
    <dl class="facts"><dt>${t('Member since')}</dt><dd>${date(u.createdAt)}</dd><dt>${t('Language')}</dt><dd>${langPicker()}</dd><dt>${t('What you can do')}</dt><dd>${[...session.permissions].map((p) => `<span class="perm" style="display:inline-block;margin:0 3px 3px 0">${t(PERM_LABEL[p] || p)}</span>`).join('')}</dd></dl>
    <div class="section"><h3>${t('Change password')}</h3>
      <form novalidate id="pw-form">
        ${field('currentPassword', t('Current password'), input('currentPassword', '', 'type="password" autocomplete="current-password"'))}
        <div class="row">${field('newPassword', t('New password'), input('newPassword', '', 'type="password" autocomplete="new-password"'), t('At least 8 characters'))}
        ${field('repeat', t('Repeat new password'), input('repeat', '', 'type="password" autocomplete="new-password"'))}</div>
        <button type="submit" class="btn btn-primary">${I.key}${t('Change password')}</button>
      </form></div>
    <div class="section" id="my-2fa-section" hidden><h3>${t('Two-step sign-in')}</h3><div id="my-2fa"></div></div>
    <div class="section"><h3>${t('Signed-in devices')}</h3><div id="my-sessions">${loading()}</div></div>`, (body) => {
    mountLangPicker(body);
    paintMySessions(body.querySelector('#my-sessions'));
    paintTwoFactor(body.querySelector('#my-2fa'));
    const form = body.querySelector('form');
    onSubmit(form, async (v) => {
      if (v.newPassword !== v.repeat) throw new ApiError(t('The two new passwords do not match'), 400, { repeat: t('Does not match the new password') });
      await api('POST', '/api/auth/password', { currentPassword: v.currentPassword, newPassword: v.newPassword });
      form.reset(); drawer.dirty = false; toast(t('Password changed. Your other devices were signed out.'));
      paintMySessions(body.querySelector('#my-sessions'));
    });
  });
}

/** The account's authenticator: set it up, make new recovery codes, or turn it off where that is allowed. */
export async function paintTwoFactor(box) {
  const s = await get('/api/auth/two-factor');
  const section = box.closest('.section');
  section.hidden = !s.available && !s.enabled;
  if (section.hidden) return;
  if (!s.enabled) {
    box.innerHTML = `<p class="small muted" style="margin:0 0 8px">${t('Besides your password, sign in with a code from an authenticator app on your phone.')}</p>
      <button type="button" class="btn" data-setup>${I.shield}${t('Set up two-step sign-in')}</button>`;
    box.querySelector('[data-setup]').onclick = async () => {
      let setup;
      try { setup = await api('POST', '/api/auth/two-factor/setup'); } catch (err) { toast(err.message, 'error'); return; }
      box.innerHTML = `${setupBlock(setup)}<form novalidate data-clean>${field('code', 'Code from the app', codeInput())}
        <button type="submit" class="btn btn-primary">${t('Turn on')}</button></form>`;
      const form = box.querySelector('form');
      onSubmit(form, async (v) => {
        const r = await api('POST', '/api/auth/two-factor/confirm', { code: v.code });
        toast(t('Two-step sign-in is on'));
        showRecoveryCodesIn(box, r.recoveryCodes);
      });
      form.querySelector('input').focus();
    };
    return;
  }
  box.innerHTML = `<p class="small" style="margin:0 0 8px">${pill(t('On'), 'ok')} ${esc(t('{n} recovery codes left', { n: s.recoveryCodesLeft }))}${s.required ? ` · ${esc(t('Required for owners'))}` : ''}</p>
    <form novalidate data-clean data-codes><div class="row">${field('code', 'Code from the app', codeInput())}<div class="field"><label>&nbsp;</label><button type="submit" class="btn">${t('New recovery codes')}</button></div></div></form>
    ${s.required ? '' : `<form novalidate data-clean data-off><div class="row">${field('password', 'Current password', input('password', '', 'type="password" autocomplete="current-password"'))}<div class="field"><label>&nbsp;</label><button type="submit" class="btn btn-danger">${t('Turn off')}</button></div></div></form>`}`;
  onSubmit(box.querySelector('[data-codes]'), async (v) => {
    const r = await api('POST', '/api/auth/two-factor/recovery-codes', { code: v.code });
    showRecoveryCodesIn(box, r.recoveryCodes);
  });
  const off = box.querySelector('[data-off]');
  if (off) onSubmit(off, async (v) => { await api('POST', '/api/auth/two-factor/disable', { password: v.password }); toast(t('Two-step sign-in is off')); paintTwoFactor(box); });
}
export function showRecoveryCodesIn(box, codes) {
  box.innerHTML = `${recoveryCodesBlock(codes)}<button type="button" class="btn btn-primary" data-done>${t('I have saved them')}</button>`;
  mountRecoveryCodes(box, codes);
  box.querySelector('[data-done]').onclick = () => paintTwoFactor(box);
}

export async function paintMySessions(box) {
  const list = await get('/api/auth/sessions');
  const others = list.filter((x) => !x.current).length;
  box.innerHTML = `<div class="grid-wrap flush"><table><tbody>${list.map((x) => `<tr>
      <td>${cell(esc(deviceLabel(x.device)), esc(x.ipAddress || ''))}</td>
      <td class="num muted">${x.current ? pill(t('This device'), 'ok') : esc(t('Active {ago}', { ago: ago(x.lastSeenAt) }))}</td></tr>`).join('')}</tbody></table></div>
    ${others ? `<button type="button" class="btn" data-end-others style="margin-top:8px">${I.logout}${t('Sign out other devices')}</button>` : `<p class="small muted" style="margin-top:6px">${t('You are signed in on this device only.')}</p>`}`;
  box.querySelector('[data-end-others]')?.addEventListener('click', async () => {
    const r = await api('POST', '/api/auth/sessions/end-others');
    toast(t('Signed out on {n} other devices', { n: r.ended }));
    paintMySessions(box);
  });
}

$('#menu-toggle').addEventListener('click', () => document.body.classList.toggle('nav-open'));
$('#nav').addEventListener('click', (e) => { if (e.target.closest('a')) document.body.classList.remove('nav-open'); });
