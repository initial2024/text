#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
src="${1:-$PWD}/app/src/main/java/app/omnipaws/browser"
mode="${2:---final}"
mkdir "$tmp/classes"
javac -proc:none -encoding UTF-8 -d "$tmp/classes" "$src"/{Spaces,WebPolicy,DownloadStore}.java tests/ResourceChecks.java
java -Xmx32m -cp "$tmp/classes" app.omnipaws.browser.ResourceChecks "$mode" "$tmp/fixtures"
