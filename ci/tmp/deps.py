import collections, os, re, subprocess, sys
build, ninja, mapfile = sys.argv[1:4]
deps = collections.defaultdict(set)
obj = None
for line in subprocess.run([ninja, "-C", build, "-t", "deps"], capture_output=True, text=True, check=True).stdout.splitlines():
    if line and not line.startswith(" "):
        obj = line.split(":")[0]
    elif line.strip():
        deps[obj].add(os.path.normpath(os.path.join(build, line.strip())))
# The objects the linker took (lld's map names them "archive(member)").
linked = set(re.findall(r"([\w.+-]+\.a)\(([^()]+\.o)\)", open(mapfile, errors="replace").read()))
members = {m for _, m in linked}
used = [o for o in deps if os.path.basename(o) in members or o.endswith("translate_jni.cpp.o")]
print("OBJECTS built", len(deps), "linked", len(used))
for a in sorted({a for a, _ in linked}):
    print("ARCHIVE", a, sum(1 for x, _ in linked if x == a))
files = set()
for o in used:
    files |= {f for f in deps[o] if "/bergamot/" in f or "/pcre2" in f}
def short(f):
    return f.split("/bergamot/", 1)[-1]
dirs = collections.Counter()
for f in files:
    p = short(f).split("/")
    n = p.index("3rd_party") + 3 if "3rd_party" in p else 3
    dirs["/".join(p[:min(n, len(p) - 1)])] += 1
for d, n in sorted(dirs.items()):
    print("DIR", n, d)
notices = {}
for f in sorted(files):
    try:
        text = open(f, errors="replace").read()
    except OSError:
        continue
    for m in re.finditer(r"(?im)^[\s/*#]*((?:Copyright|\(c\)|©)[^\n]{3,140})", text):
        notices.setdefault(m.group(1).strip(" */"), []).append(short(f))
    for m in re.finditer(r"(?i)(public domain|MIT license|BSD license|Apache License|zlib license|Boost Software License|Mozilla Public)", text[:6000]):
        notices.setdefault("LICENCE-WORD " + m.group(1).lower() + " @ " + os.path.dirname(short(f)), []).append(short(f))
for k, v in sorted(notices.items()):
    print("NOTICE", len(v), "|", k, "|", " ".join(v[:3]))
