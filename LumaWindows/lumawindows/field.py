"""power-v16 top-level commands. No config writes or local time extrapolation."""
import struct
from dataclasses import dataclass
REPORT = struct.Struct('<BBBHIIH3sBB')
ACTIONS = ('交回本地','强制退出','解除静默')

@dataclass(frozen=True)
class Field:
    flags:int
    kind:int
    target:int
    matches:int
    remaining_ms:int
    mute_s:int
    rgb:str
    effect:int
    channel:int

    @property
    def enabled(self):return bool(self.flags&1)
    @property
    def active(self):return bool(self.flags&2)
    @property
    def muted(self):return bool(self.flags&4)
    @property
    def lit(self):return bool(self.flags&8)
    @property
    def running(self):return bool(self.flags&16)
    @property
    def target_name(self):
        return ('尚未匹配',f'D8 通道 {self.target}','D9 全员',
                f'D9 分区 {self.target}',f'D9 点名 0x{self.target:04X}')[self.kind]

def parse(raw):
    if len(raw)!=REPORT.size or raw[0]!=0x27:
        raise ValueError('0x27 回包不完整，请确认固件为 power-v16 或更新版本')
    _,flags,kind,target,count,hold,mute,rgb,fx,ch=REPORT.unpack(raw)
    if kind>4 or hold>300000 or mute>300 or ch>8:
        raise ValueError('0x27 场控状态字段越界')
    return Field(flags,kind,target,count,hold,mute,rgb.hex().upper(),fx,ch)

def read(link):
    try:return parse(link.req(0x27))
    except (ValueError,TimeoutError) as e:
        raise ValueError(f'场控状态不可用，请检查连接及 power-v16 固件 · {e}') from e

def act(link,action):
    if action not in range(3):raise ValueError('无效场控操作')
    read(link)
    reply=link.req(0x28,bytes([action]))
    if reply==b'\x28\x02':raise PermissionError('BLE 未鉴权，请重新连接荧光棒')
    if reply!=b'\x28\x01':raise ValueError('0x28 操作失败 · '+reply.hex())
    return read(link)
