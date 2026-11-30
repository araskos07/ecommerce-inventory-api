// My account: password, two-step sign-in and signed-in devices.
import { ApiError, api, get } from '../api.js';
import { ago, date, t } from '../format.js';
import { field, input, onSubmit } from '../forms.js';
import { esc } from '../helpers.js';
import { I } from '../icons.js';
import { codeInput, mountRecoveryCodes, recoveryCodesBlock, setupBlock } from '../login.js';
import { PERM_LABEL } from './console.js';
import { deviceLabel } from './security.js';
import { session } from '../session.js';
import { langPicker, mountLangPicker } from '../shell.js';
import { drawer, toast } from '../ui.js';
import { avatar, cell, loading, pill, roleChip } from '../widgets.js';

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
  if (!box.isConnected) return;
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
  if (!box.isConnected) return;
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
