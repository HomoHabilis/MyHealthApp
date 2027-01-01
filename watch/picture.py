"""Saves each new picture of the simulator's watch screen. Also prints them as text, because that is all a log can hold."""
import base64, struct, sys, time, zlib


def read(path):
    data = open(path, "rb").read()
    header = struct.unpack(">25I", data[:100])
    size, width, height, line, colors = header[0], header[4], header[5], header[12], header[19]
    start = size + colors * 12
    return width, height, [data[start + y * line:start + y * line + width * 4] for y in range(height)]


def crop(rows, x, y, wide, tall):
    return [row[x * 4:(x + wide) * 4] for row in rows[y:y + tall]]


def png(rows):
    """Few colours are left after rounding, so a palette keeps the file small."""
    palette, lines = {}, []
    for row in rows:
        line = bytearray([0])
        for i in range(0, len(row), 4):
            color = tuple(round(v / 17) * 17 for v in (row[i + 2], row[i + 1], row[i]))
            if color not in palette and len(palette) == 256:
                color = min(palette, key=lambda c: sum(abs(a - b) for a, b in zip(c, color)))
            line.append(palette.setdefault(color, len(palette)))
        lines.append(bytes(line))

    def chunk(kind, body):
        return struct.pack(">I", len(body)) + kind + body + struct.pack(">I", zlib.crc32(kind + body))

    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", len(rows[0]) // 4, len(rows), 8, 3, 0, 0, 0))
            + chunk(b"PLTE", b"".join(bytes(c) for c in palette)) + chunk(b"IDAT", zlib.compress(b"".join(lines), 9)) + chunk(b"IEND", b""))


def main(source, target):
    seen, end = set(), time.time() + 62
    while time.time() < end:
        time.sleep(1)
        width, height, rows = read(source)
        picture = png(rows if len(sys.argv) < 4 else crop(rows, *map(int, sys.argv[3].split(","))))
        if picture in seen:
            continue
        seen.add(picture)
        name = f"screen-{len(seen):02}.png"
        open(f"{target}/{name}", "wb").write(picture)
        print("PICTURE", name, base64.b64encode(picture).decode(), flush=True)


main(sys.argv[1], sys.argv[2])
