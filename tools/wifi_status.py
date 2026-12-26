"""Read one authenticated status response from a local 11C3 transmitter."""
import argparse
import getpass
import hmac
import ipaddress
import re
import socket


def read_exact(sock, count):
    data = bytearray()
    while len(data) < count:
        part = sock.recv(count - len(data))
        if not part:
            raise ConnectionError("连接中断，请检查连接码和设备状态")
        data.extend(part)
    return bytes(data)


def status(sock, code):
    if not re.fullmatch("[A-Za-z0-9]{12,32}", code):
        raise ValueError("连接码应为 12–32 位字母或数字")
    key = code.encode("ascii")
    challenge = read_exact(sock, 16)
    query = bytes(16)
    sock.sendall(query + hmac.digest(key, challenge + query, "sha256")[:16])
    reply = read_exact(sock, 33)
    tag = hmac.digest(key, challenge + reply[:17], "sha256")[:16]
    if not hmac.compare_digest(tag, reply[17:]):
        raise ValueError("发射板身份校验失败")
    return reply[0]


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("host", type=ipaddress.IPv4Address)
    args = parser.parse_args()
    if not any(args.host in ipaddress.ip_network(net) for net in
               ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16")):
        parser.error("请输入发射板的局域网 IPv4 地址")
    code = getpass.getpass("发射板连接码: ")
    try:
        with socket.create_connection((str(args.host), 32712), timeout=4) as sock:
            result = status(sock, code)
        print({0: "可接收灯帧", 1: "独立播放中", 2: "请求被拒绝"}.get(result, "未知状态"))
    except (ValueError, OSError) as error:
        parser.error(str(error))
