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
mapfile -t files < <(find "$src" -name '*.java' |sort)
# Compile against the Android Java API surface. Build a temporary java.base
# module from the SDK's own stubs so JDK 21 APIs cannot leak into this pass.
python3 - "$deps" "$tmp" <<'MODULE'
from pathlib import Path
import subprocess
import sys
import zipfile
deps, dest = map(Path, sys.argv[1:])
dest = dest / "stubs"
dest.mkdir()
core = deps / "core-for-system-modules.jar"
jar = dest / "java.base.jar"
jar.write_bytes(core.read_bytes())
with zipfile.ZipFile(jar) as source:
    packages = sorted({name.rsplit("/", 1)[0].replace("/", ".")
                       for name in source.namelist()
                       if "/" in name and name.endswith(".class") and not name.startswith("META-INF/")})
module = dest / "module-info.java"
module.write_text("module java.base {\n" + "".join(f"exports {p};\n" for p in packages) + "}\n")
subprocess.run(["javac", "-proc:none", "--system", "none", "-source", "17", "-target", "17",
                "--patch-module", f"java.base={jar}", "-d", str(dest), str(module)], check=True)
with zipfile.ZipFile(jar, "a") as target:
    target.write(dest / "module-info.class", "module-info.class")
MODULE
javac -proc:none -source 17 -target 17 --system none --module-path "$tmp/stubs/java.base.jar" \
  --add-modules java.base -XDstringConcat=inline -encoding UTF-8 -cp "$cp" -d "$tmp/main" "${files[@]}"
echo "ANDROID SDK JAVA COMPILE PASS files=${#files[@]} classes=$(find "$tmp/main" -name '*.class' |wc -l)"
# Second pass substitutes test-only Android preferences, clock, Base64 and
# WebSocket factory. Put JVM JSON before the Android SDK stub at runtime.
cp="$tmp/main:$deps/json-20240303.jar:$cp"
javac -proc:none -encoding UTF-8 -cp "$cp" -d "$tmp/tests" "$here"/transport/*.java \
  "$here"/src/{Context,SharedPreferences,Uri,Intent,Log}.java \
  "$pkg"/{AndroidRiskStateStore,GatewayApp,CloudflareRelayClient}.java
java -cp "$tmp/tests:$cp" com.omnigate.integrated.TransportTest
