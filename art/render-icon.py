#!/usr/bin/env python3
"""Render the launcher icon layers and the F-Droid listing icon from ic_launcher_source.png.

Run `python3 art/render-icon.py` (needs Pillow). It rewrites
`app/src/main/res/mipmap-*/ic_launcher_foreground.webp` and
`fastlane/metadata/android/en-US/images/icon.png`.

An adaptive icon layer is 108dp and a launcher shows only about its central 72dp, so
the picture is shrunk until the bell's farthest point is BELL_RADIUS_DP from the
centre. The shrunk picture no longer covers the layer; the rest is filled by folding
a bell-free band of the picture's edge back and forth. At 27dp the picture covers
about 62dp, so the innermost fold is visible at the rim of the icon.

The bell is found by colour (yellow on blue), so another picture may need other
thresholds in `bell_mask`.
"""
import math
from pathlib import Path

from PIL import Image, ImageChops, ImageFilter, ImageOps, ImageStat

REPO = Path(__file__).resolve().parent.parent
SOURCE = REPO / "art/ic_launcher_source.png"
LISTING_ICON = REPO / "fastlane/metadata/android/en-US/images/icon.png"

LAYER_DP = 108
# The safe zone ends at 33dp; 27dp keeps a gap to launcher masks tighter than 72dp.
BELL_RADIUS_DP = 27
LAYER_PX = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}
# Has to stay narrower than the gap between the bell and every edge of the picture,
# or the fold would reflect a piece of the bell into the margin.
FOLD_BAND_PX = 100


def bell_mask(picture):
    red, _, blue = picture.split()
    yellow = ImageChops.multiply(
        Image.eval(blue, lambda v: 255 if v < 110 else 0),
        Image.eval(red, lambda v: 255 if v > 170 else 0),
    )
    return yellow.filter(ImageFilter.MedianFilter(7))


def farthest_bell_point(mask, centre):
    left, top, right, bottom = mask.getbbox()
    pixels = mask.load()
    return max(
        math.hypot(x - centre[0], y - centre[1])
        for y in range(top, bottom, 2)
        for x in range(left, right, 2)
        if pixels[x, y]
    )


def fold_out(picture, margin, horizontal):
    """Grow the picture by margin on both sides of one axis, folding its edge band outwards."""
    width, height = picture.size
    length = width if horizontal else height
    grown = Image.new("RGB", (width + 2 * margin, height) if horizontal else (width, height + 2 * margin))
    grown.paste(picture, (margin, 0) if horizontal else (0, margin))
    flip = ImageOps.mirror if horizontal else ImageOps.flip

    for at_start, band_start in ((True, 0), (False, length - FOLD_BAND_PX)):
        band_end = band_start + FOLD_BAND_PX
        band = picture.crop((band_start, 0, band_end, height) if horizontal else (0, band_start, width, band_end))
        filled = 0
        mirrored = True
        while filled < margin:
            offset = margin - filled - FOLD_BAND_PX if at_start else margin + length + filled
            grown.paste(flip(band) if mirrored else band, (offset, 0) if horizontal else (0, offset))
            filled += FOLD_BAND_PX
            mirrored = not mirrored
    return grown


def main():
    picture = Image.open(SOURCE).convert("RGB")
    width, height = picture.size
    if width != height:
        raise SystemExit("the source picture has to be square")
    mask = bell_mask(picture)
    bell_box = mask.getbbox()
    if bell_box is None:
        raise SystemExit("no bell found: adjust the colour thresholds in bell_mask")
    left, top, right, bottom = bell_box
    if FOLD_BAND_PX >= min(left, top, width - right, height - bottom):
        raise SystemExit("FOLD_BAND_PX is wider than the gap around the bell")

    centre = ((left + right) / 2, (top + bottom) / 2)
    layer_span = LAYER_DP * farthest_bell_point(mask, centre) / BELL_RADIUS_DP
    off_centre = max(abs(centre[0] - width / 2), abs(centre[1] - height / 2))
    margin = max(0, math.ceil(layer_span / 2 + off_centre - min(width, height) / 2) + 2)
    grown = fold_out(fold_out(picture, margin, True), margin, False)
    crop_left = margin + centre[0] - layer_span / 2
    crop_top = margin + centre[1] - layer_span / 2
    layer = grown.crop(
        (round(crop_left), round(crop_top), round(crop_left + layer_span), round(crop_top + layer_span))
    )
    print(f"picture covers {LAYER_DP * width / layer_span:.1f} of {LAYER_DP}dp")

    for density, size in LAYER_PX.items():
        target = REPO / f"app/src/main/res/mipmap-{density}/ic_launcher_foreground.webp"
        target.parent.mkdir(parents=True, exist_ok=True)
        layer.resize((size, size), Image.LANCZOS).save(target, "WEBP", quality=92, method=6)
        print(target.relative_to(REPO))

    picture.resize((512, 512), Image.LANCZOS).save(LISTING_ICON, "PNG", optimize=True)
    print(LISTING_ICON.relative_to(REPO))

    # For res/values/ic_launcher_background.xml, which is set by hand.
    quilt = ImageStat.Stat(picture, ImageChops.invert(mask)).mean
    print("quilt mean colour #%02X%02X%02X" % tuple(round(channel) for channel in quilt))


if __name__ == "__main__":
    main()
