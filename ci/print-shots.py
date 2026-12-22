#!/usr/bin/env python3
"""Prints the JVM screenshots in a folder into the CI log, as small JPEG contact sheets in base64.

An agent session can read a job's log but not always download its artifacts, and a UI change must be looked at before it merges.
Usage: ci/print-shots.py <folder>    (needs Pillow; does nothing when the folder has no PNG)
Read them back: gh api repos/<owner>/<repo>/actions/jobs/<job id>/logs | ci/print-shots.py --decode <out folder>
"""
import base64, io, os, re, sys

BEGIN, END, LINE = '@@SHOTS-BEGIN', '@@SHOTS-END', '@@S '
CELL_W, COLS, ROWS, MAX_SHEETS = 480, 3, 2, 30


def encode(folder):
    files = sorted(os.path.join(d, f) for d, _, fs in os.walk(folder) for f in fs if f.endswith('.png'))
    if not files:
        print(f'no screenshots in {folder}')
        return
    from PIL import Image, ImageDraw
    per = COLS * ROWS
    sheets = [files[i:i + per] for i in range(0, len(files), per)]
    if len(sheets) > MAX_SHEETS:
        print(f'{len(files)} screenshots: only the first {MAX_SHEETS * per} are printed')
    for n, group in enumerate(sheets[:MAX_SHEETS]):
        cells = []
        for f in group:
            im = Image.open(f).convert('RGB')
            cells.append((os.path.relpath(f, folder), im.resize((CELL_W, max(1, round(im.height * CELL_W / im.width))))))
        rows = [cells[i:i + COLS] for i in range(0, len(cells), COLS)]
        heights = [max(im.height for _, im in r) + 18 for r in rows]
        sheet = Image.new('RGB', (COLS * (CELL_W + 8), sum(heights)), (90, 90, 90))
        draw, y = ImageDraw.Draw(sheet), 0
        for r, h in zip(rows, heights):
            for i, (name, im) in enumerate(r):
                x = i * (CELL_W + 8)
                draw.text((x + 2, y + 3), name, fill=(255, 255, 255))
                sheet.paste(im, (x, y + 18))
            y += h
        buf = io.BytesIO()
        sheet.save(buf, 'JPEG', quality=72)
        data = base64.b64encode(buf.getvalue()).decode()
        print(f'{BEGIN} sheet-{n + 1:02d}.jpg')
        for i in range(0, len(data), 1000):
            print(LINE + data[i:i + 1000])
        print(END)


def decode(out):
    os.makedirs(out, exist_ok=True)
    name, parts = None, []
    for line in sys.stdin:
        if m := re.search(BEGIN + r' ([\w.-]+)', line):
            name, parts = m.group(1), []
        elif name and LINE in line:
            parts.append(line.split(LINE, 1)[1].strip())
        elif name and END in line:
            path = os.path.join(out, name)
            with open(path, 'wb') as f:
                f.write(base64.b64decode(''.join(parts)))
            print(path)
            name = None


if __name__ == '__main__':
    if len(sys.argv) == 3 and sys.argv[1] == '--decode':
        decode(sys.argv[2])
    elif len(sys.argv) == 2:
        encode(sys.argv[1])
    else:
        sys.exit(__doc__)
