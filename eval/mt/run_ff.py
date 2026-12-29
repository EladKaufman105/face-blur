# One direction in its own process, one worker thread: python run_ff.py src tgt
import json, resource, sys, time
import bergamot

src, tgt = sys.argv[1], sys.argv[2]
data = json.load(open("eval/mt/testset.json"))
lines = [l for l in data["lines"] if l["lang"] == src]
base = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
service = bergamot.Service(bergamot.ServiceConfig(numWorkers=1, logLevel="off"))
t = time.perf_counter()
hops = [(src, tgt)] if "en" in (src, tgt) else [(src, "en"), ("en", tgt)]
models = [service.modelFromConfigPath(f"models/ff/{a}-{b}/config.yml") for a, b in hops]
load_ms = (time.perf_counter() - t) * 1000
opts = bergamot.ResponseOptions(alignment=False, qualityScores=False, HTML=False)

def tr(text):
    for m in models:
        text = service.translate(m, bergamot.VectorString([text]), opts)[0].target.text
    return text

outputs, times = {}, []
for round_ in range(3):
    for l in lines:
        # The cache is off by default, so every round does the work again.
        t = time.perf_counter()
        out = tr(l["text"])
        times.append((time.perf_counter() - t) * 1000)
        outputs[f"{l['id']}>{tgt}"] = out
print(json.dumps({"dir": f"{src}>{tgt}", "outputs": outputs, "load_ms": load_ms, "per_line_ms": times,
                  "rss_kb_python": base, "rss_kb_peak": resource.getrusage(resource.RUSAGE_SELF).ru_maxrss}, ensure_ascii=False))
