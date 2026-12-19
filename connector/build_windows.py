"""Build a portable x64 Windows runtime in the LAN image. No downloads at app startup."""
import argparse
import hashlib
from io import BytesIO
from pathlib import Path, PurePosixPath
from time import sleep
from urllib.request import urlopen
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

LOCK = Path(__file__).with_name("windows.lock")


def fetch(name, url, expected, cache):
    if cache and (cache / name).is_file():
        data = (cache / name).read_bytes()
    else:
        for attempt in range(3):
            try:
                with urlopen(url, timeout=60) as response:
                    data = response.read()
                break
            except OSError:
                if attempt == 2:
                    raise
                sleep(attempt + 1)
    if hashlib.sha256(data).hexdigest() != expected:
        raise ValueError(f"Checksum mismatch for {name}")
    return data


def build(destination, cache=None):
    # Use DOS-compatible names and stable timestamps. Preserve upstream licenses.
    seen = set()
    def add(name, raw):
        path = PurePosixPath(name)
        if (path.is_absolute() or ".." in path.parts or "\\" in name or ":" in name
                or name.casefold() in seen):
            raise ValueError(f"Unsafe or duplicate runtime path: {name}")
        seen.add(name.casefold())
        out.writestr(ZipInfo("runtime/" + name), raw, compress_type=ZIP_DEFLATED)

    with ZipFile(destination, "w") as out:
        for line in LOCK.read_text().splitlines():
            digest, name, url = line.split()
            data = fetch(name, url, digest, cache)
            if name == "pywinrt-LICENSE":
                add("PyWinRT-LICENSE.txt", data)
                continue
            with ZipFile(BytesIO(data)) as package:
                for item in package.infolist():
                    if not item.is_dir():
                        add(item.filename, package.read(item))
        for required in ("python.exe", "python314.dll", "python314._pth", "python314.zip",
                         "bleak/__init__.py", "winrt/_winrt.cp314-win_amd64.pyd",
                         "winrt/msvcp140.dll", "typing_extensions.py"):
            if required not in seen:
                raise ValueError(f"Missing Windows dependency: {required}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--cache", type=Path, help="Directory with previously downloaded packages")
    args = parser.parse_args()
    build(args.output, args.cache)
