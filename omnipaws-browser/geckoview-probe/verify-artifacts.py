#!/usr/bin/env python3
"""Check pinned artifacts in the isolated Gradle cache. No network, output or repackaging."""
import collections
import hashlib
import io
import pathlib
import sys
import zipfile

ledger, cache = map(pathlib.Path, sys.argv[1:])
rows = [line.split('\t') for line in ledger.read_text(encoding='utf-8').splitlines()
        if line.startswith('ARTIFACT\t')]
if collections.Counter(r[1] for r in rows) != {'releaseCompileClasspath': 3, 'releaseRuntimeClasspath': 53}:
    raise SystemExit('Unexpected compile/runtime artifact record count')
seen, runtime, definitions = set(), set(), collections.defaultdict(list)
metadata = 0

def digest(file):
    h = hashlib.sha256()
    with file.open('rb') as stream:
        for block in iter(lambda: stream.read(65536), b''):
            h.update(block)
    return h.hexdigest()

def class_names(archive, component, container):
    global metadata
    for name in archive.namelist():
        if not name.endswith('.class'):
            continue
        if name.startswith('META-INF/versions/') or name == 'module-info.class':
            metadata += 1
            continue
        definitions[name].append((component, container))

for _, config, component, name, size, expected in rows:
    if 'androidx.webkit' in component:
        raise SystemExit('Unexpected WebKit dependency')
    group, artifact, version = component.split(':')
    folder = cache / group / artifact / version
    matches = [file for file in folder.rglob('*') if file.is_file() and
               file.stat().st_size == int(size) and digest(file) == expected]
    if not matches:
        raise SystemExit('Pinned artifact missing or changed: ' + component)
    file = matches[0]
    key = (component, expected)
    with zipfile.ZipFile(file) as archive:
        if key not in seen and archive.testzip() is not None:
            raise SystemExit('Artifact ZIP CRC failed: ' + component)
        seen.add(key)
        if config != 'releaseRuntimeClasspath' or key in runtime:
            continue
        runtime.add(key)
        if file.suffix == '.jar':
            class_names(archive, component, name)
        elif file.suffix == '.aar':
            for entry in archive.namelist():
                if entry == 'classes.jar' or (entry.startswith('libs/') and entry.endswith('.jar')):
                    with zipfile.ZipFile(io.BytesIO(archive.read(entry))) as nested:
                        if nested.testzip() is not None:
                            raise SystemExit('Nested classes JAR CRC failed: ' + component)
                        class_names(nested, component, entry)
        else:
            raise SystemExit('Unexpected artifact kind: ' + file.suffix)

duplicates = {name: owners for name, owners in definitions.items() if len(owners) > 1}
if len(seen) != 53 or len(runtime) != 52 or len(definitions) != 10919 or duplicates or metadata != 9:
    raise SystemExit(f'Unexpected class projection: artifacts={len(seen)}, runtime={len(runtime)}, '
                     f'classes={len(definitions)}, duplicates={len(duplicates)}, metadata={metadata}')
print('GECKO_ARTIFACTS_PASS distinct=53 runtime_distinct=52 class_names=10919 '
      'duplicates=0 ignored_multi_release_or_module_metadata=9 packaging=NONE')
