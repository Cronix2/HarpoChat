#!/bin/bash
# Convertit YuNet (OpenCV Zoo, 2023mar, licence MIT) au format LiteRT et contrôle le résultat.
# Usage : scripts/convert-yunet.sh <dossier de travail>
# Prérequis : Python 3.13 et, dans un environnement virtuel :
#   pip install tensorflow==2.20.0 tf_keras onnx onnxruntime onnx2tf==2.6.9 onnx_graphsurgeon sng4onnx psutil ai_edge_litert pillow
set -euo pipefail
WORK="$1"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ONNX_SHA=8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4
mkdir -p "$WORK"
curl -sL -o "$WORK/yunet.onnx" https://huggingface.co/opencv/face_detection_yunet/resolve/main/face_detection_yunet_2023mar.onnx
echo "$ONNX_SHA  $WORK/yunet.onnx" | sha256sum -c -
# Entrée fixe 640 x 640 ; onnx2tf passe en NHWC et garde les noms des sorties.
onnx2tf -i "$WORK/yunet.onnx" -o "$WORK/out" -n
python "$ROOT/scripts/yunet_reference.py" "$WORK/yunet.onnx" "$WORK/out/yunet_float32.tflite" \
  "$ROOT/app/src/androidTest/assets/faces/expected.json" "$ROOT"/app/src/androidTest/assets/faces/*.jpg
cp "$WORK/out/yunet_float32.tflite" "$ROOT/app/src/main/assets/yunet_2023mar_640.tflite"
sha256sum "$ROOT/app/src/main/assets/yunet_2023mar_640.tflite"
