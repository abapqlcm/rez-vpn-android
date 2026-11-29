#!/usr/bin/env python3
"""
REZ VPN: build the Earth textures of the globe from public domain NASA data.

Sources (NASA Earth Observatory, public domain):
  * Blue Marble: Next Generation w/ Topography and Bathymetry, July 2004,
    21600x10800 (Reto Stockli, NASA Earth Observatory)
  * Topography / Bathymetry maps gebco_08_rev_elev / gebco_08_rev_bath
    21600x10800 (Jesse Allen, NASA Earth Observatory, data: GEBCO_08 grid)
  * city lights: the existing rez_lights_4k.jpg (NASA Black Marble 2016)

Outputs (assets/earth):
  rez_day_8k.ktx      ETC2 RGB, 8192x4096 + full mip chain  (ES 3 devices)
  rez_normal_4k.ktx   ETC2 RGB, 4096x2048 relief normals (east, north, up)
  rez_lights_4k.ktx   ETC2 RGB, 4096x2048 city lights
  rez_day_4k.jpg      fallback day map for OpenGL ES 2 devices
  rez_mask_2k.png     R water (specular), G land, B procedural clouds
"""
import struct
import sys
import os
import numpy as np
from PIL import Image, ImageFilter
import tifffile
import etcpak

Image.MAX_IMAGE_PIXELS = None
SRC = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(SRC, "out")
STAGE = sys.argv[1] if len(sys.argv) > 1 else "all"
os.makedirs(OUT, exist_ok=True)

GL_COMPRESSED_RGB8_ETC2 = 0x9274
GL_RGB = 0x1907


def etc2_level(img):
    """img: PIL RGB image -> ETC2 RGB blocks (padded to a multiple of 4)"""
    w, h = img.size
    pw, ph = (w + 3) // 4 * 4, (h + 3) // 4 * 4
    a = np.zeros((ph, pw, 4), dtype=np.uint8)
    a[..., 3] = 255
    a[:h, :w, :3] = np.asarray(img.convert("RGB"))
    if pw != w:
        a[:, w:, :] = a[:, w - 1:w, :]
    if ph != h:
        a[h:, :, :] = a[h - 1:h, :, :]
    return etcpak.compress_etc2_rgb(a.tobytes(), pw, ph)


def write_ktx(path, img, srgb_box=True):
    """ETC2 RGB KTX 1.1 with a full mip chain down to 1x1"""
    w, h = img.size
    levels = []
    cur = img
    lw, lh = w, h
    while True:
        levels.append(etc2_level(cur))
        if lw == 1 and lh == 1:
            break
        lw, lh = max(1, lw // 2), max(1, lh // 2)
        cur = img.resize((lw, lh), Image.BOX if srgb_box else Image.LANCZOS) if lw >= 64 else cur.resize((lw, lh), Image.BOX)
    with open(path, "wb") as f:
        f.write(b"\xabKTX 11\xbb\r\n\x1a\n")
        f.write(struct.pack("<13I", 0x04030201, 0, 1, 0, GL_COMPRESSED_RGB8_ETC2, GL_RGB,
                            w, h, 0, 0, 1, len(levels), 0))
        for data in levels:
            f.write(struct.pack("<I", len(data)))
            f.write(data)
    print(path, w, h, len(levels), "levels", os.path.getsize(path), "bytes", flush=True)


def day_map():
    src = Image.open(os.path.join(SRC, "bmng_topo_bathy_07_21600.jpg"))
    src.draft("RGB", (10800, 5400))  # JPEG DCT scaling, much faster
    day8 = src.convert("RGB").resize((8192, 4096), Image.LANCZOS)
    a = np.asarray(day8).astype(np.float32) / 255.0
    # gentle grade: a touch more contrast and saturation, slightly cooler shadows
    lum = (a * np.array([0.2126, 0.7152, 0.0722], dtype=np.float32)).sum(-1, keepdims=True)
    a = lum + (a - lum) * 1.12
    a = np.clip((a - 0.5) * 1.06 + 0.5, 0, 1)
    a[..., 2:3] = np.clip(a[..., 2:3] + 0.012 * (1 - lum), 0, 1)
    day8 = Image.fromarray((a * 255 + 0.5).astype(np.uint8))
    return day8


def heights(size):
    """height in meters (land >= 0, ocean < 0) resampled to size (w, h) + water mask"""
    w, h = size
    e = tifffile.imread(os.path.join(SRC, "gebco_08_rev_elev_21600x10800.tif"))
    e = np.asarray(Image.fromarray(e).resize((w, h), Image.BOX), dtype=np.float32) * (6400.0 / 255.0)
    b = tifffile.imread(os.path.join(SRC, "gebco_08_rev_bath_21600x10800.tif"))
    bimg = Image.fromarray(b)
    del b
    braw = np.asarray(bimg.resize((w, h), Image.BOX), dtype=np.float32)
    depth = (255.0 - braw) * (8000.0 / 255.0)
    water = (braw < 254.5).astype(np.float32)
    hgt = np.where(water > 0.5, -depth, e)
    return hgt, water


def normal_map(size, land_gain=22.0, ocean_gain=9.0):
    w, h = size
    hgt, water = heights(size)
    R = 6371000.0
    lat = (0.5 - (np.arange(h, dtype=np.float32) + 0.5) / h) * np.pi
    coslat = np.maximum(np.cos(lat), 0.15)[:, None]
    dx = 2 * np.pi * R / w * coslat
    dy = np.pi * R / h
    # central differences, wrapping in longitude
    gx = (np.roll(hgt, -1, axis=1) - np.roll(hgt, 1, axis=1)) / (2 * dx)
    gy = np.empty_like(hgt)
    gy[1:-1] = (hgt[:-2] - hgt[2:]) / (2 * dy)   # north is up (row - 1)
    gy[0] = gy[1]
    gy[-1] = gy[-2]
    gain = np.where(water > 0.5, ocean_gain, land_gain).astype(np.float32)
    # soften the land/ocean boundary of the gain (avoid seams at coasts)
    gimg = Image.fromarray((gain / land_gain * 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(2))
    gain = np.asarray(gimg, dtype=np.float32) / 255.0 * land_gain
    # fade the relief towards the poles (equirectangular distortion)
    pole = np.clip((np.cos(lat) - 0.08) / 0.25, 0, 1)[:, None]
    nx = -gx * gain * pole
    ny = -gy * gain * pole
    nz = np.ones_like(nx)
    l = np.sqrt(nx * nx + ny * ny + nz * nz)
    n = np.stack([nx / l, ny / l, nz / l], -1)
    img = Image.fromarray(((n * 0.5 + 0.5) * 255 + 0.5).astype(np.uint8))
    return img, water


def main():
    if STAGE in ("all", "day"):
        stage_day()
    if STAGE in ("all", "normal"):
        stage_normal()


def stage_day():
    day8 = day_map()
    write_ktx(os.path.join(OUT, "rez_day_8k.ktx"), day8)
    day4 = day8.resize((4096, 2048), Image.LANCZOS)
    day4.save(os.path.join(OUT, "rez_day_4k.jpg"), quality=90, optimize=True, progressive=False)
    day4.resize((1600, 800), Image.LANCZOS).save(os.path.join(SRC, "preview_day.jpg"), quality=88)
    del day8


def stage_normal():
    nimg, water = normal_map((4096, 2048))
    write_ktx(os.path.join(OUT, "rez_normal_4k.ktx"), nimg, srgb_box=True)
    nimg.resize((1600, 800), Image.BOX).save(os.path.join(SRC, "preview_normal.png"))

    lights = Image.open(os.path.join(SRC, "rez_lights_4k.jpg")).convert("RGB")
    write_ktx(os.path.join(OUT, "rez_lights_4k.ktx"), lights)

    # mask: water (specular) from the bathymetry, land, clouds of the previous mask
    w2 = Image.fromarray((water * 255).astype(np.uint8)).resize((2048, 1024), Image.BOX)
    w2 = np.asarray(w2, dtype=np.uint8)
    old = np.asarray(Image.open(os.path.join(SRC, "rez_mask_2k_old.png")).convert("RGB").resize((2048, 1024), Image.BILINEAR))
    m = np.stack([w2, 255 - w2, old[..., 2]], -1)
    Image.fromarray(m).save(os.path.join(OUT, "rez_mask_2k.png"), optimize=True)
    print("done", flush=True)


if __name__ == "__main__":
    main()
