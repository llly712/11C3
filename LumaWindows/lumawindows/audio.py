"""Cancellable offline lightdemo analysis. Audio remains on the local machine."""

from dataclasses import dataclass
from pathlib import Path

import numpy as np
import soundfile as sf

from . import lightdemo_local as legacy
from .protocol import rgb
from .score import Cue, LIMIT, Score, STANDARD


class Cancelled(Exception):
    pass


@dataclass(frozen=True)
class Analysis:
    path: str
    features: dict
    fps: float
    duration: float
    waveform: tuple
    beats: tuple
    bounds: tuple
    silence: np.ndarray
    beat_silence: np.ndarray


def analyse(path, cancelled=lambda: False, progress=lambda phase, done, total: None):
    def check(phase, done, total):
        if cancelled():
            raise Cancelled()
        progress(phase, done, total)

    path = Path(path)
    with sf.SoundFile(path) as source:
        sr, count = source.samplerate, source.frames
        if not count or count / sr * 10 > LIMIT:
            raise ValueError("音频为空或超过默认采样可生成的最大时长")
        y = np.empty(count, np.float32)
        for start in range(0, count, 65536):
            data = source.read(min(65536, count - start), dtype="float32", always_2d=True)
            if not len(data):
                raise ValueError("音频文件提前结束")
            y[start:start + len(data)] = data.mean(axis=1)
            check("解码音频", start + len(data), count)
    if not np.all(np.isfinite(y)):
        raise ValueError("音频包含无效采样")
    waveform = tuple(float(np.max(np.abs(part))) for part in np.array_split(y, min(900, len(y))))
    if sr != legacy.SR:
        from scipy.signal import resample
        check("重采样", 0, 0)
        y = resample(y, max(1, round(len(y) * legacy.SR / sr))).astype(np.float32)
    duration = count * 1000 / sr
    peak = float(np.max(np.abs(y)))
    if len(y) < legacy.FRAME:
        y = np.pad(y, (0, legacy.FRAME - len(y)))
    feats, _, _, fps = legacy.extract_features(y / max(peak, .01),
                                              progress=lambda done, total: check("分析频谱", done, total))
    check("识别节拍和段落", 0, 0)
    energy = np.array([np.max(np.abs(y[i:i + legacy.HOP]))
                       for i in range(0, len(y), legacy.HOP)])
    feature_count = len(feats["beat"])
    threshold = max(.0005, peak * .015)
    silence = energy[:feature_count] < threshold
    windows = np.lib.stride_tricks.sliding_window_view(energy, legacy.FRAME // legacy.HOP)
    beat_silence = windows[:feature_count].max(axis=1) < threshold
    feats["beat"][beat_silence] = 0
    bounds = legacy.find_sections(feats, fps) if len(feats["beat"]) >= 2 else [0, 0]
    return Analysis(str(path), feats, fps, duration, waveform,
                    tuple(float(i * 1000 / fps) for i in np.flatnonzero(feats["beat"])),
                    tuple(bounds), silence, beat_silence)


def generate(analysis, mode="A", theme="", intensity=100, gentle=True, step=100,
             track_count=10, palette=(), beat_every=4, low=0, high=100, offset=0,
             fade=False, lrc="", cancelled=lambda: False, progress=lambda phase, done, total: None,
             compatibility=False, sensitivity=100, motor=0, output_format="rgb", designer=None):
    if (mode not in "ABCD" or len(mode) != 1 or not 20 <= step <= 2000
            or not 0 <= low <= high <= 100 or not 0 <= intensity <= 100
            or not 1 <= beat_every <= 16 or not 1 <= track_count <= 10 or offset < 0
            or not 25 <= sensitivity <= 175 or not 0 <= motor <= 15
            or output_format not in ("rgb", "d8", "d9") or output_format == "d8" and motor):
        raise ValueError("生成参数超出范围")
    if cancelled():
        raise Cancelled()
    progress("生成灯光", 0, 0)
    feats = dict(analysis.features)
    beats = (feats["beat"].copy() if sensitivity == 100 else
             legacy.find_beats(feats["flux"], analysis.fps, k=2 - sensitivity / 100))
    beats[analysis.beat_silence] = 0
    feats["beat"] = beats
    section_labels = ()
    if mode == "D" or designer is not None:
        families = legacy.build_families([tuple(rgb(c)) for c in palette] or None)
        sections = legacy.summarize_sections(feats, analysis.fps, analysis.bounds)
        design = legacy.rule_spec(sections, families)
        if designer is not None and sections:
            progress("大模型正在设计灯光", 0, 0)
            design = designer(sections, families, design, legacy.lyrics_for_sections(lrc, sections) if lrc else {})
        if gentle:
            design = [dict(segment, flash="off") for segment in design]
        result = legacy.render_spec(design, feats, analysis.fps, families)
        section_labels = tuple((float(segment["t0"]) * 1000 + offset, segment.get("emotion") or f"段落 {i + 1}")
                               for i, segment in enumerate(design))
    else:
        colors = legacy.map_colors(feats, mode, analysis.fps, beats_per_color=beat_every)
        result = dict(zip(("r", "g", "b"), colors))
        result.update(beat=beats, ftype=legacy.tag_frames({**feats, **result}, analysis.fps))
    if lrc:
        section_labels += tuple((time * 1000 + offset, text) for time, text in legacy.parse_lrc(lrc))
    result = legacy.resample_to_fps(result, fps_out=1000 / step)
    count = len(result["r"]) if compatibility else max(1, round(np.ceil(analysis.duration / step)))
    if count > LIMIT:
        raise ValueError("采样超过 15 万帧，请增大采样间隔")
    mix = np.array(tuple(rgb(theme))) / 255 if theme else None
    cues = []
    labels = legacy.FRAME_TYPES
    for i in range(count):
        if i % 128 == 0:
            if cancelled():
                raise Cancelled()
            progress("生成灯光", i, count)
        j = min(i, len(result["r"]) - 1)
        color = np.array([result[c][j] for c in ("r", "g", "b")])
        if mix is not None:
            color = color * .55 + mix * np.max(color) * .45
        measured = min(len(analysis.silence) - 1, int((i + .5) * step * analysis.fps / 1000))
        silent = not compatibility and analysis.silence[measured]
        if silent:
            color[:] = 0
        else:
            color = color * intensity / 100
            peak = float(max(color))
            if peak:
                color *= min(max(peak, low / 100), high / 100) / peak
        effect = 0
        if not gentle and not silent:
            effect = int(result["fun"][j]) if "fun" in result else 3 if result["beat"][j] > .5 else 0
        packed = tuple(legacy.to4(x) * 17 if compatibility else int(round(np.clip(x, 0, 1) * 255))
                       for x in color)
        at = i * step
        duration = step if compatibility else min(step, analysis.duration - at)
        label = "blackout" if silent else labels.get(int(result["ftype"][j]), "color")
        cues.append(Cue(at + offset, duration, ((effect, *packed),) * track_count,
                        (1 << track_count) - 1 if fade else 0, (("frame_type", label),),
                        motor=motor if i == j and result["beat"][j] > .5 else 0))
    progress("生成灯光", count, count)
    return Score(Path(analysis.path).stem, tuple(cues), STANDARD if track_count == 10 else (),
                 audio=analysis.path, markers=tuple(sorted(section_labels)),
                 generation=(("mode", mode), ("theme", theme), ("intensity", intensity),
                             ("gentle", gentle), ("step", step), ("format", output_format)))
