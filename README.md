# 11C3 433信号发射板

## Windows 客户端 · LumaWindows

[下载 Windows x64 安装版和便携版](https://github.com/llly712/11C3/releases/tag/windows-v0.1.3) · [源码与构建说明](LumaWindows/) · [自动生成 CSV 工具](tools/lightdemo/)

支持 USB、蓝牙和发射板 Wi-Fi。可编辑灯谱时间轴和片段振动，使用本地图片取色或可选的大模型设计灯光，导出普通 RGB、D8 或 D9 CSV。

## Android 客户端 · 天依荧光棒

[下载 LumaMobile 1.6 APK](https://github.com/llly712/11C3/releases/download/v1.6/LumaMobile-1.6.apk) · [源码、截图和构建说明](LumaMobile/) · [发射板与白平衡](LumaMobile/发射板与白平衡.md)

支持 Android 8.0 及以上。荧光棒使用蓝牙，发射板可选蓝牙或本地 Wi-Fi。控制页支持调色、灯效和分区，灯谱页可新建、编辑和播放 CSV。没有硬件也可以体验模拟设备。

### 1.6 · 从音乐和图片生成灯谱

打开 **灯谱 → 自动生成灯谱**，选择本地音频或视频，选一张图片提取主色，或直接输入色号。可生成 D9、D8 或通用 RGB CSV。选中片段后可调整亮度和起点短振，打开「设备预览」即可边改边看。D8 没有独立振动字段。公开版发射板仍使用 D9 发送。

在 **设置 → 设备信息** 查看荧光棒保存的最近一批 BSSID、信号强度和时间。常规生成完全离线，可选模型配色的数据范围见[使用说明](LumaMobile/#自动生成灯谱)。

### 发射板 Wi-Fi

1. [下载公开版发射板固件](https://github.com/llly712/11C3/releases/download/v1.6/11C3-TX-D9-v1.6-app-0x10000.bin)，核对[固件升级说明](WIFI.md#固件升级)。仅安装 App 不会升级发射板。
2. 首次用蓝牙连接发射板，进入「设置 → Wi-Fi」，选择开热点或连接 2.4 GHz 路由器。设好 Wi-Fi 密码和独立连接码，保存后保持供电至少 15 秒。
3. 手机连到发射板热点或同一路由器。在设备列表选择「通过 Wi-Fi 连接发射板」，填写板端 IP 和连接码。接入后默认待机，先确认控制范围再开灯。

| 开启发射板热点 | 查看发射板地址 | 通过 Wi-Fi 连接 |
| :---: | :---: | :---: |
| ![创建热点](LumaMobile/screenshots/hotspot.png) | ![网络状态](LumaMobile/screenshots/saved.png) | ![输入地址和连接码](LumaMobile/screenshots/join.png) |

[Wi-Fi 配网与 TCP 接口](WIFI.md) · [D9 灯帧与串口、蓝牙接口](D9.md) · [全部发布文件](https://github.com/llly712/11C3/releases/tag/v1.6)

## 项目简介

本项目是一个面向演唱会应援棒的 **433MHz 无线场控系统**，用一块 ESP32-C3 Mini 当作"发射器"，配合 F113 433MHz 射频模块，把上位机或手机编排好的灯光序列，实时通过 433MHz 协议发送给应援棒。

整体定位是一套"**协议转换层**"：上位机只需要提供 10 通道的灯光颜色数据，本项目负责把它编码成应援棒能识别的 433MHz 空口帧并发射出去，也支持脱离电脑独立播放保存在 Flash 里的灯光节目。

> **合规说明**：本项目仅用于 **技术研究与学习** 用途。涉及 433MHz 射频发射，请务必遵守当地无线电管理法规；请勿将本项目用于任何未经授权的演出、集会或现场干扰，亦不得用于任何商业用途或侵犯他人权益的活动。因使用本项目产生的任何后果，由使用者自行承担。
>
> 公开固件使用 D9 场控。详见 [D9 帧和 Python 调用说明](D9.md)。

## 项目功能

* **独立播放模式**：支持通过 BLE / 串口上传 CSV 灯光序列到设备 Flash，脱离电脑后按时间戳自动播放，也可接入上位机统一控制；
* **下位机模式**：电脑上位机 / 手机 App 通过 USB、BLE 或 Wi-Fi 下发实时灯光帧，设备转发为 433MHz 空口信号；
* **10 通道实时调色**：每通道独立 4bit RGB（0-15）与功能码（常亮 / 呼吸 / 双闪 / 彩虹），支持整机实时变色；
* **内置动作**：单按钮实现 短按=播放/暂停、双击=下一节目、长按=亮度循环、超长按=恢复出厂；
* **多节目管理**：可保存多个灯光序列节目，支持列表查询、加载、删除与工厂复位。

## 项目参数

* **主控**：ESP32-C3 Mini（RISC-V，原生 USB-CDC）；
* **射频**：F113 433MHz ASK/OOK 发射模块，VCC 3.3V，DATA 直连 GPIO3；
* **空口协议**：433.92 MHz OOK，250 µs 位宽，D9 全员、分区、点名控制；
* **按钮**：GPIO5 单按键，内部上拉，一端接 GND；
* **存储**：LittleFS 节目存储（`/seq/<name>.bin` 二进制格式），NVS 保存配置（RF 波特率、亮度等）；
* **上位机链路**：
  * 串口：USB 直连，115200 bps；
  * BLE：服务 `7e570001-...`（兼容 LumaFlow），控制服务 `c3a50001-...`；
  * Wi-Fi 通过 TCP 32712 接收经过认证的 D9 控制请求。
* **容量限制**：最多保存 16 个节目，单节目最多 16384 帧，节目名 ≤ 32 字符；
* **可调参数**：RF 波特率（默认 9600，范围 300-20000）、前导字节数（0-32）、编码模式（NRZ/UART）、电平反转、全局亮度、循环播放。

## 原理解析（硬件说明）

核心思想：ESP32-C3 通过 RMT 外设在 GPIO3 上产生精确的 OOK 位流，驱动 F113 模块把 TTL 电平调制到 433.92MHz 载波上，被接收端（如应援棒内的 SYN480R 类芯片）解调并执行。

ESP32-C3 Mini 的 GPIO3 作为 RMT 输出，直接驱动 F113 模块 DATA 引脚；F113 另接 VCC(3.3V) 与 GND。RMT 以 250µs 为单位生成同步前缀与数据位扩展位流，再按帧间低电平间隔连续发送，形成接收端可识别的 433MHz 空口波形。

GPIO5 接单按键，另一端接 GND，内部上拉、按下为低；用于短按/双击/长按/超长按的交互控制。可选板载 WS2812 状态灯（本设计中板子无板上灯，代码以 `#ifdef PIN_STATUS_LED` 做兼容保护）。

上位机可通过 USB 串口、BLE 或 Wi-Fi 写入 D9 帧。LumaMobile 播放多通道 CSV 时，将所选通道的灯色发送到当前控制范围。

## App 界面

以下为天依荧光棒在 Android 模拟器上的运行截图。点击左上角设备名即可切换荧光棒和发射板，也可以先体验模拟设备。

| 荧光棒调色 | 发射板分区控制 | CSV 灯谱编辑 |
| :---: | :---: | :---: |
| ![荧光棒与矩形色盘](LumaMobile/screenshots/light.png) | ![控制第 36 区的呼吸灯效](LumaMobile/screenshots/zone.png) | ![选择片段并修改色号、时长和渐变](LumaMobile/screenshots/editor.png) |

<details>
<summary>查看灯谱播放、白平衡和深色模式下的发射板</summary>

| 灯谱播放 | 白平衡设置 |
| :---: | :---: |
| <img src="LumaMobile/screenshots/playing.png" width="260" alt="播放天依应援灯谱"> | <img src="LumaMobile/screenshots/white.png" width="260" alt="白平衡的四个选项"> |

| 发射板 · 待机 | 发射板 · 开灯 |
| :---: | :---: |
| <img src="LumaMobile/screenshots/off.png" width="260" alt="待机时指示灯熄灭"> | <img src="LumaMobile/screenshots/on.png" width="260" alt="开灯时蓝色指示灯亮起"> |

</details>

## 实物图

![实物图](images/实物图.jpg)

## 软件代码

* **固件**位于 `firmware/11C3/`，使用 Arduino ESP32-C3 工程。
* **天依荧光棒** · [LumaMobile 源码与构建说明](LumaMobile/) · [下载正式版](https://github.com/llly712/11C3/releases/latest)

代码外链：[11C3 源码仓库](https://github.com/llly712/11C3)

硬件开源：[嘉立创开源硬件 - 11C3 433信号发射板](https://oshwhub.com/lihui1/project_worlkptp?jspm=hub.cg.nr.gc&jlc_vid=E1JXXlIHR1lWA1VeT1daVABUFVAPUFFVFQdeBgVUQlkxVlNeT1RaU1dXR1ZdVjsOAxUeFF5JWA4dDxMOAgNABAsLWD4BFAwRHxQMSQcJGg%3D%3D)

演示视频：[b站视频](https://www.bilibili.com/video/BV1N5tm6jECN/?)


## 目录结构

```
11C3/
├── README.md            # 本文件
├── LICENSE              # MIT 协议
├── firmware/
│   └── 11C3/            # ESP32-C3 固件 (Arduino 工程)
│       ├── 11C3.ino     # 主程序
│       ├── src/         # 协议 / 发射 / 存储 / 播放 / BLE / WiFi / 按钮 等模块
│       └── lib/         # 依赖库 (NimBLE-Arduino, Adafruit_NeoPixel)
├── LumaMobile/          # 天依荧光棒 Android 客户端、测试与截图
├── android/             # 旧版安卓客户端
├── apk/
│   └── 11C3_应援.apk    # 旧版安卓安装包
└── images/
    ├── 实物图.jpg       # 实物图
    └── App界面截图.jpg  # 旧版安卓客户端截图
```

## 合规说明

* 本项目为开源研究项目，**MIT License**，仅供学习与技术研究使用；
* 涉及 433MHz 射频发射，请遵守当地无线电管理法规；
* **严禁**用于未经授权的演出、集会、现场干扰或任何商业用途；
* 请勿利用本项目干扰他人设备或从事违法违规活动；由此产生的一切后果由使用者自行承担。

## 1.6 更新记录

- Android 支持本地节拍分析、图片取色、自选模型配色、片段亮度和短振、设备实时预览，以及读取荧光棒离线 Wi-Fi 记录。
- 连续拖动优先发送最新颜色，减少蓝牙状态查询干扰。发射板在 USB 日志缓冲区不足时跳过周期状态和发射调试日志，避免未打开串口监视器时发射变慢。

## 1.5 更新记录

- 新增发射板热点和路由器两种连接方式，支持蓝牙和 USB 配网。首次使用默认关闭 Wi-Fi。
- 发射板上电待机，保留已有节目。网络启动中断时下次启动可恢复到关闭 Wi-Fi 的状态。
- Android 正式版包名为 `luma.mobile.stable`，可覆盖安装同签名的 1.4.1 正式版。旧版客户端仍保留在 `android/` 与 `apk/`。

## 贡献者

* [llly712](https://github.com/llly712)
