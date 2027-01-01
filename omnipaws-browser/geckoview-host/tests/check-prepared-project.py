#!/usr/bin/env python3
"""Exact source-project recovery controls, no Gradle, network or packaging."""
import runpy
import shutil
import tempfile
from pathlib import Path

source = Path(__file__).resolve().parents[2]
g = runpy.run_path(str(source/'geckoview-host/prepare-project.py'))
project, prepare, verify = (g[n] for n in ("project", "prepare", "verify"))
neg = 0
def reject(action, label):
    global neg
    try:
        action()
    except (ValueError, OSError):
        neg += 1
        return
    raise AssertionError("Accepted invalid input: " + label)
with tempfile.TemporaryDirectory() as d:
    tmp = Path(d).resolve()
    a,b = tmp/'a',tmp/'b'
    expected = project(source)
    assert prepare(source,a) == prepare(source,b) == verify(source,a) == len(expected) == 49
    assert (a/'SOURCE_RECEIPT.tsv').read_bytes() == (b/'SOURCE_RECEIPT.tsv').read_bytes()
    reject(lambda: prepare(source,a), "nonempty destination")
    reject(lambda: prepare(source,source/'unexpected'), "inside source")
    reject(lambda: prepare(source,source.parent), "ancestor of source")
    link=tmp/'project-link'; link.symlink_to(a,target_is_directory=True)
    reject(lambda: verify(source,link), "symlink destination")
    p=a/'probe/src/main/java/app/omnipaws/browser/GeckoHostActivity.java'
    original=p.read_bytes(); p.write_bytes(original+b'\n// test')
    reject(lambda: verify(source,a), "modified source"); p.write_bytes(original)
    p.unlink()
    reject(lambda: verify(source,a), "missing source"); p.write_bytes(original)
    unexpected=a/'probe/src/main/java/app/omnipaws/browser/Injected.java'
    unexpected.write_text("class Injected {}")
    reject(lambda: verify(source,a), "extra project java"); unexpected.unlink()
    unexpected=a/'settings.gradle.extra'; unexpected.symlink_to(a/'settings.gradle')
    reject(lambda: verify(source,a), "extra prepared symlink"); unexpected.unlink()
    cfg=a/'probe/build.gradle'; proper=cfg.read_bytes()
    cfg.write_bytes(proper.replace(b"abiFilters 'arm64-v8a'", b"abiFilters 'x86_64'"))
    reject(lambda: verify(source,a), "wrong downstream ABI")
    cfg.write_bytes(proper.replace(b"useLegacyPackaging = false", b"useLegacyPackaging = true"))
    reject(lambda: verify(source,a), "legacy native storage policy")
    cfg.write_bytes(proper)
    assert verify(source,a)==49
    replica=tmp/'source'; shutil.copytree(source,replica)
    new=replica/'geckoview-host/src/Extra.java'; new.write_text("class Extra {}")
    reject(lambda: project(replica), "unreviewed Gecko code"); new.unlink()
    res=replica/'app/src/main/res/xml/unreviewed.xml'; res.write_text("<x/>")
    reject(lambda: project(replica), "unreviewed resource"); res.unlink()
    template=replica/'geckoview-probe/gradle-check/probe/build.gradle'
    old=template.read_bytes(); template.write_bytes(old.replace(b"applicationId='app.omnipaws.compileprobe'", b"applicationId='app.omnipaws.browser'"))
    reject(lambda: project(replica), "wrong project identity template"); template.write_bytes(old)
    record=replica/'geckoview-host/dependency-notices.tsv'; old=record.read_bytes(); record.write_bytes(old.rsplit(b"\n",2)[0]+b"\n")
    reject(lambda: project(replica), "missing license-record component"); record.write_bytes(old)
    assert project(replica)==expected
print("GECKO_PREPARED_PROJECT_CONTROLS_PASS independent_projects=2 negatives=%d packaging=NONE" % neg)
