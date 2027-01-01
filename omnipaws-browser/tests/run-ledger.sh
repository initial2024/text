#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
src=app/src/main/java/app/omnipaws/browser
javac -proc:none -encoding UTF-8 -d "$tmp/classes" "$src"/{Spaces,PlatformGroup,LocalTools,Ledger}.java tests/LedgerChecks.java
java -Xmx32m -cp "$tmp/classes" app.omnipaws.browser.LedgerChecks "$tmp"
