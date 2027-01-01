#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
src=app/src/main/java/app/omnipaws/browser
javac -proc:none -encoding UTF-8 -d "$tmp" "$src/MiniBounds.java" tests/MiniChecks.java
java -Xmx24m -cp "$tmp" app.omnipaws.browser.MiniChecks
