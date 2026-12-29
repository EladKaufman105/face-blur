import gzip, hashlib, json, re, subprocess, sys, unicodedata, urllib.request
reg = json.load(open("app/src/main/assets/model-registry.json"))
template = open("app/src/main/assets/translate-config.yml", encoding="utf-8").read()
files = {}
for p in reg["packs"]:
    if not p["id"].startswith("translate-"):
        continue
    for f in p["files"]:
        raw = urllib.request.urlopen(urllib.request.Request(f["url"], headers={"User-Agent": "onit-ci"}), timeout=600).read()
        assert len(raw) == f["gzSize"] and hashlib.sha256(raw).hexdigest() == f["gzSha256"], f["name"]
        data = gzip.decompress(raw)
        assert len(data) == f["size"] and hashlib.sha256(data).hexdigest() == f["sha256"], f["name"]
        open("/tmp/" + f["name"], "wb").write(data)
def config(a, b):
    c = a + b
    path = "/tmp/%s-%s.yml" % (a, b)
    open(path, "w").write(template.replace("{model}", f"/tmp/model.{c}.intgemm.alphas.bin").replace("{vocab}", f"/tmp/vocab.{c}.spm").replace("{shortlist}", f"/tmp/lex.50.50.{c}.s2t.bin"))
    return path
def run(s, t, lines):
    hops = [(s, t)] if "en" in (s, t) else [(s, "en"), ("en", t)]
    p = subprocess.run(["./translate_bench"] + [config(a, b) for a, b in hops], input="\n".join(lines) + "\n", capture_output=True, text=True, check=True)
    rows = [x.split("\t", 1) for x in p.stdout.split("\n") if "\t" in x]
    stats = dict(x.split() for x in p.stderr.splitlines() if x.startswith(("load_ms", "maxrss_kb")))
    return [r[1] for r in rows], sorted(float(r[0]) for r in rows), stats
def digits(s):
    s = "".join(str(unicodedata.digit(c)) if c.isdigit() else c for c in s)
    return [n.replace(",", "") for n in re.findall(r"\d+(?:[.,]\d+)*", s)]
rows = json.load(open("ci/tmp/expected.json", encoding="utf-8"))
for d in ["he>en", "en>he", "ar>en", "fa>en", "ar>he", "he>ar", "fa>he", "he>fa"]:
    s, t = d.split(">")
    part = [r for r in rows if r["dir"] == d]
    out, times, stats = run(s, t, [r["source"] for r in part])
    ref = "shiftAll" if part[0]["shiftAll"] is not None else "alphaAll"
    same = sum(o == r[ref] for o, r in zip(out, part))
    lost = [(r["id"], r["source"], o) for o, r in zip(out, part) if not set(digits(r["source"])) <= set(digits(o))]
    print(f"CMP {d}: {same}/{len(part)} identical to results.json {ref}; median_ms {times[len(times)//2]:.1f} p90_ms {times[int(len(times)*.9)]:.1f} max_ms {times[-1]:.1f}", stats)
    for o, r in zip(out, part):
        if o != r[ref]:
            print("DIFF", r["id"], json.dumps({"src": r["source"], "was": r[ref], "now": o}, ensure_ascii=False))
    for x in lost:
        print("NUMBERS", d, json.dumps(x, ensure_ascii=False))
# Numbers, money, percentages, masked words and odd lines, beyond the test set.
extra = {"he>en": ["בשנת 2027 נפתח את הפרויקט", "המחיר עלה ב-15% ועכשיו הוא 1,250 שקלים", "שילמנו $3,400 ב-12.5.2026", "הוא אמר **** והלך", "**** ****", "שלום 👋"],
         "en>he": ["We will open the project in 2027.", "The price rose 15% to $1,250.", "He said **** and left"],
         "ar>he": ["سنفتتح المشروع في عام 2027", "ارتفع السعر بنسبة 15% إلى 1250 دولاراً"],
         "fa>he": ["ما پروژه را در سال 2027 افتتاح می‌کنیم", "قیمت 15 درصد افزایش یافت و به 1250 دلار رسید"]}
for d, lines in extra.items():
    s, t = d.split(">")
    out, _, _ = run(s, t, lines)
    for l, o in zip(lines, out):
        print("EXTRA", d, json.dumps([l, o], ensure_ascii=False))
