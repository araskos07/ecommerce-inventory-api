// The header around every page: theme, language, notifications and the account menu.
import { api, get } from './api.js';
import { $, $$ } from './dom.js';
import { ago, buildFormats, t } from './format.js';
import { esc } from './helpers.js';
import { I } from './icons.js';
import { paintUser, showLogin, signOut } from './login.js';
import { refreshCounts } from './nav.js';
import { openProfile } from './pages/profile.js';
import { repaintNav, route } from './router.js';
import { session } from './session.js';
import { showHelp } from './shortcuts.js';
import { closePop, openPop, popover, toast } from './ui.js';
import { roleChip } from './widgets.js';

export function setTheme(next) {
  document.documentElement.dataset.theme = next;
  try { localStorage.setItem('depotly.theme', next); } catch { /* private mode */ }
}
export const toggleTheme = () => setTheme(document.documentElement.dataset.theme === 'dark' ? 'light' : 'dark');
$('#theme-btn').addEventListener('click', toggleTheme);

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
  // The language button shows the language code, so its name carries it too
  document.getElementById('lang-btn')?.setAttribute('aria-label', `${t('Language')}: ${I18N.lang.toUpperCase()}`);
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
    // The link opens at once and the notification is marked read on the side, so the request never holds the
    // navigation up and its answer cannot take the person back to the link after they have moved on
    $$('[data-n]', el).forEach((li) => li.onclick = () => {
      closePop();
      if (li.classList.contains('unread')) api('POST', `/api/notifications/${li.dataset.n}/read`).then(refreshCounts, () => { /* stays unread */ });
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

$('#menu-toggle').addEventListener('click', () => document.body.classList.toggle('nav-open'));
$('#nav').addEventListener('click', (e) => { if (e.target.closest('a')) document.body.classList.remove('nav-open'); });
