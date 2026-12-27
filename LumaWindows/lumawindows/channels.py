"""Serial and native Windows BLE transport. All transactions use one lock."""

import asyncio
from collections import deque
from dataclasses import dataclass
import re
import time

from . import stick
from .debug import SENSITIVE

TX_LUMA_SERVICE = "7e570001-3e74-4b1e-b6f4-1a91f7080001"
TX_LUMA_CHAR = "7e570002-3e74-4b1e-b6f4-1a91f7080002"
TX_CTRL_SERVICE = "c3a50001-3e74-4b1e-b6f4-1a91f7080001"
TX_CTRL_CHAR = "c3a50002-3e74-4b1e-b6f4-1a91f7080002"
TX_STATUS_CHAR = "c3a50004-3e74-4b1e-b6f4-1a91f7080004"
TX_NET_CHAR = "c3a50005-3e74-4b1e-b6f4-1a91f7080005"


@dataclass(frozen=True)
class Traffic:
    timestamp: float
    direction: str
    data: bytes


class Lines:
    def __init__(self, limit=8192):
        self.buffer = bytearray()
        self.limit = limit
        self.dropping = False
        self.errors = 0

    def feed(self, data):
        lines = []
        parts = data.split(b"\n")
        for index, part in enumerate(parts):
            complete = index + 1 < len(parts)
            if not self.dropping and len(self.buffer) + len(part) > self.limit:
                self.dropping = True
                self.buffer.clear()
                self.errors += 1
            if not self.dropping:
                self.buffer.extend(part)
                if complete:
                    lines.append(bytes(self.buffer).removesuffix(b"\r"))
            if complete:
                self.buffer.clear()
                self.dropping = False
        return lines


class SerialChannel:
    kind = "serial"

    def __init__(self, port, disconnected):
        self.port = port
        self.disconnected = disconnected
        self.lock = asyncio.Lock()
        self.waiter = None
        self.lines = Lines()
        self.traffic = deque(maxlen=2000)
        self.dropped = 0
        self.totals = {"TX": 0, "RX": 0}
        self.private = False
        self.closing = False
        self.reader = asyncio.create_task(self.read())

    @classmethod
    async def open(cls, name, disconnected, *, baudrate=115200, bytesize=8, parity="N",
                   stopbits=1, xonxoff=False, rtscts=False, dsrdtr=False, dtr=True, rts=False):
        import serial

        def open_port():
            options = dict(baudrate=baudrate, bytesize=bytesize, parity=parity, stopbits=stopbits,
                           xonxoff=xonxoff, rtscts=rtscts, dsrdtr=dsrdtr, timeout=.06, write_timeout=1)
            port = serial.serial_for_url(name, do_not_open=True, **options)
            port.dtr, port.rts = dtr, rts
            port.open()
            return port

        opening = asyncio.create_task(asyncio.to_thread(open_port))
        try:
            port = await asyncio.shield(opening)
        except asyncio.CancelledError:
            try:
                port = await opening
            except OSError:
                pass
            else:
                await asyncio.to_thread(port.close)
            raise
        return cls(port, disconnected)

    def record(self, direction, data):
        if self.private:
            return
        self.totals[direction] += len(data)
        if len(self.traffic) == self.traffic.maxlen:
            self.dropped += 1
        self.traffic.append(Traffic(time.time(), direction, data))

    async def read(self):
        try:
            while True:
                raw = await asyncio.to_thread(self.port.read, min(4096, self.port.in_waiting or 1))
                if raw:
                    self.record("RX", raw)
                    for line in self.lines.feed(raw):
                        if self.waiter:
                            callback = self.waiter
                            callback(line)
        except (OSError, ConnectionError):
            if not self.closing:
                self.disconnected()

    async def write(self, data):
        written = await asyncio.to_thread(self.port.write, data)
        if written != len(data):
            raise IOError("串口写入不完整")
        self.record("TX", data)

    async def raw_write(self, data):
        if SENSITIVE.search(data):
            raise ValueError("请通过 Wi-Fi 设置配网")
        async with self.lock:
            await self.write(data)

    async def transaction(self, data, match, timeout=2):
        future = asyncio.get_running_loop().create_future()

        def receive(line):
            if not future.done() and match(line):
                future.set_result(line)

        self.waiter = receive
        try:
            await self.write(data)
            return await asyncio.wait_for(future, timeout)
        finally:
            self.waiter = None

    async def stick_exchange(self, data, match):
        def candidate(line):
            if line.startswith(b"LUMA ERR"):
                return True
            return line.startswith(b"LUMA RX ") and bool(re.fullmatch(rb"[0-9A-Fa-f]+", line[8:])) and (
                len(line[8:]) % 2 == 0 and match(bytes.fromhex(line[8:].decode("ascii"))))

        async with self.lock:
            line = await self.transaction(stick.serial_line(data), candidate)
        if line.startswith(b"LUMA ERR"):
            raise ValueError(line.decode("ascii", "replace"))
        return bytes.fromhex(line[8:].decode("ascii"))

    async def board_query(self, command, prefix):
        wire = command.encode()
        echo = b"[cmd] " + wire + b" -> "

        def unwrap(row):
            return row.removeprefix(echo)

        async with self.lock:
            reply = await self.transaction(wire + b"\n", lambda row: unwrap(row).startswith(prefix))
            return unwrap(reply)

    async def board_frame(self, frame):
        response = await self.board_query(frame.decode().rstrip("\n"), (b"OK:queued", b"ERR:"))
        if response != b"OK:queued":
            raise ValueError(response.decode("ascii", "replace"))
        return "已入队"

    async def network(self, commands=()):
        async with self.lock:
            self.private = True
            try:
                for command in commands:
                    reply = await self.transaction(command.encode() + b"\n", lambda row: row.startswith(b"NET:"))
                    if reply != (b"NET:saved" if command in ("NETSAVE", "NETOFF") else b"NET:ok"):
                        raise ValueError("配网失败，请检查参数和板载播放状态")
                return await self.transaction(b"NET?\n", lambda row: re.fullmatch(rb"W[0-3]:[\d.]+", row))
            finally:
                self.private = False

    async def close(self):
        self.closing = True
        self.reader.cancel()
        await asyncio.gather(self.reader, return_exceptions=True)
        await asyncio.to_thread(self.port.close)


async def scan_ble(duration=4):
    from bleak import BleakScanner

    found = await BleakScanner.discover(timeout=duration, return_adv=True)
    results = []
    for device, adv in found.values():
        uuids = {value.lower() for value in adv.service_uuids}
        role = ("transmitter" if uuids & {TX_LUMA_SERVICE, TX_CTRL_SERVICE} else
                "stick" if stick.SERVICE_UUID in uuids or
                (len(adv.manufacturer_data.get(0x02E5, b"")) == 4 and
                 adv.manufacturer_data[0x02E5][0] == 1) else "")
        name = adv.local_name or device.name or "未命名蓝牙设备"
        results.append((device, name, adv.rssi, role))
    return sorted(results, key=lambda row: (not row[3], -row[2]))


class BleChannel:
    kind = "ble"

    def __init__(self, client, role):
        self.client = client
        self.role = role
        self.lock = asyncio.Lock()
        self.waiter = None
        self.network_supported = False
        self.bssid_note = b""
        self.bssid_ready = asyncio.Event()
        self.bump_notes = deque(maxlen=16)

    @classmethod
    async def open(cls, device, role, stage, disconnected):
        from bleak import BleakClient
        from bleak.exc import BleakError

        # The WinRT backend discovers requested services during connect.
        services = [stick.SERVICE_UUID] if role == "stick" else [TX_LUMA_SERVICE, TX_CTRL_SERVICE]
        for cached in (True, False):
            stage("连接蓝牙")
            live = asyncio.Event()
            def on_disconnect(_client, armed=live):
                if armed.is_set():
                    disconnected()
            client = BleakClient(device, services=services, timeout=12,
                                 disconnected_callback=on_disconnect,
                                 winrt={"use_cached_services": cached})
            channel = cls(client, role)
            try:
                stage("连接并发现 GATT 服务" if cached else "重新发现 GATT 服务")
                await asyncio.wait_for(client.connect(), 14)
                if role == "stick":
                    expected = {stick.SERVICE_UUID: (stick.COMMAND_UUID, stick.STATUS_UUID)}
                    status_uuid = stick.STATUS_UUID
                else:
                    expected = {TX_LUMA_SERVICE: (TX_LUMA_CHAR,),
                                TX_CTRL_SERVICE: (TX_CTRL_CHAR, TX_STATUS_CHAR)}
                    status_uuid = TX_STATUS_CHAR
                for uuid, chars in expected.items():
                    service = client.services.get_service(uuid)
                    if service is None or any(service.get_characteristic(char) is None for char in chars):
                        raise ValueError("GATT 缺少所选设备必需的服务或特征")
                stage("订阅状态通知")
                await asyncio.wait_for(client.start_notify(status_uuid, channel.receive), 6)
                channel.network_supported = client.services.get_characteristic(TX_NET_CHAR) is not None
            except (TimeoutError, BleakError, OSError, ValueError):
                await channel.close()
                if not cached:
                    raise
            except asyncio.CancelledError:
                await channel.close()
                raise
            else:
                if not client.is_connected:
                    raise ConnectionError("蓝牙连接已断开")
                live.set()
                return channel

    def receive(self, _sender, raw):
        packet = bytes(raw)
        if self.role == "stick" and packet:
            if packet[0] == 0x23:
                self.bssid_note = packet
                self.bssid_ready.set()
            elif packet[0] in (0x38, 0x39):
                self.bump_notes.append(packet)
        if self.waiter:
            self.waiter(packet)

    async def transaction(self, uuid, data, match, write_timeout=4):
        future = asyncio.get_running_loop().create_future()

        def receive(packet):
            if not future.done() and match(packet):
                future.set_result(packet)

        self.waiter = receive
        try:
            await asyncio.wait_for(self.client.write_gatt_char(uuid, data, response=True), write_timeout)
            return await asyncio.wait_for(future, 3)
        finally:
            self.waiter = None

    async def stick_exchange(self, data, match):
        async with self.lock:
            return await self.transaction(stick.COMMAND_UUID, data, match)

    async def board_query(self, command, prefix):
        async with self.lock:
            return await self.transaction(TX_CTRL_CHAR, command.encode(), lambda packet: packet.startswith(prefix))

    async def board_frame(self, data):
        async with self.lock:
            await asyncio.wait_for(self.client.write_gatt_char(TX_LUMA_CHAR, data, response=False), 4)
        return "已提交 · 无逐帧确认"

    async def network(self, commands=()):
        if not self.network_supported:
            raise ValueError("发射板固件没有加密配网特征")
        async with self.lock:
            for command in commands:
                reply = await self.transaction(TX_NET_CHAR, command.encode(),
                                               lambda packet: packet.startswith(b"NET:"), 20)
                if reply != (b"NET:saved" if command in ("NETSAVE", "NETOFF") else b"NET:ok"):
                    raise ValueError("配网失败，请检查配对、参数和板载播放状态")
            return await self.transaction(TX_CTRL_CHAR, b"NET?",
                                          lambda packet: re.fullmatch(rb"W[0-3]:[\d.]+", packet))

    async def close(self):
        try:
            await asyncio.wait_for(self.client.disconnect(), 3)
        except (TimeoutError, OSError):
            pass
