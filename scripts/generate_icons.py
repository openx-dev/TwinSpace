#!/usr/bin/env python3
"""
Generates studio-grade supersampled Android 16 Adaptive Icons and in-app brand emblem
for TwinSpace (双影空间).
Concept: Dual Overlapping Luminous Glass Squircles (Indigo/Blue Twin + Emerald/Cyan Primary)
with a crisp 4-point Step StarSpark emblem — zero text, instant "App Twin / Multi-Space" semantics.
"""
import math
import os
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
RES_DIR = os.path.join(BASE_DIR, "res")


def make_superellipse_mask(size, cx, cy, rx, ry, n=4.2):
    y, x = np.ogrid[:size, :size]
    dx = np.abs((x - cx) / rx)
    dy = np.abs((y - cy) / ry)
    val = (dx ** n + dy ** n) ** (1.0 / n)
    # Smooth anti-aliased edge over ~1.5 px at supersampled resolution
    edge = 1.5 / max(rx, ry)
    alpha = np.clip((1.0 - val) / edge + 0.5, 0.0, 1.0)
    return (alpha * 255).astype(np.uint8)


def render_background(S=1728):
    """Full-bleed 108dp adaptive background with deep midnight-aurora mesh gradient."""
    y, x = np.mgrid[0:S, 0:S].astype(np.float32) / S

    # Base deep obsidian-navy diagonal gradient
    r = 10 + 14 * (1 - y) + 8 * x
    g = 15 + 22 * (1 - y) + 18 * x
    b = 30 + 48 * (1 - y) + 34 * x

    # Top-right electric indigo/violet aura
    d1 = (x - 0.78) ** 2 + (y - 0.24) ** 2
    g1 = np.exp(-d1 / 0.14)
    r += 62 * g1
    g += 48 * g1
    b += 135 * g1

    # Bottom-left emerald-teal aura
    d2 = (x - 0.24) ** 2 + (y - 0.78) ** 2
    g2 = np.exp(-d2 / 0.15)
    r += 8 * g2
    g += 105 * g2
    b += 96 * g2

    # Subtle center glow
    dc = (x - 0.5) ** 2 + (y - 0.5) ** 2
    gc = np.exp(-dc / 0.18)
    r += 12 * gc
    g += 20 * gc
    b += 36 * gc

    rgb = np.stack([
        np.clip(r, 0, 255),
        np.clip(g, 0, 255),
        np.clip(b, 0, 255),
        np.full_like(r, 255)
    ], axis=-1).astype(np.uint8)
    img = Image.fromarray(rgb, mode="RGBA")

    # Subtle Concentric Orbit Ring inside safe zone for futuristic Android 14–16 depth
    ring_layer = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    rd = ImageDraw.Draw(ring_layer)
    pad = int(S * 0.22)
    rd.ellipse([pad, pad, S - pad, S - pad], outline=(148, 163, 184, 24), width=max(2, S // 360))
    img = Image.alpha_composite(img, ring_layer)
    return img


def make_gradient_card(S, cx, cy, half_w, half_h, c_top, c_bot, rim_top, rim_bot, n=4.3):
    """Renders a crisp superellipse card with rich linear gradient and luminous specular rim."""
    mask_arr = make_superellipse_mask(S, cx, cy, half_w, half_h, n=n)
    mask_img = Image.fromarray(mask_arr, mode="L")

    y, x = np.mgrid[0:S, 0:S].astype(np.float32)
    t = np.clip(((y - (cy - half_h)) * 0.65 + (x - (cx - half_w)) * 0.35) / (2.0 * half_h), 0.0, 1.0)

    r = c_top[0] * (1 - t) + c_bot[0] * t
    g = c_top[1] * (1 - t) + c_bot[1] * t
    b = c_top[2] * (1 - t) + c_bot[2] * t
    a = (c_top[3] * (1 - t) + c_bot[3] * t) * (mask_arr.astype(np.float32) / 255.0)

    # Top-left soft glass sheen
    sheen_d = ((x - (cx - half_w * 0.35)) / (half_w * 1.2)) ** 2 + ((y - (cy - half_h * 0.45)) / (half_h * 1.1)) ** 2
    sheen = np.exp(-sheen_d * 1.6) * 0.28
    r = np.clip(r + 255 * sheen, 0, 255)
    g = np.clip(g + 255 * sheen, 0, 255)
    b = np.clip(b + 255 * sheen, 0, 255)

    card = Image.fromarray(np.stack([r, g, b, a], axis=-1).astype(np.uint8), mode="RGBA")

    # Inner specular border ring (outer mask minus inner mask)
    border_px = max(4.0, S * 0.0085)
    inner_arr = make_superellipse_mask(S, cx, cy, half_w - border_px, half_h - border_px, n=n)
    rim_alpha = np.clip(mask_arr.astype(np.float32) - inner_arr.astype(np.float32), 0.0, 255.0) / 255.0

    rr = rim_top[0] * (1 - t) + rim_bot[0] * t
    rg = rim_top[1] * (1 - t) + rim_bot[1] * t
    rb = rim_top[2] * (1 - t) + rim_bot[2] * t
    ra = (rim_top[3] * (1 - t) + rim_bot[3] * t) * rim_alpha

    rim_img = Image.fromarray(np.stack([rr, rg, rb, ra], axis=-1).astype(np.uint8), mode="RGBA")
    return Image.alpha_composite(card, rim_img), mask_img


def draw_star_spark(S, cx, cy, outer_r, inner_curve=0.22):
    """Draws a razor-sharp 4-point StepAI star-spark + subtle halo."""
    layer = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)

    pts = []
    steps = 160
    for i in range(steps):
        theta = 2.0 * math.pi * i / steps
        # Astroid-like smooth 4-point star
        c = abs(math.cos(theta))
        s = abs(math.sin(theta))
        # Blend sharp astroid (p=0.58) for crisp elegant 4-pointed star
        p = 0.56
        denom = (c ** p + s ** p) ** (1.0 / p)
        rad = outer_r / max(denom, 1e-4)
        px = cx + rad * math.cos(theta)
        py = cy + rad * math.sin(theta)
        pts.append((px, py))

    # Soft outer glow
    glow = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    gd.polygon(pts, fill=(255, 255, 255, 120))
    glow = glow.filter(ImageFilter.GaussianBlur(radius=S * 0.018))

    d.polygon(pts, fill=(255, 255, 255, 252))
    return Image.alpha_composite(glow, layer)


def render_foreground(S=1728):
    """
    108dp adaptive foreground (safe zone is central 66/108 = 61.1%, i.e. [0.195*S .. 0.805*S]).
    All visual elements sit comfortably within [0.24*S .. 0.76*S] so NO launcher mask (circle/squircle/teardrop) clips them!
    """
    fg = Image.new("RGBA", (S, S), (0, 0, 0, 0))

    # Geometry strictly inside central safe zone
    card_r = S * 0.145  # half-width/height of each squircle card
    # Back card (Twin #2: Electric Blue -> Indigo-Violet), shifted top-right
    bx, by = S * 0.565, S * 0.435
    # Front card (Twin #1: Vibrant Emerald -> Teal-Cyan), shifted bottom-left
    fx, fy = S * 0.440, S * 0.560

    # 1. Soft drop shadow beneath Back Card
    b_shadow_mask = Image.fromarray(make_superellipse_mask(S, bx, by + S * 0.018, card_r, card_r, n=4.3), mode="L")
    b_shadow = Image.new("RGBA", (S, S), (3, 7, 18, 150))
    b_shadow.putalpha(b_shadow_mask)
    b_shadow = b_shadow.filter(ImageFilter.GaussianBlur(radius=S * 0.026))
    fg = Image.alpha_composite(fg, b_shadow)

    # 2. Back Card (Royal Blue -> Violet)
    back_card, _ = make_gradient_card(
        S, bx, by, card_r, card_r,
        c_top=(96, 165, 250, 242),     # #60A5FA
        c_bot=(99, 102, 241, 242),     # #6366F1
        rim_top=(224, 242, 254, 235),
        rim_bot=(165, 180, 252, 140),
        n=4.3
    )
    fg = Image.alpha_composite(fg, back_card)

    # Subtle twin badge dot / mini-spark on top-right exposed corner of Back Card
    mini_spark = draw_star_spark(S, bx + card_r * 0.40, by - card_r * 0.40, outer_r=card_r * 0.22)
    fg = Image.alpha_composite(fg, mini_spark)

    # 3. Ambient Occlusion shadow cast by Front Card onto Back Card
    f_shadow_mask = Image.fromarray(make_superellipse_mask(S, fx + S * 0.010, fy + S * 0.018, card_r * 1.02, card_r * 1.02, n=4.3), mode="L")
    f_shadow = Image.new("RGBA", (S, S), (4, 9, 22, 185))
    f_shadow.putalpha(f_shadow_mask)
    f_shadow = f_shadow.filter(ImageFilter.GaussianBlur(radius=S * 0.028))
    fg = Image.alpha_composite(fg, f_shadow)

    # 4. Front Card (Luminous Emerald -> Cyan-Teal frosted glass)
    front_card, _ = make_gradient_card(
        S, fx, fy, card_r, card_r,
        c_top=(52, 211, 153, 248),     # #34D399
        c_bot=(6, 182, 212, 248),      # #06B6D4
        rim_top=(236, 253, 245, 245),
        rim_bot=(165, 243, 252, 160),
        n=4.3
    )
    fg = Image.alpha_composite(fg, front_card)

    # 5. Crisp White 4-Point Step StarSpark centered on Front Card
    main_spark = draw_star_spark(S, fx, fy, outer_r=card_r * 0.50)
    fg = Image.alpha_composite(fg, main_spark)

    return fg


def build_all_icons(preview_out_path=None):
    S = 1728  # 4x supersampling of 432x432 xxxhdpi adaptive canvas
    bg_hi = render_background(S)
    fg_hi = render_foreground(S)
    comp_hi = Image.alpha_composite(bg_hi, fg_hi)

    # 1. Adaptive layers (432x432 xxxhdpi = 108dp * 4)
    mipmap_xxx = os.path.join(RES_DIR, "mipmap-xxxhdpi")
    mipmap_any = os.path.join(RES_DIR, "mipmap-anydpi-v26")
    drawable_xxx = os.path.join(RES_DIR, "drawable-xxxhdpi")
    os.makedirs(mipmap_xxx, exist_ok=True)
    os.makedirs(mipmap_any, exist_ok=True)
    os.makedirs(drawable_xxx, exist_ok=True)

    bg_432 = bg_hi.resize((432, 432), Image.Resampling.LANCZOS)
    fg_432 = fg_hi.resize((432, 432), Image.Resampling.LANCZOS)
    bg_432.save(os.path.join(mipmap_xxx, "ic_launcher_background.png"), optimize=True)
    fg_432.save(os.path.join(mipmap_xxx, "ic_launcher_foreground.png"), optimize=True)

    # 2. Crop central 72dp (2/3 of 108dp = [S/6 .. 5*S/6]) for legacy squircle/round & in-app brand logo!
    c0 = int(S * (18.0 / 108.0))
    c1 = S - c0
    central_hi = comp_hi.crop((c0, c0, c1, c1))  # 1152x1152

    # Squircle mask for legacy ic_launcher.png (192x192) & in-app ic_brand_logo.png (256x256)
    cs = central_hi.size[0]
    sq_mask = Image.fromarray(make_superellipse_mask(cs, cs / 2.0, cs / 2.0, cs * 0.47, cs * 0.47, n=4.5), mode="L")
    squircle_hi = Image.new("RGBA", (cs, cs), (0, 0, 0, 0))
    squircle_hi.paste(central_hi, (0, 0), sq_mask)

    # subtle outer border on brand logo so it looks crisp even on dark app header
    rim_outer = make_superellipse_mask(cs, cs / 2.0, cs / 2.0, cs * 0.47, cs * 0.47, n=4.5).astype(np.float32)
    rim_inner = make_superellipse_mask(cs, cs / 2.0, cs / 2.0, cs * 0.47 - cs * 0.015, cs * 0.47 - cs * 0.015, n=4.5).astype(np.float32)
    rim_a = np.clip(rim_outer - rim_inner, 0, 255) * 0.38
    rim_rgba = np.zeros((cs, cs, 4), dtype=np.uint8)
    rim_rgba[..., 0] = 148
    rim_rgba[..., 1] = 163
    rim_rgba[..., 2] = 184
    rim_rgba[..., 3] = rim_a.astype(np.uint8)
    squircle_hi = Image.alpha_composite(squircle_hi, Image.fromarray(rim_rgba, mode="RGBA"))

    squircle_hi.resize((192, 192), Image.Resampling.LANCZOS).save(
        os.path.join(mipmap_xxx, "ic_launcher.png"), optimize=True
    )
    squircle_hi.resize((256, 256), Image.Resampling.LANCZOS).save(
        os.path.join(drawable_xxx, "ic_brand_logo.png"), optimize=True
    )

    # Round mask for ic_launcher_round.png (192x192)
    rd_mask = Image.fromarray(make_superellipse_mask(cs, cs / 2.0, cs / 2.0, cs * 0.47, cs * 0.47, n=2.0), mode="L")
    round_hi = Image.new("RGBA", (cs, cs), (0, 0, 0, 0))
    round_hi.paste(central_hi, (0, 0), rd_mask)
    round_hi.resize((192, 192), Image.Resampling.LANCZOS).save(
        os.path.join(mipmap_xxx, "ic_launcher_round.png"), optimize=True
    )

    # 3. Adaptive Icon XMLs
    adaptive_xml = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@mipmap/ic_launcher_background" />
    <foreground android:drawable="@mipmap/ic_launcher_foreground" />
</adaptive-icon>
"""
    with open(os.path.join(mipmap_any, "ic_launcher.xml"), "w", encoding="utf-8") as f:
        f.write(adaptive_xml)
    with open(os.path.join(mipmap_any, "ic_launcher_round.xml"), "w", encoding="utf-8") as f:
        f.write(adaptive_xml)

    # 4. Optional composite design sheet for visual inspection
    if preview_out_path:
        os.makedirs(os.path.dirname(preview_out_path), exist_ok=True)
        sheet = Image.new("RGBA", (1280, 520), (11, 15, 25, 255))
        # Large squircle (320x320)
        s320 = squircle_hi.resize((320, 320), Image.Resampling.LANCZOS)
        sheet.alpha_composite(s320, (80, 100))
        # Large round (320x320)
        r320 = round_hi.resize((320, 320), Image.Resampling.LANCZOS)
        sheet.alpha_composite(r320, (460, 100))
        # Raw adaptive 108dp composite (320x320) with safe-zone guide
        a320 = comp_hi.resize((320, 320), Image.Resampling.LANCZOS)
        ad = ImageDraw.Draw(a320)
        g0 = int(320 * (21.0 / 108.0))
        ad.ellipse([g0, g0, 320 - g0, 320 - g0], outline=(255, 255, 255, 90), width=2)
        sheet.alpha_composite(a320, (840, 100))
        sheet.save(preview_out_path)
        print("Saved preview sheet:", preview_out_path)


if __name__ == "__main__":
    import sys
    prev = sys.argv[1] if len(sys.argv) > 1 else None
    build_all_icons(prev)
    print("Generated all Adaptive Icon & Brand Logo assets successfully.")
