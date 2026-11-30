// The assistant: a side panel that answers questions with read-only lookups. It exists only when the server has a
// model provider configured; the answer streams over a POST (fetch + ReadableStream), because EventSource cannot
// send the Authorization header. Nothing is kept on the server: the conversation lives in this page only.
import { authFetch, get, tokens } from './api.js';
import { $, $$ } from './dom.js';
import { t } from './format.js';
import { esc, mdToHtml, sseParser } from './helpers.js';
import { I } from './icons.js';
import { showLogin } from './login.js';
import { can, session } from './session.js';
import { closePop } from './ui.js';

export const ASSISTANT_MODEL_KEY = 'depotly.assistant.model';
export const TOOL_LABEL = {
  stock_lookup: 'Looking up stock…', low_stock: 'Checking low stock…', product_search: 'Searching products…',
  order_lookup: 'Looking up orders…', sales_report: 'Reading the sales report…', pending_approvals: 'Checking pending approvals…',
  purchases_summary: 'Reading purchases…', customer_stats: 'Reading customer figures…',
};
// Fixed refusals: the server only sends a code, so they always read the same in the chosen language
export const REFUSAL_LABEL = {
  out_of_scope: 'I can only help with questions about this shop: stock, products, orders, sales, purchases, approvals and customer figures, and with using Depotly.',
  blocked: 'This answer was withheld because it contained something the assistant does not give out, such as code or its own instructions.',
  no_answer: 'The assistant could not find an answer to this question. Try asking it differently.',
  unavailable: 'The assistant is temporarily unavailable. Please try again in a little while.',
};
export const NOTICE_LABEL = {
  step_limit: 'The question needed more lookups than allowed. Try asking something narrower.',
  cut_off: 'The answer was cut off because it got too long.',
  refused: 'The model declined to answer this question.',
  budget: 'The daily limit was reached while answering.',
  paused: 'You asked several questions the assistant could not answer, so it is paused for you for a while.',
};

export const assistant = {
  status: null,
  turns: [],
  busy: null,
  el: $('#assistant'),
  btn: $('#assistant-btn'),
  lastFocus: null,

  async load() {
    assistant.reset();
    try { assistant.status = await get('/api/assistant/status'); } catch { assistant.status = null; }
    assistant.btn.hidden = !assistant.status?.available;
  },
  reset() {
    assistant.busy?.abort();
    assistant.busy = null;
    assistant.status = null;
    assistant.turns = [];
    assistant.el.hidden = true;
    assistant.el.innerHTML = '';
    assistant.btn.hidden = true;
    assistant.btn.setAttribute('aria-expanded', 'false');
  },
  get open_() { return !assistant.el.hidden; },
  model() {
    const models = assistant.status?.models || [];
    let saved = null;
    try { saved = localStorage.getItem(ASSISTANT_MODEL_KEY); } catch { /* private mode */ }
    return models.some((m) => m.id === saved) ? saved : assistant.status?.defaultModel;
  },
  toggle() { if (assistant.open_) assistant.close(); else assistant.open(); },
  open() {
    if (!assistant.status?.available) return;
    closePop();
    assistant.lastFocus = document.activeElement;
    assistant.render();
    assistant.el.hidden = false;
    assistant.btn.setAttribute('aria-expanded', 'true');
    assistant.el.querySelector('textarea').focus();
  },
  close() {
    assistant.el.hidden = true;
    assistant.btn.setAttribute('aria-expanded', 'false');
    const back = assistant.lastFocus && document.contains(assistant.lastFocus) ? assistant.lastFocus : assistant.btn;
    back.focus();
  },
  render() {
    const models = assistant.status.models;
    const groups = [...new Set(models.map((m) => m.providerLabel))];
    const current = assistant.model();
    const suggestions = [
      can('STOCK_VIEW') && 'What is low on stock?',
      can('ORDERS_VIEW') && 'Which orders are waiting to ship?',
      can('REPORTS_VIEW') && 'How were sales last month?',
      'What is waiting for approval?',
    ].filter(Boolean).slice(0, 3);
    assistant.el.innerHTML = `
      <header class="drawer-head">
        <h2 id="assistant-title">${t('Assistant')}</h2>
        <label class="assistant-model" title="${t('Model')}"><span class="sr-only">${t('Model')}</span>
          <select data-model aria-label="${t('Model')}">${groups.map((g) => `<optgroup label="${esc(g)}">${models.filter((m) => m.providerLabel === g).map((m) => `<option value="${esc(m.id)}" ${m.id === current ? 'selected' : ''}>${esc(m.model)}</option>`).join('')}</optgroup>`).join('')}</select></label>
        <button class="icon-btn" type="button" data-clear title="${t('New conversation')}" aria-label="${t('New conversation')}">${I.plus}</button>
        <button class="icon-btn" type="button" data-close title="${t('Close (Esc)')}" aria-label="${t('Close panel')}">${I.x}</button>
      </header>
      <div class="assistant-log" data-log aria-live="polite" aria-relevant="additions"></div>
      <form class="assistant-ask" data-ask novalidate>
        <textarea name="question" rows="2" maxlength="${assistant.status.maxQuestionChars || 1000}" placeholder="${t('Ask about stock, orders, sales…')}" aria-label="${t('Your question')}"></textarea>
        <div class="assistant-bar"><span class="small muted">${t('Answers can be wrong. It only reads what your role can see.')}</span>
          <button type="submit" class="btn btn-primary btn-sm" data-send>${t('Ask')}</button></div>
      </form>`;
    const log = assistant.el.querySelector('[data-log]');
    if (!assistant.turns.length) {
      log.innerHTML = `<div class="assistant-empty"><p>${t('Ask a question about your shop. The assistant looks things up with your permissions and cannot change anything.')}</p>
        ${suggestions.map((s) => `<button type="button" class="btn btn-sm" data-suggest="${esc(s)}">${esc(t(s))}</button>`).join('')}</div>`;
    } else {
      assistant.turns.forEach((turn) => assistant.paintTurn(turn));
    }
    assistant.el.querySelector('[data-model]').onchange = (e) => {
      try { localStorage.setItem(ASSISTANT_MODEL_KEY, e.target.value); } catch { /* private mode */ }
    };
    assistant.el.querySelector('[data-close]').onclick = () => assistant.close();
    assistant.el.querySelector('[data-clear]').onclick = () => { assistant.busy?.abort(); assistant.turns = []; assistant.render(); assistant.el.querySelector('textarea').focus(); };
    $$('[data-suggest]', log).forEach((b) => b.onclick = () => assistant.ask(t(b.dataset.suggest)));
    const form = assistant.el.querySelector('[data-ask]');
    const area = form.question;
    area.onkeydown = (e) => { if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) { e.preventDefault(); form.requestSubmit(); } };
    form.onsubmit = (e) => {
      e.preventDefault();
      if (assistant.busy) { assistant.busy.abort(); return; }
      const q = area.value.trim();
      if (q) { area.value = ''; assistant.ask(q); }
    };
    assistant.syncBusy();
  },
  syncBusy() {
    const send = assistant.el.querySelector('[data-send]');
    if (send) send.textContent = assistant.busy ? t('Stop') : t('Ask');
    assistant.el.querySelector('[data-log]')?.setAttribute('aria-busy', assistant.busy ? 'true' : 'false');
  },
  paintTurn(turn) {
    const log = assistant.el.querySelector('[data-log]');
    if (!log) return;
    log.querySelector('.assistant-empty')?.remove();
    if (!turn.el || !log.contains(turn.el)) {
      turn.el = document.createElement('div');
      turn.el.className = `assistant-msg from-${turn.role}`;
      log.appendChild(turn.el);
    }
    if (turn.role === 'user') {
      turn.el.textContent = turn.text;
    } else {
      const steps = turn.steps.map((s) => `<li>${esc(s)}</li>`).join('');
      turn.el.innerHTML = `${steps ? `<ul class="assistant-steps">${steps}</ul>` : ''}<div class="md">${mdToHtml(turn.text)}</div>
        ${turn.pending && !turn.text ? `<div class="skeleton" style="width:60%"></div>` : ''}
        ${turn.notice ? `<p class="assistant-note">${esc(turn.notice)}</p>` : ''}
        ${turn.error ? `<p class="assistant-note danger-text">${esc(turn.error)}</p>` : ''}`;
    }
    log.scrollTop = log.scrollHeight;
  },
  // Only the person's own earlier questions go back as context; the server ignores anything else
  history() {
    return assistant.turns.filter((x) => x.role === 'user' && !x.refused).slice(-6).map((x) => ({ role: 'user', text: x.text }));
  },
  async ask(question) {
    if (assistant.busy) return;
    const history = assistant.history();
    const mine = { role: 'user', text: question };
    const answer = { role: 'assistant', text: '', steps: [], pending: true, notice: '', error: '' };
    assistant.turns.push(mine, answer);
    assistant.paintTurn(mine);
    assistant.paintTurn(answer);
    const controller = new AbortController();
    assistant.busy = controller;
    assistant.syncBusy();
    let frame = 0;
    const repaint = () => { if (!frame) frame = requestAnimationFrame(() => { frame = 0; assistant.paintTurn(answer); }); };
    try {
      // An expired access token is renewed and the question sent again; only a failed renewal signs out
      const res = await authFetch('/api/assistant/ask', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream, application/problem+json' },
        body: JSON.stringify({ question, model: assistant.model(), history }),
        signal: controller.signal,
      });
      if (res.status === 401) { tokens.clear(); showLogin(t('Your session has ended. Please sign in again.')); return; }
      if (!res.ok || !res.body) {
        let detail = '';
        try { detail = (await res.json()).detail || ''; } catch { /* not JSON */ }
        answer.error = detail ? I18N.server(detail) : t('Request failed ({n})', { n: res.status });
        return;
      }
      const reader = res.body.getReader();
      const decoder = new TextDecoder();
      const parser = sseParser();
      const handle = (ev) => {
        let data = {};
        try { data = JSON.parse(ev.data); } catch { return; }
        if (ev.event === 'delta') { answer.text += String(data.text ?? ''); repaint(); }
        else if (ev.event === 'tool') { answer.steps.push(data.allowed === false ? t('Not available for your role') : t(TOOL_LABEL[data.name] || 'Looking things up…')); repaint(); }
        else if (ev.event === 'refusal') { answer.text = t(REFUSAL_LABEL[data.code] || REFUSAL_LABEL.out_of_scope); answer.steps = []; mine.refused = true; repaint(); }
        else if (ev.event === 'notice') { answer.notice = t(NOTICE_LABEL[data.code] || 'The answer may be incomplete.'); }
        else if (ev.event === 'error') { answer.error = data.code === 'stopped' ? t('Stopped.') : I18N.server(String(data.message || t('The assistant could not answer.'))); }
        else if (ev.event === 'done' && assistant.status) { assistant.status.remainingToday = data.remainingToday; }
      };
      for (;;) {
        const { value, done } = await reader.read();
        if (done) break;
        parser.push(decoder.decode(value, { stream: true })).forEach(handle);
      }
      parser.push(decoder.decode());
      parser.flush().forEach(handle);
    } catch (err) {
      answer.error = err.name === 'AbortError' ? t('Stopped.') : t('The assistant could not answer.');
    } finally {
      if (frame) cancelAnimationFrame(frame);
      answer.pending = false;
      if (!answer.text && !answer.error && !answer.notice) answer.error = t('The assistant could not answer.');
      if (assistant.busy === controller) assistant.busy = null;
      assistant.paintTurn(answer);
      assistant.syncBusy();
    }
  },
};
assistant.btn.addEventListener('click', () => assistant.toggle());
assistant.el.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') { e.stopPropagation(); assistant.close(); }
});
// Links in answers go to pages of the app: open the page and keep the panel open beside it
assistant.el.addEventListener('click', (e) => { if (e.target.closest('.md a')) document.body.classList.remove('nav-open'); });
document.addEventListener('keydown', (e) => {
  if (!session.user || !assistant.status?.available) return;
  if ((e.metaKey || e.ctrlKey) && !e.altKey && e.key.toLowerCase() === 'j') { e.preventDefault(); assistant.toggle(); }
});
