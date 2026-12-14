#!/usr/bin/env python3
"""Generates the bundled sample drawing (an original office floor plan) as ASCII DXF."""
import math, sys

out = []
def g(code, val):
    out.append(f"{code}\n{val}\n")

handle = [0x100]
def h():
    handle[0] += 1
    return f"{handle[0]:X}"

def ent(kind, layer, **kw):
    g(0, kind); g(5, h()); g(8, layer)
    if kw.get("paper"): g(67, 1)
    if "color" in kw: g(62, kw["color"])

def line(layer, x1, y1, x2, y2, **kw):
    ent("LINE", layer, **kw); g(10, x1); g(20, y1); g(11, x2); g(21, y2)

def circle(layer, x, y, r, **kw):
    ent("CIRCLE", layer, **kw); g(10, x); g(20, y); g(40, r)

def arc(layer, x, y, r, a0, a1, **kw):
    ent("ARC", layer, **kw); g(10, x); g(20, y); g(40, r); g(50, a0); g(51, a1)

def pline(layer, pts, closed=False, **kw):
    ent("LWPOLYLINE", layer, **kw); g(90, len(pts)); g(70, 1 if closed else 0)
    for p in pts:
        g(10, p[0]); g(20, p[1])
        if len(p) > 2 and p[2]: g(42, p[2])

def rect(layer, x, y, w, hh, **kw):
    pline(layer, [(x, y), (x + w, y), (x + w, y + hh), (x, y + hh)], True, **kw)

def text(layer, x, y, height, s, rot=0, halign=0, valign=0, **kw):
    ent("TEXT", layer, **kw); g(10, x); g(20, y); g(40, height); g(1, s)
    if rot: g(50, rot)
    if halign or valign:
        g(72, halign); g(11, x); g(21, y); g(73, valign)

def mtext(layer, x, y, height, s, attach=1, **kw):
    ent("MTEXT", layer, **kw); g(10, x); g(20, y); g(40, height); g(71, attach); g(1, s)

def insert(layer, name, x, y, sx=1, sy=1, rot=0, **kw):
    ent("INSERT", layer, **kw); g(2, name); g(10, x); g(20, y); g(41, sx); g(42, sy); g(50, rot)

def solid(layer, x, y, w, hh, **kw):
    ent("SOLID", layer, **kw)
    g(10, x); g(20, y); g(11, x + w); g(21, y); g(12, x); g(22, y + hh); g(13, x + w); g(23, y + hh)

def hatch(layer, pts, solid_fill=False, **kw):
    ent("HATCH", layer, **kw); g(10, 0); g(20, 0); g(30, 0); g(210, 0); g(220, 0); g(230, 1)
    g(2, "SOLID" if solid_fill else "ANSI31"); g(70, 1 if solid_fill else 0); g(71, 0); g(91, 1)
    g(92, 2); g(72, 0); g(73, 1); g(93, len(pts))
    for p in pts: g(10, p[0]); g(20, p[1])
    g(97, 0); g(75, 0); g(76, 1); g(98, 0)

def dim_h(x1, x2, y, label=None):
    line("DIM", x1, y, x2, y)
    for x in (x1, x2):
        line("DIM", x, y - 250, x, y + 250)
        line("DIM", x - 150, y - 150, x + 150, y + 150)
    text("DIM", (x1 + x2) / 2, y + 120, 300, label or str(int(round(abs(x2 - x1)))), halign=1)

def dim_v(y1, y2, x, label=None):
    line("DIM", x, y1, x, y2)
    for y in (y1, y2):
        line("DIM", x - 250, y, x + 250, y)
        line("DIM", x - 150, y - 150, x + 150, y + 150)
    text("DIM", x - 120, (y1 + y2) / 2, 300, label or str(int(round(abs(y2 - y1)))), rot=90, halign=1)

XS = [0, 6000, 12000, 18000, 24000]
YS = [0, 5000, 10000, 15000]
W, H = XS[-1], YS[-1]

# ---------------------------------------------------------------- header / tables
g(0, "SECTION"); g(2, "HEADER")
g(9, "$ACADVER"); g(1, "AC1027")
g(9, "$DWGCODEPAGE"); g(3, "ANSI_949")
g(9, "$INSUNITS"); g(70, 4)
g(9, "$EXTMIN"); g(10, -3000); g(20, -3500); g(30, 0)
g(9, "$EXTMAX"); g(10, W + 3000); g(20, H + 3000); g(30, 0)
g(0, "ENDSEC")

LAYERS = [("0", 7), ("AXIS", 1), ("AXIS_TEXT", 3), ("WALL", 4), ("COLUMN", 2), ("DOOR", 6), ("WINDOW", 150),
          ("DIM", 3), ("TEXT", 7), ("FURNITURE", 8), ("STAIR", 30), ("HATCH", 253), ("LANDSCAPE", 92),
          ("TITLE", 7), ("VIEWPORT", 9)]
g(0, "SECTION"); g(2, "TABLES")
g(0, "TABLE"); g(2, "LAYER"); g(70, len(LAYERS))
for name, color in LAYERS:
    g(0, "LAYER"); g(5, h()); g(2, name); g(70, 0); g(62, color); g(6, "CONTINUOUS")
g(0, "ENDTAB")
BR_MODEL, BR_PAPER = h(), h()
g(0, "TABLE"); g(2, "BLOCK_RECORD"); g(70, 2)
g(0, "BLOCK_RECORD"); g(5, BR_MODEL); g(2, "*Model_Space")
g(0, "BLOCK_RECORD"); g(5, BR_PAPER); g(2, "*Paper_Space")
g(0, "ENDTAB")
g(0, "ENDSEC")

# ---------------------------------------------------------------- blocks
g(0, "SECTION"); g(2, "BLOCKS")
def block(name):
    g(0, "BLOCK"); g(5, h()); g(8, "0"); g(2, name); g(70, 0); g(10, 0); g(20, 0); g(30, 0)
def endblk():
    g(0, "ENDBLK"); g(5, h()); g(8, "0")

block("*Model_Space"); endblk()

block("COLUMN")           # 500 x 500 column centred on the origin
solid("0", -250, -250, 500, 500)
rect("0", -250, -250, 500, 500, color=7)
endblk()

block("DOOR")             # 900 leaf hinged at the origin, opening into +Y
line("0", 0, 0, 0, 900)
arc("0", 0, 0, 900, 0, 90)
line("0", 0, 0, 900, 0, color=8)
endblk()

block("WINDOW")           # 1800 window along +X, wall thickness 200
rect("0", 0, -100, 1800, 200)
line("0", 0, -30, 1800, -30)
line("0", 0, 30, 1800, 30)
endblk()

block("CHAIR")
rect("0", -220, -220, 440, 440)
pline("0", [(-220, 220, -0.5), (220, 220)])
endblk()

block("DESK")             # 1600 x 800 desk with a chair
rect("0", 0, 0, 1600, 800)
rect("0", 1100, 500, 400, 250)
insert("0", "CHAIR", 800, -350)
endblk()

block("AXIS_BUBBLE")
circle("0", 0, 0, 400)
endblk()

block("*Paper_Space")     # A3 sheet, 420 x 297
ent("VIEWPORT", "VIEWPORT", paper=True); g(10, 210); g(20, 148.5); g(40, 420); g(41, 297); g(68, 1); g(69, 1); g(12, 210); g(22, 148.5); g(45, 297)
rect("TITLE", 10, 10, 400, 277, paper=True)
rect("TITLE", 280, 10, 130, 40, paper=True)
line("TITLE", 280, 30, 410, 30, paper=True)
line("TITLE", 345, 10, 345, 30, paper=True)
text("TITLE", 285, 36, 6, "사무동 1층 평면도", paper=True)
text("TITLE", 285, 17, 3.5, "축척 1:100", paper=True)
text("TITLE", 350, 17, 3.5, "도면번호 A-101", paper=True)
ent("VIEWPORT", "VIEWPORT", paper=True); g(10, 205); g(20, 165); g(40, 330); g(41, 220); g(68, 2); g(69, 2); g(12, W / 2); g(22, H / 2 - 300); g(45, 22000)
endblk()
g(0, "ENDSEC")

# ---------------------------------------------------------------- model space
g(0, "SECTION"); g(2, "ENTITIES")

# grid axes with bubbles
for i, x in enumerate(XS):
    line("AXIS", x, -2200, x, H + 1500)
    insert("AXIS_TEXT", "AXIS_BUBBLE", x, -2600)
    text("AXIS_TEXT", x, -2600, 380, str(i + 1), halign=1, valign=2)
for i, y in enumerate(YS):
    line("AXIS", -2200, y, W + 1500, y)
    insert("AXIS_TEXT", "AXIS_BUBBLE", -2600, y)
    text("AXIS_TEXT", -2600, y, 380, "ABCD"[i], halign=1, valign=2)

# columns
for x in XS:
    for y in YS:
        insert("COLUMN", "COLUMN", x, y)

# outer walls (200 thick, centred on the grid)
rect("WALL", -100, -100, W + 200, H + 200)
rect("WALL", 100, 100, W - 200, H - 200)

# inner walls with door openings
def wall_h(y, x1, x2, doors=()):
    xs = [x1]
    for d in doors: xs += [d, d + 900]
    xs.append(x2)
    for a, b in zip(xs[0::2], xs[1::2]):
        line("WALL", a, y - 60, b, y - 60); line("WALL", a, y + 60, b, y + 60)
        if a != x1: line("WALL", a, y - 60, a, y + 60)
        if b != x2: line("WALL", b, y - 60, b, y + 60)
def wall_v(x, y1, y2, doors=()):
    ys = [y1]
    for d in doors: ys += [d, d + 900]
    ys.append(y2)
    for a, b in zip(ys[0::2], ys[1::2]):
        line("WALL", x - 60, a, x - 60, b); line("WALL", x + 60, a, x + 60, b)
        if a != y1: line("WALL", x - 60, a, x + 60, a)
        if b != y2: line("WALL", x - 60, b, x + 60, b)

wall_h(5000, 100, W - 100, doors=(2500, 8500, 14500, 20500))
wall_h(10000, 100, W - 100, doors=(2500, 8500, 14500, 20500))
wall_v(6000, 100, 5000 - 60)
wall_v(12000, 100, 5000 - 60)
wall_v(18000, 100, 5000 - 60)
wall_v(6000, 10060, H - 100)
wall_v(12000, 10060, H - 100)
wall_v(18000, 10060, H - 100, doors=(12000,))

# doors: lower rooms open downwards, upper rooms upwards
for x in (2500, 8500, 14500, 20500):
    insert("DOOR", "DOOR", x, 5000 - 60, 1, -1)
    insert("DOOR", "DOOR", x + 900, 10000 + 60, -1, 1)
insert("DOOR", "DOOR", 18060, 12000, 1, 1, 0)

# windows on the outer walls
for x in (2100, 8100, 14100, 20100):
    insert("WINDOW", "WINDOW", x, 0)
    insert("WINDOW", "WINDOW", x, H)
for y in (1600, 11600):
    insert("WINDOW", "WINDOW", 0, y, 1, 1, 90)
    insert("WINDOW", "WINDOW", W, y, 1, 1, 90)

# main entrance on the left wall of the corridor
insert("DOOR", "DOOR", 0, 6600, 1, 1, 0)
insert("DOOR", "DOOR", 0, 8400, 1, -1, 0)

# room labels
rooms = [("사무실 A", 3000, 2700), ("사무실 B", 9000, 2700), ("회의실", 15000, 2700), ("탕비실", 21000, 2700),
         ("사무실 C", 3000, 12700), ("사무실 D", 9000, 12700), ("대표실", 15000, 12700), ("계단실", 21000, 13700)]
for name, x, y in rooms:
    text("TEXT", x, y, 420, name, halign=1)
    if name != "계단실":
        mtext("TEXT", x, y - 250, 260, "{\\fArial|b0|i0;면적: 27.4 m%%178}\\P천장고: 2,700", attach=2)
text("TEXT", 12000, 7350, 420, "복 도 (CORRIDOR)", halign=1)

# office furniture
for ox, oy in ((500, 700), (6500, 700), (500, 10700), (6500, 10700)):
    for k in range(3):
        insert("FURNITURE", "DESK", ox + k * 1800, oy + 600)
# meeting room: elliptical table with chairs
ent("ELLIPSE", "FURNITURE"); g(10, 15000); g(20, 1500); g(11, 1800); g(21, 0); g(40, 0.45); g(41, 0); g(42, 2 * math.pi)
for k in range(8):
    a = k * math.pi / 4
    insert("FURNITURE", "CHAIR", 15000 + 2250 * math.cos(a), 1500 + 1150 * math.sin(a), 1, 1, math.degrees(a) - 90)
# executive office
rect("FURNITURE", 13200, 13200, 2000, 900)
insert("FURNITURE", "CHAIR", 14200, 14500, 1, 1, 180)
circle("FURNITURE", 16600, 11500, 550)
for k in range(4):
    a = math.radians(45 + 90 * k)
    insert("FURNITURE", "CHAIR", 16600 + 950 * math.cos(a), 11500 + 950 * math.sin(a), 0.8, 0.8, 45 + 90 * k - 90)

# pantry with tiled (hatched) floor
tile = [(18160, 200), (23800, 200), (23800, 4840), (18160, 4840)]
hatch("HATCH", tile)
rect("FURNITURE", 18300, 300, 3200, 650)
circle("FURNITURE", 19000, 625, 220)
circle("FURNITURE", 19700, 625, 220)

# stairs
for k in range(11):
    line("STAIR", 18400 + k * 300, 10200, 18400 + k * 300, 11800)
    line("STAIR", 18400 + k * 300, 13200, 18400 + k * 300, 14800)
rect("STAIR", 18400, 10200, 3000, 1600)
rect("STAIR", 18400, 13200, 3000, 1600)
pline("STAIR", [(18600, 11000), (21700, 11000, -1), (21700, 14000), (18600, 14000)])
line("STAIR", 18600, 14000, 18900, 14150); line("STAIR", 18600, 14000, 18900, 13850)
text("STAIR", 22300, 12400, 300, "UP", halign=1)

# landscape strip in front of the building (spline)
ent("SPLINE", "LANDSCAPE"); g(70, 8); g(71, 3)
ctrl = [(-1500, -1200), (2000, -700), (5000, -1700), (9000, -800), (13000, -1800), (17000, -700), (21000, -1600), (25500, -1000)]
n = len(ctrl); knots = [0] * 4 + list(range(1, n - 3)) + [n - 3] * 4
g(72, len(knots)); g(73, n)
for k in knots: g(40, k)
for x, y in ctrl: g(10, x); g(20, y); g(30, 0)
for x in range(1000, 25000, 3000):
    circle("LANDSCAPE", x, -1250 + 250 * math.sin(x), 350)
    circle("LANDSCAPE", x, -1250 + 250 * math.sin(x), 120)

# dimensions
for a, b in zip(XS, XS[1:]): dim_h(a, b, H + 1400)
dim_h(0, W, H + 2300)
for a, b in zip(YS, YS[1:]): dim_v(a, b, W + 1400)
dim_v(0, H, W + 2300)

# title
text("TITLE", W / 2, -3900, 600, "1층 평면도  SCALE 1:100", halign=1)
line("TITLE", W / 2 - 5200, -4100, W / 2 + 5200, -4100)
line("TITLE", W / 2 - 5200, -4200, W / 2 + 5200, -4200)
g(0, "ENDSEC")

# ---------------------------------------------------------------- objects (layout names)
g(0, "SECTION"); g(2, "OBJECTS")
g(0, "LAYOUT"); g(5, h()); g(100, "AcDbPlotSettings"); g(1, ""); g(100, "AcDbLayout"); g(1, "Model"); g(70, 1); g(71, 0); g(330, BR_MODEL)
g(0, "LAYOUT"); g(5, h()); g(100, "AcDbPlotSettings"); g(1, ""); g(100, "AcDbLayout"); g(1, "A3 출력"); g(70, 1); g(71, 1); g(330, BR_PAPER)
g(0, "ENDSEC")
g(0, "EOF")

with open(sys.argv[1], "w", encoding="utf-8", newline="\r\n") as f:
    f.write("".join(out))
print("wrote", sys.argv[1], sum(len(s) for s in out), "bytes")
