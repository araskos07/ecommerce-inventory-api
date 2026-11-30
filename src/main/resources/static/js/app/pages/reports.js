// Sales report for a period.
import { download, get } from '../api.js';
import { barChart, hbars } from '../charts.js';
import { $, $$, view } from '../dom.js';
import { date, money, t, today } from '../format.js';
import { esc } from '../helpers.js';
import { I } from '../icons.js';
import { claimView } from '../router.js';
import { can } from '../session.js';
import { cell, loading, pageHead } from '../widgets.js';
import { editCustomer } from './customers.js';

export const reportRange = { preset: '90', from: '', to: '' };
export const isoDay = (d) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
export function rangeOf(preset) {
  if (preset === 'custom' && reportRange.from && reportRange.to) return { from: reportRange.from, to: reportRange.to };
  const to = new Date();
  const from = new Date(to);
  if (preset === 'year') from.setMonth(0, 1); else from.setDate(to.getDate() - Number(preset === 'custom' ? 90 : preset) + 1);
  return { from: isoDay(from), to: isoDay(to) };
}

export async function renderReports(live = claimView('reports')) {
  // A control of a page that is no longer shown draws nothing
  if (!live()) return;
  const presets = [['30', '30 days'], ['90', '90 days'], ['365', '12 months'], ['year', 'This year'], ['custom', 'Custom']];
  const { from, to } = rangeOf(reportRange.preset);
  view.innerHTML = pageHead('Sales report', t('{a} to {b}. Cancelled orders are excluded.', { a: date(from), b: date(to) }), `<button class="btn" data-export>${I.download}${t('Download CSV')}</button>`, 'Analysis') + `
    <div class="toolbar"><div class="seg" role="group" aria-label="${t('Period')}">${presets.map(([v, l]) => `<button data-preset="${v}" class="${v === reportRange.preset ? 'on' : ''}">${t(l)}</button>`).join('')}</div>
      ${reportRange.preset === 'custom' ? `<span class="sep"></span><input type="date" data-from value="${esc(from)}" max="${today()}" style="width:150px" aria-label="${t('From')}"><span class="muted">–</span><input type="date" data-to value="${esc(to)}" max="${today()}" style="width:150px" aria-label="${t('To')}"><button class="btn btn-sm" data-apply>${t('Apply')}</button>` : ''}
    </div><div id="report" style="margin-top:10px">${loading()}</div>`;
  $$('[data-preset]', view).forEach((b) => b.onclick = () => { reportRange.preset = b.dataset.preset; if (b.dataset.preset === 'custom') { reportRange.from = from; reportRange.to = to; } renderReports(); });
  // Only calendar dates are taken from the two inputs; anything else keeps the previous range
  const day = (sel, fallback) => { const v = view.querySelector(sel).value; return /^\d{4}-\d{2}-\d{2}$/.test(v) ? v : fallback; };
  view.querySelector('[data-apply]')?.addEventListener('click', () => { reportRange.from = day('[data-from]', from); reportRange.to = day('[data-to]', to); renderReports(); });
  view.querySelector('[data-export]').onclick = () => download(`/api/reports/sales.csv?${new URLSearchParams({ from, to })}`, 'sales.csv');
  const r = await get(`/api/reports/sales?${new URLSearchParams({ from, to })}`);
  if (!live()) return;
  const fig = (label, value) => `<div class="figure"><div class="label">${t(label)}</div><div class="value">${value}</div></div>`;
  const months = r.byMonth.map((m) => ({ total: m.revenue, label: new Date(m.label + '-01').toLocaleDateString(I18N.locale, { month: 'short', year: '2-digit' }) }));
  const totalRev = Number(r.revenue) || 1;
  $('#report', view).innerHTML = `
    <section class="figures">${fig('Revenue', money(r.revenue))}${fig('Orders', r.orders)}${fig('Average order', money(r.averageOrderValue))}${fig('Units sold', r.unitsSold)}${fig('Cancelled orders', r.cancelledOrders)}</section>
    <div class="cols">
      <div class="stack">
        <section class="panel"><div class="panel-head"><h2>${t('Revenue by month')}</h2></div><div class="panel-body">${r.orders ? barChart(months, { monthly: true }) : `<p class="muted">${t('No sales in this period.')}</p>`}</div></section>
        <section class="panel"><div class="panel-head"><h2>${t('By category')}</h2></div><div class="grid-wrap flush"><table><thead><tr><th>${t('Category')}</th><th class="num">${t('Units')}</th><th class="num">${t('Revenue')}</th><th class="num">${t('Share')}</th></tr></thead><tbody>
          ${r.byCategory.map((c) => `<tr><td class="cell-title">${esc(c.label)}</td><td class="num">${c.units}</td><td class="num strong">${money(c.revenue)}</td><td class="num muted">${((Number(c.revenue) / totalRev) * 100).toFixed(1)}%</td></tr>`).join('') || `<tr><td colspan="4" class="muted">${t('No sales')}</td></tr>`}
        </tbody></table></div></section>
      </div>
      <div class="stack">
        <section class="panel"><div class="panel-head"><h2>${t('Revenue share')}</h2></div><div class="panel-body">${r.byCategory.length ? hbars(r.byCategory, (s) => Number(s.revenue), (s) => money(s.revenue)) : `<p class="muted">${t('No sales.')}</p>`}</div></section>
        <section class="panel"><div class="panel-head"><h2>${t('Top customers')}</h2></div><div class="grid-wrap flush"><table><thead><tr><th>${t('Customer')}</th><th class="num">${t('Orders')}</th><th class="num">${t('Revenue')}</th></tr></thead><tbody>
          ${r.topCustomers.map((c) => `<tr class="${can('CUSTOMERS_VIEW') ? 'clickable' : ''}" data-cust="${c.customerId}"><td>${cell(esc(c.name), esc(c.email))}</td><td class="num">${c.orders}</td><td class="num strong">${money(c.revenue)}</td></tr>`).join('') || `<tr><td colspan="3" class="muted">${t('No customers in this period')}</td></tr>`}
        </tbody></table></div></section>
      </div>
    </div>`;
  if (can('CUSTOMERS_VIEW')) $$('[data-cust]', view).forEach((tr) => tr.onclick = () => editCustomer(tr.dataset.cust));
}
