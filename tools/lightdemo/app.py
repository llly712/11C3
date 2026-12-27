# -*- coding: utf-8 -*-
# 极简灯效 demo：上传歌曲/歌词/图片 -> 图形化选色 -> 出 LumaFlow csv + 播放配色预览
import json
import os
import uuid

import numpy as np
from flask import (Flask, abort, jsonify, render_template, request, send_file,
                   send_from_directory)

import audio_to_csv as ac

DATA = os.environ.get("DATA_DIR", os.path.join(os.path.dirname(__file__), "data"))
os.makedirs(DATA, exist_ok=True)
app = Flask(__name__)
app.config["MAX_CONTENT_LENGTH"] = 64 * 1024 * 1024


def read_audio(path, sr=ac.SR):
    # 直接用 soundfile，不拉 librosa/numba，省内存
    import soundfile as sf
    data, file_sr = sf.read(path, dtype="float32", always_2d=False)
    if data.ndim > 1:
        data = data.mean(axis=1)
    if file_sr != sr:
        from math import gcd
        from scipy.signal import resample_poly
        g = gcd(int(file_sr), int(sr))
        data = resample_poly(data, sr // g, int(file_sr) // g).astype(np.float32)
    data = np.asarray(data, dtype=np.float32)
    peak = float(np.max(np.abs(data))) + 1e-9
    return data / peak


def wdir(wid):
    return os.path.join(DATA, wid)


def load_info(wid):
    p = os.path.join(wdir(wid), "info.json")
    if not os.path.exists(p):
        return None
    with open(p, encoding="utf-8") as f:
        return json.load(f)


@app.route("/")
def index():
    return render_template("index.html")


@app.route("/api/health")
def health():
    return jsonify(ok=True)


@app.route("/api/analyze", methods=["POST"])
def analyze():
    f = request.files.get("audio")
    if not f or not f.filename:
        return jsonify(error="没收到歌曲文件"), 400
    wid = uuid.uuid4().hex[:12]
    d = wdir(wid)
    os.makedirs(d, exist_ok=True)
    ext = os.path.splitext(f.filename)[1].lower() or ".mp3"
    apath = os.path.join(d, "audio" + ext)
    f.save(apath)

    try:
        y = read_audio(apath)
        feats, spec, freqs, fps = ac.extract_features(y)
    except Exception as e:
        return jsonify(error="解析音频失败: %s" % e), 400

    bounds = ac.find_sections(feats, fps)
    secs = ac.summarize_sections(feats, fps, bounds)
    np.savez_compressed(os.path.join(d, "feats.npz"),
                        fps=fps, _y=len(y),
                        **{k: np.asarray(v) for k, v in feats.items()})

    lyr_text = request.form.get("lyrics", "") or ""
    lf = request.files.get("lyrics_file")
    if lf and lf.filename:
        lyr_text = lf.read().decode("utf-8", "ignore")
    with open(os.path.join(d, "lyrics.txt"), "w", encoding="utf-8") as fp:
        fp.write(lyr_text)

    palette = []
    img = request.files.get("image")
    if img and img.filename:
        iext = os.path.splitext(img.filename)[1].lower() or ".jpg"
        ipath = os.path.join(d, "cover" + iext)
        img.save(ipath)
        try:
            palette = ["#%02X%02X%02X" % p for p in ac.palette_from_image(ipath, 6)]
        except Exception:
            palette = []

    info = {
        "id": wid,
        "name": os.path.splitext(os.path.basename(f.filename))[0],
        "duration": round(len(y) / float(ac.SR), 1),
        "sections": [{
            "i": s["i"], "t0": round(s["t0"], 1), "t1": round(s["t1"], 1),
            "emotion": s["emotion"], "energy": round(s["energy"], 3),
            "beat_per_s": round(s["beat_rate"], 2),
        } for s in secs],
        "palette": palette,
    }
    with open(os.path.join(d, "info.json"), "w", encoding="utf-8") as fp:
        json.dump(info, fp, ensure_ascii=False)
    return jsonify(info)


@app.route("/api/generate", methods=["POST"])
def generate():
    body = request.get_json(force=True, silent=True) or {}
    wid = body.get("id", "")
    info = load_info(wid)
    if not info:
        abort(404)

    d = wdir(wid)
    data = np.load(os.path.join(d, "feats.npz"), allow_pickle=True)
    fps = float(data["fps"])
    n = int(data["_y"])
    feats = {k: data[k] for k in data.files if k not in ("fps", "_y")}

    colors = body.get("colors") or []
    palette = []
    for c in colors:
        try:
            palette.append(ac.hex_to_rgb(c))
        except Exception:
            pass
    if not palette:
        palette = ac.parse_colors(body.get("colors_text", "")) or []

    fams = ac.build_families(palette or None)
    bounds = ac.find_sections(feats, fps)
    secs = ac.summarize_sections(feats, fps, bounds)

    lyr = ""
    lp = os.path.join(d, "lyrics.txt")
    if os.path.exists(lp):
        with open(lp, encoding="utf-8") as fp:
            lyr = fp.read()
    lyrics = ac.lyrics_for_sections(lyr, secs) if lyr.strip() else {}

    design = None
    if body.get("use_ai"):
        design = ac.llm_spec(secs, fams, info.get("name", ""), lyrics)
    if design is None:
        design = ac.rule_spec(secs, fams)

    out = ac.render_spec(design, feats, fps, fams)
    out10 = ac.resample_to_fps(out)
    csv_path = os.path.join(d, "out.csv")
    ac.write_luma_csv(csv_path, out10)
    # 顺便导一份 11C3 协议帧(新 0xD9 + 老 0xD8), App/433 发送端拿去重放
    try:
        vib = int(body.get("vib", 0) or 0)
    except Exception:
        vib = 0
    ac.write_proto_bin(os.path.join(d, "out_d9.bin"), out10, "d9", vib_level=vib)
    ac.write_proto_bin(os.path.join(d, "out_d8.bin"), out10, "d8")

    preview = []
    for i in range(len(out10["r"])):
        r = int(round(float(out10["r"][i]) * 15))
        g = int(round(float(out10["g"][i]) * 15))
        b = int(round(float(out10["b"][i]) * 15))
        preview.append("%02X%02X%02X" % (r * 17, g * 17, b * 17))

    shown = [{
        "i": s["i"], "t0": s["t0"], "t1": s["t1"],
        "color": "#%02X%02X%02X" % fams[s["color"]][0],
        "mode": s["mode"], "flash": s["flash"],
        "emotion": s.get("emotion", ""),
    } for s in design]

    with open(os.path.join(d, "preview.json"), "w") as fp:
        json.dump(preview, fp)
    return jsonify({
        "id": wid, "frames": len(preview), "fps": ac.OUT_FPS,
        "preview": preview, "sections": shown,
        "used_ai": bool(body.get("use_ai") and design is not None),
        "csv_url": "/api/csv/" + wid,
        "proto_d9_url": "/api/proto/" + wid + "?fmt=d9",
        "proto_d8_url": "/api/proto/" + wid + "?fmt=d8",
    })


@app.route("/api/audio/<wid>")
def audio(wid):
    d = wdir(wid)
    if not os.path.isdir(d):
        abort(404)
    for fn in os.listdir(d):
        if fn.startswith("audio."):
            return send_file(os.path.join(d, fn), conditional=True)
    abort(404)


@app.route("/api/cover/<wid>")
def cover(wid):
    d = wdir(wid)
    for fn in os.listdir(d) if os.path.isdir(d) else []:
        if fn.startswith("cover."):
            return send_file(os.path.join(d, fn))
    abort(404)


@app.route("/api/csv/<wid>")
def csv(wid):
    p = os.path.join(wdir(wid), "out.csv")
    if not os.path.exists(p):
        abort(404)
    name = (load_info(wid) or {}).get("name", "light") + ".csv"
    return send_file(p, as_attachment=True, download_name=name)


@app.route("/api/proto/<wid>")
def proto(wid):
    fmt = request.args.get("fmt", "d9")
    if fmt not in ("d8", "d9"):
        abort(400)
    p = os.path.join(wdir(wid), "out_%s.bin" % fmt)
    if not os.path.exists(p):
        abort(404)
    name = (load_info(wid) or {}).get("name", "light") + "_%s.bin" % fmt
    return send_file(p, as_attachment=True, download_name=name)


if __name__ == "__main__":
    app.run(host="0.0.0.0", port=8000)
