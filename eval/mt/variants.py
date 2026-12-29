# Same lines, the same engine build, different GEMM precision settings: how much do the outputs move?
import json, subprocess
data = json.load(open("eval/mt/testset.json"))
res = {}
for prec in ["int8shiftAlphaAll", "int8shiftAll", "int8Alpha", "int8"]:
    for s, t in [("he", "en"), ("en", "he"), ("fa", "en"), ("ar", "en")]:
        cfg = open(f"models/ff/{s}-{t}/config.yml").read().replace("gemm-precision: int8shiftAlphaAll", f"gemm-precision: {prec}")
        path = f"models/ff/{s}-{t}/v.yml"
        open(path, "w").write(cfg)
        lines = [l["text"] for l in data["lines"] if l["lang"] == s]
        p = subprocess.run(["./mt-bench", path], input="\n".join(lines) + "\n", capture_output=True, text=True)
        rows = [x.split("\t") for x in p.stdout.splitlines() if "\t" in x]
        times = sorted(float(r[0]) for r in rows)
        res[f"{prec}|{s}>{t}"] = {"code": p.returncode, "outputs": [r[1] for r in rows], "median_ms": times[len(times) // 2] if times else None,
                                 "err": p.stderr[-300:] if p.returncode else ""}
        print("VAR", prec, f"{s}>{t}", p.returncode, len(rows), res[f"{prec}|{s}>{t}"]["median_ms"])
json.dump(res, open("var.json", "w"), ensure_ascii=False)
print("VAR_B64")
import base64, gzip
b = base64.b64encode(gzip.compress(json.dumps(res, ensure_ascii=False).encode())).decode()
for i in range(0, len(b), 1000):
    print("V64:" + b[i:i + 1000])
