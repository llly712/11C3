"""Pure protocol helpers for the 11C3 D8/D9 transmitter and serial controls."""
from dataclasses import dataclass

TLV_HEAD = b"\xeb\x90"
TLV_TAIL = 0xED
CMD_STREAM = 0xD8
CMD_EFFECT = 0xD9


def tlv(cmd: int, payload: bytes) -> bytes:
    if not 0 <= cmd <= 255 or len(payload) > 127:
        raise ValueError("invalid TLV command or payload length")
    length = 1 + len(payload)
    body = bytes((length, cmd)) + payload
    return TLV_HEAD + body + bytes((sum(body) & 255, TLV_TAIL))


def decode_d8(payload: bytes):
    """Return 10 tuples (effect, R, G, B), RGB expanded from 4 to 8 bits."""
    if len(payload) != 20:
        raise ValueError("D8 payload must be 20 bytes")
    return tuple(((payload[i] >> 4) & 15,
                  (payload[i] & 15) * 17,
                  (payload[i + 1] >> 4) * 17,
                  (payload[i + 1] & 15) * 17) for i in range(0, 20, 2))


def encode_d8(channels):
    """Encode exactly 10 (effect,R,G,B) channels into EB90 D8 TLV.

    The hardware accepts 10 input channels; RF forwards the first 9.
    RGB values are rounded to nearest 4-bit level.
    """
    channels = tuple(channels)
    if len(channels) != 10:
        raise ValueError("D8 requires exactly 10 channels")
    out = bytearray()
    for item in channels:
        if len(item) != 4:
            raise ValueError("channel must be (effect,r,g,b)")
        fx, r, g, b = item
        if not 0 <= fx <= 15 or any(not 0 <= v <= 255 for v in (r,g,b)):
            raise ValueError("effect must be 0..15 and RGB 0..255")
        q = [round(v / 17) for v in (r,g,b)]
        out.extend((fx << 4 | q[0], q[1] << 4 | q[2]))
    return tlv(CMD_STREAM, bytes(out))


def encode_d8_air(channels):
    channels = tuple(channels)
    padded = (channels + (channels[0],) * 10)[:10]
    data = bytes((CMD_STREAM,)) + encode_d8(padded)[4:22] + bytes(1)
    return data + bytes(((0x96 + sum(data)) & 255,))


def encode_d9_air(rgb, effect=0, brightness=100, duration=0, zone=None, stick=None, motor=0, follow=False):
    if zone is not None and stick is not None:
        raise ValueError("choose either zone or stick")
    mode = 1 if zone is not None else 2 if stick is not None else 0
    target = zone if zone is not None else stick if stick is not None else 0
    try: color = bytes.fromhex(rgb.lstrip("#"))
    except ValueError as exc: raise ValueError("RGB must be RRGGBB") from exc
    if len(color) != 3 or not 0 <= target <= 65535 or not 0 <= duration <= 65535:
        raise ValueError("invalid RGB, target, or duration")
    if not 0 <= effect <= 11 or not 0 <= brightness <= 100 or not 0 <= motor <= 15:
        raise ValueError("effect 0..11, brightness 0..100, motor 0..15")
    data = bytes((0xD9, mode << 6 | effect << 2)) + target.to_bytes(2,"big") + color + bytes((brightness, motor << 4 | int(bool(follow)))) + duration.to_bytes(2,"little")
    return data + bytes(((0x96 + sum(data)) & 255,))


def encode_d9(rgb, effect=0, brightness=100, duration=0, zone=None, stick=None, motor=0, follow=False, tlv_frame=False):
    frame = encode_d9_air(rgb, effect, brightness, duration, zone, stick, motor, follow)
    if tlv_frame:
        return tlv(CMD_EFFECT, frame[1:-1])
    return ("D9:" + frame.hex(" ").upper() + "\n").encode()


def serial_command(command: str) -> bytes:
    """Validate and encode supported transmitter console command with LF."""
    c = command.strip()
    if c in {"PLAY", "STOP", "PAUSE", "NEXT", "LIST", "STATUS"}:
        pass
    elif c.startswith(("BRIGHT:", "LOAD:")):
        if not c.partition(":")[2]: raise ValueError("command value required")
    else:
        raise ValueError("unsupported console command")
    return (c + "\n").encode("utf-8")

# Compatibility with tools/d9.py naming.
encode = encode_d9
