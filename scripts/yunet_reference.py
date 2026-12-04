# SPDX-License-Identifier: MIT
"""Contrôle de la conversion de YuNet et cadres de référence pour les tests sur appareil.

Usage : python yunet_reference.py <modele.onnx> <modele.tflite> <sortie.json> <images...>

1. Pour chaque image, compare les 12 sorties du modèle ONNX d'origine (onnxruntime) et du
   modèle converti (LiteRT) sur la même entrée : l'écart maximal doit rester sous 1e-3.
2. Écrit les visages trouvés par le modèle d'origine avec la même chaîne que l'app
   (passe entière, tuiles de 640 px à 20 % de chevauchement au-delà de 1000 px, fusion
   IoU 0,3, seuil 0,5), en pixels de l'image.
"""
import json
import math
import os
import sys

import numpy as np
import onnxruntime as ort
from ai_edge_litert.interpreter import Interpreter
from PIL import Image

SIZE = 640
STRIDES = (8, 16, 32)
NAMES = [f"{k}_{s}" for k in ("cls", "obj", "bbox", "kps") for s in STRIDES]


def letterbox(rgb, x, y, w, h, scale):
    """Région (x, y, w, h) mise à l'échelle et collée en haut à gauche d'un carré noir, en BGR 0..255."""
    crop = rgb.crop((x, y, x + w, y + h))
    tw, th = max(1, round(w * scale)), max(1, round(h * scale))
    crop = crop.resize((tw, th), Image.BILINEAR)
    canvas = np.zeros((SIZE, SIZE, 3), np.float32)
    canvas[:th, :tw, :] = np.asarray(crop, np.float32)[:, :, ::-1]
    return canvas


def run_onnx(sess, nhwc):
    out = sess.run(NAMES, {"input": nhwc.transpose(2, 0, 1)[None]})
    return dict(zip(NAMES, out))


def run_tflite(it, nhwc):
    it.set_tensor(it.get_input_details()[0]["index"], nhwc[None])
    it.invoke()
    return {d["name"]: it.get_tensor(d["index"]) for d in it.get_output_details()}


def decode(o, threshold=0.5):
    faces = []
    for s in STRIDES:
        cls = o[f"cls_{s}"].reshape(-1); obj = o[f"obj_{s}"].reshape(-1); b = o[f"bbox_{s}"].reshape(-1, 4)
        cols = SIZE // s
        for idx in range(cls.size):
            score = math.sqrt(min(max(cls[idx], 0), 1) * min(max(obj[idx], 0), 1))
            if score < threshold:
                continue
            r, c = divmod(idx, cols)
            cx = (c + b[idx, 0]) * s; cy = (r + b[idx, 1]) * s
            w = math.exp(b[idx, 2]) * s; h = math.exp(b[idx, 3]) * s
            faces.append([cx - w / 2, cy - h / 2, w, h, score])
    return faces


def iou(a, b):
    ix = max(0, min(a[0] + a[2], b[0] + b[2]) - max(a[0], b[0]))
    iy = max(0, min(a[1] + a[3], b[1] + b[3]) - max(a[1], b[1]))
    inter = ix * iy
    union = a[2] * a[3] + b[2] * b[3] - inter
    return inter / union if union > 0 else 0


def nms(faces, thr=0.3):
    kept = []
    for f in sorted(faces, key=lambda f: -f[4]):
        if all(iou(k, f) <= thr for k in kept):
            kept.append(f)
    return kept


def starts(length, tile=640, step=512):
    if length <= tile:
        return [0]
    out, p = [], 0
    while p + tile < length:
        out.append(p); p += step
    out.append(length - tile)
    return sorted(set(out))


def regions(w, h):
    """Passe entière puis tuiles : (x, y, largeur, hauteur, échelle)."""
    yield 0, 0, w, h, SIZE / max(w, h)
    if max(w, h) >= 1000:
        for ty in starts(h):
            for tx in starts(w):
                yield tx, ty, min(SIZE, w - tx), min(SIZE, h - ty), 1.0


def main():
    onnx_path, tflite_path, out_path, *images = sys.argv[1:]
    sess = ort.InferenceSession(onnx_path, providers=["CPUExecutionProvider"])
    it = Interpreter(model_path=tflite_path); it.allocate_tensors()
    worst = 0.0
    result = {}
    for path in images:
        rgb = Image.open(path).convert("RGB")
        w, h = rgb.size
        found = []
        for x, y, rw, rh, scale in regions(w, h):
            nhwc = letterbox(rgb, x, y, rw, rh, scale)
            a = run_onnx(sess, nhwc)
            b = run_tflite(it, nhwc)
            worst = max(worst, max(float(np.abs(a[n] - b[n]).max()) for n in NAMES))
            for f in decode(a):
                found.append([x + f[0] / scale, y + f[1] / scale, f[2] / scale, f[3] / scale, f[4]])
        faces = nms(found)
        result[os.path.basename(path)] = [[round(float(v), 2) for v in f] for f in faces]
        print(f"{os.path.basename(path)} : {w}x{h}, {len(faces)} visages")
    print(f"écart maximal ONNX / LiteRT : {worst:.2e}")
    if worst >= 1e-3:
        sys.exit("conversion infidèle")
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(result, f, indent=1)


if __name__ == "__main__":
    main()
