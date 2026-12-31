# Legacy-host compatibility session isolation regression

Run from a checkout with JDK 17 or newer:
```sh
bash original-core-addon/integrated-v05/tools/account-isolation-compat-tests/run.sh
```

The test compiles the actual scoped account, attachment and text handling code
against the repository's existing synthetic Android/Gecko objects, plus a
minimal synthetic host, JSON boundary and HTTP connection object. It makes no
real network request, starts no socket, and accesses no real account. Test
provider/port values are synthetic. No APK, device or signing data is needed.

Coverage: stale-editor startup and request prevention, handoff during startup,
current-scope success and HTTP receipt, failure invalidation and recovery,
owner-bound attachment selection and publication, stale attachment references,
post-switch metadata and content masking, late result rejection and clear.
Expected result: `SYNTHETIC_COMPAT_SCOPE pass=24 fail=0`.

The pre-fix source had 20/24 passes; the fix passed 24/24. This is a source-level
synthetic regression, not a full native-host build, Android runtime, account
login continuity, or device/security acceptance. Keep the existing ABI
ownership guards and complete the host/dependency/manifest/runtime release
gates before packaging the integrated app. The translation feature is unchanged;
this is the legacy-host compatibility profile, not the browser-only profile.

## Draft and picker lifetimes

The same command runs two more suites in separate JVMs. They exercise
production draft accessors, submission snapshots, text receipts and
`OverlayDocumentPickerActivity.onCreate` / `onActivityResult` / `onDestroy`.
The resolver returns in-memory streams. A latch pauses a read until the
test has cleared the picker or switched the synthetic host.

| Suite | With da0c58d production sources | With the lifetime fixes |
| --- | --- | --- |
| SYNTHETIC_COMPAT_SCOPE | 24/24 | 24/24 |
| SYNTHETIC_DRAFT_LIFETIME | 11/26 | 26/26 |
| SYNTHETIC_PICKER_LIFETIME | 8/15 | 15/15 |

The 26 checks include a single assertion over 32 delayed editor callbacks.
They also cover a retained binding, revocation with an unchanged driver,
a failed snapshot preserving the prior result, replacement, cancellation
and a newer plain text answer surviving attachment cleanup. The picker
suite checks late metadata and stream callbacks, duplicate results, failed
replacement, exact 8 MiB acceptance and rejection one byte over the limit.

A provider call already in progress can block until the provider returns.
The reader checks the picker token and target revision after each read.
It also checks the native owner at phase boundaries, on the first chunk,
after another MiB or 500 ms on a subsequent chunk, and before accepting
the bytes. These intervals limit calls to the native owner check, which
can wait on the UI and probe a local listener. There is no guarantee of
instant cancellation during a blocked call. A real provider, Android UI
ordering and native service lifetime still need independent device tests.

The tests do not exercise the separate webpage picker, browser-only
profile, native gateway services, translation model or signing. Run the
repository Q suite and the browser-only verification separately.
