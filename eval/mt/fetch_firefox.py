# Downloads the Mozilla models marked "Release" in the registry and writes a Marian config for each.
import gzip, hashlib, json, os, sys, urllib.request

def get(url):
    return urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "mt-eval"}), timeout=300).read()

reg = json.loads(get("https://storage.googleapis.com/moz-fx-translations-data--303e-prod-translations-data/db/models.json"))
sizes = {}
for pair in ["he-en", "en-he", "ar-en", "en-ar", "fa-en", "en-fa"]:
    m = [m for m in reg["models"][pair] if m["releaseStatus"] == "Release"][0]
    d = f"models/ff/{pair}"
    os.makedirs(d, exist_ok=True)
    names, sizes[pair] = {}, {"architecture": m["architecture"], "download": 0, "disk": 0}
    for kind, f in m["files"].items():
        raw = get(reg["baseUrl"] + "/" + f["path"])
        data = gzip.decompress(raw)
        if "uncompressedHash" in f:
            assert hashlib.sha256(data).hexdigest() == f["uncompressedHash"], pair
        name = os.path.basename(f["path"])[:-3]
        open(f"{d}/{name}", "wb").write(data)
        names[kind] = name
        sizes[pair]["download"] += len(raw)
        sizes[pair]["disk"] += len(data)
    print(pair, names, sizes[pair])
    vocab = names.get("vocab") or names["srcVocab"]
    trg = names.get("vocab") or names["trgVocab"]
    open(f"{d}/config.yml", "w").write(f"""relative-paths: true
models: [{names['model']}]
vocabs: [{vocab}, {trg}]
shortlist: [{names['lexicalShortlist']}, 50, 50]
beam-size: 1
normalize: 1.0
word-penalty: 0
max-length-break: 128
mini-batch-words: 1024
workspace: 128
max-length-factor: 2.0
skip-cost: true
quiet: true
quiet-translation: true
gemm-precision: int8shiftAlphaAll
alignment: soft
""")
json.dump(sizes, open("models/ff/sizes.json", "w"))
