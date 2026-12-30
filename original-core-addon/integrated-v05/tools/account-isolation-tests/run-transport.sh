#!/usr/bin/env bash
# Local SDK/classpath only. No Gradle, packaging, listeners or network calls.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
src=$here/../../library/src/main/java
pkg=$src/com/omnigate/integrated
deps=${1:?provide directory containing Android platform stubs, core.jar and documented Maven jars}
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cp="$deps/okhttp-4.12.0.jar:$deps/okio-jvm-3.6.0.jar:$deps/kotlin-stdlib-1.9.10.jar:$deps/core.jar:$deps/android.jar"
bash "$here/compile-sdk.sh" "$deps" "$tmp"
# Second pass substitutes test-only Android preferences, clock, Base64 and
# WebSocket factory. Put JVM JSON before the Android SDK stub at runtime.
cp="$tmp/main:$deps/json-20240303.jar:$cp"
javac -proc:none -encoding UTF-8 -cp "$cp" -d "$tmp/tests" "$here"/transport/*.java \
  "$here"/src/{Context,SharedPreferences,Uri,Intent,Log}.java \
  "$pkg"/{AndroidRiskStateStore,GatewayApp,CloudflareRelayClient}.java
java -cp "$tmp/tests:$cp" com.omnigate.integrated.TransportTest
