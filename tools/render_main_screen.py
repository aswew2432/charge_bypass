#!/usr/bin/env python3
"""Render the Charge Separation main screen (v1.2.0) as exact UI images.

Outputs (assets/):
  screenshot-main.png  full-length flat screenshot of the main screen
                       (scrollable content + bottom NavigationBar)
  mockup-main.png      the same screen inside a phone mockup (transparent
                       background, soft shadow) for the web landing page

Everything (strings, colors, layout) mirrors the Compose UI in:
  app/src/main/java/com/chargeseparation/ui/MainScreen.kt
  app/src/main/java/com/chargeseparation/ui/StatusCard.kt
  app/src/main/java/com/chargeseparation/ui/theme/{Color,Type,Theme}.kt
  app/src/main/java/com/chargeseparation/MainActivity.kt (NavigationBar)

Run:  python3 tools/render_main_screen.py
Requires: Pillow (pip install Pillow), DejaVu fonts.
"""

import os
from PIL import Image, ImageDraw, ImageFont, ImageFilter

# ---------------------------------------------------------------- geometry --
S = 3.0  # px per dp (360 dp wide -> 1080 px)
W_DP = 360          # screen width in dp (Red Magic 5S: 1080 px)
SCREEN_H_DP = 780   # mockup viewport height in dp (2340 px)
STATUS_H = 28       # status bar dp
NAV_H = 80          # NavigationBar dp
GESTURE_H = 24      # gesture area dp


def P(dp):
    return int(round(dp * S))


# ------------------------------------------------------------------ colors --
BG = (0x10, 0x10, 0x14)          # bg_dark / BgDark
SURFACE = (0x1A, 0x1A, 0x20)     # surface_dark / SurfaceDark
CARD = (0x23, 0x23, 0x2B)        # SurfaceVariantDark
OUTLINE = (0x3A, 0x3A, 0x44)     # OutlineDark
RED = (0xE5, 0x39, 0x35)         # PrimaryRed
ORANGE = (0xFF, 0x8A, 0x65)      # AccentOrange (secondary)
GREEN = (0x2E, 0xCC, 0x71)       # BypassGreen
SAFETY = (0xFF, 0x52, 0x52)      # SafetyRed
TXT = (0xF2, 0xF2, 0xF5)         # TextPrimary
TXT2 = (0xB0, 0xB0, 0xBA)        # TextSecondary
WHITE = (0xFF, 0xFF, 0xFF)
GREY = (0x9E, 0x9E, 0x9E)        # "Idle" chip / CHECKING


def blend(fg, bg, a):
    return tuple(int(round(f * a + b * (1 - a))) for f, b in zip(fg, bg))


# ------------------------------------------------------------------- fonts --
FONT_DIR = "/usr/share/fonts/truetype/dejavu"
_font_cache = {}


def fnt(dp_size, bold=False):
    key = (dp_size, bold)
    if key not in _font_cache:
        name = "DejaVuSans-Bold.ttf" if bold else "DejaVuSans.ttf"
        _font_cache[key] = ImageFont.truetype(
            os.path.join(FONT_DIR, name), max(6, int(round(dp_size * S))))
    return _font_cache[key]


# ------------------------------------------------------------------- text ---
def tw(d, s, f):
    return d.textlength(s, font=f)


def wrap(d, s, f, max_px):
    words = s.split()
    lines, cur = [], ""
    for w in words:
        t = (cur + " " + w).strip()
        if tw(d, t, f) <= max_px or not cur:
            cur = t
        else:
            lines.append(cur)
            cur = w
    if cur:
        lines.append(cur)
    return lines


def draw_para(d, x, y, s, dp_size, bold, color, max_px, lh=1.35):
    f = fnt(dp_size, bold)
    lines = wrap(d, s, f, max_px)
    adv = int(round(dp_size * S * lh))
    for i, line in enumerate(lines):
        d.text((x, y + i * adv), line, font=f, fill=color, anchor="la")
    return len(lines) * adv


def para_h(d, s, dp_size, bold, max_px, lh=1.35):
    f = fnt(dp_size, bold)
    return len(wrap(d, s, f, max_px)) * int(round(dp_size * S * lh))


# ------------------------------------------------------------------ icons ---
def icon(name, dp_size, tint, bg):
    """Material-style icon tile, 4x supersampled. bg = surface color under the
    icon (used for cut-out details, exactly like a single-tint vector icon)."""
    K = 4
    n = max(16, int(round(dp_size * S * K)))
    im = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)

    def u(v):
        return v * n

    def check(scale=1.0, off=(0.0, 0.0)):
        w = max(2, int(n * 0.09 * scale))
        ox, oy = off
        pts = [(u(0.30 + ox), u(0.52 + oy)), (u(0.45 + ox), u(0.66 + oy)),
               (u(0.72 + ox), u(0.34 + oy))]
        d.line(pts, fill=bg, width=w, joint="curve")
        r = w / 2
        for p in pts:
            d.ellipse([p[0] - r, p[1] - r, p[0] + r, p[1] + r], fill=bg)

    def bolt_small(box):
        x0, y0, x1, y1 = box
        sx, sy = x1 - x0, y1 - y0
        pts = [(0.58, 0.02), (0.16, 0.54), (0.44, 0.54), (0.36, 0.98),
               (0.86, 0.42), (0.55, 0.42)]
        d.polygon([(x0 + px * sx, y0 + py * sy) for px, py in pts], fill=bg)

    if name == "bolt":
        pts = [(0.58, 0.02), (0.16, 0.54), (0.44, 0.54), (0.36, 0.98),
               (0.86, 0.42), (0.55, 0.42)]
        d.polygon([(u(x), u(y)) for x, y in pts], fill=tint)
    elif name == "check_circle":
        d.ellipse([u(0.02), u(0.02), u(0.98), u(0.98)], fill=tint)
        check()
    elif name == "shield":
        pts = [(0.5, 0.02), (0.94, 0.19), (0.94, 0.52), (0.5, 0.98),
               (0.06, 0.52), (0.06, 0.19)]
        d.polygon([(u(x), u(y)) for x, y in pts], fill=tint)
        check(0.9, (0.0, -0.02))
    elif name == "power":
        w = max(2, int(n * 0.11))
        d.ellipse([u(0.13), u(0.13), u(0.87), u(0.87)], outline=tint, width=w)
        gap = n * 0.16
        d.rectangle([u(0.5) - gap / 2, 0, u(0.5) + gap / 2, u(0.34)], fill=bg)
        d.rounded_rectangle([u(0.44), u(0.02), u(0.56), u(0.44)],
                            radius=u(0.06), fill=tint)
    elif name == "battery":
        d.rounded_rectangle([u(0.04), u(0.24), u(0.86), u(0.76)],
                            radius=u(0.09), fill=tint)
        d.rounded_rectangle([u(0.88), u(0.40), u(0.98), u(0.60)],
                            radius=u(0.03), fill=tint)
        bolt_small((u(0.28), u(0.30), u(0.66), u(0.70)))
    elif name == "thermometer":
        d.ellipse([u(0.30), u(0.60), u(0.70), u(1.0)], fill=tint)
        d.rounded_rectangle([u(0.41), u(0.04), u(0.59), u(0.72)],
                            radius=u(0.09), fill=tint)
    elif name == "warning":
        d.polygon([(u(0.5), u(0.04)), (u(0.97), u(0.92)), (u(0.03), u(0.92))],
                  fill=tint)
        d.rounded_rectangle([u(0.455), u(0.30), u(0.545), u(0.64)],
                            radius=u(0.045), fill=bg)
        d.ellipse([u(0.455), u(0.70), u(0.545), u(0.79)], fill=bg)
    elif name == "apps":
        step, size = 0.31, 0.24
        for r in range(3):
            for c in range(3):
                x0 = u(0.035 + c * step)
                y0 = u(0.035 + r * step)
                d.rounded_rectangle([x0, y0, x0 + u(size), y0 + u(size)],
                                    radius=u(0.035), fill=tint)
    elif name == "lock":
        w = max(2, int(n * 0.11))
        d.arc([u(0.26), u(0.06), u(0.74), u(0.62)], 180, 360, fill=tint, width=w)
        d.rounded_rectangle([u(0.16), u(0.40), u(0.84), u(0.94)],
                            radius=u(0.10), fill=tint)
        d.ellipse([u(0.44), u(0.58), u(0.56), u(0.70)], fill=bg)
        d.rounded_rectangle([u(0.47), u(0.66), u(0.53), u(0.82)],
                            radius=u(0.03), fill=bg)
    elif name == "bell":
        d.pieslice([u(0.12), u(0.10), u(0.88), u(0.86)], 180, 360, fill=tint)
        d.rounded_rectangle([u(0.12), u(0.46), u(0.88), u(0.74)],
                            radius=u(0.06), fill=tint)
        d.ellipse([u(0.40), u(0.76), u(0.60), u(0.94)], fill=tint)
    elif name == "save":
        d.rounded_rectangle([u(0.06), u(0.06), u(0.94), u(0.94)],
                            radius=u(0.10), fill=tint)
        d.rounded_rectangle([u(0.28), u(0.06), u(0.72), u(0.42)],
                            radius=u(0.05), fill=bg)
        d.rectangle([u(0.38), u(0.13), u(0.62), u(0.35)], fill=tint)
        d.rounded_rectangle([u(0.20), u(0.58), u(0.80), u(0.90)],
                            radius=u(0.05), fill=bg)
    elif name == "info":
        d.ellipse([u(0.02), u(0.02), u(0.98), u(0.98)], fill=tint)
        d.ellipse([u(0.44), u(0.20), u(0.56), u(0.32)], fill=bg)
        d.rounded_rectangle([u(0.44), u(0.42), u(0.56), u(0.80)],
                            radius=u(0.06), fill=bg)
    elif name == "home":
        d.polygon([(u(0.5), u(0.04)), (u(0.98), u(0.42)), (u(0.82), u(0.42)),
                   (u(0.82), u(0.94)), (u(0.18), u(0.94)), (u(0.18), u(0.42)),
                   (u(0.02), u(0.42))], fill=tint)
        d.rectangle([u(0.40), u(0.62), u(0.60), u(0.94)], fill=bg)
    elif name == "wifi":
        w = max(2, int(n * 0.10))
        cx, cy = u(0.5), u(0.92)
        for rr in (0.30, 0.58, 0.86):
            d.arc([cx - u(rr), cy - u(rr), cx + u(rr), cy + u(rr)],
                  225, 315, fill=tint, width=w)
        dot = u(0.07)
        d.ellipse([cx - dot, cy - dot - u(0.02), cx + dot, cy + dot - u(0.02)],
                  fill=tint)
    elif name == "signal":
        d.polygon([(u(0.06), u(0.90)), (u(0.92), u(0.90)), (u(0.92), u(0.08))],
                  fill=tint)
    elif name == "battery_small":
        d.rounded_rectangle([u(0.06), u(0.28), u(0.86), u(0.72)],
                            radius=u(0.08), fill=tint)
        d.rounded_rectangle([u(0.88), u(0.40), u(0.97), u(0.60)],
                            radius=u(0.03), fill=tint)

    side = max(2, int(round(dp_size * S)))
    return im.resize((side, side), Image.LANCZOS)


def paste_icon(im, name, x, y, dp_size, tint, bg):
    im.paste(icon(name, dp_size, tint, bg), (int(x), int(y)),
             icon(name, dp_size, tint, bg))


# ------------------------------------------------------------- components ---
def draw_switch(d, cx, cy, on):
    """M3 Switch: track 52x32dp pill; checked = primary track + white thumb."""
    tw_, th_ = P(52), P(32)
    x0, y0 = int(cx - tw_ / 2), int(cy - th_ / 2)
    track = RED if on else blend(TXT2, CARD, 0.4)
    d.rounded_rectangle([x0, y0, x0 + tw_, y0 + th_], radius=th_ // 2, fill=track)
    r = P(12)  # thumb 24dp
    tx = x0 + tw_ - P(4) - r if on else x0 + P(4) + r
    d.ellipse([tx - r, cy - r, tx + r, cy + r], fill=WHITE if on else OUTLINE)


def draw_pill_button(d, x, y, w, h, label, filled, icon_name=None,
                     text_color=TXT, fill=None, border=OUTLINE,
                     icon_tint=None, bg=CARD, bold=False, dp=14):
    """Outlined (filled=False) or filled pill button, 40dp tall."""
    if filled:
        d.rounded_rectangle([x, y, x + w, y + h], radius=h // 2,
                            fill=fill or RED)
    else:
        d.rounded_rectangle([x + 1, y + 1, x + w - 1, y + h - 1],
                            radius=h // 2, outline=border, width=P(1))
    f = fnt(dp, bold)
    label_w = tw(d, label, f)
    icon_w = P(18) + P(6) if icon_name else 0
    if icon_name:
        iw = P(18) if dp >= 14 else P(18)
        total = icon_w + label_w
        ix = x + (w - total) / 2
        paste_icon(im_ref[0], icon_name, ix, y + (h - iw) / 2, 18,
                   icon_tint or text_color, fill if filled else bg)
        tx = ix + icon_w
    else:
        total = label_w
        tx = x + (w - total) / 2
    d.text((tx, y + h / 2), label, font=f, fill=text_color, anchor="lm")


im_ref = [None]  # canvas for pasting icons inside helpers


def draw_textbutton(d, x, cy, label, dp=14):
    f = fnt(dp, False)
    d.text((x, cy), label, font=f, fill=RED, anchor="lm")
    return tw(d, label, f)


# ----------------------------------------------------------- main content ---
def render_content(im, d):
    """Draw the scrollable MainScreen content. Returns total height (px)."""
    im_ref[0] = im
    x = P(16)
    w = P(W_DP - 32)
    y = P(16)

    # Title + subtitle (MainScreen.kt)
    f22 = fnt(22, True)
    d.text((x, y), "Charge Separation", font=f22, fill=TXT, anchor="la")
    y += int(22 * S * 1.3)
    y += P(12)
    y += draw_para(d, x, y, "Charge bypass for a rooted Red Magic 5S",
                   12, False, TXT2, w)

    # ---------------- Root access card ----------------
    y += P(12)
    card_x, card_w = x, w
    pad = P(16)
    inner_w = card_w - 2 * pad
    # measure
    title_h = int(16 * S * 1.3)
    banner_h = P(42)  # 12dp padding + 18dp icon
    row1_h = max(title_h, banner_h)
    root_line_h = int(14 * S * 1.35)
    btn_h = P(40)
    gaps = P(8) * 3
    card_h = 2 * pad + row1_h + root_line_h + btn_h + gaps
    d.rounded_rectangle([card_x, y, card_x + card_w, y + card_h],
                        radius=P(16), fill=CARD)
    cy = y + pad
    # Row: "Root access" + stretched green banner
    f16 = fnt(16, True)
    d.text((card_x + pad, cy + (row1_h - title_h) / 2), "Root access",
           font=f16, fill=TXT, anchor="la")
    title_w = tw(d, "Root access", f16)
    bx = card_x + pad + title_w + P(12)
    bw = card_x + card_w - pad - bx
    by = cy + (row1_h - banner_h) / 2
    d.rounded_rectangle([bx, by, bx + bw, by + banner_h], radius=P(12),
                        fill=blend(GREEN, CARD, 0.15))
    paste_icon(im, "shield", bx + P(12), by + P(12), 18, GREEN,
               blend(GREEN, CARD, 0.15))
    d.text((bx + P(12) + P(18) + P(8), by + banner_h / 2), "Root OK",
           font=fnt(12, False), fill=GREEN, anchor="lm")
    cy += row1_h + P(8)
    d.text((card_x + pad, cy), "Root OK", font=fnt(14, False), fill=GREEN,
           anchor="la")
    cy += root_line_h + P(8)
    # Retry + Details
    btn_w = P(150)
    draw_pill_button(d, card_x + pad, cy, btn_w, btn_h, "Retry root check",
                     filled=False, bg=CARD)
    draw_textbutton(d, card_x + pad + btn_w + P(8) + P(16),
                    cy + btn_h / 2, "Details")
    y += card_h

    # ---------------- Live status card (StatusCard.kt) ----------------
    y += P(12)
    rows = [
        ("power", "Charger connected", "Yes"),
        ("battery", "Battery", "85%"),
        ("thermometer", "Temperature", "31.0 °C"),
        ("bolt", "Current", "0 mA"),
    ]
    chip_h = P(26)
    row_h = P(22)
    status_h = 2 * pad + max(title_h, chip_h) + P(10) + 4 * row_h + 3 * P(10)
    d.rounded_rectangle([card_x, y, card_x + card_w, y + status_h],
                        radius=P(16), fill=CARD)
    cy = y + pad
    d.text((card_x + pad, cy + (max(title_h, chip_h) - title_h) / 2), "Status",
           font=f16, fill=TXT, anchor="la")
    # StatusChip: pill, check_circle + "Bypass active"
    chip_label = "Bypass active"
    f12 = fnt(12, False)
    chip_w = P(10) + P(14) + P(4) + tw(d, chip_label, f12) + P(10)
    chx = card_x + card_w - pad - chip_w
    chy = cy + (max(title_h, chip_h) - chip_h) / 2
    chip_bg = blend(GREEN, CARD, 0.18)
    d.rounded_rectangle([chx, chy, chx + chip_w, chy + chip_h],
                        radius=chip_h // 2, fill=chip_bg)
    paste_icon(im, "check_circle", chx + P(10), chy + (chip_h - P(14)) / 2,
               14, GREEN, chip_bg)
    d.text((chx + P(10) + P(14) + P(4), chy + chip_h / 2), chip_label,
           font=f12, fill=GREEN, anchor="lm")
    cy += max(title_h, chip_h) + P(10)
    f14 = fnt(14, False)
    for icn, label, value in rows:
        mid = cy + row_h / 2
        paste_icon(im, icn, card_x + pad, mid - P(9), 18, TXT2, CARD)
        d.text((card_x + pad + P(18) + P(10), mid), label, font=f14,
               fill=TXT2, anchor="lm")
        d.text((card_x + card_w - pad, mid), value, font=f14, fill=TXT,
               anchor="rm")
        cy += row_h + P(10)
    y += status_h

    # ---------------- Master toggle card ----------------
    y += P(12)
    switch_w = P(52)
    text_col_w = inner_w - switch_w - P(12)
    sub = "Floating icon + automatic bypass for toggled apps"
    sub_h = para_h(d, sub, 12, False, text_col_w)
    master_h = 2 * pad + title_h + P(2) + sub_h
    d.rounded_rectangle([card_x, y, card_x + card_w, y + master_h],
                        radius=P(16), fill=CARD)
    cy = y + pad
    d.text((card_x + pad, cy), "Charge Separation", font=f16, fill=TXT,
           anchor="la")
    draw_para(d, card_x + pad, cy + title_h + P(2), sub, 12, False, TXT2,
              text_col_w)
    draw_switch(d, card_x + card_w - pad - switch_w / 2, y + master_h / 2, True)
    y += master_h

    # ---------------- Manual bypass button ----------------
    y += P(12)
    label = "Manual bypass ON — tap to restore charging"
    f14m = fnt(14, False)
    btn_h = P(40)
    while tw(d, label, f14m) + P(18) + P(8) > w - P(48) and f14m.size > 30:
        f14m = ImageFont.truetype(f14m.path, f14m.size - 2)
    d.rounded_rectangle([x, y, x + w, y + btn_h], radius=btn_h // 2, fill=SAFETY)
    icon_w = P(18) + P(8)
    total = icon_w + tw(d, label, f14m)
    ix = x + (w - total) / 2
    paste_icon(im, "power", ix, y + (btn_h - P(18)) / 2, 18, WHITE, SAFETY)
    d.text((ix + icon_w, y + btn_h / 2), label, font=f14m, fill=WHITE,
           anchor="lm")
    y += btn_h

    # ---------------- Automation card ----------------
    y += P(12)
    text_col_w = inner_w - switch_w - P(12)
    a1 = "Start bypass automatically when the app opens"
    a1s = "Off: swipe inward on the strip and tap the card to start"
    a2 = "Toggled apps"
    a2s = "Only toggled apps get the swipe panel and auto bypass"
    a1_h = para_h(d, a1, 14, False, text_col_w)
    a1s_h = para_h(d, a1s, 12, False, text_col_w)
    a2_h = int(14 * S * 1.35)
    apps_btn_w = P(112)
    a2_col_w = inner_w - apps_btn_w - P(12)
    a2s_h = para_h(d, a2s, 12, False, a2_col_w)
    row2_h = max(a2_h + P(2) + a2s_h, P(40))
    auto_h = (2 * pad + a1_h + P(2) + a1s_h + P(4) + P(1) + P(16) + P(4)
              + row2_h)
    d.rounded_rectangle([card_x, y, card_x + card_w, y + auto_h],
                        radius=P(16), fill=CARD)
    cy = y + pad
    draw_para(d, card_x + pad, cy, a1, 14, False, TXT, text_col_w)
    draw_para(d, card_x + pad, cy + a1_h + P(2), a1s, 12, False, TXT2,
              text_col_w)
    draw_switch(d, card_x + card_w - pad - switch_w / 2,
                cy + (a1_h + P(2) + a1s_h) / 2, True)
    cy += a1_h + P(2) + a1s_h + P(4)
    d.line([card_x + pad, cy + P(8), card_x + card_w - pad, cy + P(8)],
           fill=OUTLINE, width=P(1))
    cy += P(17)
    d.text((card_x + pad, cy), a2, font=f14, fill=TXT, anchor="la")
    draw_para(d, card_x + pad, cy + a2_h + P(2), a2s, 12, False, TXT2,
              a2_col_w)
    draw_pill_button(d, card_x + card_w - pad - apps_btn_w,
                     cy + (row2_h - P(40)) / 2, apps_btn_w, P(40), "Apps",
                     filled=False, icon_name="apps", bg=CARD)
    y += auto_h

    # ---------------- Safety card ----------------
    y += P(12)
    safety_txt = ("Normal charging is forced below 20% battery or above 45 °C "
                  "(the panel turns red), when the charger unplugs, when a "
                  "toggled app closes, on any error and at boot.")
    s_h = para_h(d, safety_txt, 12, False, inner_w)
    safety_h = 2 * pad + max(title_h, P(18)) + P(6) + s_h
    d.rounded_rectangle([card_x, y, card_x + card_w, y + safety_h],
                        radius=P(16), fill=CARD)
    cy = y + pad
    paste_icon(im, "warning", card_x + pad, cy, 18, TXT2, CARD)
    d.text((card_x + pad + P(18) + P(6), cy + (max(title_h, P(18)) - title_h) / 2),
           "Safety", font=f16, fill=TXT, anchor="la")
    draw_para(d, card_x + pad, cy + max(title_h, P(18)) + P(6), safety_txt,
              12, False, TXT2, inner_w)
    y += safety_h

    # ---------------- Node settings card ----------------
    y += P(12)
    field_h = P(56)
    row_fields_h = field_h
    btn_h = P(40)
    node_h = (2 * pad + title_h + P(8) + field_h + P(8) + row_fields_h
              + P(8) + btn_h)
    d.rounded_rectangle([card_x, y, card_x + card_w, y + node_h],
                        radius=P(16), fill=CARD)
    cy = y + pad
    d.text((card_x + pad, cy), "Node settings", font=f16, fill=TXT, anchor="la")
    cy += title_h + P(8)

    def outlined_field(fx, fy, fw, label, value):
        d.rounded_rectangle([fx, fy, fx + fw, fy + field_h], radius=P(4),
                            outline=OUTLINE, width=P(1))
        lf = fnt(12, False)
        lw = tw(d, label, lf)
        ly = fy - int(12 * S * 1.35) / 2 + 1
        d.rectangle([fx + P(10), ly, fx + P(10) + lw + P(6), ly + int(12 * S * 1.35)],
                    fill=CARD)
        d.text((fx + P(12), ly), label, font=lf, fill=TXT2, anchor="la")
        vf = fnt(14, False)
        while tw(d, value, vf) > fw - P(28) and vf.size > 26:
            vf = ImageFont.truetype(vf.path, vf.size - 2)
        d.text((fx + P(14), fy + field_h / 2), value, font=vf, fill=TXT,
               anchor="lm")

    outlined_field(card_x + pad, cy, inner_w, "Node path",
                   "/sys/class/power_supply/main/charging_enabled")
    cy += field_h + P(8)
    half = (inner_w - P(8)) // 2
    outlined_field(card_x + pad, cy, half, "Bypass value", "0")
    outlined_field(card_x + pad + half + P(8), cy, half, "Normal value", "1")
    cy += row_fields_h + P(8)
    save_w = P(110)
    test_w = P(150)
    draw_pill_button(d, card_x + pad, cy, save_w, btn_h, "Save", filled=False,
                     icon_name="save", bg=CARD)
    draw_pill_button(d, card_x + pad + save_w + P(8), cy, test_w, btn_h,
                     "Test (10 s)", filled=True, fill=RED, icon_name="bolt",
                     text_color=WHITE, icon_tint=WHITE, bg=RED)
    y += node_h

    # ---------------- Swipe panel card ----------------
    y += P(12)
    sw_txt = ("Invisible edge strips while a toggled app is in front — swipe "
              "inward to open the status panel.")
    area_txt = "Default: Top only in portrait, Top + sides in landscape."
    sw_h = para_h(d, sw_txt, 12, False, inner_w)
    en_sub = "Off: no strips and no status panel"
    en_sub_h = para_h(d, en_sub, 12, False, text_col_w)
    en_h = max(int(14 * S * 1.35) + P(2) + en_sub_h, P(32))
    area_sub_h = para_h(d, area_txt, 12, False, inner_w)
    chip_h2 = P(32)
    ban_title = "Show banner when bypass changes"
    ban_sub = "Briefly shows the status card for 2 s on automatic changes"
    ban_title_h = para_h(d, ban_title, 14, False, text_col_w)
    ban_sub_h = para_h(d, ban_sub, 12, False, text_col_w)
    ban_h = max(ban_title_h + P(2) + ban_sub_h, P(32))
    slider_h = P(40)
    panel_h = (2 * pad + title_h + P(8) + sw_h + P(8) + en_h + P(8)
               + int(14 * S * 1.35) + P(8) + slider_h + P(8)
               + int(14 * S * 1.35) + P(4) + area_sub_h + P(8) + chip_h2
               + P(4) + P(1) + P(16) + P(4) + ban_h)
    d.rounded_rectangle([card_x, y, card_x + card_w, y + panel_h],
                        radius=P(16), fill=CARD)
    cy = y + pad
    d.text((card_x + pad, cy), "Swipe panel", font=f16, fill=TXT, anchor="la")
    cy += title_h + P(8)
    draw_para(d, card_x + pad, cy, sw_txt, 12, False, TXT2, inner_w)
    cy += sw_h + P(8)
    d.text((card_x + pad, cy), "Enable swipe panel", font=f14, fill=TXT,
           anchor="la")
    draw_para(d, card_x + pad, cy + int(14 * S * 1.35) + P(2), en_sub, 12,
              False, TXT2, text_col_w)
    draw_switch(d, card_x + card_w - pad - switch_w / 2, cy + en_h / 2, True)
    cy += en_h + P(8)
    d.text((card_x + pad, cy), "Strip thickness: 16 dp", font=f14, fill=TXT,
           anchor="la")
    cy += int(14 * S * 1.35) + P(8)
    # Slider: value 16 of 8..32 -> 1/3
    mid = cy + slider_h / 2
    tr = P(2)
    d.rounded_rectangle([card_x + pad, mid - tr, card_x + card_w - pad, mid + tr],
                        radius=tr, fill=blend(TXT2, CARD, 0.4))
    fill_w = (inner_w) * (16 - 8) / (32 - 8)
    d.rounded_rectangle([card_x + pad, mid - tr, card_x + pad + fill_w, mid + tr],
                        radius=tr, fill=RED)
    th = P(10)
    d.ellipse([card_x + pad + fill_w - th, mid - th, card_x + pad + fill_w + th,
               mid + th], fill=RED)
    cy += slider_h + P(8)
    d.text((card_x + pad, cy), "Swipe area", font=f14, fill=TXT, anchor="la")
    cy += int(14 * S * 1.35) + P(4)
    draw_para(d, card_x + pad, cy, area_txt, 12, False, TXT2, inner_w)
    cy += area_sub_h + P(8)
    # FilterChips
    sel_bg = blend(ORANGE, CARD, 0.28)
    cx = card_x + pad
    for i, (lbl, sel) in enumerate([("Auto", True), ("Top only", False),
                                    ("Top + sides", False)]):
        lf = fnt(12, False)
        cw = tw(d, lbl, lf) + P(32)
        if sel:
            d.rounded_rectangle([cx, cy, cx + cw, cy + chip_h2], radius=P(8),
                                fill=sel_bg)
            d.text((cx + cw / 2, cy + chip_h2 / 2), lbl, font=lf,
                   fill=blend(ORANGE, sel_bg, 0.85), anchor="mm")
        else:
            d.rounded_rectangle([cx + 1, cy + 1, cx + cw - 1, cy + chip_h2 - 1],
                                radius=P(8), outline=OUTLINE, width=P(1))
            d.text((cx + cw / 2, cy + chip_h2 / 2), lbl, font=lf, fill=TXT2,
                   anchor="mm")
        cx += cw + P(8)
    cy += chip_h2 + P(4)
    d.line([card_x + pad, cy + P(8), card_x + card_w - pad, cy + P(8)],
           fill=OUTLINE, width=P(1))
    cy += P(17)
    draw_para(d, card_x + pad, cy, ban_title, 14, False, TXT, text_col_w)
    draw_para(d, card_x + pad, cy + ban_title_h + P(2), ban_sub, 12,
              False, TXT2, text_col_w)
    draw_switch(d, card_x + card_w - pad - switch_w / 2, cy + ban_h / 2, True)
    y += panel_h

    # ---------------- Log card ----------------
    y += P(12)
    log_h = 2 * pad + title_h + P(4) + P(36)
    d.rounded_rectangle([card_x, y, card_x + card_w, y + log_h],
                        radius=P(16), fill=CARD)
    cy = y + pad
    d.text((card_x + pad, cy), "Log", font=f16, fill=TXT, anchor="la")
    lf = fnt(14, False)
    d.text((card_x + card_w - pad, cy + title_h / 2), "Copy log", font=lf,
           fill=RED, anchor="rm")
    cy += title_h + P(4)
    d.text((card_x + pad, cy + P(18)), "Show log", font=lf, fill=RED,
           anchor="lm")
    y += log_h

    y += P(8)  # trailing Spacer(8.dp)
    return int(y)


# ---------------------------------------------------------------- chrome ----
def render_status_bar(d):
    """Simple Android status bar (mockup only)."""
    d.rectangle([0, 0, P(W_DP), P(STATUS_H)], fill=BG)
    f = fnt(14, True)
    d.text((P(24), P(STATUS_H) / 2), "9:41", font=f, fill=TXT, anchor="lm")
    y = P(STATUS_H) / 2
    paste_icon(im_ref[0], "wifi", P(W_DP - 96), y - P(8), 16, TXT, BG)
    paste_icon(im_ref[0], "signal", P(W_DP - 72), y - P(8), 16, TXT, BG)
    paste_icon(im_ref[0], "battery_small", P(W_DP - 48), y - P(8), 16, TXT, BG)


def render_nav_bar(im, d, y):
    """M3 NavigationBar: Main (selected) / Apps + gesture pill."""
    total = NAV_H + GESTURE_H
    d.rectangle([0, y, P(W_DP), y + P(total)], fill=SURFACE)
    items = [("home", "Main", True), ("apps", "Apps", False)]
    col_w = P(W_DP) / 2
    for i, (icn, label, sel) in enumerate(items):
        cx = col_w * i + col_w / 2
        pill_w, pill_h = P(64), P(32)
        if sel:
            d.rounded_rectangle([cx - pill_w / 2, y + P(12),
                                 cx + pill_w / 2, y + P(12) + pill_h],
                                radius=pill_h // 2,
                                fill=blend(ORANGE, SURFACE, 0.28))
        icon_y = y + P(12) + (pill_h - P(24)) / 2
        tint = ORANGE if sel else TXT2
        paste_icon(im, icn, cx - P(12), icon_y, 24, tint,
                   blend(ORANGE, SURFACE, 0.28) if sel else SURFACE)
        lf = fnt(12, False)
        d.text((cx, y + P(12) + pill_h + P(10)), label, font=lf,
               fill=TXT if sel else TXT2, anchor="mm")
    # gesture pill
    gp_w, gp_h = P(108), P(4)
    gy = y + P(NAV_H) + P(GESTURE_H) / 2
    d.rounded_rectangle([P(W_DP) / 2 - gp_w / 2, gy - gp_h / 2,
                         P(W_DP) / 2 + gp_w / 2, gy + gp_h / 2],
                        radius=gp_h, fill=blend(TXT, SURFACE, 0.35))


# ---------------------------------------------------------------- mockup ----
def render_mockup(content):
    """Phone mockup on transparent background with a soft shadow."""
    bezel = 8
    body_w_dp, body_h_dp = W_DP + 2 * bezel, SCREEN_H_DP + 2 * bezel
    radius_dp = 56
    margin = 32
    cw = P(body_w_dp) + 2 * P(margin)
    ch = P(body_h_dp) + 2 * P(margin) + P(12)
    canvas = Image.new("RGBA", (cw, ch), (0, 0, 0, 0))
    d = ImageDraw.Draw(canvas)

    bx0, by0 = P(margin), P(margin)
    bx1, by1 = bx0 + P(body_w_dp), by0 + P(body_h_dp)

    # soft shadow
    shadow = Image.new("RGBA", (cw, ch), (0, 0, 0, 0))
    sd = ImageDraw.Draw(shadow)
    sd.rounded_rectangle([bx0, by0 + P(16), bx1, by1 + P(16)],
                         radius=P(radius_dp), fill=(0, 0, 0, 140))
    shadow = shadow.filter(ImageFilter.GaussianBlur(P(18)))
    canvas.alpha_composite(shadow)

    # body with vertical gradient
    body = Image.new("RGBA", (cw, ch), (0, 0, 0, 0))
    bd = ImageDraw.Draw(body)
    bd.rounded_rectangle([bx0, by0, bx1, by1], radius=P(radius_dp),
                         fill=(0x1C, 0x1C, 0x22, 255))
    grad = Image.new("RGBA", (cw, ch), (0, 0, 0, 0))
    gd = ImageDraw.Draw(grad)
    for yy in range(by0, by1):
        t = (yy - by0) / max(1, (by1 - by0))
        c = int(0x26 - 0x1C * t)
        gd.line([bx0, yy, bx1, yy], fill=(c, c, c + 8, 90))
    mask = Image.new("L", (cw, ch), 0)
    ImageDraw.Draw(mask).rounded_rectangle([bx0, by0, bx1, by1],
                                           radius=P(radius_dp), fill=255)
    body.paste(grad, (0, 0), Image.composite(grad.getchannel("A"),
                                             Image.new("L", (cw, ch), 0), mask))
    d.rounded_rectangle([bx0, by0, bx1, by1], radius=P(radius_dp),
                        outline=(0x44, 0x44, 0x50, 180), width=max(2, P(0.8)))
    canvas.alpha_composite(body)

    # side buttons
    for yy_rel, h_rel in ((0.30, 0.06), (0.20, 0.10), (0.33, 0.10)):
        pass  # drawn below
    # power button (right)
    pb_h = P(48)
    pby = by0 + int(P(body_h_dp) * 0.32)
    d.rounded_rectangle([bx1 - P(1), pby, bx1 + P(2.2), pby + pb_h],
                        radius=P(2), fill=(0x3A, 0x3A, 0x44, 255))
    # volume rocker (left)
    vb_h = P(84)
    vby = by0 + int(P(body_h_dp) * 0.18)
    d.rounded_rectangle([bx0 - P(2.2), vby, bx0 + P(1), vby + vb_h],
                        radius=P(2), fill=(0x3A, 0x3A, 0x44, 255))

    # screen
    sx0, sy0 = bx0 + P(bezel), by0 + P(bezel)
    sx1, sy1 = sx0 + P(W_DP), sy0 + P(SCREEN_H_DP)
    screen = Image.new("RGB", (P(W_DP), P(SCREEN_H_DP)), BG)
    sdw = ImageDraw.Draw(screen)
    im_ref[0] = screen
    render_status_bar(sdw)
    content_win = P(SCREEN_H_DP - STATUS_H - NAV_H - GESTURE_H)
    crop = content.crop((0, 0, P(W_DP), min(content_win, content.height)))
    screen.paste(crop, (0, P(STATUS_H)))
    # fade hint at the bottom of the content window (alpha-composited)
    fade_h = P(48)
    fy0 = P(STATUS_H) + content_win - fade_h
    overlay = Image.new("RGBA", (P(W_DP), fade_h), BG + (255,))
    omask = Image.new("L", (P(W_DP), fade_h), 0)
    omd = ImageDraw.Draw(omask)
    for i in range(fade_h):
        omd.line([0, i, P(W_DP), i], fill=int(255 * (i / fade_h) ** 1.5))
    region = screen.crop((0, fy0, P(W_DP), fy0 + fade_h)).convert("RGBA")
    region.alpha_composite(Image.composite(
        overlay, Image.new("RGBA", region.size, (0, 0, 0, 0)), omask))
    screen.paste(region.convert("RGB"), (0, fy0))
    render_nav_bar(screen, sdw, P(STATUS_H) + content_win)
    screen = screen.convert("RGBA")
    # rounded screen corners
    smask = Image.new("L", screen.size, 0)
    ImageDraw.Draw(smask).rounded_rectangle([0, 0, screen.size[0] - 1,
                                             screen.size[1] - 1],
                                            radius=P(radius_dp - bezel),
                                            fill=255)
    canvas.paste(screen, (sx0, sy0), smask)
    return canvas


# ------------------------------------------------------------------ main ----
def main():
    os.makedirs("assets", exist_ok=True)
    scratch = Image.new("RGB", (P(W_DP), P(7000)), BG)
    d = ImageDraw.Draw(scratch)
    content_h = render_content(scratch, d)
    content = scratch.crop((0, 0, P(W_DP), content_h))

    # 1) flat screenshot: content + NavigationBar
    shot_h = content_h + P(NAV_H + GESTURE_H)
    shot = Image.new("RGB", (P(W_DP), shot_h), BG)
    shot.paste(content, (0, 0))
    sd = ImageDraw.Draw(shot)
    im_ref[0] = shot
    render_nav_bar(shot, sd, content_h)
    shot.save("assets/screenshot-main.png", optimize=True)

    # 2) phone mockup
    mockup = render_mockup(content)
    mockup.save("assets/mockup-main.png", optimize=True)

    print(f"content height: {content_h}px ({content_h / S:.0f}dp)")
    print(f"screenshot-main.png: {shot.size}")
    print(f"mockup-main.png: {mockup.size}")


if __name__ == "__main__":
    main()
