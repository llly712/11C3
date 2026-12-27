"""Version-gated settings identified from current stick firmware."""

from dataclasses import dataclass
from struct import pack, unpack

from .protocol import rgb


@dataclass(frozen=True)
class Setting:
    key: int
    title: str
    size: int = 1
    minimum: int = 0
    maximum: int = 255
    unit: str = ""
    usb: bool = False
    kind: str = "numeric"
    choices: tuple[tuple[int, str], ...] = ()

    def text(self, value):
        if self.kind == "color":
            return value.hex().upper()
        if self.kind == "policy":
            return " / ".join(map(str, unpack("<4H", value)))
        return str(int.from_bytes(value, "little", signed=self.minimum < 0))

    def from_text(self, text):
        if self.kind == "color":
            return rgb(text)
        if self.kind == "policy":
            fields = tuple(int(item.strip()) for item in text.split("/"))
            if len(fields) != 4:
                raise ValueError("依次填写休眠分钟 / 容量 mAh / 保留 mAh / 扫描分钟")
            sleep, capacity, reserve, scan = fields
            if not (0 <= sleep <= 43200 and 1 <= capacity <= 10000 and
                    0 <= reserve <= capacity and 0 <= scan <= 1440):
                raise ValueError("请检查休眠时间、容量和扫描间隔")
            return pack("<4H", *fields)
        value = int(text)
        if self.choices and value not in dict(self.choices):
            raise ValueError(f"请选择有效的{self.title}")
        if self.key == 0x35 and value not in (100, 500):
            raise ValueError("USB 限流仅支持 100 或 500 mA")
        if not self.minimum <= value <= self.maximum:
            raise ValueError(f"{self.title}范围为 {self.minimum}–{self.maximum}")
        return value.to_bytes(self.size, "little", signed=self.minimum < 0)


GROUPS = {
    "灯光": (
        Setting(0x01, "亮度上限", maximum=100, unit="%", usb=True),
        Setting(0x0D, "开机亮度", maximum=100, unit="%"),
        Setting(0x0B, "开机使用预设", maximum=1, kind="switch"),
        Setting(0x0C, "开机预设", maximum=4, choices=tuple(enumerate(("常亮", "呼吸", "彩虹", "打歌", "爆闪")))),
        Setting(0x36, "预设亮度", maximum=100, unit="%", usb=True),
        Setting(0x1C, "灯效速度", minimum=10, unit="%", usb=True),
        Setting(0x34, "渐变时长", 2, maximum=5000, unit="ms", usb=True),
        Setting(0x37, "满电提示色", 3, usb=True, kind="color"),
        Setting(0x39, "白平衡", 3, usb=True, kind="color"),
    ),
    "电池": (
        Setting(0x0A, "空闲关灯", 2, maximum=65535, unit="分钟"),
        Setting(0x33, "省电档位", maximum=2, usb=True, choices=((0, "自动"), (1, "至少二级"), (2, "始终三级"))),
        Setting(0x35, "USB 输入限流", 2, minimum=100, maximum=500, usb=True, choices=((100, "100 mA"), (500, "500 mA"))),
        Setting(0x38, "休眠和电池策略", 8, unit="休眠分钟 / 容量 mAh / 保留 mAh / 扫描分钟", usb=True, kind="policy"),
    ),
    "无线": (
        Setting(0x19, "433 接收", maximum=1, kind="switch", usb=True),
        Setting(0x07, "接收通道", maximum=8),
        Setting(0x28, "区号", 2, maximum=65535),
        Setting(0x27, "433 振动通道", choices=tuple((i, str(i)) for i in range(9)) + ((255, "关闭"),)),
    ),
    "近场": (
        Setting(0x2A, "近场互动", maximum=1, kind="switch"),
        Setting(0x2B, "近场色", 3, kind="color"),
        Setting(0x2C, "近场振动", maximum=1, kind="switch"),
        Setting(0x31, "近场振动时长", 2, maximum=65535, unit="ms"),
        Setting(0x32, "近场振动强度", maximum=100, unit="%", usb=True),
        Setting(0x30, "碰一碰灵敏度", minimum=-127, maximum=0, unit="dBm"),
        Setting(0x2D, "人群判定数量", 2, minimum=1, maximum=65535, unit="支"),
        Setting(0x2E, "开始亮灯信号", minimum=-127, maximum=0, unit="dBm"),
        Setting(0x2F, "满亮信号", minimum=-127, maximum=0, unit="dBm"),
    ),
    "马达": (
        Setting(0x02, "振动事件掩码", maximum=63),
        Setting(0x23, "节拍强度", maximum=100, unit="%", usb=True),
        Setting(0x25, "按键强度", maximum=100, unit="%", usb=True),
        Setting(0x26, "找回强度", maximum=100, unit="%", usb=True),
        Setting(0x32, "近场强度", maximum=100, unit="%", usb=True),
        Setting(0x1F, "节拍时长", 2, maximum=1000, unit="ms", usb=True),
        Setting(0x21, "按键时长", 2, maximum=65535, unit="ms"),
        Setting(0x22, "找回时长", 2, maximum=65535, unit="ms"),
        Setting(0x31, "近场时长", 2, maximum=65535, unit="ms"),
    ),
}
SETTINGS = {setting.key: setting for group in GROUPS.values() for setting in group}
