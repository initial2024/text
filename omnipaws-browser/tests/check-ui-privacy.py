"""Check the native UI's actual source against the installed public Android API table.

This is a source regression check (and negative controls), not a device test.
The official Release lint independently checks actual API usage in the build.
"""
from pathlib import Path
from xml.etree import ElementTree as ET
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/app/omnipaws/browser"


def require(ok, detail):
    if not ok:
        raise ValueError(detail)


def api_level(document, cls, member):
    node = document.find(f"./class[@name='{cls}']")
    require(node is not None, cls)
    item = next((x for x in node if x.get("name") == member), None)
    require(item is not None, member)
    return int(item.get("since", node.get("since", "1")).split(".")[0])


def body(source, signature):
    start = source.index("{", source.index(signature))
    depth = 0
    for i in range(start, len(source)):
        if source[i] == "{":
            depth += 1
        elif source[i] == "}":
            depth -= 1
            if depth == 0:
                return source[start + 1:i]
    raise ValueError("unterminated method")


def verify(ui, translation):
    for signature, flag, view in (
        ("void secure(", "a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE)", "root"),
        ("void protect(", "dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE)", "body"),
    ):
        m = body(ui, signature)
        q = f"excludeSensitiveView({view})"
        require(flag in m and q in m and m.index(flag) < m.index(q),
                "secure window must be configured before view exclusion")
    m = body(ui, "private static void excludeSensitiveView(")
    require("view.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS)" in m,
            "autofill protection")
    require(re.search(r"if\s*\(android\.os\.Build\.VERSION\.SDK_INT\s*>=\s*android\.os\.Build\.VERSION_CODES\.R\)\s*\{\s*view\.setImportantForContentCapture\(View\.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS\);\s*\}", m),
            "API 30 public setter must have an actual SDK guard")
    require(ui.count(".setImportantForContentCapture(") == 1,
            "no alternate unguarded setter")
    require(re.search(r"if\s*\(Build\.VERSION\.SDK_INT\s*<\s*Build\.VERSION_CODES\.S\)\s*\{[^{}]*return null;\s*\}\s*return DeviceTranslation\.start\(",
                      translation),
            "API 31 direct adapter guard")
    require(translation.count("DeviceTranslation.start(") == 1,
            "no alternate unguarded translation call")


def main():
    api = ET.parse(sys.argv[1]).getroot()
    require(api_level(api, "android/view/View", "setImportantForContentCapture(I)V") == 30,
            "actual SDK public setter level")
    require(api_level(api, "android/view/View", "IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS") == 30,
            "actual SDK constant level")
    require(api_level(api, "android/view/WindowManager$LayoutParams", "FLAG_SECURE") <= 28,
            "secure window flag present on supported versions")
    require(api.find("./class[@name='android/view/translation/TranslationManager']").get("since") == "31",
            "actual SDK TranslationManager level")
    ui = (JAVA / "Ui.java").read_text()
    translation = (JAVA / "TranslationPanel.java").read_text()
    verify(ui, translation)
    mutations = [
        (ui.replace("VERSION_CODES.R", "VERSION_CODES.Q"), translation),
        (ui.replace("a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);", ""), translation),
        (ui.replace("dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);", ""), translation),
        (ui.replace("view.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);", ""), translation),
        (ui.replace("excludeSensitiveView(root);", ""), translation),
        (ui, translation.replace("if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S)", "if (Build.VERSION.SDK_INT < 29)")),
    ]
    for changed_ui, changed_translation in mutations:
        try:
            verify(changed_ui, changed_translation)
        except ValueError:
            continue
        raise AssertionError("negative source mutation escaped")
    print("UI_PUBLIC_API_GUARDS_PASS content_capture_api=30 translation_api=31 negative_controls=6 device=NOT_TESTED")


if __name__ == "__main__":
    main()
