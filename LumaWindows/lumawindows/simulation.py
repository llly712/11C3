"""Two wire-level fixtures. A connection reads state and never sends lighting."""

from .protocol import SCENE_SIZES


class Simulator:
    kind = "simulation"

    def __init__(self, role):
        self.role = role
        self.calls = []
        self.on = False
        self.motor = False
        self.override = True
        self.effect = 0
        self.brightness = 72
        self.color = bytes.fromhex("66CCFF")
        self.remote = False
        self.playing = False
        self.config = {
            0x01: b"\x64", 0x08: b"\0", 0x19: b"\1", 0x1C: b"\x64", 0x1F: b"\x3c\0",
            0x23: b"\x32", 0x24: b"\x32", 0x25: b"\x32", 0x26: b"\x32",
            0x32: b"\x32", 0x33: b"\0", 0x34: b"\x20\x03", 0x35: b"\xf4\x01",
            0x36: b"\x64", 0x37: bytes.fromhex("66CCFF"), 0x38: bytes.fromhex("A005 D007 6400 3C00"),
            0x39: bytes.fromhex("A9FF47"), 0x3A: bytes.fromhex("66CCFF D007 15"),
            0x2A: b"\0", 0x2B: bytes.fromhex("66CCFF"), 0x2C: b"\1", 0x2D: b"\x0f\0",
            0x2E: bytes([171]), 0x2F: bytes([211]), 0x30: bytes([211]), 0x31: b"\x32\0",
            0x3B: bytes.fromhex("00080000") + bytes(12),
            0x3C: bytes.fromhex("FA000402 FF0000 00FF00 0000FF FFFF00"),
            0x3D: bytes.fromhex("FFFFFF 6400 28"),
        }

    async def stick_exchange(self, data, match):
        if self.role != "stick":
            raise ValueError("模拟发射板拒绝荧光棒指令")
        self.calls.append(bytes(data))
        cmd, length, *payload = data
        if length != len(payload):
            raise ValueError("模拟帧长度错误")
        if cmd == 0x08:
            return bytes([cmd, 2, 86, self.brightness, 1, self.effect, 0, 100])
        if cmd == 0x25:
            return bytes([cmd, self.on, self.motor, self.override, self.effect, *self.color,
                          self.brightness, 0, 0])
        if cmd == 0x27:
            return bytes([cmd, 1 | (2 if self.remote else 0)]) + bytes(18)
        if cmd == 0x16:
            return bytes([cmd, 86, 0xB8, 0x0F, 0]) + bytes(8)
        if cmd == 0x24:
            return bytes([cmd]) + bytes(10) + (1780000000).to_bytes(4, "little") + b"\x02"
        if cmd == 0x22:
            return (bytes([0x23]) + (1780000000).to_bytes(4, "little")
                    + bytes.fromhex("02 020000000001 D6 020000000002 BF"))
        if cmd == 0x18:
            value = self.config.get(payload[0], b"")
            return bytes([cmd, payload[0], len(value)]) + value
        if cmd == 0x17:
            key, count, *value = payload
            if count != len(value) or SCENE_SIZES.get(key, count) != count:
                return bytes([cmd, 1])
            self.config[key] = bytes(value)
            return bytes([cmd, 0])
        if cmd == 1:
            self.color, self.override = bytes(payload), True
        elif cmd == 2:
            self.brightness = payload[0]
        elif cmd == 3:
            self.on = bool(payload[0])
        elif cmd == 9:
            self.effect, self.override = payload[0], False
        elif cmd == 0x12:
            self.motor = bool(payload[0])
        elif cmd == 0x28:
            self.remote = False
        return bytes([cmd, 1])

    async def board_query(self, command, _prefix):
        if self.role != "transmitter":
            raise ValueError("模拟荧光棒拒绝发射板指令")
        self.calls.append(command.encode())
        if command == "STATUS":
            status = "playing" if self.playing else "idle"
            return f"STATUS:st={status};cur=;n=0;bright=100".encode()
        if command == "GETCFG":
            return b"CFG:baud=4000;pre=8;mode=0;inv=0;bright=100;loop=0"
        if command == "LIST":
            return b"LIST:"
        if command == "PAUSE":
            self.playing = False
            return b"OK:paused"
        raise ValueError("未模拟此板端命令")

    async def board_frame(self, data):
        if self.role != "transmitter" or self.playing:
            raise ValueError("模拟发射不可用")
        self.calls.append(bytes(data))
        return "模拟设备 · 已入队"

    async def close(self):
        pass
