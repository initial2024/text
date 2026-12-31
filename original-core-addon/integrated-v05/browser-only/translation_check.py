"""Compile the project's real adapter with the verified local dependency graph."""
from hashlib import sha256
import io
import os
from pathlib import Path
import subprocess
import sys
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home()/".gradle"))/"caches/modules-2/files-2.1"
root, deps, report = map(Path, sys.argv[1:])
jars = root / "translation-jars"
jars.mkdir()
classpath = [str(deps/"android.jar")]
rows = sorted(line.split(" ", 2)[2] for line in report.read_text().splitlines()
              if line.startswith("BROWSER_ARTIFACT browserRuntime "))
if sha256(("\n".join(rows)+"\n").encode()).hexdigest() != "4e86db05b9efa68552bbacfa9e9fb7771313e6f0dafb4b8e266aa36cd5ea8f8d":
    raise ValueError("Different translation graph")
for i, row in enumerate(sorted(set(rows))):
    coord, name, size, digest = row.split()
    folder = cache.joinpath(*coord.split(":"))
    matches = [path for path in folder.glob("*/"+name)
               if path.stat().st_size == int(size) and sha256(path.read_bytes()).hexdigest() == digest]
    if not matches:
        raise ValueError("Missing verified artifact " + coord)
    data = matches[0].read_bytes()
    if sha256(data).hexdigest() != digest:
        raise ValueError("Cache changed " + coord)
    if name.endswith(".aar"):
        with ZipFile(io.BytesIO(data)) as archive:
            if "classes.jar" not in archive.namelist():
                continue
            data = archive.read("classes.jar")
    elif not name.endswith(".jar"):
        raise ValueError("Unsupported input " + name)
    path = jars / (str(i)+".jar")
    path.write_bytes(data)
    classpath.append(str(path))

cp = os.pathsep.join(classpath)
adapter = HERE.parent / "offline-translation/src/main/java"
files = sorted(adapter.rglob("*.java"))
if [p.name for p in files] != ["MlKitTranslationRuntime.java"]:
    raise ValueError("Review changed adapter sources")
classes = root/"translation"
subprocess.run(["javac","-proc:none","-source","17","-target","17","-XDstringConcat=inline","--system","none",
                "--module-path",root/"stubs","--patch-module",
                "java.base="+str(deps/"core-for-system-modules.jar"),"--add-modules","java.base",
                "-encoding","UTF-8","-cp",cp,"-d",classes,*files],check=True)
print("ANDROID SDK TRANSLATION PASS files=1 classes=%d" % len(list(classes.rglob("*.class"))))
cp = str(classes) + os.pathsep + cp
subprocess.run(["javac","-proc:none","-encoding","UTF-8","-cp",cp,"-d",root/"test",
                HERE/"TranslationCheck.java"],check=True)
subprocess.run(["java","-Xverify:all","-cp",str(root/"test")+os.pathsep+cp,
                "TranslationCheck"],check=True,timeout=30)
