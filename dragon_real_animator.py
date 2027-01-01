"""
Unified-silhouette 3D-rolled articulated tribal neon-emerald dragon for QuickKeys.

Renders a genuine swimming Eastern/tribal serpent dragon inspired by the uploaded
neon-emerald artwork (jet-black obsidian body, unbroken acid-lime razor outlines,
toxic emerald multi-scale aura, flowing flame horns, sickle talons, glowing inner
energy ribbons, barbed flame-whip tail) with:
  - Wide graceful 3D Lissajous figure-8 path (large smooth turn radius, no pinches)
  - 3-pass merged silhouette per depth run (rim pass -> obsidian core pass -> inner
    ribbons) so torso, dorsal flames, mane, and muscular legs merge seamlessly with
    ZERO centipede boxes or detached shoulder rectangles!
  - True continuous 3D spine roll through vertical turns (profile -> dorsal -> profile)
    with widened crown & cheek plumes so dorsal turns look regal & ferocious
  - Smooth Catmull-Rom upsampled curves everywhere (horns, dorsal blades, limbs, tail)
  - Exact mathematical loop closure across every layer (MAE(0, 2*pi) == 0.000000)
"""

import argparse
import math
import pathlib
import subprocess
import numpy as np
import cv2
from PIL import Image

OUT_DIR = pathlib.Path(r"c:\Users\rohit\Documents\keyboard\dragon_out")
MP4_OUT = OUT_DIR / "dragon_real_loop.mp4"
WEBP_OUT = OUT_DIR / "dragon_real_loop.webp"
PREVIEW_OUT = OUT_DIR / "dragon_real_preview.png"
TURNS_OUT = OUT_DIR / "dragon_real_turns.png"

WIDTH = 1080
HEIGHT = 540
FPS = 30
DURATION_SEC = 12
TOTAL_FRAMES = FPS * DURATION_SEC  # 360 frames

WEBP_W = 720
WEBP_H = 360
WEBP_FPS = 20

NUM_SEGMENTS = 96
NUM_STEPS_LUT = 1440


def sample_path_3d(u: np.ndarray) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Pure wide figure-8 path: R_min = 194 px at side loops (no tight hairpin bends!)."""
    x = WIDTH * 0.50 + 355.0 * np.sin(u)
    y = HEIGHT * 0.50 + 132.0 * np.sin(2.0 * u)
    z = 0.28 * np.cos(2.0 * u)  # depth in [-0.28, +0.28], clean crossing at center
    return x, y, z


def build_arc_length_lut() -> tuple[np.ndarray, float]:
    u = np.linspace(0.0, 2.0 * math.pi, NUM_STEPS_LUT, endpoint=False)
    x, y, z = sample_path_3d(u)
    dx = np.roll(x, -1) - x
    dy = np.roll(y, -1) - y
    dz = (np.roll(z, -1) - z) * 140.0
    ds = np.sqrt(dx * dx + dy * dy + dz * dz)
    cum = np.concatenate([[0.0], np.cumsum(ds)])
    return cum, float(cum[-1])


def eval_spine_at_theta(
    theta: float,
    cum_len: np.ndarray,
    total_len: float,
    body_len_px: float = 610.0,
) -> tuple[np.ndarray, np.ndarray, np.ndarray, np.ndarray, np.ndarray, np.ndarray]:
    head_s = ((theta / (2.0 * math.pi)) % 1.0) * total_len
    fracs = np.linspace(0.0, 1.0, NUM_SEGMENTS)
    seg_s = (head_s - fracs * body_len_px) % total_len

    u_table = np.linspace(0.0, 2.0 * math.pi, NUM_STEPS_LUT + 1)
    u = np.interp(seg_s, cum_len, u_table)
    x, y, z = sample_path_3d(u)

    # Path tangent & normal for organic serpentine swimming wave
    eps = 0.004
    xf, yf, _ = sample_path_3d(u + eps)
    xb, yb, _ = sample_path_3d(u - eps)
    tx, ty = xf - xb, yf - yb
    tlen = np.maximum(np.sqrt(tx * tx + ty * ty), 1e-5)
    nx, ny = -ty / tlen, tx / tlen

    # Subtle fluid slither wave (stronger toward whip tail; integer harmonic 4)
    slither_amp = 4.0 + 18.0 * (fracs ** 1.15)
    slither = slither_amp * np.sin(fracs * 2.0 * math.pi * 2.0 - 4.0 * theta)
    x = x + nx * slither
    y = y + ny * slither

    angs = np.zeros(NUM_SEGMENTS, dtype=np.float32)
    for i in range(NUM_SEGMENTS):
        if i == 0:
            vx, vy = x[0] - x[1], y[0] - y[1]
        elif i == NUM_SEGMENTS - 1:
            vx, vy = x[i - 1] - x[i], y[i - 1] - y[i]
        else:
            vx, vy = x[i - 1] - x[i + 1], y[i - 1] - y[i + 1]
        angs[i] = math.atan2(vy, vx)

    # Smooth banking roll: +1 right profile, -1 left profile, 0 regal dorsal view at turn
    tanh_norm = math.tanh(2.8)
    rolls = (np.tanh(np.cos(angs) * 2.8) / tanh_norm).astype(np.float32)
    scales = (1.0 + z * 0.72).astype(np.float32)
    return x, y, z, angs, rolls, scales


def body_radius(frac: float) -> float:
    """Bold muscular S-serpent silhouette matching the reference tribal dragon."""
    if frac < 0.11:
        return 17.5 + 14.5 * math.sin((frac / 0.11) * math.pi * 0.5)
    t = (frac - 0.11) / 0.89
    return 32.0 * ((1.0 - t) ** 0.82) + 2.8


def sample_curve(ctrl: list[tuple[float, float, float]], samples_per_seg: int = 6, closed: bool = True) -> np.ndarray:
    """Smooth Catmull-Rom curve from 3D control points (curved flames, talons, horns)."""
    arr = np.array(ctrl, dtype=np.float32)
    n = len(arr)
    if n < 3:
        return arr
    out = []
    limit = n if closed else n - 1
    for i in range(limit):
        p0 = arr[(i - 1) % n] if closed else arr[max(0, i - 1)]
        p1 = arr[i]
        p2 = arr[(i + 1) % n] if closed else arr[min(n - 1, i + 1)]
        p3 = arr[(i + 2) % n] if closed else arr[min(n - 1, i + 2)]
        for k in range(samples_per_seg):
            t = k / float(samples_per_seg)
            t2, t3 = t * t, t * t * t
            pt = 0.5 * (
                2.0 * p1
                + (-p0 + p2) * t
                + (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) * t2
                + (-p0 + 3.0 * p1 - 3.0 * p2 + p3) * t3
            )
            out.append(pt)
    if not closed:
        out.append(arr[-1])
    return np.array(out, dtype=np.float32)


def project_3d(pts3: np.ndarray, cx: float, cy: float, ang: float, roll_r: float, scale: float) -> np.ndarray:
    dorsal_b = math.sqrt(max(0.0, 1.0 - roll_r * roll_r))
    lx = pts3[:, 0] * scale
    ly = (pts3[:, 1] * roll_r + pts3[:, 2] * dorsal_b) * scale
    c, s = math.cos(ang), math.sin(ang)
    ox = cx + lx * c - ly * s
    oy = cy + lx * s + ly * c
    return np.stack([ox, oy], axis=1).astype(np.int32)


def neon_palette(depth_bright: float, pulse: float = 1.0) -> tuple[tuple[float, float, float], tuple[float, float, float]]:
    b = depth_bright * pulse
    glow = (0.04 * b, min(1.35, 1.05 * b), 0.14 * b)   # vivid toxic emerald aura (BGR)
    rim = (0.34 * b, min(1.45, 1.15 * b), 0.42 * b)    # sharp acid-lime razor highlight
    return glow, rim


class LayerDraw:
    """
    Collects silhouette polygons & strokes inside one contiguous depth slice so we can
    render them in 3 strict passes:
      1) Outer toxic-emerald neon halo (glow_buf)
      2) Merged acid-lime rim outline (body_buf + alpha_buf)
      3) Merged pitch-black obsidian inner body (body_buf + alpha_buf)
    Result: seamless organic tribal silhouettes where limbs, horns & blades flow cleanly
    out of the torso with zero internal cut-lines!
    """

    def __init__(self) -> None:
        self.polys: list[tuple[np.ndarray, tuple[float, float, float], tuple[float, float, float], int]] = []
        self.lines: list[tuple[np.ndarray, int, tuple[float, float, float], tuple[float, float, float]]] = []
        self.accents: list[tuple[np.ndarray, int, tuple[float, float, float]]] = []
        self.eyes: list[tuple[np.ndarray, tuple[float, float, float]]] = []
        self.mouth_fires: list[tuple[int, int, int, tuple[float, float, float]]] = []

    def add_poly(self, pts: np.ndarray, glow_col, rim_col, rim_px: int = 3) -> None:
        self.polys.append((pts, glow_col, rim_col, max(1, rim_px)))

    def add_ribbon(self, pts: np.ndarray, width_px: int, glow_col, rim_col) -> None:
        self.lines.append((pts, max(1, width_px), glow_col, rim_col))

    def add_accent(self, pts: np.ndarray, width_px: int, col) -> None:
        self.accents.append((pts, max(1, width_px), col))

    def add_eye(self, pts: np.ndarray, col) -> None:
        self.eyes.append((pts, col))

    def add_fire(self, x: int, y: int, r: int, col) -> None:
        self.mouth_fires.append((x, y, max(1, r), col))

    def flush(self, glow_buf: np.ndarray, body_buf: np.ndarray, alpha_buf: np.ndarray) -> None:
        obsidian = (0.004, 0.010, 0.005)
        # Pass 1: glow aura + outer rim silhouette (slightly dilated)
        for pts, glow_col, rim_col, rim_px in self.polys:
            cv2.fillPoly(glow_buf, [pts], glow_col, lineType=cv2.LINE_AA)
            cv2.polylines(glow_buf, [pts], True, glow_col, rim_px * 2 + 1, lineType=cv2.LINE_AA)
            cv2.polylines(body_buf, [pts], True, rim_col, rim_px * 2, lineType=cv2.LINE_AA)
            cv2.fillPoly(body_buf, [pts], rim_col, lineType=cv2.LINE_AA)
            cv2.polylines(alpha_buf, [pts], True, 1.0, rim_px * 2, lineType=cv2.LINE_AA)
            cv2.fillPoly(alpha_buf, [pts], 1.0, lineType=cv2.LINE_AA)

        # Pass 2: inner obsidian body fill (erases ALL internal polygon borders!)
        for pts, _, _, _ in self.polys:
            cv2.fillPoly(body_buf, [pts], obsidian, lineType=cv2.LINE_AA)

        # Tapered curved glowing whiskers (drawn after core so they shine cleanly)
        for pts, w_px, glow_col, rim_col in self.lines:
            for k in range(len(pts) - 1):
                t = k / max(1, len(pts) - 1)
                wt = max(1, int(round(w_px * (1.0 - 0.65 * t))))
                p0, p1 = tuple(pts[k]), tuple(pts[k + 1])
                cv2.line(glow_buf, p0, p1, glow_col, wt + 3, lineType=cv2.LINE_AA)
                cv2.line(body_buf, p0, p1, rim_col, wt, lineType=cv2.LINE_AA)
                cv2.line(alpha_buf, p0, p1, 0.96, wt, lineType=cv2.LINE_AA)

        # Glowing continuous inner tribal energy ribbons flowing down the body
        for pts, w_px, col in self.accents:
            cv2.polylines(glow_buf, [pts], False, col, w_px + 2, lineType=cv2.LINE_AA)
            cv2.polylines(body_buf, [pts], False, col, w_px, lineType=cv2.LINE_AA)
            cv2.polylines(alpha_buf, [pts], False, 1.0, w_px, lineType=cv2.LINE_AA)

        # Inner mouth toxic plasma glow
        for fx, fy, r, col in self.mouth_fires:
            cv2.circle(glow_buf, (fx, fy), r, col, -1, lineType=cv2.LINE_AA)

        # Fierce glowing slit eyes on top of skull
        for pts, col in self.eyes:
            cv2.fillPoly(glow_buf, [pts], col, lineType=cv2.LINE_AA)
            cv2.fillPoly(body_buf, [pts], col, lineType=cv2.LINE_AA)
            cv2.fillPoly(alpha_buf, [pts], 1.0, lineType=cv2.LINE_AA)


def add_sharp_blade(
    layer: LayerDraw,
    cx: float,
    cy: float,
    ang: float,
    roll_r: float,
    scale: float,
    pts3: list[tuple[float, float, float]],
    glow_col,
    rim_col,
    rim_px: int = 1,
) -> None:
    """Razor-sharp tribal flame blade using quadratic Bézier edges that meet at needle tips."""
    n = len(pts3)
    out = []
    for i in range(n):
        p0 = np.array(pts3[i], dtype=np.float32)
        p1 = np.array(pts3[(i + 1) % n], dtype=np.float32)
        out.append(p0)
        # Keep straight razor tapers into sharp points without rounding corners into ovals
        mid = (p0 + p1) * 0.5
        out.append(mid)
    layer.add_poly(project_3d(np.array(out, dtype=np.float32), cx, cy, ang, roll_r, scale), glow_col, rim_col, rim_px)


def add_curved_blade(
    layer: LayerDraw,
    cx: float,
    cy: float,
    ang: float,
    roll_r: float,
    scale: float,
    ctrl3: list[tuple[float, float, float]],
    glow_col,
    rim_col,
    rim_px: int = 2,
) -> None:
    curve3 = sample_curve(ctrl3, samples_per_seg=4, closed=True)
    layer.add_poly(project_3d(curve3, cx, cy, ang, roll_r, scale), glow_col, rim_col, rim_px)


def add_sharp_arc_blade(
    layer: LayerDraw,
    cx: float,
    cy: float,
    ang: float,
    roll_r: float,
    scale: float,
    base_a: tuple[float, float, float],
    ctrl_out: tuple[float, float, float],
    tip: tuple[float, float, float],
    ctrl_in: tuple[float, float, float],
    base_b: tuple[float, float, float],
    glow_col,
    rim_col,
    rim_px: int = 1,
    steps: int = 6,
) -> None:
    """Two quadratic Bézier curves meeting at a razor-sharp needle tip (true flame silhouette!)."""
    ba = np.array(base_a, dtype=np.float32)
    co = np.array(ctrl_out, dtype=np.float32)
    tp = np.array(tip, dtype=np.float32)
    ci = np.array(ctrl_in, dtype=np.float32)
    bb = np.array(base_b, dtype=np.float32)
    pts = []
    for k in range(steps + 1):
        t = k / float(steps)
        s = 1.0 - t
        pts.append(s * s * ba + 2.0 * s * t * co + t * t * tp)
    for k in range(1, steps + 1):
        t = k / float(steps)
        s = 1.0 - t
        pts.append(s * s * tp + 2.0 * s * t * ci + t * t * bb)
    layer.add_poly(project_3d(np.array(pts, dtype=np.float32), cx, cy, ang, roll_r, scale), glow_col, rim_col, rim_px)


def add_head(
    layer: LayerDraw,
    hx: float,
    hy: float,
    ang: float,
    roll_r: float,
    scale: float,
    theta: float,
    depth_bright: float,
) -> tuple[float, float]:
    """Fierce tribal serpent head matching uploaded dragon silhouette + wide regal dorsal crown."""
    sc = scale * 1.62
    glow_col, rim_col = neon_palette(depth_bright, 1.10)
    dorsal_b = math.sqrt(max(0.0, 1.0 - roll_r * roll_r))
    jaw_open = 0.16 + 0.18 * (0.5 + 0.5 * math.sin(2.0 * theta - 0.5)) ** 1.4

    def rot_pitch(pts3: np.ndarray, pitch: float) -> np.ndarray:
        c, s = math.cos(pitch), math.sin(pitch)
        out = pts3.copy()
        out[:, 0] = pts3[:, 0] * c - pts3[:, 1] * s
        out[:, 1] = pts3[:, 0] * s + pts3[:, 1] * c
        return out

    near_side = 1.0 if roll_r >= 0.0 else -1.0
    sides = [-near_side, near_side]
    rim_px = max(1, int(round(1.6 * scale)))

    # 1. Flowing twin emerald whiskers flaring gracefully outward from the snout
    for side in sides:
        wpts = []
        for k in range(16):
            t = k / 15.0
            wx = 34.0 - t * 118.0
            wy = 4.0 + math.sin(t * 2.2) * 14.0 + math.sin(t * 5.0 - 5.0 * theta + side * 0.8) * (12.0 * t)
            wz = side * (12.0 + t * 44.0 + math.cos(t * 4.0 - 5.0 * theta) * (10.0 * t))
            wpts.append([wx, wy, wz])
        wp = project_3d(np.array(wpts, np.float32), hx, hy, ang, roll_r, sc)
        layer.add_ribbon(wp, max(1, int(round(2.8 * scale))), (0.14 * depth_bright, 1.05 * depth_bright, 0.25 * depth_bright), (0.58 * depth_bright, 1.25 * depth_bright, 0.58 * depth_bright))

    # 2. Razor-sharp curved flame crown horns flaring wide laterally (regal in dorsal view too!)
    horn_arcs = [
        # Giant towering back crown horn
        ((-4, -9, 8), (-28, -42, 30), (-68, -66, 48), (-34, -22, 22), (-14, -12, 10)),
        # Towering crest flame blade
        ((4, -11, 5), (-8, -40, 20), (-36, -62, 36), (-14, -24, 14), (-6, -12, 6)),
        # Forward curving brow spike
        ((14, -10, 8), (12, -26, 17), (-2, -40, 26), (2, -20, 12), (4, -11, 8)),
        # Swept cheek flame plume
        ((-8, -2, 13), (-34, -14, 34), (-76, -18, 48), (-36, 4, 24), (-14, 5, 13)),
        # Curved throat/beard flame tendril
        ((-6, 7, 11), (-28, 22, 28), (-56, 28, 38), (-26, 14, 18), (-10, 5, 10)),
    ]
    for side in sides:
        sb = 0.80 if (side != near_side and dorsal_b < 0.55) else 1.0
        hg, hr = neon_palette(depth_bright * sb, 1.0)
        for idx, arc in enumerate(horn_arcs):
            sway = math.sin(3.0 * theta + idx * 0.7 + side * 0.45) * 0.048
            rot_arc = []
            for p in arc:
                rp = rot_pitch(np.array([[p[0], p[1], p[2] * side]], np.float32), sway)[0]
                rot_arc.append((float(rp[0]), float(rp[1]), float(rp[2])))
            add_sharp_arc_blade(layer, hx, hy, ang, roll_r, sc, rot_arc[0], rot_arc[1], rot_arc[2], rot_arc[3], rot_arc[4], hg, hr, rim_px)

    # 3. Fierce curved lower jaw & chin fang (closed at midline z=0 for dorsal turns!)
    for side in sides:
        lj_ctrl = [
            (-12, 3, 0), (6, 12, 11 * side), (24, 14, 12 * side), (39, 11, 7 * side),
            (47, 19, 0), (38, 6, 4 * side), (30, 10, 6 * side), (22, 4, 7 * side),
            (14, 9, 8 * side), (6, 3, 8 * side), (-4, 5, 4 * side),
        ]
        lj3 = rot_pitch(np.array(lj_ctrl, np.float32), jaw_open)
        layer.add_poly(project_3d(lj3, hx, hy, ang, roll_r, sc), glow_col, rim_col, rim_px)

    # 4. Toxic emerald plasma fire glowing inside the open jaws
    mp = project_3d(rot_pitch(np.array([[24, 6, 0]], np.float32), jaw_open * 0.45), hx, hy, ang, roll_r, sc)[0]
    fire_r = max(3, int((6.0 + 18.0 * jaw_open) * scale))
    fa = min(1.0, 0.44 + jaw_open * 2.2) * depth_bright
    layer.add_fire(int(mp[0]), int(mp[1]), fire_r, (0.25 * fa, 1.0 * fa, 0.25 * fa))

    # 5. Wider fierce upper skull, hooked nasal horn & jagged fangs (closed snout tip at z=0!)
    for side in sides:
        uh_ctrl = [
            (-18, -3, 0), (-12, -16, 16 * side), (8, -18, 22 * side), (24, -12, 16 * side),
            (42, -6, 8 * side), (56, -15, 0), (51, -1, 2 * side), (48, 9, 0),
            (39, 1, 8 * side), (34, 9, 8 * side), (27, 2, 10 * side), (20, 8, 12 * side),
            (12, 1, 14 * side), (2, 5, 14 * side), (-12, 6, 8 * side),
        ]
        layer.add_poly(project_3d(np.array(uh_ctrl, np.float32), hx, hy, ang, roll_r, sc), glow_col, rim_col, rim_px)

    # Luminous skull brow ridge accent (reads powerfully in dorsal banking turns!)
    brow_3d = sample_curve([(-12, -13, 0), (8, -17, 0), (28, -9, 0), (49, -8, 0)], samples_per_seg=4, closed=False)
    layer.add_accent(project_3d(brow_3d, hx, hy, ang, roll_r, sc), max(1, int(1.6 * scale)), rim_col)

    # 6. Fierce angled slit eyes
    eye_pulse = 0.90 + 0.30 * math.sin(4.0 * theta)
    eye_col = (min(1.0, 0.45 * depth_bright * eye_pulse), min(1.0, 1.20 * eye_pulse), min(1.0, 0.42 * depth_bright * eye_pulse))
    for side in sides:
        if side != near_side and dorsal_b < 0.35:
            continue
        eye_3d = np.array([
            [5, -10, 18.0 * side], [24, -7, 14.5 * side], [16, -1, 17.5 * side], [5, -5, 19.0 * side]
        ], np.float32)
        layer.add_eye(project_3d(eye_3d, hx, hy, ang, roll_r, sc), eye_col)

    snout = project_3d(np.array([[52, 2, 0]], np.float32), hx, hy, ang, roll_r, sc)[0]
    return float(snout[0]), float(snout[1])


def add_leg(
    layer: LayerDraw,
    sx: float,
    sy: float,
    ang: float,
    roll_r: float,
    scale: float,
    theta: float,
    side: float,
    phase_offset: float,
    leg_size: float,
    depth_bright: float,
) -> None:
    """Swept muscular dragon limb with razor elbow flame spur & 3 needle-sharp sickle talons."""
    glow_col, rim_col = neon_palette(depth_bright, 1.0)
    sc = scale * leg_size
    rim_px = max(1, int(round(1.5 * scale)))
    swing = math.sin(2.0 * theta + phase_offset) * 0.32
    knee_bend = 0.28 + 0.22 * math.cos(2.0 * theta + phase_offset)

    hip = np.array([10.0, 2.0, side * 6.0], np.float32)
    shoulder_back = np.array([-10.0, 8.0, side * 12.0], np.float32)
    elbow = np.array([
        -12.0 + math.cos(2.1 + swing) * 26.0,
        12.0 + math.sin(2.1 + swing) * 26.0,
        side * 24.0,
    ], np.float32)
    wrist = elbow + np.array([
        math.cos(0.95 + swing - knee_bend) * 32.0,
        math.sin(0.95 + swing - knee_bend) * 32.0,
        side * 12.0,
    ], np.float32)

    limb_ctrl = [
        tuple(hip + [6, -4, 0]),
        tuple(shoulder_back + [-4, -4, 0]),
        tuple(elbow + [-9, -6, 0]),
        tuple(wrist + [-5, -4, 0]),
        tuple(wrist + [6, 4, 0]),
        tuple(elbow + [10, 6, 0]),
        tuple(hip + [4, 8, 0]),
    ]
    add_curved_blade(layer, sx, sy, ang, roll_r, sc, limb_ctrl, glow_col, rim_col, rim_px)

    # Razor-sharp curved elbow flame spur
    add_sharp_arc_blade(
        layer, sx, sy, ang, roll_r, sc,
        tuple(elbow + [-2, -4, 0]),
        tuple(elbow + [-18, -14, side * 7]),
        tuple(elbow + [-38, -26, side * 12]),
        tuple(elbow + [-16, -2, side * 4]),
        tuple(elbow + [2, 6, 0]),
        glow_col, rim_col, rim_px,
    )

    # 3 needle-sharp curved raptor sickle talons
    for ca in (-0.48, 0.0, 0.48):
        base_a = 0.72 + swing - knee_bend + ca
        dx_c, dy_c = math.cos(base_a), math.sin(base_a)
        nx_c, ny_c = -dy_c, dx_c
        tip_a = base_a + 0.68
        tdx, tdy = math.cos(tip_a), math.sin(tip_a)
        mid_out = wrist + np.array([dx_c * 17.0 + nx_c * 4.2, dy_c * 17.0 + ny_c * 4.2, side * 8.0 * ca], np.float32)
        mid_in = wrist + np.array([dx_c * 14.0 - nx_c * 1.8, dy_c * 14.0 - ny_c * 1.8, side * 6.0 * ca], np.float32)
        tip = wrist + np.array([dx_c * 17.0 + tdx * 24.0, dy_c * 17.0 + tdy * 24.0, side * 12.0 * ca], np.float32)
        add_sharp_arc_blade(
            layer, sx, sy, ang, roll_r, sc,
            tuple(wrist + [-nx_c * 3.5, -ny_c * 3.5, 0]),
            tuple(mid_out),
            tuple(tip),
            tuple(mid_in),
            tuple(wrist + [nx_c * 3.5, ny_c * 3.5, 0]),
            glow_col, rim_col, rim_px,
        )


def add_dorsal_flame(
    layer: LayerDraw,
    px: float,
    py: float,
    ang: float,
    roll_r: float,
    rad: float,
    frac: float,
    scale: float,
    depth_bright: float,
) -> None:
    """Razor-sharp swept flame crest blade flowing gracefully from the spine."""
    glow_col, rim_col = neon_palette(depth_bright, 1.0)
    mane_boost = 1.40 * math.exp(-((frac - 0.14) / 0.16) ** 2)
    length = (22.0 + 30.0 * math.sin(frac * math.pi) * 0.7 + 24.0 * mane_boost) * (1.0 - 0.25 * frac)
    base_y = -rad * 0.52
    add_sharp_arc_blade(
        layer, px, py, ang, roll_r, scale,
        (14.0, base_y + 4.0, 0.0),
        (-length * 0.35, base_y - length * 0.58, 0.0),
        (-length * 1.38, base_y - length * 0.62, 0.0),
        (-length * 0.62, base_y - length * 0.12, 0.0),
        (-12.0, base_y + 5.0, 0.0),
        glow_col, rim_col, max(1, int(round(1.5 * scale))),
    )


def add_ventral_barb(
    layer: LayerDraw,
    px: float,
    py: float,
    ang: float,
    roll_r: float,
    rad: float,
    frac: float,
    scale: float,
    depth_bright: float,
) -> None:
    glow_col, rim_col = neon_palette(depth_bright * 0.94, 0.96)
    length = (15.0 + 16.0 * math.sin(frac * math.pi)) * (1.0 - 0.20 * frac)
    base_y = rad * 0.52
    add_sharp_arc_blade(
        layer, px, py, ang, roll_r, scale,
        (10.0, base_y - 3.0, 0.0),
        (-length * 0.42, base_y + length * 0.52, 0.0),
        (-length * 1.32, base_y + length * 0.36, 0.0),
        (-length * 0.50, base_y + length * 0.08, 0.0),
        (-8.0, base_y - 4.0, 0.0),
        glow_col, rim_col, max(1, int(round(1.4 * scale))),
    )


def build_body_ribbon_poly(
    xs: np.ndarray,
    ys: np.ndarray,
    angs: np.ndarray,
    scales: np.ndarray,
    start_i: int,
    end_i: int,
) -> np.ndarray:
    """Builds a single continuous smooth polygon around a spine run [start_i .. end_i]."""
    top_edge = []
    bot_edge = []
    for i in range(start_i, end_i + 1):
        frac = i / float(NUM_SEGMENTS - 1)
        r = body_radius(frac) * float(scales[i])
        nx, ny = -math.sin(float(angs[i])), math.cos(float(angs[i]))
        top_edge.append([float(xs[i]) + nx * r, float(ys[i]) + ny * r])
        bot_edge.append([float(xs[i]) - nx * r, float(ys[i]) - ny * r])
    return np.array(top_edge + bot_edge[::-1], dtype=np.int32)


def split_depth_runs(zs: np.ndarray) -> list[tuple[int, int, float]]:
    """Splits spine into contiguous near/far runs separated cleanly where z crosses 0."""
    # Find zero-crossings of z so a foreground coil ALWAYS renders cleanly over a background coil!
    splits = [0]
    for i in range(1, NUM_SEGMENTS - 1):
        if (zs[i - 1] <= 0.0 < zs[i]) or (zs[i - 1] >= 0.0 > zs[i]):
            splits.append(i)
    splits.append(NUM_SEGMENTS - 1)

    runs = []
    for s_idx in range(len(splits) - 1):
        a = max(0, splits[s_idx] - 1)       # 1-vertex overlap keeps curve join watertight
        b = min(NUM_SEGMENTS - 1, splits[s_idx + 1] + 1)
        if b - a >= 2:
            avg_z = float(np.mean(zs[splits[s_idx]:splits[s_idx + 1] + 1]))
            runs.append((a, b, avg_z))
    runs.sort(key=lambda item: item[2])
    return runs


class PeriodicEmbers:
    def __init__(self, count: int = 68, seed: int = 42):
        rng = np.random.default_rng(seed)
        self.count = count
        self.x0 = rng.uniform(0.0, 1.0, count)
        self.y0 = rng.uniform(0.0, 1.0, count)
        self.vx = rng.choice([-1, 0, 1, 2], size=count, p=[0.20, 0.25, 0.38, 0.17])
        self.vy = rng.choice([1, 2, 3], size=count, p=[0.48, 0.36, 0.16])
        self.sway = rng.uniform(8.0, 36.0, count)
        self.sway_k = rng.choice([1, 2, 3], size=count)
        self.phase = rng.uniform(0.0, 2.0 * math.pi, count)
        self.pulse_k = rng.choice([1, 2, 3, 4], size=count)
        self.r = rng.uniform(1.1, 3.2, count)
        self.br = rng.uniform(0.28, 0.90, count)
        self.lime = rng.uniform(0.0, 1.0, count) > 0.65

    def draw(self, canvas: np.ndarray, theta: float) -> None:
        hw, hh = WIDTH // 2, HEIGHT // 2
        layer = np.zeros((HEIGHT, WIDTH, 3), dtype=np.float32)
        u_t = theta / (2.0 * math.pi)
        for i in range(self.count):
            px = ((self.x0[i] + self.vx[i] * u_t) % 1.0) * WIDTH + self.sway[i] * math.sin(self.sway_k[i] * theta + self.phase[i])
            px %= WIDTH
            py = ((self.y0[i] - self.vy[i] * u_t) % 1.0) * HEIGHT
            pulse = 0.22 + 0.78 * (0.5 + 0.5 * math.sin(self.pulse_k[i] * theta + self.phase[i] * 1.4))
            a = self.br[i] * pulse
            col = (0.30 * a, 1.0 * a, 0.32 * a) if self.lime[i] else (0.04 * a, 1.0 * a, 0.14 * a)
            cv2.circle(layer, (int(px), int(py)), max(1, int(round(self.r[i]))), col, -1, lineType=cv2.LINE_AA)
        small = cv2.resize(layer, (hw, hh), interpolation=cv2.INTER_AREA)
        bloom_s = cv2.GaussianBlur(small, (0, 0), sigmaX=2.6, sigmaY=2.6)
        canvas += layer * 0.85 + cv2.resize(bloom_s, (WIDTH, HEIGHT), interpolation=cv2.INTER_LINEAR) * 1.15


def build_mist_coords() -> tuple[np.ndarray, np.ndarray]:
    mw, mh = WIDTH // 4, HEIGHT // 4
    yy, xx = np.mgrid[0:mh, 0:mw].astype(np.float32)
    return xx / mw * (2.0 * math.pi), yy / mh * (2.0 * math.pi)


def render_mist(ux: np.ndarray, uy: np.ndarray, theta: float) -> np.ndarray:
    f1 = np.sin(ux + theta + 0.6 * np.cos(uy - theta))
    f2 = np.cos(2.0 * ux - 2.0 * theta + 0.7 * np.sin(uy + theta))
    f3 = np.sin(2.0 * uy + theta + 0.5 * np.sin(ux - 2.0 * theta))
    mist = np.clip((f1 * 0.45 + f2 * 0.30 + f3 * 0.25) * 0.5 + 0.5, 0.0, 1.0) ** 3.0
    small = np.zeros((ux.shape[0], ux.shape[1], 3), dtype=np.float32)
    small[:, :, 0] = 0.001 + mist * 0.012
    small[:, :, 1] = 0.003 + mist * 0.062
    small[:, :, 2] = 0.001 + mist * 0.007
    return cv2.resize(small, (WIDTH, HEIGHT), interpolation=cv2.INTER_CUBIC)


def build_vignette() -> np.ndarray:
    yy, xx = np.mgrid[0:HEIGHT, 0:WIDTH].astype(np.float32)
    nx = (xx / WIDTH - 0.5) * 2.0
    ny = (yy / HEIGHT - 0.5) * 2.0
    rad = np.sqrt((nx * 0.78) ** 2 + (ny * 1.05) ** 2)
    return np.clip(1.0 - 0.55 * (rad ** 2.1), 0.22, 1.0)[:, :, None].astype(np.float32)


def make_renderer():
    cum_len, total_len = build_arc_length_lut()
    mist_ux, mist_uy = build_mist_coords()
    vignette = build_vignette()
    embers = PeriodicEmbers(count=68, seed=42)
    hw, hh = WIDTH // 2, HEIGHT // 2

    def render_frame(theta: float) -> np.ndarray:
        canvas = render_mist(mist_ux, mist_uy, theta)
        glow_buf = np.zeros((HEIGHT, WIDTH, 3), dtype=np.float32)
        body_buf = np.zeros((HEIGHT, WIDTH, 3), dtype=np.float32)
        alpha_buf = np.zeros((HEIGHT, WIDTH), dtype=np.float32)

        xs, ys, zs, angs, rolls, scales = eval_spine_at_theta(theta, cum_len, total_len, body_len_px=610.0)
        # Single unified silhouette pass: body_len=610 on the ~1800px figure-8 never self-intersects,
        # so merging everything in 1 LayerDraw completely eliminates the waist cross-seam!
        start_i, end_i = 0, NUM_SEGMENTS - 1
        avg_z = float(np.mean(zs))
        layer = LayerDraw()
        depth_bright = float(np.clip(0.84 + avg_z * 0.85, 0.62, 1.16))
        pulse = 0.92 + 0.20 * (0.5 + 0.5 * math.sin(4.0 * theta))
        glow_col, rim_col = neon_palette(depth_bright, pulse)

        # 1) Far legs behind body
        for leg_idx, phase, lsize in ((18, 0.0, 1.12), (50, math.pi * 0.85, 0.96)):
            rr = float(rolls[leg_idx])
            far_side = -1.0 if rr >= 0.0 else 1.0
            add_leg(layer, float(xs[leg_idx]), float(ys[leg_idx]), float(angs[leg_idx]), rr, float(scales[leg_idx]), theta, far_side, phase, lsize, depth_bright * 0.78)

        # 2) Razor-sharp swept dorsal flame crests & ventral barbs along entire spine
        for i in range(start_i, end_i + 1):
            frac = i / float(NUM_SEGMENTS - 1)
            rad = body_radius(frac) * float(scales[i])
            if i % 6 == 4 and 4 <= i <= NUM_SEGMENTS - 8:
                add_dorsal_flame(layer, float(xs[i]), float(ys[i]), float(angs[i]), float(rolls[i]), rad, frac, float(scales[i]), depth_bright)
            if i % 9 == 5 and 8 <= i <= NUM_SEGMENTS - 18:
                add_ventral_barb(layer, float(xs[i]), float(ys[i]), float(angs[i]), float(rolls[i]), rad, frac, float(scales[i]), depth_bright)

        # 3) Single unbroken smooth body ribbon polygon (ZERO seams!)
        ribbon_poly = build_body_ribbon_poly(xs, ys, angs, scales, start_i, end_i)
        layer.add_poly(ribbon_poly, glow_col, rim_col, rim_px=2)

        # 4) Near legs merging seamlessly out of the torso!
        for leg_idx, phase, lsize in ((18, 0.0, 1.12), (50, math.pi * 0.85, 0.96)):
            rr = float(rolls[leg_idx])
            near_side = 1.0 if rr >= 0.0 else -1.0
            add_leg(layer, float(xs[leg_idx]), float(ys[leg_idx]), float(angs[leg_idx]), rr, float(scales[leg_idx]), theta, near_side, phase, lsize, depth_bright * 1.06)

        # 5) Razor-sharp curving flame-whip tail blades (no blunt ovals!)
        ti = NUM_SEGMENTS - 1
        tx, ty, tang, trr, tsc = float(xs[ti]), float(ys[ti]), float(angs[ti]), float(rolls[ti]), float(scales[ti]) * 1.40
        tail_arcs = [
            ((6, -2, 0), (-30, -24, 8), (-82, -32, 16), (-32, -5, 4), (2, 2, 0)),
            ((6, 0, 0), (-42, -10, 0), (-98, 4, 0), (-44, 10, 0), (2, 2, 0)),
            ((6, 2, 0), (-28, 22, -8), (-76, 32, -15), (-28, 6, -4), (2, 0, 0)),
            ((4, -1, 0), (-30, -4, 22), (-74, -2, 34), (-30, 3, 12), (2, 1, 0)),
            ((4, 1, 0), (-30, 4, -22), (-74, 2, -34), (-30, -3, -12), (2, -1, 0)),
        ]
        for ba, co, tp, ci, bb in tail_arcs:
            add_sharp_arc_blade(layer, tx, ty, tang, trr, tsc, ba, co, tp, ci, bb, glow_col, rim_col, rim_px=1, steps=6)

        # 6) Smooth continuous glowing inner tribal energy stripes flowing head-to-tail!
        for off_r, thick_m, alpha_m in ((-0.26, 2.2, 0.94), (0.30, 1.3, 0.65)):
            pts = []
            for i in range(start_i, end_i - 3):
                frac = i / float(NUM_SEGMENTS - 1)
                rr_i = float(rolls[i])
                r = body_radius(frac) * float(scales[i]) * off_r * (1.0 - 0.15 * frac) * (rr_i if abs(rr_i) > 0.2 else 0.2)
                nx, ny = -math.sin(float(angs[i])), math.cos(float(angs[i]))
                pts.append([int(round(float(xs[i]) + nx * r)), int(round(float(ys[i]) + ny * r))])
            if len(pts) >= 2:
                ribbon_c = (0.14 * depth_bright * alpha_m, 1.05 * depth_bright * alpha_m, 0.24 * depth_bright * alpha_m)
                layer.add_accent(np.array(pts, dtype=np.int32), max(1, int(round(thick_m * float(scales[0])))), ribbon_c)

        # 7) Sweeping ferocious head merging onto neck
        mx, my = add_head(layer, float(xs[0]), float(ys[0]), float(angs[0]), float(rolls[0]), float(scales[0]), theta, depth_bright)
        u_cycle = (theta / (2.0 * math.pi)) * 4.0
        for k in range(5):
            bt = (k / 5.0 + u_cycle) % 1.0
            env = math.sin(bt * math.pi)
            bx = mx - math.cos(float(angs[0])) * bt * 46.0 + math.sin(theta * 4.0 + k * 1.3) * 7.0
            by = my - math.sin(float(angs[0])) * bt * 46.0 - bt * 10.0
            br = max(2, int((4.0 + bt * 14.0) * float(scales[0])))
            ba = env * (1.0 - bt * 0.55) * 0.50 * depth_bright
            layer.add_fire(int(bx), int(by), br, (0.20 * ba, 1.0 * ba, 0.24 * ba))

        layer.flush(glow_buf, body_buf, alpha_buf)

        # Lush toxic-emerald multi-scale neon bloom (half-res wide halo = ~3-4x faster)
        glow_small = cv2.resize(glow_buf, (hw, hh), interpolation=cv2.INTER_AREA)
        halo_wide = cv2.resize(cv2.GaussianBlur(glow_small, (0, 0), sigmaX=12.5, sigmaY=12.5), (WIDTH, HEIGHT), interpolation=cv2.INTER_LINEAR)
        halo_tight = cv2.GaussianBlur(glow_buf, (0, 0), sigmaX=5.2, sigmaY=5.2)

        canvas += halo_wide * 1.05 + halo_tight * 0.90

        a = np.clip(alpha_buf, 0.0, 1.0)[:, :, None]
        canvas = canvas * (1.0 - a) + body_buf * a

        embers.draw(canvas, theta)
        canvas = np.clip(canvas * vignette, 0.0, 1.0)
        return (canvas * 255.0 + 0.5).astype(np.uint8)

    return render_frame, cum_len, total_len


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--preview-only", action="store_true")
    args = parser.parse_args()

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    render_frame, cum_len, total_len = make_renderer()

    f0 = render_frame(0.0)
    f_end = render_frame(2.0 * math.pi)
    exact_mae = float(np.mean(np.abs(f0.astype(np.float32) - f_end.astype(np.float32))))
    f1 = render_frame(2.0 * math.pi / TOTAL_FRAMES)
    flast = render_frame(2.0 * math.pi * (TOTAL_FRAMES - 1) / TOTAL_FRAMES)
    step_mae = float(np.mean(np.abs(f0.astype(np.float32) - f1.astype(np.float32))))
    seam_mae = float(np.mean(np.abs(f0.astype(np.float32) - flast.astype(np.float32))))
    print(f"Loop exactness MAE(0, 2pi) = {exact_mae:.6f} | step(0->1) = {step_mae:.3f} | seam(last->0) = {seam_mae:.3f}")

    preview_thetas = [2.0 * math.pi * k / 6.0 for k in range(6)]
    previews = [render_frame(t) for t in preview_thetas]
    cv2.imwrite(str(PREVIEW_OUT), np.vstack([
        np.hstack([previews[0], previews[1]]),
        np.hstack([previews[2], previews[3]]),
        np.hstack([previews[4], previews[5]]),
    ]))
    print(f"Saved preview grid: {PREVIEW_OUT}")

    if args.preview_only:
        turn_candidates = []
        for idx in range(0, TOTAL_FRAMES, 2):
            th = 2.0 * math.pi * idx / TOTAL_FRAMES
            _, _, _, _, rolls, _ = eval_spine_at_theta(th, cum_len, total_len, 610.0)
            turn_candidates.append((abs(float(rolls[0])), idx))
        turn_candidates.sort(key=lambda item: item[0])
        best_idx = turn_candidates[0][1]
        tframes = []
        for off in (-18, -6, 0, 12):
            ti = (best_idx + off) % TOTAL_FRAMES
            th = 2.0 * math.pi * ti / TOTAL_FRAMES
            fr = render_frame(th)
            _, _, _, _, rolls, _ = eval_spine_at_theta(th, cum_len, total_len, 610.0)
            cv2.putText(fr, f"f={ti} roll={float(rolls[0]):+.2f}", (24, 42), cv2.FONT_HERSHEY_SIMPLEX, 1.0, (120, 255, 130), 2, cv2.LINE_AA)
            tframes.append(fr)
        cv2.imwrite(str(TURNS_OUT), np.vstack([np.hstack([tframes[0], tframes[1]]), np.hstack([tframes[2], tframes[3]])]))
        print(f"Saved turn check: {TURNS_OUT} (center frame {best_idx})")
        return

    ffmpeg_cmd = [
        "ffmpeg", "-y",
        "-f", "rawvideo", "-vcodec", "rawvideo", "-pix_fmt", "bgr24",
        "-s", f"{WIDTH}x{HEIGHT}", "-r", str(FPS), "-i", "-",
        "-an", "-c:v", "libx264", "-preset", "medium", "-crf", "18",
        "-pix_fmt", "yuv420p", "-movflags", "+faststart",
        str(MP4_OUT),
    ]
    proc = subprocess.Popen(ffmpeg_cmd, stdin=subprocess.PIPE, stderr=subprocess.PIPE)
    assert proc.stdin is not None

    for i in range(TOTAL_FRAMES):
        theta = 2.0 * math.pi * i / TOTAL_FRAMES
        proc.stdin.write(render_frame(theta).tobytes())
        if (i + 1) % 60 == 0:
            print(f"Rendered {i + 1}/{TOTAL_FRAMES} frames...")

    proc.stdin.close()
    err = proc.stderr.read().decode("utf-8", errors="ignore") if proc.stderr else ""
    if proc.wait() != 0:
        raise RuntimeError(f"FFmpeg MP4 failed:\n{err}")

    subprocess.run(
        [
            "ffmpeg", "-y", "-i", str(MP4_OUT),
            "-vf", f"fps={WEBP_FPS},scale={WEBP_W}:{WEBP_H}:flags=lanczos",
            "-c:v", "libwebp", "-lossless", "0", "-q:v", "76",
            "-preset", "picture", "-loop", "0", "-an",
            str(WEBP_OUT),
        ],
        check=True,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.PIPE,
    )

    with Image.open(WEBP_OUT) as im:
        print(f"Animated WebP: frames={getattr(im, 'n_frames', 1)}, size={im.size}, loop={im.info.get('loop')}")
    print(f"Saved MP4 : {MP4_OUT} ({MP4_OUT.stat().st_size / (1024 * 1024):.2f} MB)")
    print(f"Saved WebP: {WEBP_OUT} ({WEBP_OUT.stat().st_size / (1024 * 1024):.2f} MB)")


if __name__ == "__main__":
    main()
