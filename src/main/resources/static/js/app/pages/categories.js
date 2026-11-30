// Categories: the category tree.
import { api } from '../api.js';
import { $, $$, view } from '../dom.js';
import { plural, t } from '../format.js';
import { field, input, numOrNull, onSubmit, orNull, saved, select, textarea } from '../forms.js';
import { esc } from '../helpers.js';
import { I } from '../icons.js';
import { claimView } from '../router.js';
import { can, lookups } from '../session.js';
import { confirmInline, drawer } from '../ui.js';
import { empty, loading, pageHead } from '../widgets.js';

export async function renderCategories(live = claimView('categories')) {
  // A control of a page that is no longer shown draws nothing
  if (!live()) return;
  const edit = can('CATEGORIES_MANAGE');
  view.innerHTML = pageHead('Categories', '', edit ? `<button class="btn btn-primary" data-new>${I.plus}${t('New category')}</button>` : '', 'Inventory') + `<div id="list">${loading()}</div>`;
  const cats = await lookups.categories();
  if (!live()) return;
  const children = (pid) => cats.filter((c) => (c.parentId ?? null) === pid);
  // A parent shows everything beneath it, so "Electronics" is not reported as empty
  const total = (c) => c.productCount + children(c.id).reduce((sum, ch) => sum + total(ch), 0);
  const node = (c) => `<li><div class="tree-node">
      <div class="grow"><span class="name">${esc(c.name)}</span>${c.description ? ` <span class="small faint">${esc(c.description)}</span>` : ''}</div>
      <span class="pill" title="${children(c.id).length ? esc(t('{n} directly in this category', { n: c.productCount })) : ''}">${plural(total(c), 'product')}</span>
      ${edit ? `<div class="actions"><button class="icon-btn" data-sub="${c.id}" title="${t('Add sub-category')}" aria-label="${esc(t('Add a sub-category to {name}', { name: c.name }))}">${I.sub}</button><button class="icon-btn" data-edit="${c.id}" title="${t('Edit')}" aria-label="${esc(t('Edit {name}', { name: c.name }))}">${I.edit}</button></div>` : ''}
    </div>${children(c.id).length ? `<ul>${children(c.id).map(node).join('')}</ul>` : ''}</li>`;
  const list = $('#list', view);
  list.innerHTML = `<div class="grid-wrap">${cats.length ? `<ul class="tree">${children(null).map(node).join('')}</ul>` : empty('No categories yet')}</div>`;
  view.querySelector('[data-new]')?.addEventListener('click', () => editCategory(null, cats));
  $$('[data-edit]', list).forEach((b) => b.onclick = () => editCategory(Number(b.dataset.edit), cats));
  $$('[data-sub]', list).forEach((b) => b.onclick = () => editCategory(null, cats, Number(b.dataset.sub)));
}

export function editCategory(id, cats, parentId = null) {
  const c = id ? cats.find((x) => x.id === id) : { parentId };
  const blocked = new Set(id ? [id] : []);
  let grew = true;
  while (grew) { grew = false; cats.forEach((x) => { if (blocked.has(x.parentId) && !blocked.has(x.id)) { blocked.add(x.id); grew = true; } }); }
  drawer.open(id ? t('Edit {name}', { name: c.name }) : t('New category'), `
    <form novalidate id="category-form">
      ${field('name', 'Name', input('name', c.name, 'maxlength="100"'))}
      ${field('parentId', 'Parent category', select('parentId', [{ value: '', label: 'None (top level)' }, ...cats.filter((x) => !blocked.has(x.id)).map((x) => ({ value: x.id, label: x.name }))], c.parentId))}
      ${field('description', 'Description', textarea('description', c.description, 'maxlength="500" rows="3"'))}
      <div class="drawer-foot">${id ? `<button type="button" class="btn btn-danger" data-delete>${I.trash}${t('Delete')}</button>` : ''}<span class="spacer"></span><button type="submit" class="btn btn-primary">${id ? t('Save changes') : t('Create category')}</button></div>
      <div data-confirm></div>
    </form>`, (body) => {
    onSubmit(body.querySelector('form'), async (v, here) => {
      const res = await api(id ? 'PUT' : 'POST', id ? `/api/categories/${id}` : '/api/categories', { name: v.name, description: orNull(v.description), parentId: numOrNull(v.parentId) });
      saved(t(id ? '{name} saved' : '{name} created', { name: res.name }), here);
    });
    body.querySelector('[data-delete]')?.addEventListener('click', () => confirmInline(body.querySelector('[data-confirm]'),
      t('Delete {name}? Categories that still hold products or sub-categories cannot be deleted.', { name: c.name }), 'Delete category', async (here) => { await api('DELETE', `/api/categories/${id}`); saved(t('{name} deleted', { name: c.name }), here); }));
  });
}
