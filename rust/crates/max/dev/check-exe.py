"""Fails when a Windows program would crash on start. Usage: dev/check-exe.py PROGRAM

Rust 1.101 stores per-thread values the way Windows does. GNU ld 2.41 lists their 32-bit offsets among the
addresses that Windows adjusts when it loads the program, so they end up pointing nowhere. A 64-bit program
should have no 32-bit adjustments at all.
"""
import struct
import sys

HIGHLOW = 3
data = open(sys.argv[1], "rb").read()
header = struct.unpack_from("<I", data, 60)[0]
count = struct.unpack_from("<H", data, header + 6)[0]
optional = struct.unpack_from("<H", data, header + 20)[0]
sections = [struct.unpack_from("<8sIIII", data, header + 24 + optional + 40 * i) for i in range(count)]
_, size, _, _, place = next(section for section in sections if section[0].startswith(b".reloc"))
end = place + size
wrong = 0
while place < end:
    length = struct.unpack_from("<II", data, place)[1]
    if length == 0:
        break
    entries = struct.unpack_from(f"<{(length - 8) // 2}H", data, place + 8)
    wrong += sum(entry >> 12 == HIGHLOW for entry in entries)
    place += length
if wrong:
    sys.exit(f"{wrong} per-thread offsets would be adjusted by mistake. Build with Rust 1.97 or a newer linker.")
