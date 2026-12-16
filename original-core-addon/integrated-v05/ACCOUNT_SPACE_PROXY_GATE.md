# Account-space app-only proxy: offline draft

**Not a usable proxy or an APK.** No changes to browser navigation, preferences,
permissions, signers, Android VPN, FoxyProxy settings, or the API sidecar. There
is no bundled endpoint, proxy secret, import, network listener or telemetry.
The default gate denies opted-in routing unless a verified native adapter
supplies a live, authenticated session binding.

## Current limit on the v1.3.32 base

The account popups and floating view reuse one GeckoRuntime. Their separate
GeckoView string context IDs isolate storage, not a network route. Mozilla's
WebExtensions cookie-store calculation uses privateBrowsingId and userContextId,
not GeckoView's space ID. The existing tab-activation notification reports focus,
not trustworthy request ownership. Even official proxy.onRequest tabId can be -1.
Do not select policy by cookie store, domain, current tab, injected site data,
or timing. Do not substitute FoxyProxy's current global setting for this feature.

## First usable milestone, after Android verification

1. A user who already has an authenticated local HTTP CONNECT or SOCKS5 bridge
   can opt into OmniPaws browsing only. The bridge runs without VpnService and
   external lifecycle remains under its user's control. Loopback is not app-private:
   require authenticated ownership and protect endpoint identity against replacement.
   The draft validator accepts only literal 127.0.0.1 / ::1 and rejects known local
   gateway ports. Do not add a built-in endpoint or offer arbitrary network access.
2. A separate prospective user choice per account space must be bound by the host
   to the native GeckoSession object and a verified, fresh request attribution
   before the first network navigation. Null, stale and conflicting associations
   block. Apply only after proving that every enabled traffic path can be safely
   handled; keep unsupported features disabled. No silently direct fallback,
   no prefetch before the ready gate, and no automatic foreign VPN changes.
3. Rule revocation, lost connection, authentication failure, or explicit exit
   must stop app-owned web sessions and any connector lifetime that this feature
   owns. Never stop an external bridge, Sidecar, or the phone's VPN. Close old
   sessions before creating new ones. Backgrounding and activity recreation
   alone are not an explicit exit. Nothing autostarts on boot.
4. Store the user's consent and profile choice locally once the runtime is proven,
   without putting secrets into identifiers, logs, diagnostics or URLs. Protect
   optional native credentials with a device Keystore key and exclude the encrypted
   records from backup. Do not read passwords or subscriptions from other apps,
   accept arbitrary core configuration, run a second VpnService, launch a
   persistent service, or change network binding / DNS to bypass the existing VPN.
   This draft writes no secrets or preferences.
5. A UUID-bearing WebSocket+TLS node is not itself an HTTP/SOCKS endpoint.
   An optional app-owned standard protocol client is a separate proposal:
   no binary added here. Evaluate exact protocol, upstream libXray license/API,
   reproducible build, ABI/16 KiB alignment, app size, TLS hostname validation,
   and real shutdown (including outstanding sockets) before adoption.

## Acceptance

- Offline tests cover default refusal, explicit non-managed mode, loopback
  restrictions, correct binding, unknown and cross-space requests, detach,
  delayed callbacks, contradictory proof, and closing owned sessions only.
- A later Android verification must use only synthetic accounts and a controlled
  target. Observe the very first request, same target opened in two different
  spaces, rapid switching, floating/main handoff, guest behavior, redirects and
  subresources, allowed downloads, background requests, DNS, and drop/reconnect.
  Do not send any browsing destinations or user identifiers to reporting. If a
  test cannot prove that selected traffic cannot escape its route, keep the
  feature unavailable instead of applying an app-wide proxy.
- Verify another installed Android VPN can stay active without changed scope,
  forwarding rules or permissions. Existing settings and identity are preserved.
- The offline workflow does not build, sign, upload, or publish an APK and never
  exercises live proxies. Passing it is not Android runtime acceptance.
