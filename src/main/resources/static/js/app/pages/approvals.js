// Approvals: the requests waiting for a manager, and the requester's view of their own.
import { api, get } from '../api.js';
import { $, $$, view } from '../dom.js';
import { ago, money, plural, t } from '../format.js';
import { orNull } from '../forms.js';
import { esc } from '../helpers.js';
import { I } from '../icons.js';
import { refreshCounts } from '../nav.js';
import { claimView } from '../router.js';
import { can, rules, session } from '../session.js';
import { toast } from '../ui.js';
import { cell, grid, loading, pageHead, statusPill } from '../widgets.js';

export function sentForApproval(approval) {
  toast(t('Sent to a manager for approval: {s}', { s: I18N.server(approval.summary) }), 'wait');
  refreshCounts();
}

export const APPROVAL_TYPES = { PURCHASE: ['Purchase', I.purchases], STOCK_ADJUSTMENT: ['Stock correction', I.stock], ORDER_CANCEL: ['Cancellation', I.orders] };
export const approvalState = { tab: 'PENDING', grid: {} };

export async function renderApprovals(live = claimView('approvals')) {
  // A control of a page that is no longer shown draws nothing
  if (!live()) return;
  const decider = can('APPROVALS_DECIDE');
  const r = await rules();
  if (!live()) return;
  view.innerHTML = pageHead(decider ? t('Approvals') : t('My requests'),
    decider ? t('Approving carries the action out immediately. Nobody can decide their own request.') : t('Actions over the limits wait here until a manager decides.')) + `
    <div class="toolbar"><div class="seg" role="group" aria-label="${t('Filter')}">${[['PENDING', 'Waiting'], ['APPROVED', 'Approved'], ['REJECTED', 'Rejected'], ['', 'All']].map(([v, l]) => `<button data-tab="${v}" class="${v === approvalState.tab ? 'on' : ''}">${t(l)}</button>`).join('')}</div>
      <span class="grow"></span><span class="small muted">${t('Limits: purchases over {a}, corrections over {n} units', { a: money(r.purchaseThreshold), n: r.stockAdjustmentThreshold })}${r.orderCancelNeedsApproval ? t(', all staff cancellations') : ''}${r.cumulativeThresholds ? t(', counted over 24 hours') : ''}${can('SETTINGS_MANAGE') ? ` &nbsp;<a href="#/rules">${t('Change')}</a>` : ''}</span></div>
    <div id="list">${loading()}</div>`;
  $$('[data-tab]', view).forEach((b) => b.onclick = () => { approvalState.tab = b.dataset.tab; renderApprovals(); });
  const items = await get('/api/approvals' + (approvalState.tab ? `?status=${approvalState.tab}` : ''));
  if (!live()) return;
  const me = session.user.fullName;
  grid($('#list', view), {
    rows: items, key: (a) => a.id, state: approvalState.grid, emptyTitle: approvalState.tab === 'PENDING' ? t('Nothing is waiting') : t('No requests here'),
    columns: [
      { key: 'type', label: 'Type', value: (a) => a.type, render: (a) => `<span class="person">${APPROVAL_TYPES[a.type][1]}${t(APPROVAL_TYPES[a.type][0])}</span>` },
      { key: 'summary', label: 'Request', value: (a) => a.summary, render: (a) => `${cell(esc(I18N.server(a.summary)), a.reason ? `${t('Reason')}: ${esc(a.reason)}` : '')}${a.status !== 'PENDING' ? `<div class="cell-sub">${t(a.status === 'APPROVED' ? 'Approved by {name}' : 'Rejected by {name}', { name: esc(a.decidedByName) })} ${ago(a.decidedAt)}${a.decisionNote ? `: “${esc(a.decisionNote)}”` : ''}</div>` : ''}` },
      { key: 'requestedByName', label: 'Asked by', value: (a) => a.requestedByName, render: (a) => cell(esc(a.requestedByName), ago(a.createdAt)) },
      { key: 'amount', label: 'Value', cls: 'num', value: (a) => Number(a.amount ?? a.quantity ?? 0), render: (a) => `<span class="strong">${a.amount ? money(a.amount) : a.type === 'STOCK_ADJUSTMENT' ? `${a.quantity > 0 ? '+' : ''}${plural(a.quantity, 'unit')}` : '—'}</span>` },
      { key: 'status', label: 'Status', value: (a) => a.status, render: (a) => statusPill(a.status) },
      ...(decider ? [{ key: 'decide', label: 'Decision', render: (a) => a.status !== 'PENDING' ? '' : a.requestedByName === me ? `<span class="small faint">${t('Your own request')}</span>`
        : `<div class="decide" data-decide="${a.id}"><input maxlength="300" placeholder="${t('Note (optional)')}" aria-label="${t('Decision note')}"><button class="btn btn-sm btn-ok" data-v="approve">${I.check}${t('Approve')}</button><button class="btn btn-sm btn-danger" data-v="reject">${I.x}${t('Reject')}</button></div>` }] : []),
    ],
    afterDraw: (c) => $$('[data-decide]', c).forEach((box) => $$('[data-v]', box).forEach((b) => b.onclick = async () => {
      $$('button', box).forEach((x) => { x.disabled = true; });
      try {
        const res = await api('POST', `/api/approvals/${box.dataset.decide}/${b.dataset.v}`, { note: orNull(box.querySelector('input').value.trim()) });
        toast(`${b.dataset.v === 'approve' ? t('Approved') : t('Rejected')}: ${I18N.server(res.summary)}`);
        session.rules = null; refreshCounts(); renderApprovals();
      } catch (e) { toast(e.message, 'error'); $$('button', box).forEach((x) => { x.disabled = false; }); }
    })),
  });
}
