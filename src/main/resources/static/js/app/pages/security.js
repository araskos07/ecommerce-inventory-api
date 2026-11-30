// Owner console: who is signed in where, and the sign-in history.
import { api, get } from '../api.js';
import { $, $$, view } from '../dom.js';
import { ago, dateTime, t } from '../format.js';
import { esc } from '../helpers.js';
import { claimView } from '../router.js';
import { can } from '../session.js';
import { confirmInline, toast } from '../ui.js';
import { avatar, cell, grid, loading, pageHead, pill } from '../widgets.js';
import { consoleNotice } from './console.js';

/** "Chrome on macOS" in the reader's language. */
export const deviceLabel = (d) => { const m = /^(.+) on (.+)$/.exec(d || ''); return m ? t('{browser} on {system}', { browser: m[1], system: m[2] }) : t(d || 'Unknown device'); };

export const SIGN_IN_RESULT = {
  SUCCESS: ['Signed in', 'ok'], WRONG_PASSWORD: ['Wrong password', 'warn'], UNKNOWN_ACCOUNT: ['Unknown account', 'warn'],
  NOT_STAFF: ['No back-office access', 'warn'], LOCKED: ['Blocked: too many attempts', 'danger'], WRONG_CODE: ['Wrong code', 'warn'],
};
export const signInQuery = { failedOnly: false, page: 0 };

export async function renderSecurity(live = claimView('security')) {
  // A control of a page that is no longer shown draws nothing
  if (!live()) return;
  view.innerHTML = pageHead('Security', '', '', 'Owner console') + loading();
  const o = await get('/api/security/overview');
  if (!live()) return;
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
    // Paging, sorting and the search run later; they draw nothing once the page has been left
    if (!live()) return;
    const page = await get(`/api/security/sign-ins?failedOnly=${signInQuery.failedOnly}&page=${signInQuery.page}&size=25`);
    if (!live()) return;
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
