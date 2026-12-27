"""Commands and state for the stick and transmitter. Results are on-wire state."""

from dataclasses import dataclass
import re

from . import field, radio, stick

CHECKS = {0x08: 8, 0x16: 13, 0x24: 16, 0x25: 11, 0x27: 20}
SCENE_SIZES = {0x3A: 6, 0x3B: 16, 0x3C: 16, 0x3D: 6}
WHITE = {"标准白": "A9FF47", "粉青渐变": "C0FF47", "旧版": "BFFF45", "关闭": "FFFFFF"}
D9_EFFECTS = ("常亮", "呼吸", "双闪", "彩虹", "心跳", "慢闪", "快闪",
              "渐亮渐灭", "彩虹呼吸", "随机星闪", "SOS", "白色爆闪")
STICK_EFFECTS = ("常亮", "呼吸", "彩虹", "打歌", "爆闪")


def rgb(value):
    if not re.fullmatch(r"#?[0-9A-Fa-f]{6}", value.strip()):
        raise ValueError("请输入六位 HEX 颜色")
    return bytes.fromhex(value.strip().lstrip("#"))


def radio_records(payload, count):
    if not 0 <= count <= 8 or len(payload) != count * 7:
        raise ValueError("无线记录长度无效")
    return [{"address": payload[i:i + 6].hex(":").upper(),
             "rssi": int.from_bytes(payload[i + 6:i + 7], signed=True)}
            for i in range(0, len(payload), 7)]


def bssid_record(raw):
    if len(raw) < 6 or raw[0] != 0x23:
        raise ValueError("缺少 BSSID 通知")
    return {"time": int.from_bytes(raw[1:5], "little"),
            "count": raw[5], "rows": radio_records(raw[6:], raw[5])}


def scene_color(key, old, color, index=0):
    if len(color) != 3 or len(old) != SCENE_SIZES.get(key):
        raise ValueError("特效配置无效")
    if key in (0x3A, 0x3D):
        count, offset = 1, 0
    else:
        count = old[3 if key == 0x3B else 2]
        if key == 0x3B and count == 0:
            raise ValueError("原生彩虹需要先显式转换为自定义色表")
        if not 1 <= count <= 4:
            raise ValueError("灯效色点数量无效")
        offset = 4
    if not 0 <= index < count:
        raise ValueError("色点超出范围")
    start = offset + 3 * index
    return old[:start] + color + old[start + 3:]


def rainbow_palette(old, color):
    if len(old) != 16 or old[3] != 0 or len(color) != 3:
        raise ValueError("只能转换原生彩虹")
    return old[:3] + b"\x04" + color + bytes.fromhex("BF40FF FF685D 81F2A8")


def stick_match(code, body=b""):
    def match(packet):
        if code == 0x22 and packet and packet[0] == 0x23:
            return len(packet) >= 6 and len(packet) == 6 + 7 * packet[5]
        if not packet or packet[0] != code:
            return False
        if code == 0x18:
            return len(packet) >= 3 and packet[1:2] == body and len(packet) == 3 + packet[2]
        return len(packet) == CHECKS.get(code, 2)
    return match


class Stick:
    role = "stick"
    interval = .055
    effects = STICK_EFFECTS

    def __init__(self, channel):
        self.channel = channel

    async def request(self, code, body=b""):
        match = stick_match(code, body)
        packet = await self.channel.stick_exchange(stick.command(code, body), match)
        if not match(packet):
            raise ValueError("荧光棒回包不完整")
        return packet

    async def ack(self, code, body=b""):
        packet = await self.request(code, body)
        expected = 0 if code == 0x17 else 1
        if len(packet) != 2 or packet[1] != expected:
            raise ValueError(f"荧光棒拒绝命令 {code:02X}，状态 {packet[1]}")

    async def sync(self):
        info = await self.request(0x08)
        if info[1] != 2 or (self.channel.kind == "ble" and info[4] != 1):
            raise ValueError("荧光棒协议版本或鉴权状态不符")
        local = await self.request(0x25)
        try:
            rf = field.parse(await self.request(0x27))
        except TimeoutError:
            rf = None
        return {"on": bool(local[1]), "motor": bool(local[2]), "battery": info[2],
                "version": info[1], "brightness": local[8], "effect": 0 if local[3] else local[4],
                "color": "#" + local[5:8].hex().upper(),
                "remote": rf.active if rf else None}

    async def get(self, key):
        result = await self.request(0x18, bytes([key]))
        if result[2] == 0:
            raise ValueError("固件未提供此参数")
        return result[3:]

    async def put(self, key, value, baseline):
        old = await self.get(key)
        if old != baseline:
            raise ValueError("参数已在设备端改变，请读取后重试")
        if len(old) != len(value):
            raise ValueError("设置数据长度不符")
        if old != value:
            await self.ack(0x17, bytes([key, len(value)]) + value)
            if await self.get(key) != value:
                raise ValueError("保存后的回读值不符")
        return value

    async def set_color(self, color, effect=0, index=0, convert=False):
        if not effect:
            await self.ack(1, color)
            return
        if not 1 <= effect <= 4:
            raise ValueError("未知荧光棒灯效")
        key = 0x39 + effect
        old = await self.get(key)
        value = rainbow_palette(old, color) if convert else scene_color(key, old, color, index)
        await self.put(key, value, old)

    async def set_effect(self, effect):
        if not effect:
            local = await self.request(0x25)
            await self.ack(1, local[5:8])
        else:
            await self.ack(9, bytes([effect]))

    async def release(self):
        await self.request(0x27)
        await self.ack(0x28, b"\0")
        return field.parse(await self.request(0x27))


@dataclass(frozen=True)
class Target:
    mode: int
    value: int = 0

    def __post_init__(self):
        if self.mode not in (0, 1, 2) or not 0 <= self.value <= 65535:
            raise ValueError("发射目标无效")


def parse_status(reply):
    match = re.fullmatch(rb"STATUS:st=(idle|playing|paused);cur=(.*?);n=(\d+);bright=(\d+)", reply)
    if not match or int(match[4]) > 100:
        raise ValueError("发射板状态回包无效")
    return {"boardState": match[1].decode(), "boardScore": match[2].decode("utf-8", "replace"),
            "boardCount": int(match[3]), "boardBrightness": int(match[4])}


class Transmitter:
    role = "transmitter"
    effects = D9_EFFECTS
    interval = .110

    def __init__(self, channel):
        self.channel = channel

    async def sync(self):
        if self.channel.kind == "wifi":
            return {"boardState": await self.channel.status()}
        return parse_status(await self.channel.board_query("STATUS", b"STATUS:"))

    async def show(self, color, effect, brightness, target, duration=0, motor=0, follow=False):
        if not 0 <= brightness <= 100:
            raise ValueError("亮度超出范围")
        if brightness == 0:
            color, effect = bytes(3), 0
        use_tlv = self.channel.kind != "serial"
        frame = radio.encode_d9(color.hex(), effect=effect, brightness=max(brightness, 1),
                                duration=duration, zone=target.value if target.mode == 1 else None,
                                stick=target.value if target.mode == 2 else None,
                                motor=motor, follow=follow, tlv_frame=use_tlv)
        return await self.channel.board_frame(frame)


def rgb_diagnostics(line):
    match = re.fullmatch(rb"LUMA RGB scaled=([A-Fa-f0-9]{6}) pwm=(\d+)/(\d+)/(\d+)", line)
    if not match or any(int(n) > 256 for n in match.groups()[1:]):
        raise ValueError("RGB/PWM 诊断回包无效")
    return {"scaled": "#" + match[1].decode().upper(), "pwm": tuple(map(int, match.groups()[1:]))}
