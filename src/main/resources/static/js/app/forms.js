// Form fields, submitting with server validation errors next to the fields.
import { ApiError } from './api.js';
import { $$, drawerEl } from './dom.js';
import { t } from './format.js';
import { esc } from './helpers.js';
import { route } from './router.js';
import { stillHere } from './stay.js';
import { drawer, toast } from './ui.js';

export const field = (name, label, control, hint = '') => `
  <div class="field" data-field="${name}"><label for="f-${name}">${esc(t(label))}</label>${control}${hint ? `<span class="hint">${t(hint)}</span>` : ''}</div>`;
export const input = (name, value = '', attrs = '') => `<input id="f-${name}" name="${name}" value="${esc(value)}" ${attrs}>`;
export const textarea = (name, value = '', attrs = '') => `<textarea id="f-${name}" name="${name}" ${attrs}>${esc(value)}</textarea>`;
export const select = (name, options, selected, attrs = '') => `<select id="f-${name}" name="${name}" ${attrs}>
    ${options.map((o) => `<option value="${esc(o.value)}" ${String(o.value) === String(selected ?? '') ? 'selected' : ''}>${esc(o.raw ? o.label : t(o.label))}</option>`).join('')}</select>`;

export function formValues(form) {
  const out = {};
  new FormData(form).forEach((v, k) => { out[k] = typeof v === 'string' ? v.trim() : v; });
  return out;
}
export const orNull = (v) => (v === '' || v === undefined ? null : v);
export const numOrNull = (v) => (v === '' || v === undefined || v === null ? null : Number(v));

export function clearErrors(form) {
  $$('.field .error', form).forEach((e) => e.remove());
  $$('[aria-invalid]', form).forEach((e) => e.removeAttribute('aria-invalid'));
}
export function showErrors(form, err) {
  clearErrors(form);
  let placed = false;
  Object.entries(err.fields || {}).forEach(([name, msg]) => {
    const wrap = form.querySelector(`[data-field="${name}"]`);
    if (!wrap) return;
    placed = true;
    wrap.querySelector('input, select, textarea')?.setAttribute('aria-invalid', 'true');
    wrap.insertAdjacentHTML('beforeend', `<span class="error">${esc(msg)}</span>`);
  });
  if (!placed || err.status !== 400) toast(err.message, 'error');
}

/**
 * Submits with the button disabled; server validation errors appear next to the fields. Ctrl/⌘+Enter submits too.
 * The handler gets the values and a check that stays true until the person navigates (see stay.js).
 */
export function onSubmit(form, handler) {
  form.addEventListener('keydown', (e) => { if (e.key === 'Enter' && (e.metaKey || e.ctrlKey)) { e.preventDefault(); form.requestSubmit(); } });
  form.addEventListener('submit', async (e) => {
    e.preventDefault();
    const btn = form.querySelector('button[type="submit"]') || drawerEl.querySelector(`button[form="${form.id}"]`);
    if (btn) btn.disabled = true;
    const here = stillHere();
    try {
      clearErrors(form);
      await handler(formValues(form), here);
    } catch (err) {
      if (err instanceof ApiError) { if (!err.silent) showErrors(form, err); }
      else { console.error(err); toast(t('Something went wrong. Check the server log.'), 'error'); }
    } finally {
      if (btn) btn.disabled = false;
    }
  });
}
/**
 * After a successful save: forget the edits, close the panel and draw the page again. `here` is the check taken when
 * the save was sent; once the person has moved on, only the message is shown and their new page is left alone.
 */
export function saved(msg, here) {
  const stay = here();
  if (stay) drawer.close(true);
  if (msg) toast(msg);
  if (stay) route();
}
