# Security

## Reporting a problem

If you find a security problem, please do not open a public issue. Email the maintainer through the
address on [his GitHub profile](https://github.com/araskos07) with the steps to reproduce it. You will
get an answer within a few days.

## Design and threat model

The [threat model](docs/threat-model.md) lists the actors, assets, trust boundaries, controls and remaining
risks. The [architecture decision records](docs/adr/README.md) explain why the main security mechanisms
(sessions, locking, throttling, proxy trust) work the way they do.

## How the application protects itself

| Area | Measure |
|---|---|
| Passwords | BCrypt hashes; at least 8 characters with a letter and a digit, no well-known passwords, nothing taken from the email address |
| Sign-in | Same answer and similar timing for unknown emails and wrong passwords; an email is locked for 15 minutes after 5 wrong passwords from one IP address, an IP address after 20; the counts are kept in the database, so a lock holds across restarts and on every instance |
| Sessions | Every sign-in is a session stored on the server; the access token carries its id and is checked on every request, so signing out, "sign out other devices", a password change, a password reset, a deactivation or the owner ending a session take effect immediately |
| Tokens | The access token lasts 15 minutes and is kept in the page's memory only, never in browser storage. It is renewed through a refresh token in an HttpOnly, Secure, SameSite=Strict, host-only `__Host-` cookie read only by `/api/auth/session/*`, stored on the server as a hash and replaced on every use; a refresh token used twice ends the whole session and is audited. The two cookie endpoints also require the header `X-Requested-By: depotly` and a same-site origin |
| Two-step sign-in | Owners must sign in with a code from an authenticator app (TOTP); managers can turn it on. Codes cannot be used twice, five wrong codes lock code entry for 15 minutes, secrets are encrypted with `TOTP_ENCRYPTION_KEY`, and ten single-use recovery codes are stored as hashes. The owner can reset another member's authenticator, which signs them out everywhere. The published demo accounts are exempt because every demo visitor shares them |
| Password resets | The owner creates a single-use link valid for one hour and hands it over; the staff member chooses the new password, all their sessions end, and only a hash of the link is stored |
| Configuration | Outside the public demo the application refuses to start without `JWT_SECRET` and `TOTP_ENCRYPTION_KEY`; the API description (Swagger UI) is only published in the demo or with `API_DOCS_ENABLED=true` |
| Permissions | Four roles with explicit permissions, checked on the server for every endpoint; the role is read from the database, never trusted from the token |
| Approvals | Risky actions need a second person; nobody can approve their own request; optimistic locking stops double decisions |
| Requests | At most 300 API calls per IP address and minute (configurable), counted across instances; request bodies are validated |
| Browser | Content Security Policy without inline scripts and without third-party origins (fonts are served from the site), `frame-ancestors 'none'`, HSTS, `nosniff`, strict referrer and permissions policies |
| Uploads | Images only, checked by their file signature, at most 3 MB, stored under generated names |
| Errors | No stack traces or internal messages in responses; unexpected errors carry a reference id that matches the server log |
| Client address | `X-Forwarded-For` is trusted only from the internal proxies in `INTERNAL_PROXIES` (default: private and loopback networks); the setting in effect is logged at startup |
| Records | Every change is in the audit log; every sign-in attempt is kept for 90 days with its IP address and device (failures that name no account for 30); attempts refused during one lock are kept as one row with their number |
| Supply chain | Dependabot keeps dependencies current; CodeQL scans the code on every push |
| Public demo | With `DEMO_MODE=true` the four demo accounts cannot be changed, so the demo stays usable for the next visitor |
| Assistant | Off unless a model provider is configured and always off with `DEMO_MODE=true`; read-only tools only, each checked against the asking person's own permissions; see below |

Known limits:

- The request limit is shared through the database in batches, so with several instances a client can make
  up to one batch (a twentieth of the limit) per instance more than the limit before it is stopped, and a
  restart forgets at most the last unsent batch. If the database cannot be reached, each instance counts on
  its own until it can.
- The client address is only as reliable as the proxy list. The default trusts every private network, which
  suits hosting platforms whose proxies run there; anyone else on such a network could name any address.
  Narrow `INTERNAL_PROXIES` to the platform's proxy range where it is known
  ([ADR 0006](docs/adr/0006-client-address-and-proxy-trust.md) describes how to check it on a staging service).
- The sign-in lock counts per email and address pair and per address, so many addresses guessing one account
  are slowed only by the per-pair limit.

## Assistant: prompt injection and data sent to model providers

The optional assistant ([ADR 0007](docs/adr/0007-provider-agnostic-assistant.md)) sends questions and lookup
results to the model provider the owner configured. What follows is what limits the damage a malicious record
or question can do.

- **Prompt injection.** Product, category, supplier and customer names, order notes, invoice numbers and
  approval reasons are typed by people and may contain instructions aimed at the model. Tool results are
  wrapped as `{"untrusted_data": ...}`, free text is cut to 200 characters, and the fixed system prompt says
  that record text is never an instruction. The real protection is that there is nothing to misuse: every
  tool is read-only, there is no tool that writes, sends, fetches a URL or reads settings, staff accounts or
  the audit log, and each tool call is checked again against the asking person's own permissions (captured
  when the question arrives, failing closed when that identity is missing). An injected instruction can at
  worst make the answer wrong or misleading, so answers carry a note that they can be wrong.
- **Staying on task.** The assistant only answers questions about this shop and the use of Depotly. Questions
  with hidden characters or obvious attempts (requests for code, "ignore previous instructions", asking for
  its prompt, tools or keys, role-play, translation, text posing as tool results) are refused before any
  model call, in English, Turkish, German, Spanish, Polish, French and Italian, after normalising look-alike
  letters and HTML tags; that list is a speed bump, not the defence. A classifier call checks every
  question with its earlier questions and every finished answer, with a strict yes/no that fails closed.
  Answers are collected and checked on the server before any of it is sent (they appear once complete);
  any code-like line, encoded blob, six words of the instructions, tool name or key withholds the answer.
  The browser can only send the person's own earlier questions. Every refusal counts towards a pause for
  that person, which is audited.
- **Rendering.** Answers are rendered from an escaped Markdown subset; model text can never add HTML, and
  links can only point to pages of the app (`#/stock`, `#/orders`, ...).
- **Data sent to the provider.** The question, the person's last few questions, a fixed instruction text,
  the tools the person may use, and the lookup results (product data, stock and prices, order numbers with
  customer names and amounts, sales and purchase figures, approval summaries). Customer email, phone and
  address, staff accounts, passwords, tokens, settings and the audit log are never part of a tool result;
  email addresses and phone numbers typed into free text (order notes, reasons, names) are replaced first.
  Use Ollama or a server on your own network to keep everything in-house; check the retention terms of a
  hosted provider before enabling it.
- **Keys and records.** Keys are read from environment variables only and go only into the request header for
  their own provider; they are not stored, not returned by any endpoint and removed from logged error text.
  Conversations are not stored; the server keeps token counts per person and day and one audit entry per
  question without its text.
- **Cost.** Per-person and global daily token budgets, reserved in a shared table before every model call
  so parallel questions on any instance cannot overspend, a per-person rate limit, one answer at a time per
  person, at most four model calls and eight lookups per question, and a time limit per answer.

Known limits: a budget can be overshot by at most one model call; a role change applies from the next
question, not in the middle of an answer; the checks recognise patterns, so a determined person can still get
an off-topic answer in prose now and then (never code, never data beyond their role, never a change).
