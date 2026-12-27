"""Copy notices supplied with the bundled Python wheels."""

from importlib.metadata import distribution, PackageNotFoundError
from pathlib import Path
from shutil import copyfile
import sys


PACKAGES = (
    "PySide6-Essentials", "PySide6-Addons", "shiboken6", "bleak", "pyserial",
    "numpy", "scipy", "soundfile", "Pillow", "cffi", "winrt-runtime", "pyinstaller",
)


def main(destination):
    for name in PACKAGES:
        try:
            dist = distribution(name)
        except PackageNotFoundError:
            continue
        folder = destination / name
        for file in dist.files or ():
            parts = file.parts
            if not parts or not parts[0].endswith(".dist-info"):
                continue
            if not any(any(word in part.lower() for word in ("license", "copying", "notice"))
                       for part in parts[1:]):
                continue
            source = dist.locate_file(file)
            if source.is_file() and "metainfo" not in file.name:
                target = folder.joinpath(*parts[1:])
                target.parent.mkdir(parents=True, exist_ok=True)
                copyfile(source, target)
    python_license = Path(sys.base_prefix) / "LICENSE.txt"
    if python_license.is_file():
        destination.mkdir(parents=True, exist_ok=True)
        copyfile(python_license, destination / "Python-LICENSE.txt")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
