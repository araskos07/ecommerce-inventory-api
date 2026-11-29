# Security

## Reporting a problem

If you find a security problem, please do not open a public issue. Email the maintainer through the
address on [his GitHub profile](https://github.com/araskos07) with the steps to reproduce it. You will
get an answer within a few days.

## How the application protects itself

| Area | Measure |
|---|---|
| Passwords | BCrypt hashes; at least 8 characters with a letter and a digit, no well-known passwords, nothing taken from the email address |
| Sign-in | Same answer and similar timing for unknown emails and wrong passwords; an email is locked for 15 minutes after 5 wrong passwords, an IP address after 20 |
| Sessions | Every sign-in is a session stored on the server; the token carries its id and is checked on every request, so signing out, "sign out other devices", a password change, a password reset, a deactivation or the owner ending a session take effect immediately |
| Permissions | Four roles with explicit permissions, checked on the server for every endpoint; the role is read from the database, never trusted from the token |
| Approvals | Risky actions need a second person; nobody can approve their own request; optimistic locking stops double decisions |
| Requests | At most 300 API calls per IP address and minute (configurable); request bodies are validated |
| Browser | Content Security Policy without inline scripts, `frame-ancestors 'none'`, HSTS, `nosniff`, strict referrer and permissions policies |
| Uploads | Images only, checked by their file signature, at most 3 MB, stored under generated names |
| Errors | No stack traces or internal messages in responses; unexpected errors carry a reference id that matches the server log |
| Records | Every change is in the audit log; every sign-in attempt is kept for 90 days with its IP address and device |
| Supply chain | Dependabot keeps dependencies current; CodeQL scans the code on every push |
| Public demo | With `DEMO_MODE=true` the four demo accounts cannot be changed, so the demo stays usable for the next visitor |

Known limits: the sign-in lock and the rate limit are kept in memory, so they apply per instance; a
setup with several instances would keep them in Redis.
