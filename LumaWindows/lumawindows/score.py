"""Editable score model and loss-aware CSV exchange."""

from bisect import bisect_right
from dataclasses import asdict, dataclass, replace
import csv
import json
import math
from pathlib import Path
from tempfile import NamedTemporaryFile

from .protocol import rgb

CHANNELS = tuple(f"ch{i}_{part}" for i in range(10) for part in ("function", "red", "green", "blue"))
CLASSIC = ("frame_time_ms", "duration_ms", *CHANNELS)
STANDARD = ("frame_id", "frame_type", "frame_time_ms", "frame_time_hhmmss", *CHANNELS,
            "padding", "checksum", "marker")
NATIVE = ("time_ms", "duration_ms", "fade_mask", "r", "g", "b", "function")
LIMIT = 150000
MAX_TIME = 86_400_000


@dataclass(frozen=True)
class Cue:
    at: float
    duration: float
    channels: tuple[tuple[int, int, int, int], ...]
    fade: int = 0
    extra: tuple[tuple[str, str], ...] = ()
    brightness: int = 100
    motor: int = 0
    motor_hold: bool = False

    def __post_init__(self):
        if not (math.isfinite(self.at) and math.isfinite(self.duration) and 0 <= self.at < self.end <= MAX_TIME):
            raise ValueError("片段时间无效")
        if not 1 <= len(self.channels) <= 10 or not 0 <= self.fade < 1 << len(self.channels):
            raise ValueError("片段通道无效")
        if not isinstance(self.brightness, int) or not 0 <= self.brightness <= 100:
            raise ValueError("片段亮度须为 0–100%")
        if not isinstance(self.motor, int) or not 0 <= self.motor <= 15:
            raise ValueError("振动强度须为 0–15")
        for function, *color in self.channels:
            if len(color) != 3 or not 0 <= function <= 15 or any(not 0 <= v <= 255 for v in color):
                raise ValueError("颜色或功能位超出范围")

    @property
    def end(self):
        return self.at + self.duration


@dataclass(frozen=True)
class Score:
    name: str
    cues: tuple[Cue, ...]
    header: tuple[str, ...] = ()
    audio: str = ""
    audio_offset: float = 0
    bpm: float = 120
    beat_offset: float = 0
    markers: tuple[tuple[float, str], ...] = ()
    generation: tuple[tuple[str, object], ...] = ()

    def __post_init__(self):
        if len(self.cues) > LIMIT or not self.name.strip():
            raise ValueError("灯谱名称无效或采样超过 15 万帧")
        if any(a.end > b.at + .001 for a, b in zip(self.cues, self.cues[1:])):
            raise ValueError("时间戳重复或片段重叠")
        if self.cues and any(len(c.channels) != len(self.cues[0].channels) for c in self.cues):
            raise ValueError("同一灯谱的通道数量必须一致")
        object.__setattr__(self, "times", tuple(c.at for c in self.cues))

    @property
    def duration(self):
        return self.cues[-1].end if self.cues else 0

    @property
    def track_count(self):
        return len(self.cues[0].channels) if self.cues else 1

    def index(self, at):
        return bisect_right(self.times, at) - 1

    def sample(self, at, track=0, *, raw=False):
        i = self.index(at)
        if i < 0 or not 0 <= track < self.track_count:
            return bytes(3)
        cue = self.cues[i]
        if at >= cue.end:
            return bytes(3)
        def color_of(item):
            level = 100 if raw else item.brightness
            return tuple(v * level / 100 for v in item.channels[track][1:])

        color = color_of(cue)
        if cue.fade & (1 << track) and i + 1 < len(self.cues):
            fraction = (at - cue.at) / cue.duration
            new = color_of(self.cues[i + 1])
            return bytes(round(a + (b - a) * fraction) for a, b in zip(color, new))
        return bytes(round(v) for v in color)


def edit_cues(score, cues):
    cursor, result = (score.cues[0].at if score.cues else 0.), []
    keep_gaps = len(cues) == len(score.cues)
    for index, cue in enumerate(cues):
        result.append(replace(cue, at=cursor))
        cursor += cue.duration
        if keep_gaps and index + 1 < len(cues):
            cursor += max(0., score.cues[index + 1].at - score.cues[index].end)
    return replace(score, cues=tuple(result))


def builtin_scores():
    themes = {
        "天依应援": ("66CCFF", "91DBFE", "E1F7FF", "45B1F2", "66CCFF"),
        "海蓝呼吸": ("04172E", "268CF0", "8AF5FF", "268CF0", "04172E"),
        "星河流动": ("242C7B", "514FBB", "96A9FF", "8F5EAB", "242C7B"),
        "樱花渐变": ("A4456C", "F9A6C6", "FFF0EF", "DD82AA", "A4456C"),
        "彩虹循环": ("F57578", "FFD986", "91DBAF", "66CCFF", "BB9AF5", "F57578"),
        "演唱会节拍": ("3279CB", "8EC9F2", "C1A2E9", "3279CB", "66CCFF"),
    }
    return tuple(Score(name, tuple(Cue(i * 1200, 1200, ((0, *rgb(color)),),
                                       int(name != "演唱会节拍"))
                                  for i, color in enumerate(colors))) for name, colors in themes.items())


def read_csv(path):
    path = Path(path)
    with path.open(encoding="utf-8-sig", newline="") as stream:
        sample = stream.readline()
        if not sample:
            raise ValueError("CSV 文件为空")
        separator = max((",", "\t", ";"), key=sample.count)
        stream.seek(0)
        reader = csv.reader(stream, delimiter=separator, strict=True)
        first = next(reader)
        try:
            float(first[0])
            numeric = True
        except (IndexError, ValueError):
            numeric = False
        if numeric:
            stream.seek(0)
            first = ["time_ms", "r", "g", "b"]
        header = tuple(key.strip().lower() for key in first)
        if len(set(header)) != len(header):
            raise ValueError("CSV 存在重复列名")
        ts = next((key for key in ("time_ms", "frame_time_ms", "ms", "time", "t", "timestamp",
                                   "time_s", "seconds", "时间", "时间戳") if key in header), None)
        if not ts:
            raise ValueError("CSV 缺少时间戳")
        tracks = [i for i in range(10) if f"ch{i}_red" in header]
        if tracks and (tracks != list(range(len(tracks))) or
                       not all(key in header for key in CHANNELS[:4 * len(tracks)])):
            raise ValueError("多通道列缺失或编号不连续")
        used = {ts, "duration", "duration_ms", "fade_mask", "brightness_pct", "motor_level", "motor_hold",
                "protocol", "frame_hex"}
        rgb_columns = tuple(next((item for item in names if item in header), names[0])
                            for names in (("r", "red", "红"), ("g", "green", "绿"), ("b", "blue", "蓝")))
        hex_col = next((key for key in ("color", "rgb", "hex", "颜色") if key in header), None)
        used.update(CHANNELS[:4 * len(tracks)] if tracks else
                    ("function", hex_col) if hex_col else ("function", *rgb_columns))
        rows = []
        formats = set()
        for line, row in enumerate(reader, 1 if numeric else 2):
            if not row or not any(row):
                continue
            if len(rows) >= LIMIT or len(row) != len(header):
                raise ValueError(f"第 {line} 行数据列数不匹配或文件太大")
            cols = dict(zip(header, (value.strip() for value in row)))
            formats.add(cols.get("protocol", "").lower())
            try:
                at = float(cols[ts]) * (1000 if ts in ("time_s", "seconds") else 1)
                duration = float(cols.get("duration_ms", cols.get("duration", "0")) or 0)
                fade = int(cols.get("fade_mask", "0") or 0)
                if tracks:
                    channels = tuple((int(cols[f"ch{i}_function"]),
                                      *(int(cols[f"ch{i}_{part}"]) * 17 for part in ("red", "green", "blue")))
                                     for i in tracks)
                else:
                    color = rgb(cols[hex_col]) if hex_col else tuple(int(cols[key]) for key in rgb_columns)
                    channels = ((int(cols.get("function", 0)), *color),)
                extra = tuple((key, value) for key, value in cols.items() if key not in used)
                rows.append((at, duration, channels, fade, extra, int(cols.get("brightness_pct", "100") or 100),
                             int(cols.get("motor_level", "0") or 0), bool(int(cols.get("motor_hold", "0") or 0))))
            except (ValueError, KeyError) as exc:
                raise ValueError(f"第 {line} 行时间、颜色或功能位无效") from exc
    if not rows:
        raise ValueError("CSV 没有灯光帧")
    rows.sort(key=lambda row: row[0])
    tail = rows[-1][0] - rows[-2][0] if len(rows) > 1 else 100
    cues = tuple(Cue(at, duration or (rows[i + 1][0] - at if i + 1 < len(rows) else tail), channels,
                     fade, extra, bright, motor, hold)
                 for i, (at, duration, channels, fade, extra, bright, motor, hold) in enumerate(rows))
    format_name = formats.pop() if len(formats) == 1 else ""
    original = header if tracks and "frame_hex" not in header else ()
    return Score(path.stem, cues, original,
                 generation=(("source", "csv"), ("format", format_name if format_name in ("d8", "d9") else "rgb")))


def export_issues(score, mode):
    warnings = []
    if mode in ("d8", "d9"):
        if mode == "d8" and any(cue.motor for cue in score.cues):
            warnings.append("D8 帧不含马达；需要震动请选择 D9")
        if mode == "d8":
            warnings.append("D8 使用前九路及 4 位色值；不足九路以第一路补齐")
        if mode == "d9" and score.track_count > 1:
            warnings.append("D9 使用当前选中的通道，导出目标为全员")
        if mode == "d9" and any(cue.duration > 65535 for cue in score.cues):
            warnings.append("D9 帧时长最长 65535 ms，CSV 保留原始片段时长")
        if any(cue.fade for cue in score.cues):
            warnings.append("空口帧 CSV 保留每段起点颜色")
        return warnings
    if mode != "rgb" and any(cue.motor for cue in score.cues):
        warnings.append("此格式会省略马达；使用 RGB 或 D9 可保留")
    if mode == "rgb" and score.track_count > 1:
        warnings.append("普通 RGB CSV 只保留所选通道")
    if mode != "rgb":
        if any(cue.brightness != 100 for cue in score.cues):
            warnings.append("此格式会把片段亮度合入色值")
        if score.track_count != 10:
            warnings.append("十通道格式会用第一个通道补齐")
        if any(value % 17 for cue in score.cues for channel in cue.channels for value in channel[1:]):
            warnings.append("RGB 将量化为 4 位")
        if mode == "47" or mode == "original" and score.header and "duration_ms" not in score.header:
            warnings.append("此格式由相邻时间戳推算时长，无法独立保存最后一段时长")
        if any(cue.fade for cue in score.cues) and (mode != "original" or "fade_mask" not in score.header):
            warnings.append("此格式没有渐变字段，保留当前色点")
    if (mode != "original" and any(cue.extra for cue in score.cues)):
        warnings.append("原文件附加列会按所选格式重新生成或省略")
    if mode == "original" and any(dict(cue.extra).get("checksum", "0") != "0" for cue in score.cues):
        warnings.append("沿用原文件的校验列文本，编辑后如需专用校验请用原设备工具重新生成")
    if any(ch[0] for cue in score.cues for ch in cue.channels):
        warnings.append("功能位保留在 CSV，实时灯光发送按常亮颜色处理")
    return warnings


def write_csv(path, score, mode="rgb", track=0):
    if mode in ("d8", "d9"):
        from .radio import encode_d8_air, encode_d9_air
        with Path(path).open("w", encoding="utf-8", newline="") as stream:
            writer = csv.writer(stream)
            columns = NATIVE if mode == "d9" else ("time_ms", "duration_ms", "fade_mask", *CHANNELS[:36])
            header = (*columns, "brightness_pct", "motor_level", "motor_hold", "protocol", "frame_hex")
            writer.writerow(header)
            for cue in score.cues:
                effect, r, g, b = cue.channels[track]
                if mode == "d9":
                    motor = cue.motor
                    hold = bool(motor and cue.motor_hold)
                    frame = encode_d9_air(bytes((r, g, b)).hex() if cue.brightness else "000000",
                                          brightness=cue.brightness or 1, motor=motor, follow=hold,
                                          duration=min(65535, max(1, round(cue.duration))))
                    row = ((cue.fade >> track) & 1, r, g, b, effect, cue.brightness, motor, int(hold))
                else:
                    frame = encode_d8_air(tuple((fn, *(round(v * cue.brightness / 100) for v in color))
                                                for fn, *color in cue.channels))
                    fields = []
                    for first, second in zip(frame[1:19:2], frame[2:19:2]):
                        fields.extend((first >> 4, first & 15, second >> 4, second & 15))
                    row = (cue.fade & 511, *fields, 100, 0, 0)
                writer.writerow((cue.at, cue.duration, *row, mode.upper(), frame.hex(" ").upper()))
        return
    if mode not in ("rgb", "42", "47", "original"):
        raise ValueError("未知导出格式")
    header = {"rgb": NATIVE, "42": CLASSIC, "47": STANDARD, "original": score.header or STANDARD}[mode]
    if mode == "rgb" and any(cue.brightness != 100 for cue in score.cues):
        header = (*header, "brightness_pct")
    if mode == "rgb" and any(cue.motor for cue in score.cues):
        header = (*header, "motor_level", "motor_hold")
    with Path(path).open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=header, extrasaction="ignore")
        writer.writeheader()
        for i, cue in enumerate(score.cues):
            fields = dict(cue.extra if mode == "original" else ())
            function, r, g, b = cue.channels[track]
            level = 100 if "brightness_pct" in header else cue.brightness
            fields.setdefault("frame_id", i + 1)
            fields.setdefault("frame_type", "color")
            fields.setdefault("frame_time_hhmmss", "0")
            fields.setdefault("marker", "Start" if i == 0 else ("End" if i == len(score.cues) - 1 else ""))
            fields.setdefault("padding", "0")
            fields.setdefault("checksum", "0")
            fields.update(frame_time_ms=format(cue.at, ".15g"), time_ms=format(cue.at, ".15g"),
                          duration_ms=format(cue.duration, ".15g"), fade_mask=cue.fade if mode == "original"
                          else (cue.fade >> track) & 1, function=function, r=r, g=g, b=b,
                          brightness_pct=cue.brightness, motor_level=cue.motor, motor_hold=int(cue.motor_hold))
            for ch in range(10):
                effect, *color = cue.channels[ch] if ch < len(cue.channels) else cue.channels[0]
                fields.update(zip(CHANNELS[4 * ch:4 * ch + 4], (effect, *(round(v * level / 1700) for v in color))))
            writer.writerow(fields)


def save_project(path, score):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    with NamedTemporaryFile("w", encoding="utf-8", dir=path.parent, delete=False) as stream:
        temp = Path(stream.name)
        try:
            json.dump({"version": 1, **asdict(score)}, stream, ensure_ascii=False)
        except Exception:
            stream.close()
            temp.unlink(missing_ok=True)
            raise
    try:
        temp.replace(path)
    finally:
        temp.unlink(missing_ok=True)


def load_project(path):
    data = json.loads(Path(path).read_text(encoding="utf-8"))
    if data.pop("version", None) != 1:
        raise ValueError("工程版本不支持")
    cues = tuple(Cue(item["at"], item["duration"], tuple(map(tuple, item["channels"])),
                     item["fade"], tuple(map(tuple, item["extra"])), item.get("brightness", 100),
                     item.get("motor", 0), item.get("motor_hold", False)) for item in data.pop("cues"))
    for key in ("header", "markers", "generation"):
        data[key] = tuple(tuple(value) if isinstance(value, list) else value for value in data[key])
    return Score(cues=cues, **data)
