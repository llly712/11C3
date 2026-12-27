# lightdemo — 音频 FFT → 灯效

上传歌曲/歌词/图片，FFT 出节拍和段落，规则或 AI 配色，生成灯效时间轴，
并可直接导出 **11C3 协议帧**给 App / 433 发送端重放。

## 跑

```
pip install -r requirements.txt

# 网页版
python app.py                 # http://localhost:8000

# 命令行：python audio_to_csv.py 歌曲.mp3 [A|B|C|D] [选项]
python audio_to_csv.py song.mp3 D --proto both
```

## 输出

- `歌曲_帧数.csv`：LumaFlow 灯效表（**老格式**，10 通道 4bit，原样保留）。
- `--proto d9`：**新协议 0xD9** 灯效帧（8bit 色 + 灯效 + 时长）。
- `--proto d8`：**老协议 0xD8** 灯帧（9 路 4bit）。
- 网页版生成后另有 `/api/proto/<id>?fmt=d9` 和 `?fmt=d8` 可下载 `.bin`。

`--proto both` 两种都出，老流程不受影响（不加 `--proto` 行为完全和以前一样）。

`--vib [1-15]`：给新协议 `0xD9` 的**鼓点帧**加震动（可选，默认不加；强度 1-15）。网页版传 `vib` 参数同效。

## 协议

帧格式见仓库根目录 `433_协议手册.md`。校验统一 `(0x96 + 前面字节和) & 0xFF`。
老协议 `0xD8` 和新协议 `0xD9` 棒子端都认，可以混用。

## LLM（可选）

AI 配色需要环境变量 `LLM_API_KEY`（**别写进代码**）。`LLM_BASE_URL`、`LLM_MODEL` 可覆盖。

## 脱敏说明

原压缩包里硬编码的 API key 已移除（改为只读环境变量），内网域名已替换为占位符。
