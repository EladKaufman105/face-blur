#!/usr/bin/env bash
# The face detector as static TFLite models for LiteRT's GPU delegate, one per input size (the
# models' reshapes and upsamples are fixed to it, so a model can't be resized). The models.yml
# workflow ("retina-gpu") runs this and publishes them in a models-N release.
# Needs Python 3.10 to 3.13 (3.12 in CI) and (the versions the models were checked with): pip install tensorflow-cpu==2.22.0 onnx2tf==2.6.9 onnx==1.20.1
#   onnx_graphsurgeon sng4onnx psutil ai-edge-litert==2.1.2 flatbuffers numpy onnxruntime==1.26.0 onnxsim
# Input: the float32 RetinaFace ONNX (commit 0b7737b, the parent of d220a08: git show 0b7737b:app/src/main/assets/retinaface_mv2.onnx).
# Usage: ml/retina_to_tflite.sh retinaface_mv2.onnx [out] [WxH ...]   (W and H multiples of 32; the sizes the app asks for: see GpuFaceNet)
set -euo pipefail
src=$1; out=${2:-out}
shift $(( $# < 2 ? $# : 2 ))
sizes=${*:-1280x736 736x1280}
mkdir -p "$out"
python ml/retina_up2.py "$src" "$out/retina_up2.onnx"
for size in $sizes; do
  w=${size%x*}; h=${size#*x}
  [ $((w % 32)) -eq 0 ] && [ $((h % 32)) -eq 0 ] || { echo "$size is not a multiple of 32" >&2; exit 1; }
  onnx2tf -i "$out/retina_up2.onnx" -o "$out/tf_$size" -b 1 -ois "input:1,3,$h,$w"
  python ml/fp16_weights.py "$out/tf_$size/retina_up2_float32.tflite" "$out/retinaface-mv2-$size.tflite" "$out/tf_$size/schema_generated.py"
  rm -rf "$out/tf_$size"
done
