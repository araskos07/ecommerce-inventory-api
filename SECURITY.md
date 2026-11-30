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
| Sessions | Every sign-in is a session stored on the server; the token carries its id and is checked on every request, so signing out, "sign out other devices", a password change, a password reset, a deactivation or the owner ending a session take effect immediately |
| Permissions | Four roles with explicit permissions, checked on the server for every endpoint; the role is read from the database, never trusted from the token |
| Approvals | Risky actions need a second person; nobody can approve their own request; optimistic locking stops double decisions |
| Requests | At most 300 API calls per IP address and minute (configurable), counted across instances; request bodies are validated |
| Browser | Content Security Policy without inline scripts, `frame-ancestors 'none'`, HSTS, `nosniff`, strict referrer and permissions policies |
| Uploads | Images only, checked by their file signature, at most 3 MB, stored under generated names |
| Errors | No stack traces or internal messages in responses; unexpected errors carry a reference id that matches the server log |
| Client address | `X-Forwarded-For` is trusted only from the internal proxies in `INTERNAL_PROXIES` (default: private and loopback networks); the setting in effect is logged at startup |
| Records | Every change is in the audit log; every sign-in attempt is kept for 90 days with its IP address and device (failures that name no account for 30); attempts refused during one lock are kept as one row with their number |
| Supply chain | Dependabot keeps dependencies current; CodeQL scans the code on every push |
| Public demo | With `DEMO_MODE=true` the four demo accounts cannot be changed, so the demo stays usable for the next visitor |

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
