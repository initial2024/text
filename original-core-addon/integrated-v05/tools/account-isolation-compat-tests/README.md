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
