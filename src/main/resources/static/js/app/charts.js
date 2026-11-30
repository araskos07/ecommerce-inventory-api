// Small charts drawn as inline SVG.
import { money, moneyRound, moneyShort, plural, t } from './format.js';
import { esc } from './helpers.js';

export function delta(now, before) {
  const a = Number(now), b = Number(before);
  if (!b) return a ? `<span class="delta up">${t('new')}</span>` : '';
  const pct = Math.round(((a - b) / b) * 100);
  if (pct === 0) return `<span>${t('flat vs. prior 30 d')}</span>`;
  return `<span class="delta ${pct > 0 ? 'up' : 'down'}">${pct > 0 ? '+' : '−'}${Math.abs(pct)}%</span><span>${t('vs. prior 30 d')}</span>`;
}
export function sparkline(values) {
  const w = 70, h = 18, max = Math.max(...values, 1);
  const pts = values.map((v, i) => `${(i / Math.max(values.length - 1, 1)) * w},${h - 2 - (v / max) * (h - 4)}`).join(' ');
  return `<svg class="spark" viewBox="0 0 ${w} ${h}" preserveAspectRatio="none" aria-hidden="true"><polyline points="${pts}"/></svg>`;
}
/**
 * Bars per day or month. Screen readers get the same figures as a table: the drawing is labelled as one image and
 * the values of single bars would otherwise only be reachable by pointing at them.
 */
export function barChart(points, { monthly = false } = {}) {
  const w = 640, h = 190, padL = 58, padB = 20, padT = 16;
  const max = Math.max(...points.map((d) => Number(d.total)), 1);
  const step = max > 4000 ? 2000 : max > 1000 ? 500 : 250;
  const nice = Math.ceil(max / step) * step;
  const bw = (w - padL) / points.length;
  const y = (v) => padT + (h - padT - padB) * (1 - v / nice);
  const grid_ = [0, 0.5, 1].map((f) => `<line class="grid" x1="${padL}" x2="${w}" y1="${y(nice * f)}" y2="${y(nice * f)}"/>
    <text class="axis" x="${padL - 6}" y="${y(nice * f) + 4}" text-anchor="end">${(nice * f >= 10000 ? moneyShort(nice * f) : moneyRound(nice * f))}</text>`).join('');
  const bars = points.map((d, i) => {
    const x = padL + i * bw + bw * 0.18;
    const bh = Math.max(Number(d.total) > 0 ? 1 : 0, (h - padT - padB) * (Number(d.total) / nice));
    const label = monthly ? d.label : new Date(d.date).toLocaleDateString(I18N.locale, { day: 'numeric', month: 'short' });
    const last = i === points.length - 1;
    return `<g><rect class="bar${last ? ' hot' : ''}" x="${x}" y="${h - padB - bh}" width="${bw * 0.64}" height="${bh}"><title>${esc(label)}: ${money(d.total)}${monthly ? '' : `, ${plural(d.orders, 'order')}`}</title></rect>
      <text class="tip" x="${x + bw * 0.32}" y="${h - padB - bh - 5}" text-anchor="middle">${(Number(d.total) >= 10000 ? moneyShort(d.total) : moneyRound(d.total))}</text>
      ${monthly || i % 2 === (points.length - 1) % 2 ? `<text class="axis" x="${x + bw * 0.32}" y="${h - 4}" text-anchor="middle">${!monthly && last ? t('Today') : label}</text>` : ''}</g>`;
  }).join('');
  const title = monthly ? t('Revenue by month') : t('Sales, last 14 days');
  const rows = points.map((d) => `<tr><th scope="row">${esc(monthly ? d.label : new Date(d.date).toLocaleDateString(I18N.locale, { day: 'numeric', month: 'long' }))}</th>
    <td>${money(d.total)}</td>${monthly ? '' : `<td>${plural(d.orders, 'order')}</td>`}</tr>`).join('');
  const table = `<table class="sr-only"><caption>${esc(title)}</caption><thead><tr><th scope="col">${t(monthly ? 'Period' : 'Date')}</th>
    <th scope="col">${t('Revenue')}</th>${monthly ? '' : `<th scope="col">${t('Orders')}</th>`}</tr></thead><tbody>${rows}</tbody></table>`;
  return `<svg class="chart" viewBox="0 0 ${w} ${h}" role="img" aria-label="${esc(title)}">${grid_}${bars}</svg>${table}`;
}
/** Horizontal bars; each one is a list item with its label and value as text, the bar itself is decoration. */
export function hbars(slices, valueFn, labelFn) {
  const max = Math.max(...slices.map(valueFn), 1);
  return `<ul class="hbars">${slices.map((s) => `<li><div class="lbl"><span>${esc(s.label)}</span><span class="strong">${labelFn(s)}</span></div>
    <div class="track" aria-hidden="true"><span style="--w:${(valueFn(s) / max) * 100}%"></span></div></li>`).join('')}</ul>`;
}
