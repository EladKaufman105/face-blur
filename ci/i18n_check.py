#!/usr/bin/env python3
"""Every UI string has its text in every language: each literal t("...") in the app's code must be a
key of English.kt (the app is written in Hebrew; other languages are looked up by the Hebrew text),
and each other table (Arabic.kt, and any further i18n/<Language>.kt) must have exactly the same keys
(plus the labels of shared/prefs/choices.json, which carries its own English) with the same %
placeholders as the Hebrew. Also catches a key written twice. Exits 1 and lists what's wrong."""
import json
import pathlib
import re
import sys

root = pathlib.Path(__file__).resolve().parent.parent
src = root / "app/src/main/java"
i18n = src / "com/elad/faceblur/i18n"
english = i18n / "English.kt"

STR = r'"((?:[^"\\]|\\.)*)"'
entry_re = re.compile(r"^\s*" + STR + r"\s+to\s+" + STR, re.M)
forms_re = re.compile(r"^\s*" + STR + r"\s+to\s+mapOf\((.*)\),\s*$", re.M)
form_re = re.compile(r"Plural\.\w+\s+to\s+" + STR)
use_re = re.compile(r"\bt\(\s*" + STR + r"\s*\)")
# The counts: tn(n, one, many) and tc(n, many).
count_re = re.compile(r"\bt[nc]\(\s*(?:[\w.]+(?:\(\))?)\s*,\s*" + STR + r"(?:\s*,\s*" + STR + r")?")


def placeholders(s: str) -> list[str]:
    """The format placeholders, in order; numbered ones (%1$s) in the order of their numbers."""
    found = re.findall(r"%(?:\d+\$)?[-+# 0-9.]*[sdf]|%%", s.replace("\\$", "$"))
    args = [p for p in found if p != "%%"]
    if any("$" in p for p in args):
        args = sorted(args, key=lambda p: int(p[1:p.index("$")]) if "$" in p else 0)
    return [re.sub(r"\d+\$", "", p) for p in args] + ["%%"] * found.count("%%")


def table(f: pathlib.Path):
    text = f.read_text(encoding="utf-8")
    entries = entry_re.findall(text)
    keys = [k for k, _ in entries]
    return dict(entries), sorted({k for k in keys if keys.count(k) > 1}), forms_re.findall(text)


errors: list[str] = []
en, dupes, _ = table(english)
errors += [f'English.kt: "{k}" is there more than once' for k in dupes]

used: dict[str, pathlib.Path] = {}
for f in sorted(src.rglob("*.kt")):
    if f.parent != i18n:
        text = f.read_text(encoding="utf-8")
        for k in [m.group(1) for m in use_re.finditer(text)] + [k for m in count_re.finditer(text) for k in m.groups() if k is not None]:
            used.setdefault(k, f.relative_to(root))
errors += [f'{f}: no English for "{k}"' for k, f in used.items() if k not in en]
errors += [f'English.kt: "{k}": placeholders differ: "{v}"' for k, v in en.items() if sorted(placeholders(k)) != sorted(placeholders(v))]

# Labels that come with their own English, so English.kt has no entry for them.
choices = json.loads((root / "shared/prefs/choices.json").read_text(encoding="utf-8"))["keys"]
labels = {x["he"] for k in choices for x in [k, *k["values"]]}
wanted = set(en) | labels

others = sorted(f for f in i18n.glob("*.kt") if f.name not in ("I18n.kt", "English.kt"))
for f in others:
    values, dupes, forms = table(f)
    errors += [f'{f.name}: "{k}" is there more than once' for k in dupes]
    errors += [f'{f.name}: missing "{k}"' for k in sorted(wanted - set(values))]
    errors += [f'{f.name}: "{k}" is not an English key' for k in sorted(set(values) - wanted)]
    errors += [f'{f.name}: "{k}": placeholders differ: "{v}"' for k, v in values.items() if placeholders(k) != placeholders(v)]
    plural_keys = [k for k, _ in forms]
    errors += [f'{f.name}: plural forms of "{k}" are there more than once' for k in sorted({k for k in plural_keys if plural_keys.count(k) > 1})]
    for k, body in forms:
        if k not in values:
            errors.append(f'{f.name}: plural forms of "{k}", which the table does not have')
        # A form may word the number ("two videos") and so have no placeholder.
        errors += [f'{f.name}: "{k}": a form\'s placeholders differ: "{v}"' for v in form_re.findall(body) if placeholders(v) not in ([], placeholders(k))]

for e in errors:
    print(e)
print(f"i18n: {len(en)} strings in English, {len(others)} other table(s), {len(errors)} problem(s)")
sys.exit(1 if errors or not others else 0)
