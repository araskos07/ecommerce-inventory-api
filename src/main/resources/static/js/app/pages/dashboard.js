// Overview page.
import { get } from '../api.js';
import { barChart, delta, sparkline } from '../charts.js';
import { $, view } from '../dom.js';
import { dateTime, money, moneyShort, plural, t } from '../format.js';
import { esc } from '../helpers.js';
import { I } from '../icons.js';
import { claimView } from '../router.js';
import { can } from '../session.js';
import { cell, grid, loading, meter, pageHead, statusPill } from '../widgets.js';
import { newOrder, openOrder } from './orders.js';
import { newPurchase } from './purchases.js';
import { adjustStock } from './stock.js';

export async function renderDashboard(live = claimView('dashboard')) {
  // A control of a page that is no longer shown draws nothing
  if (!live()) return;
  view.innerHTML = pageHead('Overview', '') + loading();
  const [d, pending] = await Promise.all([get('/api/dashboard'), get('/api/approvals?status=PENDING')]);
  if (!live()) return;
  const quick = [
    can('ORDERS_CREATE') && `<button class="btn btn-primary" data-act="order">${I.plus}${t('New order')}</button>`,
    can('PURCHASES_CREATE') && `<button class="btn" data-act="purchase">${I.truck}${t('Receive goods')}</button>`,
    can('STOCK_ADJUST') && `<button class="btn" data-act="adjust">${I.stock}${t('Adjust stock')}</button>`,
  ].filter(Boolean).join('');
  const fig = (label, value, foot = '', cls = '') => `<div class="figure ${cls}"><div class="label">${t(label)}</div><div class="value">${value}</div><div class="foot">${t(foot)}</div></div>`;
  const decider = can('APPROVALS_DECIDE');
  const hasRevenue = d.revenueLast30Days != null;
  view.innerHTML = pageHead('Overview', `${new Date().toLocaleDateString(I18N.locale, { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' })}. ${t('Last 30 days unless stated.')}`, quick) +
    (pending.length ? `<div class="notice warn">${I.clock}<span class="grow">${decider ? t('<strong>{n}</strong> waiting for your decision.', { n: plural(pending.length, 'request') }) : t('{n} of yours waiting for a manager.', { n: plural(pending.length, 'request') })}</span><a class="btn btn-sm" href="#/approvals">${decider ? t('Review') : t('See status')}</a></div>` : '') + `
    <section class="figures">
      ${hasRevenue ? fig('Revenue', moneyShort(d.revenueLast30Days), `${sparkline((d.salesLast14Days || []).map((x) => Number(x.total)))}${delta(d.revenueLast30Days, d.revenuePrevious30Days)}`) : ''}
      ${fig('Orders', d.ordersLast30Days, delta(d.ordersLast30Days, d.ordersPrevious30Days))}
      ${hasRevenue ? fig('Average order', d.ordersLast30Days ? money(Number(d.revenueLast30Days) / d.ordersLast30Days) : '—', 'Revenue ÷ orders') : ''}
      ${d.inventoryValue != null ? fig('Stock value', moneyShort(d.inventoryValue), 'At selling price') : ''}
      ${fig('Below reorder level', d.lowStockCount, d.lowStockCount ? (can('STOCK_VIEW') ? `<a href="#/stock">${t('Open stock')}</a>` : '') : t('All healthy'), d.lowStockCount ? 'alert' : '')}
      ${fig('Customers', d.customerCount, t('{n} orders all time', { n: d.orderCount }))}
    </section>
    <div class="cols">
      <div class="stack">
        ${d.salesLast14Days != null ? `<section class="panel"><div class="panel-head"><h2>${t('Sales, last 14 days')}</h2>${can('REPORTS_VIEW') ? `<a href="#/reports">${t('Reports')}</a>` : ''}</div><div class="panel-body">${barChart(d.salesLast14Days)}</div></section>` : ''}
        ${can('ORDERS_VIEW') ? `<section class="panel"><div class="panel-head"><h2>${t('Latest orders')}</h2><a href="#/orders">${t('All orders')}</a></div><div id="dash-orders"></div></section>` : ''}
      </div>
      <div class="stack">
        <section class="panel"><div class="panel-head"><h2>${t('Below reorder level')}</h2>${can('PURCHASES_CREATE') && d.lowStockProducts.length ? `<button class="btn btn-sm" data-act="reorder">${t('Reorder all')}</button>` : ''}</div>
          <div class="panel-body" style="padding-top:4px">${d.lowStockProducts.length ? `<table><tbody>${d.lowStockProducts.map((s) => `<tr><td style="padding-left:0">${cell(esc(s.productName), `${esc(s.sku)}, ${t('reorder at {n}', { n: s.lowStockThreshold })}`)}</td><td style="width:150px;padding-right:0">${meter(s.quantity, s.lowStockThreshold)}</td></tr>`).join('')}</tbody></table>`
            : `<p class="muted" style="margin:6px 0 0">${t('Every product is above its reorder level.')}</p>`}</div></section>
        ${d.topProducts != null ? `<section class="panel"><div class="panel-head"><h2>${t('Best sellers')}</h2></div>
          <div class="panel-body" style="padding-top:4px">${d.topProducts.length ? `<table><tbody>${d.topProducts.map((tp, i) => `<tr><td style="padding-left:0;width:18px" class="faint">${i + 1}</td><td>${cell(esc(tp.name), t('{n} sold', { n: tp.quantity }))}</td><td class="num strong" style="padding-right:0">${tp.revenue != null ? money(tp.revenue) : ''}</td></tr>`).join('')}</tbody></table>`
            : `<p class="muted" style="margin:6px 0 0">${t('No sales in the last 30 days.')}</p>`}</div></section>` : ''}
      </div>
    </div>`;
  const act = (n, fn) => view.querySelector(`[data-act=${n}]`)?.addEventListener('click', fn);
  act('order', () => newOrder());
  act('purchase', () => newPurchase());
  act('adjust', () => adjustStock());
  act('reorder', () => newPurchase(reorderLines(d.lowStockProducts)));
  const dashOrders = $('#dash-orders', view);
  if (dashOrders) {
    grid(dashOrders, {
      rows: d.recentOrders, key: (o) => o.id, pageSize: 8, onRow: (o) => openOrder(o.id),
      columns: [
        { key: 'orderNumber', label: 'Order', render: (o) => `<span class="strong">${esc(o.orderNumber)}</span>` },
        { key: 'customerName', label: 'Customer', render: (o) => esc(o.customerName) },
        { key: 'createdAt', label: 'Placed', render: (o) => `<span class="muted">${dateTime(o.createdAt)}</span>` },
        { key: 'status', label: 'Status', render: (o) => statusPill(o.status) },
        ...(hasRevenue ? [{ key: 'totalAmount', label: 'Total', cls: 'num', render: (o) => `<span class="strong">${money(o.totalAmount)}</span>` }] : []),
      ],
    });
    dashOrders.querySelector('.grid-wrap').style.border = '0';
  }
}

/** Suggested reorder: enough to reach three times the reorder level. */
export const reorderLines = (stocks) => stocks.map((s) => ({ productId: s.productId, quantity: Math.max(1, s.lowStockThreshold * 3 - s.quantity) }));
