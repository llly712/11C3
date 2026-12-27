"""Device and show scheduling on one asyncio loop, independent of GUI rendering."""

import asyncio
from dataclasses import dataclass
import logging
import time

from .channels import BleChannel, SerialChannel, scan_ble
from .network import WifiChannel, setup_lines
from .protocol import Stick, Target, Transmitter, bssid_record, radio_records, rgb
from .simulation import Simulator

LOG = logging.getLogger(__name__)


@dataclass(frozen=True)
class Device:
    kind: str
    role: str
    name: str
    handle: object = None
    detail: str = ""
    rssi: int | None = None


class PlaybackClock:
    def __init__(self, now=time.perf_counter):
        self.now = now
        self.origin = now()
        self.offset = 0
        self.speed = 1.
        self.running = False

    def position(self):
        return self.offset + (self.now() - self.origin) * 1000 * self.speed if self.running else self.offset

    def seek(self, value):
        self.offset, self.origin = value, self.now()

    def pause(self):
        self.seek(self.position())
        self.running = False

    def play(self, speed):
        self.seek(self.position())
        self.speed, self.running = speed, True


class Engine:
    def __init__(self, event):
        self.event = event
        self.operations = asyncio.Lock()
        self.generation = 0
        self.channel = self.adapter = self.device = None
        self.state = {}
        self.periodic = self.connecting = self.player = self.dragging_color = None
        self.latest_color = None
        self.audition_enabled = False
        self.audition_frame = None
        self.audition_task = None
        self.last_radio = float("-inf")
        self.exclusive = False
        self.clock = PlaybackClock()
        self.timer = None

    async def scan(self):
        from serial.tools import list_ports
        ports = await asyncio.to_thread(list_ports.comports)
        devices = [Device("simulation", "stick", "模拟荧光棒"),
                   Device("simulation", "transmitter", "模拟发射板")]
        for port in ports:
            usb = f" · {port.vid:04X}:{port.pid:04X}" if port.vid is not None and port.pid is not None else ""
            devices.append(Device("serial", "", port.description, port.device, port.device + usb))
        self.event("devices", devices)
        self.event("scan", "正在搜索蓝牙")
        try:
            for obj, name, signal, role in await scan_ble():
                devices.append(Device("ble", role, name, obj, f"{signal} dBm", signal))
        except Exception as error:
            LOG.info("BLE scan failed: %s", error)
            self.event("scan", f"蓝牙扫描失败 · {error}")
        else:
            self.event("scan", "扫描完成")
        self.event("devices", devices)

    async def disconnect(self, reason="已断开"):
        self.generation += 1
        await self.set_audition(False)
        self.audition_task = None
        token = self.generation
        if self.connecting and self.connecting is not asyncio.current_task():
            self.connecting.cancel()
        self.stop()
        self.cancel_auxiliary()
        if self.periodic is not None and self.periodic is not asyncio.current_task():
            self.periodic.cancel()
        self.periodic = None
        self.exclusive = False
        channel = self.channel
        self.channel = self.adapter = self.device = None
        self.state = {}
        self.latest_color = None
        if channel:
            async with self.operations:
                await channel.close()
        if self.generation == token:
            self.event("disconnected", reason)

    def cancel_auxiliary(self):
        self.latest_color = None
        if self.dragging_color:
            self.dragging_color.cancel()
            self.dragging_color = None
        if self.timer:
            self.timer.cancel()
            self.timer = None

    async def connect(self, device, code=""):
        await self.disconnect()
        self.connecting = asyncio.current_task()
        token = self.generation
        start = time.monotonic()
        last = start

        def stage(text):
            nonlocal last
            if token == self.generation:
                now = time.monotonic()
                LOG.info("%s %s (%d ms since previous, %d ms total)", device.kind, text,
                         (now - last) * 1000, (now - start) * 1000)
                self.event("stage", text)
                last = now

        def disconnected():
            if token == self.generation:
                asyncio.create_task(self.disconnect("设备连接中断"))

        channel = None
        transferred = False
        try:
            if device.role not in ("stick", "transmitter"):
                raise ValueError("请选择设备类型")
            if device.kind == "simulation":
                channel = Simulator(device.role)
            elif device.kind == "serial":
                stage("打开已选择的 COM 口")
                channel = await SerialChannel.open(device.handle, disconnected)
            elif device.kind == "ble":
                channel = await BleChannel.open(device.handle, device.role, stage, disconnected)
            elif device.kind == "wifi" and device.role == "transmitter":
                stage("连接局域网并读取挑战")
                channel = await WifiChannel.connect(device.handle, code)
            else:
                raise ValueError("所选设备不支持此连接方式")
            if device.role == "stick":
                adapter = Stick(channel)
                if device.kind == "ble":
                    stage("验证荧光棒")
                    await adapter.ack(0x07, b"LUMA")
            else:
                adapter = Transmitter(channel)
            stage("首次同步")
            state = await adapter.sync()
            if token != self.generation:
                return
            self.channel, self.adapter, self.device = channel, adapter, device
            transferred = True
            self.state = state
            self.last_radio = float("-inf")
            stage("已连接")
            self.event("connected", (device, state))
            if state.get("boardState") == "playing":
                self.event("message", "发射板正在独立播放，请先暂停板载节目")
            self.periodic = asyncio.create_task(self.poll(token))
        finally:
            if not transferred and channel:
                await channel.close()
            if self.connecting is asyncio.current_task():
                self.connecting = None

    async def poll(self, token):
        delay = 2 if self.device.kind == "wifi" else 5
        failures = 0
        while token == self.generation:
            await asyncio.sleep(delay)
            if self.exclusive or self.operations.locked() or self.clock.running and self.device.kind != "wifi":
                continue
            try:
                async with self.operations:
                    state = await self.adapter.sync()
                failures = 0
                self.update(state)
            except (ConnectionError, OSError, TimeoutError, ValueError):
                failures += 1
                if failures >= 2 or self.device and self.device.kind == "wifi":
                    await self.disconnect("设备状态读取中断")
                    return

    def update(self, values):
        self.state.update(values)
        self.event("state", dict(self.state))

    def require(self, role=None):
        if not self.adapter or self.exclusive or role and self.adapter.role != role:
            raise ValueError("请先连接对应设备并退出独占调试")
        return self.adapter

    async def d9(self, adapter, color, effect, brightness, target, duration=0, motor=0, follow=False):
        if self.state.get("boardState") == "playing":
            raise ValueError("请先暂停发射板的板载节目")
        due = self.last_radio + adapter.interval
        while (remaining := due - time.perf_counter()) > 0:
            await asyncio.sleep(remaining)
        try:
            return await adapter.show(color, effect, brightness, target, duration, motor, follow)
        finally:
            self.last_radio = time.perf_counter()

    async def output(self, action, level, color, effect, target, duration, motor, slot=0, convert=False,
                     token=None):
        if token is None:
            token = self.generation
        async with self.operations:
            if token != self.generation:
                return
            adapter = self.require()
            rr, color = color, rgb(color)
            if adapter.role == "stick":
                if self.state.get("remote"):
                    raise ValueError("荧光棒正由 433 接管，请先恢复本地控制")
                if action == "color":
                    await adapter.set_color(color, effect, slot, convert)
                    self.update({"color": rr})
                elif action == "effect":
                    await adapter.set_effect(effect)
                    self.update({"effect": effect})
                elif action == "power":
                    await adapter.ack(3, bytes([level]))
                    self.update({"on": bool(level)})
                elif action == "brightness":
                    await adapter.ack(2, bytes([level]))
                    self.update({"brightness": level})
                self.event("message", "设备已回复" if not effect or action != "color" else "特效已保存并回读 · 相位重置")
                return
            on = bool(level) if action == "power" else self.state.get("on", False)
            if not on and action != "power":
                return
            bright = 0 if not on else level if action == "brightness" else self.state.get("brightness", 72)
            result = await self.d9(adapter, color, effect, bright, target, duration, motor)
            self.update({"on": on and bright > 0, "brightness": bright if action == "brightness"
                         else self.state.get("brightness", 72), "color": rr, "effect": effect})
            self.event("message", result)

    async def queue_color(self, color, target, duration):
        if not self.adapter or self.exclusive or self.clock.running:
            return
        self.latest_color = (color, target, duration)
        if self.dragging_color and not self.dragging_color.done():
            return
        token = self.generation

        async def flush():
            while self.latest_color and token == self.generation:
                current, destination, hold = self.latest_color
                self.latest_color = None
                try:
                    await self.output("color", 0, current, self.state.get("effect", 0), destination,
                                      hold, 0, token=token)
                except (OSError, TimeoutError, ValueError) as error:
                    self.event("message", str(error))
                    return
                await asyncio.sleep(.045)

        self.dragging_color = asyncio.create_task(flush())

    async def set_audition(self, enabled):
        self.audition_enabled = enabled
        if not enabled:
            self.audition_frame = None

    async def queue_audition(self, color, target, brightness):
        if not self.audition_enabled or not self.adapter or self.exclusive or self.clock.running:
            return
        self.audition_frame = (color, target, brightness)
        if self.audition_task and not self.audition_task.done():
            return
        token = self.generation

        async def flush():
            while self.audition_frame and token == self.generation:
                async with self.operations:
                    if (not self.audition_frame or not self.audition_enabled or token != self.generation
                            or self.clock.running or self.exclusive):
                        return
                    latest, destination, level = self.audition_frame
                    self.audition_frame = None
                    try:
                        if self.adapter.role == "stick":
                            if self.state.get("remote") or not self.state.get("on"):
                                raise ValueError("请先打开荧光棒并确认本地控制")
                            await self.adapter.ack(1, bytes(round(v * level / 100) for v in latest))
                        else:
                            await self.d9(self.adapter, latest, 0, level, destination)
                    except (OSError, TimeoutError, ValueError) as error:
                        self.event("message", str(error))
                        return
                await asyncio.sleep(.08)

        self.audition_task = asyncio.create_task(flush())

    async def release(self):
        async with self.operations:
            status = await self.require("stick").release()
            self.update({"remote": status.active})

    async def manage_board(self, command):
        async with self.operations:
            self.require("transmitter")
            if self.channel.kind == "wifi":
                raise ValueError("Wi-Fi 不提供板载节目管理")
            prefix = {"STATUS": b"STATUS:", "LIST": b"LIST:", "GETCFG": b"CFG:", "PAUSE": (b"OK:", b"ERR:")}[command]
            reply = await self.channel.board_query(command, prefix)
            if command == "PAUSE":
                self.update(await self.adapter.sync())
            self.event("board", reply.decode("utf-8", "replace"))

    async def network(self, mode=-1, ssid="", password="", code=""):
        async with self.operations:
            self.require("transmitter")
            if self.channel.kind not in ("ble", "serial"):
                raise ValueError("请通过 USB 或支持加密配网的 BLE 连接")
            try:
                commands = () if mode < 0 else setup_lines(mode, ssid, password, code)
                state = await self.channel.network(commands)
                for _ in range(10 if mode > 0 else 0):
                    if state.startswith(f"W{mode}:".encode()) and not state.endswith(b"0.0.0.0"):
                        break
                    await asyncio.sleep(.5)
                    state = await self.channel.network()
            except (TimeoutError, OSError):
                raise ValueError("网络设置未获得设备回复，请确认固件支持配网") from None
            self.event("network", state.decode("ascii", "replace"))

    async def settings(self, group, name=""):
        async with self.operations:
            adapter = self.require("stick")
            output = []
            for setting in group:
                try:
                    value = await adapter.get(setting.key)
                except (TimeoutError, ValueError):
                    continue
                if len(value) != setting.size:
                    continue
                output.append({"key": setting.key, "title": setting.title, "value": setting.text(value),
                               "kind": setting.kind, "unit": setting.unit,
                               "minimum": setting.minimum, "maximum": setting.maximum,
                               "choices": [{"value": str(value), "label": label} for value, label in setting.choices],
                               "writable": self.channel.kind != "serial" or setting.usb})
            self.event("settings", (name, output))

    async def save_setting(self, setting, draft, old):
        async with self.operations:
            adapter = self.require("stick")
            if self.channel.kind == "serial" and not setting.usb:
                raise ValueError("当前固件只通过 BLE 写入此参数")
            if setting.key in (0x2E, 0x2F):
                other = int.from_bytes(await adapter.get(0x2F if setting.key == 0x2E else 0x2E), signed=True)
                if (setting.key == 0x2E and int(draft) >= other) or (setting.key == 0x2F and int(draft) <= other):
                    raise ValueError("开始亮灯信号须弱于满亮信号")
            confirmed = await adapter.put(setting.key, setting.from_text(draft), setting.from_text(old))
            self.event("setting", (setting.key, setting.text(confirmed)))

    async def stick_wireless(self, action):
        async with self.operations:
            adapter = self.require("stick")
            kind = self.channel.kind
            if action == "scan":
                if kind not in ("serial", "simulation"):
                    raise ValueError("BSSID 主动扫描需要 USB，且须断开荧光棒的蓝牙连接")
                await adapter.ack(0x26)
                self.event("message", "正在扫描，完成后自动刷新")
                clock = await adapter.request(0x24)
                before = clock[11:16]

                async def refresh_scan():
                    for _ in range(8):
                        await asyncio.sleep(1.25)
                        async with self.operations:
                            if self.adapter is not adapter:
                                return
                            after = await adapter.request(0x24)
                        if after[11:16] != before:
                            break
                    if self.adapter is adapter:
                        await self.stick_wireless("bssid")
                        self.event("message", "扫描记录已刷新")

                self.start_scan_refresh(refresh_scan)
                return
            if action == "near":
                if kind == "ble":
                    await adapter.ack(0x21)
                    self.event("message", "荧光棒已受理附近棒子扫描")
                return
            if action == "bumps":
                rows = {}
                for packet in getattr(self.channel, "bump_notes", ()):
                    try:
                        for row in radio_records(packet[1:] if packet[0] == 0x38 else packet[2:],
                                                 1 if packet[0] == 0x38 else packet[1]):
                            rows[row["address"]] = row
                    except (ValueError, IndexError):
                        continue
                self.event("bumps", list(rows.values())[-16:][::-1])
                return
            clock = await adapter.request(0x24)
            summary = {"time": int.from_bytes(clock[11:15], "little"),
                       "count": clock[15], "rows": []}
            if kind in ("serial", "simulation"):
                try:
                    summary = bssid_record(await adapter.request(0x22))
                except (ValueError, TimeoutError):
                    summary["summaryOnly"] = True
                self.event("bssid", summary)
                return
            self.event("bssid", summary)
            if kind == "ble" and summary["count"]:
                channel = self.channel
                channel.bssid_note = b""
                channel.bssid_ready.clear()
                await adapter.ack(0x22)
                try:
                    await asyncio.wait_for(channel.bssid_ready.wait(), 2)
                except TimeoutError:
                    self.event("message", "已读取扫描摘要，设备未返回完整 BSSID 列表")
                    return
                self.event("bssid", bssid_record(channel.bssid_note))

    def start_scan_refresh(self, refresh):
        async def watch():
            try:
                await refresh()
            except (OSError, ValueError, TimeoutError) as error:
                self.event("message", f"BSSID 刷新失败：{error}")
        asyncio.create_task(watch())

    async def stick_info(self, action):
        async with self.operations:
            adapter = self.require("stick")
            if action == "clock":
                await adapter.ack(0x0A, int(time.time()).to_bytes(4, "little"))
            elif action == "find":
                await adapter.ack(0x11, b"\x01")
                return
            elif action == "find-stop":
                await adapter.ack(0x11, b"\x00")
                return
            power = await adapter.request(0x16)
            clock = await adapter.request(0x24)
            self.event("info", {"voltage": int.from_bytes(power[2:4], "little"),
                                "charge": power[4], "battery": power[1],
                                "time": int.from_bytes(clock[1:5], "little")})

    async def motor(self, on):
        async with self.operations:
            adapter = self.require("stick")
            await adapter.ack(0x12, bytes([on]))
            self.update(await adapter.sync())

    def stop(self, reset=True):
        if self.player and self.player is not asyncio.current_task():
            self.player.cancel()
        self.player = None
        self.clock.pause()
        if reset:
            self.clock.seek(0)
        self.event("playing", False)
        self.event("position", self.clock.position())

    async def play(self, score, track, speed, position, loop, real, target, bright, range_start=0, range_end=0):
        self.stop(False)
        self.audition_frame = None
        if real:
            self.require()
            if self.adapter.role == "stick" and (self.state.get("remote") or not self.state.get("on")):
                raise ValueError("请先打开荧光棒并确认本地控制")
            if self.state.get("boardState") == "playing":
                raise ValueError("请先暂停板载节目")
        if not score.cues or not .25 <= speed <= 4:
            raise ValueError("灯谱为空或播放速度无效")
        self.clock.seek(position)
        self.clock.play(speed)
        self.event("playing", True)
        token = self.generation
        selected_device = self.adapter if real else None
        end = range_end or score.duration
        start = range_start

        async def playback():
            sent_at, sent_color, sent_motor_cue = float("-inf"), None, None
            sent_hold = False
            try:
                while token == self.generation:
                    at = self.clock.position()
                    if at >= end:
                        if not loop:
                            self.clock.pause()
                            self.clock.seek(end)
                            self.event("position", end)
                            return
                        self.clock.seek(start + (at - end) % max(1, end - start))
                        sent_motor_cue = None
                        at = self.clock.position()
                    color = score.sample(at, track)
                    self.event("position", at)
                    self.event("preview", "#" + color.hex().upper())
                    index = score.index(at)
                    cue = score.cues[index] if index >= 0 and at < score.cues[index].end else None
                    radio = selected_device and selected_device.role == "transmitter"
                    motor_due = radio and cue and cue.motor and (
                        index != sent_motor_cue or cue.motor_hold and time.perf_counter() - sent_at >= .18)
                    hold_ended = sent_hold and (not cue or index != sent_motor_cue)
                    if selected_device and (color != sent_color or motor_due or hold_ended) and time.perf_counter() - sent_at >= selected_device.interval:
                        async with self.operations:
                            if token != self.generation or not self.clock.running or self.exclusive:
                                return
                            actual = self.clock.position()
                            if actual >= end:
                                continue
                            color = score.sample(actual, track)
                            if selected_device.role == "stick":
                                scaled = bytes(round(v * bright / 100) for v in color)
                                await selected_device.ack(1, scaled)
                            else:
                                index = score.index(actual)
                                cue = score.cues[index] if index >= 0 and actual < score.cues[index].end else None
                                motor = cue.motor if cue and (cue.motor_hold or index != sent_motor_cue) else 0
                                hold = bool(motor and cue.motor_hold)
                                duration = max(1, min(280, round((min(end, cue.end) - actual) / speed))) if hold else 0
                                await self.d9(selected_device, color, 0, bright, target, duration, motor, hold)
                                sent_hold = hold
                                if motor:
                                    sent_motor_cue = index
                            sent_at, sent_color = time.perf_counter(), color
                    await asyncio.sleep(.015)
            except (OSError, ValueError, TimeoutError) as error:
                self.event("message", str(error))
            finally:
                if self.player is asyncio.current_task():
                    self.clock.pause()
                    self.player = None
                    self.event("playing", False)

        self.player = asyncio.create_task(playback())
