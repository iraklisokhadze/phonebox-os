#!/usr/bin/env python3
"""Prints what is inside an Android boot.img (header v0): load addresses, kernel and ramdisk sizes,
whether the ramdisk is a clean gzip stream, and the size of the kernel once the zImage unpacks itself.

    scripts/inspect-bootimg.py boot.img
"""
import gzip
import io
import struct
import sys
import zlib


def main(path):
    data = open(path, "rb").read()
    if data[:8] != b"ANDROID!":
        sys.exit(f"{path}: not an Android boot image")
    (kernel_size, kernel_addr, ramdisk_size, ramdisk_addr, second_size, second_addr,
     tags_addr, page_size) = struct.unpack_from("<8I", data, 8)
    cmdline = data[64:64 + 512].split(b"\0")[0].decode(errors="replace")

    def pages(n):
        return (n + page_size - 1) // page_size * page_size

    k_off = page_size
    r_off = k_off + pages(kernel_size)
    kernel = data[k_off:k_off + kernel_size]
    ramdisk = data[r_off:r_off + ramdisk_size]

    print(f"file size         {len(data)}")
    print(f"page size         {page_size}")
    print(f"kernel            {kernel_size} bytes at 0x{kernel_addr:08x}")
    print(f"ramdisk           {ramdisk_size} bytes at 0x{ramdisk_addr:08x}")
    print(f"second            {second_size} bytes at 0x{second_addr:08x}")
    print(f"tags              0x{tags_addr:08x}")
    print(f"ramdisk - kernel  0x{ramdisk_addr - kernel_addr:08x} ({(ramdisk_addr - kernel_addr) / 2**20:.1f} MiB)")
    print(f"cmdline           {cmdline!r}")

    # Ramdisk: gzip magic, a single clean stream, and anything after it.
    print(f"ramdisk magic     {ramdisk[:4].hex()}")
    d = zlib.decompressobj(16 + zlib.MAX_WBITS)
    try:
        out = d.decompress(ramdisk)
        tail = d.unused_data
        print(f"ramdisk unpacked  {len(out)} bytes, cpio magic {out[:6]!r}")
        all_zero = not tail.strip(b"\0")
        print(f"after gzip stream {len(tail)} bytes, all zero: {all_zero}")
    except zlib.error as e:
        print(f"ramdisk gzip      ERROR {e}")

    # zImage: find the embedded gzip payload and unpack it to get the real kernel size.
    i = kernel.find(b"\x1f\x8b\x08")
    if i < 0:
        print("kernel            no gzip payload found (not a gzip zImage?)")
        return
    image = zlib.decompressobj(16 + zlib.MAX_WBITS).decompress(kernel[i:])
    print(f"kernel unpacked   {len(image)} bytes ({len(image) / 2**20:.1f} MiB), payload at +{i}")
    v = image.find(b"Linux version ")
    if v >= 0:
        line = image[v:image.index(b"\n", v)].decode(errors="replace")
        print(f"linux version     {line}")


if __name__ == "__main__":
    main(sys.argv[1])
