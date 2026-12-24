#!/usr/bin/env python3
"""The Android app's icons as template vector images of the iOS asset catalog.

    npm pack @material-design-icons/svg && tar xzf *.tgz        (anywhere outside the repository)
    python3 ios/scripts/make_icons.py <that folder>/package

Writes ios/ONIT/Resources/Assets.xcassets/Icons/ and ios/ONIT/Gen/Icons.swift. Sources:
- A/ui/AppIcons.kt and EditorIcons (A/ui/EditorScreen.kt): their path data;
- res/drawable/platform_*.xml (Simple Icons, CC0);
- A/ui/SafeZoneMock.kt: the mock's glyphs and the mirror glyph;
- the Material icons Android takes from androidx (Icons.Filled.*, radio buttons, check boxes): the official SVGs of
  @material-design-icons/svg, filled (Apache-2.0).
The files are committed: run this again only when Android gets a new icon."""
import json
import pathlib
import re
import shutil
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
UI = ROOT / "app/src/main/java/com/elad/faceblur/ui"
OUT = ROOT / "ios/ONIT/Resources/Assets.xcassets/Icons"
SWIFT = ROOT / "ios/ONIT/Gen/Icons.swift"

# Android's auto-mirrored icons: they turn around in a right-to-left layout.
MIRRORED = {"arrow_back", "arrow_forward", "keyboard_arrow_right", "undo", "redo"}

MATERIAL = [
    "add", "arrow_back", "arrow_forward", "check", "check_box", "check_box_outline_blank", "check_circle", "close", "delete",
    "edit", "keyboard_arrow_down", "keyboard_arrow_right", "keyboard_arrow_up", "more_vert", "play_arrow",
    "radio_button_checked", "radio_button_unchecked", "refresh", "search", "settings", "share", "warning",
]


def snake(name):
    return re.sub(r"(?<=[a-z0-9])(?=[A-Z])", "_", name).lower()


def svg(paths, line=False):
    attrs = ('fill="none" stroke="#000000" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"'
             if line else 'fill="#000000"')
    body = "".join(f'<path {attrs} d="{d}"/>' for d in paths)
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24">{body}</svg>\n'


def kotlin_icons(text):
    """Every `val Name = icon|line|mirrored("...", path)`; the path is a literal or a MockGlyphs constant."""
    glyphs = dict(re.findall(r'const val (\w+) = "([^"]+)"', (UI / "SafeZoneMock.kt").read_text(encoding="utf-8")))
    out = {}
    pattern = r'val (\w+) = (icon|line|mirrored)\(\s*"\w+",\s*(?:"([^"]+)"|MockGlyphs\.(\w+))'
    for name, kind, literal, const in re.findall(pattern, text):
        out[snake(name)] = svg([literal or glyphs[const]], line=kind == "line")
    return out, glyphs


def main():
    package = pathlib.Path(sys.argv[1])
    icons = {}
    for n in MATERIAL:
        icons[n] = (package / "filled" / f"{n}.svg").read_text(encoding="utf-8") + "\n"
    app, glyphs = kotlin_icons((UI / "AppIcons.kt").read_text(encoding="utf-8"))
    icons.update(app)
    editor = (UI / "EditorScreen.kt").read_text(encoding="utf-8")
    editor = editor[editor.index("internal object EditorIcons"):]
    editor = editor[:editor.index("\n}\n")]
    for name, value in kotlin_icons(editor)[0].items():
        # (ExportIcon -> "export_icon"; EditorIcons.Cut and AppIcons.Cut are the same path.)
        icons[name] = value
    for n in ("tiktok", "reels", "shorts"):
        xml = (ROOT / f"app/src/main/res/drawable/platform_{n}.xml").read_text(encoding="utf-8")
        icons["platform_" + n] = svg(re.findall(r'android:pathData="([^"]+)"', xml))
    # The safe-zone mock's shapes.
    for const in ("HEART", "COMMENT", "ARROW", "BOOKMARK", "PLANE", "THUMB", "DOTS", "SEARCH", "NOTE"):
        icons["mock_" + const.lower()] = svg([glyphs[const]])
    mirror = re.search(r'MIRROR_GLYPH = "([^"]+)"', (UI / "SafeZoneBar.kt").read_text(encoding="utf-8")
                       + (UI / "SafeZoneMock.kt").read_text(encoding="utf-8"))
    icons["mirror_glyph"] = svg([mirror.group(1)])

    shutil.rmtree(OUT, ignore_errors=True)
    OUT.mkdir(parents=True)
    info = {"author": "xcode", "version": 1}
    (OUT / "Contents.json").write_text(json.dumps({"info": info}, indent=2) + "\n")
    for name, data in sorted(icons.items()):
        folder = OUT / f"ic_{name}.imageset"
        folder.mkdir()
        (folder / f"ic_{name}.svg").write_text(data, encoding="utf-8")
        contents = {"images": [{"filename": f"ic_{name}.svg", "idiom": "universal"}], "info": info,
                    "properties": {"preserves-vector-representation": True, "template-rendering-intent": "template"}}
        (folder / "Contents.json").write_text(json.dumps(contents, indent=2) + "\n")

    def case(name):
        head, *rest = name.split("_")
        return head + "".join(p.capitalize() for p in rest)

    lines = ["// Written by ios/scripts/make_icons.py from the Android app's icons. Don't edit.", "",
             "enum OnitGlyph: String, CaseIterable {"]
    lines += [f'    case {case(n)} = "{n}"' for n in sorted(icons)]
    lines += ["", "    /// The image's name in the asset catalog (a template image).", '    var asset: String { "ic_" + rawValue }', "",
              "    /// Turns around in a right-to-left layout (Android's auto-mirrored icons).", "    var mirrors: Bool {",
              "        switch self {",
              "        case " + ", ".join("." + case(n) for n in sorted(MIRRORED)) + ": return true",
              "        default: return false", "        }", "    }", "}", ""]
    SWIFT.write_text("\n".join(lines), encoding="utf-8")
    print(f"{len(icons)} icons")


if __name__ == "__main__":
    main()
