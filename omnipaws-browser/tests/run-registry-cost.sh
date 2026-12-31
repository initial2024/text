#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/classes" "$tmp/data"
src=app/src/main/java/app/omnipaws/browser
javac -proc:none -encoding UTF-8 -d "$tmp/classes" "$src"/{Spaces,WebPolicy}.java tests/RegistryCostChecks.java
java -Xmx64m -cp "$tmp/classes" app.omnipaws.browser.RegistryCostChecks "$tmp/data"
