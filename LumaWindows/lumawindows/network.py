"""11C3 board LAN control, using Python's standard HMAC implementation."""

import asyncio
import hmac
from ipaddress import IPv4Address, IPv4Network
import re
import time

from . import radio

PRIVATE_LANS = tuple(map(IPv4Network, ("10.0.0.0/8", "172.16.0.0/12",
                                       "192.168.0.0/16", "169.254.0.0/16")))
CODE = re.compile(r"[a-zA-Z0-9]{12,32}")


def setup_lines(mode, ssid, password, code):
    if mode == 0:
        return ("NETOFF",)
    name, secret = ssid.encode(), password.encode()
    if (mode not in (1, 2) or not ssid.strip() or not 1 <= len(name) <= 32
            or not 8 <= len(secret) <= 63 or b"\0" in name + secret):
        raise ValueError("请检查网络模式、SSID（1–32 字节）和密码（8–63 字节）")
    if not CODE.fullmatch(code) or password == code:
        raise ValueError("请设置独立的 12–32 位字母数字连接码")
    data = f"{mode}:{name.hex().upper()}:{secret.hex().upper()}:{code}"
    return ("NETBEGIN", *("NET+" + data[i:i + 16] for i in range(0, len(data), 16)), "NETSAVE")


def valid_d9_tlv(frame):
    return (len(frame) == 16 and frame[:4] == b"\xeb\x90\x0b\xd9"
            and frame[-1] == radio.TLV_TAIL and frame[-2] == sum(frame[2:-2]) & 255
            and frame[4] >> 6 <= 2 and (frame[4] >> 2) & 15 <= 11
            and frame[4] & 3 == 0 and frame[10] <= 100)


class WifiChannel:
    kind = "wifi"

    def __init__(self, reader, writer, code, challenge, timeout=3):
        self.reader, self.writer = reader, writer
        self.key = code.encode("ascii")
        self.challenge = challenge
        self.timeout = timeout
        self.lock = asyncio.Lock()
        self.last_frame = float("-inf")

    @classmethod
    async def connect(cls, host, code):
        address = IPv4Address(host)
        if not any(address in network for network in PRIVATE_LANS) or not CODE.fullmatch(code):
            raise ValueError("请填写本地 IPv4 地址和 12–32 位字母数字连接码")
        reader, writer = await asyncio.wait_for(asyncio.open_connection(str(address), 32712), 4)
        try:
            challenge = await asyncio.wait_for(reader.readexactly(16), 3)
        except (Exception, asyncio.CancelledError):
            writer.close()
            raise
        return cls(reader, writer, code, challenge)

    def tag(self, body):
        return hmac.digest(self.key, self.challenge + body, "sha256")[:16]

    async def exchange(self, body=bytes(16)):
        if body != bytes(16) and not valid_d9_tlv(body):
            raise ValueError("Wi-Fi 只接收状态查询或有效 D9 TLV")
        async with self.lock:
            try:
                async with asyncio.timeout(self.timeout):
                    self.writer.write(body + self.tag(body))
                    await self.writer.drain()
                    packet = await self.reader.readexactly(33)
                if not hmac.compare_digest(self.tag(packet[:17]), packet[17:]):
                    raise ConnectionError("发射板身份校验失败")
                status = packet[0]
                if status > 2:
                    raise ConnectionError("发射板回复未知状态")
                self.challenge = packet[1:17]
                return status
            except (Exception, asyncio.CancelledError):
                await self.close()
                raise

    async def status(self):
        result = await self.exchange()
        if result == 2:
            raise ValueError("发射板暂时无法处理状态请求")
        return "playing" if result == 1 else "idle"

    async def board_frame(self, frame):
        due = self.last_frame + .110
        while (remaining := due - time.perf_counter()) > 0:
            await asyncio.sleep(remaining)
        try:
            result = await self.exchange(frame)
        finally:
            self.last_frame = time.perf_counter()
        if result:
            raise ValueError("请先暂停板载节目" if result == 1 else "发射板未接受灯帧")
        return "已入队"

    async def close(self):
        self.key = b""
        self.writer.close()
        try:
            await asyncio.wait_for(self.writer.wait_closed(), .5)
        except (TimeoutError, OSError):
            pass
