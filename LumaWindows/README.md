# LumaWindows

11C3 荧光棒和发射板的 Windows x64 客户端。[使用说明](使用说明.md) · [独立 CSV 工具](../tools/lightdemo/)

## 开发

需要 Windows、64 位 Python 3.12 和 Git。创建虚拟环境后安装依赖，再在当前目录启动客户端。

```powershell
py -3.12 -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
.\.venv\Scripts\python.exe main.py
.\.venv\Scripts\python.exe -m unittest discover -s tests -v
```

## 打包

安装 PyInstaller 后，从当前目录运行 `build.ps1`。加入 Inno Setup 6 的 `ISCC.exe` 路径即可同时生成安装版。

```powershell
.\.venv\Scripts\python.exe -m pip install PyInstaller
.\build.ps1 -Python .\.venv\Scripts\python.exe -InnoCompiler 'C:\Program Files (x86)\Inno Setup 6\ISCC.exe'
```

便携包和安装包输出到 `dist`。
