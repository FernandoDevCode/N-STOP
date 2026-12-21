"""Verify load segments of the 64-bit ELF binaries shipped in a Sonora APK."""
import struct
import sys
from zipfile import ZipFile

PAGE = 16384
ABIS = ("arm64-v8a", "x86_64")
REQUIRED = {"libffmpeg.so", "libffprobe.so", "libpython.so", "libaria2c.so", "libqjs.so"}


def verify(path):
    failures = []
    with ZipFile(path) as apk:
        for abi in ABIS:
            seen = set()
            for name in apk.namelist():
                if not name.startswith(f"lib/{abi}/") or not name.endswith(".so"):
                    continue
                with apk.open(name) as entry:
                    header = entry.read(64)
                    # Runtime archives are data extracted by the executables.
                    if name.endswith(".zip.so") and header.startswith(b"PK"):
                        continue
                    if header[:6] != b"\x7fELF\x02\x01":
                        failures.append(f"{name} is not a 64-bit ELF")
                        continue
                    offset = struct.unpack_from("<Q", header, 32)[0]
                    stride, count = struct.unpack_from("<HH", header, 54)
                    entry.seek(offset)
                    segments = [struct.unpack_from("<IIQQQQQQ", entry.read(stride))
                                for _ in range(count)]
                    loads = [s for s in segments if s[0] == 1]
                    if not loads or any(s[-1] < PAGE or (s[2] - s[3]) % PAGE for s in loads):
                        failures.append(f"{name} needs 16 KB alignment")
                    seen.add(name.split("/")[-1])
            for missing in sorted(REQUIRED - seen):
                failures.append(f"{abi} missing {missing}")
            print(f"{abi} — checked {len(seen)} binaries")
    if failures:
        raise SystemExit("\n".join(failures))


if __name__ == "__main__":
    verify(sys.argv[1])
