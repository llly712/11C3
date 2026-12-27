"""Qt bridge, local storage and Windows entry point."""

import argparse
import asyncio
import codecs
from collections import deque
from concurrent.futures import CancelledError, ThreadPoolExecutor
from dataclasses import replace
from datetime import datetime
import logging
from logging.handlers import RotatingFileHandler
import os
from pathlib import Path
import re
import sys
import threading
import time

from PySide6.QtCore import QObject, Property, QSettings, Qt, QTimer, QUrl, Signal, Slot
from PySide6.QtGui import QFont, QIcon
from PySide6.QtMultimedia import QAudioOutput, QMediaPlayer
from PySide6.QtQml import QQmlApplicationEngine
from PySide6.QtQuickControls2 import QQuickStyle
from PySide6.QtWidgets import QApplication, QFileDialog

from . import debug
from .channels import SerialChannel
from .engine import Device, Engine
from .protocol import Target, WHITE, rgb, rgb_diagnostics, D9_EFFECTS, STICK_EFFECTS
from .score import Cue, Score, builtin_scores, edit_cues, export_issues, load_project, read_csv, save_project, write_csv
from .settings import GROUPS, SETTINGS

LOG = logging.getLogger(__name__)
BASE = Path(__file__).resolve().parent


def app_data():
    return Path(os.environ.get("APPDATA", str(Path.home()))) / "LumaWindows"


def reduced_motion():
    import ctypes
    enabled = ctypes.c_int(1)
    if sys.platform == "win32":
        ctypes.windll.user32.SystemParametersInfoW(0x1042, 0, ctypes.byref(enabled), 0)
    return not enabled.value


class Worker:
    def __init__(self, event):
        self.loop = asyncio.new_event_loop()
        self.engine = Engine(event)
        self.thread = threading.Thread(target=self.run, name="Luma I/O", daemon=True)
        self.thread.start()

    def run(self):
        asyncio.set_event_loop(self.loop)
        self.loop.run_forever()
        self.loop.run_until_complete(self.loop.shutdown_default_executor())
        self.loop.close()

    def submit(self, coro):
        return asyncio.run_coroutine_threadsafe(coro, self.loop)

    def close(self):
        try:
            self.submit(self.engine.disconnect()).result(5)
        except Exception:
            LOG.exception("Device shutdown")
        self.loop.call_soon_threadsafe(self.loop.stop)
        self.thread.join(2)


class Controller(QObject):
    transfer = Signal(str, object)
    changed = Signal()
    catalogChanged = Signal()
    timelineChanged = Signal()
    positionChanged = Signal()
    trafficChanged = Signal()
    appearanceChanged = Signal()
    rainbowResult = Signal(bool)

    def __init__(self, data_path):
        super().__init__()
        self.path = data_path
        self.prefs = QSettings(str(self.path / "preferences.ini"), QSettings.IniFormat)
        self.transfer.connect(self.receive, Qt.ConnectionType.QueuedConnection)
        self.worker = Worker(self.transfer.emit)
        self.engine = self.worker.engine
        self.pool = ThreadPoolExecutor(max_workers=1, thread_name_prefix="Luma files")
        self.devices = [Device("simulation", "stick", "模拟荧光棒"),
                        Device("simulation", "transmitter", "模拟发射板")]
        self.v = {"connected": False, "role": "stick", "name": "连接设备", "status": "选择设备或打开模拟器",
                  "message": "", "scan": "", "on": False, "color": "#66CCFF", "brightness": 72,
                  "effect": 0, "remote": False, "boardState": "", "effectSlot": 0, "board": "",
                  "network": "", "settingRows": [], "settingGroup": "灯光", "info": {},
                  "groups": list(GROUPS), "whiteNames": list(WHITE), "favorites": self.prefs.value("colors", [], list),
                  "recents": self.prefs.value("recentColors", [], list), "playing": False,
                  "position": 0., "preview": "#66CCFF", "analysis": "", "progress": 0.,
                  "working": False, "theme": self.prefs.value("theme", "system"), "debugState": "",
                  "lastLabel": self.prefs.value("lastLabel", ""), "issue": "", "waveform": [],
                  "history": [], "debugFavorites": [],
                  "motion": self.prefs.value("motion", "system")}
        self.samples = builtin_scores()
        self.products = sorted((self.path / "scores").glob("*.luma"))
        self.current = self.samples[0]
        self.position = 0.
        self.selected = 0
        self.track = 0
        self.selection = {0}
        self.undo_stack, self.redo_stack = deque(maxlen=50), deque(maxlen=50)
        self.clip = ()
        self.target = Target(0)
        self.duration, self.vibrate = 0, 0
        self.analysis_cache = None
        self.analysis_key = None
        self.audio_cancel = threading.Event()
        self.debug_channel = None
        self.log_cursor = None
        self.log_paused = False
        self.last_import = ""
        self.debug_rows = []
        self.debug_summary = ""
        self.seek_play = None
        self.play_options = None
        self.audio_enabled = True
        self.audio_output = QAudioOutput(self)
        self.media = QMediaPlayer(self)
        self.media.setAudioOutput(self.audio_output)
        self.media.mediaStatusChanged.connect(self.media_status)
        self.audio_seek = None
        self.debug_poll = QTimer(self)
        self.debug_poll.setInterval(180)
        self.debug_poll.timeout.connect(self.pull_traffic)
        self.draft_timer = QTimer(self)
        self.draft_timer.setInterval(500)
        self.draft_timer.setSingleShot(True)
        self.draft_timer.timeout.connect(self.recover_save)
        self.motion_poll = QTimer(self)
        self.motion_poll.setInterval(3000)
        self.motion_poll.timeout.connect(self.check_motion)
        self.motion_poll.start()
        self._reduced = reduced_motion()
        self.draft = self.path / "draft.luma"
        if self.draft.is_file():
            try:
                self.current = load_project(self.draft)
                self.v["message"] = "已恢复上次编辑草稿"
            except (OSError, ValueError):
                LOG.exception("Draft recovery failed")
        QApplication.instance().styleHints().colorSchemeChanged.connect(self.appearanceChanged)

    @Property("QVariantMap", notify=changed)
    def state(self):
        return self.v

    @Property("QVariantList", notify=catalogChanged)
    def deviceRows(self):
        labels = {"serial": "USB", "ble": "蓝牙", "simulation": "模拟", "wifi": "Wi-Fi"}
        return [{"name": d.name, "kind": labels[d.kind], "role": d.role, "detail": d.detail,
                 "selected": self.v.get("lastLabel") == d.name + " · " + labels[d.kind]} for d in self.devices]

    @Property(bool, notify=appearanceChanged)
    def dark(self):
        theme = self.v["theme"]
        return theme == "dark" or theme == "system" and QApplication.instance().styleHints().colorScheme() == Qt.ColorScheme.Dark

    @Property(bool, notify=appearanceChanged)
    def reduceMotion(self):
        return self.v["motion"] == "off" or self.v["motion"] == "system" and self._reduced

    @Property("QVariantMap", notify=timelineChanged)
    def score(self):
        return {"name": self.current.name, "duration": self.current.duration, "count": len(self.current.cues),
                "tracks": self.current.track_count, "track": self.track, "selected": self.selected,
                "audio": self.current.audio, "offset": self.current.audio_offset, "bpm": self.current.bpm,
                "beatOffset": self.current.beat_offset, "selection": list(self.selection),
                "markers": [{"at": at, "name": title} for at, title in self.current.markers],
                "exportFormat": dict(self.current.generation).get("format", "rgb"),
                "undo": bool(self.undo_stack), "redo": bool(self.redo_stack)}

    @Property("QVariantList", notify=timelineChanged)
    def library(self):
        return [s.name for s in self.samples] + [p.stem for p in self.products]

    @Property(float, notify=positionChanged)
    def playhead(self):
        return self.position

    @Property("QVariantList", notify=trafficChanged)
    def traffic(self):
        return self.debug_rows

    @Property(str, notify=trafficChanged)
    def trafficSummary(self):
        return self.debug_summary

    def check_motion(self):
        value = reduced_motion()
        if value != self._reduced:
            self._reduced = value
            self.appearanceChanged.emit()

    @Slot(result=float)
    def monotonicMs(self):
        return time.perf_counter() * 1000

    def update(self, **values):
        self.v.update(values)
        self.changed.emit()

    @Slot(str, object)
    def receive(self, key, value):
        if key == "devices":
            self.devices = value
            self.catalogChanged.emit()
        elif key == "connected":
            device, state = value
            label = device.name + " · " + {"serial": "USB", "ble": "蓝牙", "simulation": "模拟", "wifi": "Wi-Fi"}[device.kind]
            self.prefs.setValue("lastLabel", label)
            self.target = Target(0)
            self.update(name=device.name, role=device.role, connected=True, status="已连接 · " + label.split(" · ")[-1],
                        lastLabel=label, kind=device.kind, rssi=device.rssi, settingRows=[], info={},
                        effects=list(STICK_EFFECTS if device.role == "stick" else D9_EFFECTS), targetMode=0,
                        bssid={}, bumps=[],
                        effect=0, on=False, brightness=72, remote=False, effectSlot=0, message="")
            self.update(**state)
        elif key == "disconnected":
            self.update(connected=False, on=False, status=value, settingRows=[], info={}, rssi=None,
                        battery=None, version=None, boardState="", network="", debugState="", bssid={}, bumps=[])
        elif key == "stage":
            self.update(status=value)
        elif key == "connectFailed":
            self.update(status="连接失败", message=value, connected=False)
        elif key == "state":
            self.update(**value)
        elif key == "position":
            self.position = value
            self.positionChanged.emit()
            if self.v["playing"] and self.media.source().isValid() and self.audio_enabled:
                target = self.position - self.current.audio_offset
                if target >= 0 and self.media.duration() > target:
                    if self.media.playbackState() != QMediaPlayer.PlayingState:
                        if self.media.mediaStatus() in (QMediaPlayer.LoadedMedia, QMediaPlayer.BufferedMedia):
                            self.media.setPosition(int(target))
                            self.media.play()
                    elif abs(self.media.position() - target) > 260:
                        self.media.setPosition(int(target))
                elif target < 0:
                    self.media.pause()
        elif key == "playing":
            self.update(playing=value)
            if not value:
                self.media.pause()
        elif key == "settings":
            group, rows = value
            if self.v["connected"] and group == self.v["settingGroup"]:
                self.update(settingRows=rows)
        elif key == "setting":
            number, confirmed = value
            rows = [dict(item, value=confirmed) if item["key"] == number else item for item in self.v["settingRows"]]
            self.update(settingRows=rows, message="✓ 已回读确认")
        elif key == "rainbow":
            self.rainbowResult.emit(value)
        elif key == "jobProgress":
            phase, done, total = value
            self.update(analysis=phase, progress=done / total if total else -1.)
        elif key == "jobDone":
            analysis, score, selected_only = value
            self.update(working=False, analysis="已生成", progress=1., waveform=list(analysis.waveform))
            if selected_only and self.selection:
                self.replace_selection(score)
            else:
                self.set_score(score)
        elif key == "jobError":
            self.update(working=False, analysis=value, message=value)
        elif key == "traffic":
            rows, self.debug_summary = value
            if not self.log_paused:
                self.debug_rows = rows
            self.trafficChanged.emit()
        else:
            self.update(**{key: value})

    def submit(self, coro, error_key="message"):
        future = self.worker.submit(coro)

        def finish(result):
            try:
                result.result()
            except CancelledError:
                pass
            except Exception as error:
                message = str(error) or ("操作超时" if isinstance(error, TimeoutError) else type(error).__name__)
                LOG.info("%s: %s", type(error).__name__, message)
                self.transfer.emit(error_key, message)
        future.add_done_callback(finish)
        return future

    @Slot(bool)
    def previewAudio(self, active):
        self.audio_enabled = active
        if not active:
            self.media.stop()

    def media_status(self, status):
        if status in (QMediaPlayer.LoadedMedia, QMediaPlayer.BufferedMedia) and self.audio_seek is not None:
            position, self.audio_seek = self.audio_seek, None
            if position >= 0:
                self.media.setPosition(round(position))
                if self.v["playing"]:
                    self.media.play()

    @Slot()
    def scan(self):
        self.update(scan="枚举端口")
        self.submit(self.engine.scan())

    @Slot(int, str)
    def connectDevice(self, index, role):
        if not 0 <= index < len(self.devices):
            return
        device = self.devices[index]
        self.submit(self.engine.connect(replace(device, role=device.role or role)), "connectFailed")

    @Slot(str, str)
    def connectWifi(self, host, code):
        self.submit(self.engine.connect(Device("wifi", "transmitter", "11C3 发射板", host.strip()), code),
                    "connectFailed")

    @Slot()
    def disconnect(self):
        self.submit(self.engine.disconnect())

    @Slot(int, str, int, int)
    def setTarget(self, mode, value, duration, motor):
        try:
            if mode == 2 and not re.fullmatch(r"[0-9A-Fa-f]{4}", value.strip()):
                raise ValueError("请填写地址末四位十六进制")
            self.target = Target(mode, int(value, 16 if mode == 2 else 10) if mode else 0)
            if not 0 <= duration <= 65535 or not 0 <= motor <= 15:
                raise ValueError("发射时长或振动超出范围")
        except ValueError as error:
            self.update(message=str(error), targetInvalid=True)
        else:
            self.duration, self.vibrate = duration, motor
            self.update(targetInvalid=False, targetMode=mode, message="目标已设置")

    @Slot(str, int)
    def operate(self, action, level):
        if self.v.get("targetInvalid") and self.v["role"] == "transmitter":
            return
        effect = level if action == "effect" else self.v["effect"]
        if action == "effect" and effect == self.v["effect"]:
            return
        if not self.v["connected"] or self.v["role"] == "transmitter" and not self.v["on"] and action != "power":
            self.update(**({"effect": effect} if action == "effect" else {"brightness": level}
                           if action == "brightness" else {"on": False}))
            if self.v["connected"] and action == "brightness":
                self.submit(self.stage_brightness(level))
            return
        self.submit(self.engine.output(action, level, self.v["color"], effect, self.target,
                                       self.duration, self.vibrate if action == "power" else 0))

    async def stage_brightness(self, level):
        self.engine.update({"brightness": level})

    @Slot(str, bool, bool)
    def chooseColor(self, color, final, convert=False):
        try:
            normalized = "#" + rgb(color).hex().upper()
        except ValueError as error:
            self.update(message=str(error))
            return
        self.update(color=normalized)
        if final:
            recents = list(dict.fromkeys([normalized, *self.v["recents"]]))[:8]
            self.prefs.setValue("recentColors", recents)
            self.update(recents=recents)
        if not self.v["connected"] or self.v.get("targetInvalid"):
            return
        effect = self.v["effect"]
        if self.v["role"] == "stick" and effect:
            if final:
                self.submit(self.engine.output("color", 0, normalized, effect, self.target,
                                               self.duration, 0, self.v["effectSlot"], convert))
        else:
            self.submit(self.engine.queue_color(normalized, self.target, self.duration))

    @Slot(int)
    def selectColorPoint(self, index):
        self.update(effectSlot=index)

    @Slot()
    def checkRainbow(self):
        async def read():
            async with self.engine.operations:
                value = await self.engine.require("stick").get(0x3B)
                self.transfer.emit("rainbow", len(value) == 16 and value[3] == 0)
        self.submit(read())

    @Slot()
    def favoriteColor(self):
        color = self.v["color"]
        values = [item for item in self.v["favorites"] if item != color]
        if color not in self.v["favorites"]:
            values.insert(0, color)
        self.prefs.setValue("colors", values[:16])
        self.update(favorites=values[:16], message="已更新收藏")

    @Slot()
    def releaseRF(self):
        self.submit(self.engine.release())

    @Slot(str)
    def readSettings(self, group):
        if group not in GROUPS:
            return
        self.update(settingGroup=group, settingRows=[])
        self.submit(self.engine.settings(GROUPS[group], group))

    @Slot(str)
    def stickWireless(self, action):
        self.submit(self.engine.stick_wireless(action))

    @Slot(int, str, str)
    def saveSetting(self, key, draft, old):
        setting = SETTINGS.get(key)
        if setting:
            self.submit(self.engine.save_setting(setting, draft, old))

    @Slot(str)
    def white(self, label):
        row = next((item for item in self.v["settingRows"] if item["key"] == 0x39), None)
        if row and label in WHITE:
            self.saveSetting(0x39, WHITE[label], row["value"])

    @Slot(str)
    def stickInformation(self, action):
        self.submit(self.engine.stick_info(action))

    @Slot(bool)
    def motor(self, on):
        self.submit(self.engine.motor(on))

    @Slot(str)
    def boardCommand(self, command):
        self.submit(self.engine.manage_board(command))

    @Slot(int, str, str, str)
    def configureNetwork(self, mode, ssid, password, code):
        self.submit(self.engine.network(mode, ssid, password, code))

    @Slot(str, str)
    def appearance(self, theme, motion):
        self.prefs.setValue("theme", theme)
        self.prefs.setValue("motion", motion)
        self.update(theme=theme, motion=motion)
        self.appearanceChanged.emit()

    def set_score(self, score, selected=0, record=True):
        if record:
            self.undo_stack.append((self.current, self.selected, set(self.selection), self.track))
            self.redo_stack.clear()
        self.current = score
        self.selected = min(max(0, selected), len(score.cues) - 1)
        self.selection = {self.selected} if self.selected >= 0 else set()
        self.track = min(self.track, score.track_count - 1)
        self.timelineChanged.emit()
        self.draft_timer.start()

    def recover_save(self):
        score = self.current
        self.pool.submit(save_project, self.draft, score)

    @Slot(int, bool)
    def selectCue(self, index, extend=False):
        if not 0 <= index < len(self.current.cues):
            return
        self.selected = index
        if extend:
            self.selection.symmetric_difference_update({index})
        else:
            self.selection = {index}
        self.timelineChanged.emit()
        self.seek(self.current.cues[index].at)

    @Slot(int)
    def selectTrack(self, track):
        if 0 <= track < self.current.track_count:
            self.track = track
            self.timelineChanged.emit()

    @Slot(float, float)
    def selectRange(self, lo, hi):
        self.selection = {i for i, cue in enumerate(self.current.cues) if cue.end > lo and cue.at < hi}
        if self.selection:
            self.selected = min(self.selection)
        self.timelineChanged.emit()

    @Slot(int, result="QVariantMap")
    def cue(self, index):
        if not 0 <= index < len(self.current.cues):
            return {}
        item = self.current.cues[index]
        channel = item.channels[self.track]
        return {"at": item.at, "length": item.duration, "color": "#" + bytes(channel[1:]).hex().upper(),
                "fade": bool(item.fade & 1 << self.track), "function": channel[0], "brightness": item.brightness,
                "motor": item.motor, "motorHold": item.motor_hold}

    @Slot(float, float, int, int, result="QVariantList")
    def samplesIn(self, start, end, max_count, track):
        if not self.current.cues or start >= end or max_count < 1 or not 0 <= track < self.current.track_count:
            return []
        lo = max(0, self.current.index(start))
        hi = min(len(self.current.cues), self.current.index(end) + 1)
        group = max(1, (hi - lo + max_count - 1) // max_count)
        rows = []
        for i in range(lo, hi, group):
            item = self.current.cues[i]
            tail = self.current.cues[min(hi - 1, i + group - 1)]
            color = "#" + bytes(item.channels[track][1:]).hex().upper()
            rows.append({"index": i, "at": item.at, "length": tail.end - item.at,
                         "color": color, "active": i in self.selection,
                         "fade": bool(item.fade & 1 << track), "aggregate": tail is not item})
        return rows

    @Slot(int)
    def loadScore(self, index):
        self.stop(True)
        try:
            score = self.samples[index] if index < len(self.samples) else load_project(self.products[index - len(self.samples)])
            self.set_score(score)
            self.update(waveform=[])
        except (ValueError, OSError, IndexError) as error:
            self.update(message=str(error))

    @Slot(int)
    def deleteScore(self, index):
        if len(self.samples) <= index < len(self.samples) + len(self.products):
            path = self.products[index - len(self.samples)]
            try:
                path.unlink()
                self.products.remove(path)
                self.timelineChanged.emit()
            except OSError as error:
                self.update(message=str(error))

    @Slot()
    def createScore(self):
        self.stop(True)
        self.set_score(Score("未命名灯谱", (Cue(0, 1000, ((0, *rgb(self.v["color"])),)),)))
        self.update(waveform=[])

    @Slot(str)
    def importPath(self, name=""):
        file = QUrl(name).toLocalFile() if name.startswith("file:") else name
        if not file:
            file, _ = QFileDialog.getOpenFileName(None, "导入灯谱", "", "灯谱 (*.csv *.luma)")
        if not file:
            return
        try:
            score = load_project(file) if file.lower().endswith(".luma") else read_csv(file)
            self.last_import = file
            self.stop(True)
            self.set_score(score)
            self.update(waveform=[], message="已导入灯谱")
        except (ValueError, OSError) as error:
            self.update(message=str(error))

    @Slot(str, bool)
    def saveScore(self, name, copy=False):
        cleaned = re.sub(r'[<>:"/\\|?*\x00-\x1f]', "_", name).strip(" .")[:90]
        if not cleaned:
            self.update(message="请输入灯谱名称")
            return
        if re.fullmatch(r"(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\..*)?", cleaned, re.I):
            cleaned = "_" + cleaned
        path = self.path / "scores" / (cleaned + ".luma")
        if copy or any(s.name == cleaned for s in self.samples):
            cleaned += " 副本"
            path = path.with_name(cleaned + ".luma")
            counter = 2
            while path.exists():
                path = path.with_name(f"{cleaned} {counter}.luma")
                counter += 1
        try:
            score = replace(self.current, name=path.stem)
            save_project(path, score)
            self.products = sorted(path.parent.glob("*.luma"))
            self.current = score
            self.timelineChanged.emit()
            self.update(message="已保存灯谱")
        except (ValueError, OSError) as error:
            self.update(message=str(error))

    @Slot(str, result=str)
    def exportWarnings(self, mode):
        return "\n".join(export_issues(self.current, mode))

    @Slot(str)
    def exportScore(self, mode):
        path, _ = QFileDialog.getSaveFileName(None, "导出灯谱", self.current.name + ".csv", "CSV (*.csv)")
        if not path:
            return
        try:
            if self.last_import and Path(path).resolve() == Path(self.last_import).resolve():
                raise ValueError("请选择一个新文件名，保留原始导入文件")
            write_csv(path, self.current, mode, self.track)
            self.update(message="已导出 CSV")
        except (ValueError, OSError) as error:
            self.update(message=str(error))

    @Slot(str, float, bool)
    @Slot(str, float, bool, int)
    @Slot(str, float, bool, int, int, bool)
    def editCue(self, color, duration, fade, brightness=None, motor=None, hold=False):
        if not self.selection:
            return
        try:
            value = rgb(color)
            cues = list(self.current.cues)
            for index in self.selection:
                item = cues[index]
                colors = list(item.channels)
                colors[self.track] = (colors[self.track][0], *value)
                mask = 1 << self.track
                length = duration if len(self.selection) == 1 else item.duration
                cues[index] = replace(item, at=0, duration=length, channels=tuple(colors),
                                      fade=item.fade | mask if fade else item.fade & ~mask,
                                      brightness=item.brightness if brightness is None else brightness,
                                      motor=item.motor if motor is None else motor,
                                      motor_hold=item.motor_hold if motor is None else hold)
            self.set_score(edit_cues(self.current, cues), self.selected)
        except ValueError as error:
            self.update(message=str(error))

    @Slot(str, int, float)
    def editAction(self, action, index, value):
        cues = list(self.current.cues)
        selected = self.selected
        try:
            if action == "insert":
                selected = max(0, index + 1)
                cues.insert(selected, Cue(0, 1000, ((0, *rgb(self.v["color"])),) * self.current.track_count))
            elif action == "delete":
                cues = [cue for i, cue in enumerate(cues) if i not in self.selection]
            elif action == "copy":
                self.clip = tuple(cues[i] for i in sorted(self.selection))
                return
            elif action in ("paste", "duplicate"):
                clip = self.clip if action == "paste" else tuple(cues[i] for i in sorted(self.selection))
                if not clip:
                    return
                if any(len(item.channels) != self.current.track_count for item in clip):
                    raise ValueError("所复制的通道数与当前工程不一致")
                selected = max(0, index + 1)
                cues[selected:selected] = clip
            elif action == "move" and 0 <= index < len(cues):
                selected = max(0, min(len(cues) - 1, int(value)))
                cues.insert(selected, cues.pop(index))
            elif action == "resize" and 0 <= index < len(cues):
                selected = index
                cues[index] = replace(cues[index], at=0, duration=max(1, value))
            elif action == "split" and 0 <= index < len(cues):
                cue = cues[index]
                left = value - cue.at
                if not 1 <= left < cue.duration:
                    return
                right = tuple((ch[0], *self.current.sample(value, j, raw=True))
                              for j, ch in enumerate(cue.channels))
                cues[index:index + 1] = [replace(cue, duration=left),
                                         replace(cue, at=value, duration=cue.duration - left, channels=right)]
                selected = index + 1
            elif action == "merge" and len(self.selection) > 1:
                selected = min(self.selection)
                last = max(self.selection)
                if self.selection != set(range(selected, last + 1)):
                    raise ValueError("请选择连续片段")
                first = cues[selected]
                cues[selected:last + 1] = [replace(first, duration=cues[last].end - first.at)]
            elif action == "scale" and value > 0:
                cues = [replace(cue, at=0, duration=cue.duration * value) for cue in cues]
            elif action == "offset":
                shifted = tuple(replace(cue, at=cue.at + value) for cue in cues)
                self.set_score(replace(self.current, cues=shifted), selected)
                return
            elif action == "copyTrack":
                other = int(value)
                if not 0 <= other < self.current.track_count:
                    return
                for i in self.selection:
                    item = cues[i]
                    channels = list(item.channels)
                    channels[other] = channels[self.track]
                    fade = (item.fade & ~(1 << other)) | ((item.fade >> self.track & 1) << other)
                    cues[i] = replace(item, channels=tuple(channels), fade=fade)
            else:
                return
            self.set_score(edit_cues(self.current, cues), selected)
        except (ValueError, IndexError) as error:
            self.update(message=str(error))

    @Slot(bool)
    def undo(self, redo):
        source = self.redo_stack if redo else self.undo_stack
        if not source:
            return
        destination = self.undo_stack if redo else self.redo_stack
        destination.append((self.current, self.selected, set(self.selection), self.track))
        self.current, self.selected, self.selection, self.track = source.pop()
        self.timelineChanged.emit()
        self.draft_timer.start()
        if self.selected >= 0:
            self.seek(self.current.cues[self.selected].at)

    @Slot(float)
    def seek(self, at):
        self.position = max(0., min(at, self.current.duration))
        self.positionChanged.emit()
        self.update(preview="#" + self.current.sample(self.position, self.track).hex().upper())
        if not self.media.source().isEmpty():
            self.media.setPosition(max(0, round(self.position - self.current.audio_offset)))

        async def seek_engine():
            self.engine.clock.seek(self.position)
        self.submit(seek_engine())

    @Slot(bool)
    def dragging(self, active):
        if active:
            self.seek_play = self.play_options if self.v["playing"] else None
            if self.seek_play:
                self.stop(False)
        elif self.seek_play:
            options, self.seek_play = self.seek_play, None
            self.play(*options)

    @Slot(float, bool, bool, int, float, float)
    def play(self, speed, loop, live, bright, start=0., end=0.):
        if live and self.v.get("targetInvalid"):
            return
        if live and self.v.get("role") == "stick" and any(cue.motor for cue in self.current.cues):
            self.update(message="荧光棒直连只播放灯光；片段震动需通过 11C3 发射板发送 D9")
        self.play_options = (speed, loop, live, bright, start, end)
        position = self.position if start <= self.position < (end or self.current.duration) else start
        audio = Path(self.current.audio) if self.current.audio else None
        if audio and self.audio_enabled and audio.is_file():
            self.audio_seek = position - self.current.audio_offset
            self.media.setPlaybackRate(speed)
            url = QUrl.fromLocalFile(str(audio))
            if self.media.source() != url:
                self.media.setSource(url)
            else:
                self.media_status(self.media.mediaStatus())
        else:
            self.media.setSource(QUrl())
            if audio and not audio.is_file():
                self.update(message="伴奏文件离线，可继续预览和编辑灯谱")
        self.submit(self.engine.play(self.current, self.track, speed, position, loop, live, self.target,
                                     bright, start, end))

    @Slot(bool)
    def setScorePreviewOutput(self, enabled):
        self.submit(self.engine.set_audition(enabled))

    @Slot(str, int)
    def previewScoreOnDevice(self, color, brightness):
        if self.v["connected"] and not self.v["playing"] and not self.v.get("targetInvalid"):
            self.submit(self.engine.queue_audition(rgb(color), self.target, brightness))

    @Slot(bool)
    def stop(self, reset=False):
        async def halt():
            self.engine.stop(reset)
        self.submit(halt())

    @Slot(str, float, float, float, str)
    def projectOptions(self, audio, offset, bpm, beat_offset, marker):
        if not 30 <= bpm <= 400:
            self.update(message="BPM 范围为 30–400")
            return
        markers = self.current.markers
        if marker.strip():
            markers = tuple(sorted((*markers, (self.position, marker.strip()))))
        self.set_score(replace(self.current, audio=audio, audio_offset=offset, bpm=bpm,
                               beat_offset=beat_offset, markers=markers), self.selected)

    @Slot(str, result=str)
    def pickAudio(self, value):
        if value:
            return QUrl(value).toLocalFile() if value.startswith("file:") else value
        return QFileDialog.getOpenFileName(None, "选择音频", "", "音频 (*.wav *.mp3 *.flac)")[0]

    @Slot(str, result=str)
    def pickAsset(self, kind):
        filters = {"image": "图片 (*.png *.jpg *.jpeg *.bmp *.webp)", "lrc": "歌词 (*.lrc)"}
        return QFileDialog.getOpenFileName(None, "选择文件", "", filters[kind])[0]

    @Slot(str, bool, result="QVariantList")
    def imagePalette(self, path, monet):
        from .lightdemo_local import monet_palette, palette_from_image

        try:
            extracted = palette_from_image(path)
            colors = monet_palette(extracted) if monet else extracted
            return ["#%02X%02X%02X" % color for color in colors]
        except Exception:
            return []

    @Slot("QVariantMap")
    def generate(self, options):
        from .audio import Cancelled, analyse, generate

        if self.v["working"]:
            return
        designer = None
        cancel = threading.Event()
        if options.get("ai"):
            from . import ai_design

            config = self.modelSettings()
            try:
                base = ai_design.endpoint(config["url"])
                if not config["model"]:
                    raise ValueError("请先在设置中填写大模型名称")
                encrypted = self.prefs.value("ai/protectedKey", "", str)
                api_key = ai_design.unseal(encrypted) if encrypted else ""
            except ValueError as error:
                self.update(analysis=str(error), message=str(error))
                return

            def checkpoint():
                if cancel.is_set():
                    raise Cancelled()

            def designer(sections, families, defaults, lyrics):
                return ai_design.design(base, config["model"], api_key, sections, families, defaults, lyrics, checkpoint)
        self.audio_cancel = cancel
        self.update(working=True, analysis="准备音频", progress=-1.)

        def progress(phase, done, total):
            self.transfer.emit("jobProgress", (phase, done, total))

        def task():
            try:
                path = Path(options["file"])
                stat = path.stat()
                key = path.resolve(), stat.st_mtime_ns, stat.st_size
                if key != self.analysis_key:
                    self.analysis_cache = analyse(path, cancel.is_set, progress)
                    self.analysis_key = key
                palette = re.findall(r"#?[0-9a-fA-F]{6}", options.get("palette", ""))
                lrc = Path(options["lrc"]).read_text(encoding="utf-8-sig") if options.get("lrc") else ""
                score = generate(self.analysis_cache, options["mode"], options["theme"], options["intensity"],
                                 options["gentle"], options["step"], options["tracks"], palette,
                                 options["beats"], options["low"], options["high"], options["offset"],
                                 options["fade"], lrc, cancel.is_set, progress,
                                 sensitivity=options.get("sensitivity", 100), motor=options.get("motor", 0),
                                 output_format=options.get("format", "rgb"), designer=designer)
                if cancel.is_set():
                    raise Cancelled()
                self.transfer.emit("jobDone", (self.analysis_cache, score, options.get("selection", False)))
            except Cancelled:
                self.transfer.emit("jobError", "已取消生成")
            except ValueError as error:
                self.transfer.emit("jobError", str(error))
            except Exception as error:
                LOG.exception("Offline audio generation")
                self.transfer.emit("jobError", str(error))
        self.pool.submit(task)

    @Slot(result="QVariantMap")
    def modelSettings(self):
        return {"url": self.prefs.value("ai/url", "", str), "model": self.prefs.value("ai/model", "", str),
                "hasKey": bool(self.prefs.value("ai/protectedKey", "", str))}

    @Slot(str, str, str, bool, result=bool)
    def saveModelSettings(self, url, model, key, clear):
        from .ai_design import endpoint, seal

        try:
            base = endpoint(url) if url.strip() else ""
            if any(c.isspace() for c in key) or len(key) > 4096:
                raise ValueError("API Key 含空白或长度无效")
            if key and not base:
                raise ValueError("保存 API Key 前请填写接口地址")
            encrypted = seal(key) if key else ""
        except ValueError as error:
            self.update(message=str(error))
            return False
        if clear or base != self.modelSettings()["url"]:
            self.prefs.remove("ai/protectedKey")
        if encrypted:
            self.prefs.setValue("ai/protectedKey", encrypted)
        self.prefs.setValue("ai/url", base)
        self.prefs.setValue("ai/model", model.strip())
        self.update(message="大模型配置已保存")
        return True

    @Slot(int, bool)
    def editCueMotor(self, motor, hold):
        if not self.selection:
            return
        cues = list(self.current.cues)
        try:
            for index in self.selection:
                cues[index] = replace(cues[index], motor=motor, motor_hold=bool(motor and hold))
            self.set_score(replace(self.current, cues=tuple(cues)), self.selected)
        except ValueError as error:
            self.update(message=str(error))

    @Slot()
    def cancelAudio(self):
        self.audio_cancel.set()

    def replace_selection(self, generated):
        first, last = min(self.selection), max(self.selection)
        if self.selection != set(range(first, last + 1)):
            self.update(message="请选择连续区间后重新生成")
            return
        start = self.current.cues[first].at
        length = self.current.cues[last].end - start
        cues = []
        for cue in generated.cues:
            if cue.at >= length:
                break
            track = generated.track_count
            channels = tuple(cue.channels[min(i, track - 1)] for i in range(self.current.track_count))
            mask = sum(((cue.fade >> min(i, track - 1)) & 1) << i for i in range(self.current.track_count))
            cues.append(replace(cue, duration=min(cue.duration, length - cue.at), channels=channels, fade=mask))
        if not cues:
            return
        if cues[-1].end < length:
            cues[-1] = replace(cues[-1], duration=length - cues[-1].at)
        changed = [*self.current.cues[:first], *(replace(cue, at=start + cue.at) for cue in cues),
                   *self.current.cues[last + 1:]]
        settings = dict(self.current.generation)
        settings["format"] = dict(generated.generation).get("format", "rgb")
        self.set_score(replace(self.current, cues=tuple(changed), generation=tuple(settings.items())), first)

    @Slot(bool)
    def debugVisible(self, on):
        if on:
            self.debug_poll.start()
        else:
            self.debug_poll.stop()
            self.debugClose()

    @Slot(str, "QVariantMap")
    def debugOpen(self, port, options):
        async def open_debug():
            if self.debug_channel:
                await self.debug_channel.close()
            if (self.engine.device and self.engine.channel.kind == "serial"
                    and self.engine.device.handle.upper() == port.strip().upper()):
                raise ValueError("此端口已用于设备控制，请使用监听或独占模式")
            if not re.fullmatch(r"COM\d+", port.strip(), re.IGNORECASE):
                raise ValueError("请先选择 COM 端口")
            self.debug_channel = await SerialChannel.open(port.strip(),
                                                          lambda: self.transfer.emit("debugState", "串口已拔除"),
                                                          **options)
            self.transfer.emit("debugState", "通用串口已打开")
        self.submit(open_debug())

    @Slot(bool)
    def debugExclusive(self, on):
        async def exclusive():
            if not self.engine.channel or self.engine.channel.kind != "serial":
                raise ValueError("请先在控制页连接 USB 设备")
            if on:
                self.engine.stop(False)
                self.engine.cancel_auxiliary()
                async with self.engine.operations:
                    self.engine.exclusive = True
            else:
                async with self.engine.operations:
                    self.engine.cancel_auxiliary()
                    self.engine.exclusive = False
                    self.engine.update(await self.engine.adapter.sync())
            self.transfer.emit("debugState", "独占调试" if on else "监听控制页")
        self.submit(exclusive())

    @Slot()
    def debugClose(self):
        async def close_debug():
            self.engine.cancel_auxiliary()
            if self.debug_channel:
                await self.debug_channel.close()
                self.debug_channel = None
            if self.engine.exclusive:
                async with self.engine.operations:
                    self.engine.exclusive = False
                    self.engine.update(await self.engine.adapter.sync())
            self.transfer.emit("debugState", "")
        self.submit(close_debug())

    @Slot(str, bool, str, str, int)
    def debugSend(self, text, hex_mode, encoding, ending, interval):
        try:
            data = debug.encode(text, hex_mode, encoding, ending)
            if not data:
                raise ValueError("请输入要发送的内容")
        except (UnicodeError, ValueError) as error:
            self.update(message=str(error))
            return

        async def send_debug():
            port = self.debug_channel
            if not port:
                if not self.engine.exclusive:
                    raise ValueError("监听模式只读")
                port = self.engine.channel
            if not port:
                raise ValueError("串口未打开")
            if interval and not debug.timed_allowed(data, None if self.debug_channel else self.engine.device.role):
                raise ValueError("已识别设备只允许定时发送只读模板")
            if self.engine.timer:
                self.engine.timer.cancel()
            await port.raw_write(data)
            if interval:
                async def repeat():
                    try:
                        while True:
                            await asyncio.sleep(max(.05, interval / 1000))
                            await port.raw_write(data)
                    except OSError:
                        self.transfer.emit("debugState", "定时发送停止 · 串口中断")
                self.engine.timer = asyncio.create_task(repeat())

        if not debug.SENSITIVE.search(data):
            self.update(history=list(dict.fromkeys([text, *self.v["history"]]))[:20])
        self.submit(send_debug())

    @Slot()
    def debugStop(self):
        async def stop_timer():
            if self.engine.timer:
                self.engine.timer.cancel()
                self.engine.timer = None
        self.submit(stop_timer())

    @Slot(str)
    def debugFavorite(self, item):
        if item.strip() and not debug.SENSITIVE.search(item.encode()):
            self.update(debugFavorites=list(dict.fromkeys([item, *self.v["debugFavorites"]]))[:20])

    @Slot(str, bool, str, str)
    def previewBytes(self, content, hexadecimal, encoding, ending):
        from .network import valid_d9_tlv
        try:
            data = debug.encode(content, hexadecimal, encoding, ending)
            if debug.SENSITIVE.search(data):
                raise ValueError("请在网络配置页输入配网参数")
            result = f"{len(data)} 字节\n" + data.hex(" ").upper()
            if data.startswith(b"\xeb\x90\x0b\xd9"):
                result += "\nD9 TLV · " + ("校验通过" if valid_d9_tlv(data) else "长度或校验不符")
        except (ValueError, UnicodeError) as error:
            result = str(error)
        self.update(issue=result)

    @Slot(bool)
    def pauseLog(self, paused):
        self.log_paused = paused

    @Slot()
    def clearLog(self):
        async def clear():
            port = self.traffic_port()
            if port:
                port.traffic.clear()
                port.dropped = 0
            self.transfer.emit("traffic", ([], ""))
        self.submit(clear())

    def traffic_port(self):
        return self.debug_channel or (self.engine.channel if isinstance(self.engine.channel, SerialChannel) else None)

    def pull_traffic(self):
        async def collect():
            port = self.traffic_port()
            if not port:
                return
            recent = list(port.traffic)
            if not recent:
                return
            identity = id(port), recent[-1].timestamp, port.dropped
            if identity == self.log_cursor:
                return
            self.log_cursor = identity
            rows = []
            charset = ("utf-8", "gbk", "ascii")
            decoders = {(direction, code): codecs.getincrementaldecoder(code)("replace")
                        for direction in ("RX", "TX") for code in charset}
            for item in recent:
                stamp = datetime.fromtimestamp(item.timestamp).strftime("%H:%M:%S.%f")[:-3]
                rows.append({"time": stamp, "direction": item.direction, "bytes": len(item.data),
                             "hex": item.data.hex(" ").upper(),
                             **{key: decoders[item.direction, code].decode(item.data) for key, code
                                in zip(("text", "gbk", "ascii"), charset)}})
            last_second = time.time() - 1
            rate = sum(len(item.data) for item in recent if item.timestamp >= last_second)
            summary = (f"TX {port.totals['TX']} B  ·  RX {port.totals['RX']} B  ·  "
                       f"{rate} B/s  ·  丢弃 {port.dropped} 条")
            self.transfer.emit("traffic", (rows[-500:], summary))
        self.submit(collect())

    @Slot(bool)
    def exportLog(self, binary):
        path, _ = QFileDialog.getSaveFileName(None, "导出串口日志", "serial.bin" if binary else "serial.log")
        if not path:
            return
        async def export():
            port = self.traffic_port()
            entries = list(port.traffic) if port else []
            if binary:
                await asyncio.to_thread(Path(path).write_bytes, b"".join(item.data for item in entries if item.direction == "RX"))
            else:
                log = "\n".join(f"{datetime.fromtimestamp(item.timestamp).isoformat(timespec='milliseconds')} "
                                f"{item.direction} {len(item.data)} {item.data.hex(' ')}" for item in entries)
                await asyncio.to_thread(Path(path).write_text, log, encoding="utf-8")
        self.submit(export())

    @Slot(str)
    def diagnostic(self, command):
        async def query():
            async with self.engine.operations:
                adapter = self.engine.require("stick")
                channel = adapter.channel
                if channel.kind != "serial" or command not in debug.TEMPLATES["stick"]:
                    raise ValueError("此诊断仅可从荧光棒 USB 读取")
                prefix = {"LUMA RGB?": b"LUMA RGB", "LUMA RF?": b"RF D8=", "LUMA PM?": b"LUMA PM"}[command]
                result = await channel.board_query(command, prefix)
                display = result.decode("ascii", "replace")
                if command == "LUMA RGB?":
                    parsed = rgb_diagnostics(result)
                    display += f"\n缩放色 {parsed['scaled']} · PWM " + "/".join(map(str, parsed["pwm"]))
                self.transfer.emit("board", display)
        self.submit(query())

    def shutdown(self):
        self.cancelAudio()
        pending = self.draft_timer.isActive()
        self.draft_timer.stop()
        self.debugClose()
        self.worker.close()
        self.pool.shutdown(wait=True, cancel_futures=True)
        if pending:
            try:
                save_project(self.draft, self.current)
            except OSError:
                LOG.exception("Could not save final recovery draft")


def main():
    args = argparse.ArgumentParser()
    args.add_argument("--data-dir", type=Path, default=app_data())
    args.add_argument("--smoke", action="store_true")
    args.add_argument("--capture", type=Path)
    args.add_argument("--dark", action="store_true")
    args.add_argument("--decode-check", nargs="+", type=Path)
    parsed = args.parse_args()
    parsed.data_dir.mkdir(parents=True, exist_ok=True)
    handler = RotatingFileHandler(parsed.data_dir / "LumaWindows.log", maxBytes=512_000,
                                  backupCount=2, encoding="utf-8")
    logging.basicConfig(level=logging.INFO, handlers=[handler])
    if parsed.decode_check:
        from .audio import analyse, generate
        try:
            for audio in parsed.decode_check:
                score = generate(analyse(audio), "A")
                LOG.info("Offline decoder %s: %d frames, %.1f ms", audio.suffix.lower(),
                         len(score.cues), score.duration)
        except Exception:
            LOG.exception("Offline decoder check failed")
            return 3
        return 0
    app = QApplication([sys.argv[0]])
    app.setApplicationName("LumaWindows")
    app.setFont(QFont("Microsoft YaHei UI", 10))
    app.setWindowIcon(QIcon(str(BASE / "assets" / "luma.ico")))
    QQuickStyle.setStyle("Basic")
    controller = Controller(parsed.data_dir)
    if parsed.dark:
        controller.appearance("dark", "system")
    qml = QQmlApplicationEngine()
    qml.addImportPath(str(BASE / "qml"))
    qml.rootContext().setContextProperty("studio", controller)
    qml.load(QUrl.fromLocalFile(str(BASE / "qml" / "Main.qml")))
    if not qml.rootObjects():
        controller.shutdown()
        return 1
    app.aboutToQuit.connect(controller.shutdown)
    window = qml.rootObjects()[0]

    if parsed.capture or parsed.smoke:
        controller.connectDevice(0, "stick")
        probe = QTimer(window)
        sent = False

        def exercise():
            nonlocal sent
            if not controller.v["connected"]:
                return
            if not sent:
                sent = True
                controller.operate("power", 1)
                return
            if not controller.v["on"]:
                return
            probe.stop()
            if not parsed.capture:
                app.exit(0)
            else:
                def capture():
                    image = window.grabWindow()
                    app.exit(0 if not image.isNull() and image.save(str(parsed.capture)) else 2)
                QTimer.singleShot(400, capture)

        probe.timeout.connect(exercise)
        probe.start(75)
        QTimer.singleShot(6000, lambda: app.exit(2))
    return app.exec()
