"""Create new synthetic picker files only. No server or device access."""
from pathlib import Path
import base64
import hashlib
import sys

if len(sys.argv) != 2:
    raise SystemExit("Usage: python3 tests/FileSamples.py NEW_DIRECTORY")
target = Path(sys.argv[1])
target.mkdir(mode=0o700, exist_ok=False)
page = Path(__file__).with_name("FilePicker.html").read_text(encoding="utf-8")
for name, data in {
    "Paws-test.png": base64.b64decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
    ),
    "Paws-test.txt": b"OmniPaws synthetic upload\n",
}.items():
    digest = hashlib.sha256(data).hexdigest()
    if digest not in page:
        raise SystemExit("Fixture and HTML differ")
    with (target / name).open("xb") as stream:
        stream.write(data)
    print(name, len(data), digest)
