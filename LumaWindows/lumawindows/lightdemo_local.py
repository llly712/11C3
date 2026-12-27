"""Local algorithms from 11c3-v2/tools/lightdemo/audio_to_csv.py."""

import numpy as np


SR = 22050


FRAME = 2048


HOP = 512


OUT_MS = 100


OUT_FPS = int(1000 / OUT_MS)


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


def extract_features(y, sr=SR, frame=FRAME, hop=HOP, keep_spec=False, progress=None):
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
        if progress is not None and i % 32 == 0:
            progress(i, n)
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


BASE_GLOW = 0.45


BREATH_PERIOD = 3.0


BREATH_DEPTH = 1.0


BREATH_LOW = 0.06


NO_BEAT_GAP = 1.5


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


def map_colors(feats, mode="A", fps=SR / HOP, beats_per_color=4):
    n = len(feats["bass"])
    value = make_value(feats, fps)

    if mode.upper() == "C":
        # C: 低/中/高频直接当 rgb（会一直变，只拿来对比）
        r, g, b = feats["bass"], feats["mid"], feats["high"]

    elif mode.upper() == "B":
        # B 情绪模式：颜色按 2 秒平均的谱质心慢慢走，亮度还是跟节奏
        from colorsys import hsv_to_rgb
        cent = move_avg(feats["cent"], int(2.0 * fps))
        h = np.clip(cent, 0, 1)
        s = np.full(n, 0.85)
        rgb = np.array([hsv_to_rgb(hue, saturation, level) for hue, saturation, level in zip(h, s, value)])
        r, g, b = rgb[:, 0], rgb[:, 1], rgb[:, 2]

    else:
        # A 节奏模式(默认)：颜色平时保持不变，每 4 拍才换一次，
        #   亮度跟着鼓点脉冲，这才是应援棒的手感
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


SEC_MIN = 6.0


SEC_SMOOTH = 0.5


GRADIENT_SEC = 1.5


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


def hex_to_rgb(s):
    s = s.strip().lstrip("#")
    return (int(s[0:2], 16), int(s[2:4], 16), int(s[4:6], 16))


def parse_colors(arg):
    # --colors "#FF0000,#00AAFF"
    return [hex_to_rgb(x) for x in arg.split(",") if x.strip()]


def palette_from_image(path, k=6):
    # 图片主色：中位切分
    from PIL import Image, ImageOps
    with Image.open(path) as original:
        im = ImageOps.exif_transpose(original).convert("RGB")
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


def monet_palette(colors):
    from colorsys import rgb_to_hls, hls_to_rgb

    result = []
    for color in colors:
        hue, light, saturation = rgb_to_hls(*(channel / 255 for channel in color))
        softened = hls_to_rgb(hue, .31 + .57 * light, .72 * saturation)
        result.append(tuple(round(channel * 255) for channel in softened))
    return tuple(dict.fromkeys(result))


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
