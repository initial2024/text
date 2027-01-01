# Resource efficiency (independent WebView acceptance source)

No cleanup, migration, new permission, networking feature, automatic retry, or renderer shutdown is added. The eight declared space processes are capacity slots, not a measured count of resident processes. The lobby disables WebView; a space constructs it on entry. Existing lifecycle boundaries already pause the page, demote hidden renderer priority, stop callbacks/tools, and remove/destroy the closing view. Force-killing a process or clearing WebView site data to save RAM/storage would change user-facing behavior, so neither is done.

## Runtime allocation
Each ownership check still takes the registry file lock, checks the current live file, and reads its bytes. A single no-follow attribute read checks type/length; absence is allowed only for genuinely uninitialised storage. Exact equality to the last validated image lets an unchanged real file reuse only its immutable active lease instead of reparsing every account for every chunk or resource callback. The requester is still compared with the active lease (slot, immutable ID and ticket). Missing/invalid live files cannot authorize a request. Writers never receive cached mutable state. The per-registry retained cost is at most one 4 KiB image plus one immutable lease; this is a trade-off for lower repeated allocation, not a promise of smaller whole-process PSS.

Known-size transfers now allocate at most the required scratch, at least 1 byte for an EOF check and at most 32 KiB. Unknown lengths still use 32 KiB. Every before/after read ownership check, declared length test and 32 MiB ceiling is retained.

## Incomplete vs saved downloads
Only an explicit new private save resolves the app-private cache directory. New uncommitted bytes are staged in a random private cache file. Normal completion validates ownership, cancellation, stage existence and copied byte count; one same-volume atomic move publishes to the **same** permanent per-space directory as before. No copy fallback or silent restart. Eviction, missing cache, revocation, or cross-volume atomic move failure do not publish an incomplete file. Normal failure removes only that operation's own stage. An interrupted process may leave a private cache file: Android **can** reclaim it under storage pressure; there is no guarantee of immediate deletion. Existing partials, downloads, settings, models, browser caches and logins are not swept or modified. Direct export to the user's chosen system document does not add a private duplicate.

Android reference: https://developer.android.com/training/data-storage/app-specific#internal-create-cache

## Verification and limits
Run `bash tests/run-registry-cost.sh` and `bash tests/run-resource-cost.sh` with a JDK supporting thread allocation counters. For cross-volume coverage in an isolated Linux lab, set `OMNI_TEST_OTHER_VOLUME` to a writable disposable directory on a different filesystem. The test creates and removes its own uniquely named directory only. To compare to the unmodified baseline, run the **new test script** with the baseline's omnipaws-browser directory and `--baseline`. A child synthetic JVM halts mid-save; no Android process, account, or real user file participates.

Thread allocation is **cumulative**, not peak memory, RSS, or a phone measurement. The on-disk staging fixture reports both permanent and potentially reclaimable bytes; it does not count cache as already freed. Cached pages, renderer PSS, WebView implementation and installation size depend on the phone. Compare old/new on the same device with the same WebView build, same synthetic pages, and same number of spaces; separate lobby, active space and background use. Use system App Info/Storage before and after a known-size synthetic download, without pressing Clear Data/Cache. APK download bytes, installed app bytes and runtime memory are distinct. With Android StorageStats use appBytes + dataBytes; cacheBytes is part of dataBytes. Do not count app-shared System WebView package size against each account.

### Optional phone-side one-shot measurement

In a foreground account space, open Tools → 本机资源占用. The final item is native and user-initiated. It reads the present app-space process's `Debug.MemoryInfo.getTotalPss()` and `StorageStatsManager.queryStatsForUid` for `Process.myUid()` on the volume hosting the app data. The former is a limited process PSS estimate (not renderer/graphics-inclusive whole-app RAM), the latter a current Android user/app UID volume aggregate (may include app external directories on the same volume, excludes other volumes). Cache is a subset of data; app + data is the total. Values use binary units MiB and GiB, unavailable readings are labeled unknown, and results are neither saved nor uploaded. No permission is added. Reading is on a single on-demand thread per process, with no periodic refresh. A dismissed, replaced or backgrounded panel never displays a stale callback. The caller process itself uses a little measurement/UI memory: compare like-for-like on the same handset, system WebView, synthetic test sequence and visible panel, allowing time after opening or completing an action.

Official API references:
- https://developer.android.com/reference/android/os/Debug#getMemoryInfo(android.os.Debug.MemoryInfo)
- https://developer.android.com/reference/android/app/usage/StorageStatsManager#queryStatsForUid(java.util.UUID,int)
- https://developer.android.com/reference/android/app/usage/StorageStats
- https://developer.android.com/reference/android/os/storage/StorageManager#getUuidForPath(java.io.File)

Source tripwires and formatter tests run locally; device service behavior and actual RAM/storage measurements remain untested until a user performs the same steps on their own Android phone. No device data is required to complete source testing.

The desktop worker shim checks actual one-shot Java worker scheduling, overlap rejection and guarded callback delivery using fake Android service and UI objects, not system Binder or Activity lifecycle instrumentation. The source guard separately checks the real foreground, lease and dialog conditions. Neither substitutes for handset lifecycle tests.
