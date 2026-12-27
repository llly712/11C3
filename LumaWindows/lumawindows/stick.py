"""11C3 V2 stick wire codecs (BLE and USB serial)."""
from __future__ import annotations
from dataclasses import dataclass
import re
import struct

SERVICE_UUID = "3276776f-6c66-616d-756c-000000000001"
COMMAND_UUID = "3276776f-6c66-616d-756c-000000000002"
STATUS_UUID = "3276776f-6c66-616d-756c-000000000003"
TOKEN = b"LUMA"

def command(cmd: int, payload: bytes = b"") -> bytes:
    if not 0 <= cmd <= 255 or len(payload) > 255: raise ValueError("cmd/payload out of range")
    return bytes((cmd, len(payload))) + payload

def parse_frames(data: bytes) -> list[bytes]:
    out=[]; i=0
    while i+2 <= len(data):
        n=data[i+1]; end=i+2+n
        if end>len(data): break
        out.append(data[i:end]); i=end
    return out

def serial_line(frame: bytes, token: bytes = TOKEN) -> bytes:
    if len(frame)<2 or frame[1] != len(frame)-2: raise ValueError("invalid command frame")
    return b"LUMA TX " + token + b" " + frame.hex().upper().encode() + b"\n"

def d9_frame(rgb=(255,255,255), effect=0, target_mode=0, target=0, brightness=100, motor=0, duration_ms=0) -> bytes:
    r,g,b=rgb
    if target_mode not in (0,1,2) or not 0<=effect<=15: raise ValueError("invalid mode/effect")
    if any(not 0<=x<=255 for x in rgb) or not 0<=brightness<=100 or not 0<=target<=65535 or not 0<=motor<=255 or not 0<=duration_ms<=65535: raise ValueError("field out of range")
    f=(target_mode<<6)|(effect<<2)
    body=bytes((0xD9,f,target>>8,target&255,r,g,b,brightness,motor))+struct.pack('<H',duration_ms)
    return body+bytes(((0x96+sum(body))&255,))

def rf_query() -> bytes: return b"LUMA RF?\n"
_RF=re.compile(r"RF D8=(\d+) D9=(\d+) enabled=(\d) ch=(\d+) active=(\d) rgb=([0-9A-Fa-f]{6}) fx=(\d+) mode=(D8|D9) lit=(\d+)")
@dataclass(frozen=True)
class RFStatus:
    d8:int; d9:int; enabled:bool; channel:int; active:bool; rgb:str; effect:int; mode:str; lit:bool
def parse_rf_status(line: str) -> RFStatus:
    m=_RF.search(line)
    if not m: raise ValueError("not an RF status line")
    a,b,en,ch,act,rgb,fx,mode,lit=m.groups()
    return RFStatus(int(a),int(b),en=="1",int(ch),act=="1",rgb.upper(),int(fx),mode,lit=="1")
