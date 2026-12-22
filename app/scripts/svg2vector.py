#!/usr/bin/env python3
"""Converts the decorative SVGs in docs/design/nature/ into Android
drawables (VectorDrawable, plus AnimatedVectorDrawable when the SVG
uses the animation classes defined below).

Run from the repository root:

    python app/scripts/svg2vector.py

Outputs land in app/app/src/main/res/drawable/. Re-run after editing an
SVG; output is deterministic. ``currentColor`` and the hardcoded
``#DFE9FF`` are rewritten to white so Compose can tint the whole layer
with ``ColorFilter.tint(trinoColors.mist)``.

Supported SVG subset (everything the nature/*.svg files use):
  <g>, <path>, <ellipse>, <use>, <defs>, <radialGradient>,
  transform lists of translate/rotate/scale/matrix, presentation
  attributes inherited down the tree, ``stroke-dasharray`` (sampled
  into real dash segments, since VectorDrawable has no dash support)
  and the CSS animation classes mapped in ANIMATIONS.
"""

import itertools
import math
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
SVG_DIR = REPO_ROOT / "docs" / "design" / "nature"
OUT_DIR = REPO_ROOT / "app" / "app" / "src" / "main" / "res" / "drawable"

TINT = "#FFFFFF"
REPLACE_COLORS = {"currentColor", "#DFE9FF", "#dfe9ff"}

# output file names per source SVG; "anim" adds an AnimatedVectorDrawable
JOBS = {
    "vine.svg": {"vector": "nature_vine", "anim": "nature_vine_anim"},
    "tree.svg": {"vector": "nature_tree", "anim": "nature_tree_anim"},
    "birds.svg": {"vector": "nature_birds"},
    "bird.svg": {"vector": "ic_nature_bird_perched"},
}

# CSS class -> pivot rule + rotation keyframes approximated as a
# ping-pong (repeatMode=reverse) on the group's `rotation` property.
# Durations differ per class so phases drift like the CSS delays did.
ANIMATIONS = {
    "vine-left": {"pivot": "top-center", "to": 1.4, "ms": 7500},
    "vine-right": {"pivot": "top-center", "to": -1.4, "ms": 8200},
    "flutter-a": {"pivot": "top-left", "to": 8.0, "ms": 4200},
    "flutter-b": {"pivot": "top-left", "to": -8.0, "ms": 5100},
    "bell-anim": {"pivot": "top-left", "to": 6.0, "ms": 4600},
    "sway-slow": {"pivot": "bottom-right", "to": -1.6, "ms": 7000},
    "sway-mid": {"pivot": "bottom-center", "to": 1.8, "ms": 5500},
    "sway-fast": {"pivot": "bottom-right", "to": -2.4, "ms": 4600},
    "falling-leaf-1": {"pivot": "center", "to": -20.0, "ms": 9000},
    "falling-leaf-2": {"pivot": "center", "to": 20.0, "ms": 11000},
}

PRESENTATION_ATTRS = [
    "fill",
    "fill-opacity",
    "fill-rule",
    "stroke",
    "stroke-width",
    "stroke-linecap",
    "stroke-linejoin",
    "stroke-opacity",
    "stroke-dasharray",
    "opacity",
]

SVG_NS = "{http://www.w3.org/2000/svg}"


# ---------------------------------------------------------------------------
# transforms: 3x3 affine matrices as (a, b, c, d, e, f)
# ---------------------------------------------------------------------------


def mat_mul(m1, m2):
    a1, b1, c1, d1, e1, f1 = m1
    a2, b2, c2, d2, e2, f2 = m2
    return (
        a1 * a2 + c1 * b2,
        b1 * a2 + d1 * b2,
        a1 * c2 + c1 * d2,
        b1 * c2 + d1 * d2,
        a1 * e2 + c1 * f2 + e1,
        b1 * e2 + d1 * f2 + f1,
    )


def mat_translate(x, y):
    return (1.0, 0.0, 0.0, 1.0, x, y)


def mat_rotate(deg):
    r = math.radians(deg)
    c, s = math.cos(r), math.sin(r)
    return (c, s, -s, c, 0.0, 0.0)


def mat_scale(sx, sy):
    return (sx, 0.0, 0.0, sy, 0.0, 0.0)


def mat_identity():
    return (1.0, 0.0, 0.0, 1.0, 0.0, 0.0)


TRANSFORM_RE = re.compile(r"(matrix|translate|rotate|scale|skewX|skewY)\(([^)]*)\)")


def parse_transform(value):
    """SVG transform list -> affine matrix."""
    m = mat_identity()
    for name, args in TRANSFORM_RE.findall(value or ""):
        nums = [float(x) for x in re.split(r"[\s,]+", args.strip()) if x]
        if name == "translate":
            t = mat_translate(nums[0], nums[1] if len(nums) > 1 else 0.0)
        elif name == "rotate":
            if len(nums) == 1:
                t = mat_rotate(nums[0])
            else:
                cx, cy = nums[1], nums[2]
                t = mat_mul(
                    mat_mul(mat_translate(cx, cy), mat_rotate(nums[0])),
                    mat_translate(-cx, -cy),
                )
        elif name == "scale":
            sy = nums[1] if len(nums) > 1 else nums[0]
            t = mat_scale(nums[0], sy)
        elif name == "matrix":
            t = tuple(nums)
        else:  # skewX / skewY — unused by the nature SVGs
            raise ValueError(f"unsupported transform: {name}")
        m = mat_mul(m, t)
    return m


def mat_decompose(m):
    """Affine -> (tx, ty, rotation_deg, scaleX, scaleY).

    Exact for translate/rotate/scale compositions (no shear), which is
    all the nature SVGs use.
    """
    a, b, c, d, e, f = m
    sx = math.hypot(a, b)
    sy = math.hypot(c, d)
    det = a * d - b * c
    if det < 0:
        sy = -sy
    rot = math.degrees(math.atan2(b, a)) if sx > 1e-9 else 0.0
    return e, f, rot, sx, sy


# ---------------------------------------------------------------------------
# path handling: tokenizer + flattener (for bboxes and dash sampling)
# ---------------------------------------------------------------------------

PATH_TOKEN_RE = re.compile(r"([MmLlHhVvCcSsQqTtAaZz])|(-?\d*\.?\d+(?:[eE][-+]?\d+)?)")


def path_tokens(d):
    return PATH_TOKEN_RE.findall(d)


def _is_cmd(tok):
    return tok[0] != ""


def flatten_path(d, samples_per_curve=16):
    """Returns list of subpaths; each subpath is a list of (x, y) points
    with curves sampled. Supports M L H V C S Q T Z (abs + rel)."""
    tokens = path_tokens(d)
    i = 0
    cmd = None
    cur = (0.0, 0.0)
    start = (0.0, 0.0)
    subpaths = []
    pts = []

    def num():
        nonlocal i
        while i < len(tokens) and _is_cmd(tokens[i]):
            i += 1
        if i >= len(tokens):
            raise ValueError("path ended mid-command")
        tok = tokens[i]
        i += 1
        return float(tok[1])

    def has_more():
        return i < len(tokens) and not _is_cmd(tokens[i])

    while i < len(tokens):
        if _is_cmd(tokens[i]):
            cmd = tokens[i][0]
            i += 1
        rel = cmd.islower()
        upper = cmd.upper()
        if upper == "Z":
            if pts:
                pts.append(start)
            if pts:
                subpaths.append(pts)
            pts = []
            cur = start
            continue
        if upper == "M":
            x, y = num(), num()
            if rel:
                x += cur[0]
                y += cur[1]
            cur = (x, y)
            start = cur
            if pts:
                subpaths.append(pts)
            pts = [cur]
            cmd = "l" if rel else "L"  # subsequent pairs are linetos
            continue
        if upper == "L":
            x, y = num(), num()
            if rel:
                x += cur[0]
                y += cur[1]
            cur = (x, y)
            pts.append(cur)
            continue
        if upper == "H":
            x = num()
            if not rel:
                cur = (x, cur[1])
            else:
                cur = (cur[0] + x, cur[1])
            pts.append(cur)
            continue
        if upper == "V":
            y = num()
            if not rel:
                cur = (cur[0], y)
            else:
                cur = (cur[0], cur[1] + y)
            pts.append(cur)
            continue
        if upper == "C":
            c1 = (num(), num())
            c2 = (num(), num())
            p = (num(), num())
            if rel:
                c1 = (c1[0] + cur[0], c1[1] + cur[1])
                c2 = (c2[0] + cur[0], c2[1] + cur[1])
                p = (p[0] + cur[0], p[1] + cur[1])
            for k in range(1, samples_per_curve + 1):
                t = k / samples_per_curve
                mt = 1 - t
                x = (
                    mt**3 * cur[0]
                    + 3 * mt * mt * t * c1[0]
                    + 3 * mt * t * t * c2[0]
                    + t**3 * p[0]
                )
                y = (
                    mt**3 * cur[1]
                    + 3 * mt * mt * t * c1[1]
                    + 3 * mt * t * t * c2[1]
                    + t**3 * p[1]
                )
                pts.append((x, y))
            cur = p
            continue
        if upper == "S":
            # reflect previous control point; approximate with cur
            c2 = (num(), num())
            p = (num(), num())
            if rel:
                c2 = (c2[0] + cur[0], c2[1] + cur[1])
                p = (p[0] + cur[0], p[1] + cur[1])
            c1 = cur
            for k in range(1, samples_per_curve + 1):
                t = k / samples_per_curve
                mt = 1 - t
                x = (
                    mt**3 * cur[0]
                    + 3 * mt * mt * t * c1[0]
                    + 3 * mt * t * t * c2[0]
                    + t**3 * p[0]
                )
                y = (
                    mt**3 * cur[1]
                    + 3 * mt * mt * t * c1[1]
                    + 3 * mt * t * t * c2[1]
                    + t**3 * p[1]
                )
                pts.append((x, y))
            cur = p
            continue
        if upper == "Q":
            c = (num(), num())
            p = (num(), num())
            if rel:
                c = (c[0] + cur[0], c[1] + cur[1])
                p = (p[0] + cur[0], p[1] + cur[1])
            for k in range(1, samples_per_curve + 1):
                t = k / samples_per_curve
                mt = 1 - t
                x = mt * mt * cur[0] + 2 * mt * t * c[0] + t * t * p[0]
                y = mt * mt * cur[1] + 2 * mt * t * c[1] + t * t * p[1]
                pts.append((x, y))
            cur = p
            continue
        if upper == "T":
            p = (num(), num())
            if rel:
                p = (p[0] + cur[0], p[1] + cur[1])
            pts.append(p)
            cur = p
            continue
        if upper == "A":
            # endpoint arc -> sample as straight segments (unused here)
            _rx, _ry, _rot, _laf, _swf = num(), num(), num(), num(), num()
            x, y = num(), num()
            if rel:
                x += cur[0]
                y += cur[1]
            pts.append((x, y))
            cur = (x, y)
            continue
        raise ValueError(f"unsupported path command: {cmd}")
    if pts:
        subpaths.append(pts)
    return subpaths


def path_bbox(d):
    xs, ys = [], []
    for sub in flatten_path(d):
        for x, y in sub:
            xs.append(x)
            ys.append(y)
    if not xs:
        return None
    return min(xs), min(ys), max(xs), max(ys)


def fmt(v):
    s = f"{v:.3f}".rstrip("0").rstrip(".")
    return s if s not in ("", "-0") else "0"


def dash_path(d, dasharray):
    """Rewrites a stroked path honoring stroke-dasharray as explicit
    dash segments (VectorDrawable cannot dash)."""
    parts = [float(x) for x in re.split(r"[\s,]+", dasharray.strip()) if x]
    if not parts:
        return d
    pattern = parts if len(parts) % 2 == 0 else parts * 2
    out = []
    for sub in flatten_path(d):
        # walk the polyline emitting dash-on pieces
        seg_i = 0
        pos = 0.0  # distance along pattern
        dash_on = True
        piece_start = None
        for a, b in itertools.pairwise(sub):
            seg_len = math.hypot(b[0] - a[0], b[1] - a[1])
            if seg_len == 0:
                continue
            t = 0.0
            while t < seg_len:
                step = pattern[seg_i] - pos
                take = min(step, seg_len - t)
                p0 = (
                    a[0] + (b[0] - a[0]) * t / seg_len,
                    a[1] + (b[1] - a[1]) * t / seg_len,
                )
                p1 = (
                    a[0] + (b[0] - a[0]) * (t + take) / seg_len,
                    a[1] + (b[1] - a[1]) * (t + take) / seg_len,
                )
                if dash_on:
                    if piece_start is None:
                        piece_start = p0
                        out.append(f"M{fmt(p0[0])} {fmt(p0[1])}")
                    out.append(f"L{fmt(p1[0])} {fmt(p1[1])}")
                pos += take
                t += take
                if pos >= pattern[seg_i] - 1e-9:
                    pos = 0.0
                    seg_i = (seg_i + 1) % len(pattern)
                    dash_on = not dash_on
                    if not dash_on:
                        piece_start = None
        # each emitted piece already starts with its own M
    return " ".join(out)


# ---------------------------------------------------------------------------
# style resolution
# ---------------------------------------------------------------------------


def localname(tag):
    return tag.rsplit("}", 1)[-1]


def elem_attrs(elem):
    return {k.rsplit("}", 1)[-1]: v for k, v in elem.attrib.items()}


def resolve_color(value, opacity_product):
    if value is None or value == "none":
        return None
    if value.startswith("url("):
        return ("gradient", value)
    color = TINT if value in REPLACE_COLORS else value
    # bake accumulated group/path opacity into an #AARRGGBB color
    alpha = round(255 * opacity_product)
    if color.startswith("#") and len(color) == 7:
        return f"#{alpha:02X}{color[1:]}"
    return color


def child_context(parent, elem):
    ctx = dict(parent)
    attrs = elem_attrs(elem)
    for key in PRESENTATION_ATTRS:
        if key in attrs:
            ctx[key] = attrs[key]
    return ctx


def opacity_product(ctx):
    """Group/element ``opacity`` only; channel opacities
    (fill-opacity/stroke-opacity) are applied per attribute."""
    total = 1.0
    v = ctx.get("opacity")
    if v:
        try:
            total *= float(v)
        except ValueError:
            pass
    return min(total, 1.0)


# ---------------------------------------------------------------------------
# emitter
# ---------------------------------------------------------------------------


class Emitter:
    def __init__(self, defs, anim_specs):
        self.defs = defs
        self.anim_specs = anim_specs
        self.groups = []  # (name, pivot_x, pivot_y, spec) for AVD
        self.counters = {}

    def group_name(self, css_class):
        slug = css_class.replace("-", "_")
        n = self.counters.get(slug, 0)
        self.counters[slug] = n + 1
        return f"{slug}_{n}"

    def subtree_d(self, elem):
        """All path data under elem, resolving <use> refs (ignoring
        transforms — only used for pivot approximation)."""
        out = []
        self._collect_d(elem, out)
        return out

    def _collect_d(self, elem, out):
        tag = localname(elem.tag)
        attrs = elem_attrs(elem)
        if tag == "path" and "d" in attrs:
            out.append(attrs["d"])
        elif tag == "ellipse":
            out.append(ellipse_to_path(attrs))
        elif tag == "use":
            ref = self.defs.get(attrs.get("href", "").lstrip("#"))
            if ref is not None:
                self._collect_d(ref, out)
        for child in elem:
            self._collect_d(child, out)

    def subtree_bbox(self, elem):
        box = None
        for d in self.subtree_d(elem):
            b = path_bbox(d)
            if b is None:
                continue
            box = (
                b
                if box is None
                else (
                    min(box[0], b[0]),
                    min(box[1], b[1]),
                    max(box[2], b[2]),
                    max(box[3], b[3]),
                )
            )
        return box

    def pivot_for(self, spec, bbox):
        kind = spec["pivot"]
        if bbox is None:
            return 0.0, 0.0
        x0, y0, x1, y1 = bbox
        if kind == "top-center":
            return (x0 + x1) / 2, y0
        if kind == "top-left":
            return x0, y0
        if kind == "bottom-right":
            return x1, y1
        if kind == "bottom-center":
            return (x0 + x1) / 2, y1
        if kind == "center":
            return (x0 + x1) / 2, (y0 + y1) / 2
        raise ValueError(f"unknown pivot {kind}")

    def emit(self, elem, ctx, out):
        tag = localname(elem.tag)
        if tag in ("defs", "style", "title", "desc"):
            return
        attrs = elem_attrs(elem)
        new_ctx = child_context(ctx, elem)
        if tag == "g":
            self.emit_group(elem, attrs, new_ctx, out)
        elif tag == "path":
            self.emit_path(attrs, new_ctx, out, dashable=True)
        elif tag == "ellipse":
            self.emit_ellipse(attrs, new_ctx, out)
        elif tag == "use":
            self.emit_use(elem, attrs, new_ctx, out)
        else:
            for child in elem:
                self.emit(child, new_ctx, out)

    def emit_group(self, elem, attrs, ctx, out):
        classes = (attrs.get("class") or "").split()
        anim_cls = next((c for c in classes if c in self.anim_specs), None)
        transform = attrs.get("transform")
        name = None
        pivot = None
        if anim_cls:
            spec = self.anim_specs[anim_cls]
            name = self.group_name(anim_cls)
            bbox = self.subtree_bbox(elem)
            pivot = self.pivot_for(spec, bbox)
            self.groups.append((name, pivot[0], pivot[1], spec))
        open_g(out, name, transform, pivot)
        for child in elem:
            self.emit(child, ctx, out)
        out.append("</group>")

    def emit_path(self, attrs, ctx, out, dashable=False):
        d = attrs.get("d")
        if not d:
            return
        dash = ctx.get("stroke-dasharray")
        if dashable and dash:
            d = dash_path(d, dash)
        if not d.strip():
            return
        self.path_xml(out, attrs, ctx, d)

    def emit_ellipse(self, attrs, ctx, out):
        d = ellipse_to_path(attrs)
        self.path_xml(out, {**attrs, "d": d}, ctx, d, bbox_hint=attrs)

    def path_xml(self, out, attrs, ctx, d, bbox_hint=None):
        """Appends one <path> element. Handles fill/stroke/gradient."""
        fill = ctx.get("fill")
        stroke = ctx.get("stroke")
        if fill in (None, "none") and stroke in (None, "none"):
            return
        opacity = opacity_product(ctx)
        parts = ['    <path android:pathData="', d.replace('"', "&quot;"), '"']

        gradient_id = (
            fill[4:-1].lstrip("#") if fill and fill.startswith("url(") else None
        )
        if gradient_id is None and fill and fill != "none":
            color = resolve_color(fill, opacity * float(ctx.get("fill-opacity", 1)))
            parts.append(f' android:fillColor="{color}"')

        if stroke and stroke != "none":
            color = resolve_color(stroke, opacity * float(ctx.get("stroke-opacity", 1)))
            parts.append(f' android:strokeColor="{color}"')
            sw = ctx.get("stroke-width")
            if sw:
                parts.append(f' android:strokeWidth="{float(sw):g}"')
            cap = ctx.get("stroke-linecap")
            if cap:
                parts.append(f' android:strokeLineCap="{cap}"')
            join = ctx.get("stroke-linejoin")
            if join:
                parts.append(f' android:strokeLineJoin="{join}"')

        if gradient_id is not None:
            out.append("".join(parts) + ">")
            out.append(self.gradient_xml(gradient_id, bbox_hint, opacity))
            out.append("    </path>")
            return
        parts.append("/>")
        out.append("".join(parts))

    def gradient_xml(self, gradient_id, bbox_hint, group_opacity):
        """radialGradient -> aapt gradient (API 24+; minSdk is 26)."""
        grad = self.defs.get(gradient_id)
        if grad is None:
            raise ValueError(f"unknown gradient #{gradient_id}")
        gattrs = elem_attrs(grad)
        stops = []
        for stop in grad:
            if localname(stop.tag) != "stop":
                continue
            sattrs = elem_attrs(stop)
            color = (
                TINT
                if sattrs.get("stop-color") in REPLACE_COLORS
                else sattrs.get("stop-color", TINT)
            )
            alpha = float(sattrs.get("stop-opacity", 1)) * group_opacity
            if color.startswith("#") and len(color) == 7:
                color = f"#{round(255 * alpha):02X}{color[1:]}"
            off = sattrs.get("offset", "0").rstrip("%")
            stops.append(
                (float(off) / (100 if "%" in sattrs.get("offset", "") else 1), color)
            )
        stops.sort()
        # objectBoundingBox center/radius on the element bbox
        cx, cy, rx, ry = (
            (float(bbox_hint.get(k, 0)) for k in ("cx", "cy", "rx", "ry"))
            if bbox_hint
            else (0.0, 0.0, 1.0, 1.0)
        )
        x0, y0, x1, y1 = cx - rx, cy - ry, cx + rx, cy + ry
        w, h = max(x1 - x0, 1e-6), max(y1 - y0, 1e-6)
        gcx = x0 + float(gattrs.get("cx", "50%").rstrip("%")) / 100 * w
        gcy = y0 + float(gattrs.get("cy", "50%").rstrip("%")) / 100 * h
        # SVG r is elliptical in bbox space; Android is circular only —
        # use half the larger bbox dimension for a soft glow.
        radius = float(gattrs.get("r", "50%").rstrip("%")) / 100 * max(w, h)
        lines = [
            '        <aapt:attr name="android:fillColor">',
            "            <gradient",
            '                android:type="radial"',
            f'                android:centerX="{fmt(gcx)}"',
            f'                android:centerY="{fmt(gcy)}"',
            f'                android:gradientRadius="{fmt(radius)}"',
        ]
        if stops:
            lines.append(f'                android:startColor="{stops[0][1]}"')
            lines.append(f'                android:endColor="{stops[-1][1]}"')
            if len(stops) > 2:
                # rare; fall back to two-stop approximation
                mid = stops[len(stops) // 2][1]
                lines.append(f'                android:centerColor="{mid}"')
        lines += [
            "            />",
            "        </aapt:attr>",
        ]
        return "\n".join(lines)

    def emit_use(self, elem, attrs, ctx, out):
        href = attrs.get("href") or attrs.get(f"{SVG_NS}href")
        ref = self.defs.get((href or "").lstrip("#"))
        if ref is None:
            return
        # effective transform: translate(x,y) then transform list
        m = mat_identity()
        x, y = attrs.get("x"), attrs.get("y")
        if x is not None or y is not None:
            m = mat_mul(m, mat_translate(float(x or 0), float(y or 0)))
        if attrs.get("transform"):
            m = mat_mul(m, parse_transform(attrs["transform"]))
        classes = (attrs.get("class") or "").split()
        anim_cls = next((c for c in classes if c in self.anim_specs), None)
        tx, ty, rot, sx, sy = mat_decompose(m)
        name = None
        pivot = None
        if anim_cls:
            spec = self.anim_specs[anim_cls]
            name = self.group_name(anim_cls)
            bbox = self.subtree_bbox(ref)
            pivot = self.pivot_for(spec, bbox)
            self.groups.append((name, pivot[0], pivot[1], spec))
        open_g(out, name, None, pivot, trs=(tx, ty, rot, sx, sy))
        self.emit(ref, ctx, out)
        out.append("</group>")


def ellipse_to_path(attrs):
    cx, cy = float(attrs["cx"]), float(attrs["cy"])
    rx, ry = float(attrs["rx"]), float(attrs["ry"])
    k = 0.5522847498
    return (
        f"M{fmt(cx - rx)} {fmt(cy)} "
        f"C{fmt(cx - rx)} {fmt(cy - k * ry)} {fmt(cx - k * rx)} {fmt(cy - ry)} {fmt(cx)} {fmt(cy - ry)} "
        f"C{fmt(cx + k * rx)} {fmt(cy - ry)} {fmt(cx + rx)} {fmt(cy - k * ry)} {fmt(cx + rx)} {fmt(cy)} "
        f"C{fmt(cx + rx)} {fmt(cy + k * ry)} {fmt(cx + k * rx)} {fmt(cy + ry)} {fmt(cx)} {fmt(cy + ry)} "
        f"C{fmt(cx - k * rx)} {fmt(cy + ry)} {fmt(cx - rx)} {fmt(cy + k * ry)} {fmt(cx - rx)} {fmt(cy)} Z"
    )


def open_g(out, name, transform, pivot, trs=None):
    attrs = ["<group"]
    if name:
        attrs.append(f'android:name="{name}"')
    if trs is not None:
        tx, ty, rot, sx, sy = trs
        if abs(tx) > 1e-6:
            attrs.append(f'android:translateX="{fmt(tx)}"')
        if abs(ty) > 1e-6:
            attrs.append(f'android:translateY="{fmt(ty)}"')
        if abs(rot) > 1e-6:
            attrs.append(f'android:rotation="{fmt(rot)}"')
        if abs(sx - 1) > 1e-6:
            attrs.append(f'android:scaleX="{fmt(sx)}"')
        if abs(sy - 1) > 1e-6:
            attrs.append(f'android:scaleY="{fmt(sy)}"')
    elif transform:
        tx, ty, rot, sx, sy = mat_decompose(parse_transform(transform))
        if abs(tx) > 1e-6:
            attrs.append(f'android:translateX="{fmt(tx)}"')
        if abs(ty) > 1e-6:
            attrs.append(f'android:translateY="{fmt(ty)}"')
        if abs(rot) > 1e-6:
            attrs.append(f'android:rotation="{fmt(rot)}"')
        if abs(sx - 1) > 1e-6:
            attrs.append(f'android:scaleX="{fmt(sx)}"')
        if abs(sy - 1) > 1e-6:
            attrs.append(f'android:scaleY="{fmt(sy)}"')
    if pivot is not None:
        attrs.append(f'android:pivotX="{fmt(pivot[0])}"')
        attrs.append(f'android:pivotY="{fmt(pivot[1])}"')
    else:
        attrs.append('android:pivotX="0"')
        attrs.append('android:pivotY="0"')
    attrs.append(">")
    out.append(" ".join(attrs))


# ---------------------------------------------------------------------------
# driver
# ---------------------------------------------------------------------------


def collect_defs(root):
    defs = {}
    for elem in root.iter():
        i = elem_attrs(elem).get("id")
        if i:
            defs[i] = elem
    return defs


def render_svg(svg_path, out_dir):
    tree = ET.parse(svg_path)
    root = tree.getroot()
    defs = collect_defs(root)
    job = JOBS[svg_path.name]
    anim_specs = ANIMATIONS
    emitter = Emitter(defs, anim_specs)

    body = []
    root_attrs = elem_attrs(root)
    ctx = {k: root_attrs[k] for k in PRESENTATION_ATTRS if k in root_attrs}
    for child in root:
        emitter.emit(child, ctx, body)

    vb = root_attrs.get("viewBox", "0 0 390 844")
    _, _, vw, vh = (float(x) for x in re.split(r"[\s,]+", vb.strip()))

    vector_path = out_dir / f"{job['vector']}.xml"
    vector_path.write_text(vector_document(body, vw, vh), encoding="utf-8")

    if "anim" in job and emitter.groups:
        anim_path = out_dir / f"{job['anim']}.xml"
        anim_path.write_text(
            anim_document(job["vector"], emitter.groups), encoding="utf-8"
        )
    elif "anim" in job:
        print(f"  ! {svg_path.name}: no animated groups found, skipping AVD")
    print(
        f"  {svg_path.name} -> {vector_path.name}"
        + (
            f" + {job['anim']}.xml ({len(emitter.groups)} groups)"
            if emitter.groups
            else ""
        )
    )


def vector_document(body, vw, vh):
    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
        '    xmlns:aapt="http://schemas.android.com/aapt"',
        f'    android:width="{fmt(vw)}dp"',
        f'    android:height="{fmt(vh)}dp"',
        f'    android:viewportWidth="{fmt(vw)}"',
        f'    android:viewportHeight="{fmt(vh)}">',
    ]
    lines.extend("  " + line if line.startswith("<") else line for line in body)
    lines.append("</vector>")
    return "\n".join(lines) + "\n"


def anim_document(vector_name, groups):
    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        "<animated-vector",
        '    xmlns:android="http://schemas.android.com/apk/res/android"',
        '    xmlns:aapt="http://schemas.android.com/aapt"',
        f'    android:drawable="@drawable/{vector_name}">',
    ]
    for name, px, py, spec in groups:
        to = spec["to"]
        ms = spec["ms"]
        lines.append(f'    <target android:name="{name}">')
        lines.append('        <aapt:attr name="android:animation">')
        lines.append("            <objectAnimator")
        lines.append('                android:propertyName="rotation"')
        lines.append('                android:valueFrom="0"')
        lines.append(f'                android:valueTo="{fmt(to)}"')
        lines.append(f'                android:duration="{ms}"')
        lines.append('                android:repeatCount="infinite"')
        lines.append('                android:repeatMode="reverse"/>')
        lines.append("        </aapt:attr>")
        lines.append("    </target>")
    lines.append("</animated-vector>")
    return "\n".join(lines) + "\n"


def main():
    if not SVG_DIR.is_dir():
        sys.exit(f"SVG dir not found: {SVG_DIR} (run from repo root)")
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    for name in JOBS:
        svg = SVG_DIR / name
        if not svg.is_file():
            print(f"  ! missing {svg}, skipped")
            continue
        if not svg.read_text(encoding="utf-8").strip():
            print(f"  ! {name} is empty, skipped (finish the SVG and re-run)")
            continue
        render_svg(svg, OUT_DIR)


if __name__ == "__main__":
    main()
