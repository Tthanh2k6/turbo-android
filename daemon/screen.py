#!/usr/bin/env python3
"""Downscale a PNG image so its longest side is at most N pixels and write PNG bytes to stdout."""

import io
import sys
from PIL import Image


PNG_MAGIC = b"\x89PNG\r\n\x1a\n"


def downscale_png(data: bytes, max_side: int = 1024) -> bytes:
    # Foldable / multi-display devices prepend "[Warning] Multiple displays..." to screencap stdout.
    idx = data.find(PNG_MAGIC)
    if idx > 0:
        data = data[idx:]
    with Image.open(io.BytesIO(data)) as img:
        w, h = img.size
        if max_side > 0 and max(w, h) > max_side:
            resample = getattr(getattr(Image, "Resampling", Image), "LANCZOS")
            img.thumbnail((max_side, max_side), resample)
        out = io.BytesIO()
        img.save(out, format="PNG", optimize=True)
        return out.getvalue()


def main(argv: list[str]) -> int:
    src_path = "-"
    max_side = 1024

    args = argv[1:]
    pos = []
    i = 0
    while i < len(args):
        arg = args[i]
        if arg in ("-m", "--max", "--max-side") and i + 1 < len(args):
            max_side = int(args[i + 1])
            i += 2
        elif arg.startswith("--max="):
            max_side = int(arg.split("=", 1)[1])
            i += 1
        else:
            pos.append(arg)
            i += 1

    if len(pos) == 1:
        if pos[0].isdigit():
            max_side = int(pos[0])
        else:
            src_path = pos[0]
    elif len(pos) >= 2:
        src_path = pos[0]
        max_side = int(pos[1])

    if src_path == "-":
        raw = sys.stdin.buffer.read()
    else:
        with open(src_path, "rb") as f:
            raw = f.read()

    out_bytes = downscale_png(raw, max_side=max_side)
    sys.stdout.buffer.write(out_bytes)
    sys.stdout.buffer.flush()
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
