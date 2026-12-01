#!/usr/bin/env python3
"""Prints what is inside an Android boot.img (header v0): load addresses, kernel and ramdisk sizes,
whether the ramdisk is a clean gzip stream, and the size of the kernel once the zImage unpacks itself.

    scripts/inspect-bootimg.py boot.img

Exits with an error if the kernel would overwrite the ramdisk while it boots: a zImage unpacks the kernel
at its load address and first moves itself past the end of the unpacked kernel, so the unpacked kernel
plus the zImage must fit below the ramdisk. On the Nexus 7 (2012) a kernel that does not fit panics with
"Initramfs unpacking failed: junk in compressed archive".
Also exits with an error if the kernel command line has no androidboot.hardware=, which Android 7's init
needs to find the device's init.<hardware>.rc and fstab.<hardware>.
"""
import gzip
import lzma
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
    image = unpack_zimage(kernel)
    if image is None:
        sys.exit("kernel            could not find the compressed kernel inside the zImage")
    i = image[1]
    image = image[0]
    print(f"kernel unpacked   {len(image)} bytes ({len(image) / 2**20:.1f} MiB), payload at +{i}")
    gap = ramdisk_addr - kernel_addr
    # The relocated zImage also needs room for its stack and heap; keep 256 KiB in hand.
    needed = len(image) + kernel_size + 256 * 1024
    print(f"needed below ramdisk {needed / 2**20:.2f} MiB of {gap / 2**20:.2f} MiB")
    v = image.find(b"Linux version ")
    if v >= 0:
        line = image[v:image.index(b"\n", v)].decode(errors="replace")
        print(f"linux version     {line}")
    if needed > gap:
        sys.exit("ERROR: the unpacking kernel would overwrite the ramdisk and the device would not boot")
    if "androidboot.hardware=" not in cmdline:
        sys.exit("ERROR: no androidboot.hardware= in the kernel command line; Android 7's init would look for "
                 "init.unknown.rc and fstab.unknown and hang at the boot logo")


def unpack_zimage(kernel):
    """Returns (unpacked kernel, payload offset) for a gzip or LZMA zImage, or None."""
    # The magic bytes can also occur by chance inside an LZMA payload, so try each match.
    i = kernel.find(b"\x1f\x8b\x08")
    while i >= 0:
        d = zlib.decompressobj(16 + zlib.MAX_WBITS)
        try:
            image = d.decompress(kernel[i:])
            if d.eof and image:
                return image, i
        except zlib.error:
            pass
        i = kernel.find(b"\x1f\x8b\x08", i + 1)
    # LZMA-alone payload: properties byte 0x5d, then a little-endian dictionary size.
    i = kernel.find(b"\x5d\x00\x00")
    while i >= 0:
        try:
            return lzma.LZMADecompressor(format=lzma.FORMAT_ALONE).decompress(kernel[i:]), i
        except lzma.LZMAError:
            i = kernel.find(b"\x5d\x00\x00", i + 1)
    return None


if __name__ == "__main__":
    main(sys.argv[1])
