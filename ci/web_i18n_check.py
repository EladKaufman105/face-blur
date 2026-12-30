#!/usr/bin/env python3
"""Every web UI string has its text in every language: each literal t('...') in web/src must be a
key of the English tables (web/src/i18n.ts, and the ones added with addEnglish(), such as the
templates' and the beta's own). The web app is written in Hebrew; other languages are looked up by
the Hebrew text, as in the Android app (ci/i18n_check.py). Each table of web/src/lang/ must have
exactly the same keys (plus the labels of shared/prefs/choices.json, which carries its own English)
with the same % placeholders as the Hebrew. A string with no Hebrew letter needs no entry.
Also catches a key written twice in one table. Exits 1 and lists what's wrong."""
import json
import pathlib
import re
import sys

root = pathlib.Path(__file__).resolve().parent.parent
src = root / "web/src"

# A JS string literal in single or double quotes.
LIT = r"""'((?:[^'\\\n]|\\.)*)'|"((?:[^"\\\n]|\\.)*)\""""
key_re = re.compile(r"^\s*(?:" + LIT + r")\s*:", re.M)
use_re = re.compile(r"\bt\(\s*(?:" + LIT + r")\s*[,)]")
hebrew = re.compile(r"[֐-׿]")
# The English tables: the EN* objects (i18n.ts, ui/Beta.tsx) and every object literal passed to addEnglish().
table_re = re.compile(r"(?:const\s+EN\w*\s*:\s*Record<string,\s*string>\s*=|addEnglish\()\s*\{(.*?)\n\}", re.S)
# Another language's file (web/src/lang/<code>.ts): its table, and the counts that have their own forms.
lang_re = re.compile(r"export const [A-Z]{2}\s*:\s*Record<string,\s*string>\s*=\s*\{(.*?)\n\}", re.S)
plurals_re = re.compile(r"export const [A-Z]{2}_PLURALS\b[^=]*=\s*\{(.*?)\n\}", re.S)
entry_re = re.compile(r"^\s*(?:" + LIT + r")\s*:\s*(?:" + LIT + r")\s*,?\s*$", re.M)
form_line_re = re.compile(r"^\s*(?:" + LIT + r")\s*:\s*\{(.*)\},?\s*$", re.M)
form_re = re.compile(r"\w+\s*:\s*(?:" + LIT + r")")


def unescape(s: str) -> str:
    def rep(m: re.Match) -> str:
        c = m.group(1)
        if c.startswith("u"):
            return chr(int(c[1:], 16))
        return {"n": "\n", "t": "\t"}.get(c, c)
    return re.sub(r"\\(u[0-9a-fA-F]{4}|.)", rep, s)


def literal(m: re.Match) -> str:
    return unescape(m.group(1) if m.group(1) is not None else m.group(2))


known: set[str] = set()
dupes: list[tuple[pathlib.Path, str]] = []
files = sorted(p for p in src.rglob("*") if p.suffix in (".ts", ".tsx"))
for f in files:
    text = f.read_text(encoding="utf-8")
    for table in table_re.finditer(text):
        keys = [literal(m) for m in key_re.finditer(table.group(1))]
        seen: set[str] = set()
        for k in keys:
            if k in seen:
                dupes.append((f.relative_to(root), k))
            seen.add(k)
        known.update(keys)

missing: dict[str, pathlib.Path] = {}
uses = 0
for f in files:
    for m in use_re.finditer(f.read_text(encoding="utf-8")):
        k = literal(m)
        if not hebrew.search(k):
            continue
        uses += 1
        if k not in known:
            missing.setdefault(k, f.relative_to(root))

def placeholders(s: str) -> list[str]:
    return re.findall(r"%[sd]", s)


errors = [f"{f}: \"{k}\" is there more than once" for f, k in dupes]
errors += [f"{f}: no English for \"{k}\"" for k, f in missing.items()]

# Labels that come with their own English, so the English tables have no entry for them.
choices = json.loads((root / "shared/prefs/choices.json").read_text(encoding="utf-8"))["keys"]
wanted = known | {x["he"] for k in choices for x in [k, *k["values"]]}

others = sorted((src / "lang").glob("*.ts"))
for f in others:
    name = f.relative_to(root)
    text = f.read_text(encoding="utf-8")
    body = lang_re.search(text)
    if not body:
        errors.append(f"{name}: no table")
        continue
    pairs = [(unescape(a if a is not None else b), unescape(c if c is not None else d))
             for a, b, c, d in (m.groups() for m in entry_re.finditer(body.group(1)))]
    keys = [k for k, _ in pairs]
    lines = len(key_re.findall(body.group(1)))
    if lines != len(keys):
        errors.append(f"{name}: {lines - len(keys)} entries are not one 'key': 'text' line")
    errors += [f"{name}: \"{k}\" is there more than once" for k in sorted({k for k in keys if keys.count(k) > 1})]
    errors += [f"{name}: missing \"{k}\"" for k in sorted(wanted - set(keys))]
    errors += [f"{name}: \"{k}\" is not an English key" for k in sorted(set(keys) - wanted)]
    errors += [f"{name}: \"{k}\": placeholders differ: \"{v}\"" for k, v in pairs if placeholders(k) != placeholders(v)]
    for block in plurals_re.finditer(text):
        for m in form_line_re.finditer(block.group(1)):
            k = unescape(m.group(1) if m.group(1) is not None else m.group(2))
            if k not in keys:
                errors.append(f"{name}: plural forms of \"{k}\", which the table does not have")
            for v in (literal(x) for x in form_re.finditer(m.group(3))):
                # A form may word the number ("two videos") and so have no placeholder.
                if placeholders(v) not in ([], placeholders(k)):
                    errors.append(f"{name}: \"{k}\": a form's placeholders differ: \"{v}\"")

for e in errors:
    print(e)
print(f"web i18n: {len(known)} strings in English, {uses} uses, {len(others)} other table(s), {len(errors)} problem(s)")
sys.exit(1 if errors or not others else 0)
