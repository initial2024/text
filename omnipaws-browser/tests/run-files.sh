#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
src=app/src/main/java/app/omnipaws/browser
mkdir "$tmp/classes"
javac -proc:none -encoding UTF-8 -d "$tmp/classes" "$src"/{Spaces,WebPolicy,PageGate,UploadPolicy,DownloadStore}.java tests/FileChecks.java
java -Xmx32m -cp "$tmp/classes" app.omnipaws.browser.FileChecks "$tmp/data"
python3 -B tests/FileSamples.py "$tmp/samples"
node tests/FilePicker.cjs "$tmp/samples"
