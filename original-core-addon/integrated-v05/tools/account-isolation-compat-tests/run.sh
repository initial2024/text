#!/usr/bin/env bash
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
base=$(cd "$here/../.." && pwd)
p="$base/library/src/main/java/com/omnigate/integrated"
f="$base/tools/account-isolation-tests/src"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
if command -v javac >/dev/null 2>&1; then
  compiler=(javac)
else
  compiler=(java -Xmx512m -XX:ActiveProcessorCount=2 -m jdk.compiler/com.sun.tools.javac.Main)
fi
"${compiler[@]}" -proc:none -encoding UTF-8 -d "$out" \
 "$p"/{AccountBrowserStore,AccountBrowserSlots,AccountClockFormat,VoluntaryAccountBudget,SlidingHourAcknowledgements,MainAccountRequestGuard,MainAccountTargetStore,MainAccountRoutePolicy,NativeGeckoContextInspector,ProviderRiskScopes,OverlayAttachmentDraft,OverlayTextClient,OverlayDocumentPickerActivity}.java \
 "$f"/{Activity,Service,Context,Cursor,SharedPreferences,Intent,Uri,Bundle,Looper,Handler,GeckoSession,GeckoResult,Log}.java \
 "$here/src"/{HostFakes,ScopeCompatTest,DraftLifetimeTest,OpenableColumns,R,PickerLifetimeTest}.java "$here/src/org/json/"*.java
java -cp "$out" com.omnigate.integrated.ScopeCompatTest
java -cp "$out" com.omnigate.integrated.DraftLifetimeTest
java -Xmx192m -cp "$out" com.omnigate.integrated.PickerLifetimeTest
