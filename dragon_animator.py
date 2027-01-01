"""
Creates a mathematically seamless, slow, shifty looping animation of the glowing
emerald dragon for a wide mobile keyboard background (MP4 + animated WebP).

Every motion (glide, bank angle, breathing scale, sinuous body warp, energy pulse,
smoky mist, and rising embers) uses strictly integer harmonics of
    theta = 2 * pi * frame / TOTAL_FRAMES
so frame TOTAL_FRAMES == frame 0 pixel-for-pixel, eliminating any replay seam.
"""

import math
import pathlib
import subprocess
import numpy as np
import cv2
from PIL import Image

SOURCE_IMAGE = pathlib.Path(
    r"C:\Users\rohit\.gemini\antigravity\brain\0dbc7ef3-72bb-4bd9-ad99-3c85f54f5a73\.user_uploaded\media_1798646180842_15892a79.jpg"
)
OUT_DIR = pathlib.Path(r"c:\Users\rohit\Documents\keyboard\dragon_out")
MP4_OUT = OUT_DIR / "dragon_keyboard_loop.mp4"
WEBP_OUT = OUT_DIR / "dragon_keyboard_loop.webp"
PREVIEW_OUT = OUT_DIR / "dragon_preview_grid.png"

WIDTH = 1080
HEIGHT = 540
FPS = 30
DURATION_SEC = 12
TOTAL_FRAMES = FPS * DURATION_SEC  # 360 frames

WEBP_W = 720
WEBP_H = 360
WEBP_FPS = 20  # 240 frames over 12s -> small, crisp, smooth inside QuickKeys


def load_prepared_dragon(path: pathlib.Path, target_height: int) -> tuple[np.ndarray, np.ndarray]:
    """Crops tightly around the glowing dragon, scales cleanly, and separates energy glow."""
    bgr = cv2.imread(str(path), cv2.IMREAD_COLOR)
    if bgr is None:
        raise FileNotFoundError(f"Could not read source image: {path}")

    gray = bgr.max(axis=2)
    ys, xs = np.where(gray > 14)
    pad = 28
    x0 = max(0, int(xs.min()) - pad)
    x1 = min(bgr.shape[1], int(xs.max()) + pad)
    y0 = max(0, int(ys.min()) - pad)
    y1 = min(bgr.shape[0], int(ys.max()) + pad)
    crop = bgr[y0:y1, x0:x1].astype(np.float32) / 255.0

    # Gently boost background purity so pure-black regions stay crystal clean
    lum = crop.max(axis=2, keepdims=True)
    crop = np.clip((crop - 0.015) / 0.985, 0.0, 1.0)
    crop *= np.clip(lum / 0.06, 0.0, 1.0)

    h, w = crop.shape[:2]
    scale = target_height / float(h)
    new_w = int(round(w * scale))
    new_h = target_height
    resized = cv2.resize(crop, (new_w, new_h), interpolation=cv2.INTER_CUBIC)
    resized = np.clip(resized, 0.0, 1.0)

    # Extra canvas margin so wave warp / halo never clips against edges
    m = 56
    padded = np.zeros((new_h + m * 2, new_w + m * 2, 3), dtype=np.float32)
    padded[m:m + new_h, m:m + new_w] = resized

    # Build normalized emerald energy mask (BGR ordering: G=1, R=2, B=0)
    energy = np.clip(padded[:, :, 1] - 0.25 * (padded[:, :, 0] + padded[:, :, 2]), 0.0, 1.0)
    return padded, energy


class PeriodicParticles:
    """Strictly periodic drifting emerald embers & glowing energy motes."""

    def __init__(self, count: int, width: int, height: int, seed: int = 17):
        rng = np.random.default_rng(seed)
        self.count = count
        self.w = width
        self.h = height
        self.x0 = rng.uniform(0.0, 1.0, count)
        self.y0 = rng.uniform(0.0, 1.0, count)
        # Integer cycles per full loop -> guaranteed exact wrap at theta = 2*pi
        self.vx_cycles = rng.choice([-1, 0, 1, 2], size=count, p=[0.22, 0.28, 0.35, 0.15])
        self.vy_cycles = rng.choice([1, 2, 3], size=count, p=[0.50, 0.35, 0.15])
        self.sway_amp = rng.uniform(10.0, 42.0, count)
        self.sway_harm = rng.choice([1, 2, 3], size=count)
        self.phase = rng.uniform(0.0, 2.0 * math.pi, count)
        self.pulse_harm = rng.choice([1, 2, 3, 4], size=count)
        self.radius = rng.uniform(1.6, 4.4, count)
        self.bright = rng.uniform(0.35, 1.0, count)
        self.is_cyan = rng.uniform(0.0, 1.0, count) > 0.72

    def draw(self, canvas: np.ndarray, theta: float) -> None:
        h, w = self.h, self.w
        glow_layer = np.zeros((h, w, 3), dtype=np.float32)

        for i in range(self.count):
            # Periodic wrap in [0, 1) using integer cycles
            u = (self.x0[i] + self.vx_cycles[i] * (theta / (2.0 * math.pi))) % 1.0
            v = (self.y0[i] - self.vy_cycles[i] * (theta / (2.0 * math.pi))) % 1.0
            px = u * w + self.sway_amp[i] * math.sin(self.sway_harm[i] * theta + self.phase[i])
            px = px % w
            py = v * h
            pulse = 0.28 + 0.72 * (0.5 + 0.5 * math.sin(self.pulse_harm[i] * theta + self.phase[i] * 1.7))
            alpha = self.bright[i] * pulse
            r = self.radius[i]

            if self.is_cyan[i]:
                col = (0.65 * alpha, 1.0 * alpha, 0.25 * alpha)  # BGR cyan-emerald
            else:
                col = (0.18 * alpha, 1.0 * alpha, 0.22 * alpha)  # BGR neon emerald

            cv2.circle(glow_layer, (int(px), int(py)), max(1, int(round(r))), col, -1, lineType=cv2.LINE_AA)

        # Soft bloom pass over particles for cinematic glow
        bloom = cv2.GaussianBlur(glow_layer, (0, 0), sigmaX=5.5, sigmaY=5.5)
        canvas += glow_layer * 0.85 + bloom * 1.15


def build_mist_coords(w: int, h: int) -> tuple[np.ndarray, np.ndarray]:
    # Compute mist at quarter resolution for silky speed + smooth upscaling
    mw, mh = w // 4, h // 4
    yy, xx = np.mgrid[0:mh, 0:mw].astype(np.float32)
    return xx / mw * (2.0 * math.pi), yy / mh * (2.0 * math.pi)


def render_mist(ux: np.ndarray, uy: np.ndarray, theta: float, w: int, h: int) -> np.ndarray:
    """Strictly periodic dark emerald smoky nebula drifting softly behind the dragon."""
    f1 = np.sin(ux * 1.0 + theta + 0.6 * np.cos(uy * 1.0 - theta))
    f2 = np.cos(ux * 2.0 - 2.0 * theta + 0.8 * np.sin(uy * 1.0 + theta))
    f3 = np.sin(uy * 2.0 + theta + 0.5 * np.sin(ux * 1.0 - 2.0 * theta))
    mist = np.clip((f1 * 0.45 + f2 * 0.30 + f3 * 0.25) * 0.5 + 0.5, 0.0, 1.0)
    mist = mist ** 2.2

    small = np.zeros((ux.shape[0], ux.shape[1], 3), dtype=np.float32)
    # Deep obsidian -> dark emerald jade pockets (keeps key labels ultra-readable!)
    small[:, :, 0] = 0.006 + mist * 0.032  # B
    small[:, :, 1] = 0.012 + mist * 0.135  # G
    small[:, :, 2] = 0.004 + mist * 0.018  # R
    return cv2.resize(small, (w, h), interpolation=cv2.INTER_CUBIC)


def build_vignette(w: int, h: int) -> np.ndarray:
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    nx = (xx / w - 0.5) * 2.0
    ny = (yy / h - 0.5) * 2.0
    rad = np.sqrt((nx * 0.78) ** 2 + (ny * 1.05) ** 2)
    vig = np.clip(1.0 - 0.52 * (rad ** 2.2), 0.25, 1.0)
    return vig[:, :, None].astype(np.float32)


def main() -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    dragon_bgr, dragon_energy = load_prepared_dragon(SOURCE_IMAGE, target_height=468)
    dh, dw = dragon_bgr.shape[:2]
    print(f"Prepared dragon layer: {dw}x{dh}")

    # Precompute normalized coordinates on the dragon patch for fast sinuous warp
    dy_grid, dx_grid = np.mgrid[0:dh, 0:dw].astype(np.float32)
    y_norm = dy_grid / float(dh)
    x_norm = dx_grid / float(dw)
    # Tail (bottom) slithers more smoothly and widely; head (top) sways subtly
    tail_flex = 0.32 + 0.88 * (y_norm ** 1.25)

    mist_ux, mist_uy = build_mist_coords(WIDTH, HEIGHT)
    vignette = build_vignette(WIDTH, HEIGHT)
    particles = PeriodicParticles(count=64, width=WIDTH, height=HEIGHT, seed=29)

    def render_frame(theta: float) -> np.ndarray:
        canvas = render_mist(mist_ux, mist_uy, theta, WIDTH, HEIGHT)

        # Sinuous periodic body warp (integer harmonics only!)
        wave_x = (
            9.5 * np.sin(y_norm * 2.0 * math.pi * 1.75 - theta)
            + 3.8 * np.sin(y_norm * 2.0 * math.pi * 3.10 - 2.0 * theta + x_norm * 2.2)
        ) * tail_flex
        wave_y = (
            4.2 * np.sin(x_norm * 2.0 * math.pi * 1.60 + theta)
            + 2.6 * np.sin(y_norm * 2.0 * math.pi * 2.30 - 2.0 * theta)
        ) * tail_flex

        map_x = (dx_grid + wave_x).astype(np.float32)
        map_y = (dy_grid + wave_y).astype(np.float32)

        warped_bgr = cv2.remap(dragon_bgr, map_x, map_y, cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT)
        warped_energy = cv2.remap(dragon_energy, map_x, map_y, cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT)

        # Traveling emerald bio-energy pulse sweeping slowly from horns to tail
        spine_pulse = 0.78 + 0.42 * (0.5 + 0.5 * np.sin(y_norm * 2.0 * math.pi * 1.5 - 2.0 * theta))
        breath = 0.90 + 0.16 * math.sin(2.0 * theta)
        energy_mod = warped_energy * spine_pulse * breath

        # Enhance neon emerald rim while preserving sharp dark inner dragon body
        glow_tight = cv2.GaussianBlur(energy_mod, (0, 0), sigmaX=5.0, sigmaY=5.0)
        glow_wide = cv2.GaussianBlur(energy_mod, (0, 0), sigmaX=19.0, sigmaY=19.0)

        dragon_lit = warped_bgr * (0.86 + 0.24 * spine_pulse[:, :, None] * breath)
        dragon_lit[:, :, 0] += glow_tight * 0.12 + glow_wide * 0.08  # cool emerald cyan touch
        dragon_lit[:, :, 1] += glow_tight * 0.52 + glow_wide * 0.42  # vibrant neon green aura
        dragon_lit[:, :, 2] += glow_tight * 0.05 + glow_wide * 0.03
        dragon_lit = np.clip(dragon_lit, 0.0, 1.0)

        # Shifty figure-8 Lissajous glide + subtle banking tilt + slow breathing scale
        cx = WIDTH * 0.5 + 215.0 * math.sin(theta) + 42.0 * math.sin(2.0 * theta)
        cy = HEIGHT * 0.5 + 14.0 * math.sin(2.0 * theta) + 7.0 * math.cos(3.0 * theta)
        angle_deg = -5.8 * math.cos(theta) + 2.4 * math.sin(2.0 * theta)
        scale = 1.0 + 0.045 * math.sin(2.0 * theta)

        # Faint giant drifting spirit echo behind the hero dragon fills wide keyboard richly
        echo_cx = WIDTH * 0.5 - 120.0 * math.sin(theta)
        echo_cy = HEIGHT * 0.5 + 10.0 * math.cos(theta)
        echo_m = cv2.getRotationMatrix2D((dw * 0.5, dh * 0.5), angle_deg * 0.5, scale * 1.48)
        echo_m[0, 2] += echo_cx - dw * 0.5
        echo_m[1, 2] += echo_cy - dh * 0.5
        echo_glow = cv2.warpAffine(
            glow_wide, echo_m, (WIDTH, HEIGHT),
            flags=cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT,
        )
        canvas[:, :, 0] += echo_glow * 0.05
        canvas[:, :, 1] += echo_glow * 0.24
        canvas[:, :, 2] += echo_glow * 0.02

        # Ambient emerald floor aura centered underneath the dragon
        aura = np.zeros((HEIGHT, WIDTH), dtype=np.float32)
        cv2.circle(aura, (int(cx), int(cy)), 245, 0.42 * breath, -1)
        aura = cv2.GaussianBlur(aura, (0, 0), sigmaX=75.0, sigmaY=75.0)
        canvas[:, :, 0] += aura * 0.06
        canvas[:, :, 1] += aura * 0.26
        canvas[:, :, 2] += aura * 0.02

        # Hero dragon transform onto the full wide canvas
        mat = cv2.getRotationMatrix2D((dw * 0.5, dh * 0.5), angle_deg, scale)
        mat[0, 2] += cx - dw * 0.5
        mat[1, 2] += cy - dh * 0.5
        placed_dragon = cv2.warpAffine(
            dragon_lit, mat, (WIDTH, HEIGHT),
            flags=cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT,
        )

        # Screen-style additive blend keeps pure black invisible while glowing emerald shines!
        canvas = 1.0 - (1.0 - np.clip(canvas, 0.0, 1.0)) * (1.0 - placed_dragon)

        # Shifty drifting periodic embers on top
        particles.draw(canvas, theta)

        # Subtle dark keyboard vignette for crisp keycap contrast
        canvas = np.clip(canvas * vignette, 0.0, 1.0)
        return (canvas * 255.0 + 0.5).astype(np.uint8)

    # Verify exact mathematical loop closure: theta=0 vs theta=2*pi
    f_start = render_frame(0.0)
    f_end_loop = render_frame(2.0 * math.pi)
    exact_mae = float(np.mean(np.abs(f_start.astype(np.float32) - f_end_loop.astype(np.float32))))
    f_step1 = render_frame(2.0 * math.pi / TOTAL_FRAMES)
    f_last = render_frame(2.0 * math.pi * (TOTAL_FRAMES - 1) / TOTAL_FRAMES)
    step_mae = float(np.mean(np.abs(f_start.astype(np.float32) - f_step1.astype(np.float32))))
    seam_mae = float(np.mean(np.abs(f_start.astype(np.float32) - f_last.astype(np.float32))))
    print(f"Loop exactness MAE(0, 2pi) = {exact_mae:.6f} | step(0->1) = {step_mae:.3f} | seam(last->0) = {seam_mae:.3f}")

    # Pipe raw BGR frames directly into FFmpeg for fast, crisp H.264 MP4 encoding
    ffmpeg_cmd = [
        "ffmpeg", "-y",
        "-f", "rawvideo",
        "-vcodec", "rawvideo",
        "-pix_fmt", "bgr24",
        "-s", f"{WIDTH}x{HEIGHT}",
        "-r", str(FPS),
        "-i", "-",
        "-an",
        "-c:v", "libx264",
        "-preset", "medium",
        "-crf", "18",
        "-pix_fmt", "yuv420p",
        "-movflags", "+faststart",
        str(MP4_OUT),
    ]
    proc = subprocess.Popen(ffmpeg_cmd, stdin=subprocess.PIPE, stderr=subprocess.PIPE)
    assert proc.stdin is not None

    preview_indices = {0, TOTAL_FRAMES // 4, TOTAL_FRAMES // 2, (TOTAL_FRAMES * 3) // 4}
    previews = []

    for i in range(TOTAL_FRAMES):
        theta = 2.0 * math.pi * i / TOTAL_FRAMES
        frame = render_frame(theta)
        proc.stdin.write(frame.tobytes())
        if i in preview_indices:
            previews.append(frame)
        if (i + 1) % 60 == 0:
            print(f"Rendered {i + 1}/{TOTAL_FRAMES} frames...")

    proc.stdin.close()
    stderr_out = proc.stderr.read().decode("utf-8", errors="ignore") if proc.stderr else ""
    ret = proc.wait()
    if ret != 0:
        raise RuntimeError(f"FFmpeg MP4 failed ({ret}):\n{stderr_out}")

    # Save 2x2 visual preview grid
    top = np.hstack([previews[0], previews[1]])
    bot = np.hstack([previews[2], previews[3]])
    grid = np.vstack([top, bot])
    cv2.imwrite(str(PREVIEW_OUT), grid)

    # Also build seamless animated WebP ready for QuickKeys "+ Photo / GIF" background!
    webp_cmd = [
        "ffmpeg", "-y",
        "-i", str(MP4_OUT),
        "-vf", f"fps={WEBP_FPS},scale={WEBP_W}:{WEBP_H}:flags=lanczos",
        "-c:v", "libwebp",
        "-lossless", "0",
        "-q:v", "76",
        "-preset", "picture",
        "-loop", "0",
        "-an",
        str(WEBP_OUT),
    ]
    subprocess.run(webp_cmd, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)

    # Quick Pillow sanity check that animated WebP loops infinitely
    with Image.open(WEBP_OUT) as im:
        print(f"Animated WebP: frames={getattr(im, 'n_frames', 1)}, size={im.size}, loop={im.info.get('loop')}")

    print(f"Saved MP4 : {MP4_OUT} ({MP4_OUT.stat().st_size / (1024*1024):.2f} MB)")
    print(f"Saved WebP: {WEBP_OUT} ({WEBP_OUT.stat().st_size / (1024*1024):.2f} MB)")
    print(f"Saved Grid: {PREVIEW_OUT}")


if __name__ == "__main__":
    main()
