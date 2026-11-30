// Toasts, the side panel (drawer), popovers and small confirmations.
import { $, $$, backdrop, drawerEl } from './dom.js';
import { t } from './format.js';
import { esc } from './helpers.js';
import { I } from './icons.js';
import { stillHere } from './stay.js';

export function toast(message, type = 'ok') {
  const el = document.createElement('div');
  el.className = 'toast ' + type;
  el.innerHTML = (type === 'error' ? I.alert : type === 'wait' ? I.clock : I.check) + `<span>${esc(t(message))}</span>`;
  $('#toasts').appendChild(el);
  setTimeout(() => el.remove(), type === 'ok' ? 3500 : 6500);
}

const FOCUSABLE = 'a[href], button:not([disabled]), input:not([disabled]):not([type=hidden]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])';

/** Keeps Tab and Shift+Tab inside a modal dialog: past its last control the focus wraps around to the first. */
export function keepFocusIn(container, e) {
  if (e.key !== 'Tab') return;
  const items = [...container.querySelectorAll(FOCUSABLE)].filter((el) => el.getClientRects().length);
  if (!items.length) { e.preventDefault(); return; }
  const first = items[0];
  const last = items[items.length - 1];
  const inside = container.contains(document.activeElement);
  if (e.shiftKey && (!inside || document.activeElement === first)) { e.preventDefault(); last.focus(); }
  else if (!e.shiftKey && (!inside || document.activeElement === last)) { e.preventDefault(); first.focus(); }
}

// While the side panel is open the page behind it is inert: no focus, no clicks, hidden from screen readers
const setBehind = (inert) => { $('#app').inert = inert; };

// Remembers unsaved edits: closing a drawer with a changed form asks before throwing the changes away.

export let lastFocus = null;
export const drawer = {
  dirty: false,
  open(title, html, onMount, opts = {}) {
    if (drawerEl.hidden) lastFocus = document.activeElement;
    drawer.dirty = false;
    $('#drawer-discard').hidden = true;
    $('#drawer-title').textContent = t(title);
    $('#drawer-tools').innerHTML = opts.tools || '';
    const tabsEl = $('#drawer-tabs');
    const body = $('#drawer-body');
    drawerEl.hidden = false;
    backdrop.hidden = false;
    setBehind(true);
    // A tab whose content arrives after another tab or panel was opened is dropped
    const show = async (tab) => {
      const mine = ++drawer.shown;
      $$('button', tabsEl).forEach((b) => {
        b.classList.toggle('on', b.dataset.tab === tab.id);
        b.setAttribute('aria-pressed', String(b.dataset.tab === tab.id));
      });
      body.innerHTML = `<div class="skeleton"></div>`;
      try {
        const content = await tab.render();
        if (mine !== drawer.shown) return;
        body.innerHTML = content; body.scrollTop = 0; tab.mount?.(body);
      } catch (e) { if (mine === drawer.shown) body.innerHTML = `<p class="danger-text">${esc(e.message)}</p>`; }
    };
    if (opts.tabs?.length) {
      tabsEl.hidden = false;
      tabsEl.innerHTML = opts.tabs.map((tb) => `<button type="button" data-tab="${tb.id}">${esc(t(tb.label))}</button>`).join('');
      $$('button', tabsEl).forEach((b) => b.onclick = () => { drawer.guard(() => show(opts.tabs.find((tb) => tb.id === b.dataset.tab))); });
    } else {
      tabsEl.hidden = true;
    }
    if (opts.tabs?.length && !html) {
      show(opts.tabs[0]);
    } else {
      drawer.shown++;
      body.innerHTML = html;
      body.scrollTop = 0;
      if (onMount) onMount(body);
      if (opts.tabs?.length) { $$('button', tabsEl)[0].classList.add('on'); $$('button', tabsEl)[0].setAttribute('aria-pressed', 'true'); }
    }
    opts.onTools?.($('#drawer-tools'));
    const first = body.querySelector('input:not([type=hidden]):not([readonly]):not([type=checkbox]), select, textarea');
    (first || drawerEl.querySelector('[data-close]')).focus();
  },
  /** Runs `next` now, or after the person agrees to discard their edits. Returns false when it had to ask. */
  guard(next) {
    if (!drawer.dirty) { next(); return true; }
    const bar = $('#drawer-discard');
    bar.hidden = false;
    bar.querySelector('[data-discard-yes]').onclick = () => { drawer.dirty = false; bar.hidden = true; next(); };
    bar.querySelector('[data-discard-no]').onclick = () => { bar.hidden = true; };
    bar.querySelector('[data-discard-no]').focus();
    return false;
  },
  close(force) {
    if (force !== true && !drawer.guard(() => drawer.close(true))) return;
    drawer.hide();
    // Back to where the person was; when a save has redrawn the page, to the page itself
    (lastFocus && document.contains(lastFocus) ? lastFocus : $('#view')).focus({ preventScroll: true });
  },
  /** Closes the panel without asking and without moving the focus (a new page or the sign-in page follows). */
  hide() {
    drawer.dirty = false;
    drawerEl.hidden = true;
    backdrop.hidden = true;
    setBehind(false);
  },
  // Counts what the panel has shown, so content that arrives late for an earlier tab or panel is dropped
  shown: 0,
  get open_() { return !drawerEl.hidden; },
};
backdrop.addEventListener('click', () => drawer.close());
drawerEl.querySelector('[data-close]').addEventListener('click', () => drawer.close());
drawerEl.addEventListener('keydown', (e) => keepFocusIn(drawerEl, e));
$('#drawer-body').addEventListener('input', (e) => { if (e.target.closest('form:not([data-clean])')) drawer.dirty = true; });

export function confirmInline(container, message, actionLabel, onConfirm) {
  container.innerHTML = `<div class="confirm"><p>${esc(message)}</p>
    <div class="actions"><button type="button" class="btn btn-sm btn-danger" data-yes>${esc(t(actionLabel))}</button><button type="button" class="btn btn-sm" data-no>${t('Cancel')}</button></div></div>`;
  container.querySelector('[data-no]').onclick = () => { container.innerHTML = ''; };
  container.querySelector('[data-yes]').onclick = async (e) => {
    e.target.disabled = true;
    // The action gets a check that stays true until the person navigates (see stay.js)
    const here = stillHere();
    try { await onConfirm(here); } catch (err) { toast(err.message, 'error'); e.target.disabled = false; }
  };
  container.querySelector('[data-yes]').focus();
}

export let openPop = null;
export function closePop() {
  if (!openPop) return;
  // When the focus was inside the menu, it goes back to the button that opened it
  const hadFocus = openPop.el.contains(document.activeElement);
  openPop.el.remove();
  openPop.btn?.setAttribute('aria-expanded', 'false');
  if (hadFocus) openPop.btn?.focus();
  openPop = null;
}
export function popover(btn, cls, html, mount) {
  const wasMine = openPop?.btn === btn;
  closePop();
  if (wasMine) return;
  const el = document.createElement('div');
  el.className = `pop ${cls}`;
  el.innerHTML = html;
  btn.parentElement.appendChild(el);
  btn.setAttribute('aria-expanded', 'true');
  openPop = { el, btn };
  mount?.(el);
}
document.addEventListener('click', (e) => { if (e.target.closest('[data-print]')) window.print(); });
document.addEventListener('click', (e) => {
  if (openPop && !openPop.el.contains(e.target) && !openPop.btn.contains(e.target)) closePop();
});
export function copyText(text) {
  const failed = () => toast(t('Copy failed. Select the text and copy it.'), 'error');
  if (!navigator.clipboard) { failed(); return; }
  navigator.clipboard.writeText(text).then(() => toast(t('Copied')), failed);
}
