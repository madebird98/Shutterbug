"""
Draws Shutterbug's icon: a 16 x 16 pixel-art camera, saved with sharp pixels.

    python draw_icon.py            writes icon-512.png, icon-128.png (the grey camera on plain sky blue) and the
                                   variants in variants/

Each letter in ART is one pixel; BODIES swaps the camera's colors, BACKGROUNDS puts it on a rounded square
(20 x 20 pixels, drawn 25 times bigger and centered in 512 x 512).
"""
import os
import struct
import zlib

ART = [
    "................",
    "................",
    "..kkkk..kkkkk...",
    "..krRk..kTttk...",
    ".kkkkkkkkkkkkkk.",
    ".kTttttttttttyk.",
    ".klmmmkkkkmmmYk.",
    ".klmmkBwbbkmmdk.",
    ".klmmkBbbnkmmdk.",
    ".klmmkbbnnkmmdk.",
    ".klmmkbnnnkmmdk.",
    ".klmmmkkkkmmmdk.",
    ".kddddddddddddk.",
    ".kkkkkkkkkkkkkk.",
    "................",
    "................",
]

# the parts every camera shares: lens, shutter button, flash, top plate
COMMON = {
    't': (0x9c, 0xa3, 0xb1),  # top plate
    'T': (0xc4, 0xca, 0xd5),  # top plate shine
    'r': (0xd8, 0x4a, 0x3d),  # shutter button
    'R': (0x9b, 0x2e, 0x27),  # shutter button shade
    'b': (0x35, 0x6c, 0xb8),  # glass
    'n': (0x1d, 0x35, 0x63),  # glass depth
    'B': (0x9c, 0xcc, 0xff),  # glass shine
    'w': (0xf2, 0xf5, 0xfa),  # sparkle
    'y': (0xf5, 0xd7, 0x6e),  # flash window
    'Y': (0xc9, 0xa2, 0x3c),  # flash window shade
}

# outline, body shadow, body, body light edge
BODIES = {
    'grey': {'k': (0x1c, 0x1d, 0x24), 'd': (0x3b, 0x3e, 0x48), 'm': (0x56, 0x5b, 0x68), 'l': (0x76, 0x7c, 0x8b)},
    'brown': {'k': (0x24, 0x18, 0x14), 'd': (0x4d, 0x31, 0x24), 'm': (0x6e, 0x48, 0x32), 'l': (0x93, 0x64, 0x44)},
}

# square color, its 1-pixel edge (slightly darker, bottom and right)
BACKGROUNDS = {
    'sky': ((0x9f, 0xd3, 0xec), (0x7f, 0xb6, 0xd3)),
    'sand': ((0xf1, 0xdc, 0xb2), (0xd9, 0xc0, 0x92)),
    'sage': ((0xb4, 0xd2, 0xa9), (0x93, 0xb6, 0x88)),
    'lavender': ((0xc8, 0xc2, 0xec), (0xa9, 0xa2, 0xd6)),
}


PAD = 2  # pixels of square around the camera when it has a background


def pixel_grid(body, background, solid=False):
    """
    RGBA pixels: the camera (16 x 16), or the camera on a rounded square (20 x 20) if background is given, or on a
    plain square of that color filling everything if solid.
    """
    palette = dict(COMMON, **BODIES[body])
    pad = PAD if background else 0
    n = 16 + 2 * pad
    grid = []
    for y in range(n):
        row = []
        for x in range(n):
            ax, ay = x - pad, y - pad
            ch = ART[ay][ax] if 0 <= ax < 16 and 0 <= ay < 16 else '.'
            if ch != '.':
                row.append(palette[ch] + (255,))
            elif background is None or (not solid and rounded_off(x, y, n)):
                row.append((0, 0, 0, 0))
            elif solid:
                row.append(BACKGROUNDS[background][0] + (255,))
            else:
                fill, edge = BACKGROUNDS[background]
                row.append((edge if x == n - 1 or y == n - 1 or (x, y) == (n - 2, n - 2) else fill) + (255,))
        grid.append(row)
    return grid


def rounded_off(x, y, n):
    """The corners cut off the square (two pixels each way, like Minecraft's rounded buttons)."""
    return min(x, n - 1 - x) + min(y, n - 1 - y) < 2


def write_png(path, grid, size, around=(0, 0, 0, 0)):
    """The grid as a size x size picture: each pixel a sharp square, centered, around (RGBA) around it."""
    n = len(grid)
    scale = size // n
    off = (size - n * scale) // 2
    raw = bytearray()
    for y in range(size):
        raw.append(0)
        gy = (y - off) // scale if y >= off else -1
        for x in range(size):
            gx = (x - off) // scale if x >= off else -1
            raw.extend(grid[gy][gx] if 0 <= gx < n and 0 <= gy < n else around)
    _save(path, size, size, raw)


def write_sheet(path, grids, cell, gap):
    """The grids side by side in rows of three on white, each in a cell x cell square, to compare them."""
    cols = 3
    rows = (len(grids) + cols - 1) // cols
    w = cols * cell + (cols + 1) * gap
    h = rows * cell + (rows + 1) * gap
    raw = bytearray()
    for y in range(h):
        raw.append(0)
        for x in range(w):
            col, ox = divmod(x - gap, cell + gap)
            row, oy = divmod(y - gap, cell + gap)
            i = row * cols + col
            p = (0, 0, 0, 0)
            if x >= gap and y >= gap and ox < cell and oy < cell and i < len(grids):
                n = len(grids[i])
                scale = cell // n
                off = (cell - n * scale) // 2
                gx, gy = (ox - off) // scale, (oy - off) // scale
                if ox >= off and oy >= off and gx < n and gy < n:
                    p = grids[i][gy][gx]
            a = p[3] / 255
            raw.extend(round(p[c] * a + 255 * (1 - a)) for c in range(3))
            raw.append(255)
    _save(path, w, h, raw)


def _save(path, w, h, raw):
    def chunk(t, d):
        return struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)
    with open(path, 'wb') as f:
        f.write(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0))
                + chunk(b'IDAT', zlib.compress(bytes(raw), 9)) + chunk(b'IEND', b''))


if __name__ == '__main__':
    assert len(ART) == 16 and all(len(r) == 16 for r in ART)
    here = os.path.dirname(os.path.abspath(__file__))
    os.makedirs(os.path.join(here, 'variants'), exist_ok=True)

    # the icon: the grey camera on plain sky blue, filling the whole square
    main = pixel_grid('grey', 'sky', solid=True)
    sky = BACKGROUNDS['sky'][0] + (255,)
    write_png(os.path.join(here, 'icon-512.png'), main, 512, sky)
    write_png(os.path.join(here, 'icon-128.png'), main, 128, sky)

    variants = [
        ('grey', None), ('grey', 'sky'), ('grey', 'sand'),
        ('brown', None), ('brown', 'sage'), ('brown', 'lavender'),
    ]
    grids = []
    for body, background in variants:
        grid = pixel_grid(body, background)
        grids.append(grid)
        name = 'icon-' + body + ('-' + background if background else '') + '-512.png'
        write_png(os.path.join(here, 'variants', name), grid, 512)
        print(name)
    write_sheet(os.path.join(here, 'variants', 'all-variants.png'), grids, 200, 24)
    print('all-variants.png')
