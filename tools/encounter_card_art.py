"""Draws the encounter IV card's art and writes pgrazor/native/encounter_card_art.h.

card:     a white rounded rectangle, 9-sliced at run time and tinted (the plain dark fill).
card_bg:  the same shape in a pink-to-green gradient, for Pokemon with a special background. The
          gradient only runs across the middle columns (the stretched part of the slice), so the
          corners stay one color and the card shows one smooth gradient however wide it is.
candy, xl: small Candy and XL Candy icons for the card's bottom row, each as three layers (body, swirl,
          detail) so the card can tint them with the family's candy colors as the game does.

Run: py -3 tools/encounter_card_art.py
"""
from io import BytesIO
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[1]
SCALE = 4  # drawn at 4x and scaled down for smooth edges
CARD_W, CARD_H, CARD_R, CARD_BORDER = 128, 80, 34, 36
PINK, GREEN = (226, 112, 152), (92, 178, 128)


def png(img: Image.Image) -> bytes:
    out = BytesIO()
    img.save(out, format="PNG", optimize=True)
    return out.getvalue()


def rounded_mask(w: int, h: int, r: int) -> Image.Image:
    mask = Image.new("L", (w * SCALE, h * SCALE), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, w * SCALE - 1, h * SCALE - 1), radius=r * SCALE, fill=255)
    return mask.resize((w, h), Image.LANCZOS)


def card(gradient: bool) -> bytes:
    fill = Image.new("RGBA", (CARD_W, CARD_H), (255, 255, 255, 255))
    if gradient:
        d = ImageDraw.Draw(fill)
        lo, hi = CARD_BORDER, CARD_W - CARD_BORDER
        for x in range(CARD_W):
            t = min(1.0, max(0.0, (x - lo) / max(1, hi - lo - 1)))
            c = tuple(int(PINK[i] + (GREEN[i] - PINK[i]) * t + 0.5) for i in range(3))
            d.line([(x, 0), (x, CARD_H)], fill=c + (255,))
    img = Image.new("RGBA", (CARD_W, CARD_H), (0, 0, 0, 0))
    img.paste(fill, (0, 0), rounded_mask(CARD_W, CARD_H, CARD_R))
    return png(img)


EDGE, SHINE = (28, 30, 44, 190), (255, 255, 255, 235)


def clipped(s: int, shape, draw_fill) -> Image.Image:
    """draw_fill(ImageDraw) painted only inside `shape` (a mask)."""
    layer = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    draw_fill(ImageDraw.Draw(layer))
    out = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    out.paste(layer, (0, 0), shape)
    return out


def shaded(s: int, mask: Image.Image, top: int = 255, bottom: int = 200) -> Image.Image:
    """A white-to-light-grey (top to bottom) layer inside `mask`: tinted at run time, it keeps some depth."""
    fill = Image.new("RGBA", (s, s))
    d = ImageDraw.Draw(fill)
    for y in range(s):
        g = int(top + (bottom - top) * y / s)
        d.line([(0, y), (s, y)], fill=(g, g, g, 255))
    out = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    out.paste(fill, (0, 0), mask)
    return out


def finish(layers, size: int, angle: float = 0.0):
    out = []
    for layer in layers:
        if angle:
            layer = layer.rotate(angle, resample=Image.BICUBIC, center=(layer.width / 2, layer.height / 2))
        out.append(png(layer.resize((size, size), Image.LANCZOS)))
    return out


def candy():
    """The Candy icon as three layers drawn over each other: the body (tinted with the family's primary
    color), the swirl (tinted with the secondary color) and the untinted outline and shine."""
    size = 64
    s = size * SCALE
    box = (s * 0.08, s * 0.16, s * 0.92, s * 0.84)
    w = s * 0.05
    inner = (box[0] + w, box[1] + w, box[2] - w, box[3] - w)
    body_mask = Image.new("L", (s, s), 0)
    ImageDraw.Draw(body_mask).ellipse(inner, fill=255)
    body = shaded(s, body_mask)
    swirl_mask = Image.new("L", (s, s), 0)
    ImageDraw.Draw(swirl_mask).ellipse((s * 0.46, s * 0.02, s * 1.30, s * 0.98), fill=255)
    swirl = shaded(s, Image.composite(swirl_mask, Image.new("L", (s, s), 0), body_mask))
    detail = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(detail)
    d.ellipse(box, outline=EDGE, width=int(w))
    d.ellipse((s * 0.22, s * 0.28, s * 0.38, s * 0.40), fill=SHINE)
    return finish([body, swirl, detail], size, 25)


def xl():
    """The XL Candy icon (a wedge) as the same three layers: body, top layer and back face, outline/shine."""
    size = 64
    s = size * SCALE
    outer = [(s * 0.04, s * 0.66), (s * 0.84, s * 0.14), (s * 0.96, s * 0.30), (s * 0.96, s * 0.80), (s * 0.12, s * 0.86)]
    inner = [(s * 0.12, s * 0.665), (s * 0.83, s * 0.21), (s * 0.91, s * 0.32), (s * 0.91, s * 0.75), (s * 0.15, s * 0.81)]
    body_mask = Image.new("L", (s, s), 0)
    ImageDraw.Draw(body_mask).polygon(inner, fill=255)
    body = shaded(s, body_mask)
    top_mask = Image.new("L", (s, s), 0)
    td = ImageDraw.Draw(top_mask)
    td.polygon([(0, s * 0.62), (s * 0.84, s * 0.08), (s, s * 0.30), (s, s * 0.46), (0, s * 0.80)], fill=255)
    stripe = shaded(s, Image.composite(top_mask, Image.new("L", (s, s), 0), body_mask))
    back_mask = Image.new("L", (s, s), 0)
    ImageDraw.Draw(back_mask).rectangle((s * 0.80, 0, s, s), fill=255)
    stripe.alpha_composite(shaded(s, Image.composite(back_mask, Image.new("L", (s, s), 0), body_mask), 200, 160))
    detail = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(detail)
    d.line(outer + [outer[0]], fill=EDGE, width=int(s * 0.05), joint="curve")
    d.line([(s * 0.20, s * 0.63), (s * 0.70, s * 0.31)], fill=SHINE, width=int(s * 0.03))
    return finish([body, stripe, detail], size)


def array(name: str, data: bytes) -> str:
    rows = [",".join(str(b) for b in data[i:i + 32]) for i in range(0, len(data), 32)]
    return (f"static const unsigned char {name}[{len(data)}]={{\n" + ",\n".join(rows) + "};\n"
            f"static const unsigned {name}_size={len(data)};\n")


def main() -> None:
    parts = {"card": card(False), "card_bg": card(True)}
    for name, layers in (("candy", candy()), ("xl", xl())):
        for part, data in zip(("body", "swirl", "detail"), layers):
            parts[f"{name}_{part}"] = data
    text = ("// Generated by tools/encounter_card_art.py: the encounter IV card's 9-slice backgrounds\n"
            "// (plain, special-background gradient) and its Candy / XL Candy icons (PNG).\n"
            "#pragma once\nnamespace pgr_encounter_card_art {\n"
            f"static const int card_border={CARD_BORDER};  // slice border in pixels, all four sides\n"
            + "".join(array(k, v) for k, v in parts.items()) + "}  // namespace pgr_encounter_card_art\n")
    (ROOT / "pgrazor/native/encounter_card_art.h").write_text(text, encoding="utf-8", newline="\n")
    print("encounter_card_art.h: " + ", ".join(f"{k} {len(v)} bytes" for k, v in parts.items()))


if __name__ == "__main__":
    main()
