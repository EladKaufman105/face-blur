import json, urllib.request

def get(url):
    req = urllib.request.Request(url, headers={"User-Agent": "mt-eval"})
    return json.load(urllib.request.urlopen(req, timeout=120))

LANGS = {"he", "ar", "fa"}
try:
    reg = get("https://storage.googleapis.com/moz-fx-translations-data--303e-prod-translations-data/db/models.json")
    print("REGISTRY keys", list(reg.keys()))
    print("baseUrl", reg.get("baseUrl"), "generated", reg.get("generated"))
    models = reg.get("models", reg)
    items = models.items() if isinstance(models, dict) else enumerate(models)
    for k, v in items:
        k = str(k)
        if any(k.startswith(l + "-") or k.endswith("-" + l) for l in LANGS):
            for m in (v if isinstance(v, list) else [v]):
                m = dict(m)
                m.pop("modelConfig", None)
                m.pop("config", None)
                print("REG", k, json.dumps(m, separators=(",", ":"))[:1500])
except Exception as e:
    print("registry failed", e)

try:
    rs = get("https://firefox.settings.services.mozilla.com/v1/buckets/main/collections/translations-models/records")["data"]
    for r in rs:
        if {r.get("sourceLanguage"), r.get("targetLanguage")} & LANGS:
            print("RS", r.get("sourceLanguage"), r.get("targetLanguage"), r.get("version"), r.get("fileType"), r.get("name"),
                  r["attachment"]["size"], r.get("architecture"), r.get("filter_expression", ""))
except Exception as e:
    print("remote settings failed", e)

for m in ["opus-mt-he-en", "opus-mt-en-he", "opus-mt-tc-big-he-en", "opus-mt-tc-big-en-he", "opus-mt-ar-en", "opus-mt-en-ar", "opus-mt-en-fa", "opus-mt-fa-en"]:
    try:
        d = get(f"https://huggingface.co/api/models/Helsinki-NLP/{m}?blobs=true")
        print("HF", m, d.get("cardData", {}).get("license"), d.get("sha"), d.get("lastModified"),
              {s["rfilename"]: s.get("size") for s in d["siblings"] if s["rfilename"].endswith((".bin", ".safetensors", ".spm", ".npz", ".md"))})
    except Exception as e:
        print("HF", m, "failed", e)
