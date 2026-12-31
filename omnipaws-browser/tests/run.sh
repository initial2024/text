#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/classes" "$tmp/data"
src=app/src/main/java/app/omnipaws/browser
javac -proc:none -encoding UTF-8 -d "$tmp/classes" "$src"/{Spaces,WebPolicy,PageGate,SiteRules,LocalTools}.java tests/SourceChecks.java
java -Xmx24m -cp "$tmp/classes" app.omnipaws.browser.SourceChecks "$tmp/data"
