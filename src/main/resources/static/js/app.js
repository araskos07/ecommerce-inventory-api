// Depotly back office: a dependency-free single page app on top of the REST API.
// What each person sees is driven by the permissions the server returns at sign-in. This entry module starts it.
import { renewSession } from './app/api.js';
import { enterApp, resetToken, showLogin, showReset } from './app/login.js';
import { refreshCounts } from './app/nav.js';
import { route } from './app/router.js';
import { session } from './app/session.js';
import { drawer } from './app/ui.js';
// Parts that work through their own listeners
import './app/assistant.js';
import './app/search.js';
import './app/shell.js';
import './app/shortcuts.js';

window.addEventListener('hashchange', () => {
  if (session.user) route();
  else if (resetToken()) showReset(resetToken());
});
window.addEventListener('beforeunload', (e) => { if (drawer.dirty) { e.preventDefault(); e.returnValue = ''; } });
setInterval(() => { if (session.user && document.visibilityState === 'visible') refreshCounts(); }, 30000);

(async () => {
  // Earlier versions kept the token in localStorage; remove any that is left there
  try { localStorage.removeItem('depotly.token'); } catch { /* private mode */ }
  if (resetToken()) { showReset(resetToken()); return; }
  // A reload starts without a token: the refresh cookie, if there is a session, gives a new one
  const auth = await renewSession().catch(() => null);
  if (auth) enterApp(auth); else showLogin();
})();
