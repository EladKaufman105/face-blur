import json, subprocess
data = json.load(open("eval/mt/testset.json"))
res = []
for s, t in [("he", "en"), ("en", "he"), ("ar", "he"), ("ar", "en"), ("fa", "he"), ("fa", "en"), ("he", "ar"), ("he", "fa")]:
    lines = [l["text"] for l in data["lines"] if l["lang"] == s]
    hops = [(s, t)] if "en" in (s, t) else [(s, "en"), ("en", t)]
    p = subprocess.run(["./mt-bench"] + [f"models/ff/{a}-{b}/config.yml" for a, b in hops], input="\n".join(lines * 3) + "\n",
                       capture_output=True, text=True, check=True)
    times = [float(x.split("\t")[0]) for x in p.stdout.splitlines() if "\t" in x]
    first = [x.split("\t", 1)[1] for x in p.stdout.splitlines() if "\t" in x][:len(lines)]
    stats = dict(x.split() for x in p.stderr.splitlines() if x.startswith(("load_ms", "maxrss_kb")))
    q = sorted(times)
    print("ARM", f"{s}>{t}", "n", len(q), "median_ms", q[len(q)//2], "p90_ms", q[int(len(q)*.9)], "max_ms", q[-1], stats)
    res.append({"dir": f"{s}>{t}", "outputs": first, "per_line_ms": times, **stats})
json.dump(res, open("arm.json", "w"), ensure_ascii=False)
