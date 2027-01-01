#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/classes" "$tmp/data"
src=app/src/main/java/app/omnipaws/browser
javac -proc:none -encoding UTF-8 -d "$tmp/classes" "$src"/{Spaces,WebPolicy,PageGate,SiteRules,LocalTools,WebTranslationDispatch,AddressBarState,ExportOutcome,PlatformGroup,ReturnCardPolicy}.java tests/SourceChecks.java tests/WebTranslationChecks.java tests/BrowserFlowChecks.java tests/PlatformGroupingChecks.java tests/DefaultNameChecks.java tests/ReturnCardChecks.java
java -Xmx24m -cp "$tmp/classes" app.omnipaws.browser.SourceChecks "$tmp/data"
java -Xmx24m -cp "$tmp/classes" app.omnipaws.browser.WebTranslationChecks
java -Xmx24m -cp "$tmp/classes" app.omnipaws.browser.BrowserFlowChecks
java -Xmx24m -cp "$tmp/classes" app.omnipaws.browser.PlatformGroupingChecks "$tmp/platforms"
java -Xmx24m -cp "$tmp/classes" app.omnipaws.browser.DefaultNameChecks "$tmp/default-names"
java -Xmx24m -cp "$tmp/classes" app.omnipaws.browser.ReturnCardChecks
