// Keyboard shortcuts and their help.
import { assistant } from './assistant.js';
import { $ } from './dom.js';
import { MOD, t } from './format.js';
import { esc } from './helpers.js';
import { FLOOR_NAV } from './nav.js';
import { newOrder } from './pages/orders.js';
import { searchInput } from './search.js';
import { can, session } from './session.js';
import { closePop, drawer, keepFocusIn, openPop } from './ui.js';

export function showHelp() {
  const keys = [['/', 'Search everything'], [`${MOD} K`, 'Search everything'], ['g then d', 'Overview'], ['g then o', 'Orders'], ['g then c', 'Customers'],
    ['g then s', 'Stock'], ['g then u', 'Purchases'], ['g then p', 'Products'], ['g then a', 'Approvals'], ['g then r', 'Reports'],
    ['n', 'New order'], [`${MOD} Enter`, 'Save the open form'], ...(assistant.status?.available ? [[`${MOD} J`, 'Ask the assistant']] : []),
    ['Esc', 'Close panel or menu'], ['?', 'This list']].map(([k, d]) => [k, t(d)]);
  if ($('.help')) return;
  const opener = document.activeElement;
  const el = document.createElement('div');
  el.className = 'help';
  el.innerHTML = `<div role="dialog" aria-modal="true" aria-label="${t('Keyboard shortcuts')}"><div class="pop-head" style="border-radius:6px 6px 0 0">${t('Keyboard shortcuts')}<button type="button" data-x>${t('Close')}</button></div>
    <dl>${keys.map(([k, d]) => `<dt>${k.split(' ').map((p) => (p === 'then' ? ` ${t('then')} ` : `<kbd>${p}</kbd>`)).join('')}</dt><dd>${esc(d)}</dd>`).join('')}</dl></div>`;
  document.body.appendChild(el);
  // A modal dialog: the focus stays on it while it is open and goes back where it was when it closes
  const close = () => {
    el.remove();
    if (opener && document.contains(opener) && opener !== document.body) opener.focus();
  };
  el.onclick = (e) => { if (e.target === el || e.target.dataset.x !== undefined) close(); };
  el.querySelector('[data-x]').focus();
  el.onkeydown = (e) => {
    if (e.key === 'Escape') { e.stopPropagation(); close(); return; }
    keepFocusIn(el, e);
  };
}

// Keyboard shortcuts
export let gPending = false;
document.addEventListener('keydown', (e) => {
  if (!session.user) return;
  const typing = e.target.closest('input, textarea, select, [contenteditable]');
  if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') { e.preventDefault(); searchInput.focus(); return; }
  if (e.key === 'Escape') {
    if (openPop) { closePop(); return; }
    if (drawer.open_ && !$('.help')) { drawer.close(); return; }
  }
  if (typing || e.metaKey || e.ctrlKey || e.altKey) return;
  if (e.key === '/') { e.preventDefault(); searchInput.focus(); return; }
  if (e.key === '?') { showHelp(); return; }
  if (gPending) {
    gPending = false;
    const item = FLOOR_NAV.flatMap((g) => g.items).find((i) => i.key === e.key && (!i.perm || can(i.perm)));
    if (item) location.hash = `#/${item.route}`;
    return;
  }
  if (e.key === 'g') { gPending = true; setTimeout(() => { gPending = false; }, 1200); return; }
  if (e.key === 'n' && can('ORDERS_CREATE') && !drawer.open_) newOrder();
});
