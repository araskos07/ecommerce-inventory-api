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

## Verifying the proxy range on a staging service

1. Deploy a separate staging copy on the same hosting platform, with no live traffic or data.
   Set `DEMO_MODE=false`, `CLIENT_ADDRESS_DIAGNOSTICS_ENABLED=true` and
   `FORWARD_HEADERS_STRATEGY=none`. The temporary diagnostic log records `getRemoteAddr()` and the
   raw `X-Forwarded-For` header (with control characters sanitised). With forwarding disabled,
   `getRemoteAddr()` is the connecting peer; with `native` it may already have been rewritten.
   The diagnostic defaults to off and cannot log in `DEMO_MODE`, even if explicitly enabled.
2. Request `/api/health` from two independent networks, for example home broadband and mobile data.
   Record each network's known public address and match each request to its staging log entry.
   Repeat requests to sample different proxy instances. Also repeat with a deliberately supplied
   `X-Forwarded-For: 198.51.100.1` header to inspect how the platform handles client-supplied values.
3. Compare the entries: the connecting peer should belong to the platform's proxy network, while
   the forwarded chain should contain the actual requesting network address. Two observed addresses
   do not establish a CIDR boundary: confirm the smallest supported proxy range with the platform's
   network configuration or operator. Do not infer a broad range from one observed peer.
4. Set `INTERNAL_PROXIES` to that verified observed proxy range, using comma-separated CIDRs, and
   restore `FORWARD_HEADERS_STRATEGY=native`. Repeat requests from both networks, with and without
   the supplied header. The diagnostic should now show each real client address as `getRemoteAddr()`.
   If the injected address wins, stop trusting forwarding until the proxy strips or appends the
   header correctly. If the proxy address remains, review the range and any further trusted hops.
5. Remove the diagnostic configuration (`CLIENT_ADDRESS_DIAGNOSTICS_ENABLED`, or set it to `false`),
   redeploy and verify that diagnostic lines stop. Remove the temporary staging logs and service
   when finished. Keep only the verified trust configuration; never enable diagnostics on the demo.

The safe default for an unverified deployment is `FORWARD_HEADERS_STRATEGY=none`: headers cannot
choose the client address. The repository's compatibility default remains `native` with Tomcat's
private and loopback ranges; this is safe only when peers in those ranges are trusted. Narrow it
after verification. A range that is too narrow makes visitors share a proxy address and therefore
share throttling buckets and sign-in locks. A range that is too broad lets an untrusted peer spoof
addresses and evade those protections. Do not use a catch-all range to make forwarding work.

## Consequences

- Behaviour is unchanged by default; narrowing the list is a configuration change, not a code change.
- The startup line makes the setting reviewable from the logs of any environment.
