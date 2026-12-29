# Opus-MT he<->en (Tatoeba-Challenge releases), CTranslate2 int8, one thread. python run_opus.py [convert|src tgt]
import io, json, os, resource, subprocess, sys, time, urllib.request, zipfile

MODELS = {
    "he-en": "https://object.pouta.csc.fi/Tatoeba-MT-models/heb-eng/opus+bt-2021-04-30.zip",
    "en-he": "https://object.pouta.csc.fi/Tatoeba-MT-models/eng-heb/opus+bt-2021-04-13.zip",
}

def size(d):
    return sum(os.path.getsize(os.path.join(d, f)) for f in os.listdir(d))

if sys.argv[1] == "convert":
    sizes = {}
    for pair, url in MODELS.items():
        raw = urllib.request.urlopen(url, timeout=600).read()
        src = f"models/opus/{pair}-src"
        zipfile.ZipFile(io.BytesIO(raw)).extractall(src)
        print(pair, "files", os.listdir(src))
        for f in ("LICENSE", "README.md", "decoder.yml", "preprocess.sh"):
            if os.path.exists(f"{src}/{f}"):
                print(f"--- {pair} {f}\n" + open(f"{src}/{f}").read()[:900])
        out = f"models/opus/{pair}"
        subprocess.run(["ct2-opus-mt-converter", "--model_dir", src, "--output_dir", out, "--quantization", "int8"], check=True)
        for f in ("source.spm", "target.spm"):
            os.link(f"{src}/{f}", f"{out}/{f}")
        print(pair, "config", open(f"{out}/config.json").read())
        import lzma, zlib
        blob = b"".join(open(os.path.join(out, f), "rb").read() for f in sorted(os.listdir(out)))
        sizes[pair] = {"download": len(zlib.compress(blob, 9)), "disk": size(out)}
        print(pair, sizes[pair])
    json.dump(sizes, open("models/opus/sizes.json", "w"))
    sys.exit()

import ctranslate2, sentencepiece
s, t_ = sys.argv[1], sys.argv[2]
data = json.load(open("eval/mt/testset.json"))
lines = [l for l in data["lines"] if l["lang"] == s]
base = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
d = f"models/opus/{s}-{t_}"
t = time.perf_counter()
model = ctranslate2.Translator(d, device="cpu", inter_threads=1, intra_threads=1, compute_type="int8")
sp_in = sentencepiece.SentencePieceProcessor(model_file=f"{d}/source.spm")
sp_out = sentencepiece.SentencePieceProcessor(model_file=f"{d}/target.spm")
load_ms = (time.perf_counter() - t) * 1000
eos = [] if json.load(open(f"{d}/config.json")).get("add_source_eos") else ["</s>"]
res = {}
for beam in (4, 1):
    outputs, times = {}, []
    for round_ in range(2):
        for l in lines:
            t = time.perf_counter()
            r = model.translate_batch([sp_in.encode(l["text"], out_type=str) + eos], beam_size=beam, max_decoding_length=256)
            outputs[f"{l['id']}>{t_}"] = sp_out.decode(r[0].hypotheses[0])
            times.append((time.perf_counter() - t) * 1000)
    res[beam] = (outputs, times)
print(json.dumps({"dir": f"{s}>{t_}", "outputs": res[4][0], "per_line_ms": res[4][1], "outputs_beam1": res[1][0],
                  "per_line_ms_beam1": res[1][1], "load_ms": load_ms, "rss_kb_python": base,
                  "rss_kb_peak": resource.getrusage(resource.RUSAGE_SELF).ru_maxrss}, ensure_ascii=False))
