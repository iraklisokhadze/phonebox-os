#!/usr/bin/env python3
"""Lists the symbols that prebuilt (proprietary) libraries import but no library in the system image
exports. On a newer Android such libraries fail to load ("cannot locate symbol") and usually need a
shim library that provides the missing functions.

    scripts/check-blob-symbols.py SYSTEM_DIR lib1.so [lib2.so ...]

SYSTEM_DIR is an unpacked system partition; the libraries are names (looked up in lib/, vendor/lib/ and
their egl/ and hw/ folders) whose whole dependency tree is checked.
"""
import os
import subprocess
import sys


def dynsyms(path):
    out = subprocess.run(["nm", "-D", path], capture_output=True, text=True).stdout
    defined, undefined = set(), set()
    for line in out.splitlines():
        parts = line.split()
        if len(parts) == 2 and parts[0] in ("U", "w", "v"):
            if parts[0] == "U":
                undefined.add(parts[1])
        elif len(parts) == 3 and parts[1] not in ("U", "w", "v"):
            defined.add(parts[2].split("@")[0])
    return defined, {s.split("@")[0] for s in undefined}


def needed(path):
    out = subprocess.run(["readelf", "-d", path], capture_output=True, text=True).stdout
    return [l.split("[")[1].rstrip("]") for l in out.splitlines() if "(NEEDED)" in l]


def main(system, names):
    dirs = [os.path.join(system, d) for d in
            ("lib", "vendor/lib", "lib/egl", "vendor/lib/egl", "lib/hw", "vendor/lib/hw")]

    def find(name):
        for d in dirs:
            p = os.path.join(d, name)
            if os.path.isfile(p):
                return p
        return None

    # Everything any system library exports (the dynamic linker searches the whole process).
    exported = set()
    for d in dirs:
        if os.path.isdir(d):
            for f in os.listdir(d):
                if f.endswith(".so"):
                    exported |= dynsyms(os.path.join(d, f))[0]

    seen, todo, problems = set(), list(names), 0
    while todo:
        name = todo.pop()
        if name in seen:
            continue
        seen.add(name)
        path = find(name)
        if path is None:
            print(f"MISSING LIBRARY {name}")
            problems += 1
            continue
        todo.extend(needed(path))
        missing = sorted(dynsyms(path)[1] - exported)
        if missing:
            problems += 1
            print(f"{os.path.relpath(path, system)}: {len(missing)} unresolved")
            for s in missing:
                demangled = subprocess.run(["c++filt", s], capture_output=True, text=True).stdout.strip()
                print(f"    {s}" + (f"  ({demangled})" if demangled != s else ""))
    print(f"checked {len(seen)} libraries, {problems} with problems")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2:])
