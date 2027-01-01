#!/usr/bin/env bash
# Optional non-packaged source/API check. Never starts Gecko, downloads or creates an APK.
set -euo pipefail
cd "$(dirname "$0")/.."
python3 -B geckoview-probe/tests/check-class-inventory.py
: "${GECKO_AAR:?Set to the verified Mozilla arm64 GeckoView 162.0.2 AAR}"
: "${ANDROID_37_2_JAR:?Set to official Android SDK 37.2 android.jar}"
: "${KOTLIN_STDLIB_JAR:?Set to verified Kotlin stdlib 2.4.21 JAR}"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/pure" "$tmp/api" "$tmp/data"
python3 -B - "$GECKO_AAR" "$ANDROID_37_2_JAR" "$KOTLIN_STDLIB_JAR" "$tmp" <<'PY'
import hashlib, pathlib, struct, sys, zipfile
inputs = [
    (sys.argv[1], '969c696efa406e6319cbb0c14e6a9987239cdf7ca149d18590b85bcd43d1d4e9'),
    (sys.argv[2], '2507cf762abe2171a8cb3c289837fc71f2e66e598f396f1cc10bb7dc10020329'),
    (sys.argv[3], 'bd8250210584cb659847dce9cda660f8e9906e5def7fbebcea93dc6dcb6a88a3'),
]
for path, expected in inputs:
    h=hashlib.sha256()
    with open(path, 'rb') as f:
        for b in iter(lambda:f.read(65536), b''): h.update(b)
    if h.hexdigest()!=expected: raise SystemExit('Pinned compile input digest mismatch')
with zipfile.ZipFile(sys.argv[1]) as z:
    if z.testzip() is not None: raise SystemExit('AAR CRC check failed')
    meta=z.read('META-INF/com/android/build/gradle/aar-metadata.properties').decode()
    for key in ('minCompileSdk=37','minCompileMinorSdk=2'):
        if key not in meta.splitlines(): raise SystemExit('Incorrect SDK requirement')
    names=[n for n in z.namelist() if n.startswith('jni/') and n.endswith('.so')]
    if len(names)!=15 or any(not n.startswith('jni/arm64-v8a/') for n in names):
        raise SystemExit('Incorrect native ABI graph')
    for name in names:
        with z.open(name) as obj:
            e=obj.read(64)
            if e[:6]!=b'\x7fELF\x02\x01' or struct.unpack_from('<H',e,18)[0]!=183:
                raise SystemExit('Incorrect AArch64 ELF')
            phoff=struct.unpack_from('<Q',e,32)[0]; entsize,count=struct.unpack_from('<HH',e,54)
            if entsize<56 or count==0: raise SystemExit('Invalid program headers')
            obj.seek(phoff); ph=obj.read(entsize*count)
            loads=0
            for i in range(count):
                typ,_,offset,vaddr,_,_,_,align=struct.unpack_from('<IIQQQQQQ',ph,entsize*i)
                if typ==1:
                    loads+=1
                    if align<16384 or offset%16384!=vaddr%16384: raise SystemExit('16KiB ELF alignment failure')
            if not loads: raise SystemExit('No loadable ELF segments')
    cls=z.read('classes.jar')
    if hashlib.sha256(cls).hexdigest()!='0763dc373562e14371fd2b1b40233272eb8d834f09de0e25a18ac396c7cb0bd1':
        raise SystemExit('Gecko classes digest mismatch')
    pathlib.Path(sys.argv[4], 'geckoview-classes.jar').write_bytes(cls)
print('GECKO_INPUT_PASS pinned_files=3 arm64_elf_16KiB=15 engine=NOT_RUN')
PY
src=app/src/main/java/app/omnipaws/browser
javac -proc:none -encoding UTF-8 -source 17 -target 17 -d "$tmp/pure" "$src"/{Spaces,WebPolicy}.java \
    geckoview-probe/src/GeckoProbeOwnership.java geckoview-probe/tests/GeckoProbeChecks.java
java -Xmx32m -cp "$tmp/pure" app.omnipaws.browser.GeckoProbeChecks "$tmp/data"
javac -proc:none -encoding UTF-8 -source 17 -target 17 \
    -cp "$ANDROID_37_2_JAR:$tmp/geckoview-classes.jar:$KOTLIN_STDLIB_JAR:$tmp/pure" \
    -d "$tmp/api" geckoview-probe/src/GeckoCompileProbe.java
count=$(find "$tmp/api" -name '*.class' | wc -l)
[ "$count" -ge 1 ]
printf 'GECKO_API_COMPILE_PASS classes=%s packaging=NONE engine=NOT_RUN\n' "$count"
