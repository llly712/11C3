"""Build a D9 serial line or Luma TLV. Only transmit when --port is specified."""
import argparse


def encode(rgb, effect=0, brightness=100, duration=0, zone=None, stick=None,
           motor=0, follow=False, tlv=False):
    if zone is not None and stick is not None:
        raise ValueError("choose either --zone or --stick")
    mode = 1 if zone is not None else 2 if stick is not None else 0
    target = zone if mode == 1 else stick if mode == 2 else 0
    color = bytes.fromhex(rgb.lstrip("#"))
    if len(color) != 3 or not 0 <= target <= 65535 or not 0 <= duration <= 65535:
        raise ValueError("expected RRGGBB and unsigned 16-bit target and duration")
    if not 0 <= effect <= 11 or not 0 <= brightness <= 100 or not 0 <= motor <= 15:
        raise ValueError("effect 0..11, brightness 0..100, motor 0..15")
    flags = mode << 6 | effect << 2
    data = (bytes([0xd9, flags]) + target.to_bytes(2, "big") + color +
            bytes([brightness, motor << 4 | int(follow)]) + duration.to_bytes(2, "little"))
    if tlv:
        body = bytes([len(data)]) + data
        return b"\xeb\x90" + body + bytes([sum(body) & 255, 0xed])
    frame = data + bytes([(0x96 + sum(data)) & 255])
    return ("D9:" + frame.hex(" ").upper() + "\n").encode()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("rgb", help="RRGGBB")
    for name in ("effect", "duration", "motor", "brightness", "zone", "stick"):
        default = 100 if name == "brightness" else None if name in ("zone","stick") else 0
        parser.add_argument("--"+name, type=lambda n: int(n, 0), default=default)
    parser.add_argument("--follow", action="store_true")
    parser.add_argument("--tlv", action="store_true")
    parser.add_argument("--port")
    args = vars(parser.parse_args())
    port = args.pop("port")
    packet = encode(**args)
    print(packet.hex(" ") if args["tlv"] else packet.decode().strip())
    if not port:
        return
    import serial
    device = serial.Serial(None, 115200, timeout=.2, write_timeout=1)
    device.port, device.dtr, device.rts = port, True, False
    device.open()
    with device:
        device.reset_input_buffer()
        device.write(packet)
        device.flush()
        if not args["tlv"]:
            for _ in range(15):
                line = device.readline().strip()
                if line == b"OK:queued":
                    print("OK:queued")
                    return
                if line.startswith(b"ERR:"):
                    raise SystemExit(line.decode())
            raise SystemExit("No queue acknowledgement")


if __name__ == "__main__":
    main()
