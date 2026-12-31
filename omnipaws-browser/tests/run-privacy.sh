#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/classes" "$tmp/data"
src=app/src/main/java/app/omnipaws/browser
javac -proc:none -encoding UTF-8 -d "$tmp/classes" "$src"/{Spaces,WebPolicy,PageGate,SiteRules,ToolGuard,VaultRecord,EmailNote,PageSelection}.java tests/PrivacyChecks.java tests/NoteChecks.java
java -Xmx24m -cp "$tmp/classes" app.omnipaws.browser.PrivacyChecks "$tmp/data"
java -Xmx24m -cp "$tmp/classes" app.omnipaws.browser.NoteChecks "$tmp/data"
node tests/selection.cjs "$tmp/data/selection.js"
