"""Serial utility data formatting and conservative timed-send rules."""

import re

SENSITIVE = re.compile(rb"(?im)(?:^|[\r\n])[ \t]*(?:NET(?:BEGIN|\+|SAVE|OFF)|SETAP:|SETSTA:)")


def encode(text, hexadecimal=False, encoding="utf-8", ending=""):
    if hexadecimal:
        compact = re.sub(r"\s+", "", text)
        if not re.fullmatch(r"[0-9a-fA-F]*", compact):
            raise ValueError("HEX 含有非十六进制字符")
        if len(compact) % 2:
            raise ValueError("HEX 字节必须包含偶数位")
        return bytes.fromhex(compact)
    suffixes = {"": "", "LF": "\n", "CR": "\r", "CRLF": "\r\n"}
    if encoding not in ("utf-8", "gbk", "ascii") or ending not in suffixes:
        raise ValueError("文本编码或行尾格式无效")
    return (text + suffixes[ending]).encode(encoding)


TEMPLATES = {
    "stick": ("LUMA RGB?", "LUMA RF?", "LUMA PM?"),
    "transmitter": ("STATUS", "LIST", "GETCFG", "NET?"),
}


def timed_allowed(data, identified):
    return not SENSITIVE.search(data) and (
        not identified or data.strip() in {item.encode() for item in TEMPLATES.get(identified, ())})
