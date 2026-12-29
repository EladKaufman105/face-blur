#!/usr/bin/env bash
set -euo pipefail
lscpu | grep -E "Model name|^CPU\(s\)"
python -m pip install -q bergamot==0.4.5 ctranslate2 sentencepiece pyyaml
python eval/mt/fetch_firefox.py
: > ff.jsonl
for d in "he en" "en he" "ar he" "ar en" "fa he" "fa en" "he ar" "he fa"; do
  python eval/mt/run_ff.py $d >> ff.jsonl
done
: > opus.jsonl
if python eval/mt/run_opus.py convert; then
  for d in "he en" "en he"; do python eval/mt/run_opus.py $d >> opus.jsonl; done
fi
python - <<'PY'
import json, os
out = {"ff": [json.loads(l) for l in open("ff.jsonl")], "opus": [json.loads(l) for l in open("opus.jsonl")],
       "ff_sizes": json.load(open("models/ff/sizes.json")),
       "opus_sizes": json.load(open("models/opus/sizes.json")) if os.path.exists("models/opus/sizes.json") else None}
json.dump(out, open("mt.json", "w"), ensure_ascii=False)
PY
echo MT_B64_BEGIN
gzip -9c mt.json | base64 -w 1000 | sed 's/^/B64:/'
echo MT_B64_END
