// Text, numbers and dates in the chosen language.
import { modKey } from './helpers.js';

// ---------- Formatting ----------

export const { t } = window.I18N;
export const MOD = modKey(navigator.userAgentData?.platform || navigator.platform);
// Formatters follow the chosen language (dates, decimal separators); prices stay in euro
export const fmt = {};
export function buildFormats() {
  const loc = I18N.locale;
  fmt.money = new Intl.NumberFormat(loc, { style: 'currency', currency: 'EUR' });
  fmt.compact = new Intl.NumberFormat(loc, { style: 'currency', currency: 'EUR', notation: 'compact', maximumFractionDigits: 1 });
  fmt.round = new Intl.NumberFormat(loc, { style: 'currency', currency: 'EUR', maximumFractionDigits: 0 });
  fmt.date = new Intl.DateTimeFormat(loc, { day: '2-digit', month: 'short', year: 'numeric' });
  fmt.dateTime = new Intl.DateTimeFormat(loc, { day: '2-digit', month: 'short', hour: '2-digit', minute: '2-digit' });
}
buildFormats();
export const money = (v) => fmt.money.format(Number(v ?? 0));
// Large amounts in short form (€37.7k, 37,7 tys. €, 37,7 B €…), written the way the chosen language writes them
export const moneyShort = (v) => {
  const n = Number(v ?? 0);
  return n >= 10000 ? fmt.compact.format(n) : money(n);
};
export const moneyRound = (v) => fmt.round.format(Number(v ?? 0));
export const date = (v) => (v ? fmt.date.format(new Date(v)) : '—');
export const dateTime = (v) => (v ? fmt.dateTime.format(new Date(v)) : '—');
export const ago = (v) => {
  if (!v) return t('never');
  const mins = Math.round((Date.now() - new Date(v).getTime()) / 60000);
  if (mins < 1) return t('just now');
  if (mins < 60) return t('{n} min ago', { n: mins });
  const h = Math.round(mins / 60);
  if (h < 24) return t('{n} h ago', { n: h });
  const d = Math.round(h / 24);
  return d < 30 ? t('{n} d ago', { n: d }) : date(v);
};
export const today = () => new Date().toISOString().slice(0, 10);
export const plural = (n, noun) => I18N.n(n, noun);
