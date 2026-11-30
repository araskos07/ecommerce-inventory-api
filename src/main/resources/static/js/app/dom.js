// The fixed elements of index.html that most of the app works with.
export const $ = (sel, root = document) => root.querySelector(sel);
export const $$ = (sel, root = document) => [...root.querySelectorAll(sel)];
export const view = $('#view');
export const drawerEl = $('#drawer');
export const backdrop = $('#backdrop');
