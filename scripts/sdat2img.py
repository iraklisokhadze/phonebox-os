#!/usr/bin/env python3
"""Converts an Android OTA's system.new.dat + system.transfer.list into a raw ext4 image.

    scripts/sdat2img.py system.transfer.list system.new.dat system.img
"""
import sys

BLOCK = 4096


def ranges(text):
    nums = [int(n) for n in text.split(",")]
    return [(nums[i], nums[i + 1]) for i in range(1, len(nums), 2)]


def main(transfer_list, new_dat, out_img):
    with open(transfer_list) as f:
        lines = [l.strip() for l in f if l.strip()]
    version = int(lines[0])
    commands = lines[4:] if version >= 2 else lines[2:]
    max_block = 0
    writes = []
    for line in commands:
        cmd, _, arg = line.partition(" ")
        if cmd in ("new", "erase", "zero"):
            r = ranges(arg)
            max_block = max([max_block] + [end for _, end in r])
            if cmd == "new":
                writes.extend(r)
        elif not cmd[0].isdigit():
            sys.exit(f"unsupported command {cmd!r}")
    with open(new_dat, "rb") as src, open(out_img, "wb") as dst:
        dst.truncate(max_block * BLOCK)
        for start, end in writes:
            dst.seek(start * BLOCK)
            dst.write(src.read((end - start) * BLOCK))
    print(f"{out_img}: {max_block * BLOCK} bytes (transfer list v{version})")


if __name__ == "__main__":
    main(*sys.argv[1:4])
