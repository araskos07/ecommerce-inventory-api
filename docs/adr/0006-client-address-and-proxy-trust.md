# 6. Client address and proxy trust

Date: 2026-11-30 · Status: accepted

## Context

The sign-in lock, the request limit, the session list and the sign-in history all key on the client
address. Behind the hosting platform's HTTPS proxy the connection comes from the proxy, and the real
address is in `X-Forwarded-For`. Tomcat's `RemoteIpValve` (`server.forward-headers-strategy=native`)
reads that header, but only from addresses it treats as internal proxies. If the platform's proxy is not
in that list, every visitor shares the proxy's address: one bucket for the request limit and one lock for
every account. If the list is too wide, anyone inside it can name any address and slip past the limits.

## Decision

- The setting is explicit, in `client-address.properties`, loaded by `ClientAddressConfig` so tests run
  with the production value:
  - `FORWARD_HEADERS_STRATEGY` (default `native`; `none` when the application is reached directly),
  - `INTERNAL_PROXIES`, comma-separated CIDR ranges (default: Tomcat's private and loopback networks,
    the same as before this change, which covers platforms like Render whose proxies run on private
    addresses),
  - `SERVER_TOMCAT_REMOTEIP_TRUSTED_PROXIES` for a chain of further trusted proxies, if ever needed.
- At startup one log line states the setting in effect, for example
  `Client address: X-Forwarded-For is trusted only from internal proxies [10.0.0.0/8, ...]; trusted proxies [none]`.

## Checking it on a staging service

Never on the live demo. On a separate staging service of the same platform:

1. Set `LOGGING_LEVEL_ORG_APACHE_CATALINA_VALVES_REMOTEIPVALVE=DEBUG`. Tomcat then logs, per request,
   the connecting address, the raw `X-Forwarded-For` header and the address it settled on (or that it
   skipped the request because the sender is not an internal proxy).
2. Call an API endpoint from a machine whose public address you know, once plainly and once with a
   made-up `X-Forwarded-For: 198.51.100.1` header.
3. Expected: the `depotly.access` line (`ip=...`) shows your real address both times, and the valve log
   shows the platform's proxy as the connecting address. If it shows the proxy's address instead, the
   proxy is not trusted: add its range to `INTERNAL_PROXIES`. If it shows `198.51.100.1`, the platform
   passes the header on unchanged and the client address cannot be trusted at all; then key the limits
   on something else before relying on them.
4. Once the proxy range is known, narrow `INTERNAL_PROXIES` to it on every environment and remove the
   debug logging.

## Consequences

- Behaviour is unchanged by default; narrowing the list is a configuration change, not a code change.
- The startup line makes the setting reviewable from the logs of any environment.
