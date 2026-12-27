# -*- coding: utf-8 -*-
# 把一首歌转成灯效时间轴 csv（LumaFlow 灯效表格式），顺便画张图看看节拍对不对
# 用法: python audio_to_csv.py 歌曲.mp3 [A|B|C|D] [--llm]
#   A(默认) 节奏模式：颜色平时不变，每几拍换一次；没鼓点就常亮+轻呼吸，鼓点冲刺
#   B 情绪模式：颜色按段落慢慢变，亮度跟节奏
#   C 原始模式：低/中/高频直接当 r/g/b（会一直变色，只拿来对比）
#   D 设计模式：按段落频谱特征选色系+定闪烁；加 --llm 则让 AI 来设计
#     风格色可用 --colors / --image / --video 指定，--name 告诉 AI 歌名
# 输出: 歌曲_帧数.csv （47 列，颜色 0~15，10 个通道）

import sys
import os
import json
import urllib.request

import numpy as np
# 服务器上只算特征不画图，matplotlib 改成按需懒加载，省内存

SR = 22050      # 统一采样率
FRAME = 2048    # 帧长
HOP = 512       # 帧移
OUT_MS = 100    # 输出每帧间隔 ms，跟示例一致(10fps)
OUT_FPS = int(1000 / OUT_MS)

# LLM 配置：只从环境变量读，别把 key 写进代码 / 提交
LLM_BASE = os.environ.get("LLM_BASE_URL", "https://api.deepseek.com")
LLM_MODEL_NAME = os.environ.get("LLM_MODEL", "deepseek-flash")

# 节奏模式用的调色板，从暖到冷排，鼓点上按顺序轮换
PALETTE = [
    (255, 40, 40),     # 红
    (255, 120, 0),     # 橙
    (255, 220, 0),     # 黄
    (40, 230, 90),     # 绿
    (0, 220, 255),     # 青
    (60, 90, 255),     # 蓝
    (170, 50, 255),    # 紫
    (255, 40, 170),    # 粉
]


# ---------------- 读音频 ----------------
def load_audio(path, sr=SR):
    y = None
    try:
        import librosa
        y, _ = librosa.load(path, sr=sr, mono=True)
    except Exception as e:
        print("librosa 读不了，换 soundfile:", e)
        import soundfile as sf
        data, file_sr = sf.read(path, dtype="float32")
        if data.ndim > 1:
            data = data.mean(axis=1)
        if file_sr != sr:
            from scipy.signal import resample
            data = resample(data, int(len(data) * sr / file_sr))
        y = data

    y = np.asarray(y, dtype=np.float32)
    peak = np.max(np.abs(y)) + 1e-9
    y = y / peak               # 归一化一下，后面算能量才稳定
    return y


# ---------------- 小工具 ----------------
def norm01(x):
    x = np.asarray(x, dtype=np.float64)
    lo = x.min()
    hi = x.max()
    if hi - lo < 1e-9:
        return np.zeros_like(x)
    return (x - lo) / (hi - lo)


def db_to01(x, floor=-60.0):
    # 先转 dB，再按 -60dB ~ 0dB 压到 0~1
    x = np.asarray(x, dtype=np.float64)
    d = 20.0 * np.log10(x + 1e-9)
    d = d - d.max()
    d = np.maximum(d, floor)
    return (d - floor) / (0.0 - floor)


def band_energy(spec, freqs, lo, hi):
    # 这一段频率里幅度平方和
    idx = (freqs >= lo) & (freqs < hi)
    return np.sum(spec[:, idx] ** 2, axis=1)


def smooth(x, attack=0.6, release=0.15):
    # 快起慢落的一阶平滑，避免灯一直抖
    out = np.zeros(len(x), dtype=np.float64)
    prev = 0.0
    for i in range(len(x)):
        a = attack if x[i] > prev else release
        prev = prev + a * (x[i] - prev)
        out[i] = prev
    return out


def find_beats(flux, fps, k=1.0, min_gap=0.3):
    # 谱通量上找峰：要过阈值 + 是局部最大 + 间隔至少 0.3 秒
    beats = np.zeros(len(flux), dtype=int)
    thr = np.mean(flux) + k * np.std(flux)
    gap = max(1, int(min_gap * fps))
    last = -gap
    for i in range(1, len(flux) - 1):
        if flux[i] < thr:
            continue
        if flux[i] < flux[i - 1] or flux[i] < flux[i + 1]:
            continue
        if i - last < gap:
            continue
        beats[i] = 1
        last = i
    return beats


# ---------------- 1) 特征提取 ----------------
def extract_features(y, sr=SR, frame=FRAME, hop=HOP, keep_spec=False):
    # 逐帧算，不把整首歌的频谱留内存里（小内存服务器上跑长歌会 OOM）
    win = np.hanning(frame).astype(np.float32)
    n = 1 + (len(y) - frame) // hop
    if n < 1:
        raise ValueError("音频太短了")

    freqs = np.fft.rfftfreq(frame, 1.0 / sr)
    fps = sr / hop                                    # 特征帧率 ~43

    bi = np.where((freqs >= 20) & (freqs < 250))[0]
    mi = np.where((freqs >= 250) & (freqs < 2000))[0]
    hi = np.where((freqs >= 2000) & (freqs < 8000))[0]

    bass = np.zeros(n, dtype=np.float32)
    mid = np.zeros(n, dtype=np.float32)
    high = np.zeros(n, dtype=np.float32)
    rms = np.zeros(n, dtype=np.float32)
    flux = np.zeros(n, dtype=np.float32)
    centroid = np.zeros(n, dtype=np.float32)
    rolloff = np.zeros(n, dtype=np.float32)
    flatness = np.zeros(n, dtype=np.float32)

    prev = None
    keep = [] if keep_spec else None
    for i in range(n):
        seg = y[i * hop: i * hop + frame] * win       # 加 hann 窗
        sp = np.abs(np.fft.rfft(seg))                 # 单边幅度谱
        if prev is not None:
            flux[i] = np.sum(np.maximum(sp - prev, 0))
        prev = sp
        if keep is not None:
            keep.append(sp.astype(np.float32))
        rms[i] = np.sqrt(np.mean(seg ** 2) + 1e-12)
        bass[i] = np.sum(sp[bi] ** 2)
        mid[i] = np.sum(sp[mi] ** 2)
        high[i] = np.sum(sp[hi] ** 2)
        total = sp.sum() + 1e-9
        centroid[i] = np.sum(sp * freqs) / total
        cs = np.cumsum(sp)
        cs = cs / (cs[-1] + 1e-9)
        rolloff[i] = freqs[np.argmax(cs >= 0.85)]
        arith = sp.mean() + 1e-9
        geo = np.exp(np.mean(np.log(sp + 1e-9)))
        flatness[i] = geo / arith

    spec = np.stack(keep) if keep is not None else None

    feats = {
        "bass": db_to01(bass),
        "mid": db_to01(mid),
        "high": db_to01(high),
        "bright": norm01(rms),
        "flux": norm01(flux),
        "cent": norm01(centroid),
        "roll": norm01(rolloff),
        "flat": norm01(flatness),
    }
    for k in list(feats.keys()):
        feats[k] = smooth(feats[k])

    feats["beat"] = find_beats(feats["flux"], fps)
    return feats, spec, freqs, fps


# ---------------- 2) 颜色映射 ----------------
BASE_GLOW = 0.45      # 常亮底线，别一拍过去就黑
BREATH_PERIOD = 3.0   # 呼吸周期，秒
BREATH_DEPTH = 1.0    # 呼吸最高亮度（暗场往上呼到多亮，默认给到顶）
BREATH_LOW = 0.06     # 呼吸最低亮度，压到接近暗场
NO_BEAT_GAP = 1.5     # 超过这么久没鼓点，就算"无鼓点段落"，开始呼吸


def make_value(feats, fps, flash=0.18, bright=None, pulse=None,
               period=None, depth=None, breathe=None):
    n = len(feats["bright"])
    # 响度打底，最低留个常亮值
    v = np.maximum(feats["bright"] * 0.8, BASE_GLOW)

    # 呼吸波形：从暗场(BREATH_LOW)一路呼到 depth，depth 可以给到 1.0 顶
    ph = np.arange(n) / fps
    if period is None:
        period = np.full(n, BREATH_PERIOD)
    if depth is None:
        depth = np.full(n, BREATH_DEPTH)
    breath = BREATH_LOW + (depth - BREATH_LOW) * (0.5 + 0.5 * np.sin(2 * np.pi * ph / period))

    # 鼓点上闪一下再回落，冲刺力度可以按段落给
    L = max(1, int(flash * fps))
    ramp = np.linspace(1.0, 0.0, L)
    for j in np.where(feats["beat"] > 0.5)[0]:
        end = min(n, j + L)
        pk = 0.9 if pulse is None else float(pulse[j])
        v[j:end] = np.maximum(v[j:end], ramp[:end - j] * pk)

    if bright is not None:
        v = v * bright          # 段落整体亮度，AI/规则可以调

    # 呼吸最后叠上去，免得被段落亮度压得不明显
    last = -10 ** 9
    gap = NO_BEAT_GAP * fps
    for i in range(n):
        if feats["beat"][i] > 0.5:
            last = i
        if i - last > gap:
            if breathe is None or breathe[i]:
                v[i] = breath[i]                 # 呼吸段用干净的正弦，底部不"卡住"
            else:
                v[i] = np.maximum(v[i], breath[i])
    return np.clip(v, 0, 1)


def move_avg(x, k):
    # 滑动平均，让颜色按段落慢慢变，别一直跳
    if k < 2:
        return x
    pad = k // 2
    xp = np.pad(x, pad, mode="edge")
    out = np.convolve(xp, np.ones(k) / k, mode="same")
    return out[pad:pad + len(x)]


def map_colors(feats, mode="A", fps=SR / HOP):
    n = len(feats["bass"])
    value = make_value(feats, fps)

    if mode.upper() == "C":
        # C: 低/中/高频直接当 rgb（会一直变，只拿来对比）
        r, g, b = feats["bass"], feats["mid"], feats["high"]

    elif mode.upper() == "B":
        # B 情绪模式：颜色按 2 秒平均的谱质心慢慢走，亮度还是跟节奏
        from matplotlib.colors import hsv_to_rgb
        cent = move_avg(feats["cent"], int(2.0 * fps))
        h = np.clip(cent, 0, 1)
        s = np.full(n, 0.85)
        rgb = hsv_to_rgb(np.stack([h, s, value], axis=1))
        r, g, b = rgb[:, 0], rgb[:, 1], rgb[:, 2]

    else:
        # A 节奏模式(默认)：颜色平时保持不变，每 4 拍才换一次，
        #   亮度跟着鼓点脉冲，这才是应援棒的手感
        beats_per_color = 4
        idx = 0
        cnt = 0
        color = np.zeros((n, 3))
        for i in range(n):
            if feats["beat"][i] > 0.5:
                if cnt % beats_per_color == 0:
                    idx = (idx + 1) % len(PALETTE)
                cnt += 1
            color[i] = PALETTE[idx]
        color = color / 255.0
        r = color[:, 0] * value
        g = color[:, 1] * value
        b = color[:, 2] * value

    return r, g, b


# ---------------- 3) 排到固定帧率 + 写成 LumaFlow 灯效表 ----------------
def frame_times(n, sr=SR, hop=HOP, frame=FRAME):
    # 第 i 帧大概对应的时间，取帧中点，跟声音对得准一点
    return (np.arange(n) * hop + frame / 2.0) / sr


def tag_frames(feats, fps):
    # 给每帧打个类型标签，决定 frame_type
    # 0 color  1 breathing  2 gradient  3 blackout
    n = len(feats["bass"])
    rgb = np.stack([feats["r"], feats["g"], feats["b"]], axis=1)
    tag = np.zeros(n, dtype=int)

    # 超过 NO_BEAT_GAP 没鼓点 -> 呼吸段
    last = -10 ** 9
    gap = NO_BEAT_GAP * fps
    for i in range(n):
        if feats["beat"][i] > 0.5:
            last = i
        if i - last > gap:
            tag[i] = 1

    # 颜色突变 -> 渐变过渡帧
    d = np.max(np.abs(rgb[1:] - rgb[:-1]), axis=1)
    tag[1:][d > 0.15] = 2

    # 基本全黑 -> blackout
    tag[np.max(rgb, axis=1) < 0.03] = 3
    return tag


def resample_to_fps(feats, sr=SR, hop=HOP, frame=FRAME, fps_out=OUT_FPS):
    # 连续通道（颜色/呼吸）用线性插值，灯才顺；节拍/闪烁单独取峰值
    # 之前是"每格取最大"，呼吸会变成一格格跳，看起来卡
    keys = list(feats.keys())
    n_in = len(feats[keys[0]])
    fps_in = sr / hop
    t_in = frame_times(n_in, sr, hop, frame)
    n = max(1, int(n_in / fps_in * fps_out))
    t_out = (np.arange(n) + 0.5) / fps_out      # 每格中点

    out = {}
    for k in keys:
        v = np.asarray(feats[k], dtype=float)
        if k == "beat":
            o = np.zeros(n)
            for j in range(n_in):
                if v[j] > 0.5:
                    s = int(t_in[j] * fps_out)
                    if 0 <= s < n:
                        o[s] = 1.0
            out[k] = o
        elif k == "fun":
            o = np.zeros(n)
            for j in range(n_in):
                if v[j] > 0 and int(t_in[j] * fps_out) < n:
                    s = int(t_in[j] * fps_out)
                    if v[j] > o[s]:
                        o[s] = v[j]
            out[k] = o
        elif k == "ftype":
            idx = np.clip((t_out * fps_in).astype(int), 0, n_in - 1)
            out[k] = v[idx]
        else:
            out[k] = np.interp(t_out, t_in, v)   # 平滑插值

    # 有鼓点的那一格用峰值颜色，别被插值抹平
    if "beat" in feats:
        b = np.asarray(feats["beat"], dtype=float)
        for j in range(n_in):
            if b[j] > 0.5:
                s = int(t_in[j] * fps_out)
                if 0 <= s < n:
                    for k in ("r", "g", "b"):
                        if k in feats:
                            out[k][s] = max(out[k][s], float(feats[k][j]))
    return out


def to4(x):
    # 颜色量化到 4bit（0~15），跟示例一致
    return int(round(float(np.clip(x, 0, 1)) * 15))


FRAME_TYPES = {0: "color", 1: "breathing", 2: "gradient", 3: "blackout"}


def write_luma_csv(path, out, out_ms=OUT_MS):
    n = len(out["r"])
    cols = ["frame_id", "frame_type", "frame_time_ms", "frame_time_hhmmss"]
    for c in range(10):
        cols += ["ch%d_function" % c, "ch%d_red" % c,
                 "ch%d_green" % c, "ch%d_blue" % c]
    cols += ["padding", "checksum", "marker"]

    with open(path, "w", encoding="utf-8", newline="") as f:
        f.write(",".join(cols) + "\n")
        have_fun = "fun" in out
        for i in range(n):
            ftype = FRAME_TYPES.get(int(out["ftype"][i]), "color")
            if have_fun:
                fun = int(out["fun"][i])
            else:
                fun = 3 if out["beat"][i] > 0.5 else 0  # 鼓点那帧给个快闪
            R, G, B = to4(out["r"][i]), to4(out["g"][i]), to4(out["b"][i])
            row = [str(i + 1), ftype, str(i * out_ms), "0"]
            for c in range(10):                        # 10 个通道先给同一颜色
                row += [str(fun), str(R), str(G), str(B)]
            marker = "Start" if i == 0 else ("End" if i == n - 1 else "")
            row += ["0", "0", marker]
            f.write(",".join(row) + "\n")


# ---------------- 5) 分段 + 频谱摘要 + 配色设计 ----------------
SEC_MIN = 6.0      # 一个段落至少 6 秒
SEC_SMOOTH = 0.5   # 算 novelty 前先平滑，秒
GRADIENT_SEC = 1.5 # 段与段之间颜色过渡时长

# 色系表：每个色系一个底色 + 一个点缀色（8bit，最后会量化到 4bit）
FAMILIES = {
    "blue":   ((0, 150, 255), (0, 230, 255)),
    "cyan":   ((0, 230, 230), (140, 255, 220)),
    "gold":   ((255, 190, 20), (255, 240, 120)),
    "red":    ((255, 30, 20), (255, 110, 60)),
    "purple": ((150, 40, 255), (100, 120, 255)),
    "green":  ((0, 230, 90), (140, 255, 150)),
    "pink":   ((255, 70, 170), (255, 160, 210)),
}


def pct(v, arr):
    # v 在 arr 里大概处于什么分位（0~1），用来判断这段算吵还是安静
    arr = np.asarray(arr, dtype=np.float64)
    return float((arr < v).mean())


# ---- 风格色的三种来源：手动 / 图片 / 视频 ----
def hex_to_rgb(s):
    s = s.strip().lstrip("#")
    return (int(s[0:2], 16), int(s[2:4], 16), int(s[4:6], 16))


def parse_colors(arg):
    # --colors "#FF0000,#00AAFF"
    return [hex_to_rgb(x) for x in arg.split(",") if x.strip()]


def palette_from_image(path, k=6):
    # 图片主色：中位切分
    from PIL import Image
    im = Image.open(path).convert("RGB")
    im.thumbnail((200, 200))
    q = im.quantize(colors=k, method=Image.MEDIANCUT)
    pal = q.getpalette()
    out = []
    for cnt, idx in sorted(q.getcolors(), reverse=True):
        r, g, b = pal[idx * 3:idx * 3 + 3]
        if r + g + b < 40 or r + g + b > 735:   # 近黑/近白(背景、字幕)跳过
            continue
        out.append((r, g, b))
    return out[:k]


def palette_from_video(path, k=6, step_sec=2.0):
    # 视频主色：每隔几秒抽一帧，再把所有像素 KMeans
    import cv2
    cap = cv2.VideoCapture(path)
    fps = cap.get(cv2.CAP_PROP_FPS) or 25
    step = max(1, int(fps * step_sec))
    frames = []
    i = 0
    while True:
        ok, fr = cap.read()
        if not ok:
            break
        if i % step == 0:
            frames.append(cv2.resize(fr, (160, 90)))
        i += 1
    cap.release()
    if not frames:
        return []
    px = np.concatenate([f.reshape(-1, 3) for f in frames]).astype(np.float32)
    s = px.sum(1)
    px = px[(s > 60) & (s < 720)] if ((s > 60) & (s < 720)).sum() > 0 else px
    K = max(1, min(k, len(np.unique(px, axis=0))))
    crit = (cv2.TERM_CRITERIA_EPS + cv2.TERM_CRITERIA_MAX_ITER, 20, 1.0)
    _, labels, centers = cv2.kmeans(px, K, None, crit, 3, cv2.KMEANS_PP_CENTERS)
    cnt = np.bincount(labels.flatten(), minlength=K)
    return [tuple(int(x) for x in centers[i]) for i in np.argsort(-cnt)]


def build_families(palette=None):
    # 给了风格色就用它，每个色配一个"提亮版"当点缀色；没给就用内置色系
    if not palette:
        return FAMILIES
    fams = {}
    for i, c in enumerate(palette):
        accent = tuple(min(255, int(v + (255 - v) * 0.35)) for v in c)
        fams[str(i)] = (c, accent)
    return fams


def find_sections(feats, fps, min_sec=SEC_MIN):
    # 把每帧的音色/能量拼成一个向量，变化大的地方当段落切点
    m = np.stack([feats["bright"], feats["cent"], feats["flat"], feats["flux"]], axis=1)
    m = np.apply_along_axis(norm01, 0, m)
    k = max(1, int(SEC_SMOOTH * fps))
    m = np.apply_along_axis(lambda a: move_avg(a, k), 0, m)
    nov = np.sum(np.abs(np.diff(m, axis=0)), axis=1)
    nov = smooth(nov)
    thr = nov.mean() + 1.0 * nov.std()
    gap = max(1, int(min_sec * fps))
    bounds = [0]
    for i in np.where(nov > thr)[0]:
        if i - bounds[-1] >= gap:
            bounds.append(int(i))
    if bounds[-1] < len(feats["bright"]) - 1:
        bounds.append(len(feats["bright"]) - 1)
    return bounds


def emotion_label(s):
    # 先用频谱特征给个粗略情绪标签，给 AI 当参考
    e, c, d = s["energy"], s["centroid"], s["beat_rate"]
    if e < 0.04:
        return "静默"
    if e < 0.15:
        return "安静"
    if e < 0.3:
        return "温柔" if c < 0.5 else "轻快"
    if e < 0.5:
        return "铺垫" if c < 0.5 else "律动"
    if d >= 0.15:
        return "爆发"
    return "热烈"


def parse_lrc(text):
    # 解析 [mm:ss.xx]歌词 这种带时间戳的歌词
    import re
    out = []
    for m in re.finditer(r"\[(\d+):(\d+(?:\.\d+)?)\]\s*(.*)", text):
        t = int(m.group(1)) * 60 + float(m.group(2))
        line = m.group(3).strip()
        if line:
            out.append((t, line))
    return out


def lyrics_for_sections(text, secs):
    # 把歌词按时间戳分配到各段落，给 AI 参考
    if not text:
        return {}
    lines = parse_lrc(text)
    out = {}
    for s in secs:
        if lines:
            seg = [w for (t, w) in lines if s["t0"] <= t < s["t1"]]
            out[s["i"]] = " / ".join(seg)[:300]
        else:
            out[s["i"]] = ""       # 没时间戳，不按段分
    return out


def summarize_sections(feats, fps, bounds):
    # 每段的频谱特征摘要，给 AI / 规则挑色用
    secs = []
    for k in range(len(bounds) - 1):
        a, b = bounds[k], bounds[k + 1] + 1
        dur = max(1e-6, (b - a) / fps)
        s = {
            "i": k,
            "t0": a / fps,
            "t1": (b - 1) / fps,
            "dur": dur,
            "energy": float(np.mean(feats["bright"][a:b])),
            "centroid": float(np.mean(feats["cent"][a:b])),
            "rolloff": float(np.mean(feats["roll"][a:b])),
            "flatness": float(np.mean(feats["flat"][a:b])),
            "beat_rate": float(np.sum(feats["beat"][a:b] > 0.5) / dur),
            "flux": float(np.mean(feats["flux"][a:b])),
        }
        s["emotion"] = emotion_label(s)
        secs.append(s)
    return secs


def rule_spec(secs, fams=None):
    # 没接 AI 时的兜底：按能量/音色/鼓点密度挑色系和闪法
    fams = fams or FAMILIES
    es = [s["energy"] for s in secs]
    cs = [s["centroid"] for s in secs]
    spec = []
    if fams is FAMILIES:
        pick_quiet, pick_mid = "blue", (lambda c: "cyan" if c > 0.5 else "purple")
        pick_loud = lambda c: "red" if c < 0.6 else "gold"
        start = "blue"
    else:
        # 自定义风格色：按亮度排序，安静用暗的、高潮用亮的
        keys = list(fams)
        keys.sort(key=lambda k: sum(fams[k][0]))
        pick_quiet = keys[0]
        pick_mid = lambda c: keys[1 + int(c * (len(keys) - 2))] if len(keys) > 2 else keys[-1]
        pick_loud = lambda c: keys[-1] if c < 0.6 else (keys[-2] if len(keys) > 1 else keys[-1])
        start = keys[0]
    prev = start
    for s in secs:
        e = pct(s["energy"], es)
        c = pct(s["centroid"], cs)
        d = s["beat_rate"]
        if s["energy"] < 0.07:
            fam, mode, flash = prev, "blackout", "off"
        elif e < 0.35:
            fam, mode, flash = pick_quiet, "breathing", "off"
        elif e < 0.6:
            fam, mode, flash = pick_mid(c), "gradient", "off" if d < 0.05 else "half"
        else:
            fam, mode, flash = pick_loud(c), "color", "on_beat" if d >= 0.08 else "half"
        spec.append({"i": s["i"], "t0": s["t0"], "t1": s["t1"],
                     "color": fam, "accent": fam, "mode": mode, "flash": flash,
                     "bright": round(0.45 + 0.55 * e, 2),
                     "pulse": 0.5 if d < 0.05 else (0.75 if d < 0.1 else 0.95),
                     "flash_hz": 3.0,
                     "breath_period": 4.0 if e < 0.35 else 3.0,
                     "breath_depth": 0.95 if e < 0.35 else 0.8,
                     "emotion": s.get("emotion", "")})
        prev = fam
    return spec


SYS_PROMPT = (
    "你是一个演唱会应援棒灯效设计师。用户会给你歌名、一组指定的风格色、"
    "这首歌按段落提取的频谱特征、每段的情绪标签、以及可选的歌词。"
    "你只能在给定的风格色里挑选，结合歌名、歌词情绪和每段的频谱特征，"
    "给每个段落指定颜色、亮度、呼吸和闪烁方式，让整首歌有起承转合。"
)

LLM_HINT = (
    "歌名: {name}\n"
    "可选颜色(只能从这些里选，填编号):\n{colors}\n"
    "mode: color(保持) / gradient(过渡) / breathing(呼吸) / blackout(暗场/灭灯)\n"
    "flash: off(不闪) / half(隔拍闪) / on_beat(跟拍闪) / double(双倍速闪) / continuous(匀速闪)\n"
    "bright: 该段整体亮度 0.3~1.0\n"
    "pulse: 鼓点冲刺力度 0~1\n"
    "flash_hz: flash=continuous 时的闪烁频率(Hz)，比如 3\n"
    "breath_period: 呼吸周期秒数 2~8；breath_depth: 呼吸最高亮度 0.15~1.0\n"
    "（呼吸从接近暗场一路呼到该亮度；想明显就给 0.85~1.0，1.0 直接到顶）\n"
    "副歌前的 breakdown、安静间奏可以考虑用 blackout 做暗场，或呼吸到很暗再拉起。\n"
    "表里每段给了 energy(能量) centroid(音色亮度) flatness(噪度) beat_per_s(鼓点密度) "
    "emotion(情绪标签) lyrics(该段歌词，可能为空)。\n"
    "请参考歌词和情绪，给每段选 color accent mode flash bright pulse flash_hz "
    "breath_period breath_depth，并给该段一个 emotion(你自己的情绪判断)。\n"
    "只输出 JSON，不要解释，格式: "
    '{{"sections":[{{"i":0,"color":"0","accent":"1","mode":"color","flash":"off",'
    '"bright":0.6,"pulse":0.8,"flash_hz":3,"breath_period":4,"breath_depth":1.0,'
    '"emotion":"平静"}}]}}\n\n'
    "{table}"
)


def llm_spec(secs, fams=None, song_name="", lyrics=None, timeout=90):
    # 有 API 就让模型按频谱特征设计，没有就返回 None 走规则版
    fams = fams or FAMILIES
    lyrics = lyrics or {}
    key = os.environ.get("LLM_API_KEY", "")
    if not key:
        print("没设 LLM_API_KEY，先用规则版配色")
        return None
    base = LLM_BASE.rstrip("/")
    model = LLM_MODEL_NAME

    table = [{
        "i": s["i"], "start_s": round(s["t0"], 1), "dur_s": round(s["dur"], 1),
        "energy": round(s["energy"], 3), "centroid": round(s["centroid"], 3),
        "flatness": round(s["flatness"], 3), "beat_per_s": round(s["beat_rate"], 2),
        "emotion": s.get("emotion", ""), "lyrics": lyrics.get(s["i"], ""),
    } for s in secs]
    colors = "\n".join("  %s: 主 #%02X%02X%02X / 点缀 #%02X%02X%02X" % (
        k, fams[k][0][0], fams[k][0][1], fams[k][0][2],
        fams[k][1][0], fams[k][1][1], fams[k][1][2]) for k in fams)
    user = LLM_HINT.format(name=song_name or "(未知)", colors=colors,
                           table=json.dumps(table, ensure_ascii=False))
    body = {
        "model": model,
        "messages": [{"role": "system", "content": SYS_PROMPT},
                     {"role": "user", "content": user}],
        "temperature": 0.4,
    }
    req = urllib.request.Request(
        base + "/chat/completions",
        data=json.dumps(body).encode("utf-8"),
        headers={"Authorization": "Bearer " + key, "Content-Type": "application/json"},
    )
    try:
        print("调 AI 设计配色: %s @ %s" % (model, base))
        with urllib.request.urlopen(req, timeout=timeout) as r:
            data = json.load(r)
        u = data.get("usage", {})
        print("token 消耗: 输入 %s + 输出 %s = %s" % (
            u.get("prompt_tokens"), u.get("completion_tokens"), u.get("total_tokens")))
        txt = data["choices"][0]["message"]["content"].strip().strip("`")
        if txt.startswith("json"):
            txt = txt[4:]
        picks = {int(x["i"]): x for x in json.loads(txt)["sections"]}
        keys = list(fams)
        spec = []
        for s in secs:
            p = picks.get(s["i"], {})
            fam = str(p.get("color")) if str(p.get("color")) in fams else keys[0]
            acc = str(p.get("accent")) if str(p.get("accent")) in fams else fam
            mode = p.get("mode") if p.get("mode") in (
                "color", "gradient", "breathing", "blackout") else "color"
            flash = p.get("flash") if p.get("flash") in (
                "off", "half", "on_beat", "double", "continuous") else "off"
            bright = float(p.get("bright", 0.8))
            pulse = float(p.get("pulse", 0.9))
            hz = float(p.get("flash_hz", 3.0))
            bper = float(p.get("breath_period", 3.5))
            bdep = float(p.get("breath_depth", 1.0))
            bright = min(1.0, max(0.3, bright))
            pulse = min(1.0, max(0.0, pulse))
            hz = min(10.0, max(0.5, hz))
            bper = min(8.0, max(2.0, bper))
            bdep = min(1.0, max(0.15, bdep))
            if mode == "breathing":
                bdep = max(bdep, 0.8)   # 呼吸段亮度兜底，别让 AI 给太暗
            spec.append({"i": s["i"], "t0": s["t0"], "t1": s["t1"],
                         "color": fam, "accent": acc, "mode": mode, "flash": flash,
                         "bright": round(bright, 2), "pulse": round(pulse, 2),
                         "flash_hz": hz, "breath_period": round(bper, 1),
                         "breath_depth": round(bdep, 2),
                         "emotion": str(p.get("emotion", s.get("emotion", "")))[:12]})
        print("AI 配色成功")
        return spec
    except Exception as e:
        print("AI 配色失败，退回规则版:", e)
        return None


def print_spec(spec):
    for s in spec:
        print("  段%2d %6.1f~%6.1fs %-7s %-10s flash=%-10s 亮%.2f 冲刺%.2f 呼吸%.1fs/%.2f %s" % (
            s["i"], s["t0"], s["t1"], s["color"], s["mode"], s["flash"],
            s.get("bright", 0.8), s.get("pulse", 0.9),
            s.get("breath_period", 3.0), s.get("breath_depth", 1.0),
            s.get("emotion", "")))


def flash_targets(feats, mode, fps, hz=3.0):
    # 算出哪些帧要打 function=3
    n = len(feats["beat"])
    beat = np.where(feats["beat"] > 0.5)[0]
    if mode == "on_beat":
        return beat
    if mode == "half":
        return beat[::2]
    if mode == "double":
        mid = [(int(x) + int(y)) // 2 for x, y in zip(beat[:-1], beat[1:])]
        return np.array(sorted(set(list(beat) + mid)), dtype=int)
    if mode == "continuous":
        step = max(1, int(fps / max(0.5, hz)))
        return np.arange(0, n, step)
    return np.array([], dtype=int)


def render_spec(spec, feats, fps, fams=None):
    # 把"每段配色 + 亮度 + 闪法"渲染成逐帧的颜色和 function
    fams = fams or FAMILIES
    n = len(feats["bass"])
    base = np.zeros((n, 3))
    bright = np.ones(n)
    pulse = np.full(n, 0.9)
    period = np.full(n, BREATH_PERIOD)
    depth = np.full(n, BREATH_DEPTH)
    breathe = np.zeros(n, dtype=bool)
    for s in spec:
        a = int(s["t0"] * fps)
        b = min(n, int(round(s["t1"] * fps)) + 1)
        base[a:b] = np.array(fams[s["color"]][0]) / 255.0
        bright[a:b] = s.get("bright", 0.8)
        pulse[a:b] = s.get("pulse", 0.9)
        period[a:b] = s.get("breath_period", BREATH_PERIOD)
        depth[a:b] = s.get("breath_depth", BREATH_DEPTH)
        if s["mode"] == "breathing":
            breathe[a:b] = True
    value = make_value(feats, fps, bright=bright, pulse=pulse,
                       period=period, depth=depth, breathe=breathe)

    col = base.copy()
    ftype = np.zeros(n, dtype=int)       # 0 color
    fun = np.zeros(n, dtype=int)

    # 段落开头做过渡：从上一段底色渐过来
    for k, s in enumerate(spec):
        a = int(s["t0"] * fps)
        g = min(n, a + int(GRADIENT_SEC * fps))
        if k > 0 and g > a:
            t = np.linspace(0, 1, g - a)[:, None]
            col[a:g] = base[a:g] * t + base[a - 1] * (1 - t)
            ftype[a:g] = 2               # gradient

    # 段落的模式
    for s in spec:
        a = int(s["t0"] * fps)
        b = min(n, int(round(s["t1"] * fps)) + 1)
        if s["mode"] == "breathing":
            ftype[a:b] = 1
        elif s["mode"] == "blackout":
            ftype[a:b] = 3
            col[a:b] = 0
        elif s["mode"] == "color":
            g = min(n, a + int(GRADIENT_SEC * fps))
            ftype[g:b] = 0               # 过渡之后才是纯色

    # 闪烁 + 鼓点上往点缀色偏一下
    for s in spec:
        a = int(s["t0"] * fps)
        b = min(n, int(round(s["t1"] * fps)) + 1)
        sel = flash_targets(feats, s["flash"], fps, s.get("flash_hz", 3.0))
        if s["flash"] != "off":
            acc = np.array(fams[s.get("accent", s["color"])][1]) / 255.0
            for j in sel:
                if a <= j < b:
                    fun[j] = 3
                    col[j] = 0.4 * base[j] + 0.6 * acc

    rgb = col * value[:, None]
    return {
        "r": rgb[:, 0], "g": rgb[:, 1], "b": rgb[:, 2],
        "beat": feats["beat"].astype(float), "ftype": ftype, "fun": fun,
    }


def plot_design(out, spec, png_path):
    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt
    fig, ax = plt.subplots(3, 1, figsize=(12, 8), sharex=True)
    t = np.arange(len(out["r"])) / OUT_FPS
    ax[0].plot(t, out["r"], "r", t, out["g"], "g", t, out["b"], "b")
    ax[0].set_title("rgb (10fps)")

    strip = np.zeros((1, len(t), 3))
    strip[0, :, 0] = out["r"]
    strip[0, :, 1] = out["g"]
    strip[0, :, 2] = out["b"]
    ax[1].imshow(strip, aspect="auto", extent=[t[0], t[-1], 0, 1])
    ax[1].set_yticks([])
    ax[1].set_title("color strip")

    bt = t[out["beat"] > 0.5]
    ft = t[out["fun"] > 0.5]
    ax[2].vlines(bt, 0, 1, color="r")
    ax[2].vlines(ft, 1, 2, color="k")
    ax[2].set_title("beat(red) / flash function(black)")
    ax[2].set_ylim(0, 2.2)
    for s in spec:
        for a in ax:
            a.axvline(s["t0"], color="gray", lw=0.4, alpha=0.5)
    plt.tight_layout()
    plt.savefig(png_path, dpi=100)
    plt.close(fig)


# ---------------- 4) 画图核对 ----------------
def plot_check(y, spec, freqs, feats, out_png):
    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt
    fig, ax = plt.subplots(3, 1, figsize=(12, 9))

    t = np.arange(len(y)) / SR
    ax[0].plot(t, y, linewidth=0.4)
    ax[0].set_title("waveform")

    S = 20 * np.log10(spec.T + 1e-9)
    ax[1].imshow(S, origin="lower", aspect="auto", cmap="magma",
                 extent=[0, len(y) / SR, freqs[0], freqs[-1]])
    ax[1].set_title("spectrogram")

    ft = frame_times(len(feats["flux"]))
    ax[2].plot(ft, feats["flux"], linewidth=0.8, label="flux")
    bidx = np.where(feats["beat"] == 1)[0]
    ax[2].vlines(ft[bidx], 0, feats["flux"][bidx], color="r", label="beat")
    ax[2].set_title("spectral flux + beats")
    ax[2].legend()

    plt.tight_layout()
    plt.savefig(out_png, dpi=100)
    plt.close(fig)


# ---------------- 6) 导出 11C3 协议帧 ----------------
# 新协议 0xD9: 灯效帧(8bit 色 + 灯效 + 时长); 老协议 0xD8: 9 路 4bit 灯帧。
# 校验都是 (0x96 + 前面字节和) & 0xFF, 见 433_协议手册.md。
def proto_cksum(fr):
    # fr 传进来时还不含校验字节, 所以整串相加
    return (0x96 + sum(fr)) & 0xFF


def enc_d9(r, g, b, dur_ms=OUT_MS, eff=0, motor=0, mode=0, target=0, bright=100):
    # [0xD9][flags][tgt_hi][tgt_lo][r][g][b][bright][motor][dur_lo][dur_hi][cksum]
    flags = ((mode & 3) << 6) | ((eff & 0x0F) << 2)
    fr = [0xD9, flags, (target >> 8) & 0xFF, target & 0xFF,
          r & 0xFF, g & 0xFF, b & 0xFF, bright & 0xFF, motor & 0xFF,
          dur_ms & 0xFF, (dur_ms >> 8) & 0xFF]
    fr.append(proto_cksum(fr))
    return bytes(fr)


def enc_d8(r4, g4, b4, func=0, phase=0):
    # [0xD8] + 9 路 x2B(功能4|R4|G4|B4 大端) + 相位 + 校验
    w = ((func & 0xF) << 12) | ((r4 & 0xF) << 8) | ((g4 & 0xF) << 4) | (b4 & 0xF)
    fr = [0xD8]
    for _ in range(9):
        fr += [(w >> 8) & 0xFF, w & 0xFF]
    fr.append(phase & 0xFF)
    fr.append(proto_cksum(fr))
    return bytes(fr)


# frame_type(color/breathing/gradient/blackout) -> 0xD9 灯效位
D9_EFFECT = {0: 0, 1: 1, 2: 7, 3: 0}


def write_proto_bin(path, out, fmt="d9", out_ms=OUT_MS, vib_level=0):
    # 整条灯效时间轴打包成帧序列, 丢给 433 发送端/场控器重放
    # vib_level>0 时鼓点帧带上震动(motor 字节 = 强度4|节奏4, 节奏0=抖一下)
    n = len(out["r"])
    buf = bytearray()
    ftype = out.get("ftype")
    beat = out.get("beat")
    for i in range(n):
        r8 = int(round(float(np.clip(out["r"][i], 0, 1)) * 255))
        g8 = int(round(float(np.clip(out["g"][i], 0, 1)) * 255))
        b8 = int(round(float(np.clip(out["b"][i], 0, 1)) * 255))
        ft = int(ftype[i]) if ftype is not None else 0
        if ft == 3:                                    # blackout -> 黑
            r8 = g8 = b8 = 0
        if fmt == "d8":
            buf += enc_d8(r8 * 15 // 255, g8 * 15 // 255, b8 * 15 // 255, 0, 0)
        else:
            mot = 0
            if vib_level > 0 and beat is not None and float(beat[i]) > 0.5:
                mot = (int(vib_level) & 0xF) << 4      # 鼓点抖一下
            buf += enc_d9(r8, g8, b8, out_ms, D9_EFFECT.get(ft, 0), mot)
    with open(path, "wb") as f:
        f.write(buf)


def emit_proto(base, out, argv):
    fmt = get_opt(argv, "--proto")
    if not fmt:
        return
    # --vib [1-15] 可选震动(默认关), 只对新协议 0xD9 生效
    vib = 0
    if "--vib" in argv:
        vib = 15
        i = argv.index("--vib")
        if i + 1 < len(argv):
            try:
                vib = int(argv[i + 1])
            except ValueError:
                pass
        vib = min(max(vib, 1), 15)
    for fm in (["d9", "d8"] if fmt == "both" else [fmt]):
        p = "%s_%d帧_%s.bin" % (base, len(out["r"]), fm)
        write_proto_bin(p, out, fm, vib_level=(vib if fm == "d9" else 0))
        tag = "(新 0xD9)" if fm == "d9" else "(老 0xD8)"
        extra = " 震动强度%d" % vib if (vib and fm == "d9") else ""
        print("协议帧写好了:", p, tag + extra)


# ---------------- main ----------------
def get_opt(argv, name, default=None):
    if name in argv:
        i = argv.index(name)
        if i + 1 < len(argv):
            return argv[i + 1]
    return default


def read_lyrics(arg):
    # --lyrics 既可以给文件路径，也可以直接给歌词文本
    if not arg:
        return ""
    if os.path.exists(arg):
        with open(arg, "r", encoding="utf-8", errors="ignore") as f:
            return f.read()
    return arg


def main():
    if len(sys.argv) < 2:
        print("用法: python audio_to_csv.py 歌曲.mp3 [A|B|C|D] [选项]")
        print("  A 节奏(默认)  B 情绪  C 低中高频直出")
        print("  D 设计模式：按段落频谱特征配色+定闪烁")
        print("选项(用在 D 后面):")
        print("  --llm              用 AI 设计（需设 LLM_API_KEY）")
        print("  --name 歌名        告诉 AI 歌名")
        print("  --colors \"#RRGGBB,#RRGGBB\"  手动指定风格色")
        print("  --image 图片       从图片取风格色")
        print("  --video 视频       从视频取风格色")
        print("  --lyrics 文件或文本  歌词(带[mm:ss]时间戳最佳)，给 AI 参考情绪")
        print("  --proto {d9|d8|both} 另外导出 11C3 协议帧 .bin (d9=新 8bit, d8=老 4bit)")
        print("  --vib [1-15]        新协议 0xD9 鼓点帧加震动(默认不加)")
        return

    path = sys.argv[1]
    mode = sys.argv[2] if len(sys.argv) > 2 and not sys.argv[2].startswith("-") else "A"
    if not os.path.exists(path):
        print("找不到文件:", path)
        return

    base = os.path.splitext(path)[0]
    png_path = base + ".lights.png"
    song_name = get_opt(sys.argv, "--name", os.path.basename(base))

    print("读音频...")
    y = load_audio(path)
    print("时长 %.1f 秒" % (len(y) / SR))

    print("提特征...")
    feats, spec, freqs, fps = extract_features(y)

    if mode.upper() == "D":
        # 风格色：手动 > 图片 > 视频 > 内置色系
        palette = None
        c = get_opt(sys.argv, "--colors")
        if c:
            palette = parse_colors(c)
        elif get_opt(sys.argv, "--image"):
            palette = palette_from_image(get_opt(sys.argv, "--image"))
        elif get_opt(sys.argv, "--video"):
            palette = palette_from_video(get_opt(sys.argv, "--video"))
        if palette:
            print("风格色:", ", ".join("#%02X%02X%02X" % p for p in palette))
        fams = build_families(palette)

        print("按频谱特征分段...")
        bounds = find_sections(feats, fps)
        secs = summarize_sections(feats, fps, bounds)
        print("分了 %d 段，歌名: %s" % (len(secs), song_name))

        lyr_text = read_lyrics(get_opt(sys.argv, "--lyrics"))
        lyrics = lyrics_for_sections(lyr_text, secs) if lyr_text else {}
        if lyrics:
            print("歌词: %d 段拿到歌词" % sum(1 for v in lyrics.values() if v))

        design = llm_spec(secs, fams, song_name, lyrics) if "--llm" in sys.argv else None
        if design is None:
            design = rule_spec(secs, fams)
            print("用规则版配色")
        print_spec(design)

        out = render_spec(design, feats, fps, fams)
        print("排到 %d fps..." % OUT_FPS)
        out = resample_to_fps(out)

        csv_path = "%s_%d帧.csv" % (base, len(out["r"]))
        write_luma_csv(csv_path, out)
        print("灯效表写好了:", csv_path)
        emit_proto(base, out, sys.argv)

        plot_design(out, design, png_path)
        print("图存到:", png_path)
        return

    names = {"A": "节奏", "B": "情绪", "C": "原始rgb"}
    print("上色，模式", mode, names.get(mode.upper(), ""))
    feats["r"], feats["g"], feats["b"] = map_colors(feats, mode, fps)

    print("打标签 + 排到 %d fps..." % OUT_FPS)
    feats["ftype"] = tag_frames(feats, fps)
    out = resample_to_fps(feats)

    csv_path = "%s_%d帧.csv" % (base, len(out["r"]))
    write_luma_csv(csv_path, out)
    print("灯效表写好了:", csv_path)
    emit_proto(base, out, sys.argv)

    plot_check(y, spec, freqs, feats, png_path)
    print("图存到:", png_path)


if __name__ == "__main__":
    main()
